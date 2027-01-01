package xcore.benchmark;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.mission.MissionDefinitionAPI;
import com.fs.starfarer.api.mission.MissionDefinitionPlugin;
import org.lwjgl.util.vector.Vector2f;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Exercise the shipped mission definitions with a deterministic clock and simulated RC10 fleets. */
public final class CarrierBenchmarkTest {
    private final List<ShipAPI> ships = new ArrayList<>();
    private final boolean[] suppress = {false, true};
    private boolean paused, map, external, protectedBattle, ended;
    private String csv;
    private long now;
    private CarrierBenchmark mission;

    private static <T> T stub(Class<T> type, InvocationHandler call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, call));
    }

    private ShipAPI spawn(int side) {
        var pos = new Vector2f();
        ShipAPI ship = stub(ShipAPI.class, (self,m,a) -> switch(m.getName()) {
            case "getOwner" -> side;
            case "isFighter" -> false;
            case "isAlive" -> true;
            case "getLocation" -> pos;
            case "getHullSpec" -> stub(ShipHullSpecAPI.class, (p,k,b) -> "condor");
            case "getVariant" -> stub(ShipVariantAPI.class, (p,k,b) -> List.of("a","b"));
            case "getFleetMember" -> stub(FleetMemberAPI.class, (p,k,b) -> 10f);
            case "getMutableStats" -> stub(MutableShipStatsAPI.class, (p,k,b) -> new MutableStat(1));
            case "resetDefaultAI" -> null;
            default -> throw new AssertionError(m);
        });
        ships.add(ship);
        return ship;
    }

    private CombatFleetManagerAPI fleet(int side) {
        return stub(CombatFleetManagerAPI.class, (self,m,a) -> switch(m.getName()) {
            case "spawnShipOrWing" -> {
                assert "condor_Attack".equals(a[0]);
                yield spawn(side);
            }
            case "isSuppressDeploymentMessages" -> suppress[side];
            case "setSuppressDeploymentMessages" -> { suppress[side] = (boolean)a[0]; yield null; }
            default -> throw new AssertionError(m);
        });
    }

    private CombatEngineAPI engine() {
        var view = stub(ViewportAPI.class, (p,m,a) -> {
            if (m.getName().equals("setExternalControl")) external = (boolean)a[0];
            return m.getName().equals("isExternalControl") ? external : null;
        });
        var ui = stub(CombatUIAPI.class, (p,m,a) -> m.getName().equals("isShowingCommandUI") ? map : null);
        var fog = stub(FogOfWarAPI.class, (p,m,a) -> null);
        return stub(CombatEngineAPI.class, (self,m,a) -> switch(m.getName()) {
            case "getShips" -> ships;
            case "getViewport" -> view;
            case "getCombatUI" -> ui;
            case "getFogOfWar" -> fog;
            case "getFleetManager" -> fleet((int)a[0]);
            case "isInPlay" -> true;
            case "isCombatOver" -> ended;
            case "isPaused" -> paused;
            case "setPaused" -> { paused = (boolean)a[0]; yield null; }
            case "setDoNotEndCombat" -> { protectedBattle = (boolean)a[0]; yield null; }
            case "endCombat" -> { ended = true; yield null; }
            case "maintainStatusForPlayerShip" -> null;
            default -> throw new AssertionError(m);
        });
    }

    private void step(int seconds) {
        now += seconds * StageTimer.SECOND;
        mission.advance(.03f, List.of());
    }

    private void run(int dp, int updates) throws Exception {
        System.setProperty("xcore.stagger", Integer.toString(updates));
        var entry = Class.forName("data.missions.xcorecarriers" + (dp == 0 ? "" : dp) + ".MissionDefinition");
        var definition = (MissionDefinitionPlugin)entry.getConstructor().newInstance();
        definition.defineMission(stub(MissionDefinitionAPI.class, (p,m,a) -> {
            if (m.getName().equals("addPlugin")) mission = (CarrierBenchmark)a[0];
            return null;
        }));
        Global.setSettings(stub(SettingsAPI.class, (p,m,a) -> {
            if (m.getName().equals("writeTextFileToCommon")) {
                assert ((String)a[0]).matches("xcore-carriers-[0-9]+[.]csv");
                csv = (String)a[1];
            }
            return null;
        }));
        mission.clock = () -> now;
        mission.init(engine());
        spawn(0);
        step(5);
        assert ships.size()==1 && !external;
        spawn(1);
        step(0);
        int[] stages = dp == 0 ? new int[]{800,1200,1600,2000} : new int[]{dp};
        int before = 2;
        for (int size : stages) {
            // Staggered fleets arrive over this many updates, evenly for both sides. The clock starts after the last one.
            for (int i = 1; i < updates; i++) {
                assert ships.size() > before && ships.size() < size / 10 : ships.size();
                assert ships.stream().filter(s -> s.getOwner()==0).count() * 2 == ships.size();
                before = ships.size();
                step(3);
            }
            before = size / 10;
            assert ships.size() == size / 10 && protectedBattle && external;
            assert ships.stream().filter(s -> s.getOwner()==0).count() == size / 20;
            assert !suppress[0] && suppress[1];
            step(10);
            paused=true; step(55); paused=false; step(1);
            map=true; step(55); map=false; step(1);
            assert !paused && csv==null;
            for (int i=0;i<35;i++) step(1);
        }
        assert paused && csv!=null && !ended;
        String[] rows = csv.split("\\n");
        assert rows.length==stages.length+1 && rows[0].equals(CarrierBenchmark.HEADER);
        for (int i=0; i<stages.length; i++) {
            int size=stages[i];
            assert rows[i+1].equals(size+","+size/10+","+size/5+",0.0,35,35.000,1.00,1000.00,1000.00,35") : rows[i+1];
        }
        step(2);
        assert !ended;
        paused=false;
        step(0);
        assert ended && !protectedBattle && !external;
    }

    public static void main(String[] args) throws Exception {
        for (int dp:new int[]{0,800,1200,1600,2000}) for (int updates:new int[]{0,3,6}) new CarrierBenchmarkTest().run(dp, updates);
        StageTimer timer = new StageTimer(0);
        long t = StageTimer.WARMUP * StageTimer.SECOND;
        timer.advance(t, 0);
        for (int i=0; i<19; i++) timer.advance(t+=20_000_000L, 300);
        timer.advance(t+300_000_000L, 300);
        var row=timer.result(800,80,160);
        assert row.frames()==20 && row.p95()==20 && row.worst()==300 && row.stalls()==1 && row.fighters()==300;
        System.out.println("CarrierBenchmarkTest passed for all four sizes and the sequence");
    }
}
