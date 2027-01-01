package xcore;

import lunalib.lunaSettings.LunaSettings;
import lunalib.lunaSettings.LunaSettingsListener;
import static lunalib.lunaSettings.LunaSettings.SettingsCreator.*;

/** Only linked when LunaLib is enabled. LunaSettings fills missing fields from the player's JSON settings. */
final class LunaConfig {
    private static final String MOD = "xcore";
    private static final String JOBS = "Background jobs";

    static XCoreSettings load(XCoreSettings defaults) {
        int processors = Runtime.getRuntime().availableProcessors();
        int half = Math.max(2, Math.ceilDiv(processors, 2));
        for (String tab : new String[]{"CPU", "GPU", JOBS}) {
            addText(MOD, "xcoreRestart" + tab.replace(" ", ""), "[Restart Starsector] to apply changes on this tab.", tab);
        }

        int threads = defaults.threads();
        addRadio(MOD, "xcoreThreadMode", "Combat AI",
                "[Adaptive] starts at half the CPU budget or the full budget in crowded fights. [Off] disables combat and campaign patches, jobs and GPU work.",
                switch (threads) { case -1 -> "Adaptive"; case 0 -> "All available"; case 1 -> "Off"; default -> "Fixed"; },
                "Adaptive,All available,Fixed,Off", "CPU");
        number("xcoreThreads", "Fixed combat threads", "Used only in [Fixed] mode. Counts include the game thread.",
                threads >= 2 ? threads : half, 2, processors, "CPU");
        addBoolean(MOD, "xcoreLimitEnabled", "Limit total CPU threads",
                "Without a limit, xCORE can use all " + processors + " logical processors reported by Java.", defaults.limit() > 0, "CPU");
        number("xcoreThreadLimit", "Total thread limit",
                "Used only when the limit is enabled. Includes the game thread, workers and jobs. A limit of one disables xCORE.",
                defaults.limit() > 0 ? defaults.limit() : processors, 1, processors, "CPU");
        addBoolean(MOD, "xcoreStagger", "Stagger heavy AI work",
                "In large battles, spread target and threat evaluations over several combat updates. Ships still steer, shield and fire on every update. Applies when you save.",
                defaults.stagger(), "CPU");
        number("xcoreStaggerFrames", "Stagger over updates",
                "Higher is smoother and makes ships notice new targets slightly later, at most 0.17 s at 6. Applies when you save.",
                Math.clamp(defaults.staggerFrames(), XCoreSettings.MIN_STAGGER, XCoreSettings.MAX_STAGGER),
                XCoreSettings.MIN_STAGGER, XCoreSettings.MAX_STAGGER, "CPU");
        int campaign = defaults.campaign();
        addRadio(MOD, "xcoreCampaignMode", "Campaign calculations",
                "[Inherit] follows the combat limit. With adaptive combat AI the full CPU budget is available. [Off] disables campaign patches.",
                campaign == 0 ? "Inherit" : campaign == 1 ? "Off" : "Fixed", "Inherit,Fixed,Off", "CPU");
        number("xcoreCampaignThreads", "Fixed campaign threads", "Used only in [Fixed] mode, within the total CPU budget.",
                campaign >= 2 ? campaign : Math.max(2, processors), 2, processors, "CPU");

        addBoolean(MOD, "xcoreGpu", "Use the GPU",
                "Run supported calculations on your graphics card through OpenCL. The CPU takes over when no suitable card is found.", defaults.gpu(), "GPU");
        addBoolean(MOD, "xcoreAdaptiveGpu", "Adaptive GPU routing",
                "Learn which batches run faster on the GPU. Disable to use fixed thresholds.", defaults.adaptiveGpu(), "GPU");
        int threshold = defaults.combatGpu();
        addRadio(MOD, "xcoreCombatGpuMode", "Combat GPU threshold",
                "[Follow routing] uses the routing setting above. [Classic] requires 2,048 grid objects or 4,096 range candidates.",
                threshold < 0 ? "Follow routing" : threshold == 0 ? "Classic" : "Custom", "Follow routing,Classic,Custom", "GPU");
        number("xcoreCombatGpuThreshold", "Custom minimum batch size",
                "Used only in [Custom] mode for combat grids and range searches. Smaller batches stay on the CPU.",
                threshold > 0 ? threshold : 4096, 1, 65536, "GPU");

        int jobs = defaults.jobThreads();
        addRadio(MOD, "xcoreJobMode", "Background jobs",
                "[Automatic] shares spare CPU capacity with other mods. One thread stays available for the game.",
                jobs < 0 ? "Off" : jobs == 0 ? "Automatic" : "Limited", "Automatic,Limited,Off", JOBS);
        number("xcoreJobThreads", "Worker limit", "Used only in [Limited] mode. The total CPU budget still applies.",
                jobs > 0 ? jobs : Math.clamp(processors - 1, 1, 64), 1, 64, JOBS);
        addBoolean(MOD, "xcoreCombatJobs", "Allow jobs in combat",
                "Allow one background worker during battles when jobs are enabled.", defaults.combatJobs(), JOBS);
        boolean status = defaults.showStatus().getAsBoolean();
        addBoolean(MOD, "xcoreShowStatus", "Show combat status",
                "Show the active thread count or why xCORE is off. Applies when you save these settings.", status, "Interface");
        if (Boolean.getBoolean("fr.detail.supported")) visualSettings();
        refresh(MOD);
        publishVisuals();
        publishStagger(defaults.stagger(), defaults.staggerFrames());

        return configured(defaults, threads, campaign, threshold, jobs, status);
    }

