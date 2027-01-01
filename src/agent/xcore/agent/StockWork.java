package xcore.agent;

import com.fs.starfarer.api.combat.MutableStatWithTempMods;
import com.fs.starfarer.campaign.econ.CommodityOnMarket;
import com.fs.starfarer.campaign.econ.Market;
import java.lang.invoke.*;
import java.lang.ref.WeakReference;
import java.util.*;

/**
 * Every campaign step updates four stats and the trade modifier of each commodity in each market, and
 * almost none of them have anything to update. Give the original loop only the commodities that do.
 * All of them are updated again when any temporary modifier is added, and about every 0.05 days.
 */
public final class StockWork {
    private StockWork() {}

    /** Advances its own timers in batches, so it can receive the same days in fewer calls. */
    static String batched = "data.kaysaar.aotd.tot.scripts.commoditydata.AoTDAvailableStat";
    private static final VarHandle MODS;
    private static final Entry[] table = new Entry[4096];
    private static volatile int version;
    private static int clock;
    private static Thread owner;

    static {
        try {
            MODS = MethodHandles.privateLookupIn(MutableStatWithTempMods.class, MethodHandles.lookup())
                .findVarHandle(MutableStatWithTempMods.class, "tempMods", LinkedHashMap.class);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    /** Holds the market weakly and commodities by position, so an old campaign can be released. */
    private static final class Entry {
        final WeakReference<Market> market;
        final float limit;
        int seen, size, used, count;
        boolean scanned;
        float owed;
        int[] active = {}, timed = {};
        int timers;

        Entry(Market market, int hash) {
            this.market = new WeakReference<>(market);
            limit = 0.04f + 0.02f * (hash & 63) / 63f;
        }
    }

    /**
     * Patched into the start of the one method that creates temporary modifiers.
     * Hand over the days still owed first, so they never count against the new modifier.
     */
    public static void changed() {
        version++;
        if (Thread.currentThread() != owner) return;
        for (Entry e : table) {
            if (e == null || e.owed == 0) continue;
            Market market = e.market.get();
            if (market != null) deliver(e, market.getCommodities());
        }
    }

    public static Iterator<?> due(List<?> list, Market market, float days) {
        int hash = System.identityHashCode(market), slot = (hash ^ hash >>> 12) & table.length - 1, now = version;
        clock++;
        owner = Thread.currentThread();
        Entry e = table[slot];
        if (e == null || e.market.get() != market) {
            // Leave a market that shares its slot with one still in use on the original path.
            if (e != null && e.market.get() != null && clock - e.used < 100_000) return list.iterator();
            e = table[slot] = new Entry(market, hash);
            e.seen = now - 1;
        }
        e.used = clock;
        if (e.seen != now || e.size != list.size() || e.owed + days >= e.limit || !(days >= 0)) {
            deliver(e, list);
            e.seen = now;
            e.size = list.size();
            e.scanned = false;
            return list.iterator();
        }
        if (!e.scanned) scan(e, list);
        e.owed += days;
        return e.count == 0 ? Collections.emptyIterator() : new Active(list, e.active, e.count);
    }

    private static void deliver(Entry e, List<?> list) {
        float owed = e.owed;
        e.owed = 0;
        if (owed == 0) return;
        for (int i = 0; i < e.timers; i++) if (e.timed[i] < list.size()) {
            var stat = ((CommodityOnMarket)list.get(e.timed[i])).getAvailableStat();
            if (stat.getClass().getName().equals(batched)) stat.advance(owed);
        }
    }

    // Runs one step after a full update, so an old trade modifier has already been removed.
    private static void scan(Entry e, List<?> list) {
        int n = list.size();
        if (e.active.length < n) { e.active = new int[n]; e.timed = new int[n]; }
        e.count = e.timers = 0;
        for (int i = 0; i < n; i++) {
            var c = (CommodityOnMarket)list.get(i);
            var stat = c.getAvailableStat();
            boolean timer = stat.getClass().getName().equals(batched);
            if (!timer && !idle(stat) || timer && !empty(stat) || !idle(c.getTradeMod()) || !idle(c.getTradeModPlus())
                    || !idle(c.getTradeModMinus()) || c.getCombinedTradeModQuantity() != 0) e.active[e.count++] = i;
            else if (timer) e.timed[e.timers++] = i;
        }
        e.scanned = true;
    }

    private static boolean idle(MutableStatWithTempMods stat) {
        return stat.getClass() == MutableStatWithTempMods.class && empty(stat);
    }

    private static boolean empty(MutableStatWithTempMods stat) {
        var mods = (LinkedHashMap<?, ?>)MODS.get(stat);
        return mods == null || mods.isEmpty();
    }

    private static final class Active implements Iterator<Object> {
        final List<?> list;
        final int[] active;
        final int count;
        int next;

        Active(List<?> list, int[] active, int count) { this.list = list; this.active = active; this.count = count; }
        public boolean hasNext() { return next < count && active[next] < list.size(); }
        public Object next() {
            if (!hasNext()) throw new NoSuchElementException();
            return list.get(active[next++]);
        }
    }
}
