package xcore.agent;

import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.campaign.CampaignEngine;
import com.fs.starfarer.campaign.econ.Market;
import java.lang.ref.WeakReference;
import java.util.*;

/**
 * The engine updates systems away from the player once every 60 steps, but every market on every step.
 * Give distant markets a turn every few steps, with all the time that passed since their last one.
 * The player's own markets and those in the player's location still update on every step.
 */
public final class MarketTurns {
    private MarketTurns() {}

    /** The menu writes this, so a change applies on the next step. Below two means off. */
    static final String PROPERTY = "xcore.marketTurns";
    /** Campaign seconds. Long steps use up their turns sooner. A day lasts ten seconds. */
    static final float LIMIT = 0.5f;

    // Markets are held weakly, so an old campaign can be released.
    private static WeakReference<?>[] markets = {};
    private static float[] owed = {};
    private static boolean[] near = {};
    private static int count, step;
    private static WeakReference<Object> place = new WeakReference<>(null);
    private static float current;

    /** Replaces the iterator of the engine's own market loop. */
    public static Iterator<MarketAPI> iterator(List<MarketAPI> list, float amount) {
        int turns = Integer.getInteger(PROPERTY, 0);
        if (turns < 2 && count == 0 || !(amount >= 0)) return new Turns(list, null, list.size(), amount);
        int n = list.size();
        var here = CampaignEngine.getInstance().getCurrentLocation();
        boolean moved = !place.refersTo(here);
        if (moved) place = new WeakReference<>(here);
        if (!same(list)) { match(list); moved = true; }
        step++;
        float[] due = new float[n];
        for (int i = 0; i < n; i++) {
            boolean turn = turns < 2 || Math.floorMod(i + step, turns) == 0;
            if (turn || moved) near[i] = near(list.get(i), here);
            float time = owed[i] + amount;
            if (turn || near[i] || time >= LIMIT) { due[i] = time; owed[i] = 0; }
            else { due[i] = -1; owed[i] = time; }
        }
        if (turns < 2) count = 0;
        return new Turns(list, due, n, amount);
    }

    /** The time for the market that the loop just took. */
    public static float amount() { return current; }

    private static boolean near(MarketAPI market, Object here) {
        return market.getClass() != Market.class || market.isPlayerOwned() || market.getContainingLocation() == here;
    }

    private static boolean same(List<MarketAPI> list) {
        if (list.size() != count) return false;
        for (int i = 0; i < count; i++) if (!refers(markets[i], list.get(i))) return false;
        return true;
    }

    @SuppressWarnings("unchecked")
    private static boolean refers(WeakReference<?> ref, Object o) { return ((WeakReference<Object>)ref).refersTo(o); }

    // A market was added, removed or moved in the list, or another campaign was loaded.
    private static void match(List<MarketAPI> list) {
        var old = new IdentityHashMap<Object, Float>();
        for (int i = 0; i < count; i++) {
            Object market = markets[i].get();
            if (market != null && owed[i] > 0) old.merge(market, owed[i], Float::sum);
        }
        count = list.size();
        markets = new WeakReference<?>[count];
        owed = new float[count];
        near = new boolean[count];
        for (int i = 0; i < count; i++) {
            markets[i] = new WeakReference<>(list.get(i));
            Float time = old.remove(list.get(i));
            if (time != null) owed[i] = time;
        }
    }

    private static final class Turns implements Iterator<MarketAPI> {
        final List<MarketAPI> list;
        final float[] due;
        final int n;
        final float amount;
        int next;

        Turns(List<MarketAPI> list, float[] due, int n, float amount) {
            this.list = list; this.due = due; this.n = n; this.amount = amount;
        }

        public boolean hasNext() {
            while (due != null && next < n && due[next] < 0) next++;
            return next < n;
        }

        public MarketAPI next() {
            if (!hasNext()) throw new NoSuchElementException();
            current = due == null ? amount : due[next];
            return list.get(next++);
        }
    }
}
