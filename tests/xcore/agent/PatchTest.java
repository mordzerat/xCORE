package xcore.agent;

import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.MutableStat;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.concurrent.*;
import javax.management.ObjectName;

/** Loads the agent the way the mod does, patches the installed game's classes and checks how the patched ones behave. */
public class PatchTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        String jar = new File(a[0]).getAbsolutePath().replace('\\', '/');
        ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "jvmtiAgentLoad",
            new Object[]{new String[]{"\"" + jar + "=threads=4\""}}, new String[]{String[].class.getName()});
        String status = System.getProperty("xcore.status");
        int count = Math.min(4, Runtime.getRuntime().availableProcessors());
        if (count == 1) {
            check(status != null && status.startsWith("off:"), "single CPU fallback");
            return;
        }
        check(status != null && status.startsWith("on: " + count + " threads"), "status " + status);
        check(("on: up to " + count + " threads").equals(System.getProperty("xcore.campaign.status")), "campaign patches");

        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            ShipwideAIFlags flags = new ShipwideAIFlags();
            Object target = new Object();
            flags.setFlag(AIFlags.MANEUVER_TARGET, 5f, target);
            View.running = true;
            View.begin(new Object(), null);
            check(flags.hasFlag(AIFlags.MANEUVER_TARGET), "flag is set");
            other.submit(() -> { View.begin(new Object(), null); flags.removeFlag(AIFlags.MANEUVER_TARGET); }).get();
            check(flags.hasFlag(AIFlags.MANEUVER_TARGET) && flags.getCustom(AIFlags.MANEUVER_TARGET) == target, "another ship's change waits until the next turn");
            View.begin(new Object(), null);
            check(!flags.hasFlag(AIFlags.MANEUVER_TARGET) && flags.getCustom(AIFlags.MANEUVER_TARGET) == null, "and is visible then");
            flags.setFlag(AIFlags.MANEUVER_TARGET, 5f, target);
            check(flags.hasFlag(AIFlags.MANEUVER_TARGET) && flags.getCustom(AIFlags.MANEUVER_TARGET) == target, "own changes are visible at once");
            View.running = false;

            // Many threads reading a cached stat while it changes must only ever see values it really had.
            MutableStat stat = new MutableStat(100f);
            ExecutorService many = Executors.newFixedThreadPool(4);
            Future<?>[] jobs = new Future<?>[4];
            for (int t = 0; t < 4; t++) {
                int id = t;
                jobs[t] = many.submit(() -> {
                    for (int i = 0; i < 200000; i++) {
                        if (id == 0) { if (i % 2 == 0) stat.modifyFlat("x", 50f); else stat.unmodify("x"); }
                        float v = stat.getModifiedValue();
                        if (v != 100f && v != 150f) throw new AssertionError("stat read as " + v);
                    }
                });
            }
            for (Future<?> j : jobs) j.get();
            many.shutdown();
        } finally { other.shutdownNow(); }
        System.out.println("PatchTest passed");
    }
}
