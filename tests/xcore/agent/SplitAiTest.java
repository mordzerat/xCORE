package xcore.agent;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.combat.ai.BasicShipAI;
import com.fs.starfarer.combat.entities.Ship;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.net.URLClassLoader;
import java.util.*;
import java.util.concurrent.*;
import javax.management.ObjectName;
import static xcore.agent.CampaignTest.*;

/** A mod that wraps the game's ship AI keeps its own code on the game thread while the game's AI uses the workers. */
public class SplitAiTest {
    static final Map<Ship, String> ran = new ConcurrentHashMap<>();
    static final Set<Ship> broken = ConcurrentHashMap.newKeySet();
    static final List<String> log = new ArrayList<>();
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** A real ship. BasicShipAI first checks that it controls the ship, then asks isHulk and stops here. */
    public static class TestShip extends Ship {
        TestShip() { super(null, null, false, null, null, null); }
        @Override public boolean isHulk() {
            if (!StackWalker.getInstance().walk(s -> s.skip(1).findFirst()).orElseThrow().getClassName().equals(BasicShipAI.class.getName())) return false;
            check(ran.put(this, Thread.currentThread().getName()) == null, "AI ran twice");
            java.util.concurrent.locks.LockSupport.parkNanos(300_000);
            if (broken.contains(this)) throw new IllegalStateException("test failure");
            return true;
        }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isFighter() { return false; }
        @Override public boolean isStation() { return false; }
        @Override public boolean isStationModule() { return false; }
        @Override public boolean hasListenerOfClass(Class<?> c) { return false; }
        @Override public List<WeaponGroupAPI> getWeaponGroupsCopy() { return List.of(); }
        @Override public int hashCode() { return System.identityHashCode(this); }
        @Override public boolean equals(Object o) { return o == this; }
    }

    /** What a mod writes. It has no reference to xCORE. */
    public static class Wrapper implements ShipAIPlugin {
        final Ship ship; final ShipAIPlugin inner; final int id; ShipAIPlugin outer; boolean skip;
        Wrapper(Ship ship, ShipAIPlugin inner, int id) { this.ship = ship; this.inner = inner; this.id = id; }
        @Override public void advance(float dt) { log.add("whole " + id); ship.setShipAI(inner); inner.advance(dt); ship.setShipAI(outer); }
        @Override public void setDoNotFireDelay(float f) {}
        @Override public void forceCircumstanceEvaluation() {}
        @Override public boolean needsRefit() { return false; }
        @Override public ShipwideAIFlags getAIFlags() { return null; }
        @Override public void cancelCurrentManeuver() {}
        @Override public ShipAIConfig getConfig() { return null; }
    }
    public static final class Split extends Wrapper {
        Split(Ship ship, ShipAIPlugin inner, int id) { super(ship, inner, id); }
        public ShipAIPlugin xcoreBeginAdvance(float dt) {
            check(Thread.currentThread() == owner && !ran.containsKey(ship), "first half");
            log.add("begin " + id);
            if (skip) return null;
            ship.setShipAI(inner);
            return inner;
        }
        public void xcoreEndAdvance(float dt) {
            check(Thread.currentThread() == owner && ran.containsKey(ship) && ship.getShipAI() == inner, "second half");
            log.add("end " + id);
            ship.setShipAI(outer);
        }
    }

    static BasicShipAI basic(Ship ship) throws Exception { BasicShipAI ai = empty(BasicShipAI.class); set(ai, "ship", ship); ship.setShipAI(ai); return ai; }
    static void pass(List<TestShip> ships) {
        ran.clear(); log.clear();
        for (TestShip s : ships) AiPass.ai(s.getAI(), 0.1f, s);
        AiPass.endPass();
        check(AiPass.splits.isEmpty() && AiPass.order.ai.isEmpty(), "pass not released");
    }
    static long onWorkers() { return ran.values().stream().filter(n -> n.startsWith("xCORE-")).count(); }

    public static void main(String[] a) throws Exception {
        String jar = new File(a[0]).getAbsolutePath().replace('\\', '/');
        ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "jvmtiAgentLoad",
            new Object[]{new String[]{"\"" + jar + "=threads=4\""}}, new String[]{String[].class.getName()});
        check(AiPass.enabled, "status " + System.getProperty("xcore.status"));
        init(); // Ship reads a few settings when it is first used
        List<TestShip> ships = new ArrayList<>();
        for (int i = 0; i < 40; i++) ships.add(empty(TestShip.class));
        Global.setCombatEngine(stub(CombatEngineAPI.class, (p, m, x) -> m.getName().equals("getShips") ? ships : null));

