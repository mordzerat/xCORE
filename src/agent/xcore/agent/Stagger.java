package xcore.agent;

import com.fs.starfarer.util.IntervalTracker;

/**
 * Spreads the AI's timed target and threat evaluations over a few combat updates in large battles.
 * Steering, shields, weapons and every other per-update command still run on every update.
 */
public final class Stagger {
    /** The menu writes this, so a change applies in the current battle. Below two means off. */
    static final String PROPERTY = "xcore.stagger";
    static final int MAX = 6;
    private static int update;
    private static volatile int frames;

    /** Called on the game thread before each AI pass. Workers see these values once the pass starts. */
    static void next(boolean large) {
        update++;
        frames = large ? Math.min(MAX, Integer.getInteger(PROPERTY, 0)) : 0;
    }

    static void clear() { frames = 0; }

    private static boolean early(Object module) {
        int n = frames;
        // Without the AI pass the update counter stands still, so nothing may wait for it.
        return n > 1 && AiPass.enabled && Math.floorMod(System.identityHashCode(module) + update, n) != 0;
    }

    /** Called where the attack AI would evaluate its targets. It stays due until its turn, at most five updates later. */
    public static boolean defer(Object module) { return early(module); }

    /** Advance an AI timer. One that would run out before its turn is lengthened, so its reported duration stays true. */
    public static void tick(IntervalTracker timer, float dt) {
        if (!timer.intervalElapsed() && early(timer)) {
            float left = timer.getRemaining();
            // Zero means the game asked for an evaluation right now. Leave half an update, so rounding cannot miss the turn.
            if (left > 0 && left <= dt) timer.forceCurrInterval(timer.getIntervalDuration() - left + 1.5f * dt);
        }
        timer.advance(dt);
    }
}
