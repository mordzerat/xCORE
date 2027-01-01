package xcore;

import java.util.HashMap;
import java.util.Map;
import lunalib.backend.ui.components.LunaUIRadioButton;
import lunalib.backend.ui.components.LunaUITextFieldWithSlider;
import lunalib.backend.ui.components.base.LunaUIButton;
import lunalib.backend.ui.settings.LunaSettingsData;
import lunalib.backend.ui.settings.LunaSettingsUIMainPanel;
import lunalib.backend.ui.settings.LunaSettingsUIModsPanel;
import lunalib.backend.ui.settings.LunaSettingsUISettingsPanel;
import lunalib.lunaSettings.LunaSettings;

/** Optional LunaLib 2.1 UI access. Never change field values or keep references to a closed panel. */
final class LunaMenu {
    private static final String MOD = "xcore";

    static void update() {
        if (!LunaSettingsUIMainPanel.Companion.getPanelOpen()) return;
        var selected = LunaSettingsUIModsPanel.Companion.getSelectedMod();
        if (selected == null || !MOD.equals(selected.getId())) return;
        var panel = LunaSettingsUISettingsPanel.Companion;
        var rows = panel.getAddedElements();
        if (rows.isEmpty()) return;

        // CPU choices apply across tabs. Unsaved edits take precedence, then the visible controls.
        var values = new HashMap<String, Object>();
        values.put("xcoreThreadMode", LunaSettings.getString(MOD, "xcoreThreadMode"));
        if (Boolean.getBoolean("fr.detail.supported")) values.put("xcoreDetail", LunaSettings.getString(MOD, "xcoreDetail"));
        values.put("xcoreLimitEnabled", LunaSettings.getBoolean(MOD, "xcoreLimitEnabled"));
        values.put("xcoreThreadLimit", LunaSettings.getInt(MOD, "xcoreThreadLimit"));
        for (var edit : panel.getChangedSettings()) {
            if (MOD.equals(edit.getModID())) values.put(edit.getFieldID(), edit.getData());
        }
        for (var row : rows) {
            if (!(row.getKey() instanceof LunaSettingsData field) || !MOD.equals(field.getModID())) continue;
            Object value = switch (row) {
                case LunaUIRadioButton radio -> radio.getValue();
                case LunaUIButton button -> button.getValue();
                case LunaUITextFieldWithSlider<?> slider -> slider.getValue();
                default -> null;
            };
            if (value != null) values.put(field.getFieldID(), value);
        }
        for (var row : rows) {
            if (!(row.getKey() instanceof LunaSettingsData field) || !MOD.equals(field.getModID())) continue;
            boolean enabled = enabled(field.getFieldID(), values);
            float opacity = enabled ? 1f : 0.45f;
            if (row.getPanel().getOpacity() == opacity) continue;
            // Disable the input area only. The card and its help text stay visible and scrollable.
            row.getUiElement().setForceProcessInput(enabled);
            row.getPanel().setOpacity(opacity);
        }
    }

    static boolean enabled(String id, Map<String, Object> values) {
        Object mode = values.get("xcoreThreadMode");
        boolean on = !"Off".equals(mode);
        boolean capped = Boolean.TRUE.equals(values.get("xcoreLimitEnabled"));
        boolean workers = on && !(capped && Integer.valueOf(1).equals(values.get("xcoreThreadLimit")));
        boolean gpu = workers && Boolean.TRUE.equals(values.get("xcoreGpu"));
        return switch (id) {
            case "xcoreTargetFps", "xcoreParticles", "xcoreFighterDetail", "xcoreDebris" -> "CUSTOM".equals(values.get("xcoreDetail"));
            case "xcoreAutoDetail" -> !"PERFORMANCE".equals(values.get("xcoreDetail"));
            case "xcoreAutoLow", "xcoreAutoHigh" -> !"PERFORMANCE".equals(values.get("xcoreDetail"))
                    && Boolean.TRUE.equals(values.get("xcoreAutoDetail"));
            case "xcoreLimitEnabled" -> on;
            case "xcoreThreadLimit" -> on && capped;
            case "xcoreThreads" -> workers && "Fixed".equals(mode);
            case "xcoreCampaignMode", "xcoreGpu", "xcoreJobMode", "xcoreStagger" -> workers;
            case "xcoreStaggerFrames" -> workers && Boolean.TRUE.equals(values.get("xcoreStagger"));
            case "xcoreCampaignThreads" -> workers && "Fixed".equals(values.get("xcoreCampaignMode"));
            case "xcoreAdaptiveGpu", "xcoreCombatGpuMode" -> gpu;
            case "xcoreCombatGpuThreshold" -> gpu && "Custom".equals(values.get("xcoreCombatGpuMode"));
            case "xcoreJobThreads" -> workers && "Limited".equals(values.get("xcoreJobMode"));
            case "xcoreCombatJobs" -> workers && !"Off".equals(values.get("xcoreJobMode"));
            default -> true;
        };
    }
}
