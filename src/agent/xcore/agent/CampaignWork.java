package xcore.agent;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Short, synchronous batches. Never queue behind a mod callback or a combat AI. */
final class CampaignWork {
    interface Range { void run(int from, int to); }
    private static ThreadPoolExecutor pool;
    private static final AtomicInteger ids = new AtomicInteger();
    private static volatile boolean failed;
    private static int campaignThreads;

    static int limit() { return campaignThreads; }

    static int start(int requested) {
        int available = Agent.processors;
        campaignThreads = requested <= 0 ? available : Math.min(available, requested);
        int count = Math.max(campaignThreads, AiPass.fixed > 0 ? AiPass.fixed : available);
        if (count > 1) {
            int workers = count - 1;
            pool = new ThreadPoolExecutor(workers, workers, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(workers), r -> {
                    Thread t = new Thread(r, "xCORE-compute-" + ids.incrementAndGet());
                    t.setDaemon(true);
                    t.setContextClassLoader(CampaignWork.class.getClassLoader());
                    return t;
                });
            pool.allowCoreThreadTimeOut(true);
        }
        return campaignThreads;
    }

    // The caller owns slice zero. Workers may only read snapshots and write disjoint outputs.
    // Even on interruption, finish every accepted task before the caller can reuse the buffers.
    static boolean run(int n, int grain, Range work) {
        return run(n, grain, campaignThreads, work);
    }

    static boolean run(int n, int grain, int limit, Range work) {
        int wanted = pool == null || failed ? 0 : Math.min(Math.min(pool.getMaximumPoolSize(), limit - 1), n / grain - 1);
        int parts = Agent.reserve(wanted) + 1;
        if (parts < 2) {
            work.run(0, n);
            return true;
        }
        Future<?>[] tasks = new Future<?>[parts - 1];
        boolean ok = true, interrupted = false;
        try {
            for (int i = 1; i < parts; i++) {
                int from = (int) ((long)n * i / parts), to = (int) ((long)n * (i + 1) / parts);
                tasks[i - 1] = pool.submit(() -> work.run(from, to));
            }
            work.run(0, n / parts);
        } catch (RejectedExecutionException busy) {
            ok = false;
        } finally {
            for (Future<?> task : tasks) {
                if (task == null) break;
                for (;;) {
                    try { task.get(); break; }
                    catch (InterruptedException e) { interrupted = true; }
                    catch (ExecutionException e) {
                        if (!failed) System.err.println("xCORE campaign worker stopped: " + e.getCause());
                        failed = true;
                        ok = false;
                        break;
                    }
                }
            }
            Agent.release(parts - 1);
            if (interrupted) Thread.currentThread().interrupt();
        }
        return ok;
    }
}
