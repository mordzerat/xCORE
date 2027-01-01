package xcore.agent;

import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.BaseCampaignEntity;
import com.fs.starfarer.campaign.CampaignOrbitalStation;
import com.fs.starfarer.campaign.CampaignPlanet;
import com.fs.starfarer.campaign.CustomCampaignEntity;
import com.fs.starfarer.campaign.JumpPoint;
import com.fs.starfarer.campaign.StarSystem;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.fleet.CampaignFleet;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;

/** Narrow the engine's candidate lists. Its final checks and result construction stay in place. */
public final class SpatialWork {
    private static final ThreadLocal<SpatialWork> local = ThreadLocal.withInitial(SpatialWork::new);
    private float[] x = new float[0], y, distance;

    static boolean standard(SectorEntityToken token) {
        if (token == null) return false;
        Class<?> type = token.getClass();
        return type == CampaignFleet.class || type == CampaignPlanet.class || type == JumpPoint.class
            || type == BaseCampaignEntity.class || type == CampaignOrbitalStation.class
            || type == CustomCampaignEntity.class;
    }

    public static List<?> systems(List<StarSystemAPI> systems, SectorEntityToken token, float radius, boolean nearest) {
        if (systems.size() < 64 || systems.getClass() != ArrayList.class || !standard(token)) return systems;
        SpatialWork batch = local.get();
        batch.reserve(systems.size());
        for (int i = 0; i < systems.size(); i++) {
            StarSystemAPI system = systems.get(i);
            if (system.getClass() != StarSystem.class || !batch.copy(i, system.getLocation())) return systems;
        }
        return batch.candidates(systems, token.getLocationInHyperspace(), Misc.getUnitsPerLightYear(), radius, nearest);
    }

    public static List<?> markets(List<MarketAPI> markets, Vector2f center, float radius) {
        if (markets.size() < 64 || markets.getClass() != ArrayList.class) return markets;
        SpatialWork batch = local.get();
        batch.reserve(markets.size());
        for (int i = 0; i < markets.size(); i++) {
            MarketAPI market = markets.get(i);
            if (market.getClass() != Market.class || market.getPrimaryEntity() != null && !standard(market.getPrimaryEntity())
                || !batch.copy(i, market.getLocationInHyperspace())) return markets;
        }
        return batch.candidates(markets, center, Misc.getUnitsPerLightYear(), radius, false);
    }

    public static List<?> fleets(List<CampaignFleetAPI> fleets, SectorEntityToken token, float radius) {
        if (fleets.size() < 256 || !(fleets instanceof RandomAccess) || !standard(token)) return fleets;
        SpatialWork batch = local.get();
        batch.reserve(fleets.size());
        for (int i = 0; i < fleets.size(); i++) {
            CampaignFleetAPI fleet = fleets.get(i);
            if (fleet.getClass() != CampaignFleet.class || !batch.copy(i, fleet.getLocation())) return fleets;
        }
        return batch.candidates(fleets, token.getLocation(), 1f, radius, false);
    }

    void reserve(int n) {
        if (n > x.length) {
            int size = Math.max(n, x.length * 2);
            x = new float[size];
            y = new float[size];
            distance = new float[size];
        }
    }

    boolean copy(int i, Vector2f v) {
        if (v == null) return false;
        x[i] = v.x;
        y[i] = v.y;
        return true;
    }

    List<?> candidates(List<?> input, Vector2f center, float units, float radius, boolean nearest) {
        if (center == null || !(units > 0) || !Float.isFinite(units) || Float.isNaN(radius)) return input;
        float[] out = distance;
        distances(x, y, out, input.size(), center.x, center.y, units);
        // Scan in engine order, retaining the first entry at equal distance.
        float min = Float.MAX_VALUE;
        int best = -1;
        ArrayList<Object> result = new ArrayList<>();
        for (int i = 0; i < input.size(); i++) {
            float d = out[i];
            if (Float.isNaN(d)) return input;
            if (d > radius) continue;
            if (!nearest) result.add(input.get(i));
            else if (d < min) { best = i; min = d; }
        }
        if (best >= 0) result.add(input.get(best));
        return result;
    }

    public static boolean distances(float[] xs, float[] ys, float[] out, int n, float cx, float cy, float units) {
        return compute(xs, ys, out, n, cx, cy, units, false, CampaignWork.limit(), 256);
    }

    static boolean compute(float[] xs, float[] ys, float[] out, int n, float cx, float cy, float units,
                           boolean squared, int threads, int grain) {
        var route = threads < 2 || n < 2 ? GpuRouter.CPU : GpuRouter.enabled
                ? (squared ? GpuRouter.SQUARED : GpuRouter.DISTANCE).route(n)
                : n >= GpuWork.MIN_BATCH ? GpuRouter.FIXED : GpuRouter.CPU;
        long start = route.start();
        var pending = route.gpu() ? GpuWork.submit(xs, ys, n, cx, cy, squared ? 0 : units) : null;
        int prefix = pending == null ? n : n - Math.min(GpuDriver.CAPACITY, n / 2);
        CampaignWork.Range cpu = (from, to) -> {
            for (int i = from; i < to; i++) {
                float dx = cx - xs[i], dy = cy - ys[i];
                float d2 = dx * dx + dy * dy;
                out[i] = squared ? d2 : (float)Math.sqrt(d2) / units;
            }
        };
        if (!CampaignWork.run(prefix, grain, threads - (pending == null ? 0 : 1), cpu)) cpu.run(0, prefix);
        boolean used = pending != null && GpuWork.collect(pending, prefix, out);
        if (pending != null && !used) cpu.run(prefix, n);
        return route.finish(start, pending != null, used);
    }
}
