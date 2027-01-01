package xcore.benchmark;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.FleetGoal;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.mission.FleetSide;
import com.fs.starfarer.api.mission.MissionDefinitionAPI;
import org.lwjgl.util.vector.Vector2f;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/** Added by the benchmark mission definitions only. No campaign or launcher changes. */
public final class CarrierBenchmark extends BaseEveryFrameCombatPlugin {
    static final String HEADER = "dp,carriers,wings,mean_fighters,frames,seconds,fps,p95_ms,worst_ms,frames_over_200ms";
    private static final Color CYAN = new Color(100, 235, 225);
    private final int[] stages;
    private final List<ShipAPI> carriers = new ArrayList<>(200);
    private final List<StageTimer.Result> results = new ArrayList<>(4);
    private final Vector2f center = new Vector2f();
    LongSupplier clock = System::nanoTime;
    private CombatEngineAPI engine;
    private StageTimer timer;
    private int phase, wings, lastSecond = -1, deployedFrom, part;
    private boolean finished, closed, external, deploying;
    private String progress, output;

    private CarrierBenchmark(int dp) {
        stages = switch (dp) {
            case 0 -> new int[]{800, 1200, 1600, 2000};
            case 800, 1200, 1600, 2000 -> new int[]{dp};
            default -> throw new IllegalArgumentException("Invalid fleet size");
        };
    }

    public static void define(MissionDefinitionAPI api, int dp) {
        var test = new CarrierBenchmark(dp);
        api.initFleet(FleetSide.PLAYER, "Alpha", FleetGoal.ATTACK, false);
        api.initFleet(FleetSide.ENEMY, "Bravo", FleetGoal.ATTACK, true);
        for (FleetSide side : new FleetSide[]{FleetSide.PLAYER, FleetSide.ENEMY}) {
            api.setFleetTagline(side, dp == 0 ? "40 to 100 Condors" : dp / 20 + " Condors");
            api.addToFleet(side, "condor_Attack", FleetMemberType.SHIP, side == FleetSide.PLAYER ? "Alpha" : "Bravo", true);
        }
        api.addBriefingItem(dp == 0 ? "Combined DP    800 / 1200 / 1600 / 2000" : "Combined DP    " + dp);
        api.addBriefingItem("Deploy the Condor and unpause. Both fleets and the camera are automatic.");
        api.addBriefingItem("45 seconds per stage. Unpause after the results to finish.");
        api.initMap(-6000, 6000, -5000, 5000);
        api.addPlugin(test);
    }

    @Override public void init(CombatEngineAPI engine) { this.engine = engine; }

    private void message(String text) {
        if (engine.getCombatUI() != null) engine.getCombatUI().addMessage(1, CYAN, text);
    }

    private boolean deployed() {
        ShipAPI a = null, b = null;
        for (var ship : engine.getShips()) {
            if (ship.isFighter() || !ship.isAlive() || !"condor".equals(ship.getHullSpec().getHullId())) continue;
            if (ship.getOwner() == 0) a = ship;
            if (ship.getOwner() == 1) b = ship;
        }
        if (a == null || b == null) return false;
        external = engine.getViewport().isExternalControl();
        engine.setDoNotEndCombat(true);
        for (ShipAPI ship : List.of(a, b)) {
            carriers.add(ship);
            ship.getLocation().set(0, ship.getOwner() == 0 ? -2100 : 2100);
            ship.resetDefaultAI();
        }
        return true;
    }

