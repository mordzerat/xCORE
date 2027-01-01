package xcore;

import com.fs.starfarer.api.Global;
import java.util.function.BooleanSupplier;

/** The agent and the job queue must use the same CPU budget, even if jobs start after a settings edit. */
record XCoreSettings(int threads, int limit, int campaign, boolean gpu, boolean adaptiveGpu,
                     int jobThreads, boolean combatJobs, boolean stagger, int staggerFrames, boolean marketTurns, BooleanSupplier showStatus) {
    static final int MIN_STAGGER = 3, MAX_STAGGER = 6;
    private static XCoreSettings active;
    private static boolean lunaMenu;

    static XCoreSettings current() {
        if (active == null) active = load();
        return active;
    }

    static XCoreSettings load() {
        var settings = Global.getSettings();
        boolean status = settings.getBoolean("xcoreShowStatus");
        var defaults = new XCoreSettings(settings.getInt("xcoreThreads"), settings.getInt("xcoreThreadLimit"),
                settings.getInt("xcoreCampaignThreads"), settings.getBoolean("xcoreGpu"),
                settings.getBoolean("xcoreAdaptiveGpu"),
                settings.getInt("xcoreJobThreads"), settings.getBoolean("xcoreCombatJobs"),
                settings.getBoolean("xcoreStagger"), settings.getInt("xcoreStaggerFrames"),
                settings.getBoolean("xcoreMarketTurns"), () -> status);
        publishStagger(defaults.stagger(), defaults.staggerFrames());
        publishMarkets(defaults.marketTurns());
        try {
            if (settings.getModManager().isModEnabled("lunalib")) {
                var configured = LunaConfig.load(defaults);
                lunaMenu = true;
                return configured;
            }
        } catch (Exception | LinkageError e) {
            Global.getLogger(XCoreSettings.class).warn("xCORE could not load LunaSettings, using settings.json", e);
        }
        return defaults;
    }

    static void updateMenu() {
        if (!lunaMenu) return;
        try {
            LunaMenu.update();
        } catch (RuntimeException | LinkageError e) {
            // Changes to LunaLib's UI should leave the standard settings menu usable.
            lunaMenu = false;
            Global.getLogger(XCoreSettings.class).warn("xCORE could not dim inactive LunaSettings controls", e);
        }
    }

    /** The agent reads this before every AI pass, and the carrier benchmark before it deploys. */
    static void publishStagger(boolean on, int frames) {
        System.setProperty("xcore.stagger", Integer.toString(on ? Math.clamp(frames, MIN_STAGGER, MAX_STAGGER) : 0));
    }

    /** The agent reads this on every campaign step. */
    static void publishMarkets(boolean on) { System.setProperty("xcore.marketTurns", on ? "6" : "0"); }

    String agentOptions(String version) {
        return "threads=" + threads + ",campaign=" + ("0.98.5a-RC10".equals(version) ? campaign : 1)
                + ",limit=" + limit + ",gpu=" + (gpu ? 1 : 0)
                + ",adaptive=" + (adaptiveGpu ? 1 : 0);
    }
}
