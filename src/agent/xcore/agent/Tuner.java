package xcore.agent;

import java.util.*;

/**
 * Interleave candidate thread counts so they see similar combat workloads. Compare their medians and keep an
 * established choice within 7% of the fastest. Otherwise use the smallest count within that margin.
 */
final class Tuner {
    static final int WARMUP = 300, ROUNDS = 24, AGAIN = 900, RETUNE = 3000, PATIENCE = 4;
    static final double MARGIN = 1.07, STEADY = 2;

    final int[] steps, samples;
    final long[][] times;
    int chosen, wait = WARMUP, turn, decisions, uneven;
    double serialMs, chosenMs;

    Tuner(int processors) {
        this(processors, false);
    }

    Tuner(int processors, boolean crowded) {
        // Include the caller. Keep the starting choice measurable even on nonstandard CPU counts.
        int half = Math.ceilDiv(processors, 2);
        int min = crowded ? Math.min(processors, Math.max(3, half)) : 1;
        chosen = crowded ? processors : half;
        steps = java.util.stream.IntStream.of(1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, half, processors)
                .filter(n -> n >= min && n <= processors).distinct().sorted().toArray();
        samples = new int[steps.length];
        times = new long[steps.length][ROUNDS];
    }

    /** Threads to use for the next pass. */
    int threads() { return wait > 0 ? chosen : steps[candidate()]; }
    private int candidate() { return (turn + turn / steps.length) % steps.length; }

    boolean record(long nanos) { return record(nanos, threads()); }

    /** Total threads including the game thread. Report only the first choice and subsequent changes. */
    boolean record(long nanos, int actualThreads) {
        if (wait > 0) { wait--; return false; }
        int i = candidate();
        // A small fleet or a busy worker pool can prevent a full trial. Move on without scoring it.
        if (actualThreads == steps[i]) times[i][samples[i]++] = nanos;
        if (++turn < steps.length * ROUNDS) return false;
        turn = 0;
        wait = AGAIN;
        boolean changed = decide();
        Arrays.fill(samples, 0);
        return changed;
    }

    private boolean decide() {
        double[] ms = new double[steps.length], spread = new double[steps.length];
        double best = Double.POSITIVE_INFINITY;
        int valid = 0;
        for (int i = 0; i < steps.length; i++) {
            int n = samples[i];
            if (n < ROUNDS / 2) { ms[i] = Double.POSITIVE_INFINITY; continue; }
            long[] t = times[i];
            Arrays.sort(t, 0, n);
            ms[i] = t[n / 2] / 1e6;
            best = Math.min(best, ms[i]);
            spread[valid++] = (double) t[3 * n / 4] / Math.max(1, t[n / 4]);
        }
        if (valid < Math.min(2, steps.length)) return false;
        Arrays.sort(spread, 0, valid);
        double jumps = spread[valid / 2];
        if (jumps > STEADY && ++uneven <= PATIENCE) {
            System.out.printf(Locale.ROOT, "XCORE timing: too uneven (%.1f), staying at %d%n", jumps, chosen);
            return false;
        }
        uneven = 0;
        int before = chosen, at = Arrays.binarySearch(steps, chosen);
        if (decisions == 0 || ms[at] > best * MARGIN) {
            at = 0;
            while (ms[at] > best * MARGIN) at++;
        }
        chosen = steps[at];
        chosenMs = ms[at];
        serialMs = steps[0] == 1 && Double.isFinite(ms[0]) ? ms[0] : 0;
        StringBuilder s = new StringBuilder("XCORE timing:");
        for (int i = 0; i < steps.length; i++) if (Double.isFinite(ms[i]))
            s.append(String.format(Locale.ROOT, " %d=%.2fms", steps[i], ms[i]));
        System.out.println(s.append(" -> ").append(chosen));
        // Revisit early choices after compilation and first contact between the fleets.
        wait = ++decisions < 3 ? AGAIN : RETUNE;
        return decisions == 1 || chosen != before;
    }
}
