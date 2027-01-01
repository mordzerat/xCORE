package xcore.agent;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.Arrays;

/** A single optional graphics card lane, driven through OpenCL. No campaign object or live simulation buffer crosses this boundary. */
final class GpuWork {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile boolean ready;
    private static volatile ExecutorService executor;
    private static GpuDriver driver; // confined to executor
    private static volatile GpuProfile profile;
    static final int MIN_BATCH = 512;

    private static void status(String value) {
        System.setProperty("xcore.gpu.status", value);
        System.out.println("XCORE GPU " + value);
    }

    static void start(boolean enabled) {
        if (!enabled) { status("disabled"); return; }
        if (!GpuWork.class.getModule().isNativeAccessEnabled()) {
            status("CPU fallback (native access unavailable)");
            return;
        }
        status("initializing");
        executor = Executors.newSingleThreadExecutor(r -> Thread.ofPlatform().daemon()
            .inheritInheritableThreadLocals(false).name("xCORE-GPU").unstarted(() -> {
                try { r.run(); }
                finally { if (driver != null) driver.close(); }
            }));
        Runtime.getRuntime().addShutdownHook(new Thread(GpuWork::stop, "xCORE-GPU-close"));
        executor.execute(() -> {
            try {
                open();
                if (executor.isShutdown()) return;
                if (GpuRouter.enabled) profile = GpuProfile.open(driver);
                if (executor.isShutdown()) {
                    if (profile != null) profile.close();
                    return;
                }
                ready = true;
                status("on: " + driver.name + " (distances, combat grids, range checks and trade)");
            } catch (Throwable t) { disable(t); }
        });
    }

    /** Use the first graphics card that passes the checks. A faulty driver should not hide another card that works. */
    private static void open() throws Throwable {
        Throwable failed = null;
        for (int rank = 0; ; rank++) {
            try {
                driver = new GpuDriver(rank);
                check();
                return;
            } catch (GpuDriver.NoDevice end) {
                throw failed != null ? failed : end;
            } catch (Throwable t) {
                System.err.println("XCORE GPU skipped a device: " + t);
                failed = t;
                GpuDriver rejected = driver;
                driver = null;
                if (rejected != null) rejected.close();
            }
        }
    }

    /** Java's answers for uneven values, which a card that rounds loosely would miss. */
    private static void check() throws Throwable {
        int n = 4096;
        var random = new java.util.Random(71);
        float[] xy = new float[2*n], out = new float[n], triples = new float[3*n];
        for (int i = 0; i < xy.length; i++) xy[i] = random.nextFloat(-40000, 40000);
        for (int i = 0; i < triples.length; i++) triples[i] = i % 3 == 2 ? random.nextFloat(0, 500) : random.nextFloat(-40000, 40000);
        float cx = -7.25f, cy = 32.6f;
        for (float units : new float[]{0, 1, 137.7f}) {
            driver.run(xy, n, cx, cy, units, out);
            for (int i = 0; i < n; i++) if (distance(xy, n, i, cx, cy, units) != out[i]) throw new ArithmeticException("distance check");
        }
        for (boolean grid : new boolean[]{true, false}) {
            int[] result = new int[grid ? 4*n : n], expected = new int[result.length];
            float scale = grid ? 301.3f : 20000;
            driver.combat(grid, triples, n, cx, cy, scale, result);
            CombatBatch.calculate(grid, triples, 0, n, cx, cy, scale, expected, 0);
            if (!Arrays.equals(result, expected)) throw new ArithmeticException(grid ? "grid check" : "range check");
        }
        trade(new int[]{3, 5, 7, 7, 3, 8, 2}, 1, 0);
    }

    private static float distance(float[] xy, int n, int i, float cx, float cy, float units) {
        float dx = cx - xy[i], dy = cy - xy[n + i];
        float squared = dx * dx + dy * dy;
        return units == 0 ? squared : (float)Math.sqrt(squared) / units;
    }

