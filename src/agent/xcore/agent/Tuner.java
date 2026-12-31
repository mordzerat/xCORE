package xcore.agent;

import java.util.*;

/**
 * Picks the thread count by timing. Consecutive passes do nearly the same work, so each candidate gets every n-th pass
 * and the medians are compared. More threads must earn their place: the smallest count within 7% of the best one wins.
 */
final class Tuner {
    static final int WARMUP = 300, ROUNDS = 24, RETUNE = 3000;
    static final double MARGIN = 1.07;

    final int[] steps;
    int chosen, wait = WARMUP, turn;
    int[] trial;
    long[][] times;
    boolean tuned;
    double serialMs, chosenMs;

    Tuner(int processors) {
        steps = java.util.stream.IntStream.of(1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, processors)
                .filter(n -> n <= processors).distinct().toArray();
        chosen = Math.min(4, steps[steps.length - 1]);
    }

    /** Threads to use for the next pass. */
    int threads() { return trial == null ? chosen : trial[(turn + turn / trial.length) % trial.length]; }

    /** Reports a pass that had enough ships to be worth measuring. Returns true when a decision was made. */
    boolean record(long nanos) {
        if (trial == null) {
            if (--wait > 0) return false;
            trial = tuned ? neighbours() : steps.clone();
            times = new long[trial.length][ROUNDS];
            turn = 0;
            return false;
        }
        times[(turn + turn / trial.length) % trial.length][turn / trial.length] = nanos;
        if (++turn < trial.length * ROUNDS) return false;
        double[] ms = new double[trial.length];
        double best = Double.MAX_VALUE;
        for (int i = 0; i < trial.length; i++) { Arrays.sort(times[i]); ms[i] = times[i][ROUNDS / 2] / 1e6; best = Math.min(best, ms[i]); }
        for (int i = 0; i < trial.length; i++) if (ms[i] <= best * MARGIN) { chosen = trial[i]; chosenMs = ms[i]; break; }
        if (trial[0] == 1) serialMs = ms[0];
        StringBuilder s = new StringBuilder("XCORE timing:");
        for (int i = 0; i < trial.length; i++) s.append(String.format(Locale.ROOT, " %d=%.2fms", trial[i], ms[i]));
        System.out.println(s.append(" -> ").append(chosen));
        trial = null; tuned = true; wait = RETUNE;
        return true;
    }

    int[] neighbours() {
        int at = Arrays.binarySearch(steps, chosen);
        return Arrays.copyOfRange(steps, Math.max(0, at - 1), Math.min(steps.length, at + 2));
    }
}
