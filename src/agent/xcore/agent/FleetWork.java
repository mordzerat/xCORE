package xcore.agent;

import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.JumpPoint;
import com.fs.starfarer.campaign.fleet.Battle;
import com.fs.starfarer.campaign.fleet.CampaignFleet;
import com.fs.starfarer.prototype.Utils;
import java.util.List;

public final class FleetWork {
    private FleetWork() {}

    // Every fleet is paired with every later fleet on each step. Find the next pair the engine can act on.
    // Always read current state: the previous pair may have just started a battle.
    public static int next(List<?> fleets, CampaignFleet a, int i) {
        int size = fleets.size();
        while (i < size && unrelated(a, (CampaignFleet)fleets.get(i))) i++;
        return i;
    }

    // Without an interaction target, a pair only matters when one is a station that can join the other's battle.
    static boolean unrelated(CampaignFleet a, CampaignFleet b) {
        if (a.getClass() != CampaignFleet.class || b.getClass() != CampaignFleet.class
            || a.getInteractionTarget() == b || b.getInteractionTarget() == a) return false;
        var first = a.getBattle();
        var second = b.getBattle();
        if ((first == null) == (second == null)) return true;
        return (first == null ? second : first).getClass() == Battle.class && !(first == null ? a : b).isStationMode();
    }

    // The tactical AI adds up fleets near a fight. It measures the distance last, after fleet points,
    // memory and visibility. Use the same limits and the same order of rounding first.
    public static boolean far(SectorEntityToken center, CampaignFleet fleet, float range, float own) {
        float distance = Misc.getDistance(center.getLocation(), fleet.getLocation());
        distance -= center.getRadius();
        distance -= fleet.getRadius();
        return distance > range && distance > own + 500f;
    }

    // Reject dead ends before the strategic AI scans markets or the tactical AI checks memory.
    public static boolean unreachable(JumpPoint point, LocationAPI target, LocationAPI hyper, boolean viaHyper) {
        if (point.getClass() != JumpPoint.class) return false;
        List<JumpPointAPI.JumpDestination> exits = point.getDestinations();
        if (exits == null || exits.getClass() != java.util.ArrayList.class) return false;
        for (int i = 0; i < exits.size(); i++) {
            JumpPointAPI.JumpDestination exit = exits.get(i);
            if (exit == null || exit.getClass() != JumpPointAPI.JumpDestination.class) return false;
            SectorEntityToken to = exit.getDestination();
            if (to == null) continue;
            if (to.getClass() != JumpPoint.class) return false;
            LocationAPI location = to.getContainingLocation();
            if (location == target || viaHyper && location == hyper) return false;
        }
        return true;
    }

    // Both arrays are private scratch space in CampaignFleet.updateCounts. The engine only
    // needs the two cutoffs and then sums values above each one. Keep its sums and modifiers.
    public static float profile(float[] a, int k, float[] b) {
        if (k < 0 || k >= a.length || a.length != b.length) return Utils.o00000(a, k);
        if (!exactSums(a) || !exactSums(b)) {
            float value = Utils.o00000(a, k);
            Utils.o00000(b, k);
            return value;
        }
        if (a.length < 256) {
            select(a, k);
            select(b, k);
        } else if (!CampaignWork.run(2, 1, (from, to) -> {
            for (int i = from; i < to; i++) select(i == 0 ? a : b, k);
        })) {
            select(a, k);
            select(b, k);
        }
        return a[k];
    }

    public static float strength(float[] b, int k) {
        return k >= 0 && k < b.length ? b[k] : Utils.o00000(b, k);
    }

    // Summation order is immaterial for the game's rounded integer inputs in this range.
    private static boolean exactSums(float[] values) {
        long bound = 0;
        for (float v : values) {
            if (v != (int)v || Math.abs(v) > 16777216 || (bound += Math.abs((int)v)) > 16777216) return false;
        }
        return true;
    }

    // Three-way partition ends in one pass for homogeneous fleets and duplicate cutoffs.
    static void select(float[] values, int k) {
        int left = 0, right = values.length - 1;
        int limit = 2 * (32 - Integer.numberOfLeadingZeros(values.length));
        while (left < right) {
            if (--limit < 0) { java.util.Arrays.sort(values, left, right + 1); return; }
            float pivot = values[(left + right) >>> 1];
            int low = left, high = right, i = left;
            while (i <= high) {
                float v = values[i];
                if (v < pivot) { values[i++] = values[low]; values[low++] = v; }
                else if (v > pivot) { values[i] = values[high]; values[high--] = v; }
                else i++;
            }
            if (k < low) right = low - 1;
            else if (k > high) left = high + 1;
            else return;
        }
    }
}
