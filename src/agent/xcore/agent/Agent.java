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
    static final String C = "com.fs.starfarer.combat.", API = "com.fs.starfarer.api.combat.", SCRATCH = C + "ai.N";
    static final String[] TARGETS = {C + "CombatEngine", C + "tasks.CombatTaskManager", SCRATCH, API + "MutableStat",
        API + "StatBonus", API + "ShipwideAIFlags", "com.fs.util.container.repo.ObjectRepository",
        "com.fs.starfarer.campaign.fleet.FleetMember", "com.fs.starfarer.loading.specs.HullVariantSpec", C + "ai.O00O", C + "E.G$o", C + "entities.Ship",
        C + "ai.BasicShipAI", C + "ai.FighterAI", C + "ai.movement.maneuvers.oooO"};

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
            try { classes.add(Class.forName(t, t.equals(SCRATCH), game)); }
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
        // ASM lives in its own class loader so it cannot clash with other mods.
        ClassFileTransformer patcher = (ClassFileTransformer) new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())
            .loadClass("xcore.patch.Patcher").getConstructor(Map.class).newInstance(shared);
        Class<?>[] all = classes.toArray(new Class<?>[0]);
        inst.addTransformer(patcher, true);
        boolean ok = false;
        try {
            inst.retransformClasses(all);                       // check only
            check(shared);
            copyScratch((Map<?, ?>) shared.get("slots"), Class.forName(SCRATCH, true, game));
            AiPass.search = search(Class.forName(C + "ai.O00O", false, game), (String) shared.get("search"));
            shared.put("apply", true);
            inst.retransformClasses(all);
            check(shared);
            ok = true;
        } finally {
            if (!ok) {
                inst.removeTransformer(patcher);
                if (shared.containsKey("apply")) inst.retransformClasses(all);
            }
        }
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
        System.setProperty("xcore.cuda.adaptive", Boolean.toString(GpuRouter.enabled));
        try { CombatBatch.cudaThreshold = Math.max(-1, Integer.parseInt(option(args, "combatCuda"))); }
        catch (NumberFormatException e) { System.err.println("XCORE ignoring invalid combat CUDA threshold"); }
        System.setProperty("xcore.cuda.combat.threshold", Integer.toString(CombatBatch.cudaThreshold));
        try { CudaWork.start(option(args, "cuda").equals("1")); }
        catch (Throwable t) { System.err.println("XCORE CUDA unavailable: " + t); }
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

    static void check(Map<String, Object> shared) {
        if (shared.get("error") != null) throw new IllegalStateException("this game version is not supported (" + shared.get("error") + ")");
        Set<?> done = (Set<?>) shared.get("patched");
        for (String t : TARGETS) if (!done.contains(t.replace('.', '/'))) throw new IllegalStateException("could not patch " + t);
    }

    /** The class is already initialized, so carry its current values over to the per-thread copies. */
    static void copyScratch(Map<?, ?> slots, Class<?> c) throws Exception {
        for (Field f : c.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers())) continue;
            Integer slot = (Integer) slots.get(f.getName() + (f.getType() == float.class ? "F" : f.getType() == boolean.class ? "Z" : "?"));
            if (slot == null) continue;
            f.setAccessible(true);
            if (f.getType() == float.class) AiPass.INITIAL.f[slot] = f.getFloat(null); else AiPass.INITIAL.z[slot] = f.getBoolean(null);
        }
    }
}
