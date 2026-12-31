package xcore.agent;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.combat.CombatEngine;
import com.fs.starfarer.combat.entities.BallisticProjectile;
import com.fs.starfarer.combat.entities.BaseEntity;
import com.fs.starfarer.combat.entities.CustomCombatEntity;
import com.fs.starfarer.combat.entities.Missile;
import com.fs.starfarer.combat.entities.PlasmaShot;
import com.fs.starfarer.combat.entities.Ship;
import com.fs.starfarer.combat.entities.terrain.Asteroid;
import com.fs.starfarer.loading.specs.HullVariantSpec;
import com.fs.starfarer.loading.specs.O00o;
import com.fs.util.container.repo.ObjectRepository;
import java.lang.reflect.*;
import java.net.URLClassLoader;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;
import static xcore.agent.CampaignTest.*;

/** Compare engine and optional library results before and after the live attach. */
final class BattleTest {
    private static final int N = 8193;
    private final ArrayList<Ship> ships = new ArrayList<>();
    private final ArrayList<Missile> missiles = new ArrayList<>();
    private final ArrayList<Asteroid> asteroids = new ArrayList<>();
    private final List<String> adapters = new ArrayList<>(List.of("CombatUtils", "AIUtils"));
    private final ArrayList<CombatEntityAPI> projectiles = new ArrayList<>();
    private final ArrayList<BaseEntity> objects = new ArrayList<>();
    private final URLClassLoader lazy;
    private final List<List<?>> original;
    private final List<Object> cells;
    private static final String LIB = "org.lazywizard.lazylib.combat.";

    BattleTest() throws Exception {
        var spec = empty(HullVariantSpec.class);
        set(spec, "hullSpec", empty(O00o.class));
        var rand = new Random(483);
        for (int i = 0; i < N; i++) {
            Ship ship = empty(Ship.class);
            set(ship, "spec", spec);
            set(ship, "owner", i % 2 * 2);
            Missile missile = empty(Missile.class);
            set(missile, "owner", 1);
            ships.add(ship);
            missiles.add(missile);
            if (i % 2 == 0) {
                Asteroid rock = empty(Asteroid.class);
                set(rock, "loc", new Vector2f(i % 3100 - 1550, i % 2900 - 1450));
                set(rock, "radius", (float)(i%71));
                set(rock, "collisionClass", i%8 == 0 ? CollisionClass.NONE : CollisionClass.ASTEROID);
                set(rock, "ghost", true);
                asteroids.add(rock);
            }
            projectiles.add(i % 3 == 0 ? missile : empty(BallisticProjectile.class));
            BaseEntity entity = switch (i % 5) {
                case 0 -> ship;
                case 1 -> missile;
                case 2 -> empty(Asteroid.class);
                case 3 -> empty(CustomCombatEntity.class);
                default -> empty(PlasmaShot.class);
            };
            objects.add(entity);
            for (BaseEntity e : List.of(ship, missile, (BaseEntity)projectiles.get(i), entity)) {
                float x = i % 4 == 0 ? (i%13-6)*300f : rand.nextFloat(-2400, 2400);
                float y = i % 4 == 0 ? 0 : rand.nextFloat(-2400, 2400);
                set(e, "loc", new Vector2f(x, y));
                set(e, "radius", i % 4 == 0 ? 0f : rand.nextFloat(0, 380));
            }
        }
        set(ships.getFirst(), "loc", new Vector2f());
        cells = grids();
        String lib = System.getProperty("xcore.testLazyLib");
        List<java.net.URL> urls = new ArrayList<>();
        if (lib != null) urls.add(new java.io.File(lib).toURI().toURL());
        for (String jar : System.getProperty("xcore.testRangeMods", "").split(";")) {
            if (jar.isEmpty()) continue;
            java.io.File file = new java.io.File(jar);
            urls.add(file.toURI().toURL());
            adapters.add(switch (file.getName()) {
                case "SWP.jar" -> "SWP_Util";
                case "NSP.jar" -> "NSP_Util";
                case "Underworld.jar" -> "UW_Util";
                default -> throw new AssertionError(file);
            });
        }
        lazy = lib == null ? null : new URLClassLoader(urls.toArray(java.net.URL[]::new), BattleTest.class.getClassLoader());
        Global.setCombatEngine(stub(CombatEngineAPI.class, (p, m, a) -> switch (m.getName()) {
            case "getShips" -> ships;
            case "getProjectiles" -> projectiles;
            case "getMissiles" -> missiles;
            case "getAsteroids" -> asteroids;
            case "getAsteroidGrid" -> stub(CollisionGridAPI.class, (q, call, args) -> Collections.emptyIterator());
            default -> throw new AssertionError(m);
        }));
        original = lazy == null ? null : searches();
    }

