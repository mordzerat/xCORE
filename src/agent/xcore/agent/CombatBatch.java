package xcore.agent;

/** Packed (x, y, radius) triples. No engine references are visible to CPU workers. */
final class CombatBatch {
    private static final int MINIMUM = 512;
    // Handing work to other threads costs more than it saves below these sizes.
    private static final int SPLIT_GRID = 1 << 15, SPLIT_RANGE = 1 << 16;

    // Small lists keep the engine's own iterator, avoiding the snapshot.
    static boolean accepts(int n) { return n >= MINIMUM; }

    static int threads(boolean grid, int n) {
        return n < (grid ? SPLIT_GRID : SPLIT_RANGE) ? 1 : AiPass.computeThreads();
    }

    float[] input = new float[0];
    int[] result = new int[0];

    void reserve(int n, boolean grid) {
        if (input.length < 3*n) input = new float[Math.max(3*n, 2*input.length)];
        int size = grid ? 4*n : n;
        if (result.length < size) result = new int[Math.max(size, 2*result.length)];
    }

    void run(boolean grid, int n, float x, float y, float scale) {
        float[] in = input;
        int[] out = result;
        int width = grid ? 4 : 1, threads = threads(grid, n);
        CampaignWork.Range cpu = (from, to) -> calculate(grid, in, from, to, x, y, scale, out, width*from);
        if (threads < 2 || !CampaignWork.run(n, MINIMUM, threads, cpu)) cpu.run(0, n);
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
