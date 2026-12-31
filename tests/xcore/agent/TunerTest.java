package xcore.agent;

import java.util.function.IntToDoubleFunction;

/** The tuner must find the fastest count, prefer fewer threads when it hardly matters, and respect small CPUs. */
public class TunerTest {
    static int choose(int processors, IntToDoubleFunction ms) {
        Tuner t = new Tuner(processors);
        for (int i = 0; i < 100000; i++) if (t.record((long) (ms.applyAsDouble(t.threads()) * 1e6))) return t.chosen;
        throw new AssertionError("never decided");
    }
    static void expect(int want, int got, String what) { if (want != got) throw new AssertionError(what + ": expected " + want + ", got " + got); }

    /** Simulate one complete measurement window, including its wait, regardless of processor count. */
    static boolean measure(Tuner t, IntToDoubleFunction ms, int limit, boolean noisy) {
        int wait = t.wait;
        for (int i = 0; i < wait; i++) if (t.record(1)) throw new AssertionError("decided while waiting");
        int passes = Tuner.ROUNDS * t.steps.length;
        for (int i = 0; i < passes; i++) {
            int requested = t.threads(), actual = Math.min(requested, limit);
            double scale = noisy && (i / t.steps.length) % 2 == 1 ? 8 : 1;
            // A clamped pass looks impossibly fast. It must never win the comparison.
            long nanos = actual == requested ? (long) (ms.applyAsDouble(actual) * scale * 1e6) : 1;
            boolean changed = t.record(nanos, actual);
            if (i == passes - 1) return changed;
            if (changed) throw new AssertionError("early decision");
        }
        throw new AssertionError("no trials");
    }

    static void retune() {
        Tuner t = new Tuner(32);
        expect(300, t.wait, "warmup");
        if (!measure(t, n -> 5.0 + n, 32, false)) throw new AssertionError("no initial choice");
        expect(1, t.chosen, "slow start");
        expect(900, t.wait, "first retry");
        measure(t, n -> 32.0 / n, 32, false);
        expect(32, t.chosen, "recover across distant counts");
        expect(900, t.wait, "second retry");
        measure(t, n -> 5.0 + n, 32, false);
        expect(1, t.chosen, "recover in the opposite direction");
        expect(3000, t.wait, "normal interval");
        measure(t, n -> n == 1 ? 11 : 10, 32, false);
        expect(2, t.chosen, "leave serial for a 10% timing difference");
        if (measure(t, n -> n == 1 ? 10 : 10.5, 32, false)) throw new AssertionError("changed on a near tie");
        expect(2, t.chosen, "stable near tie");
    }

    static void busy() {
        Tuner t = new Tuner(24);
        for (int i = 0; i < 4; i++) {
            if (measure(t, n -> 5.0 + n, 24, true)) throw new AssertionError("accepted noisy start");
            expect(12, t.chosen, "retain initial count");
            expect(900, t.wait, "retry noisy timings");
        }
        if (!measure(t, n -> 24.0 / n, 24, true)) throw new AssertionError("never decides under load");
        expect(24, t.chosen, "bounded deferral");
        if (measure(t, n -> 5.0 + n, 24, true)) throw new AssertionError("did not reset patience");
        measure(t, n -> 5.0 + n, 24, false);
        expect(1, t.chosen, "steady after a busy start");
    }

    static void limited() {
        Tuner t = new Tuner(24);
        if (measure(t, n -> 24.0 / n, 1, false)) throw new AssertionError("no comparison possible");
        expect(12, t.chosen, "all helpers busy");
        measure(t, n -> 24.0 / n, 16, false);
        expect(16, t.chosen, "only sixteen groups");
        measure(t, n -> 24.0 / n, 24, false);
        expect(24, t.chosen, "larger fleet");
        measure(t, n -> 24.0 / n, 12, false);
        expect(12, t.chosen, "no stale times for unavailable counts");

        // Intermittent contention. Only a count with at least half its samples can win.
        for (int available : new int[]{11, 12}) {
            Tuner dual = new Tuner(2);
            while (dual.wait > 0) dual.record(1);
            int attempts = 0;
            for (int i = 0; i < 2 * Tuner.ROUNDS; i++) {
                if (dual.threads() == 1) dual.record(2_000_000, 1);
                else if (++attempts <= available) dual.record(1_000_000, 2);
                else dual.record(30_000_000, 1);
            }
            expect(available == 12 ? 1 : 0, dual.decisions, "valid sample count " + available);
            expect(available == 12 ? 2 : 1, dual.chosen, "ignore shortfalls on a dual core");
        }
    }

    public static void main(String[] a) {
        for (int p = 1; p <= 256; p++) {
            Tuner heavy = new Tuner(p, true);
            expect(p, heavy.threads(), "start at full budget for crowded fleets");
            if (heavy.steps[0] < Math.min(p, Math.max(3, (p + 1) / 2))) throw new AssertionError("slow probe");
            if (p <= 12 && (!measure(heavy, n -> n, p, false) || p > 1 && heavy.serialMs != 0)) throw new AssertionError("invalid serial comparison");
            Tuner t = new Tuner(p);
            for (int i = 0; i < Tuner.WARMUP; i++) {
                expect((p + 1) / 2, t.threads(), "half budget during warmup");
                t.record(1);
            }
            if (java.util.Arrays.binarySearch(t.steps, t.chosen) < 0) throw new AssertionError("initial count missing");
            expect(p, t.steps[t.steps.length - 1], "full budget available after warmup");
        }
        for (int p : new int[]{1, 2, 3, 5, 12, 16, 24, 32, 96})
            expect(p, choose(p, n -> 12.0 / n), "scales to " + p);
        expect(3, choose(12, n -> n <= 3 ? 12.0 / n : 4.0), "more threads do not help");
        expect(4, choose(12, n -> n >= 6 ? 2.95 : 12.0 / n), "small gain is not worth it");
        expect(1, choose(12, n -> 5.0 + n), "threads only cost time");
        Tuner t = new Tuner(12);
        java.util.Random r = new java.util.Random(1);
        boolean done = false;
        for (int i = 0; i < 100000 && !done; i++) done = t.record((long) (12e6 / t.threads() * (1 + r.nextDouble() * 0.2) * (r.nextInt(20) == 0 ? 5 : 1)));
        expect(12, t.chosen, "noisy timings");
        retune();
        busy();
        limited();
        System.out.println("TunerTest passed");
    }
}
