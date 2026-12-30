package xcore;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.input.InputEventAPI;
import java.awt.Color;
import java.util.List;

/** Tells the player, once per change, how many threads are in use or why xCORE is off. */
public class XCoreStatus extends BaseEveryFrameCombatPlugin {
    private static String logged = "", shown = "", problem = "";
    private float wait = 3;

    @Override public void init(CombatEngineAPI engine) { XCorePlugin.start(); }

    @Override public void advance(float amount, List<InputEventAPI> events) {
        XCoreJobs.advance(GameState.COMBAT);
        String s = System.getProperty("xcore.status", "off");
        if (!s.equals(logged)) { logged = s; Global.getLogger(XCoreStatus.class).info("xCORE " + s); }
        String p = System.getProperty("xcore.problem", "");
        if (!p.equals(problem)) { problem = p; Global.getLogger(XCoreStatus.class).warn("xCORE " + p); }
        CombatEngineAPI engine = Global.getCombatEngine();
        if (s.equals(shown) || engine == null || engine.getCombatUI() == null || Global.getCurrentState() != GameState.COMBAT) return;
        if ((wait -= amount) > 0) return;
        shown = s;
        if (Global.getSettings().getBoolean("xcoreShowStatus")) engine.getCombatUI().addMessage(1, s.startsWith("on") ? Color.GREEN : Color.ORANGE, "xCORE " + s);
    }
}