    private static void visualSettings() {
        addBoolean(MOD, "xcoreHudCombat", "Show FPS / Idle in combat",
                "Show the counter and any hardware readings during battle.", true, "Interface");
        addBoolean(MOD, "xcoreHudCampaign", "Show FPS / Idle in campaign",
                "Turn this off to hide the entire counter while exploring the sector.", false, "Interface");
        addBoolean(MOD, "xcoreHudHardware", "Show CPU and GPU readings",
                "Add per-processor load, GPU use and VRAM to the visible FPS counter on Windows.",
                Boolean.getBoolean("fr.hud"), "Interface");
        String tab = "Combat visuals";
        addText(MOD, "xcoreDetailHelp", "Requires the Fast Rendering fork. Saves apply to combat visuals only.", tab);
        addRadio(MOD, "xcoreDetail", "Visual preset",
                "[ULTRA] keeps full detail. [PERFORMANCE] targets 26 FPS with the strongest reductions, including no new engine trails. [CUSTOM] uses the controls below.",
                "ULTRA", "CUSTOM,PERFORMANCE,ULTRA", tab);
        if (Boolean.getBoolean("fr.detail.auto.supported")) {
            addBoolean(MOD, "xcoreAutoDetail", "Switch to PERFORMANCE when slow",
                    "In battles that stay below the first frame rate, use PERFORMANCE until they stay above the second. Then your preset returns.", true, tab);
            number("xcoreAutoLow", "Switch below (FPS)", "Applies after about a second below this frame rate.", 12, 5, 60, tab);
            number("xcoreAutoHigh", "Return above (FPS)",
                    "Applies after about five seconds above this frame rate, and later if your preset was too slow last time.", 16, 6, 90, tab);
        }
        number("xcoreTargetFps", "Target FPS", "Reduce cosmetic detail below this frame rate and restore it as performance recovers.",
                26, 15, 120, tab);
        number("xcoreParticles", "Minimum particles (%)", "Lowest share of cosmetic smoke, glow and trail particles to draw.",
                50, 10, 100, tab);
        addBoolean(MOD, "xcoreFighterDetail", "Simplify distant fighters", "Hide small additive fighter effects when zoomed out under load.", true, tab);
        addBoolean(MOD, "xcoreDebris", "Reduce debris", "Hide cosmetic debris during heavy slowdowns.", true, tab);
    }

