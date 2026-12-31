package xcore.agent;

import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.BaseCampaignEntity;
import com.fs.starfarer.campaign.StarSystem;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.combat.entities.BaseEntity;
import com.fs.starfarer.combat.entities.Ship;
import java.lang.reflect.Method;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/** One list traversal, never a cache across frames. The original iterator still visits every object. */
public final class ModWork implements Iterator<Object> {
    private static final int DISTANCE = 0, SQUARED = 1, HYPOT = 2;
    private static final Class<?> READ_ONLY = Collections.unmodifiableList(new ArrayList<>()).getClass();
    private static final ClassValue<Boolean> plain = new ClassValue<>() {
        protected Boolean computeValue(Class<?> c) {
            try { return c.getMethod("getLocation").getDeclaringClass() == BaseCampaignEntity.class; }
            catch (ReflectiveOperationException | LinkageError e) { return false; }
        }
    };
    private static final ClassValue<Optional<Method>> obstacle = new ClassValue<>() {
        protected Optional<Method> computeValue(Class<?> c) {
            try {
                Method m = c.getDeclaredMethod("entity");
                if (m.trySetAccessible()) return Optional.of(m);
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
            return Optional.empty();
        }
    };

    private final List<?> list;
    private final Iterator<?> source;
    private int index = -1, mode = -1, count;
    private float cx, cy;
    private static final ThreadLocal<Scratch> local = ThreadLocal.withInitial(Scratch::new);
    private Scratch snapshot;
    private long generation;

    // Reuse primitive buffers without tying their lifetime to combat or sector objects. A nested
    // query invalidates the outer prediction. During capture a reentrant query just uses Java.
    private static final class Scratch {
        long generation;
        boolean filling;
        float[] xs = new float[0], ys, out;

        void fit(int n) {
            if (xs.length >= n) return;
            int size = Math.max(n, 2*xs.length);
            xs = new float[size];
            ys = new float[size];
            out = new float[size];
        }
    }

    private ModWork(List<?> list, Iterator<?> source) {
        this.list = list;
        this.source = source;
    }

    public static Iterator<?> iterator(Iterable<?> input) {
        Iterator<?> source = input.iterator();
        if ((input.getClass() == ArrayList.class || input.getClass() == READ_ONLY)
                && input instanceof List<?> list && list.size() >= 128)
            return new ModWork(list, source);
        return source;
    }

    public boolean hasNext() { return source.hasNext(); }
    public Object next() { Object o = source.next(); index++; return o; }
    public void remove() { source.remove(); snapshot = null; mode = -2; }

    private static Vector2f location(Object obj) {
        if (obj == null) return null;
        if (obj instanceof BaseCampaignEntity e && plain.get(e.getClass())) return e.getLocation();
        if (obj.getClass() == StarSystem.class) return ((StarSystem)obj).getLocation();
        if (obj.getClass() == Market.class) {
            Market m = (Market)obj;
            if (SpatialWork.standard(m.getPrimaryEntity())) return m.getLocationInHyperspace();
        }
        if (obj.getClass() == Vector2f.class) return (Vector2f)obj;
        if (GridWork.simple(obj)) return ((BaseEntity)obj).getLocation();
        if (obj.getClass().getName().equals("exiledsector.charts.anomaly.sector.SectorSites$Obstacle")) {
            Method accessor = obstacle.get(obj.getClass()).orElse(null);
            if (accessor != null) try {
                Object entity = accessor.invoke(obj);
                if (entity instanceof BaseCampaignEntity e && plain.get(e.getClass())) return e.getLocation();
            } catch (ReflectiveOperationException ignored) {}
        }
        return null;
    }

    private static boolean same(Vector2f v, float x, float y) { return x == v.x && y == v.y; }

    private static int combatThreads() { return AiPass.fixed > 0 ? AiPass.fixed : AiPass.tuner.chosen; }

    // Infer the origin from an actual call. No speculative invocation of mod filters, RNG or AI.
    private void prepare(Vector2f a, Vector2f b, int kind) {
        int n = list.size();
        if (index < 0 || n-index < 128) return;
        Object item = list.get(index);
        int limit = item instanceof BaseEntity ? combatThreads() : CampaignWork.limit();
        if (limit < 2) return;
        Vector2f v = location(item);
        if (v == null) return;
        Vector2f center = same(a, v.x, v.y) ? b : same(b, v.x, v.y) ? a : null;
        if (center == null || !Float.isFinite(center.x) || !Float.isFinite(center.y)) return;
        Scratch s = local.get();
        if (s.filling) return;
        generation = ++s.generation;
        s.filling = true;
        try {
            cx = center.x;
            cy = center.y;
            count = n;
            s.fit(n);
            for (int i = 0; i < n; i++) {
                Vector2f point = i < index ? null : location(list.get(i));
                if (point != null && Float.isFinite(point.x) && Float.isFinite(point.y)) {
                    s.xs[i] = point.x;
                    s.ys[i] = point.y;
                } else s.xs[i] = s.ys[i] = 0;
            }
            if (kind == HYPOT) hypot(s.xs, s.ys, s.out, n, cx, cy, limit);
            else SpatialWork.compute(s.xs, s.ys, s.out, n, cx, cy, 1, kind == SQUARED, limit, 64);
            snapshot = s;
            mode = kind;
        } finally {
            s.filling = false;
        }
    }

    private static float value(Vector2f a, Vector2f b, Iterator<?> source, int kind) {
        if (source instanceof ModWork w) {
            if (w.mode == -1) w.prepare(a, b, kind);
            int i = w.index;
            Scratch s = w.snapshot;
            if (w.mode == kind && s.generation == w.generation && i >= 0 && i < w.count &&
                    (same(a, w.cx, w.cy) && same(b, s.xs[i], s.ys[i])
                    || same(b, w.cx, w.cy) && same(a, s.xs[i], s.ys[i]))) return s.out[i];
        }
        float dx = a.x-b.x, dy = a.y-b.y;
        if (kind == HYPOT) return (float)Math.hypot(dx, dy);
        float d2 = dx*dx + dy*dy;
        return kind == SQUARED ? d2 : (float)Math.sqrt(d2);
    }

    public static float distance(Vector2f a, Vector2f b, Iterator<?> source) {
        return value(a, b, source, DISTANCE);
    }
    public static float distance(SectorEntityToken a, SectorEntityToken b, Iterator<?> source) {
        return distance(a.getLocation(), b.getLocation(), source);
    }
    public static float lightYears(Vector2f a, Vector2f b, Iterator<?> source) {
        return distance(a, b, source) / Misc.getUnitsPerLightYear();
    }
    public static float lightYears(SectorEntityToken a, SectorEntityToken b, Iterator<?> source) {
        return lightYears(a.getLocationInHyperspace(), b.getLocationInHyperspace(), source);
    }
    public static float squared(Vector2f a, Vector2f b, Iterator<?> source) {
        return value(a, b, source, SQUARED);
    }
    public static float length(Vector2f a, Vector2f b, Iterator<?> source) {
        return value(a, b, source, HYPOT);
    }
    public static float clearance(SectorEntityToken token, Vector2f point, Iterator<?> source) {
        Vector2f loc = token.getLocation();
        return loc == null ? Float.MAX_VALUE : distance(loc, point, source);
    }

    // LazyLib uses double hypot. Preserve its rounding even for ties and extreme coordinates.
    private static void hypot(float[] x, float[] y, float[] d, int n, float cx, float cy, int limit) {
        CampaignWork.Range work = (from, to) -> {
            for (int i = from; i < to; i++) d[i] = (float)Math.hypot(cx-x[i], cy-y[i]);
        };
        if (!CampaignWork.run(n, 64, limit, work)) work.run(0, n);
    }

    // Only for the verified sortedBy(distance).firstOrNull() expression in NeuralShardScript.
    public static Iterable<?> nearest(Iterable<?> candidates, Object player) {
        if (candidates.getClass() != ArrayList.class || !(player instanceof Ship ship)
                || ship.getClass() != Ship.class) return candidates;
        List<?> ships = (List<?>)candidates;
        int n = ships.size();
        if (n < 2) return candidates;
        Vector2f center = ship.getLocation();
        if (center == null) return candidates;
        float[] x = new float[n], y = new float[n], d = new float[n];
        for (int i = 0; i < n; i++) {
            Object item = ships.get(i);
            if (item == null || item.getClass() != Ship.class) return candidates;
            Vector2f p = ((Ship)item).getLocation();
            if (p == null) return candidates;
            x[i] = p.x;
            y[i] = p.y;
        }
        hypot(x, y, d, n, center.x, center.y, combatThreads());
        int best = 0;
        for (int i = 1; i < n; i++) if (Float.compare(d[i], d[best]) < 0) best = i;
        return Collections.singletonList(ships.get(best));
    }
}
