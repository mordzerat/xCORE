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

    private static Object currentScope() {
        GameState state = Global.getCurrentState();
        if (state == GameState.CAMPAIGN) return Global.getSector();
        if (state == GameState.COMBAT && combatJobs) return Global.getCombatEngine();
        return null;
    }

    static int workerLimit(int processors, int threads, int requested) {
        int available = threads > 0 ? Math.min(threads, processors) : processors;
        int desired = requested == 0 ? 2 : Math.min(requested, 8);
        return Math.max(0, Math.min(desired, available - 1));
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
            campaignThreads = workerLimit(Runtime.getRuntime().availableProcessors(), threads,
                    Global.getSettings().getInt("xcoreJobThreads"));
            combatJobs = Global.getSettings().getBoolean("xcoreCombatJobs");
            if (campaignThreads == 0) return;
            jobs = new JobQueue(campaignThreads, (modId, error) ->
                    Global.getLogger(XCoreJobs.class).warn("xCORE job callback failed for " + modId, error));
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
