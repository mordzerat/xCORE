package xcore.agent;

import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.combat.CombatEngine;
import com.fs.starfarer.combat.entities.Ship;
import com.fs.starfarer.util.DynamicStats;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.management.ObjectName;
import org.lwjgl.util.vector.Vector2f;

/** Repeated game work that xCORE skips: turned outlines, settled "alive" answers. And the stat maps several threads add to. */
public class OutlineTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static BoundsAPI outline(Random r) throws Exception {
        BoundsAPI b = (BoundsAPI)Class.forName("com.fs.starfarer.combat.E.String").getConstructor().newInstance();
        for (int i = 0, n = 3 + r.nextInt(30); i < n; i++)
            b.addSegment(r.nextFloat() * 200 - 100, r.nextFloat() * 200 - 100, r.nextFloat() * 200 - 100, r.nextFloat() * 200 - 100);
        return b;
    }

    /** The game's arithmetic. Every stored copy of a corner must match it bit for bit. */
    private static boolean placed(BoundsAPI b, float facing, Vector2f at) {
        float cos = (float)Math.cos(Math.toRadians(facing)), sin = (float)Math.sin(Math.toRadians(facing));
        for (int i = 0; i < b.getOrigSegments().size(); i++) {
            var from = b.getOrigSegments().get(i);
            var to = b.getSegments().get(i);
            for (boolean first : new boolean[]{true, false}) {
                Vector2f p = first ? from.getP1() : from.getP2(), q = first ? to.getP1() : to.getP2();
                if (p.x * cos - p.y * sin + at.x != q.x || p.x * sin + p.y * cos + at.y != q.y) return false;
            }
        }
        return true;
    }

    private static void pass(AiPass.Task task, int copies) {
        AiPass.tasks = new ArrayList<>(Collections.nCopies(copies, task));
        AiPass.runAll(AiPass.workers.length);
        check(AiPass.problems == 0, "a task failed");
    }

    private static void outlines() throws Exception {
        Random r = new Random(7);
        int n = 300;
        BoundsAPI[] b = new BoundsAPI[n];
        float[] facing = new float[n];
        Vector2f[] at = new Vector2f[n];
        for (int i = 0; i < n; i++) { b[i] = outline(r); at[i] = new Vector2f(); }
        for (int pass = 0; pass < 200; pass++) {
            for (int i = 0; i < n; i++) if (pass % 3 != 2 || i % 2 == 0) { // some ships stand still
                facing[i] = r.nextFloat() * 720 - 360;
                at[i].set(r.nextFloat() * 20000 - 10000, r.nextFloat() * 20000 - 10000);
            }
            // Between passes the game may leave an outline anywhere.
            for (int i = 0; i < n; i += 5) b[i].update(new Vector2f(1, 2), 3);
            int salt = pass;
            AtomicInteger turn = new AtomicInteger();
            pass(() -> {
                int start = turn.getAndIncrement() * 37 + salt;
                for (int k = 0; k < n; k++) {
                    int i = (start + k) % n;
                    b[i].update(at[i], facing[i]);
                    check(placed(b[i], facing[i], at[i]), "outline is not in place");
                }
            }, 12);
        }
        // A second position in the same pass replaces the first, also after a repeat.
        pass(() -> {
            for (float f : new float[]{10, 10, 20, 10, 20, 20}) { b[0].update(at[0], f); check(placed(b[0], f, at[0]), "second position"); }
        }, 1);
        // The work is really skipped during a pass, and never outside one.
        var corner = b[1].getSegments().getFirst().getP1();
        for (boolean inside : new boolean[]{true, false}) {
            AiPass.Task twice = () -> {
                b[1].update(at[1], 45);
                corner.x = 123456;
                b[1].update(at[1], 45);
                check((corner.x == 123456) == inside, inside ? "turned twice in one pass" : "skipped outside a pass");
            };
            if (inside) pass(twice, 1); else twice.run();
        }
        // A new pass does not trust the last one.
        b[1].update(at[1], 45);
        pass(() -> { b[1].update(at[1], 45); check(placed(b[1], 45, at[1]), "old pass"); }, 1);
        // More outlines than the table holds.
        BoundsAPI[] many = new BoundsAPI[20000];
        for (int i = 0; i < many.length; i++) many[i] = outline(r);
        pass(() -> { for (BoundsAPI m : many) { m.update(at[2], 77); check(placed(m, 77, at[2]), "full table"); } }, 4);
        Outlines.clear();
    }

    private static void stats() {
        for (int round = 0; round < 3000; round++) {
            DynamicStats stats = new DynamicStats();
            for (int i = 0; i < 11; i++) stats.getMod("old" + i).modifyFlat("x", i + 1); // the next entries make the map grow
            AtomicReferenceArray<Object> seen = new AtomicReferenceArray<>(24);
            pass(() -> {
                for (int i = 0; i < 12; i++) {
                    Object mod = stats.getMod("new" + i), stat = stats.getStat("new" + i);
                    check((seen.compareAndSet(i, null, mod) || seen.get(i) == mod) && (seen.compareAndSet(12 + i, null, stat) || seen.get(12 + i) == stat), "two entries for one stat");
                }
                for (int i = 0; i < 11; i++) check(stats.getMod("old" + i).computeEffective(0) == i + 1, "a modifier was lost");
            }, 4);
            for (int i = 0; i < 12; i++) check(stats.getMod("new" + i) == seen.get(i) && stats.getStat("new" + i) == seen.get(12 + i), "an entry was replaced");
        }
        DynamicStats unused = new DynamicStats();
        unused.getMod("a"); unused.getStat("b");
        unused.removeUmodified();
        check(unused.isEmpty(), "unused entries stay");
    }

    private interface Maker { Ship make() throws Exception; }

    /** Every ship left out must be one the game skips, by the game's own two distance functions. */
    private static void blockers(Maker maker) throws Exception {
        Random r = new Random(11);
        Field at = null;
        for (Class<?> c = Ship.class; c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) {
            if (f.getName().equals("loc") && f.getType() == Vector2f.class) at = f;
        }
        check(at != null, "ship location");
        at.setAccessible(true);
        List<Object> ships = new ArrayList<>();
        for (int i = 0; i < 300; i++) { Ship s = maker.make(); at.set(s, new Vector2f()); ships.add(s); }
        int[] kept = new int[1], total = new int[1];
        for (int round = 0; round < 60; round++) {
            float size = round % 3 == 0 ? 300 : round % 3 == 1 ? 5000 : 40000;
            for (Object s : ships) { ((Vector2f)at.get(s)).set((r.nextFloat() - .5f) * size, (r.nextFloat() - .5f) * size); ((Ship)s).setCollisionRadius(r.nextInt(20) == 0 ? 0 : r.nextFloat() * 400); }
            pass(() -> {
                for (int k = 0; k < 400; k++) {
                    Ship target = (Ship)ships.get(r.nextInt(ships.size()));
                    Vector2f from = new Vector2f((r.nextFloat() - .5f) * size, (r.nextFloat() - .5f) * size);
                    Vector2f to = k % 50 == 0 ? new Vector2f(from) : k % 3 == 0 ? new Vector2f(from.x + r.nextFloat(), from.y - r.nextFloat()) : target.getLocation();
                    if (k % 97 == 0) from.x = Float.NaN;
                    Set<Object> near = Collections.newSetFromMap(new IdentityHashMap<>());
                    List<Object> order = new ArrayList<>();
                    for (var i = Blockers.near(ships, target.getLocation(), from, to); i.hasNext(); ) { Object s = i.next(); near.add(s); order.add(s); }
                    check(order.equals(ships.stream().filter(near::contains).toList()), "order");
                    float reach = Distance.points(from, target.getLocation());
                    for (Object o : ships) {
                        Ship s = (Ship)o;
                        boolean visited = !(Distance.points(from, s.getLocation()) > reach + s.getCollisionRadius()) && Distance.line(from, to, s.getLocation()) < s.getCollisionRadius();
                        check(!visited || near.contains(s), "a ship in the line of fire was left out");
                    }
                    kept[0] += near.size();
                    total[0] += ships.size();
                }
            }, 1);
        }
        check(kept[0] < total[0] / 3, "kept " + kept[0] + " of " + total[0]);
        check(Blockers.near(ships, new Vector2f(), new Vector2f(), new Vector2f()).next() == ships.get(0), "outside a pass the game sees the whole list");
    }

    /** The game's functions have names that Java source cannot use. */
    private static final class Distance {
        private static final java.lang.invoke.MethodHandle POINTS, LINE;
        static {
            try {
                var look = java.lang.invoke.MethodHandles.lookup();
                Class<?> v = Vector2f.class;
                POINTS = look.findStatic(Class.forName("com.fs.starfarer.prototype.Utils"), "return", java.lang.invoke.MethodType.methodType(float.class, v, v));
                LINE = look.findStatic(Class.forName("com.fs.util.oOOO"), "super", java.lang.invoke.MethodType.methodType(float.class, v, v, v));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        static float points(Vector2f a, Vector2f b) { try { return (float)POINTS.invokeExact(a, b); } catch (Throwable t) { throw new AssertionError(t); } }
        static float line(Vector2f a, Vector2f b, Vector2f p) { try { return (float)LINE.invokeExact(a, b, p); } catch (Throwable t) { throw new AssertionError(t); } }
    }

    private static void alive() throws Exception {
        for (Field setting : com.fs.starfarer.settings.StarfarerSettings.class.getDeclaredFields()) {
            if (setting.getType() != org.json.JSONObject.class || !Modifier.isStatic(setting.getModifiers())) continue;
            setting.setAccessible(true);
            if (setting.get(null) == null) setting.set(null, new org.json.JSONObject() {
                @Override public boolean getBoolean(String key) { return false; }
                @Override public double getDouble(String key) { return 1; }
            });
        }
        Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Object unsafe = f.get(null);
        Method make = unsafe.getClass().getMethod("allocateInstance", Class.class);
        CombatEngine engine = (CombatEngine)make.invoke(unsafe, CombatEngine.class);
        List<List<Object>> lists = new ArrayList<>();
        for (Field field : CombatEngine.class.getDeclaredFields()) if (field.getType() == List.class && !Modifier.isStatic(field.getModifiers())) {
            field.setAccessible(true);
            List<Object> l = new ArrayList<>();
            field.set(engine, l);
            lists.add(l);
        }
        blockers(() -> (Ship)make.invoke(unsafe, Ship.class));
        Ship ship = (Ship)make.invoke(unsafe, Ship.class);
        Field hulk = Ship.class.getDeclaredField("isHulk"), removed = null;
        hulk.setAccessible(true);
        for (Class<?> c = Ship.class; c != Object.class; c = c.getSuperclass()) for (Field field : c.getDeclaredFields()) if (field.getType() == boolean.class && !Modifier.isStatic(field.getModifiers())) {
            field.setAccessible(true);
            field.setBoolean(ship, true);
            if (ship.wasRemoved()) removed = field;
            field.setBoolean(ship, false);
        }
        check(removed != null, "removal flag");
        check(!engine.isShipAlive(null), "no ship");
        int listed = 0;
        for (float hp : new float[]{-1, 0, 1, Float.NaN}) for (boolean dead : new boolean[]{false, true}) for (boolean gone : new boolean[]{false, true})
            for (int in = -1; in < lists.size(); in++) {
                hulk.setBoolean(ship, dead);
                removed.setBoolean(ship, gone);
                ship.setHitpoints(hp);
                if (in >= 0) lists.get(in).add(ship);
                boolean answer = engine.isShipAlive(ship), able = !dead && hp > 0;
                if (!able) check(!answer, "dead ship");
                else if (!gone) check(answer, "live ship");
                else if (in < 0) check(!answer, "removed ship");
                else if (answer) listed++;
                if (in >= 0) lists.get(in).clear();
            }
        check(listed == 2, "a removed ship counts while it is in either list, found " + listed);
    }

    /** Java leaves longer methods uncompiled. Runs the patcher on the class file and measures every method. */
    private static void attackSize(File agent) throws Exception {
        String name = "com/fs/starfarer/combat/ai/attack/AttackAIModule";
        byte[] original;
        try (var in = ClassLoader.getSystemResourceAsStream(name + ".class")) { original = in.readAllBytes(); }
        List<java.net.URL> urls = new ArrayList<>();
        for (String lib : new String[]{"asm-9.1.jar", "asm-tree-9.1.jar", "patcher.jar"}) urls.add(new File(agent.getParentFile(), "lib/" + lib).toURI().toURL());
        Map<String, Object> state = new java.util.concurrent.ConcurrentHashMap<>(Map.of("targets", Set.of(name), "apply", true));
        byte[] patched = Agent.transformer("Patcher", urls.toArray(new java.net.URL[0]), state).transform(null, name, null, null, original);
        check(patched != null, "attack AI patch: " + state.get("error"));
        check(longest(original) > 8000, "the game's own method is short enough now");
        check(longest(patched) <= 8000, "attack AI is too long to compile: " + longest(patched));
    }

    private static int longest(byte[] bytes) throws Exception {
        var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes));
        in.skipBytes(8);
        String[] text = new String[in.readUnsignedShort()];
        for (int i = 1; i < text.length; i++) switch (in.readUnsignedByte()) {
            case 1 -> text[i] = in.readUTF();
            case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
            case 5, 6 -> { in.skipBytes(8); i++; }
            case 15 -> in.skipBytes(3);
            default -> in.skipBytes(2);
        }
        in.skipBytes(6);
        in.skipBytes(2 * in.readUnsignedShort());
        int most = 0;
        for (int part = 0; part < 2; part++) for (int n = in.readUnsignedShort(); n > 0; n--) {
            in.skipBytes(6);
            for (int k = in.readUnsignedShort(); k > 0; k--) {
                boolean code = "Code".equals(text[in.readUnsignedShort()]);
                int size = in.readInt();
                if (code) { in.skipBytes(4); most = Math.max(most, in.readInt()); size -= 8; }
                in.skipNBytes(size);
            }
        }
        return most;
    }

    public static void main(String[] a) throws Exception {
        String jar = new File(a[0]).getAbsolutePath().replace('\\', '/');
        ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "jvmtiAgentLoad",
            new Object[]{new String[]{"\"" + jar + "=threads=6\""}}, new String[]{String[].class.getName()});
        check(AiPass.enabled, "status " + System.getProperty("xcore.status"));
        Local.game();
        AiPass.crowded = true;
        attackSize(new File(a[0]).getAbsoluteFile());
        outlines();
        stats();
        alive();
        System.out.println("OutlineTest passed");
    }
}
