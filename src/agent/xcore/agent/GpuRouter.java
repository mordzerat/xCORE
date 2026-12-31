package xcore.agent;

import java.io.*;
import java.util.Arrays;

/** Measurements of numeric batches. Never holds an engine object or buffer. */
enum GpuRouter {
    GRID, RANGE, DISTANCE, SQUARED, TRADE;

    static volatile boolean enabled;
    static final Route CPU = new Route(null, false, false);
    static final Route FIXED = new Route(null, true, false);
    private final Band[] bands = new Band[62];

    GpuRouter() {
        for (int i = 0; i < bands.length; i++) bands[i] = new Band();
    }

    // Two size bands per doubling. CPU worker count and device capacity can change
    // at different sizes, so a win in one band does not force larger transfers.
    static int index(int n) {
        int top = Integer.highestOneBit(n);
        return 2 * Integer.numberOfTrailingZeros(top) + (n - top >= Math.max(1, top / 2) ? 1 : 0);
    }

    Band band(int n) { return bands[index(n)]; }

    Route route(int n) {
        if (n <= 0 || !CudaWork.available()) return CPU;
        return band(n).next();
    }

    // Reuse these immutable choices. All timestamps and input snapshots belong to the caller.
    record Route(Band band, boolean gpu, boolean sample) {
        long start() { return sample ? System.nanoTime() : 0; }

        boolean finish(long start, boolean submitted, boolean accepted) {
            // A lost reservation is neither a device measurement nor a CPU baseline.
            if (band != null && gpu == submitted) {
                if (gpu && !accepted) band.miss();
                else if (sample) band.record(gpu, System.nanoTime() - start);
            }
            return accepted;
        }
    }

    static final class Band {
        static final int SAMPLES = 5;
        private final Route cpuProbe = new Route(this, false, true);
        private final Route gpuProbe = new Route(this, true, true);
        private final Route device = new Route(this, true, false);
        private final long[] cpu = new long[SAMPLES], gpu = new long[SAMPLES];
        private int cpus, gpus, skip, rounds, misses;
        private boolean useDevice;
        private long cpuNs, gpuNs;

        synchronized Route next() {
            if (skip > 0) {
                skip--;
                return useDevice ? device : CPU;
            }
            // No reservation while sampling. An unsupported list or abandoned call
            // cannot leave the next caller waiting for a measurement.
            return cpus <= gpus ? cpuProbe : gpuProbe;
        }

        synchronized void record(boolean deviceSample, long ns) {
            if (skip != 0 || ns < 0) return;
            if (deviceSample) {
                if (gpus == SAMPLES) return;
                gpu[gpus++] = ns;
            } else {
                if (cpus == SAMPLES) return;
                cpu[cpus++] = ns;
            }
            if (cpus < SAMPLES || gpus < SAMPLES) return;
            Arrays.sort(cpu);
            Arrays.sort(gpu);
            cpuNs = cpu[SAMPLES / 2];
            gpuNs = gpu[SAMPLES / 2];
            // Require a clear initial win and a smaller advantage to keep using CUDA.
            boolean faster = gpuNs < cpuNs - Math.max(1_000L, cpuNs / (useDevice ? 25 : 10));
            rounds++;
            choose(faster);
        }

        synchronized void miss() {
            misses++;
            choose(false);
        }

        private void choose(boolean deviceWins) {
            useDevice = deviceWins;
            cpus = gpus = 0;
            skip = interval(deviceWins);
        }

        private static int interval(boolean gpu) { return gpu ? 256 : 1024; }

        // The stream is memory-backed. Never hold a band lock during filesystem I/O.
        synchronized void snapshot(DataOutputStream out) throws IOException {
            boolean seen = rounds != 0 || misses != 0 || cpus != 0 || gpus != 0;
            out.writeBoolean(seen);
            if (!seen) return;
            out.writeBoolean(useDevice);
            out.writeInt(skip);
            out.writeInt(rounds);
            out.writeInt(misses);
            out.writeLong(cpuNs);
            out.writeLong(gpuNs);
            out.writeByte(cpus);
            out.writeByte(gpus);
            for (int i = 0; i < cpus; i++) out.writeLong(cpu[i]);
            for (int i = 0; i < gpus; i++) out.writeLong(gpu[i]);
        }

        private static long duration(DataInputStream in) throws IOException {
            long ns = in.readLong();
            if (ns < 0) throw new IOException("negative duration");
            return ns;
        }

        private void restore(DataInputStream in) throws IOException {
            useDevice = in.readBoolean();
            skip = in.readInt();
            rounds = in.readInt();
            misses = in.readInt();
            cpuNs = duration(in);
            gpuNs = duration(in);
            cpus = in.readUnsignedByte();
            gpus = in.readUnsignedByte();
            if (rounds < 0 || misses < 0 || skip < 0 || skip > interval(useDevice)
                    || (useDevice && rounds == 0) || cpus > SAMPLES || gpus > SAMPLES
                    || (cpus == SAMPLES && gpus == SAMPLES) || (skip > 0 && (cpus != 0 || gpus != 0)))
                throw new IOException("invalid routing state");
            for (int i = 0; i < cpus; i++) cpu[i] = duration(in);
            for (int i = 0; i < gpus; i++) gpu[i] = duration(in);
        }

        synchronized String status() {
            if (rounds == 0 && misses == 0 && cpus == 0 && gpus == 0) return "";
            return (skip == 0 ? "sampling" : useDevice ? "CUDA" : "CPU")
                    + " cpuNs=" + cpuNs + " hybridNs=" + gpuNs + " rounds=" + rounds + " misses=" + misses;
        }
    }

    static void snapshot(DataOutputStream out) throws IOException {
        for (GpuRouter kind : values()) {
            out.writeUTF(kind.name());
            for (Band band : kind.bands) band.snapshot(out);
        }
    }

    // Called before the CUDA worker publishes ready. Validate every band before installing any.
    static int restore(DataInputStream in) throws IOException {
        GpuRouter[] kinds = values();
        Band[][] loaded = new Band[kinds.length][];
        int count = 0;
        for (GpuRouter kind : kinds) {
            if (!kind.name().equals(in.readUTF())) throw new IOException("unknown operation");
            Band[] row = loaded[kind.ordinal()] = new Band[kind.bands.length];
            for (int i = 0; i < row.length; i++) {
                row[i] = new Band();
                if (in.readBoolean()) {
                    row[i].restore(in);
                    count++;
                }
            }
        }
        if (in.read() != -1) throw new IOException("unexpected profile data");
        for (GpuRouter kind : kinds)
            System.arraycopy(loaded[kind.ordinal()], 0, kind.bands, 0, kind.bands.length);
        return count;
    }

    static String summary() {
        StringBuilder out = new StringBuilder();
        for (GpuRouter kind : values()) {
            for (int i = 0; i < kind.bands.length; i++) {
                String status = kind.bands[i].status();
                if (status.isEmpty()) continue;
                int size = 1 << (i / 2);
                int low = size + (i % 2) * (size / 2);
                out.append(kind).append('[').append(low).append("] ").append(status).append('\n');
            }
        }
        return out.toString();
    }
}
