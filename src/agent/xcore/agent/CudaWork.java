package xcore.agent;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.Arrays;

/** A single optional CUDA lane. No campaign object or live simulation buffer crosses this boundary. */
final class CudaWork {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile boolean ready;
    private static volatile ExecutorService executor;
    private static CudaDriver driver; // confined to executor
    private static volatile GpuProfile profile;
    static final int MIN_BATCH = 512;

    private static void status(String value) {
        System.setProperty("xcore.cuda.status", value);
        System.out.println("XCORE CUDA " + value);
    }

    static void start(boolean enabled) {
        if (!enabled) { status("disabled"); return; }
        if (!CudaWork.class.getModule().isNativeAccessEnabled()) {
            status("CPU fallback (native access unavailable)");
            return;
        }
        status("initializing");
        executor = Executors.newSingleThreadExecutor(r -> Thread.ofPlatform().daemon()
            .inheritInheritableThreadLocals(false).name("xCORE-CUDA").unstarted(() -> {
                try { r.run(); }
                finally { if (driver != null) driver.close(); }
            }));
        Runtime.getRuntime().addShutdownHook(new Thread(CudaWork::stop, "xCORE-CUDA-close"));
        executor.execute(() -> {
            try {
                driver = new CudaDriver();
                float[] check = new float[3];
                driver.run(new float[]{3, -5, 0, 4, 12, 0}, 3, 0, 0, 1, check);
                if (check[0] != 5 || check[1] != 13 || check[2] != 0) throw new ArithmeticException("self-test");
                driver.run(new float[]{3, 4}, 1, 0, 0, 0, check);
                if (check[0] != 25) throw new ArithmeticException("squared distance");
                for (boolean grid : new boolean[]{true, false})
                    combat(grid, new float[]{3, 4, 0, -8, 0, 1, 9, 10, 4}, 3, 0, 0, 5);
                trade(new int[]{3, 5, 7, 7, 3, 8, 2}, 1, 0);
                if (executor.isShutdown()) return;
                if (GpuRouter.enabled) profile = GpuProfile.open(driver);
                if (executor.isShutdown()) {
                    if (profile != null) profile.close();
                    return;
                }
                ready = true;
                status("on (distances, combat grids, range checks and trade)");
            } catch (Throwable t) { disable(t); }
        });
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
            int count = Math.min(CudaDriver.CAPACITY, n / 2);
            float[] xy = new float[2 * count];
            System.arraycopy(x, n - count, xy, 0, count);
            System.arraycopy(y, n - count, xy, count, count);
            return () -> {
                float[] out = new float[count];
                driver.run(xy, count, cx, cy, units, out);
                for (int i : new int[]{0, count / 2, count - 1}) {
                    float dx = cx - xy[i], dy = cy - xy[count + i];
                    float d2 = dx * dx + dy * dy;
                    float expected = units == 0 ? d2 : (float)Math.sqrt(d2) / units;
                    if (expected != out[i]) throw new ArithmeticException("distance mismatch");
                }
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
