package xcore.agent;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.WeaponBaseRangeModifier;
import com.fs.starfarer.api.combat.listeners.WeaponRangeModifier;
import com.fs.starfarer.combat.ai.AI;
import java.lang.invoke.MethodHandle;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

/**
 * Runs the engine's "Advancing entity AI" pass, which happens before any entity moves, on several threads.
 * Then does the target searches that automatic weapons are due to make this frame, also on several threads.
 */
public final class AiPass {
    static final Set<String> PARALLEL = Set.of("com.fs.starfarer.combat.ai.BasicShipAI", "com.fs.starfarer.combat.ai.FighterAI");

    // ---- shared data: one lock for fleet orders and engine add/remove lists, per-thread copies of AI scratch statics
    static final ReentrantLock LOCK = new ReentrantLock();
    public static void lock() { LOCK.lock(); }
    public static void unlock() { LOCK.unlock(); }
    public static Object getO(int i) { return Local.get().scratch.o[i]; }
    public static void setO(Object v, int i) { Local.get().scratch.o[i] = v; }
    public static float getF(int i) { return Local.get().scratch.f[i]; }
    public static void setF(float v, int i) { Local.get().scratch.f[i] = v; }
    public static boolean getZ(int i) { return Local.get().scratch.z[i]; }
    public static void setZ(boolean v, int i) { Local.get().scratch.z[i] = v; }

    // ---- settings and status
    static volatile boolean enabled;
    static int fixed;
    static Tuner tuner;
    static final int FAIL_AT = Integer.getInteger("xcore.failtest", -1); // test aids
    static final boolean STRESS = Boolean.getBoolean("xcore.stress");

    /** AI timings do not measure the cost of numeric batches or GPU submissions. */
    static int computeThreads() { return fixed > 0 ? fixed : Agent.processors; }

    static void enable(int threads) {
        int processors = Agent.processors;
        fixed = threads < 0 ? 0 : threads == 0 ? processors : Math.min(threads, processors);
        tuner = new Tuner(processors);
        crowded = false;
        if (fixed == 1 || processors < 2) { status("off: this computer has one processor"); return; }
        workers = new Worker[computeThreads() - 1];
        ticket = new AtomicIntegerArray(workers.length);
        enabled = true;
        status(fixed > 0 ? "on: " + fixed + " threads" + (threads == 0 ? " (all available)" : " (set by you)")
                         : "on: " + tuner.chosen + (tuner.chosen == 1 ? " thread" : " threads") + ", measuring in the next large battle");
    }

    /** The mod reads this to tell the player what is going on. */
    static void status(String s) { System.setProperty("xcore.status", s); System.out.println("XCORE " + s); }

    /** The patcher's notes, and how to give the game its own code back. */
    static Map<String, Object> patches = Map.of();
    static Runnable undo;
    /** Game classes are also patched as they load. One that could not be would share data with the others unprotected. */
    static boolean unpatched() {
        Object error = patches.get("error");
        if (error == null) return false;
        enabled = false;
        Runnable rollback = undo;
        undo = null;
        if (rollback != null) rollback.run();
        Object failure = patches.get("rollbackError");
        status("off: late combat patch failure (" + error + ")" +
            (failure == null ? "" : ", restart required (" + failure + ")"));
        return true;
    }

