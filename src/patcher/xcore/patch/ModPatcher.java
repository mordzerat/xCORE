package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static xcore.patch.CampaignPatcher.*;

/** Independent, version-checked hooks for installed mods. Never force a mod class to load. */
public final class ModPatcher implements ClassFileTransformer {
    static final String TRADE = "data/kaysaar/aotd/tot/scripts/trade/models/AoTDFactionTradeData",
        SITES = "exiledsector/charts/anomaly/sector/SectorSites",
        QUERIES = "exiledsector/skills/skilleffect/CombatQueries",
        SHARD = "assortment_of_things/backgrounds/neural/NeuralShardScript",
        MATH = "org/lazywizard/lazylib/MathUtils", ITER = "Ljava/util/Iterator;";
    private final Class<?> bridge;
    private final Class<?> trade;

    public ModPatcher(Map<String, Object> state) {
        bridge = (Class<?>)state.get("bridge");
        trade = (Class<?>)state.get("trade");
        state.put("targets", ModTargets.classes.keySet());
    }

    public byte[] transform(ClassLoader loader, String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
        if (loader == null || name == null || !ModTargets.classes.containsKey(name)) return null;
        String key = "xcore.mod." + name;
        try {
            Class<?> helper = TRADE.equals(name) ? trade : bridge;
            if (Class.forName(helper.getName(), false, loader) != helper
                    || !RangePatcher.matches(loader, name, ModTargets.classes.get(name))) {
                System.setProperty(key, "skipped (different class or loader)");
                return null;
            }
            ClassNode n = new ClassNode();
            new ClassReader(bytes).accept(n, 0);
            int count;
            if (TRADE.equals(name)) {
                check(RangePatcher.matches(loader, TRADE+"$MarketAmount", 0x1f8b70e8L)
                    && RangePatcher.matches(loader, TRADE+"$CommodityBucket", 0x6e5bec0bL)
                    && RangePatcher.matches(loader, TRADE.replace("AoTDFactionTradeData", "AoTDMarketData"), 0x7ba8671dL)
                    && RangePatcher.matches(loader, "data/kaysaar/aotd/tot/scripts/economy/AoTDWorkerManager", 0xf5f7e612L),
                    "trade dependencies");
                trade(n);
                count = 1;
            } else if (SHARD.equals(name)) {
                check(RangePatcher.matches(loader, SHARD+"$advance$$inlined$sortedBy$1", 0x853149beL)
                    && RangePatcher.matches(loader, MATH, 0x4ab92146L), "shard comparator");
                shard(n);
                count = 1;
            } else {
                if (SITES.equals(name)) check(RangePatcher.matches(loader, SITES+"$Obstacle", 0x3d6036d3L), "obstacles");
                count = loops(n, RangePatcher.matches(loader, MATH, 0x4ab92146L),
                    RangePatcher.matches(loader, QUERIES, 0x627ed913L), null);
            }
            if (count == 0) return null;
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            n.accept(writer);
            byte[] result = writer.toByteArray();
            System.setProperty(key, "on " + count);
            return result;
        } catch (Throwable t) {
            System.setProperty(key, "skipped (" + t + ")");
            return null;
        }
    }

    static void trade(ClassNode n) {
        MethodNode m = method(n, "allocateInternalTrade", "(Ljava/util/ArrayList;)V");
        var entries = calls(m, "java/util/LinkedHashMap", "entrySet", "()Ljava/util/Set;", 3).getLast();
        local(previous(entries), ALOAD, 1);
        var iter = (MethodInsnNode)next(entries);
        check(iter.name.equals("iterator"), "commodity iteration");
        var more = (MethodInsnNode)next(next(next(iter)));
        check(more.name.equals("hasNext"), "commodity condition");
        var exit = (JumpInsnNode)next(more);
        check(exit.getOpcode() == IFEQ && next(exit.label).getOpcode() == RETURN, "commodity exit");
        InsnList plan = new InsnList();
        plan.add(load(1));
        plan.add(hook("Trade", "allocate", "(" + MAP + ")Z"));
        plan.add(new JumpInsnNode(IFNE, exit.label));
        m.instructions.insertBefore(previous(entries), plan);
    }

    static void shard(ClassNode n) {
        MethodNode m = method(n, "advance", "(FLjava/util/List;)V");
        var sort = calls(m, "kotlin/collections/CollectionsKt", "sortedWith", null, 1).getFirst();
        check(next(sort) instanceof MethodInsnNode first && first.name.equals("firstOrNull"), "shard selection");
        var ctor = (MethodInsnNode)previous(previous(sort));
        check(ctor.owner.equals(SHARD+"$advance$$inlined$sortedBy$1") && ctor.name.equals("<init>"), "shard comparator");
        local(previous(ctor), ALOAD, 4);
        var create = previous(previous(previous(ctor)));
        check(create.getOpcode() == NEW, "shard allocation");
        InsnList filter = new InsnList();
        filter.add(load(4));
        filter.add(new FieldInsnNode(GETFIELD, "kotlin/jvm/internal/Ref$ObjectRef", "element", "Ljava/lang/Object;"));
        filter.add(hook("Mod", "nearest", "(Ljava/lang/Iterable;Ljava/lang/Object;)Ljava/lang/Iterable;"));
        m.instructions.insertBefore(create, filter);
    }

