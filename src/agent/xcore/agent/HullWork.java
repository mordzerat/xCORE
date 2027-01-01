package xcore.agent;

import com.fs.starfarer.api.combat.BaseHullMod;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.loading.SpecStore;
import com.fs.starfarer.loading.specs.HullVariantSpec;
import com.fs.starfarer.loading.specs.P;
import java.util.*;

/**
 * Each campaign step looks up every hull mod of every ship to call its campaign update, and most
 * hull mods inherit an empty one. Return only those with an update of their own, in the same order.
 */
public final class HullWork {
    private HullWork() {}

    private static final Map<String, Object> known = new HashMap<>();
    private static final Object IDLE = new Object();
    private static Thread owner;
    private static int calls;

    public static List<P> mods(HullVariantSpec variant) {
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) return variant.getAllMods();
        // Hull mods can be reloaded in developer mode, so look them up again now and then.
        if ((++calls & 0xffff) == 0) known.clear();
        List<P> result = null;
        for (String id : variant.getHullMods()) {
            Object mod = known.get(id);
            if (mod == IDLE) continue;
            if (mod == null) {
                // The original method reports a missing hull mod.
                if (!(SpecStore.o00000(P.class, id) instanceof P spec)) return variant.getAllMods();
                var effect = spec.getEffect();
                if (effect == null) continue;
                mod = updates(effect.getClass()) ? spec : IDLE;
                known.put(id, mod);
                if (mod == IDLE) continue;
            }
            if (result == null) result = new ArrayList<>();
            result.add((P)mod);
        }
        return result == null ? Collections.emptyList() : result;
    }

    static boolean updates(Class<?> effect) {
        try {
            return effect.getMethod("advanceInCampaign", FleetMemberAPI.class, float.class).getDeclaringClass() != BaseHullMod.class;
        } catch (ReflectiveOperationException | LinkageError e) { return true; }
    }
}