    @SuppressWarnings("unchecked")
    private List<Object> grids() throws Exception {
        CombatEngine engine = empty(CombatEngine.class);
        Class<?> map = Class.forName("com.fs.starfarer.combat.oOOO.B");
        for (Field f : CombatEngine.class.getDeclaredFields()) if (f.getType() == map) {
            f.setAccessible(true);
            f.set(engine, map.getConstructor().newInstance());
        }
        ObjectRepository repo = new ObjectRepository();
        Class<?> collidable = Class.forName("com.fs.starfarer.combat.E.OoOO");
        repo.getList(collidable).addAll(objects);
        engine.setObjects(repo);
        List<Object> contents = new ArrayList<>();
        List<Object> grids = new ArrayList<>(List.of(engine.getAiGrid(), engine.getAiGridShips(), engine.getAiGridMissiles(), engine.getAiGridAsteroids()));
        Class<?> checker = Class.forName("com.fs.starfarer.combat.E.A");
        Object collisions = checker.getConstructor().newInstance();
        ObjectRepository rocks = new ObjectRepository();
        rocks.getList(collidable).addAll(asteroids);
        for (Field f : CombatEngine.class.getDeclaredFields()) if (f.getType() == CombatEngine.class && Modifier.isStatic(f.getModifiers())) {
            f.setAccessible(true);
            Object before = f.get(null);
            f.set(null, engine);
            try { checker.getMethod("o00000", ObjectRepository.class, float.class).invoke(collisions, rocks, 0.01f); }
            finally { f.set(null, before); }
        }
        for (Field f : checker.getDeclaredFields()) if (f.getType() == grids.getFirst().getClass()) {
            f.setAccessible(true);
            grids.add(f.get(collisions));
        }
        assert grids.size() == 5;
        for (Object grid : grids) {
            int before = contents.size();
            for (Field f : grid.getClass().getDeclaredFields()) if (f.getType() == List[][].class) {
                f.setAccessible(true);
                for (List<?>[] row : (List<?>[][])f.get(grid)) for (List<?> cell : row) {
                    if (cell != null) contents.addAll(cell);
                    contents.add(null);
                }
            }
            assert contents.size() > before + 300;
        }
        assert contents.size() > N;
        return contents;
    }

    private List<List<?>> searches() throws Exception {
        var result = new ArrayList<List<?>>();
        for (String adapter : adapters) {
            boolean ai = adapter.equals("AIUtils"), mod = adapter.endsWith("_Util");
            Class<?> type = Class.forName((mod ? "data.scripts.util." : LIB) + adapter, true, lazy);
            List<String> methods = new ArrayList<>(ai ? List.of("getNearbyEnemies", "getNearbyAllies", "getNearbyEnemyMissiles")
                : List.of("getShipsWithinRange", "getEntitiesWithinRange", "getProjectilesWithinRange"));
            if (mod) methods.addAll(List.of("getMissilesWithinRange", "getAsteroidsWithinRange"));
            for (String name : methods) {
                Method method = type.getMethod(name, ai ? CombatEntityAPI.class : Vector2f.class, float.class);
                for (float radius : new float[]{600, 0, -120, Float.NaN}) {
                    result.add((List<?>)method.invoke(null, ai ? ships.getFirst() : new Vector2f(), radius));
                }
            }
        }
        return result;
    }

    void verify(boolean cuda) throws Exception {
        assert "on".equals(System.getProperty("xcore.grid.status")) : System.getProperty("xcore.grid.status");
        assert grids().equals(cells) : "combat grid contents or order";
        if (lazy != null) {
            for (String name : adapters) {
                String state = System.getProperty("xcore.range." + name);
                assert "on".equals(state) : name + " " + state;
            }
            assert searches().equals(original) : "LazyLib results or order";
            try (var later = new URLClassLoader(lazy.getURLs(), BattleTest.class.getClassLoader())) {
                System.clearProperty("xcore.range.AIUtils");
                Class.forName(LIB + "AIUtils", true, later);
                assert "on".equals(System.getProperty("xcore.range.AIUtils"));
            }
            lazy.close();
            System.out.println("Range methods passed: " + adapters);
        }

        var unknown = stub(CombatEntityAPI.class, (p, m, a) -> { throw new AssertionError(m); });
        var custom = new ArrayList<>(Collections.nCopies(1024, unknown));
        assert RangeWork.around(custom, new Vector2f(), 3).next() == unknown;
        assert RangeWork.nearby(ships, unknown, 3).next() == ships.getFirst();
        assert RangeWork.around(ships.subList(0, 511), new Vector2f(9000, 9000), 1).next() == ships.getFirst();
        assert !RangeWork.around(ships, new Vector2f(9000, 9000), 1).hasNext();
        GridWork.layout(12, 16, 300);
        var it = GridWork.iterator(ships);
        var pos = ((Ship)it.next()).getLocation();
        assert Arrays.equals(GridWork.lookup(pos, 0, 0, 12, 16, 300), new int[]{12,16,12,16});
        assert GridWork.lookup(new Vector2f(301, 0), 0, 0, 12, 16, 300) == null;
        assert GridWork.lookup(pos, 0, 2, 12, 16, 300) == null;
        assert GridWork.lookup(pos, 0, 0, 12, 15, 300) == null;
        GridWork.layout(12, 16, 300);
        assert GridWork.lookup(pos, 0, 0, 12, 16, 300) == null;
        assert CombatBatch.cudaThreshold == 1;
        for (boolean grid : new boolean[]{true, false}) {
            assert CombatBatch.route(grid, 0) == null;
            assert (CombatBatch.route(grid, 1) != null) == cuda;
            assert (CombatBatch.route(grid, 511) != null) == cuda;
            assert CombatBatch.route(grid, 512) != null;
            try {
                CombatBatch.cudaThreshold = 0;
                assert CombatBatch.minimum(grid) == (grid ? 2048 : 4096);
                assert CombatBatch.route(grid, 511) == null && CombatBatch.route(grid, 512) != null;
                assert CudaWork.submitCombat(grid, new float[0], CombatBatch.minimum(grid)-1, 0, 0, 1) == null;
                CombatBatch.cudaThreshold = 7;
                assert CombatBatch.route(grid, 6) == null && (CombatBatch.route(grid, 7) != null) == cuda;
            } finally { CombatBatch.cudaThreshold = 1; }
            for (int n : new int[]{0,1,2,3,127,511,512,2047,4095,N}) checkBatch(grid, n, cuda);
        }
        checkSerialAi(cuda);
        Global.setCombatEngine(null);
        System.out.println("Battle grid and range tests passed");
    }

