package xcore;

import com.fs.starfarer.api.Global;
import java.util.function.BooleanSupplier;

/** The agent and the job queue must use the same CPU budget, even if jobs start after a settings edit. */
record XCoreSettings(int threads, int limit, int campaign, boolean cuda, boolean adaptiveCuda,
                     int combatCuda, int jobThreads, boolean combatJobs, BooleanSupplier showStatus) {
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
                settings.getInt("xcoreCampaignThreads"), settings.getBoolean("xcoreCuda"),
                settings.getBoolean("xcoreAdaptiveCuda"), settings.getInt("xcoreCombatCudaThreshold"),
                settings.getInt("xcoreJobThreads"), settings.getBoolean("xcoreCombatJobs"), () -> status);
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

    String agentOptions(String version) {
        return "threads=" + threads + ",campaign=" + ("0.98.5a-RC10".equals(version) ? campaign : 1)
                + ",limit=" + limit + ",cuda=" + (cuda ? 1 : 0) + ",combatCuda=" + combatCuda
                + ",adaptive=" + (adaptiveCuda ? 1 : 0);
    }
}
