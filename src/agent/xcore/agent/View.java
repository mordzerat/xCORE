package xcore.agent;

import com.fs.starfarer.api.combat.ShipwideAIFlags;
import java.util.*;

/**
 * What one ship's AI sees of other ships during its turn. The game's AI often asks twice, first "is there a target" and
 * then "use that target". Other threads may change the answer in between, so the first answer is kept until the turn ends.
 */
public final class View {
    private static final int SIZE = 4096;
    /** True while AIs run on several threads. Written before the threads are woken. */
    static boolean running;
    private static final boolean OFF = Boolean.getBoolean("xcore.noview"), DELAY = Boolean.getBoolean("xcore.delay"); // test aids

    private final Object[] owner = new Object[SIZE], kind = new Object[SIZE], value = new Object[SIZE];
    private final boolean[] has = new boolean[SIZE];
    private final int[] stamp = new int[SIZE];
    private int now = 1, used;
    private boolean raw;
    private Object self, battle;

    /** Starts a turn. The AI's own state is always read live. */
    static void begin(Object ai, Object battle) {
        View v = Local.get().view;
        if (v.battle != battle) { v.forget(); v.battle = battle; }
        v.self = ai;
        v.clear();
    }

    void forget() { battle = self = null; raw = false; Arrays.fill(owner, null); Arrays.fill(kind, null); Arrays.fill(value, null); clear(); }

    private void clear() { now++; used = 0; }

    private int find(Object o, Object k) {
        for (int i = System.identityHashCode(o) * 31 + System.identityHashCode(k) & SIZE - 1; ; i = i + 1 & SIZE - 1)
            if (stamp[i] != now || owner[i] == o && kind[i] == k) return i;
    }

    private void store(int i, Object o, Object k, Object v, boolean h) {
        if (stamp[i] != now) {
            if (used > SIZE / 2) { clear(); i = find(o, k); }
            stamp[i] = now; owner[i] = o; kind[i] = k; used++;
        }
        value[i] = v; has[i] = h;
    }

    private static void delay() {
        if (DELAY && java.util.concurrent.ThreadLocalRandom.current().nextInt(40) == 0) java.util.concurrent.locks.LockSupport.parkNanos(50_000);
    }

    // ---- a ship's target, or an AI's current maneuver
    public static Object read(Object live, Object owner, Object kind) {
        if (!running) return live;
        View v = Local.get().view;
        if (OFF || v.self == owner) { delay(); return live; }
        int i = v.find(owner, kind);
        if (v.stamp[i] == v.now) return v.value[i];
        v.store(i, owner, kind, live, true);
        delay();
        return live;
    }
    public static void wrote(Object value, Object owner, Object kind) {
        if (!running) return;
        View v = Local.get().view;
        v.store(v.find(owner, kind), owner, kind, value, true);
    }

    // ---- AI flags. The caller holds the flags object's monitor, so "is it set" and its value are taken together.
    public static Object custom(Object live, ShipwideAIFlags flags, ShipwideAIFlags.AIFlags flag) {
        if (!running || OFF) return live;
        View v = Local.get().view;
        if (v.raw) return live;
        int i = v.find(flags, flag);
        if (v.stamp[i] == v.now) return v.value[i];
        v.raw = true;
        boolean h = flags.hasFlag(flag);
        v.raw = false;
        v.store(i, flags, flag, live, h);
        return live;
    }
    public static boolean has(boolean live, ShipwideAIFlags flags, ShipwideAIFlags.AIFlags flag) {
        if (!running || OFF) return live;
        View v = Local.get().view;
        if (v.raw) return live;
        int i = v.find(flags, flag);
        if (v.stamp[i] == v.now) return v.has[i];
        v.raw = true;
        Object c = flags.getCustom(flag);
        v.raw = false;
        v.store(i, flags, flag, c, live);
        return live;
    }
    /** This AI changed a flag, so read it again next time. */
    public static void changed(ShipwideAIFlags flags, ShipwideAIFlags.AIFlags flag) {
        if (!running || OFF) return;
        View v = Local.get().view;
        int i = v.find(flags, flag);
        if (v.stamp[i] != v.now) return;
        v.raw = true;
        v.has[i] = flags.hasFlag(flag);
        v.value[i] = flags.getCustom(flag);
        v.raw = false;
    }
    public static void expired() { if (running) Local.get().view.clear(); }
}
