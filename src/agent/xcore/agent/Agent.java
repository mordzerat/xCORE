package xcore.agent;

import java.io.File;
import java.lang.instrument.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;

/** Loaded into the running game by the mod. Checks every patch first, then applies all of them or none. */
public class Agent {
    static int processors = Runtime.getRuntime().availableProcessors();
    private static volatile java.util.concurrent.Semaphore slots;

    /** The plugin and the agent live in different class loaders. Share only a JDK object. */
    public static java.util.concurrent.Semaphore workerSlots() { return slots; }

    static int reserve(int wanted) {
        java.util.concurrent.Semaphore s = slots;
        if (s == null) return Math.max(0, wanted);
        int n = Math.min(wanted, s.availablePermits());
        return n > 0 && s.tryAcquire(n) ? n : 0;
    }

    static void release(int n) { if (slots != null && n > 0) slots.release(n); }
    static final String C = "com.fs.starfarer.combat.", API = "com.fs.starfarer.api.combat.";
    static final Set<String> SCRATCH = Set.of(C + "ai.N", C + "ai.movement.maneuvers.C");
    /**
     * Patched as it loads if possible. Changing a loaded class makes Java merge both constant tables,
     * and then the long method the patcher shortened grows past the compiler's limit again.
     */
    static final String ATTACK = C + "ai.attack.AttackAIModule";
    static final String[] TARGETS = {C + "CombatEngine", C + "tasks.CombatTaskManager", C + "ai.N", API + "MutableStat",
        API + "StatBonus", API + "ShipwideAIFlags", "com.fs.util.container.repo.ObjectRepository",
        C + "CombatFleetManager", ATTACK, C + "ai.D", C + "ai.Object",
        "com.fs.starfarer.campaign.fleet.FleetMember", "com.fs.starfarer.loading.specs.HullVariantSpec", C + "ai.O00O", C + "E.G$o", C + "entities.Ship",
        C + "E.String", "com.fs.starfarer.util.DynamicStats", C + "ai.BasicShipAI", C + "ai.FighterAI", C + "ai.movement.maneuvers.oooO", C + "ai.movement.maneuvers.C",
        API + "listeners.CombatListenerUtil", "com.fs.starfarer.api.util.TimeoutTrackerMap", "com.fs.starfarer.api.impl.combat.MoteControlScript",
        "com.fs.starfarer.api.impl.combat.threat.ConstructionSwarmSystemScript"};

