package xcore.agent;

import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.campaign.BaseCampaignEntity;
import com.fs.starfarer.campaign.CircularOrbit;
import com.fs.starfarer.prototype.Utils;
import java.util.List;
import org.lwjgl.util.vector.Vector2f;

/** Predict directions only. The game still advances each entity, moves its focus and sets its angle in order. */
public final class OrbitWork {
    private static final int MAX = 32768;
    private static final ThreadLocal<OrbitWork> local = ThreadLocal.withInitial(OrbitWork::new);
    private static final ClassValue<Boolean> plain = new ClassValue<>() {
        protected Boolean computeValue(Class<?> type) {
            try {
                Class<?> owner = type.getMethod("getOrbit").getDeclaringClass();
                return owner == BaseCampaignEntity.class ||
                    owner.getName().equals("com.fs.starfarer.campaign.BaseLocation$LocationToken");
            } catch (ReflectiveOperationException e) { return false; }
        }
    };
    private float[] radians = new float[0], x, y;
    private int[] table = new int[0];
    private int mask;

    public static void prepare(List<?> entities, float days, float factor) {
        if (entities.size() < 128) return;
        OrbitWork batch = local.get();
        int n = Math.min(entities.size(), MAX);
        batch.reserve(n);
        int count = 0;
        for (int i = 0; i < n; i++) {
            Object entity = entities.get(i);
            if (!(entity instanceof SectorEntityToken token) || !plain.get(entity.getClass())) continue;
            OrbitAPI orbit = token.getOrbit();
            if (orbit == null || orbit.getClass() != CircularOrbit.class) continue;
            CircularOrbit circle = (CircularOrbit) orbit;
            float radius = circle.getRadius();
            if (!(radius > 0)) continue;
            batch.radians[count++] = project(radius, circle.getOrbitalPeriod(), circle.getCurrAngle(), days) * factor;
        }
        batch.calculate(count);
    }

    static float project(float radius, float period, float angle, float days) {
        // Keep the intermediate float roundings used by RC10.
        float circumference = 6.2831855f * radius;
        float speed = circumference / period;
        return angle - (360f / (circumference / speed)) * days;
    }

    void reserve(int n) {
        mask = 0;
        if (n <= radians.length) return;
        int capacity = Integer.highestOneBit(n - 1) << 1;
        radians = new float[capacity];
        x = new float[capacity];
        y = new float[capacity];
        table = new int[capacity * 2];
    }

    void calculate(int n) {
        if (n < 128) return;
        float[] angles = radians, cos = x, sin = y;
        if (!CampaignWork.run(n, 64, (from, to) -> {
            for (int i = from; i < to; i++) {
                cos[i] = (float)Math.cos(angles[i]);
                sin[i] = (float)Math.sin(angles[i]);
            }
        })) return;
        java.util.Arrays.fill(table, 0);
        mask = table.length - 1;
        for (int i = 0; i < n; i++) table[slot(angles[i])] = i + 1;
    }

    private int slot(float a) {
        int h = Float.floatToRawIntBits(a) * 0x9e3779b9;
        return (h ^ h >>> 16) & mask;
    }

    // No frame or object identity assumption. Collisions, changed orbits and other misses use the original.
    public static Vector2f vector(float angle, float factor) {
        OrbitWork batch = local.get();
        if (batch.mask != 0) {
            float a = angle * factor;
            int i = batch.table[batch.slot(a)] - 1;
            if (i >= 0 && Float.floatToRawIntBits(a) == Float.floatToRawIntBits(batch.radians[i]))
                return new Vector2f(batch.x[i], batch.y[i]);
        }
        return Utils.o00000(angle);
    }
}
