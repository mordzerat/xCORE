package xcore.agent;

import java.util.concurrent.atomic.AtomicReferenceArray;
import org.lwjgl.util.vector.Vector2f;

/**
 * Nothing moves during an AI pass, yet the line-of-fire checks turn the same ship outlines again for every pair of ships.
 * Remembers which outlines are already in place, so each one is turned once per pass. Outside a pass the game always turns them.
 */
public final class Outlines {
    private static final class Entry {
        final Object bounds;
        /** The pass in which the position below was finished. Written last and read first. */
        volatile int pass;
        float facing, x, y;
        Entry(Object bounds) { this.bounds = bounds; }
    }

    private static final boolean OFF = Boolean.getBoolean("xcore.nooutlines"); // test aid
    private static final int SIZE = 8192, PROBES = 8;
    private static final AtomicReferenceArray<Entry> table = new AtomicReferenceArray<>(SIZE);

    /** Lets go of the last battle. Only while no AI is running. */
    static void clear() { for (int i = 0; i < SIZE; i++) table.setPlain(i, null); }

    private static Entry find(Object bounds) {
        int at = System.identityHashCode(bounds);
        for (int i = 0; i < PROBES; i++) {
            Entry e = table.get(at + i & SIZE - 1);
            if (e != null && e.bounds == bounds) return e;
        }
        return null;
    }

    /** True if the outline already has this position. The caller then skips the work. */
    public static boolean ready(Object bounds, float facing, Vector2f at) {
        if (OFF || !View.running) return false;
        Entry e = find(bounds);
        return e != null && e.pass == AiPass.pass && e.facing == facing && e.x == at.x && e.y == at.y;
    }

    /** Called with the outline's monitor held. Checks again, because another thread may just have finished the same position. */
    public static boolean begin(Object bounds, float facing, Vector2f at) {
        if (OFF || !View.running) return false;
        if (ready(bounds, facing, at)) return true;
        Entry e = find(bounds);
        if (e != null) e.pass = 0; // pass numbers are never zero
        return false;
    }

    /** Called with the monitor still held, once every segment is in place. */
    public static void done(Object bounds, float facing, Vector2f at) {
        if (OFF || !View.running) return;
        int pass = AiPass.pass;
        Entry e = find(bounds);
        if (e == null) {
            e = new Entry(bounds);
            int first = System.identityHashCode(bounds), i = 0;
            for (; i < PROBES; i++) {
                int slot = first + i & SIZE - 1;
                Entry old = table.get(slot);
                // Only an outline that this pass has not used yet can give up its place.
                if ((old == null || old.pass != pass && old.pass != 0) && table.compareAndSet(slot, old, e)) break;
            }
            if (i == PROBES) return; // no room: the game keeps turning this one
        }
        e.facing = facing;
        e.x = at.x;
        e.y = at.y;
        e.pass = pass;
    }
}
