package xcore.agent;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.campaign.econ.*;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.BaseCampaignEntity;
import com.fs.starfarer.campaign.BaseLocation;
import com.fs.starfarer.campaign.CircularOrbit;
import com.fs.starfarer.campaign.Faction;
import com.fs.starfarer.campaign.JumpPoint;
import com.fs.starfarer.campaign.StarSystem;
import com.fs.starfarer.campaign.econ.CommodityOnMarket;
import com.fs.starfarer.campaign.econ.Market;
import com.fs.starfarer.campaign.econ.reach.*;
import com.fs.starfarer.campaign.fleet.Battle;
import com.fs.starfarer.campaign.fleet.CampaignFleet;
import com.fs.starfarer.campaign.rules.Memory;
import com.fs.starfarer.prototype.Utils;
import com.thoughtworks.xstream.core.JVM;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import javax.management.ObjectName;
import org.lwjgl.util.vector.Vector2f;

/** Run identical deterministic fixtures against the original RC10 classes and the live agent. */
public class CampaignTest {
    static final List<MarketAPI> markets = new ArrayList<>();
    static final List<StarSystemAPI> systems = new ArrayList<>();
    static final Thread owner = Thread.currentThread();

    // Instantiate only the engine state needed by these tests, without starting a renderer or a save.
    static <T> T empty(Class<T> type) {
        return type.cast(JVM.newReflectionProvider().newInstance(type));
    }