    public static void agentmain(String args, Instrumentation inst) {
        if (System.getProperty("xcore.status") != null) return;
        System.setProperty("xcore.status", "starting");
        try {
            install(args == null ? "" : args, inst);
        } catch (Throwable t) {
            t.printStackTrace();
            AiPass.status("off: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
        }
    }

    static void install(String args, Instrumentation inst) throws Exception {
        int threads = 0;
        String chosen = System.getProperty("xcore.threads", option(args, "threads"));
        try { threads = Integer.parseInt(chosen.trim()); } catch (NumberFormatException e) { System.out.println("XCORE ignoring thread setting " + chosen); }
        if (threads == 1) { AiPass.status("off: set to 1 thread in the settings"); return; }
        int limit = Integer.parseInt(option(args, "limit"));
        if (limit > 0) processors = Math.min(processors, limit);
        if (processors < 2) { AiPass.status("off: one processor available"); return; }
        slots = new java.util.concurrent.Semaphore(processors - 1);

        ClassLoader game = Agent.class.getClassLoader();
        List<Class<?>> classes = new ArrayList<>();
        for (String t : TARGETS) {
            if (t.equals(ATTACK)) continue;
            try { classes.add(Class.forName(t, SCRATCH.contains(t), game)); }
            catch (ClassNotFoundException e) { throw new IllegalStateException("this game version is not supported (" + t + ")"); }
        }
        // Loaded classes that share the AI's scratch data. Classes loaded later are patched as they load.
        for (Class<?> c : inst.getAllLoadedClasses())
            if (c.getName().startsWith(C) && !c.isArray() && !c.isHidden() && c.getClassLoader() == classes.get(0).getClassLoader()
                && inst.isModifiableClass(c) && !classes.contains(c)) classes.add(c);

        File dir = new File(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParentFile();
        URL[] urls = {new File(dir, "lib/asm-9.1.jar").toURI().toURL(), new File(dir, "lib/asm-tree-9.1.jar").toURI().toURL(),
                      new File(dir, "lib/patcher.jar").toURI().toURL()};
        Map<String, Object> shared = new java.util.concurrent.ConcurrentHashMap<>();
        shared.put("loader", classes.getFirst().getClassLoader());
        shared.put("targets", Set.of(Arrays.stream(TARGETS).map(t -> t.replace('.', '/')).toArray(String[]::new)));
        // ASM lives in its own class loader so it cannot clash with other mods.
        ClassFileTransformer patcher = transformer("Patcher", urls, shared);
        Class<?>[] all = classes.toArray(new Class<?>[0]);
        inst.addTransformer(patcher, true);
        boolean ok = false;
        try {
            inst.retransformClasses(all);                       // check only
            check(shared, classes.stream().anyMatch(c -> c.getName().equals(ATTACK)));
            for (String s : SCRATCH) copyScratch((Map<?, ?>) shared.get("slots"), Class.forName(s, true, game));
            AiPass.search = search(Class.forName(C + "ai.O00O", false, game), (String) shared.get("search"));
            shared.put("apply", true);
            inst.retransformClasses(all);
            try { Class.forName(ATTACK, false, game); }
            catch (ClassNotFoundException e) { throw new IllegalStateException("this game version is not supported (" + ATTACK + ")"); }
            check(shared, true);
            ok = true;
        } finally {
            if (!ok) {
                inst.removeTransformer(patcher);
                if (shared.containsKey("apply")) {
                    inst.retransformClasses(all);
                    for (Class<?> c : inst.getAllLoadedClasses())
                        if (c.getName().equals(ATTACK) && c.getClassLoader() == shared.get("loader") && !classes.contains(c)) inst.retransformClasses(c);
                }
            }
        }
        AiPass.patches = shared;
        AiPass.undo = () -> undoCombat(inst, patcher, shared);
        AiPass.enable(threads);
        int count = 0;
        try { count = Integer.parseInt(System.getProperty("xcore.campaign.threads", option(args, "campaign"))); }
        catch (NumberFormatException e) { System.err.println("XCORE ignoring invalid campaign thread setting"); }
        int campaignThreads = CampaignWork.start(count == 0 ? threads : count);
        if (campaignThreads == 1) System.setProperty("xcore.campaign.status", "off");
        else try {
            group("CampaignPatcher", game, inst, urls);
            System.setProperty("xcore.campaign.status", "on: up to " + campaignThreads + " threads");
        } catch (Throwable e) {
            System.setProperty("xcore.campaign.status", "off: " + e);
        }
        System.out.println("XCORE campaign " + System.getProperty("xcore.campaign.status"));
        try {
            group("GridPatcher", game, inst, urls);
            System.setProperty("xcore.grid.status", "on");
        } catch (Throwable e) {
            System.setProperty("xcore.grid.status", "off: " + e);
        }
        System.out.println("XCORE combat grids " + System.getProperty("xcore.grid.status"));
        try { optional(inst, urls, "RangePatcher", RangeWork.class); }
        catch (Throwable t) { System.err.println("XCORE range adapter unavailable: " + t); }
        try { optional(inst, urls, "ModPatcher", ModWork.class); }
        catch (Throwable t) { System.err.println("XCORE mod adapters unavailable: " + t); }
        GpuRouter.enabled = option(args, "adaptive").equals("1");
        System.setProperty("xcore.gpu.adaptive", Boolean.toString(GpuRouter.enabled));
        try { CombatBatch.gpuThreshold = Math.max(-1, Integer.parseInt(option(args, "combatGpu"))); }
        catch (NumberFormatException e) { System.err.println("XCORE ignoring invalid combat GPU threshold"); }
        System.setProperty("xcore.gpu.combat.threshold", Integer.toString(CombatBatch.gpuThreshold));
        try { GpuWork.start(option(args, "gpu").equals("1")); }
        catch (Throwable t) { System.err.println("XCORE GPU unavailable: " + t); }
    }

    /** Stop just the AI transformer. Retransform in one operation so a failure cannot restore half the group. */
    private static void undoCombat(Instrumentation inst, ClassFileTransformer patcher, Map<String, Object> shared) {
        shared.put("rollback", true);
        try {
            Set<?> done = (Set<?>) shared.get("patched");
            List<Class<?>> restore = new ArrayList<>();
            for (Class<?> c : inst.getAllLoadedClasses()) {
                if (c.getClassLoader() == shared.get("loader") && done.contains(c.getName().replace('.', '/'))) restore.add(c);
            }
            inst.retransformClasses(restore.toArray(Class<?>[]::new));
            inst.removeTransformer(patcher);
        } catch (Throwable t) {
            // The old hooks may still run on the game thread. Keep future scratch access consistent with them.
            shared.remove("rollback");
            shared.put("rollbackError", t.toString());
            System.err.println("XCORE combat AI rollback failed: " + t);
        }
    }

    private static String option(String args, String name) {
        for (String p : args.split(",")) if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        return "0";
    }

    static ClassFileTransformer transformer(String name, URL[] urls, Map<String, Object> state) throws Exception {
        return (ClassFileTransformer) new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())
            .loadClass("xcore.patch." + name).getConstructor(Map.class).newInstance(state);
    }

    // Do not load optional mod classes. Handle either order of library and agent initialization.
    private static void optional(Instrumentation inst, URL[] urls, String name, Class<?> bridge) throws Exception {
        Map<String, Object> state = new HashMap<>();
        state.put("bridge", bridge);
        state.put("trade", TradeWork.class);
        ClassFileTransformer patch = transformer(name, urls, state);
        Set<?> names = (Set<?>)state.get("targets");
        inst.addTransformer(patch, true);
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (!names.contains(c.getName().replace('.', '/')) || !inst.isModifiableClass(c)) continue;
            try { inst.retransformClasses(c); }
            catch (Exception | LinkageError e) {
                String key = bridge == RangeWork.class ? "xcore.range." + c.getSimpleName()
                        : "xcore.mod." + c.getName().replace('.', '/');
                System.setProperty(key, "off");
                System.err.println("XCORE adapter skipped " + c.getName() + " " + e);
            }
        }
    }

