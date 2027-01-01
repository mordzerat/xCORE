package xcore.agent;

import java.util.Random;

/** Explicit hardware check. The regular test suite must also work without a supported graphics card. */
public class GpuTest {
    public static void main(String[] args) throws Throwable {
        Random r = new Random(3107);
        try (GpuDriver gpu = new GpuDriver(0)) {
            System.out.println("Testing " + gpu.name);
            for (int rows : new int[]{1, 255, 256, 257, 513}) {
                int[] orders = new int[rows*64];
                int at = 3*rows;
                for (int i = 0; i < rows; i++) {
                    int n = i % 17 == 1 ? 0 : 2+r.nextInt(60);
                    orders[3*i] = at;
                    orders[3*i+1] = n == 0 ? at : at+1+r.nextInt(n-1);
                    for (int j = 0; j < n; j++) orders[at++] = 1+r.nextInt(100);
                    orders[3*i+2] = at;
                }
                orders = java.util.Arrays.copyOf(orders, at);
                for (int first : new int[]{0, rows/2}) {
                    int[] moves = gpu.trade(orders, rows, first);
                    int[] expected = new int[moves.length];
                    TradeWork.match(orders, expected, first, rows, orders[3*first]);
                    for (int i = first; i < rows; i++) {
                        int end = 3*(orders[3*i+2]-orders[3*first]);
                        for (int j = 3*(orders[3*i]-orders[3*first]); j < end; j += 3) {
                            assert expected[j+2] == moves[j+2];
                            if (expected[j+2] == 0) break;
                            assert expected[j] == moves[j] && expected[j+1] == moves[j+1];
                        }
                    }
                }
            }
            for (int n : new int[]{1, 255, 256, 257, 20317, 65536, GpuDriver.COMBAT_CAPACITY, GpuDriver.CAPACITY}) {
                float[] xy = new float[n * 2], out = new float[n];
                for (int i = 0; i < xy.length; i++) xy[i] = r.nextFloat(-80000f, 80000f);
                float cx = -7.25f, cy = 32.5f;
                xy[0] = cx;
                xy[n] = cy;
                if (n <= GpuDriver.COMBAT_CAPACITY) {
                    float[] input = new float[3*n];
                    for (int i = 0; i < n; i++) {
                        input[3*i] = i % 4 == 0 ? 300f * (i % 53 - 26) : xy[i];
                        input[3*i+1] = xy[n+i];
                        input[3*i+2] = i % 4 == 0 ? 0 : r.nextFloat(0, 500);
                    }
                    for (boolean grid : new boolean[]{true, false}) {
                        int[] gpuOut = new int[n * (grid ? 4 : 1)], expected = new int[gpuOut.length];
                        float x = grid ? 45 : cx, y = grid ? 17 : cy, scale = grid ? 300 : 40000;
                        gpu.combat(grid, input, n, x, y, scale, gpuOut);
                        CombatBatch.calculate(grid, input, 0, n, x, y, scale, expected, 0);
                        if (!java.util.Arrays.equals(gpuOut, expected)) throw new AssertionError("combat " + grid + " " + n);
                    }
                }
                for (float units : new float[]{0, 1, 2000f, 137.625f}) {
                    gpu.run(xy, n, cx, cy, units, out);
                    for (int i = 0; i < n; i++) {
                        float dx = cx - xy[i], dy = cy - xy[n + i];
                        float expected = units == 0 ? dx*dx + dy*dy : (float)Math.sqrt(dx * dx + dy * dy) / units;
                        if (Float.floatToIntBits(expected) != Float.floatToIntBits(out[i]))
                            throw new AssertionError("distance " + i + ": " + out[i] + " vs " + expected);
                    }
                }
            }
        }
        System.out.println("GpuTest passed");
    }
}