    private static XCoreSettings configured(XCoreSettings defaults, int threads, int campaign, int threshold, int jobs, boolean status) {
        var settings = new XCoreSettings(
                switch (LunaSettings.getString(MOD, "xcoreThreadMode")) {
                    case "Adaptive" -> -1;
                    case "All available" -> 0;
                    case "Off" -> 1;
                    case "Fixed" -> number("xcoreThreads", 2, threads);
                    case null, default -> threads;
                },
                flag("xcoreLimitEnabled", defaults.limit() > 0) ? number("xcoreThreadLimit", 1, defaults.limit()) : 0,
                switch (LunaSettings.getString(MOD, "xcoreCampaignMode")) {
                    case "Inherit" -> 0;
                    case "Off" -> 1;
                    case "Fixed" -> number("xcoreCampaignThreads", 2, campaign);
                    case null, default -> campaign;
                },
                flag("xcoreGpu", defaults.gpu()), flag("xcoreAdaptiveGpu", defaults.adaptiveGpu()),
                switch (LunaSettings.getString(MOD, "xcoreCombatGpuMode")) {
                    case "Follow routing" -> -1;
                    case "Classic" -> 0;
                    case "Custom" -> number("xcoreCombatGpuThreshold", 1, threshold);
                    case null, default -> threshold;
                },
                switch (LunaSettings.getString(MOD, "xcoreJobMode")) {
                    case "Automatic" -> 0;
                    case "Off" -> -1;
                    case "Limited" -> number("xcoreJobThreads", 1, jobs);
                    case null, default -> jobs;
                },
                flag("xcoreCombatJobs", defaults.combatJobs()),
                flag("xcoreStagger", defaults.stagger()), number("xcoreStaggerFrames", XCoreSettings.MIN_STAGGER, defaults.staggerFrames()),
                () -> flag("xcoreShowStatus", status));
        if (!LunaSettings.hasSettingsListenerOfClass(StatusListener.class)) {
            LunaSettings.addSettingsListener(new StatusListener(status, defaults.stagger(), defaults.staggerFrames()));
        }
        return settings;
    }

    private static void number(String id, String name, String help, int value, int min, int max, String tab) {
        // LunaLib sliders need a nonzero range. Preserve larger limits imported from settings.json.
        addInt(MOD, id, name, help, value, min, Math.max(value, Math.max(min + 1, max)), tab);
    }

    private static int number(String id, int min, int fallback) {
        Integer value = LunaSettings.getInt(MOD, id);
        return value == null || value < min ? fallback : value;
    }

    private static boolean flag(String id, boolean fallback) {
        Boolean value = LunaSettings.getBoolean(MOD, id);
        return value == null ? fallback : value;
    }

    private static void publishStagger(boolean on, int frames) {
        XCoreSettings.publishStagger(flag("xcoreStagger", on), number("xcoreStaggerFrames", XCoreSettings.MIN_STAGGER, frames));
    }

    private static void publishVisuals() {
        if (!Boolean.getBoolean("fr.detail.supported")) return;
        System.setProperty("fr.hud.menu.combat", Boolean.toString(flag("xcoreHudCombat", true)));
        System.setProperty("fr.hud.menu.campaign", Boolean.toString(flag("xcoreHudCampaign", false)));
        System.setProperty("fr.hud.menu.hardware", Boolean.toString(flag("xcoreHudHardware", Boolean.getBoolean("fr.hud"))));
        String preset = LunaSettings.getString(MOD, "xcoreDetail");
        String detail = switch (preset) {
            case "PERFORMANCE" -> "PERFORMANCE,26,10,true,true";
            case "CUSTOM" -> "CUSTOM," + Math.min(120, number("xcoreTargetFps", 15, 26)) + ","
                    + Math.min(100, number("xcoreParticles", 10, 50)) + "," + flag("xcoreFighterDetail", true)
                    + "," + flag("xcoreDebris", true);
            case null, default -> "ULTRA";
        };
        System.setProperty("fr.detail.menu", detail);
        if (!Boolean.getBoolean("fr.detail.auto.supported")) return;
        int low = Math.min(60, number("xcoreAutoLow", 5, 12));
        System.setProperty("fr.detail.auto.menu", flag("xcoreAutoDetail", true)
                ? low + "," + Math.max(low + 1, number("xcoreAutoHigh", 6, 16)) : "off");
    }

    private record StatusListener(boolean fallback, boolean stagger, int frames) implements LunaSettingsListener {
        @Override public void settingsChanged(String modID) {
            if (MOD.equals(modID)) {
                XCoreStatus.setEnabled(flag("xcoreShowStatus", fallback));
                publishVisuals();
                publishStagger(stagger, frames);
            }
        }
    }
}