    private static String metric(MethodInsnNode c, boolean lazy, boolean queries) {
        if (c.getOpcode() != INVOKESTATIC) return null;
        boolean vec = c.desc.equals("("+VECTOR+VECTOR+")F");
        if (vec || c.desc.equals("("+TOKEN+TOKEN+")F")) {
            if (c.owner.equals(MISC) && c.name.equals("getDistance")) return "distance";
            if (c.owner.equals(MISC) && c.name.equals("getDistanceLY")) return "lightYears";
        }
        if (vec && (c.owner.equals(MISC) && c.name.equals("getDistanceSq")
                || queries && c.owner.equals(QUERIES) && c.name.equals("distanceSquared")
                || lazy && c.owner.equals(MATH) && c.name.equals("getDistanceSquared"))) return "squared";
        if (vec && lazy && c.owner.equals(MATH) && c.name.equals("getDistance")) return "length";
        if (c.owner.equals(SITES) && c.name.equals("distance") && c.desc.equals("("+TOKEN+VECTOR+")F")) return "clearance";
        return null;
    }

    // Recognize a forward iterator loop. Pass that same iterator to the numeric call, so nested
    // and reentrant searches never share positions or active indices. No thread-local game objects.
    static int loops(ClassNode n, boolean lazy, boolean queries, List<String> details) {
        int total = 0;
        for (MethodNode m : n.methods) {
            if (m.name.startsWith("<")) continue;
            if (n.name.equals("data/scripts/hullmods/UW_Minefield") && !m.name.equals("isAreaClear")) continue;
            InsnList code = m.instructions;
            for (AbstractInsnNode node : code.toArray()) {
                if (!(node instanceof MethodInsnNode iter) || !iter.name.equals("iterator")
                        || !iter.desc.equals("()"+ITER)
                        || !Set.of("java/util/List","java/util/ArrayList","java/lang/Iterable").contains(iter.owner)) continue;
                if (!(next(iter) instanceof VarInsnNode store) || store.getOpcode() != ASTORE
                        || !(next(store) instanceof VarInsnNode ref) || ref.getOpcode() != ALOAD || ref.var != store.var
                        || !(next(ref) instanceof MethodInsnNode more) || !more.name.equals("hasNext")
                        || !(next(more) instanceof JumpInsnNode exit) || exit.getOpcode() != IFEQ
                        || !(next(exit) instanceof VarInsnNode get) || get.getOpcode() != ALOAD || get.var != store.var
                        || !(next(get) instanceof MethodInsnNode item) || !item.name.equals("next")
                        || !(next(item) instanceof TypeInsnNode type) || type.getOpcode() != CHECKCAST) continue;
                String t = type.desc;
                if (!t.matches("com/fs/starfarer/api/(campaign/(SectorEntityToken|CampaignFleetAPI|PlanetAPI|StarSystemAPI|JumpPointAPI|econ/MarketAPI)|combat/(ShipAPI|CombatEntityAPI|MissileAPI|DamagingProjectileAPI|CombatAsteroidAPI))")
                        && !t.equals(SITES+"$Obstacle") && !t.equals("org/lwjgl/util/vector/Vector2f")) continue;
                int begin = code.indexOf(type), end = code.indexOf(exit.label);
                if (begin >= end) continue;
                Map<MethodInsnNode,String> edits = new LinkedHashMap<>();
                for (var p = type.getNext(); p != null && p != exit.label; p = p.getNext()) {
                    if (p instanceof VarInsnNode v && v.var == store.var && v.getOpcode() != ALOAD) { edits.clear(); break; }
                    if (p instanceof MethodInsnNode call) {
                        String kind = metric(call, lazy, queries);
                        if (kind != null) edits.put(call,kind);
                    }
                }
                if (edits.isEmpty()) continue;
                code.set(iter, hook("Mod", "iterator", "(Ljava/lang/Iterable;)"+ITER));
                for (var e : edits.entrySet()) {
                    MethodInsnNode call = e.getKey();
                    code.insertBefore(call, load(store.var));
                    code.set(call, hook("Mod", e.getValue(), call.desc.replace(")F",ITER+")F")));
                }
                if (details != null) details.add(m.name+" "+t.substring(t.lastIndexOf('/')+1)+" "+edits.values());
                total += edits.size();
            }
        }
        return total;
    }
}