    // ---- benchmark aid: change version every frame and time the whole simulation step of each
    static final boolean BENCH = Boolean.getBoolean("xcore.bench");
    static final String[] VERSION = {"all off", "AI split", "+ lookup", "+ aiming"};
    static int version = 3, frame;
    static long stepStart;
    static final ArrayList<ArrayList<Long>> steps = new ArrayList<>(List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
    public static void stepBegin() { frame++; version = (frame + frame / 4) % 4; NearbySet.fast = version >= 2; stepStart = System.nanoTime(); }
    public static void stepEnd() {
        steps.get(version).add(System.nanoTime() - stepStart);
        if (frame % 400 != 0) return;
        StringBuilder b = new StringBuilder("XCORE step median/mean ms:");
        for (int i = 0; i < 4; i++) {
            ArrayList<Long> l = steps.get(i); Collections.sort(l);
            b.append(String.format(Locale.ROOT, "  %s %.2f/%.2f", VERSION[i], l.get(l.size() / 2) / 1e6, l.stream().mapToLong(x -> x).average().orElse(0) / 1e6)); l.clear();
        }
        System.out.println(b);
    }

    // ---- the pass
    interface Task { void run(); }
    static void failed(Throwable t) { if (failure == null) failure = t; }
    @SuppressWarnings("unchecked")
    static <T extends Throwable> T rethrow(Throwable t) throws T { throw (T) t; }
    static final class Group implements Task { final ArrayList<AI> ai = new ArrayList<>(); float[] dt = new float[8];
        boolean mainOnly;
        void add(AI a, float d) { if (ai.size() == dt.length) dt = Arrays.copyOf(dt, dt.length * 2); dt[ai.size()] = d; ai.add(a); }
        @Override public void run() {
            for (int k = 0; k < ai.size(); k++) try {
                if (ai.get(k) == null) continue; // a split AI without a step for a worker
                View.begin(ai.get(k), battle);
                if (FAIL_AT >= 0 && pass >= FAIL_AT) throw new IllegalStateException("fallback test");
                ai.get(k).advance(dt[k]);
            } catch (Throwable t) { failed(t); }
        }
    }
    static final ArrayList<Task> groups = new ArrayList<>();
    static final IdentityHashMap<Object, Group> byLeader = new IdentityHashMap<>();
    // Keep original order even if a later station module or wing member requires serial execution.
    static final Group order = new Group();
    static final ArrayList<Group> owners = new ArrayList<>();
    /** Same order. Null unless a mod lets the game's AI run apart from its own code. */
    static final ArrayList<SplitAi> splits = new ArrayList<>();
    static final AtomicInteger next = new AtomicInteger(), busy = new AtomicInteger();
    static volatile Throwable failure;
    static Worker[] workers;
    static AtomicIntegerArray ticket;
    static volatile int pass;

    static long start, wall;
    static boolean crowded;
    static int count, passes, used;

    /** Called where the engine would call ai.advance(dt). */
    public static void ai(AI ai, float dt, Object entity) {
        if (!enabled) { ai.advance(dt); return; }
        if (count++ == 0) { start = System.nanoTime(); Local.game(); }
        order.add(ai, dt);
        if (!(entity instanceof ShipAPI ship)) { owners.add(null); splits.add(null); return; }
        // Wing members read each other's plans, and so do the parts of a station. Keep each set in its original order.
        Object leader = ship.getWing();
        if (leader == null) leader = ship.getParentStation();
        if (leader == null) leader = ship;
        Group g = byLeader.get(leader);
        if (g == null) { g = new Group(); byLeader.put(leader, g); groups.add(g); }
        owners.add(g);
        SplitAi split = null;
        if (!g.mainOnly) {
            boolean own = PARALLEL.contains(ai.getClass().getName());
            if (!own) split = SplitAi.of(ai, g);
            if (!own && split == null || !safeShip(ship)) { g.mainOnly = true; split = null; }
        }
        splits.add(split);
        if (!g.mainOnly) g.add(ai, dt);
    }

    static boolean rangeListeners(ShipAPI ship) {
        return ship.hasListenerOfClass(WeaponRangeModifier.class) || ship.hasListenerOfClass(WeaponBaseRangeModifier.class);
    }

    /** A change to a weapon group can call forceOff on every plugin in that group. */
    static boolean safeShip(ShipAPI ship) {
        if (modded(ship.getSystem()) || modded(ship.getPhaseCloak()) || rangeListeners(ship)) return false;
        for (WeaponGroupAPI group : ship.getWeaponGroupsCopy()) {
            for (AutofireAIPlugin plugin : group.getAIPlugins())
                if (plugin == null || !plugin.getClass().getName().equals(Agent.C + "ai.O00O")) return false;
        }
        return true;
    }

    /** Ship systems added or replaced by mods can run mod scripts inside the ship's AI. Those stay on the main thread. */
    static boolean modded(ShipSystemAPI system) {
        return system != null && system.getSpecAPI() != null && system.getSpecAPI().getSourceMod() != null;
    }

    /** Called right after the engine's AI loop. Returns once every AI has finished. */
    public static void endPass() {
        if (count == 0) return;
        count = 0;
        groups.removeIf(t -> ((Group)t).mainOnly);
        boolean large = groups.size() >= 16;
        // Hysteresis keeps reinforcements and fighter losses from continually restarting the tuner.
        boolean heavy = groups.size() >= (crowded ? 96 : 128);
        if (heavy != crowded) {
            crowded = heavy;
            if (fixed == 0) {
                tuner = new Tuner(Agent.processors, heavy);
                status("on: " + tuner.chosen + " threads, measuring " + (heavy ? "large fleet" : "normal fleet"));
            }
        }
        int threads = fixed > 0 ? fixed : large ? tuner.threads() : tuner.chosen;
        int helpers = version == 0 ? 0 : Math.min(threads, groups.size()) - 1;
        CombatEngineAPI now = com.fs.starfarer.api.Global.getCombatEngine();
        if (now != battle) { forget(); battle = now; }
        Stagger.next(large);
        int actual = 1;
        try {
            boolean serial = unpatched() || Ranges.serial;
            if (!serial && helpers > 0) serial = now == null || !Ranges.prepare(now.getShips());
            if (!serial && !groups.isEmpty()) {
                try {
                    for (int i = 0; i < splits.size(); i++)
                        if (splits.get(i) != null && !owners.get(i).mainOnly) splits.get(i).begin(order.dt[i]);
                    tasks = groups;
                    actual = runAll(helpers);
                } finally { Ranges.clear(); }
            }
            for (int i = 0; i < order.ai.size(); i++) {
                Group owner = owners.get(i);
                SplitAi split = splits.get(i);
                if (split != null && split.begun) split.end(order.dt[i]);
                else if (serial || owner == null || owner.mainOnly) order.ai.get(i).advance(order.dt[i]);
            }
            if (enabled && !unpatched()) {
                if (Ranges.serial) { due.clear(); searched.clear(); }
                else aimPass(threads);
            }
        } finally {
            for (int i = 0; i < splits.size(); i++) if (splits.get(i) != null) splits.get(i).abandon(order.dt[i]);
            groups.clear(); byLeader.clear(); order.ai.clear(); owners.clear(); splits.clear();
            tasks = null;
            if (!enabled) forget();
        }
        if (!enabled) return;
        if (!large) return;
        long t = System.nanoTime() - start;
        if (fixed == 0 && !Ranges.serial && tuner.record(t, actual)) {
            String s = "on: " + tuner.chosen + (tuner.chosen == 1 ? " thread (more did not help here" : " threads (chosen automatically");
            status(s + (tuner.chosen > 1 && tuner.serialMs > 0 ? String.format(Locale.ROOT, ", ship AI %.1f ms instead of %.1f ms per frame)", tuner.chosenMs, tuner.serialMs) : ")"));
        }
        wall += t; used += actual;
        if (++passes == 200) {
            if (Boolean.getBoolean("xcore.verbose")) System.out.printf(Locale.ROOT, "XCORE ai pass %.2f ms, average threads %.1f%n", wall / 2e8, used / 200.0);
            passes = 0; wall = 0; used = 0;
        }
    }

    /** Called when the game ends a battle. Its ships would otherwise stay in memory until the next one. */
    public static void battleOver() {
        if (View.running) return;
        RemovalIndex.end();
        CombatCache.clear();
        forget();
        groups.clear(); byLeader.clear(); order.ai.clear(); owners.clear(); splits.clear();
        count = 0;
        tasks = null;
    }
    private static void forget() {
        battle = null;
        Stagger.clear();
        Outlines.clear();
        due.clear(); searched.clear(); aims.clear(); byShip.clear(); Ranges.clear(); Ranges.serial = false;
        Local.forgetGame();
        if (workers != null) for (Worker w : workers) if (w != null) w.local.forget();
    }

    /** Runs every task on this thread and the given number of helpers, and returns when all are finished. */
    static int runAll(int helpers) {
        helpers = Agent.reserve(Math.min(helpers, workers.length));
        try { return runReserved(helpers); } finally { Agent.release(helpers); }
    }

    private static int runReserved(int helpers) {
        next.set(0);
        if (++pass == 0) pass++;
        int active = 1;
        View.running = true;
        if (helpers > 0) {
            busy.set(helpers);
            for (int i = 0; i < helpers; i++) {
                ticket.set(i, pass);
                if (wake(i)) active++;
                else busy.decrementAndGet();
            }
        }
        try { work(); } finally {
            while (helpers > 0 && busy.get() > 0) {
                Ranges.drain();
                Thread.onSpinWait();
            }
            View.running = false;
            CombatCache.clear();
        }
        if (failure != null) problem();
        return active;
    }

    static int problems, recent, since;
    /** One AI step failed and was skipped, which is harmless on its own. Turn off if it keeps happening. */
    static void problem() {
        Throwable t = failure;
        failure = null;
        if (pass - since > 5000) { since = pass; recent = 0; }
        if (++problems <= 5 || STRESS) { System.err.println("XCORE skipped one AI step (" + problems + ")"); t.printStackTrace(); }
        StackTraceElement[] at = t.getStackTrace();
        System.setProperty("xcore.problem", problems + " skipped AI steps, last: " + t + (at.length > 0 ? " at " + at[0] : ""));
        if (++recent > 3 && !STRESS) {
            enabled = false;
            status("off: repeated errors (" + t + "), the game is using its normal AI until restarted");
        }
    }

    // ---- automatic weapons: each one looks for a target on its own timer, inside the ship's movement step
    static MethodHandle search;
    static final class Aim implements Task { final ArrayList<Object> ai = new ArrayList<>();
        @Override public void run() { for (Object a : ai) try { View.begin(null, battle); search.invokeExact(a); } catch (Throwable t) { failed(t); } } }
    static final ArrayList<Object> due = new ArrayList<>();
    static final Set<Object> searched = Collections.newSetFromMap(new IdentityHashMap<>());
    static final ArrayList<Task> aims = new ArrayList<>();
    static final IdentityHashMap<Object, Aim> byShip = new IdentityHashMap<>();
    static Object battle;

    /** Called at the end of a weapon AI's step. If its timer will run out next frame, its search can be done early. */
    public static void aimed(Object ai, float elapsed, float interval, float dt) {
        if (enabled && elapsed + dt >= interval) due.add(ai);
    }

    /** Called where a weapon AI would search. True if that was already done this frame. */
    public static boolean searched(Object ai) { return !searched.isEmpty() && searched.remove(ai); }

    static void aimPass(int threads) {
        searched.clear();
        if (due.size() < 8 || version < 3) { due.clear(); return; } // not worth waking other threads
        try {
            for (Object a : due) {
                WeaponAPI weapon = ((AutofireAIPlugin) a).getWeapon();
                ShipAPI ship = weapon == null ? null : weapon.getShip();
                // Recheck after serial AI. Unscheduled weapons search at the engine's original call site.
                if (ship == null || !ship.isAlive() || rangeListeners(ship) || !searched.add(a)) continue;
                Aim t = byShip.get(ship);
                if (t == null) { t = new Aim(); byShip.put(ship, t); aims.add(t); }
                t.ai.add(a);
            }
            if (!aims.isEmpty()) {
                tasks = aims;
                runAll(Math.min(threads, aims.size()) - 1);
            }
        } finally { due.clear(); aims.clear(); byShip.clear(); }
    }

    static volatile ArrayList<Task> tasks;
    static void work() {
        Object[] cached = Local.get().scratch.o;
        cached[0] = null; // the cached ship list is only valid for one pass
        ArrayList<Task> todo = tasks;
        boolean gameThread = !(Thread.currentThread() instanceof Worker);
        try {
            for (int i; (i = next.getAndIncrement()) < todo.size(); ) {
                if (gameThread) Ranges.drain();
                todo.get(i).run();
            }
        } finally { cached[0] = null; }
    }

    /** False if there is no such thread and none can be started, for example without memory. The others then do its work. */
    static boolean wake(int index) {
        Worker w = workers[index];
        if (w != null && w.isAlive()) { LockSupport.unpark(w); return true; }
        try {
            w = new Worker(index);
            w.start();
            workers[index] = w;
            return true;
        } catch (Throwable t) {
            workers[index] = null;
            if (!missing) { missing = true; System.err.println("XCORE could not start a thread and goes on with fewer: " + t); }
            return false;
        }
    }
    static boolean missing;

    static final class Worker extends Thread {
        final Local local = new Local();
        private final int index;
        Worker(int index) {
            super(null, null, "xCORE-" + (index + 1), 4 << 20);
            this.index = index;
            setDaemon(true);
            setContextClassLoader(Thread.currentThread().getContextClassLoader());
        }
        @Override public void run() {
            int seen = 0;
            while (true) {
                int now;
                while ((now = ticket.get(index)) == seen) LockSupport.park();
                seen = now;
                // Must never end without counting down, or the game would wait for it forever.
                try { work(); } catch (Throwable t) { failed(t); } finally { busy.decrementAndGet(); }
            }
        }
    }
}
