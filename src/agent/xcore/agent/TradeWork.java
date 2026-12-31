package xcore.agent;

import java.lang.invoke.*;
import java.util.*;

import static java.lang.invoke.MethodType.methodType;

/** Match AoTD's sorted offers. The mod owns sorting, save checkpoints and all writes. */
public final class TradeWork {
    private static final int MAX_WORDS = 1 << 19;
    static volatile boolean applied, deviceUsed;
    private static final ClassValue<Access> access = new ClassValue<>() {
        protected Access computeValue(Class<?> bucket) {
            try { return new Access(bucket); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
    };

    // Resolve the exact classes in the calling mod's loader, without retaining that loader globally.
    private static final class Access {
        final MethodHandle exporters, importers, supply, need, market, amount, sent, received, checkpoint;
        Access(Class<?> bucket) throws ReflectiveOperationException {
            var lookup = MethodHandles.lookup();
            var b = MethodHandles.privateLookupIn(bucket, lookup);
            var loader = bucket.getClassLoader();
            String row = bucket.getNestHost().getName() + "$MarketAmount";
            Class<?> offer = Class.forName(row, false, loader);
            var a = MethodHandles.privateLookupIn(offer, lookup);
            Class<?> data = offer.getDeclaredField("m").getType();
            exporters = b.findGetter(bucket, "exporters", ArrayList.class);
            importers = b.findGetter(bucket, "importers", ArrayList.class);
            supply = b.findGetter(bucket, "totalSupply", int.class);
            need = b.findGetter(bucket, "totalNeed", int.class);
            market = a.findGetter(offer, "m", data);
            amount = a.findGetter(offer, "amount", int.class);
            var write = methodType(void.class, String.class, int.class);
            sent = lookup.findVirtual(data, "addInternalSent", write);
            received = lookup.findVirtual(data, "addInternalReceived", write);
            checkpoint = lookup.findStatic(Class.forName("data.kaysaar.aotd.tot.scripts.economy.AoTDWorkerManager",
                false, loader), "checkpoint", methodType(void.class));
        }
    }

    // Input header per commodity: start of exporters, start of importers, end. All offsets are
    // absolute word indices. Each row with k offers makes at most k-1 transfers plus a terminator.
    static void match(int[] input, int[] moves, int from, int to, int base) {
        for (int row = from; row < to; row++) {
            int e = input[3*row], mid = input[3*row+1], end = input[3*row+2], i = mid;
            int at = 3*(e-base);
            if (e == end) continue;
            int left = input[e], need = input[i];
            while (true) {
                int moved = Math.min(left, need);
                moves[at++] = e;
                moves[at++] = i;
                moves[at++] = moved;
                if ((left -= moved) == 0) {
                    if (++e == mid) break;
                    left = input[e];
                }
                if ((need -= moved) == 0) {
                    if (++i == end) break;
                    need = input[i];
                }
            }
            moves[at+2] = 0;
        }
    }

    static boolean plan(int[] input, int[] moves, int rows) {
        int tail = input.length - input[3*(rows/2)];
        var route = tail == 0 || CampaignWork.limit() < 2 ? GpuRouter.CPU : GpuRouter.enabled
                ? GpuRouter.TRADE.route(tail)
                : rows >= 128 && tail >= 2048 ? GpuRouter.FIXED : GpuRouter.CPU;
        long start = route.start();
        var pending = route.gpu() ? CudaWork.submitTrade(input, rows) : null;
        int split = pending == null ? rows : rows/2;
        CampaignWork.Range cpu = (from, to) -> match(input, moves, from, to, 3*rows);
        if (!CampaignWork.run(split, 4, CampaignWork.limit() - (pending == null ? 0 : 1), cpu))
            cpu.run(0, split);
        boolean used = pending != null && CudaWork.collect(pending, 3*(input[3*split]-3*rows), moves);
        if (pending != null && !used) cpu.run(split, rows);
        return route.finish(start, pending != null, used);
    }

    public static boolean allocate(LinkedHashMap<String, ?> buckets) throws Throwable {
        int rows = buckets.size();
        if (rows < 8 || rows > MAX_WORDS/3 || CampaignWork.limit() < 2) return false;
        Access a;
        int[] in, moves;
        Object[] markets;
        String[] ids;
        try {
            a = access.get(buckets.firstEntry().getValue().getClass());
            int words = rows*3;
            for (Object b : buckets.values()) {
                if ((int)a.supply.invoke(b) <= 0 || (int)a.need.invoke(b) <= 0) continue;
                words += ((ArrayList<?>)a.exporters.invoke(b)).size() + ((ArrayList<?>)a.importers.invoke(b)).size();
                if (words > MAX_WORDS) return false;
            }
            if (words - 3*rows < 256) return false;
            in = new int[words];
            moves = new int[3*(words-3*rows)];
            markets = new Object[words];
            ids = new String[rows];
            int at = 3*rows, row = 0;
            for (var entry : buckets.entrySet()) {
                Object b = entry.getValue();
                ids[row] = entry.getKey();
                int start = at, mid = at;
                if ((int)a.supply.invoke(b) > 0 && (int)a.need.invoke(b) > 0) {
                    for (int side = 0; side < 2; side++) {
                        if (side == 1) mid = at;
                        var offers = (ArrayList<?>)(side == 0 ? a.exporters : a.importers).invoke(b);
                        if (offers.isEmpty()) return false;
                        for (Object offer : offers) {
                            markets[at] = a.market.invoke(offer);
                            in[at] = (int)a.amount.invoke(offer);
                            if (in[at++] <= 0) return false;
                        }
                    }
                }
                in[3*row] = start;
                in[3*row+1] = mid;
                in[3*row+2] = at;
                row++;
            }
            if (at != words) return false;
            if (plan(in, moves, rows)) deviceUsed = true;
        } catch (Exception | LinkageError incompatible) {
            return false;
        }

        // Never restart after a checkpoint or write. Propagate failures just as the original loop does.
        for (int row = 0; row < rows; row++) {
            a.checkpoint.invokeExact();
            int end = 3*(in[3*row+2]-3*rows);
            for (int j = 3*(in[3*row]-3*rows); j < end && moves[j+2] != 0; j += 3) {
                a.sent.invoke(markets[moves[j]], ids[row], moves[j+2]);
                a.received.invoke(markets[moves[j+1]], ids[row], moves[j+2]);
            }
        }
        applied = true;
        return true;
    }
}
