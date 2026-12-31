package xcore.benchmark;

import java.util.Arrays;
import java.util.Locale;

/** Active wall time. The first callback after a pause only resets the clock. */
final class StageTimer {
    static final long SECOND = 1_000_000_000L;
    static final int WARMUP = 10, DURATION = 45;
    private long last, elapsed, measured, fighters;
    private int frames, stalls;
    private long[] intervals = new long[4096];
    private boolean suspended;

    StageTimer(long now) { last = now; }

    void suspend() { suspended = true; }

    boolean advance(long now, int aliveFighters) {
        long delta = now - last;
        last = now;
        if (suspended || delta <= 0) {
            suspended = false;
            return false;
        }
        if (elapsed >= WARMUP * SECOND) {
            if (frames == intervals.length) intervals = Arrays.copyOf(intervals, frames * 2);
            intervals[frames++] = delta;
            if (delta > 200_000_000L) stalls++;
            measured += delta;
            fighters += aliveFighters;
        }
        elapsed += delta;
        return elapsed >= DURATION * SECOND && frames > 0;
    }

    int seconds() { return (int) (elapsed / SECOND); }

    record Result(int dp, int carriers, int wings, double fighters, int frames,
                  double seconds, double fps, double p95, double worst, int stalls) {
        String line() {
            return String.format(Locale.ROOT, "%d DP   %.1f FPS   p95 %.0f ms   worst %.0f ms", dp, fps, p95, worst);
        }

        String csv() {
            return String.format(Locale.ROOT, "%d,%d,%d,%.1f,%d,%.3f,%.2f,%.2f,%.2f,%d",
                    dp, carriers, wings, fighters, frames, seconds, fps, p95, worst, stalls);
        }
    }

    Result result(int dp, int carriers, int wings) {
        if (frames == 0) throw new IllegalStateException("No measured frames");
        Arrays.sort(intervals, 0, frames);
        double seconds = (double) measured / SECOND;
        return new Result(dp, carriers, wings, (double) fighters / frames, frames, seconds, frames / seconds,
                intervals[(int)Math.ceil(.95 * frames) - 1] / 1e6, intervals[frames - 1] / 1e6, stalls);
    }
}