    /** A serial AI timing decision must leave independent grid and range work eligible for CPU and CUDA. */
    private void checkSerialAi(boolean cuda) throws Exception {
        int fixed = AiPass.fixed, chosen = AiPass.tuner.chosen, threshold = CombatBatch.cudaThreshold;
        boolean adaptive = GpuRouter.enabled;
        try {
            AiPass.tuner.chosen = 1;
            AiPass.fixed = 1;
            assert AiPass.computeThreads() == 1;
            assert CombatBatch.route(true, 320) == null && CombatBatch.route(false, 320) == null;
            AiPass.fixed = 0;
            assert AiPass.computeThreads() == Agent.processors && Agent.processors >= 2;
            var slots = Agent.workerSlots();
            int helpers = Agent.processors - 1;
            for (boolean grid : new boolean[]{true, false}) {
                if (!slots.tryAcquire(helpers, 1, java.util.concurrent.TimeUnit.SECONDS))
                    throw new AssertionError("worker slots still in use");
                try { checkBatch(grid, 320, false); } finally { slots.release(helpers); }
                checkBatch(grid, 320, cuda);
            }
            CombatBatch.cudaThreshold = -1;
            GpuRouter.enabled = true;
            for (int i = 0; i < 15; i++) {
                var sample = new ArrayList<>(ships.subList(0, 320));
                GridWork.layout(12, 16, 300);
                Iterator<?> iter = GridWork.iterator(sample);
                for (Ship ship : sample) assert iter.next() == ship;
                assert !iter.hasNext();
                var around = RangeWork.around(sample, new Vector2f(), 100000);
                for (Ship ship : sample) assert around.next() == ship;
                assert !around.hasNext();
                if (i == 0) for (boolean grid : new boolean[]{true, false}) {
                    var probe = CombatBatch.route(grid, sample.size());
                    assert cuda ? probe != null && probe.sample() && probe.gpu() : probe == null;
                }
            }
            assert grids().equals(cells);
            if (cuda) {
                assert GpuRouter.summary().contains("GRID[256]") && GpuRouter.summary().contains("RANGE[256]");
            }
        } finally {
            GpuRouter.enabled = adaptive;
            CombatBatch.cudaThreshold = threshold;
            AiPass.fixed = fixed;
            AiPass.tuner.chosen = chosen;
        }
    }

    private static void checkBatch(boolean grid, int n, boolean cuda) throws Exception {
        CombatBatch b = new CombatBatch();
        b.reserve(n, grid);
        for (int i = 0; i < b.input.length; i++) b.input[i] = i%1521 - 501;
        boolean used = false;
        for (int i = 0; i < 12; i++) {
            Arrays.fill(b.result, Integer.MIN_VALUE);
            var route = CombatBatch.route(grid, n);
            used = b.run(grid, n, 10, 12, 300, route == null ? GpuRouter.CPU : route);
            if (used || !cuda || n == 0) break;
            Thread.sleep(2);
        }
        assert used == (cuda && n > 0) : "combat CUDA grid=" + grid + ", n=" + n;
        int[] cpu = new int[b.result.length];
        CombatBatch.calculate(grid, b.input, 0, n, 10, 12, 300, cpu, 0);
        assert Arrays.equals(cpu, b.result);
    }
}
