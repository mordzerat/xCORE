package xcore;

import com.fs.starfarer.api.GameState;
import com.fs.starfarer.api.Global;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Shared background calculations for mods. See docs/JOBS.md for optional integration. */
public final class XCoreJobs {
    private static volatile JobQueue jobs;
    private static int campaignThreads = -1;
    private static boolean combatJobs;

    private XCoreJobs() {}

    /** Runtime check for consumers that also support older installations. */
    public static int apiVersion() { return 1; }

    /** Nonblocking handle. Do not put handles or callbacks into save data. */
    public interface Job {
        /** Suppresses delivery if it has not begun. A running calculation may still finish. */
        boolean cancel();
        boolean isCancelled();
        /** True once cancelled or after the callback has returned. */
        boolean isDone();
    }

    /**
     * Submit from the game thread using your mod ID. Only work runs on a worker.
     * Give it immutable input and never access the game, UI or renderer from it.
     * Success or failure runs on a later game frame unless cancelled. Changing
     * campaign, battle or game mode cancels pending jobs. Recheck the result's
     * relevance before applying it. An empty return means nothing was queued.
     */
    public static <T> Optional<Job> trySubmit(String modId, Callable<T> work, Consumer<? super T> success,
                                               Consumer<? super Throwable> failure) {
        JobQueue queue = jobs;
        if (queue == null || !queue.onGameThread() || !queue.active(currentScope())) return Optional.empty();
        return queue.trySubmit(modId, work, success, failure);
    }

    /**
     * xCORE 2.0. Queue one distance per (x,y) pair, in input order, in world units divided by units.
     * Copy the input on submission. The caller may immediately reuse both input arrays.
     * Results use the same game-thread delivery and cancellation rules as other jobs.
     */
    public static Optional<Job> trySubmitDistances(String modId, float[] x, float[] y, float cx, float cy,
                                                   float units, Consumer<float[]> success, Consumer<Throwable> failure) {
        if (x.length != y.length || !(units > 0) || !Float.isFinite(units))
            throw new IllegalArgumentException("Expected equal coordinate counts and positive finite units");
        JobQueue queue = jobs;
        if (queue == null || !queue.onGameThread() || !queue.active(currentScope())) return Optional.empty();
        float[] xs = x.clone(), ys = y.clone();
        return queue.trySubmit(modId, () -> {
            float[] out = new float[xs.length];
            if (System.getProperty("xcore.campaign.status", "").startsWith("on:")) {
                try {
                    xcore.agent.SpatialWork.distances(xs, ys, out, xs.length, cx, cy, units);
                    return out;
                } catch (LinkageError | SecurityException unavailable) {
                    // A missing or inaccessible agent leaves the Jobs API on its local CPU path.
                }
            }
            for (int i = 0; i < xs.length; i++) {
                float dx = cx - xs[i], dy = cy - ys[i];
                out[i] = (float)Math.sqrt(dx * dx + dy * dy) / units;
            }
            return out;
        }, success, failure);
    }

    private static Object currentScope() {
        GameState state = Global.getCurrentState();
        if (state == GameState.CAMPAIGN) return Global.getSector();
        if (state == GameState.COMBAT && combatJobs) return Global.getCombatEngine();
        return null;
    }

    static int workerLimit(int processors, int threads, int requested) {
        int available = threads > 0 ? Math.min(threads, processors) : processors;
        int desired = Math.min(64, requested == 0 ? available - 1 : requested);
        return Math.max(0, Math.min(desired, available - 1));
    }

    private static java.util.concurrent.Semaphore workerSlots() {
        try {
            // Starsector disallows reflective Method access in scripts. Link only after agent startup.
            return xcore.agent.Agent.workerSlots();
        } catch (LinkageError | SecurityException unavailable) {
            return null; // Jobs API also works without the agent.
        }
    }

    static void reset() {
        if (jobs != null) jobs.reset();
    }

    /** Called by the campaign script and combat plugin, including title-screen battles. */
    static void advance(GameState source) {
        GameState state = Global.getCurrentState();
        if (state == GameState.TITLE) {
            reset();
            return;
        }
        if (state != source || campaignThreads == 0) return;
        if (jobs == null) {
            // The jobs API only uses public game interfaces. It needs no combat patches.
            if (!"0.98.5a-RC10".equals(Global.getSettings().getGameVersion())) return;
            int threads = Integer.getInteger("xcore.threads", Global.getSettings().getInt("xcoreThreads"));
            int limit = Global.getSettings().getInt("xcoreThreadLimit");
            int processors = Runtime.getRuntime().availableProcessors();
            campaignThreads = workerLimit(limit > 0 ? Math.min(processors, limit) : processors, threads,
                    Global.getSettings().getInt("xcoreJobThreads"));
            combatJobs = Global.getSettings().getBoolean("xcoreCombatJobs");
            if (campaignThreads == 0) return;
            jobs = new JobQueue(campaignThreads, (modId, error) ->
                    Global.getLogger(XCoreJobs.class).warn("xCORE job callback failed for " + modId, error), workerSlots());
        }
        Object scope = currentScope();
        if (scope == null) {
            reset();
            return;
        }
        jobs.activate(scope, state == GameState.COMBAT ? 1 : campaignThreads);
        jobs.advance();
    }
}