    /** Deploys the next part of the stage, or all of it without staggering. Timing starts when the fleet is complete. */
    private void reinforce() {
        int dp = stages[phase];
        int existing = carriers.size() / 2;
        if (!deploying) {
            deploying = true;
            deployedFrom = existing;
            part = 0;
        }
        int parts = Math.max(1, Integer.getInteger("xcore.stagger", 1));
        int target = ++part >= parts ? dp / 20 : deployedFrom + (dp / 20 - deployedFrom) * part / parts;
        for (int side = 0; side < 2; side++) {
            CombatFleetManagerAPI fleet = engine.getFleetManager(side);
            boolean suppressed = fleet.isSuppressDeploymentMessages();
            try {
                fleet.setSuppressDeploymentMessages(true);
                for (int i = existing; i < target; i++) {
                    Vector2f position = new Vector2f(((i-1) % 17 - 8) * 340,
                            (side == 0 ? -1 : 1) * (1100 + 245 * ((i-1) / 17)));
                    var ship = fleet.spawnShipOrWing("condor_Attack", position, side == 0 ? 90 : 270, 0);
                    if (ship == null) throw new IllegalStateException("Condor deployment failed");
                    carriers.add(ship);
                }
            } finally {
                fleet.setSuppressDeploymentMessages(suppressed);
            }
        }
        if (target < dp / 20) return;
        deploying = false;
        wings = 0;
        float actual = 0;
        for (ShipAPI ship : carriers) {
            actual += ship.getFleetMember().getUnmodifiedDeploymentPointsCost();
            wings += ship.getVariant().getWings().size();
            ship.getMutableStats().getHullDamageTakenMult().modifyMult("xcore_benchmark", 0);
        }
        if (actual != dp || wings != dp / 5) throw new IllegalStateException("Requires 10 DP Condors with two wings");
        message("xCORE    " + dp + " DP    " + carriers.size() + " carriers    " + wings + " wings");
        lastSecond = -1;
        timer = new StageTimer(clock.getAsLong());
    }

    private void saveResults() {
        StringBuilder csv = new StringBuilder(HEADER).append('\n');
        for (var result : results) csv.append(result.csv()).append('\n');
        String name = "xcore-carriers-" + System.currentTimeMillis() + ".csv";
        try {
            Global.getSettings().writeTextFileToCommon(name, csv.toString());
            output = "Saved in saves/common/" + name + ".data";
        } catch (Exception failure) {
            Global.getLogger(CarrierBenchmark.class).warn("Unable to save carrier benchmark", failure);
            output = "CSV unavailable. See starsector.log";
        }
        Global.getLogger(CarrierBenchmark.class).info("xCORE carrier benchmark\n" + csv);
    }

    private void finish() {
        closed = true;
        engine.getViewport().setExternalControl(external);
        engine.setDoNotEndCombat(false);
        engine.endCombat(0f, FleetSide.PLAYER);
    }

    @Override public void advance(float amount, List<InputEventAPI> events) {
        if (closed || engine.isCombatOver()) return;
        if (finished) {
            if (!engine.isPaused()) finish();
            return;
        }
        if (engine.isPaused() || engine.getCombatUI() != null && engine.getCombatUI().isShowingCommandUI()) {
            if (timer != null) timer.suspend();
            return;
        }
        try {
            if (timer == null && !deploying && !deployed()) return;
            if (timer == null || deploying) reinforce();
            var view = engine.getViewport();
            view.setExternalControl(true);
            view.set(-4000, -2250, 8000, 4500);
            view.setViewMult(5);
            view.setCenter(center);
            engine.getFogOfWar(0).revealAroundPoint(this, 0, 0, 10000);
            if (deploying) return;
            int fighters = 0;
            for (var ship : engine.getShips()) if (ship.isFighter() && ship.isAlive()) fighters++;
            boolean complete = timer.advance(clock.getAsLong(), fighters);
            int elapsed = timer.seconds();
            if (elapsed != lastSecond) {
                lastSecond = elapsed;
                progress = (elapsed < StageTimer.WARMUP ? "Warm-up    " : "Measuring    ")
                        + elapsed + " / " + StageTimer.DURATION + " s";
            }
            engine.maintainStatusForPlayerShip(this, null, "xCORE    " + stages[phase] + " DP", progress, false);
            if (!complete) return;
            for (ShipAPI carrier : carriers) if (!carrier.isAlive() || !engine.isInPlay(carrier))
                throw new IllegalStateException("Carrier count changed");
            results.add(timer.result(stages[phase], carriers.size(), wings));
            if (++phase < stages.length) {
                message(results.getLast().line());
                reinforce();
                return;
            }
            saveResults();
            for (var result : results) message(result.line());
            message(output);
            message("Benchmark complete. Unpause to finish.");
            finished = true;
            engine.setPaused(true);
        } catch (RuntimeException failure) {
            Global.getLogger(CarrierBenchmark.class).warn("Carrier benchmark stopped", failure);
            message("Benchmark stopped. " + failure.getMessage() + ". Unpause to finish.");
            finished = true;
            engine.setPaused(true);
        }
    }
}
