package xcore.agent;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.*;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.impl.combat.MoteControlScript;
import com.fs.starfarer.api.util.TimeoutTrackerMap;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.management.ObjectName;

/** Data the AI shares with scripts and mods, and helper threads that are missing. */
public class SharedDataTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** A range listener as a mod would write it: it does not expect a second thread. */
    static final class Listener implements WeaponRangeModifier {
        final Set<String> threads = ConcurrentHashMap.newKeySet();
        final AtomicInteger inside = new AtomicInteger(), most = new AtomicInteger(), calls = new AtomicInteger();
        float percent = 10;
        @Override public float getWeaponRangePercentMod(ShipAPI ship, WeaponAPI weapon) {
            threads.add(Thread.currentThread().getName()); calls.incrementAndGet();
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            Thread.yield();
            inside.decrementAndGet();
            return percent;
        }
        @Override public float getWeaponRangeMultMod(ShipAPI ship, WeaponAPI weapon) { return 2; }
        @Override public float getWeaponRangeFlatMod(ShipAPI ship, WeaponAPI weapon) { return 3; }
    }

    static ShipAPI ship(List<WeaponAPI> weapons, Object... listeners) {
        CombatListenerManagerAPI manager = (CombatListenerManagerAPI) Proxy.newProxyInstance(SharedDataTest.class.getClassLoader(), new Class<?>[]{CombatListenerManagerAPI.class}, (p, m, a) -> null);
        return (ShipAPI) Proxy.newProxyInstance(SharedDataTest.class.getClassLoader(), new Class<?>[]{ShipAPI.class}, (p, m, a) -> switch (m.getName()) {
            case "hasListenerOfClass" -> Arrays.stream(listeners).anyMatch(((Class<?>) a[0])::isInstance);
            case "getListeners" -> Arrays.stream(listeners).filter(((Class<?>) a[0])::isInstance).toList();
            case "getListenerManager" -> manager;
            case "getAllWeapons", "getUsableWeapons" -> weapons;
            case "getWeaponGroupsCopy" -> List.of();
            case "isAlive" -> true;
            case "toString" -> "test ship";
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> null;
        });
    }
    static WeaponAPI weapon(AtomicReference<ShipAPI> ship) {
        return (WeaponAPI) Proxy.newProxyInstance(SharedDataTest.class.getClassLoader(), new Class<?>[]{WeaponAPI.class}, (p, m, a) -> switch (m.getName()) {
            case "getShip" -> ship.get();
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> null;
        });
    }

    static void pass(AiPass.Task... tasks) {
        AiPass.tasks = new ArrayList<>(List.of(tasks));
        AiPass.runAll(AiPass.workers.length);
        check(AiPass.problems == 0, "a task failed");
    }

    public static void main(String[] a) throws Exception {
        String jar = new File(a[0]).getAbsolutePath().replace('\\', '/');
        ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "jvmtiAgentLoad",
            new Object[]{new String[]{"\"" + jar + "=threads=4\""}}, new String[]{String[].class.getName()});
        int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
        if (threads == 1) {
            check(!AiPass.enabled && Agent.workerSlots() == null, "single processor fallback");
            System.out.println("SharedDataTest passed with one processor");
            return;
        }
        check(AiPass.enabled && AiPass.workers.length == threads-1, "status " + System.getProperty("xcore.status"));
        Local.game();

        Map<?, ?> slots = (Map<?, ?>) AiPass.patches.get("slots");
        check(slots.keySet().stream().anyMatch(k -> k.toString().startsWith("com/fs/starfarer/combat/ai/movement/maneuvers/C.")), "maneuver scratch flag is per thread");

        // A helper thread that is gone is replaced, and its work gets done.
        AiPass.workers[0] = new AiPass.Worker(0);
        AtomicInteger done = new AtomicInteger();
        AiPass.Task count = () -> { done.incrementAndGet(); java.util.concurrent.locks.LockSupport.parkNanos(200_000); };
        AiPass.Task[] many = new AiPass.Task[50];
        Arrays.fill(many, count);
        pass(many);
        check(done.get() == 50 && AiPass.workers[0].isAlive(), "missing helper");

        // Range listeners run on the game's thread only, and the AI sees their answers.
        Listener mod = new Listener();
        AtomicReference<ShipAPI> owner = new AtomicReference<>();
        List<WeaponAPI> weapons = new ArrayList<>();
        for (int i = 0; i < 20; i++) weapons.add(weapon(owner));
        ShipAPI ship = ship(weapons, mod), plain = ship(List.of());
        owner.set(ship);
        check(AiPass.safeShip(plain) && !AiPass.safeShip(ship), "listener ship must stay serial");
        check(Ranges.prepare(List.of(ship, plain)), "prepare");
        int asked = mod.calls.get();
        check(asked == weapons.size(), "a weapon in two lists is sampled once");
        CountDownLatch started = new CountDownLatch(1);
        mod.percent = 20;
        AiPass.Task ask = () -> {
            if (Thread.currentThread() instanceof AiPass.Worker) started.countDown();
            else try { check(started.await(2, TimeUnit.SECONDS), "no cached worker read"); }
            catch (InterruptedException e) { throw new AssertionError(e); }
            for (int i = 0; i < 2000; i++) {
                WeaponAPI w = weapons.get(i % weapons.size());
                check(CombatListenerUtil.getWeaponRangePercentMod(ship, w) == 10 && CombatListenerUtil.getWeaponRangeMultMod(ship, w) == 2
                    && CombatListenerUtil.getWeaponRangeFlatMod(ship, w) == 3 && CombatListenerUtil.getWeaponBaseRangeMultMod(ship, w) == 1, "prepared range");
                check(CombatListenerUtil.getWeaponRangePercentMod(plain, w) == 0 && CombatListenerUtil.getWeaponRangeMultMod(plain, w) == 1, "ship without listeners");
            }
        };
        pass(ask, ask, ask, ask, ask, ask, ask, ask);
        check(mod.calls.get() == asked && mod.threads.equals(Set.of(Thread.currentThread().getName())), "listener asked by " + mod.threads);
        check(CombatListenerUtil.getWeaponRangePercentMod(ship, weapons.get(0)) == 20, "outside the pass listeners answer directly");
        mod.percent = 10;
        // A weapon created during the pass must call the listener on the game thread.
        AtomicInteger late = new AtomicInteger();
        WeaponAPI extra = weapon(owner);
        CountDownLatch ready = new CountDownLatch(1);
        AiPass.Task unknown = () -> {
            if (Thread.currentThread() instanceof AiPass.Worker) {
                ready.countDown();
                check(CombatListenerUtil.getWeaponRangePercentMod(ship, extra) == 10, "new weapon");
                late.incrementAndGet();
            } else try { check(ready.await(2, TimeUnit.SECONDS), "no worker"); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        };
        pass(unknown, unknown);
        check(late.get() > 0 && mod.most.get() == 1 && mod.threads.equals(Set.of(Thread.currentThread().getName())), "worker callback");
        Ranges.clear();

        // No lock inversion or indefinite wait when an unanticipated query cannot be served.
        for (boolean locked : new boolean[]{true, false}) {
            CountDownLatch finished = new CountDownLatch(1), blocked = new CountDownLatch(1);
            AiPass.Task disputed = () -> {
                if (Thread.currentThread() instanceof AiPass.Worker) {
                    try { check(blocked.await(2, TimeUnit.SECONDS), "caller missing"); }
                    catch (InterruptedException e) { throw new AssertionError(e); }
                    if (locked) AiPass.lock();
                    try {
                        CombatListenerUtil.getWeaponRangePercentMod(ship, extra);
                        throw new AssertionError("unsafe callback completed");
                    } catch (IllegalStateException expected) {
                        check(locked || expected.getCause() instanceof TimeoutException, "timeout expected");
                    } finally {
                        if (locked) AiPass.unlock();
                        finished.countDown();
                    }
                } else try { blocked.countDown(); check(finished.await(2, TimeUnit.SECONDS), "worker stuck"); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            };
            // Block the caller only inside a task, so it cannot service the simulated timeout.
            AiPass.tasks = new ArrayList<>(List.of(disputed, disputed));
            check(AiPass.runAll(1) == 2 && AiPass.problems == 0, "disputed callback");
            check(Ranges.serial, "did not fall back");
            AiPass.battleOver();
            check(!Ranges.serial, "fallback carried into next battle");
        }

        // Timed custom data must not lose entries.
        TimeoutTrackerMap<Object, Object> timed = new TimeoutTrackerMap<>();
        AiPass.Task[] add = new AiPass.Task[8];
        for (int t = 0; t < add.length; t++) { int id = t; add[t] = () -> { for (int i = 0; i < 5000; i++) timed.set(id * 5000 + i, true, 1); }; }
        pass(add);
        for (int i = 0; i < 40000; i++) check(timed.contains(i), "timed custom data lost an entry");
        // Many tiny passes, where helpers come too late for most of the work: every task runs exactly once and none is still running afterwards.
        int[] once = new int[12];
        AiPass.Task[] tiny = new AiPass.Task[once.length];
        for (int i = 0; i < tiny.length; i++) { int id = i; tiny[i] = () -> once[id]++; }
        for (int n = 1; n <= 20000; n++) {
            pass(tiny);
            for (int o : once) check(o == n, "a task ran " + o + " times in " + n + " passes");
            if (n % 500 == 0) Thread.sleep(1); // lets the helpers fall asleep
        }

        // Nothing of a battle is kept after it.
        AiPass.battle = new Object();
        AiPass.battleOver();
        check(AiPass.battle == null, "battle is let go");
        for (AiPass.Worker w : AiPass.workers) check(w == null || w.local.table.owner == null && Arrays.stream(w.local.table.key).allMatch(Objects::isNull), "lookup table is let go");
        // Force concurrent first reads for a single ship key.
        CountDownLatch misses = new CountDownLatch(2);
        var map = new ConcurrentHashMap<Object,Object>() {
            @Override public Object get(Object k) {
                Object value = super.get(k);
                if (value == null) {
                    misses.countDown();
                    try { check(misses.await(2, TimeUnit.SECONDS), "mote barrier"); }
                    catch (InterruptedException e) { throw new AssertionError(e); }
                }
                return value;
            }
        };
        CombatEngineAPI engine = (CombatEngineAPI) Proxy.newProxyInstance(SharedDataTest.class.getClassLoader(),
            new Class<?>[]{CombatEngineAPI.class}, (p,m,args) -> switch (m.getName()) {
                case "getCustomData" -> map;
                case "getShips" -> List.of(ship);
                default -> null;
            });
        Global.setCombatEngine(engine);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> MoteControlScript.getSharedData(ship));
            var second = pool.submit(() -> MoteControlScript.getSharedData(ship));
            check(first.get() == second.get() && map.size() == 1, "different mote data");
        }
        AiPass.battle = engine;
        AutofireAIPlugin gun = (AutofireAIPlugin) Proxy.newProxyInstance(SharedDataTest.class.getClassLoader(),
            new Class<?>[]{AutofireAIPlugin.class}, (p,m,args) -> m.getName().equals("getWeapon") ? weapons.getFirst() : null);
        for (int i=0; i<8; i++) AiPass.aimed(gun, 1, 1, 1);
        var serial = new com.fs.starfarer.combat.ai.AI() {
            public void advance(float dt) { mod.percent += 10; }
            public void render() {}
        };
        AiPass.ai(serial, 1, ship);
        AiPass.endPass();
        check(!AiPass.searched(gun) && CombatListenerUtil.getWeaponRangePercentMod(ship, weapons.getFirst()) == 20,
            "the engine must see changes made by serial AI");

        // Rollback during a live battle must drain queued work and cannot rely on the removed battle-end hook.
        AiPass.patches.put("error", "test");
        AiPass.ai(serial, 1, ship);
        AiPass.endPass();
        check(!AiPass.enabled && !AiPass.patches.containsKey("rollbackError") && AiPass.undo == null, "late failure");
        check(mod.percent == 30 && AiPass.battle == null && AiPass.due.isEmpty() && AiPass.searched.isEmpty()
            && AiPass.tasks == null && AiPass.order.ai.isEmpty(), "drain and release battle");
        check(Agent.workerSlots().availablePermits() == Agent.processors - 1, "permits leaked");
        check(CampaignWork.limit() == threads && "on".equals(System.getProperty("xcore.grid.status")), "independent workers");
        Global.setCombatEngine(null);
        System.out.println("SharedDataTest passed with " + threads + " threads");
    }
}
