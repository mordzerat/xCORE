package xcore.agent;

/** Packed (x, y, radius) triples. No engine references are visible to CPU or CUDA workers. */
final class CombatBatch {
    private static final int CPU_MIN = 512;
    // -1 follows the router, 0 restores the 2.2.1 cutoffs, positive values force a minimum.
    static int cudaThreshold = -1;

    static int minimum(boolean grid) {
        int threshold = cudaThreshold;
        if (threshold < 0 && GpuRouter.enabled) return 1;
        return threshold > 0 ? threshold : (grid ? 2048 : 4096);
    }

    // Null keeps the engine's own iterator for small CPU-only lists, avoiding the snapshot.
    static GpuRouter.Route route(boolean grid, int n) {
        GpuRouter.Route route = GpuRouter.CPU;
        if (n >= minimum(grid) && threads() > 1) {
            if (cudaThreshold < 0 && GpuRouter.enabled)
                route = (grid ? GpuRouter.GRID : GpuRouter.RANGE).route(n);
            else if (CudaWork.available()) route = GpuRouter.FIXED;
        }
        return n < CPU_MIN && route == GpuRouter.CPU ? null : route;
    }

    private static int threads() {
        return AiPass.fixed > 0 ? AiPass.fixed : AiPass.tuner.chosen;
    }

    static int deviceCount(int n) {
        return n == 1 ? 1 : Math.min(CudaDriver.COMBAT_CAPACITY, n / 2);
    }
    float[] input = new float[0];
    int[] result = new int[0];

    void reserve(int n, boolean grid) {
        if (input.length < 3*n) input = new float[Math.max(3*n, 2*input.length)];
        int size = grid ? 4*n : n;
        if (result.length < size) result = new int[Math.max(size, 2*result.length)];
    }

    boolean run(boolean grid, int n, float x, float y, float scale, GpuRouter.Route route) {
        long start = route.start();
        float[] in = input;
        int[] out = result;
        int width = grid ? 4 : 1;
        int threads = threads();
        var pending = route.gpu() && threads > 1 ? CudaWork.submitCombat(grid, in, n, x, y, scale) : null;
        int prefix = pending == null ? n : n - deviceCount(n);
        CampaignWork.Range cpu = (from, to) -> calculate(grid, in, from, to, x, y, scale, out, width*from);
        if (prefix > 0 && !CampaignWork.run(prefix, CPU_MIN/2, threads - (pending == null ? 0 : 1), cpu)) cpu.run(0, prefix);
        boolean used = pending != null && CudaWork.collect(pending, width*prefix, out);
        if (pending != null && !used) cpu.run(prefix, n);
        return route.finish(start, pending != null, used);
    }

    static void calculate(boolean grid, float[] in, int from, int to, float cx, float cy, float scale,
                          int[] out, int at) {
        if (grid) {
            for (int i = 3*from; i < 3*to; i += 3) {
                float x = in[i], y = in[i+1], r = in[i+2];
                out[at++] = (int)(cx + (x - r) / scale);
                out[at++] = (int)(cy + (y - r) / scale);
                out[at++] = (int)(cx + (x + r) / scale);
                out[at++] = (int)(cy + (y + r) / scale);
            }
        } else {
            for (int i = 3*from; i < 3*to; i += 3) {
                float dx = in[i] - cx, dy = in[i+1] - cy, r = scale + in[i+2];
                out[at++] = dx*dx + dy*dy <= r*r ? 1 : 0;
            }
        }
    }
}
