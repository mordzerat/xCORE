package xcore.agent;

import com.fs.starfarer.util.IntervalTracker;

/** Uses the game's own timer class. */
public class StaggerTest {
    private static final float DT = 1f / 30;

    private static void timers(int frames) {
        System.setProperty(Stagger.PROPERTY, Integer.toString(frames));
        int[] perUpdate = new int[200];
        int late = 0;
        for (int i = 0; i < 400; i++) {
            var timer = new IntervalTracker(.41f, .41f);
            float elapsed = 0;
            int due = -1;
            for (int u = 0; u < perUpdate.length; u++) {
                // Each timer sees the same update numbers, as it would inside one battle.
                Stagger.next(true);
                elapsed += DT;
                if (due < 0 && elapsed >= .41f) due = u;
                Stagger.tick(timer, DT);
                if (!timer.intervalElapsed()) { assert due < 0 || u - due < Math.max(1, frames) : "waited too long"; continue; }
                assert due >= 0 : "ran early";
                int wait = u - due;
                late = Math.max(late, wait);
                assert Math.abs(timer.getIntervalDuration() - .41f - wait * DT) <= DT : "duration";
                perUpdate[u]++;
                elapsed = 0;
                due = -1;
            }
        }
        assert frames > 1 ? late == frames - 1 : late == 0 : frames + " updates, waited " + late;
        int first = 0, most = 0;
        for (int n : perUpdate) { if (first == 0) first = n; most = Math.max(most, n); }
        if (frames > 1) assert first < 400 * 2 / frames : "first evaluations stay together " + first;
        else assert first == 400;
    }

    public static void main(String[] args) {
        AiPass.enabled = true;
        for (int frames : new int[]{0, 3, 4, 5, 6}) timers(frames);

        // Every module gets exactly one turn in each group of updates.
        for (int i = 0; i < 100; i++) {
            Object module = new Object();
            int turns = 0;
            for (int u = 0; u < 6; u++) { Stagger.next(true); if (!Stagger.defer(module)) turns++; }
            assert turns == 1;
        }
        // A forced evaluation runs at once.
        for (int i = 0; i < 50; i++) {
            var timer = new IntervalTracker(5, 5);
            Stagger.next(true);
            timer.forceIntervalElapsed();
            Stagger.tick(timer, DT);
            assert timer.intervalElapsed();
        }
        // Small battles, a finished battle and a stopped AI pass never wait.
        for (int mode = 0; mode < 3; mode++) {
            Stagger.next(mode != 0);
            if (mode == 1) Stagger.clear();
            if (mode == 2) AiPass.enabled = false;
            for (int i = 0; i < 50; i++) assert !Stagger.defer(new Object());
        }
        System.out.println("StaggerTest passed");
    }
}