    static void set(Object target, String field, Object value) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field f = type.getDeclaredField(field);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException e) { type = type.getSuperclass(); }
        }
        throw new NoSuchFieldException(field);
    }

    static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            assert Thread.currentThread() == owner : "engine access on a worker";
            return handler.invoke(p, m, a);
        }));
    }

    static void init() throws Exception {
        Global.setSettings(stub(SettingsAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getFloat" -> 2000f;
            case "getColor" -> java.awt.Color.WHITE;
            case "getBoolean" -> false;
            case "getInt" -> a[0].toString().startsWith("xcore") ? 0 : 1;
            case "getGameVersion" -> "0.98.5a-RC10";
            case "getModManager" -> stub(com.fs.starfarer.api.ModManagerAPI.class, (manager, method, args) -> {
                assert method.getName().equals("isModEnabled") && args[0].equals("lunalib");
                return false;
            });
            case "getCurrentState" -> com.fs.starfarer.api.GameState.CAMPAIGN;
            default -> throw new AssertionError(m);
        }));
        EconomyAPI economy = stub(EconomyAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getMarketsInGroup", "getMarketsCopy" -> new ArrayList<>(markets);
            default -> throw new AssertionError(m);
        });
        CampaignClockAPI clock = stub(CampaignClockAPI.class, (p, m, a) -> switch (m.getName()) {
            case "convertToDays" -> a[0];
            default -> throw new AssertionError(m);
        });
        Global.setSector(stub(SectorAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getEconomy" -> economy;
            case "getStarSystems" -> new ArrayList<>(systems);
            case "getClock" -> clock;
            default -> throw new AssertionError(m);
        }));
        var neutral = new com.fs.starfarer.loading.O0oO();
        neutral.setId("neutral");
        com.fs.starfarer.loading.SpecStore.o00000(neutral.getClass(), "neutral", neutral);
        for (Field f : com.fs.starfarer.settings.StarfarerSettings.class.getDeclaredFields()) {
            if (f.getType() != org.json.JSONObject.class || !Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            if (f.get(null) == null) f.set(null, new org.json.JSONObject() {
                public boolean getBoolean(String key) { return false; }
                public double getDouble(String key) { return 1; }
            });
        }
    }

    static void sensors() {
        Random random = new Random(287);
        for (int n : new int[]{0, 1, 3, 5, 9, 30, 128, 300, 1024}) {
            for (int t = 0; t < 32; t++) {
                int k = Math.max(0, n - (t % 10 + 1));
                float[] a = new float[n], b = new float[n];
                for (int i = 0; i < n; i++) {
                    a[i] = t == 0 ? 47 : random.nextInt(255);
                    b[i] = random.nextInt(3);
                }
                float p = Utils.o00000(a.clone(), k), s = Utils.o00000(b.clone(), k);
                assert FleetWork.profile(a, k, b) == p : "sensor profile " + n;
                assert FleetWork.strength(b, k) == s : "sensor strength " + n;
            }
        }
    }

    static List<Object> shares(int count) throws Exception {
        markets.clear();
        CommodityMarketData data = empty(CommodityMarketData.class);
        LinkedHashMap<MarketAPI, MarketShareData> shares = new LinkedHashMap<>();
        set(data, "marketShareData", shares);
        Faction[] factions = new Faction[7];
        for (int i = 0; i < factions.length; i++) {
            Faction f = factions[i] = empty(Faction.class);
            String id = i == 0 ? "player" : "f" + i;
            set(f, "id", id);
            var spec = empty(com.fs.starfarer.loading.O0oO.class);
            spec.setId(id);
            set(f, "spec", spec);
        }
        Random r = new Random(74);
        List<MarketShareData> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Market m = empty(Market.class);
            set(m, "id", "m" + i);
            set(m, "cachedFaction", factions[i % factions.length]);
            set(m, "playerOwned", i % 3 == 0);
            markets.add(m);
            MarketShareData row = data.getMarketShareData(m);
            assert row == data.getMarketShareData(m);
            row.setExportMarketShare(r.nextInt(5) * 0.5f / count);
            row.setMarketValueFraction(r.nextFloat() * 2f / count);
            rows.add(row);
        }
        data.adjustMarketShare(markets);
        List<Object> out = new ArrayList<>();
        for (var row : rows) {
            out.add(row.getExportMarketShare());
            out.add(row.getMarketValueFraction());
        }
        for (var row : data.getSortedProducers()) out.add(rows.indexOf(row));
        for (var row : data.getSortedConsumers()) out.add(rows.indexOf(row));
        for (var e : data.getMarketSharePercentPerFaction().entrySet()) {
            out.add(Arrays.asList(factions).indexOf(e.getKey()));
            out.add(e.getValue());
        }
        return out;
    }

    /** Counts calls and days, like a mod's own commodity stat. */
    static class Timed extends com.fs.starfarer.api.combat.MutableStatWithTempMods {
        int calls;
        double days;
        Timed() { super(3); }
        @Override public void advance(float days) { super.advance(days); calls++; this.days += days; }
    }

    static class Batched extends Timed {}

    /** The state of every commodity after every step must not depend on the skipped updates. */
    static List<Object> stocks(int[] calls) throws Exception {
        Random r = new Random(91);
        List<Market> list = new ArrayList<>();
        List<Batched> batched = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Market m = empty(Market.class);
            set(m, "id", "stock" + i % 6);
            for (String field : List.of("conditions", "submarkets", "industries", "commodities")) set(m, field, new ArrayList<>());
            set(m, "power", new com.fs.starfarer.api.combat.MutableStatWithTempMods(0));
            set(m, "prevStability", m.getStabilityValue());
            set(m, "constructionQueue", new com.fs.starfarer.api.impl.campaign.econ.impl.ConstructionQueue());
            for (int j = 0; j < 30; j++) {
                CommodityOnMarket c = empty(CommodityOnMarket.class);
                var stat = j == 7 ? new Timed() : j == 8 ? new Batched() : new com.fs.starfarer.api.combat.MutableStatWithTempMods(j % 5);
                if (stat instanceof Batched b) batched.add(b);
                set(c, "market", m);
                set(c, "commodityId", "c" + j);
                set(c, "available", stat);
                for (String field : List.of("tradeMod", "tradeModPlus", "tradeModMinus"))
                    set(c, field, new com.fs.starfarer.api.combat.MutableStatWithTempMods(0));
                var spec = empty(com.fs.starfarer.loading.F.class);
                spec.setEconUnit(100f);
                set(c, "commodity", spec);
                m.getCommodities().add(c);
            }
            list.add(m);
        }
        List<Object> out = new ArrayList<>();
        double days = 0;
        for (int step = 0; step < 3000; step++) {
            if (r.nextInt(25) == 0) {
                var c = list.get(r.nextInt(list.size())).getCommodities().get(r.nextInt(30));
                float length = r.nextFloat() * 1.5f;
                String id = "s" + r.nextInt(2);
                switch (r.nextInt(6)) {
                    case 0 -> c.addTradeMod(id, r.nextInt(-500, 500), length);
                    case 1 -> c.addTradeModPlus(id, r.nextInt(500), length);
                    case 2 -> c.addTradeModMinus(id, -r.nextInt(500), length);
                    case 3 -> c.getTradeMod().addTemporaryModFlat(length, id, 150);
                    case 4 -> c.getAvailableStat().addTemporaryModFlat(length, id, "event", 2);
                    default -> c.getAvailableStat().modifyFlat("industry", r.nextInt(4));
                }
            }
            if (step == 1500) list.get(0).getCommodities().remove(3);
            float amount = 0.0017f * (1 + r.nextInt(3));
            days += amount;
            for (Market m : list) m.advance(amount);
            if (step % 3 != 0) continue;
            int hash = 1;
            for (Market m : list) for (var c : m.getCommodities()) {
                hash = 31 * hash + Float.hashCode(c.getAvailableStat().getModifiedValue());
                hash = 31 * hash + c.getAvailableStat().getFlatMods().keySet().hashCode();
                hash = 31 * hash + Float.hashCode(c.getCombinedTradeModQuantity());
                if (c.getAvailableStat() instanceof Timed t && !(t instanceof Batched)) hash = 31 * hash + t.calls;
            }
            out.add(hash);
        }
        calls[0] = 0;
        for (Batched b : batched) {
            assert days - b.days >= -0.01 && days - b.days < 0.07 : "lost time " + (days - b.days);
            calls[0] += b.calls;
        }
        return out;
    }

    static List<Integer> positions() throws Exception {
        systems.clear();
        Random random = new Random(5);
        for (int i = 0; i < 1024; i++) {
            StarSystem system = empty(StarSystem.class);
            set(system, "location", new Vector2f(i < 2 ? 0 : random.nextInt(10000), i < 2 ? 1000 : 2000));
            systems.add(system);
        }
        CampaignFleet fleet = empty(CampaignFleet.class);
        set(fleet, "loc", new Vector2f(0, 0));
        List<Integer> out = new ArrayList<>();
        for (float radius : new float[]{0, 0.5f, 1, 3}) {
            out.add(systems.indexOf(Misc.getNearbyStarSystem(fleet, radius)));
            for (var sys : Misc.getNearbyStarSystems(fleet, radius)) out.add(systems.indexOf(sys));
        }
        assert Misc.getNearestStarSystem(fleet) == systems.get(0);
        systems.get(0).getLocation().y++;
        assert Misc.getNearestStarSystem(fleet) == systems.get(1);
        return out;
    }

    static void orbits() throws Exception {
        List<JumpPoint> list = new ArrayList<>();
        JumpPoint focus = empty(JumpPoint.class);
        set(focus, "loc", new Vector2f(77, -122));
        for (int i = 0; i < 768; i++) {
            JumpPoint p = empty(JumpPoint.class);
            set(p, "loc", new Vector2f());
            CircularOrbit o = new CircularOrbit(null, focus, 300 + i, i / 3f);
            set(p, "orbit", o);
            list.add(p);
        }
        OrbitWork.prepare(list, 0.25f, 0.017453292f);
        for (JumpPoint p : list) {
            CircularOrbit o = (CircularOrbit)p.getOrbit();
            float a = OrbitWork.project(o.getRadius(), o.getOrbitalPeriod(), o.getCurrAngle(), 0.25f);
            for (float angle : new float[]{a, a + 17f}) {
                o.setCurrAngle(angle);
                Vector2f expected = Utils.o00000(o.getCurrAngle());
                expected.scale(o.getRadius());
                Vector2f.add(focus.getLocation(), expected, expected);
                Vector2f actual = o.computeCurrentLocation();
                assert actual.x == expected.x && actual.y == expected.y;
            }
        }
    }

    static void decisions() throws Exception {
        CampaignFleet a = empty(CampaignFleet.class), b = empty(CampaignFleet.class);
        assert FleetWork.unrelated(a, b);
        set(a, "interactionTarget", b);
        assert !FleetWork.unrelated(a, b);
        set(a, "interactionTarget", null);
        set(b, "battle", empty(Battle.class));
        assert !FleetWork.unrelated(a, b);
        JumpPoint point = empty(JumpPoint.class), exit = empty(JumpPoint.class);
        BaseLocation target = empty(BaseLocation.class), hyper = empty(BaseLocation.class);
        set(exit, "containingLocation", hyper);
        set(point, "destinations", new ArrayList<>(List.of(new JumpPointAPI.JumpDestination(exit, "exit"))));
        assert FleetWork.unreachable(point, target, hyper, false);
        assert !FleetWork.unreachable(point, target, hyper, true);
        set(exit, "containingLocation", target);
        assert !FleetWork.unreachable(point, target, hyper, false);
        Memory memory = new Memory();
        set(memory, "restored", true);
        memory.advance(1f);
    }

    static void modBatch() throws Exception {
        var frame = xcore.XCoreJobs.class.getDeclaredMethod("advance", com.fs.starfarer.api.GameState.class);
        frame.setAccessible(true);
        var state = com.fs.starfarer.api.GameState.CAMPAIGN;
        frame.invoke(null, state);
        float[] x = new float[2048], y = new float[x.length];
        Arrays.fill(x, 6); Arrays.fill(y, 8);
        List<float[]> results = new ArrayList<>();
        xcore.XCoreJobs.trySubmitDistances("cpu-gpu-test", x, y, 0, 0, 2, data -> {
            assert Thread.currentThread() == owner;
            results.add(data);
        }, e -> { throw new AssertionError(e); }).orElseThrow();
        Arrays.fill(x, 9999);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (results.isEmpty() && System.nanoTime() < end) {
            frame.invoke(null, state);
            Thread.sleep(1);
        }
        assert results.size() == 1 && results.get(0).length == y.length;
        for (float d : results.get(0)) assert d == 5;
    }

    static void cursor(boolean gpu) throws Exception {
        Random r = new Random(2026);
        int n = 20317;
        var points = new ArrayList<CampaignFleet>();
        for (int i = 0; i < 128; i++) {
            var fleet = empty(CampaignFleet.class);
            set(fleet, "loc", new Vector2f(r.nextFloat(-20000, 20000), r.nextFloat(-20000, 20000)));
            points.add(fleet);
        }
        for (int i = points.size(); i < n; i++) points.add(points.get(i % 128));
        Vector2f center = new Vector2f(300, 70);
        var it = CursorWork.iterator(points, center);
        assert it instanceof CursorWork;
        for (int i = 0; i < n; i++) {
            var entry = (CampaignFleet)it.next();
            assert entry == points.get(i);
            if (i == 5) entry.getLocation().x++;
            if (i == 7000) center.y -= 1;
            float d = CursorWork.distance(center, entry.getLocation(), it);
            assert d == Misc.getDistance(center, entry.getLocation());
        }
        assert !it.hasNext();
        float[] x = new float[n], y = new float[n], out = new float[n];
        for (int i = 0; i < n; i++) {
            x[i] = r.nextFloat(-10000, 10000);
            y[i] = r.nextFloat(-10000, 10000);
        }
        boolean used = false;
        for (int pass = 0; pass < 4; pass++) {
            used |= SpatialWork.distances(x, y, out, n, center.x, center.y, 2000);
            for (int i = 0; i < n; i++)
                assert out[i] == Misc.getDistance(center, new Vector2f(x[i], y[i])) / 2000;
        }
        assert used == gpu : "unexpected compute path " + System.getProperty("xcore.gpu.status");
        if (gpu) {
            GpuWork.stop();
            assert !SpatialWork.distances(x, y, out, n, 0, 0, 1);
            System.out.println("CPU and GPU campaign integration passed");
        }
    }

    static void workload(int threads) throws Exception {
        var permits = Agent.workerSlots();
        // The installed script loader disallows java.lang.reflect.Method inside a mod.
        // Load a separate plugin copy through that loader while the agent stays in the system loader.
        var scripts = new com.fs.starfarer.loading.scripts.ScriptClassLoader(CampaignTest.class.getClassLoader());
        var plugin = xcore.XCoreJobs.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{plugin}, scripts) {
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("xcore.") || name.startsWith("xcore.agent.")) return super.loadClass(name, resolve);
                Class<?> c = findLoadedClass(name);
                if (c == null) c = findClass(name);
                if (resolve) resolveClass(c);
                return c;
            }
        }) {
            var api = loader.loadClass("xcore.XCoreJobs");
            var bridge = api.getDeclaredMethod("workerSlots");
            bridge.setAccessible(true);
            assert api != xcore.XCoreJobs.class && bridge.invoke(null) == permits;
            var advance = api.getDeclaredMethod("advance", com.fs.starfarer.api.GameState.class);
            advance.setAccessible(true);
            advance.invoke(null, com.fs.starfarer.api.GameState.CAMPAIGN);
        }
        var shared = Class.forName("xcore.XCoreJobs").getDeclaredMethod("workerSlots");
        shared.setAccessible(true);
        assert shared.invoke(null) == permits;
        var names = ConcurrentHashMap.<Thread>newKeySet();
        int[] hits = new int[4096];
        assert CampaignWork.run(hits.length, 32, (from, to) -> {
            names.add(Thread.currentThread());
            for (int j = from; j < to; j++) hits[j]++;
        });
        for (int hit : hits) assert hit == 1;
        assert names.size() > 1 && names.size() <= threads && names.contains(owner);
        assert permits.availablePermits() == threads - 1;
        permits.acquire(threads - 1);
        try {
            assert CampaignWork.run(128, 1, (from, to) -> { assert Thread.currentThread() == owner; });
        } finally { permits.release(threads - 1); }
        assert !CampaignWork.run(128, 1, (from, to) -> {
            if (from != 0) throw new IllegalStateException("intentional fallback test");
        });
        assert CampaignWork.run(128, 1, (from, to) -> { assert Thread.currentThread() == owner; });
        assert permits.availablePermits() == threads - 1;
    }

    public static void main(String[] args) throws Exception {
        init();
        int[] before = new int[1], after = new int[1];
        var stocks = stocks(before);
        var original = List.of(shares(8), shares(64), shares(311), positions());
        BattleTest battle = new BattleTest();
        boolean gpu = Boolean.getBoolean("xcore.testGpu");
        String path = new java.io.File(args[0]).getAbsolutePath().replace('\\', '/');
        ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"),
            "jvmtiAgentLoad", new Object[]{new String[]{"\"" + path + "=threads=0,campaign=0,limit=0,gpu=" + (gpu ? 1 : 0) + "\""}},
            new String[]{String[].class.getName()});
        int threads = Runtime.getRuntime().availableProcessors();
        if (threads == 1) {
            assert !AiPass.enabled && Agent.workerSlots() == null;
        } else {
            assert AiPass.fixed == threads;
            assert ("on: up to " + threads + " threads").equals(System.getProperty("xcore.campaign.status"));
            if (gpu) {
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while ("initializing".equals(System.getProperty("xcore.gpu.status")) && System.nanoTime() < end) Thread.sleep(10);
                assert System.getProperty("xcore.gpu.status", "").startsWith("on") : System.getProperty("xcore.gpu.status");
            }
            assert original.equals(List.of(shares(8), shares(64), shares(311), positions()));
            StockWork.batched = Batched.class.getName();
            var updated = stocks(after);
            for (int i = 0; i < stocks.size(); i++) assert stocks.get(i).equals(updated.get(i)) : "commodity update " + i;
            assert after[0] < before[0] / 2 : "commodities were not skipped: " + after[0] + " of " + before[0];
            sensors();
            orbits();
            decisions();
            modBatch();
            battle.verify();
            cursor(gpu);
            workload(threads);
        }
        System.out.println("CampaignTest passed with " + threads + " available threads");
    }
}
