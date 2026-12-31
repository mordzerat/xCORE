package xcore.agent;

import java.util.concurrent.*;

public final class GpuRouterTest {
    private static void train(GpuRouter.Band b, long cpu, long gpu) {
        for (int i = 0; i < GpuRouter.Band.SAMPLES; i++) {
            GpuRouter.Route a = b.next();
            assert a.sample() && !a.gpu();
            b.record(false, cpu);
            GpuRouter.Route d = b.next();
            assert d.gpu() && d.sample();
            // A single driver warmup or scheduling pause cannot decide a band.
            b.record(true, i == 0 ? 50_000_000 : gpu);
        }
    }

    public static void main(String[] args) throws Exception {
        assert GpuRouter.index(1) == 0 && GpuRouter.index(Integer.MAX_VALUE) == 61;
        assert GpuRouter.index(256) == GpuRouter.index(383);
        assert GpuRouter.index(384) != GpuRouter.index(383);
        assert GpuRouter.index(511) != GpuRouter.index(512);
        var a = new GpuRouter.Band();
        train(a, 100_000, 95_000);
        for (int i=0; i<1024; i++) assert a.next() == GpuRouter.CPU;
        train(a, 100_000, 50_000);
        for (int i=0; i<256; i++) assert a.next().gpu();
        train(a, 100_000, 95_000);
        var active = a.next();
        assert active.gpu() && !active.sample();
        active.finish(0, false, false);
        assert a.next().gpu(); // no CUDA reservation
        active.finish(0, true, false);
        assert a.next() == GpuRouter.CPU; // late result
        var b = new GpuRouter.Band();
        train(b, 400, 100);
        assert b.next() == GpuRouter.CPU;
        // Concurrent calls may finish out of order. No locks are held across real work.
        try (var pool = Executors.newFixedThreadPool(8)) {
            var runs = new java.util.ArrayList<Future<?>>();
            for (int i=0; i<8; i++) runs.add(pool.submit(() -> {
                for (int j=0; j<10000; j++) {
                    var r = b.next();
                    if (r.sample()) b.record(r.gpu(), r.gpu() ? 10_000 : 20_000);
                }
            }));
            for (var run : runs) run.get(5, TimeUnit.SECONDS);
        }
        assert b.status().contains("hybridNs=10000");
        System.out.println("GpuRouterTest passed");
    }
}