    // Each group can roll back independently of the combat AI and Jobs API.
    private static void group(String name, ClassLoader game, Instrumentation inst, URL[] urls) throws Exception {
        Map<String, Object> state = new java.util.concurrent.ConcurrentHashMap<>();
        ClassFileTransformer patch = transformer(name, urls, state);
        Set<?> targets = (Set<?>) state.get("targets");
        List<Class<?>> classes = new ArrayList<>();
        for (Object target : targets) classes.add(Class.forName(target.toString().replace('/', '.'), false, game));
        Class<?>[] all = classes.toArray(Class<?>[]::new);
        state.put("loader", all[0].getClassLoader());
        inst.addTransformer(patch, true);
        try {
            for (boolean apply : new boolean[]{false, true}) {
                ((Set<?>) state.get("done")).clear();
                if (apply) state.put("apply", true);
                inst.retransformClasses(all);
                if (state.containsKey("error")) throw new IllegalStateException(state.get("error").toString());
                if (!targets.equals(state.get("done"))) throw new IllegalStateException("missing classes for " + name);
            }
        } catch (Throwable t) {
            inst.removeTransformer(patch);
            if (state.containsKey("apply")) inst.retransformClasses(all);
            throw t;
        }
    }

    static java.lang.invoke.MethodHandle search(Class<?> c, String name) throws Exception {
        for (Method m : c.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == 0 && m.getReturnType() == void.class) {
            m.setAccessible(true);
            return java.lang.invoke.MethodHandles.lookup().unreflect(m).asType(java.lang.invoke.MethodType.methodType(void.class, Object.class));
        }
        throw new IllegalStateException("this game version is not supported (weapon targeting)");
    }

    static void check(Map<String, Object> shared, boolean attack) {
        if (shared.get("error") != null) throw new IllegalStateException("this game version is not supported (" + shared.get("error") + ")");
        Set<?> done = (Set<?>) shared.get("patched");
        for (String t : TARGETS) if ((attack || !t.equals(ATTACK)) && !done.contains(t.replace('.', '/'))) throw new IllegalStateException("could not patch " + t);
    }

    /** The class is already initialized, so carry its current values over to the per-thread copies. */
    static void copyScratch(Map<?, ?> slots, Class<?> c) throws Exception {
        for (Field f : c.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers())) continue;
            Integer slot = (Integer) slots.get(c.getName().replace('.', '/') + "." + f.getName() + (f.getType() == float.class ? "F" : f.getType() == boolean.class ? "Z" : "?"));
            if (slot == null) continue;
            f.setAccessible(true);
            if (f.getType() == float.class) Local.INITIAL.f[slot] = f.getFloat(null); else Local.INITIAL.z[slot] = f.getBoolean(null);
        }
    }
}
