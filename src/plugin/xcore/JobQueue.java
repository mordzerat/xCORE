package xcore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The game thread owns both collections. Workers only compute and publish a result. */
final class JobQueue implements AutoCloseable {
    static final int MAX_PER_MOD = 8, MAX_TOTAL = 64, MAX_CALLBACKS = 8;
    private static final long CALLBACK_NANOS = 1_000_000L;
    private volatile Thread owner = Thread.currentThread();
    private final ThreadPoolExecutor pool;
    private final Semaphore slots;
    private final BiConsumer<String, Throwable> report;
    private final LinkedHashMap<String, ArrayDeque<Task<?>>> waiting = new LinkedHashMap<>();
    private final ArrayList<Task<?>> running = new ArrayList<>();
    private Object scope;
    private int parallelism;
    private boolean advancing;

    JobQueue(int threads, BiConsumer<String, Throwable> report) {
        this(threads, report, null);
    }

    JobQueue(int threads, BiConsumer<String, Throwable> report, Semaphore slots) {
        this.slots = slots;
        this.report = Objects.requireNonNull(report);
        AtomicInteger serial = new AtomicInteger();
        pool = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(threads), work -> {
            Thread worker = new Thread(null, work, "xCORE-job-" + serial.incrementAndGet(), 0, false);
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            return worker;
        });
        pool.allowCoreThreadTimeOut(true);
    }

    boolean onGameThread() { return Thread.currentThread() == owner; }
    boolean active(Object current) { return scope != null && scope == current; }

    void activate(Object current, int limit) {
        Objects.requireNonNull(current);
        if (scope != current || !onGameThread()) {
            reset();
            owner = Thread.currentThread();
        }
        scope = current;
        parallelism = Math.min(limit, pool.getMaximumPoolSize());
    }

    void reset() {
        scope = null;
        for (var group : waiting.values()) for (Task<?> task : group) task.ticket.cancel();
        waiting.clear();
        // Retain occupied slots until their callables return, even across a reload.
        for (Task<?> task : running) {
            task.ticket.cancel();
            task.releaseCallbacks();
        }
        running.removeIf(task -> task.finished);
    }

    private void pruneCancelled() {
        waiting.values().removeIf(group -> {
            group.removeIf(task -> task.ticket.isCancelled());
            return group.isEmpty();
        });
    }

    <T> Optional<XCoreJobs.Job> trySubmit(String modId, Callable<T> work, Consumer<? super T> success,
                                         Consumer<? super Throwable> failure) {
        if (!onGameThread() || scope == null || pool.isShutdown()) return Optional.empty();
        if (modId.isBlank()) throw new IllegalArgumentException("A mod ID is required");
        pruneCancelled();
        int total = running.size(), owned = 0;
        for (Task<?> task : running) if (modId.equals(task.modId)) owned++;
        for (var entry : waiting.entrySet()) {
            int size = entry.getValue().size();
            total += size;
            if (modId.equals(entry.getKey())) owned += size;
        }
        if (owned >= MAX_PER_MOD || total >= MAX_TOTAL) return Optional.empty();
        Task<T> task = new Task<>(modId, work, success, failure);
        waiting.computeIfAbsent(modId, ignored -> new ArrayDeque<>()).addLast(task);
        return Optional.of(task.ticket);
    }

    void advance() {
        if (!onGameThread() || scope == null || advancing || (running.isEmpty() && waiting.isEmpty())) return;
        advancing = true;
        try {
            pruneCancelled();
            long start = System.nanoTime();
            int delivered = 0;
            for (int i = 0; i < running.size() && scope != null; ) {
                Task<?> task = running.get(i);
                if (!task.finished) {
                    if (task.ticket.isCancelled()) task.releaseCallbacks();
                    i++;
                    continue;
                }
                running.remove(i);
                if (task.deliver(report)) {
                    if (++delivered >= MAX_CALLBACKS || System.nanoTime() - start >= CALLBACK_NANOS) break;
                }
            }
            // Rotate each owner to the tail after one dispatch, preserving FIFO within a mod.
            while (scope != null && running.size() < parallelism && !waiting.isEmpty()) {
                if (slots != null && !slots.tryAcquire()) break;
                String id = waiting.keySet().iterator().next();
                ArrayDeque<Task<?>> group = waiting.remove(id);
                Task<?> task = group.removeFirst();
                if (!group.isEmpty()) waiting.put(id, group);
                if (task.ticket.isCancelled()) {
                    if (slots != null) slots.release();
                    continue;
                }
                running.add(task);
                try {
                    pool.execute(() -> {
                        try { task.run(); } finally { if (slots != null) slots.release(); }
                    });
                } catch (RuntimeException rejected) {
                    if (slots != null) slots.release();
                    task.error = rejected;
                    task.finished = true;
                }
            }
        } finally {
            advancing = false;
        }
    }

    @Override public void close() {
        reset();
        int skipped = pool.shutdownNow().size();
        if (slots != null && skipped > 0) slots.release(skipped);
    }

    /** A retained handle cannot keep the task, its callbacks or the campaign alive. */
    private static final class Ticket implements XCoreJobs.Job {
        private static final int OPEN = 0, CANCELLED = 1, DELIVERING = 2, DONE = 3;
        private final AtomicInteger state = new AtomicInteger(OPEN);
        @Override public boolean cancel() { return state.compareAndSet(OPEN, CANCELLED); }
        @Override public boolean isCancelled() { return state.get() == CANCELLED; }
        @Override public boolean isDone() {
            int value = state.get();
            return value == CANCELLED || value == DONE;
        }
    }

    private static final class Task<T> implements Runnable {
        final String modId;
        final Ticket ticket = new Ticket();
        Callable<T> work;
        Consumer<? super T> success;
        Consumer<? super Throwable> failure;
        T result;
        Throwable error;
        volatile boolean finished;

        Task(String modId, Callable<T> work, Consumer<? super T> success, Consumer<? super Throwable> failure) {
            this.modId = modId;
            this.work = Objects.requireNonNull(work);
            this.success = Objects.requireNonNull(success);
            this.failure = Objects.requireNonNull(failure);
        }

        @Override public void run() {
            try {
                if (!ticket.isCancelled()) result = work.call();
            } catch (Throwable t) {
                error = t;
            } finally {
                work = null;
                finished = true;
            }
        }

        void releaseCallbacks() { success = null; failure = null; }

        boolean deliver(BiConsumer<String, Throwable> report) {
            if (!ticket.state.compareAndSet(Ticket.OPEN, Ticket.DELIVERING)) return false;
            try {
                if (error == null) success.accept(result);
                else failure.accept(error);
            } catch (Throwable t) {
                report.accept(modId, t);
            } finally {
                ticket.state.set(Ticket.DONE);
                releaseCallbacks();
            }
            return true;
        }
    }
}
