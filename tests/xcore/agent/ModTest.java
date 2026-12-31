package xcore.agent;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.*;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.campaign.fleet.CampaignFleet;
import com.fs.starfarer.combat.entities.Ship;
import com.fs.starfarer.combat.entities.terrain.Asteroid;
import java.lang.management.ManagementFactory;
import java.lang.classfile.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import javax.management.ObjectName;
import org.lwjgl.util.vector.Vector2f;
import static xcore.agent.CampaignTest.*;

/** Optional integration checks against locally installed mod builds. No mod JAR is distributed. */
public final class ModTest {
    private static final String DATA = "data.kaysaar.aotd.tot.scripts.trade.models.";
    private static final String SITE = "exiledsector.charts.anomaly.sector.SectorSites";
    private static final String FOG = "indevo.exploration.fog.FogWeatherManager";
    private static final String MINE = "data.scripts.hullmods.UW_Minefield";
    private static URLClassLoader loader;

    static Class<?> type(String name) throws Exception { return Class.forName(name, false, loader); }

    @SuppressWarnings("unchecked")
    private static List<String> trade(int rows, int columns) throws Exception {
        Class<?> data = type(DATA+"AoTDMarketData");
        Constructor<?> ctor = data.getDeclaredConstructor(String.class);
        ctor.setAccessible(true);
        var eligible = new ArrayList<Object>();
        Random r = new Random(174);
        for (int i = 0; i < rows; i++) {
            Object row = ctor.newInstance("m"+i);
            set(row, "weight", i == 6 ? Float.NaN : i == 8 ? -0f : (float)(i%5));
            var net = (Map<String,Integer>)data.getField("netProductionValues").get(row);
            var remain = (Map<String,Integer>)data.getField("remainingNet").get(row);
            for (int j = 0; j < columns; j++) {
                int value = j % 11 == 0 ? 9 : j % 7 == 0 ? -3 : r.nextInt(-80, 81);
                net.put("item"+j, value);
                remain.put("item"+j, i%13 == 0 ? value/2 : value);
            }
            eligible.add(row);
        }
        type(DATA+"AoTDFactionTradeData").getMethod("allocateInternalTrade", ArrayList.class).invoke(null, eligible);
        List<String> order = new ArrayList<>();
        for (Object row : eligible) {
            for (String f : List.of("marketId","internalSent","internalReceived","remainingNet"))
                order.add(data.getField(f).get(row).toString());
        }
        return order;
    }