        // Both halves keep the engine's ship order. The game's AI runs once per ship, mostly on workers.
        List<Wrapper> mods = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < ships.size(); i++) {
            Wrapper w = new Split(ships.get(i), basic(ships.get(i)), i);
            ships.get(i).setShipAI(w); w.outer = ships.get(i).getShipAI(); mods.add(w); expected.add("begin " + i);
        }
        for (int i = 0; i < ships.size(); i++) expected.add("end " + i);
        for (int n = 0; n < 50; n++) {
            pass(ships);
            check(ran.size() == 40 && log.equals(expected), "order " + log);
            for (Wrapper w : mods) check(w.ship.getShipAI() == w.outer, "wrapper not restored");
        }
        check(onWorkers() > 0 && AiPass.problems == 0, "no work on workers");

        // A ship without a step, and one whose AI fails on a worker. The failed one still gets its second half.
        mods.get(3).skip = true;
        broken.add(ships.get(5));
        pass(ships);
        check(ran.size() == 39 && !ran.containsKey(ships.get(3)) && !log.contains("end 3") && log.contains("end 5"), "skip or failure");
        check(AiPass.problems == 1 && ships.get(5).getShipAI() == mods.get(5).outer, "failure handling");
        mods.get(3).skip = false; broken.clear();

        // A wrapper that offers no halves, or around an AI of another mod, stays on the game thread.
        Wrapper whole = new Wrapper(ships.get(0), mods.get(0).inner, 0);
        ships.get(0).setShipAI(whole); whole.outer = ships.get(0).getShipAI();
        Wrapper foreign = new Wrapper(ships.get(1), mods.get(1).inner, 101);
        ships.get(1).setShipAI(foreign); foreign.outer = ships.get(1).getShipAI();
        Wrapper around = new Split(ships.get(1), foreign.outer, 1);
        ships.get(1).setShipAI(around); around.outer = ships.get(1).getShipAI();
        for (int n = 0; n < 20; n++) {
            pass(ships);
            String main = owner.getName();
            check(ran.size() == 40 && main.equals(ran.get(ships.get(0))) && main.equals(ran.get(ships.get(1))), "must stay serial");
            check(log.contains("whole 0") && log.contains("whole 101") && log.indexOf("whole 101") < log.indexOf("end 1"), "serial order " + log);
        }

        // The real mod, if installed. Its wrapper must offer the same halves.
        File divisions = new File(a[1], "DivisionAI/jars/DivisionAI.jar");
        if (System.getProperty("xcore.testDivisions") != null) divisions = new File(System.getProperty("xcore.testDivisions"));
        if (divisions.isFile()) try (var loader = new URLClassLoader(new java.net.URL[]{divisions.toURI().toURL()}, SplitAiTest.class.getClassLoader())) {
            Class<?> type = Class.forName("divisionai.ShipCaptainAI", true, loader);
            boolean split = Arrays.stream(type.getMethods()).anyMatch(m -> m.getName().equals("xcoreBeginAdvance"));
            List<ShipAIPlugin> outer = new ArrayList<>();
            for (TestShip s : ships) {
                s.setShipAI((ShipAIPlugin) type.getConstructor(ShipAPI.class, ShipAIPlugin.class).newInstance(s, basic(s)));
                outer.add(s.getShipAI());
            }
            long workers = 0;
            for (int n = 0; n < 50; n++) { pass(ships); check(ran.size() == 40, "Divisions ship skipped"); workers += onWorkers(); }
            check(split == workers > 0 && AiPass.problems == 1, "Divisions on workers: " + workers);
            for (int i = 0; i < ships.size(); i++) check(((Ship.ShipAIWrapper) ships.get(i).getShipAI()).getAI().getClass() == type, "Divisions wrapper lost");
            System.out.println("Divisions " + (split ? "split, " + workers + " of 2000 steps on workers" : "without halves, serial"));
        }
        Global.setCombatEngine(null);
        System.out.println("SplitAiTest passed");
    }
}
