package xcore.agent;

import com.fs.starfarer.campaign.BaseCampaignEntity;
import com.fs.starfarer.campaign.StarSystem;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/** Snapshot positions for a single cursor or communications query, retaining vanilla iterator order. */
public final class CursorWork implements Iterator<Object> {
    private static final int MIN = 512;
    private static final ClassValue<Boolean> plainLocation = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try { return type.getMethod("getLocation").getDeclaringClass() == BaseCampaignEntity.class; }
            catch (ReflectiveOperationException ignored) { return false; }
        }
    };

    private final float cx, cy;
    private final Iterator<?> source;
    private final float[] x, y, ranges;
    private int index = -1;

    private CursorWork(List<?> entries, Vector2f center) {
        int n = entries.size();
        source = entries.iterator();
        cx = center.x;
        cy = center.y;
        x = new float[n];
        y = new float[n];
        ranges = new float[n];
        for (int i = 0; i < n; i++) {
            Object item = entries.get(i);
            Vector2f v = null;
            if (item instanceof BaseCampaignEntity e && plainLocation.get(e.getClass())) v = e.getLocation();
            else if (item != null && item.getClass() == StarSystem.class) v = ((StarSystem)item).getLocation();
            if (v != null) { x[i] = v.x; y[i] = v.y; }
        }
        SpatialWork.distances(x, y, ranges, n, cx, cy, 1);
    }

    public static Iterator<?> iterator(List<?> entries, Vector2f center) {
        if (entries.size() < MIN || !(entries instanceof RandomAccess) || center == null) return entries.iterator();
        return new CursorWork(entries, center);
    }

    public boolean hasNext() { return source.hasNext(); }

    public Object next() {
        Object item = source.next();
        index++;
        return item;
    }

    // Input callbacks, terrain plugins or nested UI queries can move objects during iteration.
    // Use a prediction only while both endpoints still match the current call.
    public static float distance(Vector2f center, Vector2f position, Iterator<?> entries) {
        if (entries instanceof CursorWork b && b.index >= 0 && b.index < b.x.length
            && b.cx == center.x && b.cy == center.y && b.x[b.index] == position.x && b.y[b.index] == position.y)
            return b.ranges[b.index];
        float dx = center.x - position.x, dy = center.y - position.y;
        return (float)Math.sqrt(dx * dx + dy * dy);
    }
}
