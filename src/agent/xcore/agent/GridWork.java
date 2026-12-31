package xcore.agent;

import com.fs.starfarer.combat.entities.BaseEntity;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/** Predict cell indices once per entity. Each original grid insertion validates the live arguments. */
public final class GridWork {
    private static final ThreadLocal<GridWork> local = ThreadLocal.withInitial(GridWork::new);
    private static final ClassValue<Boolean> plain = new ClassValue<>() {
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("getLocation").getDeclaringClass() == BaseEntity.class
                    && type.getMethod("getCollisionRadius").getDeclaringClass() == BaseEntity.class;
            } catch (ReflectiveOperationException | LinkageError e) { return false; }
        }
    };

    static boolean simple(Object item) {
        return item instanceof BaseEntity && plain.get(item.getClass());
    }

    private final CombatBatch batch = new CombatBatch();
    private final int[] bounds = new int[4];
    private int originX, originY, index = -1;
    private float size;
    private long generation;

    // Called after grid construction. Only numbers are retained, even on an exceptional loop exit.
    public static void layout(int x, int y, float size) {
        GridWork g = local.get();
        g.originX = x;
        g.originY = y;
        g.size = size;
        g.index = -1;
        g.generation++;
    }

    public static Iterator<?> iterator(List<?> list) {
        if (list.getClass() != ArrayList.class) return list.iterator();
        var route = CombatBatch.route(true, list.size());
        if (route == null) return list.iterator();
        GridWork g = local.get();
        if (!(g.size >= 1 && Float.isFinite(g.size))) return list.iterator();
        int n = list.size();
        long id = ++g.generation;
        g.index = -1;
        g.batch.reserve(n, true);
        float[] in = g.batch.input;
        for (int i = 0; i < n; i++) {
            Object obj = list.get(i);
            BaseEntity e = simple(obj) ? (BaseEntity)obj : null;
            Vector2f p = e == null ? null : e.getLocation();
            float r = p == null ? 0 : e.getCollisionRadius();
            // Keep exceptional inputs on the original Java path, including out-of-range float casts.
            if (p == null || !(Math.abs(p.x) < 1e8f && Math.abs(p.y) < 1e8f && Math.abs(r) < 1e8f)) {
                in[3*i] = in[3*i+1] = 0;
                in[3*i+2] = -1;
                continue;
            }
            in[3*i] = p.x;
            in[3*i+1] = p.y;
            in[3*i+2] = r;
        }
        g.batch.run(true, n, g.originX, g.originY, g.size, route);
        return new Iterator<Object>() {
            final Iterator<?> source = list.iterator();
            int next;
            public boolean hasNext() {
                boolean more = source.hasNext();
                if (!more && g.generation == id) g.index = -1;
                return more;
            }
            public Object next() {
                Object obj = source.next();
                if (g.generation == id) g.index = next++;
                return obj;
            }
        };
    }

    // A null result continues through the original arithmetic in G.addObject.
    public static int[] lookup(Vector2f p, float w, float h, int x, int y, float size) {
        GridWork g = local.get();
        int i = g.index;
        if (i < 0 || g.originX != x || g.originY != y || g.size != size || w != h || p == null) return null;
        float[] in = g.batch.input;
        float r = in[3*i+2];
        if (r < 0 || w != r*2f || p.x != in[3*i] || p.y != in[3*i+1]) return null;
        System.arraycopy(g.batch.result, 4*i, g.bounds, 0, 4);
        return g.bounds;
    }
}