    static void stop() {
        ready = false;
        ExecutorService ex = executor;
        if (ex == null) return;
        ex.shutdown();
        try { ex.awaitTermination(1, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (profile != null) profile.close();
    }

    private static void disable(Throwable t) {
        ready = false;
        status("CPU fallback (" + t + ")");
        executor.shutdown();
    }

    // While the GPU handles the tail, the calling thread and remaining CPU workers handle the prefix.
    static Future<float[]> submit(float[] x, float[] y, int n, float cx, float cy, float units) {
        return dispatch(n, 2, () -> {
            int count = Math.min(GpuDriver.CAPACITY, n / 2);
            float[] xy = new float[2 * count];
            System.arraycopy(x, n - count, xy, 0, count);
            System.arraycopy(y, n - count, xy, count, count);
            return () -> {
                float[] out = new float[count];
                driver.run(xy, count, cx, cy, units, out);
                for (int i : new int[]{0, count / 2, count - 1})
                    if (distance(xy, count, i, cx, cy, units) != out[i]) throw new ArithmeticException("distance mismatch");
                return out;
            };
        });
    }

    static boolean available() { return ready && !busy.get(); }

    static Future<int[]> submitCombat(boolean grid, float[] input, int n, float x, float y, float scale) {
        return dispatch(n, CombatBatch.minimum(grid), () -> {
            int count = CombatBatch.deviceCount(n);
            float[] copy = Arrays.copyOfRange(input, 3*(n-count), 3*n);
            return () -> combat(grid, copy, count, x, y, scale);
        });
    }

    private static int[] combat(boolean grid, float[] copy, int count, float x, float y, float scale) throws Throwable {
        int width = grid ? 4 : 1;
        int[] result = new int[width * count], expected = new int[width];
        driver.combat(grid, copy, count, x, y, scale, result);
        for (int i : new int[]{0, count / 2, count - 1}) {
            CombatBatch.calculate(grid, copy, i, i+1, x, y, scale, expected, 0);
            for (int j = 0; j < width; j++) if (result[width*i+j] != expected[j])
                throw new ArithmeticException("combat mismatch");
        }
        return result;
    }

    static Future<int[]> submitTrade(int[] input, int rows) {
        if (rows < 8 || input.length == input[3*(rows/2)]) return null;
        // This array is fresh and immutable for the entire allocation, including a late readback.
        return dispatch(rows, 8, () -> () -> trade(input, rows, rows/2));
    }

    private static int[] trade(int[] input, int rows, int first) throws Throwable {
        int[] moves = driver.trade(input, rows, first);
        int base = input[3*first];
        for (int row : new int[]{first, (rows+first)/2, rows-1}) {
            int lo = input[3*row], end = input[3*row+2];
            if (lo == end) continue;
            int[] check = new int[3*(end-lo)];
            TradeWork.match(input, check, row, row+1, lo);
            for (int j = 0, k = 3*(lo-base); j < check.length; j += 3, k += 3) {
                if (check[j+2] != moves[k+2] || check[j+2] != 0 &&
                    (check[j] != moves[k] || check[j+1] != moves[k+1]))
                    throw new ArithmeticException("trade mismatch");
                if (check[j+2] == 0) break;
            }
        }
        return moves;
    }

    private interface DeviceTask<T> { T compute() throws Throwable; }

    // Copy on the caller only after acquiring both resources. Device tasks own their buffers.
    private static <T> Future<T> dispatch(int n, int minimum, Supplier<DeviceTask<T>> snapshot) {
        if (!ready || n < minimum || !busy.compareAndSet(false, true)) return null;
        if (Agent.reserve(1) == 0) { busy.set(false); return null; }
        boolean queued = false;
        try {
            DeviceTask<T> task = snapshot.get();
            Future<T> result = executor.submit(() -> {
                try { return task.compute(); }
                catch (Throwable t) {
                    disable(t);
                    return null;
                } finally {
                    Agent.release(1);
                    busy.set(false);
                }
            });
            queued = true;
            return result;
        } catch (RejectedExecutionException closing) {
            return null;
        } finally {
            if (!queued) { Agent.release(1); busy.set(false); }
        }
    }

    static <T> boolean collect(Future<T> pending, int offset, T output) {
        try {
            T tail = pending.get(3, TimeUnit.MILLISECONDS);
            if (tail == null) return false;
            System.arraycopy(tail, 0, output, offset, java.lang.reflect.Array.getLength(tail));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | CancellationException ignored) {
            // A late result has its own arrays and cannot overwrite the CPU fallback.
        }
        return false;
    }
}
