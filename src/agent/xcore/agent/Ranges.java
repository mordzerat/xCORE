package xcore.agent;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.*;
import java.util.*;
import java.util.concurrent.*;

/** Opposing ships can ask about a weapon even when its own AI runs on the game thread. */
public final class Ranges {
    private static final IdentityHashMap<WeaponAPI, float[]> values = new IdentityHashMap<>();
    private static final float[] unmodified = {0, 1, 0, 0, 1, 0};
    private static final ConcurrentLinkedQueue<FutureTask<float[]>> requests = new ConcurrentLinkedQueue<>();
    static volatile boolean serial;

    static void clear() { values.clear(); }

    /** Only the ship AI pass may use this snapshot. A failed preflight keeps the pass on the game thread. */
    static boolean prepare(List<ShipAPI> ships) {
        clear();
        try {
            for (ShipAPI ship : ships) {
                boolean range = ship.hasListenerOfClass(WeaponRangeModifier.class);
                boolean base = ship.hasListenerOfClass(WeaponBaseRangeModifier.class);
                if (!range && !base) continue;
                snapshot(ship, ship.getAllWeapons(), range, base);
                snapshot(ship, ship.getUsableWeapons(), range, base);
            }
            return true;
        } catch (RuntimeException | LinkageError unsupported) {
            clear();
            serial = true;
            System.err.println("XCORE using serial AI for this battle after range preparation failed: " + unsupported);
            return false;
        }
    }

    private static void snapshot(ShipAPI ship, List<WeaponAPI> weapons, boolean range, boolean base) {
        for (WeaponAPI weapon : weapons) {
            if (weapon == null || values.containsKey(weapon) || weapon.getShip() != ship) continue;
            float[] v = unmodified.clone();
            if (range) for (int k = 0; k < 3; k++) v[k] = ask(ship, weapon, k);
            if (base) for (int k = 3; k < 6; k++) v[k] = ask(ship, weapon, k);
            values.put(weapon, v);
        }
    }

    private static float ask(ShipAPI ship, WeaponAPI weapon, int kind) {
        return switch (kind) {
            case 0 -> CombatListenerUtil.getWeaponRangePercentMod(ship, weapon);
            case 1 -> CombatListenerUtil.getWeaponRangeMultMod(ship, weapon);
            case 2 -> CombatListenerUtil.getWeaponRangeFlatMod(ship, weapon);
            case 3 -> CombatListenerUtil.getWeaponBaseRangePercentMod(ship, weapon);
            case 4 -> CombatListenerUtil.getWeaponBaseRangeMultMod(ship, weapon);
            default -> CombatListenerUtil.getWeaponBaseRangeFlatMod(ship, weapon);
        };
    }

    /** A null result runs the engine's original method. NaN is a valid listener result. */
    public static float[] get(ShipAPI ship, WeaponAPI weapon, int kind) {
        if (!View.running || ship == null || !Local.participant()) return null;
        float[] known = values.get(weapon);
        if (known != null && weapon.getShip() == ship) return known;
        if (!(Thread.currentThread() instanceof AiPass.Worker)) return null;
        if (!AiPass.rangeListeners(ship)) return unmodified;

        // A weapon created after preflight. Never run mod callbacks on helpers or replay a partially advanced AI.
        if (AiPass.LOCK.isHeldByCurrentThread()) {
            serial = true;
            throw new IllegalStateException("Unexpected weapon under combat lock");
        }
        var request = new FutureTask<float[]>(() -> {
            float[] result = new float[6];
            result[kind] = ask(ship, weapon, kind);
            return result;
        });
        requests.add(request);
        try {
            // A mod may itself wait on a worker-held resource. Bound the wait and use the normal AI failure path.
            return request.get(100, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            serial = true;
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted weapon callback", ex);
        } catch (ExecutionException | TimeoutException ex) {
            serial = true;
            throw new IllegalStateException("Weapon callback failed", ex);
        } finally {
            request.cancel(false);
            requests.remove(request);
        }
    }

    static void drain() {
        for (FutureTask<float[]> job; (job = requests.poll()) != null; ) job.run();
    }
}
