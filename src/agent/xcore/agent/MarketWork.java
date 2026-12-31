package xcore.agent;

import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.campaign.Faction;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.econ.reach.*;
import java.util.*;

public final class MarketWork {
    private MarketWork() {}

    // Stable largest-remainder ordering. The low word preserves insertion order even for exact ties.
    static void distribute(float[] values, int remaining, long[] order) {
        for (int i = 0; i < values.length; i++) {
            float percent = values[i] * 100f;
            float remainder = percent - (int)percent;
            int key = Float.floatToIntBits(remainder == 0 ? 0 : remainder);
            order[i] = ((long)-key << 32) | i;
        }
        Arrays.sort(order);
        for (long item : order) {
            int i = (int)item;
            if (values[i] <= 0) continue;
            int whole = (int)(values[i] * 100f);
            if (remaining > 0) { whole++; remaining--; }
            values[i] = whole / 100f;
        }
    }

    // Only optimize the normal one-entry-per-market case. Leave missing entries, custom economies
    // and mutable callbacks to the original method. No writes until both distributions succeed.
    public static List<?>[] adjust(CommodityMarketData data, List<MarketAPI> markets,
                                   LinkedHashMap<MarketAPI, MarketShareData> shares) {
        if (data.getClass() != CommodityMarketData.class || markets.getClass() != ArrayList.class
                || shares.getClass() != LinkedHashMap.class || shares.size() < 16 || markets.size() != shares.size())
            return null;
        int n = shares.size();
        MarketShareData[] rows = new MarketShareData[n];
        float[] exports = new float[n], demand = new float[n];
        int i = 0, exportTotal = 0, demandTotal = 0;
        for (var entry : shares.entrySet()) {
            MarketShareData row = entry.getValue();
            if (markets.get(i) != entry.getKey() || entry.getKey().getClass() != Market.class
                    || row == null || row.getClass() != MarketShareData.class) return null;
            rows[i] = row;
            float a = exports[i] = row.getExportMarketShare();
            float b = demand[i] = row.getMarketValueFraction();
            if (!(a >= 0 && a <= 1 && b >= 0 && b <= 1)) return null;
            exportTotal += (int)(a * 100f);
            demandTotal += (int)(b * 100f);
            i++;
        }
        int extraExports = 100 - exportTotal, extraDemand = 100 - demandTotal;
        long[] producers = new long[n], consumers = new long[n];
        if (!CampaignWork.run(2, n >= 64 ? 1 : 2, (from, to) -> {
            if (from == 0) distribute(exports, extraExports, producers);
            if (to == 2) distribute(demand, extraDemand, consumers);
        })) return null;
        List<MarketShareData> p = new ArrayList<>(n), c = new ArrayList<>(n);
        for (int j = 0; j < n; j++) {
            p.add(rows[(int)producers[j]]);
            c.add(rows[(int)consumers[j]]);
        }
        List<?>[] result = {p, c};
        for (int j = 0; j < n; j++) {
            rows[j].setExportMarketShare(exports[j]);
            rows[j].setMarketValueFraction(demand[j]);
        }
        return result;
    }

    // Vanilla compares factions by identity when summing and by equality when adding map keys.
    // Player-owned markets count for the player as well as their own faction, but never twice.
    public static Map<FactionAPI, Integer> totals(CommodityMarketData data, LinkedHashMap<MarketAPI, MarketShareData> shares) {
        if (data.getClass() != CommodityMarketData.class || shares.getClass() != LinkedHashMap.class) return null;
        List<MarketAPI> markets = data.getMarkets();
        if (markets.getClass() != ArrayList.class) return null;
        Map<FactionAPI, Integer> result = new LinkedHashMap<>();
        IdentityHashMap<FactionAPI, Integer> own = new IdentityHashMap<>(), player = new IdentityHashMap<>();
        int owned = 0;
        for (MarketAPI market : markets) {
            if (market == null || market.getClass() != Market.class) return null;
            MarketShareData row = shares.get(market);
            if (row == null || row.getClass() != MarketShareData.class) return null;
            FactionAPI faction = market.getFaction();
            if (faction == null || faction.getClass() != Faction.class) return null;
            result.putIfAbsent(faction, 0);
            int value = Math.round(row.getExportMarketShare() * 100f);
            own.merge(faction, value, Integer::sum);
            if (market.isPlayerOwned()) {
                owned += value;
                player.merge(faction, value, Integer::sum);
            }
        }
        for (var entry : result.entrySet()) {
            FactionAPI f = entry.getKey();
            entry.setValue(own.get(f) + (f.isPlayerFaction() ? owned - player.getOrDefault(f, 0) : 0));
        }
        return result;
    }
}
