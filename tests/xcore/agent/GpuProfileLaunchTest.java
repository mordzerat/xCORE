package xcore.agent;

import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Run in successive JVMs against an isolated copy of the packaged agent and a real CUDA driver. */
public final class GpuProfileLaunchTest {
    public static void main(String[] args) throws Exception {
        Path mod = Path.of(args[0]).toAbsolutePath();
        if (!GpuProfile.directory().equals(mod.resolve("profiles"))) throw new AssertionError("wrong mod directory");
        Path expected = mod.getParent().resolve("expected.bin");
        int launch = Integer.parseInt(args[1]);
        AiPass.fixed = Agent.processors;
        CampaignWork.start(0);
        GpuRouter.enabled = true;
        CudaWork.start(true);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!CudaWork.available() && System.nanoTime() < end) Thread.sleep(10);
        assert CudaWork.available() : System.getProperty("xcore.cuda.status");
        String status = System.getProperty("xcore.cuda.profile", "");
        byte[] initial = GpuProfileTest.state();
        if (launch == 1) {
            assert status.equals("new") : status;
        } else {
            assert status.startsWith("restored ") : status;
            assert Arrays.equals(initial, Files.readAllBytes(expected)) : "did not resume exact routing state";
            assert !GpuRouter.DISTANCE.band(1382).next().sample() : "restarted sampling on launch";
        }

        int n = 1382;
        float[] x = new float[n], y = new float[n], result = new float[n];
        Arrays.fill(x, 3);
        Arrays.fill(y, 4);
        int used = 0;
        boolean reprobed = false;
        // A restored GPU route can miss a deadline at the end of its 256-call
        // interval. That starts a fresh 1,024-call CPU interval before probing.
        int attempts = launch == 2 ? 256 + 1024 + 2 * GpuRouter.Band.SAMPLES + 1 : 16;
        for (int i=0; i<attempts; i++) {
            Arrays.fill(result, -1);
            if (SpatialWork.distances(x, y, result, n, 0, 0, 1)) used++;
            for (float v : result) assert v == 5;
            if (launch == 2 && i > 50) {
                if (GpuRouter.DISTANCE.band(n).status().startsWith("sampling")) reprobed = true;
                else if (reprobed) break; // Persist a settled choice for launch 3.
            }
        }
        assert launch != 2 || reprobed : "did not resample after restoring";
        assert GpuRouter.summary().contains("DISTANCE[1024]");
        byte[] after = GpuProfileTest.state();
        assert !Arrays.equals(initial, after);
        Files.write(expected, after);
        System.out.println("GpuProfileLaunchTest passed launch=" + launch + " accepted=" + used + " " + GpuRouter.summary().strip());
        // Let the real CUDA shutdown hook flush the profile.
    }
}
