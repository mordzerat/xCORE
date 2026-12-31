package xcore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Exercise the scheduler from one simulated game thread, without loading Starsector. */
public class JobQueueTest {
    static final Thread GAME = Thread.currentThread();
    static final ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void pump(JobQueue queue, BooleanSupplier done, String waitingFor) throws InterruptedException {
        long start = System.nanoTime();
        while (!done.getAsBoolean()) {
            if (!unexpected.isEmpty()) throw new AssertionError(waitingFor, unexpected.peek());
            check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10), "timeout awaiting " + waitingFor);
            queue.advance();
            Thread.sleep(1);
        }
    }

    static void load() throws InterruptedException {
        try (JobQueue queue = new JobQueue(2, (owner, error) -> unexpected.add(error))) {
            Object scope = new Object();
            check(queue.trySubmit("early", () -> 0, n -> {}, unexpected::add).isEmpty(), "inactive queue accepted work");
            for (int round = 0; round < 12; round++) {
                // One worker makes the first round's dispatch order observable without scheduling races.
                queue.activate(scope, round == 0 ? 1 : 2);
                var started = new ConcurrentLinkedQueue<Integer>();
                var delivered = new ArrayList<Integer>();
                var jobs = new ArrayList<XCoreJobs.Job>();
                for (int i = 0; i < JobQueue.MAX_TOTAL; i++) {
                    int id = i;
                    String owner = "mod" + id / JobQueue.MAX_PER_MOD;
                    jobs.add(queue.trySubmit(owner, () -> {
                        check(Thread.currentThread() != GAME, "task ran on the game thread");
                        if (id == 0) {
                            check(queue.trySubmit("worker", () -> 0, delivered::add, unexpected::add).isEmpty(),
                                    "worker submitted a nested job");
                        }
                        started.add(id);
                        return id;
                    }, result -> {
                        check(Thread.currentThread() == GAME, "result delivered off the game thread");
                        check(result == id, "job received another job's result");
                        delivered.add(result);
                    }, unexpected::add).orElseThrow());
                    if (i + 1 == JobQueue.MAX_PER_MOD) {
                        check(queue.trySubmit(owner, () -> 0, n -> {}, unexpected::add).isEmpty(), "per-mod limit");
                    }
                }
                check(queue.trySubmit("overflow", () -> 0, n -> {}, unexpected::add).isEmpty(), "global limit");
                check(started.isEmpty(), "submission dispatched work before advance");
                int[] previous = {0};
                pump(queue, () -> {
                    check(delivered.size() - previous[0] <= JobQueue.MAX_CALLBACKS, "callback budget exceeded");
                    previous[0] = delivered.size();
                    return delivered.size() >= JobQueue.MAX_TOTAL;
                }, "round " + round);
                if (round == 0) {
                    check(started.stream().limit(2).anyMatch(i -> i >= JobQueue.MAX_PER_MOD), "one mod monopolized dispatch");
                }
                check(started.size() == jobs.size() && delivered.size() == jobs.size()
                        && new HashSet<>(delivered).size() == jobs.size(), "lost or duplicate work");
                for (var job : jobs) check(job.isDone() && !job.isCancelled() && !job.cancel(), "completed job changed state");
            }
        }
    }

    static void cancellation() throws InterruptedException {
        try (JobQueue queue = new JobQueue(2, (owner, error) -> unexpected.add(error))) {
            Object scope = new String("campaign");
            queue.activate(scope, 2);
            var started = new CountDownLatch(2);
            var release = new CountDownLatch(1);
            var finished = new CountDownLatch(2);
            var results = new ArrayList<String>();
            Callable<String> blocked = () -> {
                started.countDown();
                try {
                    check(release.await(10, TimeUnit.SECONDS), "worker was never released");
                    return "old";
                } finally {
                    finished.countDown();
                }
            };
            var a = queue.trySubmit("a", blocked, results::add, unexpected::add).orElseThrow();
            var b = queue.trySubmit("b", blocked, results::add, unexpected::add).orElseThrow();
            var ran = new AtomicBoolean();
            Callable<String> waiting = () -> {
                ran.set(true);
                return "queued";
            };
            try {
                pump(queue, () -> started.getCount() == 0, "both workers");
                queue.activate(scope, 2);
                // Cancel a full backlog while both workers are still occupied by other mods.
                var backlog = new ArrayList<XCoreJobs.Job>();
                for (int i = 0; i < JobQueue.MAX_PER_MOD; i++) {
                    backlog.add(queue.trySubmit("c", waiting, results::add, unexpected::add).orElseThrow());
                }
                for (var job : backlog) check(job.cancel() && job.isCancelled() && job.isDone(), "queued cancellation");
                queue.advance();
                var replacement = queue.trySubmit("c", waiting, results::add, unexpected::add)
                        .orElseThrow(() -> new AssertionError("cancelled backlog still consumed admission slots"));
                check(!b.isCancelled() && a.cancel() && a.isCancelled(), "running cancellation");
                queue.activate(new String("campaign"), 2); // Equal value, different campaign.
                check(b.isCancelled() && b.isDone(), "scope replacement left an active job");
                check(replacement.isCancelled(), "scope replacement left a queued job");
            } finally {
                release.countDown();
            }
            check(finished.await(10, TimeUnit.SECONDS), "stale work did not finish");
            var pending = queue.trySubmit("a", () -> "reset", results::add, unexpected::add).orElseThrow();
            queue.reset();
            check(pending.isCancelled() && pending.isDone(), "reset left pending work");
            check(queue.trySubmit("a", () -> "inactive", results::add, unexpected::add).isEmpty(), "reset left queue active");
            queue.activate(new Object(), 2);
            queue.trySubmit("a", () -> "fresh", results::add, unexpected::add).orElseThrow();
            pump(queue, () -> !results.isEmpty(), "new campaign result");
            check(!ran.get() && results.equals(List.of("fresh")), "cancelled work escaped: " + results);
        }
    }

    static void failures() throws InterruptedException {
        var taskFailure = new Exception("task");
        var callbackFailure = new AssertionError("callback");
        var reports = new ArrayList<String>();
        var failures = new ArrayList<Throwable>();
        var results = new ArrayList<String>();
        try (JobQueue queue = new JobQueue(1, (owner, error) -> {
            if (error == callbackFailure) reports.add(owner);
            else unexpected.add(error);
        })) {
            queue.activate(new Object(), 1);
            queue.<String>trySubmit("a", () -> { throw taskFailure; }, results::add, error -> {
                check(Thread.currentThread() == GAME, "failure delivered off the game thread");
                failures.add(error);
            }).orElseThrow();
            queue.trySubmit("b", () -> "bad callback", result -> { throw callbackFailure; }, unexpected::add).orElseThrow();
            queue.trySubmit("c", () -> "survived", results::add, unexpected::add).orElseThrow();
            pump(queue, () -> !failures.isEmpty() && !reports.isEmpty() && !results.isEmpty(), "failure isolation");
            check(failures.equals(List.of(taskFailure)) && reports.equals(List.of("b"))
                    && results.equals(List.of("survived")), "incorrect error routing");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        var slots = new java.util.concurrent.Semaphore(0);
        try (var q = new JobQueue(2, (mod, error) -> unexpected.add(error), slots)) {
            q.activate(new Object(), 2);
            var result = q.trySubmit("pending", () -> slots.availablePermits(), n ->
                    check(n == 0, "job must hold a slot"), unexpected::add).orElseThrow();
            q.advance();
            check(!result.isDone(), "busy CPU budget");
            slots.release();
            pump(q, () -> result.isDone() && slots.availablePermits() == 1, "shared CPU budget");
        }
        check(XCoreJobs.workerLimit(1, 0, 0) == 0, "single processor");
        check(XCoreJobs.workerLimit(8, 1, 0) == 0, "xCORE disabled");
        check(XCoreJobs.workerLimit(8, 0, 0) == 7, "automatic worker count");
        check(XCoreJobs.workerLimit(12, 6, 0) == 5, "fixed six including game");
        check(XCoreJobs.workerLimit(8, 3, 8) == 2, "reserve one game thread");
        check(XCoreJobs.workerLimit(96, 0, 0) == 64, "maximum outstanding jobs");
        load();
        cancellation();
        failures();
        if (!unexpected.isEmpty()) throw new AssertionError("unexpected scheduler error", unexpected.peek());
        System.out.println("JobQueueTest passed");
    }
}