    private static List<Object> geography() throws Exception {
        var points = new ArrayList<CampaignFleet>();
        var obstacles = new ArrayList<>();
        var ctor = type(SITE+"$Obstacle").getDeclaredConstructor(SectorEntityToken.class, float.class);
        ctor.setAccessible(true);
        var asteroids = new ArrayList<Asteroid>();
        for (int i = 0; i < 2051; i++) {
            var point = empty(CampaignFleet.class);
            var p = new Vector2f(i*100f, i%7*25f);
            set(point, "loc", p);
            points.add(point);
            obstacles.add(ctor.newInstance(point, 17.5f));
            Asteroid a = empty(Asteroid.class);
            set(a, "loc", p);
            set(a, "radius", (float)(i%5));
            asteroids.add(a);
        }
        StarSystemAPI system = stub(StarSystemAPI.class, (p, m, args) -> switch (m.getName()) {
            case "getCenter" -> points.getFirst();
            case "getPlanets" -> Collections.emptyList();
            case "getJumpPoints" -> Collections.unmodifiableList(points);
            default -> throw new AssertionError(m);
        });
        var radius = type(FOG).getDeclaredMethod("getSystemRadius", StarSystemAPI.class);
        radius.setAccessible(true);
        var clear = type(SITE).getDeclaredMethod("isClear", List.class, Vector2f.class);
        clear.setAccessible(true);
        Object field = empty(type(MINE));
        var safe = type(MINE).getMethod("isAreaClear", Vector2f.class, float.class);
        Global.setCombatEngine(stub(CombatEngineAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getShips" -> Collections.emptyList();
            case "getAsteroids" -> asteroids;
            default -> throw new AssertionError(m);
        }));
        List<Object> results = new ArrayList<>();
        results.add(radius.invoke(null, system));
        for (Vector2f center : List.of(new Vector2f(-17.5f,0), new Vector2f(-17.49f,0),
                new Vector2f(205000,150), new Vector2f(-700,0))) {
            results.add(clear.invoke(null, obstacles, center));
            results.add(safe.invoke(field, center, 750f));
        }
        Global.setCombatEngine(null);
        return results;
    }

    static void distances() throws Exception {
        var points = new ArrayList<Vector2f>();
        for (int i = 0; i < 1701; i++) points.add(new Vector2f(i*10, i%17));
        for (int kind = 0; kind < 4; kind++) {
            var it = ModWork.iterator(points);
            assert it instanceof ModWork;
            Vector2f origin = new Vector2f(94, -61);
            for (int j = 0; it.hasNext(); j++) {
                Vector2f p = (Vector2f)it.next();
                if (j == 71) p.x += 3;
                if (j == 533) origin.y -= 1;
                if (j == 752) origin.y += 1;
                if (j == 988) {
                    Iterator<?> inner = ModWork.iterator(points);
                    var current = (Vector2f)inner.next();
                    assert ModWork.distance(current, p, inner) == Misc.getDistance(current, p);
                }
                Vector2f a = j%2 == 0 ? origin : p, b = a == origin ? p : origin;
                switch (kind) {
                    case 0 -> { assert ModWork.distance(a,b,it) == Misc.getDistance(a,b); }
                    case 1 -> { assert ModWork.squared(a,b,it) == Misc.getDistanceSq(a,b); }
                    case 2 -> { assert ModWork.lightYears(a,b,it) == Misc.getDistanceLY(a,b); }
                    case 3 -> { assert ModWork.length(a,b,it) == (float)Math.hypot(a.x-b.x,a.y-b.y); }
                }
            }
        }
        var ships = new ArrayList<Ship>();
        for (int i = 0; i < 513; i++) {
            Ship s = empty(Ship.class);
            set(s, "loc", new Vector2f(i == 255 || i == 256 ? 0 : i+1, 0));
            ships.add(s);
        }
        assert ModWork.nearest(ships, ships.get(255)).iterator().next() == ships.get(255);
        var unsupported = stub(SectorEntityToken.class, (p,m,a) -> { throw new AssertionError(m); });
        var unknown = new ArrayList<>(Collections.nCopies(200, unsupported));
        Iterator<?> it = ModWork.iterator(unknown);
        it.next();
        assert ModWork.distance(points.getFirst(), points.getLast(), it) == Misc.getDistance(points.getFirst(), points.getLast());
    }

    public static void main(String[] args) throws Exception {
        init();
        List<URL> urls = new ArrayList<>();
        try (var jars = Files.walk(Path.of(args[1]))) {
            for (Path p : jars.filter(p -> p.toString().endsWith(".jar")).toList())
                if (!p.toString().contains("xCORE")) urls.add(p.toUri().toURL());
        }
        try (var mods = new URLClassLoader(urls.toArray(URL[]::new), ModTest.class.getClassLoader())) {
            loader = mods;
            var before = geography();
            var original = List.of(trade(2,4), trade(21,40), trade(97,257));
            boolean cuda = Boolean.getBoolean("xcore.testCuda");
            String path = Path.of(args[0]).toAbsolutePath().toString().replace('\\','/');
            ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"),
                "jvmtiAgentLoad", new Object[]{new String[]{"\"" + path + "=threads=0,campaign=0,cuda=" + (cuda ? 1 : 0) + "\""}},
                new String[]{String[].class.getName()});
            if (cuda) {
                long until = System.nanoTime()+15_000_000_000L;
                while ("initializing".equals(System.getProperty("xcore.cuda.status")) && System.nanoTime() < until) Thread.sleep(10);
            }
            int hooks = 0, missing = 0;
            Path lib = Path.of(args[0]).toAbsolutePath().getParent().resolve("lib");
            URL[] patchLibs = {lib.resolve("asm-9.1.jar").toUri().toURL(), lib.resolve("asm-tree-9.1.jar").toUri().toURL(),
                lib.resolve("patcher.jar").toUri().toURL()};
            var stateMap = new HashMap<String,Object>();
            stateMap.put("bridge", ModWork.class);
            stateMap.put("trade", TradeWork.class);
            var transformer = Agent.transformer("ModPatcher", patchLibs, stateMap);
            var targets = (Set<?>)stateMap.get("targets");
            var verifier = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(mods).cached()));
            for (Object name : targets) {
                try { type(name.toString().replace('/','.')); }
                catch (Throwable failure) { System.out.println(name + " load failed: " + failure); missing++; continue; }
                String state = System.getProperty("xcore.mod."+name, "");
                if (!state.startsWith("on ")) { System.out.println(name + " " + state); missing++; }
                else hooks += Integer.parseInt(state.substring(3));
                try (var resource = mods.getResourceAsStream(name+".class")) {
                    byte[] edited = transformer.transform(mods, name.toString(), null, null, resource.readAllBytes());
                    assert edited != null : name;
                    var errors = verifier.verify(edited);
                    assert errors.isEmpty() : name + " " + errors.getFirst();
                }
            }
            System.out.println("Mod checks: " + targets.size() + " classes, " + hooks + " hooks, " + missing + " skipped");
            assert original.equals(List.of(trade(2,4), trade(21,40), trade(97,257))) : "ordered commodity results";
            assert TradeWork.applied : "trade fallback";
            assert TradeWork.deviceUsed == cuda : "trade CUDA " + System.getProperty("xcore.cuda.status");
            GpuRouter.enabled = true;
            for (int i = 0; i < 12; i++) {
                assert original.get(1).equals(trade(21,40));
                distances();
            }
            if (cuda) {
                String routes = GpuRouter.summary();
                assert routes.contains("TRADE[") && routes.contains("DISTANCE[") && routes.contains("SQUARED[") : routes;
            }
            assert before.equals(geography()) : "obstacle, mine or system radius";
            distances();
            assert !targets.isEmpty() && missing == 0;
            if (cuda) CudaWork.stop();
            System.out.println("ModTest passed");
        }
    }
}
