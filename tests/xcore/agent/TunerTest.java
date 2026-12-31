package xcore.agent;

/** The tuner must find the fastest count, prefer fewer threads when it hardly matters, and respect small CPUs. */
public class TunerTest {
    static int choose(int processors, java.util.function.IntToDoubleFunction ms) {
        Tuner t = new Tuner(processors);
        for (int i = 0; i < 100000; i++) if (t.record((long) (ms.applyAsDouble(t.threads()) * 1e6))) return t.chosen;
        throw new AssertionError("never decided");
    }
    static void expect(int want, int got, String what) { if (want != got) throw new AssertionError(what + ": expected " + want + ", got " + got); }

    public static void main(String[] a) {
        expect(1, choose(1, n -> 12.0 / n), "single processor");
        expect(12, choose(12, n -> 12.0 / n), "scales well");
        expect(3, choose(12, n -> n <= 3 ? 12.0 / n : 4.0), "more threads do not help");
        expect(4, choose(12, n -> n >= 6 ? 2.95 : 12.0 / n), "small gain is not worth it");
        expect(1, choose(12, n -> 5.0 + n), "threads only cost time");
        expect(2, choose(2, n -> 12.0 / n), "two processors");
        expect(32, choose(32, n -> 12.0 / n), "large CPU");
        Tuner t = new Tuner(12);
        java.util.Random r = new java.util.Random(1);
        boolean done = false;
        for (int i = 0; i < 100000 && !done; i++) done = t.record((long) (12e6 / t.threads() * (1 + r.nextDouble() * 0.2) * (r.nextInt(20) == 0 ? 5 : 1)));
        expect(12, t.chosen, "noisy timings");
        System.out.println("TunerTest passed");
    }
}
