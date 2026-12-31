package xcore;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModManagerAPI;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Drive the actual plugin and public API against simulated RC10 campaign and battle frames. */
public class JobsLifecycleTest {
    private static GameState state = GameState.TITLE;
    private static final List<EveryFrameScript> scripts = new ArrayList<>();
    private static final List<String> results = new ArrayList<>();

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static CombatEngineAPI battle() {
        return stub(CombatEngineAPI.class, (proxy, method, args) -> {
            throw new AssertionError("Unexpected engine call " + method);
        });
    }

    private static XCoreJobs.Job submit(String id) {
        return XCoreJobs.trySubmit(id, () -> id, results::add, e -> results.add("unexpected error")).orElseThrow();
    }

    public static void main(String[] args) throws InterruptedException {
        System.setProperty("xcore.status", "test: agent already loaded");
        var mods = stub(ModManagerAPI.class, (proxy, method, values) -> {
            assert method.getName().equals("isModEnabled") && values[0].equals("lunalib");
            return false;
        });
        Global.setSettings(stub(SettingsAPI.class, (proxy, method, values) -> switch (method.getName()) {
            case "getModManager" -> mods;
            case "getCurrentState" -> state;
            case "getGameVersion" -> "0.98.5a-RC10";
            case "getInt" -> 0;
            case "getBoolean" -> true;
            default -> throw new AssertionError(method);
        }));
        Global.setSector(stub(SectorAPI.class, (proxy, method, values) -> {
            switch (method.getName()) {
                case "removeTransientScriptsOfClass" -> scripts.removeIf(((Class<?>) values[0])::isInstance);
                case "addTransientScript" -> scripts.add((EveryFrameScript) values[0]);
                default -> throw new AssertionError(method);
            }
            return null;
        }));

        XCorePlugin plugin = new XCorePlugin();
        var settings = XCoreSettings.current();
        assert settings.agentOptions("0.98.5a-RC10").equals("threads=0,campaign=0,limit=0,cuda=1,combatCuda=0,adaptive=1");
        assert settings.combatJobs() && settings.showStatus().getAsBoolean();
        assert XCoreJobs.apiVersion() == 1;
        assert XCoreJobs.trySubmit("early", () -> 0, n -> {}, e -> {}).isEmpty();
        state = GameState.CAMPAIGN;
        plugin.onGameLoad(true);
        assert scripts.size() == 1 && scripts.get(0).runWhilePaused();
        scripts.get(0).advance(0);
        float[] xs = {3, -5}, ys = {4, 12};
        var distances = new ArrayList<float[]>();
        XCoreJobs.trySubmitDistances("batch", xs, ys, 0, 0, 1, distances::add,
                e -> { throw new AssertionError(e); }).orElseThrow();
        xs[0] = ys[1] = 100;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (distances.isEmpty() && System.nanoTime() < deadline) {
            scripts.get(0).advance(0);
            Thread.sleep(1);
        }
        assert distances.size() == 1 && java.util.Arrays.equals(distances.get(0), new float[]{5, 13});
        XCoreJobs.Job prior = submit("prior");
        plugin.onDevModeF8Reload();
        assert prior.isCancelled() && scripts.size() == 1;
        scripts.get(0).advance(0);
        XCoreJobs.Job campaign = submit("campaign");
        state = GameState.COMBAT;
        Global.setCombatEngine(battle());
        assert XCoreJobs.trySubmit("transition", () -> 0, n -> {}, e -> {}).isEmpty();
        XCoreJobs.advance(state);
        assert campaign.isCancelled();
        XCoreJobs.Job stale = submit("stale");
        Global.setCombatEngine(battle());
        XCoreJobs.advance(state);
        assert stale.isCancelled();
        XCoreJobs.Job current = submit("battle");
        long start = System.nanoTime();
        while (!current.isDone()) {
            if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(5)) throw new AssertionError("no result");
            XCoreJobs.advance(state);
            Thread.sleep(1);
        }
        assert results.equals(List.of("battle"));
        XCoreJobs.Job last = submit("last");
        state = GameState.TITLE;
        XCoreJobs.advance(GameState.COMBAT);
        assert last.isCancelled() && XCoreJobs.trySubmit("title", () -> 0, n -> {}, e -> {}).isEmpty();
        System.out.println("JobsLifecycleTest passed");
    }
}
