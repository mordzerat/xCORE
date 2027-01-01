package xcore;

import com.fs.starfarer.api.*;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatUIAPI;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;
import lunalib.backend.ui.settings.LunaSettingsLoader;
import lunalib.lunaSettings.LunaSettings;
import org.json.JSONObject;

/** Exercise the shipped LunaLib and LazyLib classes with an in-memory Starsector common folder. */
public class LunaConfigTest {
    private static final String VERSION = "0.98.5a-RC10";
    private static final Map<String, String> files = new HashMap<>();
    private static final List<String> messages = new ArrayList<>();

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static void setup() {
        var spec = stub(ModSpecAPI.class, (p, m, a) -> {
            assert m.getName().equals("getId");
            return "xcore";
        });
        var mods = stub(ModManagerAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getModSpec" -> spec;
            case "getEnabledModsCopy" -> List.of(spec);
            case "isModEnabled" -> a[0].equals("lunalib");
            default -> throw new AssertionError(m);
        });
        Global.setSettings(stub(SettingsAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getModManager" -> mods;
            case "getGameVersion" -> VERSION;
            case "getCurrentState" -> GameState.COMBAT;
            case "getInt" -> switch ((String) a[0]) {
                case "xcoreThreads" -> 6;
                case "xcoreThreadLimit" -> 8;
                case "xcoreCampaignThreads" -> 4;
                case "xcoreJobThreads" -> 2;
                case "xcoreStaggerFrames" -> 4;
                default -> throw new AssertionError(a[0]);
            };
            case "getBoolean" -> false;
            case "loadCSV" -> throw new IOException("No CSV for dynamic settings");
            case "loadJSON" -> new JSONObject();
            case "readTextFileFromCommon" -> {
                if (!files.containsKey(a[0])) throw new IOException("First launch");
                yield files.get(a[0]);
            }
            case "writeTextFileToCommon" -> {
                files.put((String) a[0], (String) a[1]);
                yield null;
            }
            default -> throw new AssertionError(m);
        }));
        var ui = stub(CombatUIAPI.class, (p, m, a) -> {
            assert m.getName().equals("addMessage");
            messages.add((String) ((Object[]) a[1])[1]);
            return null;
        });
        Global.setCombatEngine(stub(CombatEngineAPI.class, (p, m, a) -> {
            assert m.getName().equals("getCombatUI");
            return ui;
        }));
        System.setProperty("xcore.status", "on: test");
    }

    private static void save(Object... changes) throws Exception {
        var data = LunaSettingsLoader.getSettings().get("xcore");
        for (int i = 0; i < changes.length; i += 2) data.put((String) changes[i], changes[i + 1]);
        data.save();
        LunaSettings.reportSettingsChanged("xcore");
    }

    private static void checkControls() {
        var values = new HashMap<String, Object>();
        values.put("xcoreThreadMode", "Adaptive");
        values.put("xcoreCampaignMode", "Inherit");
        values.put("xcoreGpu", true);
        values.put("xcoreJobMode", "Automatic");
        assert !LunaMenu.enabled("xcoreThreads", values);
        assert !LunaMenu.enabled("xcoreCampaignThreads", values);
        assert !LunaMenu.enabled("xcoreThreadLimit", values);
        assert !LunaMenu.enabled("xcoreJobThreads", values);
        assert LunaMenu.enabled("xcoreCombatJobs", values);
        assert LunaMenu.enabled("xcoreAdaptiveGpu", values);
        assert LunaMenu.enabled("xcoreStagger", values) && !LunaMenu.enabled("xcoreStaggerFrames", values);
        values.put("xcoreStagger", true);
        assert LunaMenu.enabled("xcoreStaggerFrames", values);
        assert LunaMenu.enabled("xcoreMarketTurns", values);
        values.put("xcoreGpu", false);
        assert !LunaMenu.enabled("xcoreAdaptiveGpu", values);
        values.put("xcoreJobMode", "Off");
        assert !LunaMenu.enabled("xcoreCombatJobs", values);
        values.put("xcoreJobMode", "Limited");
        values.put("xcoreThreadMode", "Fixed");
        values.put("xcoreCampaignMode", "Fixed");
        values.put("xcoreLimitEnabled", true);
        values.put("xcoreThreadLimit", 8);
        for (String id : List.of("xcoreThreads", "xcoreCampaignThreads", "xcoreThreadLimit", "xcoreJobThreads")) {
            assert LunaMenu.enabled(id, values);
        }
        values.put("xcoreThreadLimit", 1);
        assert LunaMenu.enabled("xcoreThreadLimit", values) && LunaMenu.enabled("xcoreLimitEnabled", values);
        assert !LunaMenu.enabled("xcoreCampaignMode", values) && !LunaMenu.enabled("xcoreGpu", values);
        assert !LunaMenu.enabled("xcoreStagger", values) && !LunaMenu.enabled("xcoreStaggerFrames", values);
        values.put("xcoreThreadMode", "Off");
        assert !LunaMenu.enabled("xcoreThreadLimit", values) && !LunaMenu.enabled("xcoreJobMode", values);
        assert LunaMenu.enabled("xcoreThreadMode", values) && LunaMenu.enabled("xcoreShowStatus", values);
    }

    public static void main(String[] args) throws Exception {
        setup();
        checkControls();
        if (args.length > 0 && args[0].equals("standalone")) {
            assert XCoreSettings.current().threads() == 6;
            assert "0".equals(System.getProperty("xcore.stagger"));
            assert LunaSettingsLoader.getSettingsData().stream().noneMatch(f -> "Combat visuals".equals(f.getTab()));
            assert System.getProperty("fr.detail.menu") == null;
            System.out.println("Standalone LunaConfigTest passed");
            return;
        }
        System.setProperty("fr.detail.supported", "true");
        System.setProperty("fr.detail.auto.supported", "true");
        int processors = Runtime.getRuntime().availableProcessors();
        if (processors == 1) LunaSettingsLoader.INSTANCE.load(); // Exercise both mod load orders.
        var active = XCoreSettings.current();
        assert files.keySet().equals(Set.of("LunaSettings/xcore.json"));
        assert active.agentOptions(VERSION).equals("threads=6,campaign=4,limit=8,gpu=0,adaptive=0");
        assert active.agentOptions("unknown").contains("campaign=1,");
        assert active.jobThreads() == 2 && !active.combatJobs() && !active.showStatus().getAsBoolean();
        var tabs = new LinkedHashSet<String>();
        var ids = new HashSet<String>();
        for (var field : LunaSettingsLoader.getSettingsData()) {
            tabs.add(field.getTab());
            assert ids.add(field.getFieldID());
            if (field.getFieldType().equals("Int")) {
                int value = (int) field.getDefaultValue();
                assert field.getMinValue() < field.getMaxValue();
                assert field.getMinValue() <= value && value <= field.getMaxValue();
            }
        }
        assert List.copyOf(tabs).equals(List.of("CPU", "GPU", "Background jobs", "Interface", "Combat visuals"));
        assert "ULTRA".equals(System.getProperty("fr.detail.menu"));
        assert "12,16".equals(System.getProperty("fr.detail.auto.menu"));
        save("xcoreAutoLow", 20, "xcoreAutoHigh", 18);
        assert "20,21".equals(System.getProperty("fr.detail.auto.menu"));
        save("xcoreAutoDetail", false);
        assert "off".equals(System.getProperty("fr.detail.auto.menu"));
        for (String id : List.of("xcoreAutoDetail", "xcoreAutoLow", "xcoreAutoHigh")) {
            assert LunaMenu.enabled(id, Map.of("xcoreDetail", "ULTRA", "xcoreAutoDetail", true));
            assert !LunaMenu.enabled(id, Map.of("xcoreDetail", "PERFORMANCE", "xcoreAutoDetail", true));
        }
        assert !LunaMenu.enabled("xcoreAutoLow", Map.of("xcoreDetail", "ULTRA", "xcoreAutoDetail", false));
        assert !Boolean.getBoolean("fr.hud.menu.campaign") && Boolean.getBoolean("fr.hud.menu.combat");
        assert "0".equals(System.getProperty("xcore.stagger"));
        save("xcoreStagger", true);
        assert "4".equals(System.getProperty("xcore.stagger"));
        save("xcoreStaggerFrames", 6);
        assert "6".equals(System.getProperty("xcore.stagger"));
        save("xcoreStaggerFrames", 60);
        assert "6".equals(System.getProperty("xcore.stagger"));
        save("xcoreStagger", false);
        assert "0".equals(System.getProperty("xcore.stagger"));
        assert "0".equals(System.getProperty("xcore.marketTurns"));
        save("xcoreMarketTurns", true);
        assert "6".equals(System.getProperty("xcore.marketTurns"));
        save("xcoreMarketTurns", false);
        assert "0".equals(System.getProperty("xcore.marketTurns"));
        save("xcoreHudCampaign", true, "xcoreHudCombat", false, "xcoreHudHardware", true);
        assert Boolean.getBoolean("fr.hud.menu.campaign") && !Boolean.getBoolean("fr.hud.menu.combat");
        assert Boolean.getBoolean("fr.hud.menu.hardware");
        for (String id : List.of("xcoreTargetFps", "xcoreParticles", "xcoreFighterDetail", "xcoreDebris")) {
            assert LunaMenu.enabled(id, Map.of("xcoreDetail", "CUSTOM"));
            assert !LunaMenu.enabled(id, Map.of("xcoreDetail", "PERFORMANCE"));
            assert !LunaMenu.enabled(id, Map.of("xcoreDetail", "ULTRA"));
        }
        save("xcoreDetail", "PERFORMANCE");
        assert "PERFORMANCE,26,10,true,true".equals(System.getProperty("fr.detail.menu"));
        save("xcoreDetail", "CUSTOM", "xcoreTargetFps", 45, "xcoreParticles", 60, "xcoreFighterDetail", false);
        assert "CUSTOM,45,60,false,true".equals(System.getProperty("fr.detail.menu"));
        save("xcoreDetail", "ULTRA");
        assert "ULTRA".equals(System.getProperty("fr.detail.menu"));
        assert LunaSettings.getString("xcore", "xcoreThreadMode").equals("Fixed");

        var status = new XCoreStatus();
        status.init(Global.getCombatEngine());
        status.advance(4, List.of());
        assert messages.isEmpty();
        save("xcoreThreadMode", "Adaptive", "xcoreLimitEnabled", false, "xcoreCampaignMode", "Inherit",
                "xcoreGpu", true, "xcoreAdaptiveGpu", true,
                "xcoreJobMode", "Automatic", "xcoreCombatJobs", true, "xcoreShowStatus", true);
        status.advance(4, List.of());
        assert messages.equals(List.of("xCORE on: test"));
        assert XCoreSettings.current() == active && active.threads() == 6 && !active.combatJobs();
        assert XCoreJobs.trySubmit("disabled", () -> 1, n -> {}, e -> {}).isEmpty();

        // A new launch reads the saved values, even though the original JSON still differs.
        var next = XCoreSettings.load();
        assert next.agentOptions(VERSION).equals("threads=-1,campaign=0,limit=0,gpu=1,adaptive=1");
        assert next.jobThreads() == 0 && next.combatJobs() && next.showStatus().getAsBoolean();
        assert LunaSettingsLoader.getSettingsData().size() == ids.size();
        // LunaLib passes names and descriptions to String.format, so a bare percent sign crashes its menu.
        for (var field : LunaSettingsLoader.getSettingsData()) {
            assert String.format(field.getFieldName()).equals(field.getFieldName()) : field.getFieldName();
            assert String.format(field.getFieldDescription()).equals(field.getFieldDescription()) : field.getFieldDescription();
        }
        save("xcoreThreadMode", "All available", "xcoreCampaignMode", "Off",
                "xcoreJobMode", "Off", "xcoreShowStatus", false);
        System.setProperty("xcore.status", "on: changed");
        status.advance(4, List.of());
        assert messages.size() == 1;
        next = XCoreSettings.load();
        assert next.threads() == 0 && next.campaign() == 1 && next.jobThreads() == -1;
        save("xcoreThreadMode", "Off");
        assert XCoreSettings.load().threads() == 1;
        save("xcoreThreadMode", "Fixed", "xcoreThreads", 1, "xcoreJobMode", "unknown");
        next = XCoreSettings.load();
        assert next.threads() == 6 && next.jobThreads() == 2;
        System.out.println("LunaConfigTest passed with " + processors + " processors");
    }
}
