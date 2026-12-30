package xcore;

import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import java.lang.management.ManagementFactory;
import javax.management.ObjectName;

public class XCorePlugin extends BaseModPlugin {
    @Override public void onApplicationLoad() { start(); }

    @Override public void onGameLoad(boolean newGame) { installJobs(); }
    @Override public void onDevModeF8Reload() { installJobs(); }

    private static void installJobs() {
        XCoreJobs.reset();
        var sector = Global.getSector();
        if (sector == null) return;
        sector.removeTransientScriptsOfClass(CampaignJobs.class);
        sector.addTransientScript(new CampaignJobs());
    }

    private static final class CampaignJobs implements EveryFrameScript {
        @Override public boolean isDone() { return false; }
        @Override public boolean runWhilePaused() { return true; }
        @Override public void advance(float amount) { XCoreJobs.advance(GameState.CAMPAIGN); }
    }

    /** Safe to call more than once. Also called from battles, because start-up caching mods can skip onApplicationLoad. */
    static void start() {
        if (System.getProperty("xcore.status") != null) return;
        try {
            int threads = Global.getSettings().getInt("xcoreThreads");
            String jar = Global.getSettings().getModManager().getModSpec("xcore").getPath() + "/agent/xCORE-agent.jar";
            Object reply = ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "jvmtiAgentLoad",
                new Object[]{new String[]{"\"" + jar.replace('\\', '/') + "=threads=" + threads + "\""}}, new String[]{String[].class.getName()});
            if (System.getProperty("xcore.status") == null) System.setProperty("xcore.status", "off: Java refused to load it (" + String.valueOf(reply).trim() + ")");
        } catch (Throwable t) {
            Global.getLogger(XCorePlugin.class).error("xCORE could not start", t);
            System.setProperty("xcore.status", "off: could not start (" + t + ")");
        }
        Global.getLogger(XCorePlugin.class).info("xCORE " + System.getProperty("xcore.status"));
    }
}
