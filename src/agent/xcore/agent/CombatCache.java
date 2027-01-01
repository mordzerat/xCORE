package xcore.agent;

import com.fs.starfarer.api.combat.ShipAPI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** The combat engine updates grid and deployment membership between AI passes. */
public final class CombatCache {
    private record Cells(List<?>[][] grid, int left, int right, int bottom, int top) {}
    private static final ConcurrentHashMap<Cells, Set<?>> areas = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Lookup, Member> members = new ConcurrentHashMap<>();
    public record Member(Object value) {}

    private record Lookup(Set<?> entries, Object ship, Object wing, int size) {
        @Override public int hashCode() { return 31 * System.identityHashCode(entries) + System.identityHashCode(ship); }
        @Override public boolean equals(Object o) {
            return o instanceof Lookup k && k.entries == entries && k.ship == ship && k.wing == wing && k.size == size;
        }
    }

    static void clear() { areas.clear(); members.clear(); }

    private static boolean active() {
        return AiPass.crowded && View.running && Local.participant();
    }

    // Null Member means no cached answer. A Member can itself hold a null lookup result.
    public static Member find(Set<?> entries, ShipAPI ship) {
        if (!active() || ship == null) return null;
        return members.get(new Lookup(entries, ship, ship.getWing(), entries.size()));
    }

    public static void remember(Object answer, Set<?> entries, ShipAPI ship) {
        if (active() && ship != null && members.size() < 16384)
            members.putIfAbsent(new Lookup(entries, ship, ship.getWing(), entries.size()), new Member(answer));
    }

    /** Shortens the attack AI's longest method, so that Java compiles it. */
    public static float damage(com.fs.starfarer.combat.systems.Q weapon) { return weapon.getDamage().getDamage(); }

    /** The game searches its add and remove lists only after a ship was removed once. For any other ship both searches end in "alive". */
    public static int alive(ShipAPI ship) {
        if (ship == null || ship.isHulk() || !(ship.getHitpoints() > 0)) return 0;
        return ship instanceof com.fs.starfarer.combat.entities.Ship s && !s.wasRemoved() ? 1 : -1;
    }

    public static Set<?> nearby(List<?>[][] grid, int width, int height, int left, int right, int bottom, int top) {
        left = Math.max(0, left);
        right = Math.min(width - 1, right);
        bottom = Math.max(0, bottom);
        top = Math.min(height - 1, top);
        Cells key = active() && NearbySet.fast && !NearbySet.CHECK ? new Cells(grid, left, right, bottom, top) : null;
        if (key != null) {
            Set<?> known = areas.get(key);
            if (known != null) return known;
        }
        NearbySet result = new NearbySet();
        NearbySet.Table table = Local.get().table;
        for (int x = left; x <= right; x++) for (int y = bottom; y <= top; y++) {
            List<?> bucket = grid[x][y];
            if (bucket != null) result.addAll(table, bucket);
        }
        // Each caller gets its own iterator. The engine never mutates a completed search.
        if (key != null && areas.size() < 2048 && result.size() <= 4096) areas.putIfAbsent(key, result);
        return result;
    }

    /** Offset only the vanilla one-second retry after finding no targets. Never defer a shot or an active target. */
    public static float retry(float seconds, ShipAPI ship) {
        if (!active() || (!ship.isFighter() && ship.getNumFighterBays() == 0)) return seconds;
        int hash = System.identityHashCode(ship) ^ AiPass.pass * 0x9e3779b9;
        return seconds + ((hash & 15) - 7.5f) / 40f;
    }
}
