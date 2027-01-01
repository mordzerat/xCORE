package xcore.agent;

import com.fs.starfarer.combat.entities.Ship;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/**
 * The line-of-fire check visits every large ship for each attacker and target. Nothing moves during an AI pass, so each thread
 * keeps their positions in flat arrays and hands the game only ships near the line. The game's own checks still decide.
 */
public final class Blockers {
    /** Wider than any rounding difference to the game's arithmetic, in world units. */
    private static final float MARGIN = 1;
    private static final boolean OFF = Boolean.getBoolean("xcore.noblockers"); // test aid
    private List<?> source;
    private int pass, size;
    private Ship[] ships = new Ship[64];
    private float[] x = new float[64], y = new float[64], radius = new float[64];
    private final ArrayList<Ship> near = new ArrayList<>();

    private void read(List<?> list) {
        source = list;
        pass = AiPass.pass;
        size = list.size();
        if (size > ships.length) {
            int room = Math.max(size, ships.length * 2);
            ships = new Ship[room];
            x = new float[room]; y = new float[room]; radius = new float[room];
        }
        for (int i = 0; i < size; i++) {
            Ship s = ships[i] = (Ship)list.get(i);
            Vector2f at = s.getLocation();
            x[i] = at.x; y[i] = at.y;
            radius[i] = s.getCollisionRadius() + MARGIN;
        }
    }

    void forget() { source = null; near.clear(); Arrays.fill(ships, null); }

    /**
     * Same order as the list. The game skips a ship that is farther from the shooter than the target by more than its radius,
     * or whose center is at least its radius away from the endless line. Invalid numbers leave the decision to the game.
     */
    public static Iterator<?> near(List<?> list, Vector2f aim, Vector2f from, Vector2f to) {
        if (OFF || !View.running || !Local.participant()) return list.iterator();
        Blockers b = Local.get().blockers;
        if (b.source != list || b.pass != AiPass.pass || b.size != list.size()) b.read(list);
        float fx = from.x, fy = from.y, tx = aim.x - fx, ty = aim.y - fy, dx = to.x - fx, dy = to.y - fy;
        float reach = (float)Math.sqrt(tx * tx + ty * ty), length = (float)Math.sqrt(dx * dx + dy * dy);
        b.near.clear();
        for (int i = 0; i < b.size; i++) {
            float px = b.x[i] - fx, py = b.y[i] - fy, r = b.radius[i], most = reach + r;
            if (px * px + py * py > most * most || Math.abs(px * dy - py * dx) > r * length) continue;
            b.near.add(b.ships[i]);
        }
        return b.near.iterator();
    }
}
