package xcore.agent;

import com.fs.starfarer.api.combat.CombatEntityAPI;
import com.fs.starfarer.combat.entities.BallisticProjectile;
import com.fs.starfarer.combat.entities.DamagingExplosion;
import com.fs.starfarer.combat.entities.Missile;
import com.fs.starfarer.combat.entities.MovingRay;
import com.fs.starfarer.combat.entities.PlasmaShot;
import com.fs.starfarer.combat.entities.Ship;
import com.fs.starfarer.combat.entities.terrain.Asteroid;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/** Narrow LazyLib's list scans. Its original pod, missile, visibility and final range tests still run. */
public final class RangeWork {
    private static final ThreadLocal<CombatBatch> local = ThreadLocal.withInitial(CombatBatch::new);

    public static Iterator<?> nearby(List<?> list, CombatEntityAPI source, float range) {
        if (!standard(source)) return list.iterator();
        var route = route(list);
        if (route == null) return list.iterator();
        return candidates(list, source.getLocation(), range + source.getCollisionRadius(), true, route);
    }

    public static Iterator<?> around(List<?> list, Vector2f center, float range) {
        return candidates(list, center, range, true, route(list));
    }

    public static Iterator<?> projectiles(List<?> list, Vector2f center, float range) {
        return candidates(list, center, range, false, route(list));
    }

    private static GpuRouter.Route route(List<?> list) {
        return list.getClass() == ArrayList.class ? CombatBatch.route(false, list.size()) : null;
    }

    private static boolean standard(Object obj) {
        if (obj == null) return false;
        Class<?> t = obj.getClass();
        return t == Ship.class || t == Missile.class || t == BallisticProjectile.class || t == PlasmaShot.class
            || t == Asteroid.class || t == DamagingExplosion.class || t == MovingRay.class;
    }

    private static Iterator<?> candidates(List<?> list, Vector2f center, float range, boolean radii, GpuRouter.Route route) {
        if (route == null || center == null) return list.iterator();
        int n = list.size();
        CombatBatch batch = local.get();
        batch.reserve(n, false);
        float[] in = batch.input;
        for (int i = 0; i < n; i++) {
            Object obj = list.get(i);
            if (!standard(obj)) return list.iterator();
            CombatEntityAPI entity = (CombatEntityAPI)obj;
            Vector2f v = entity.getLocation();
            if (v == null) return list.iterator();
            in[3*i] = v.x;
            in[3*i+1] = v.y;
            in[3*i+2] = radii ? entity.getCollisionRadius() : 0;
        }
        batch.run(false, n, center.x, center.y, range, route);
        ArrayList<Object> keep = new ArrayList<>();
        for (int i = 0; i < n; i++) if (batch.result[i] != 0) keep.add(list.get(i));
        return keep.iterator();
    }
}
