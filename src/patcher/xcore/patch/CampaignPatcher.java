package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** RC10 only. The agent runs the same checks on the loaded classes before enabling any of these edits. */
public final class CampaignPatcher implements ClassFileTransformer {
    static final String C = "com/fs/starfarer/campaign/", API = "com/fs/starfarer/api/campaign/",
        UTILS = "com/fs/starfarer/prototype/Utils", MISC = "com/fs/starfarer/api/util/Misc",
        FLEET = C + "fleet/CampaignFleet", BASE = C + "BaseLocation", ORBIT = C + "CircularOrbit",
        MEMORY = C + "rules/Memory", DATA = C + "econ/reach/CommodityMarketData",
        MARKET = C + "econ/Market", ECONOMY = C + "econ/Economy", STAT = "com/fs/starfarer/api/combat/MutableStatWithTempMods",
        STRATEGIC = C + "ai/StrategicModule", TACTICAL = C + "ai/TacticalModule",
        VARIANT = "com/fs/starfarer/loading/specs/HullVariantSpec",
        VECTOR = "Lorg/lwjgl/util/vector/Vector2f;", LIST = "Ljava/util/List;", MAP = "Ljava/util/LinkedHashMap;",
        TOKEN = "L" + API + "SectorEntityToken;", LOCATION = "L" + API + "LocationAPI;";
    static final String ENGINE = C + "CampaignEngine", INTEL = C + "comms/v2/IntelManager";
    static final String MAP_INPUT = "com/fs/starfarer/coreui/o" + "O".repeat(255) + "/super";
    static final Set<String> targets = Set.of(UTILS, MISC, FLEET, BASE, ORBIT, MEMORY, DATA, STRATEGIC, TACTICAL,
            ENGINE, INTEL, MAP_INPUT, MARKET, ECONOMY, STAT);
    final Set<String> done = ConcurrentHashMap.newKeySet();
    final Map<String, Object> state;
    volatile String radians;

    public CampaignPatcher(Map<String, Object> state) {
        this.state = state;
        state.put("targets", targets);
        state.put("done", done);
    }

    public byte[] transform(ClassLoader loader, String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
        if (c == null || name == null || !targets.contains(name) || loader != state.get("loader")) return null;
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            switch (name) {
                case UTILS -> {
                    MethodNode direction = method(node, "o00000", "(F)" + VECTOR);
                    FieldInsnNode factor = (FieldInsnNode)previous(op(direction, FMUL));
                    check(factor.getOpcode() == GETSTATIC && factor.owner.equals(UTILS) && factor.desc.equals("F")
                        && node.fields.stream().anyMatch(f -> f.name.equals(factor.name) && (f.access & ACC_PUBLIC) != 0),
                        "angle conversion");
                    radians = factor.name;
                    done.add(name);
                    return null;
                }
                case BASE -> location(method(node, "advance", null));
                case ORBIT -> orbit(node);
                case FLEET -> {
                    sensors(method(node, "updateCounts", "()V"));
                    hullMods(method(node, "advance", "(F)V"));
                }
                case MEMORY -> memory(method(node, "advance", "(F)V"));
                case STRATEGIC -> route(method(node, "findNearestSafeJumpPoint", null), 6, 3, 4);
                case TACTICAL -> {
                    route(method(node, "computeJumpPlanTo", null), 9, 6, 7);
                    support(method(node, "hasEnoughStuffAround", null));
                }
                case DATA -> economy(node);
                case MISC -> spatial(node);
                case MARKET -> stocks(method(node, "advance", "(F)V"));
                case ECONOMY -> turns(method(node, "advance", "(F)V"));
                case STAT -> modifiers(node);
                case ENGINE -> cursor(method(node, "findClosest", "(FFF)L" + C + "CampaignEntity;"), 11, 5, 0, 1, 1, false);
                case INTEL -> cursor(method(node, "findNearestCommRelayToReceive", "(" + TOKEN + ")" + TOKEN),
                        7, 2, 1, 4, 3, true);
                default -> {
                    check(name.equals(MAP_INPUT), "map input class");
                    cursor(method(node, "OO0000", "(FFF)" + TOKEN), 14, 5, 0, 2, 2, false);
                }
            }
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            byte[] out = writer.toByteArray();
            done.add(name);
            return state.containsKey("apply") ? out : null;
        } catch (Throwable t) {
            state.putIfAbsent("error", name + " " + t);
            return null;
        }
    }

    static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("unexpected RC10 code: " + reason);
    }

    static MethodNode method(ClassNode node, String name, String desc) {
        List<MethodNode> found = node.methods.stream().filter(m -> m.name.equals(name)
            && (desc == null || m.desc.equals(desc))).toList();
        check(found.size() == 1, name);
        return found.get(0);
    }

    static AbstractInsnNode op(MethodNode m, int opcode) {
        List<AbstractInsnNode> found = Arrays.stream(m.instructions.toArray()).filter(i -> i.getOpcode() == opcode).toList();
        check(found.size() == 1, m.name + " opcode " + opcode);
        return found.get(0);
    }

    static AbstractInsnNode previous(AbstractInsnNode i) {
        do { i = i.getPrevious(); } while (i.getOpcode() < 0);
        return i;
    }

    static AbstractInsnNode next(AbstractInsnNode i) {
        do { i = i.getNext(); } while (i.getOpcode() < 0);
        return i;
    }

    static List<MethodInsnNode> calls(MethodNode m, String owner, String name, String desc, int count) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (var i : m.instructions) if (i instanceof MethodInsnNode call && call.name.equals(name)
                && call.owner.equals(owner) && (desc == null || call.desc.equals(desc))) result.add(call);
        check(result.size() == count, m.name + "/" + name);
        return result;
    }

    static VarInsnNode load(int slot) { return new VarInsnNode(ALOAD, slot); }
    static void local(AbstractInsnNode i, int op, int slot) {
        check(i instanceof VarInsnNode v && v.getOpcode() == op && v.var == slot, "local " + slot);
    }

    static MethodInsnNode hook(String type, String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, "xcore/agent/" + (type.endsWith("Turns") ? type : type + "Work"), name, desc, false);
    }

    FieldInsnNode factor() {
        // The check pass discovers the actual field name, including launcher repairs, in Utils.
        check(radians != null || !state.containsKey("apply"), "missing radians field");
        return new FieldInsnNode(GETSTATIC, UTILS, radians == null ? "pending" : radians, "F");
    }

    void orbit(ClassNode node) {
        for (String name : List.of("advance", "computeCurrentLocation", "updateLocation")) {
            MethodNode m = method(node, name, null);
            var call = calls(m, UTILS, "o00000", "(F)" + VECTOR, 1).get(0);
            m.instructions.insertBefore(call, factor());
            m.instructions.set(call, hook("Orbit", "vector", "(FF)" + VECTOR));
        }
    }

    void location(MethodNode m) {
        var days = calls(m, C + "CampaignClock", "convertToDays", "(F)F", 1).get(0);
        local(next(days), FSTORE, 3);
        var copies = calls(m, "java/util/ArrayList", "<init>", "(Ljava/util/Collection;)V", 3);
        for (int i = 0; i < 2; i++) {
            var copy = copies.get(i);
            local(next(copy), ASTORE, i + 4);
            InsnList l = new InsnList();
            l.add(new InsnNode(DUP));
            l.add(new VarInsnNode(FLOAD, 3));
            l.add(factor());
            l.add(hook("Orbit", "prepare", "(" + LIST + "FF)V"));
            m.instructions.insert(copy, l);
        }
        var engaged = calls(m, FLEET, "canBeEngaged", "()Z", 5).get(1);
        local(previous(engaged), ALOAD, 11);
        JumpInsnNode branch = (JumpInsnNode)next(engaged);
        JumpInsnNode skip = (JumpInsnNode)next(branch);
        check(branch.getOpcode() == IFNE && skip.getOpcode() == GOTO && next(skip.label) instanceof IincInsnNode inc
            && inc.var == 10 && inc.incr == 1, "fleet pair end");
        var start = next(branch.label);
        local(start, ALOAD, 9);
        check(next(start) instanceof MethodInsnNode v && v.name.equals("getLocation"), "fleet geometry");
        // Both the first pass and each later one reach the size check, where the index can move ahead.
        var index = next(next(skip.label));
        local(index, ILOAD, 10);
        local(next(index), ALOAD, 7);
        check(next(next(index)) instanceof MethodInsnNode size && size.name.equals("size")
            && next(next(next(index))).getOpcode() == IF_ICMPLT, "fleet pair loop");
        InsnList ahead = new InsnList();
        ahead.add(load(7)); ahead.add(load(9)); ahead.add(new VarInsnNode(ILOAD, 10));
        ahead.add(hook("Fleet", "next", "(" + LIST + "L" + FLEET + ";I)I"));
        ahead.add(new VarInsnNode(ISTORE, 10));
        m.instructions.insertBefore(index, ahead);
    }

    /** Skip distant fleets before the tactical AI looks up their points, memory and visibility. */
    static void support(MethodNode m) {
        check(m.desc.equals("(" + TOKEN + "FZZZL" + API + "BattleAPI;)Z"), "support arguments");
        calls(m, FLEET, "getVisibilityLevelTo", null, 1);
        var distances = calls(m, MISC, "getDistance", "(" + VECTOR + VECTOR + ")F", 2);
        local(next(distances.get(0)), FSTORE, 17);
        local(next(distances.get(1)), FSTORE, 21);
        var range = calls(m, MISC, "getBattleJoinRange", "()F", 1).get(0);
        local(next(range), FSTORE, 8);
        AbstractInsnNode fleet = null;
        for (var i : m.instructions) if (i instanceof VarInsnNode v && v.getOpcode() == ASTORE && v.var == 18) {
            check(fleet == null, "support loop");
            fleet = i;
        }
        check(fleet != null && next(fleet).getOpcode() == ALOAD, "support fleet");
        var same = next(next(next(next(fleet))));
        check(same.getOpcode() == IF_ACMPNE && next(same) instanceof JumpInsnNode, "support own fleet");
        var skip = (JumpInsnNode)next(same);
        check(skip.getOpcode() == GOTO, "support next fleet");
        InsnList l = new InsnList();
        l.add(load(1)); l.add(load(18)); l.add(new VarInsnNode(FLOAD, 8)); l.add(new VarInsnNode(FLOAD, 17));
        l.add(hook("Fleet", "far", "(" + TOKEN + "L" + FLEET + ";FF)Z"));
        l.add(new JumpInsnNode(IFNE, skip.label));
        m.instructions.insert(fleet, l);
    }

    static void hullMods(MethodNode m) {
        calls(m, "com/fs/starfarer/api/combat/HullModEffect", "advanceInCampaign", null, 1);
        var mods = calls(m, VARIANT, "getAllMods", "()" + LIST, 1).get(0);
        check(next(mods) instanceof MethodInsnNode i && i.name.equals("iterator"), "hull mod loop");
        m.instructions.set(mods, hook("Hull", "mods", "(L" + VARIANT + ";)" + LIST));
    }

    static void sensors(MethodNode m) {
        var ranks = calls(m, UTILS, "o00000", "([FI)F", 2);
        for (int i = 0; i < 2; i++) {
            var rank = ranks.get(i);
            var sub = previous(rank);
            check(sub.getOpcode() == ISUB && previous(previous(sub)).getOpcode() == ARRAYLENGTH, "sensor cutoff");
            local(previous(sub), ILOAD, 7);
            var len = previous(previous(previous(sub)));
            local(len, ALOAD, 4);
            local(previous(len), ALOAD, 4 + i);
            if (i == 0) m.instructions.insertBefore(rank, load(5));
            m.instructions.set(rank, i == 0 ? hook("Fleet", "profile", "([FI[F)F") : hook("Fleet", "strength", "([FI)F"));
        }
    }

    static void route(MethodNode m, int point, int hyper, int via) {
        var star = calls(m, C + "JumpPoint", "isStarAnchor", "()Z", 1).get(0);
        local(previous(star), ALOAD, point);
        var branch = (JumpInsnNode)next(star);
        var skip = (JumpInsnNode)next(branch);
        check(branch.getOpcode() == IFEQ && skip.getOpcode() == GOTO, "jump exclusions");
        var condition = calls(m, C + "JumpPoint", "getDestinations", "()" + LIST, 1).get(0);
        local(previous(condition), ALOAD, point);
        boolean found = false;
        for (var i : m.instructions) if (i instanceof VarInsnNode v && v.getOpcode() == ILOAD && v.var == via
                && next(v).getOpcode() == IFEQ && next(next(v)) instanceof VarInsnNode h && h.var == hyper) found = true;
        check(found, "hyperspace destination");
        InsnList l = new InsnList();
        l.add(load(point)); l.add(load(1)); l.add(load(hyper)); l.add(new VarInsnNode(ILOAD, via));
        l.add(hook("Fleet", "unreachable", "(L" + C + "JumpPoint;" + LOCATION + LOCATION + "Z)Z"));
        l.add(new JumpInsnNode(IFNE, skip.label));
        m.instructions.insertBefore(next(branch.label), l);
    }

    static void memory(MethodNode m) {
        // Always let the first post-load restoration run, even on an empty memory.
        calls(m, MEMORY, "replaceIdsWithEntities", null, 1);
        LabelNode normal = new LabelNode();
        InsnList l = new InsnList();
        l.add(load(0)); l.add(new FieldInsnNode(GETFIELD, MEMORY, "restored", "Z"));
        l.add(new JumpInsnNode(IFEQ, normal));
        l.add(load(0)); l.add(new FieldInsnNode(GETFIELD, MEMORY, "expire", LIST));
        l.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "isEmpty", "()Z", true));
        l.add(new JumpInsnNode(IFEQ, normal));
        l.add(load(0)); l.add(new FieldInsnNode(GETFIELD, MEMORY, "require", MAP));
        l.add(new MethodInsnNode(INVOKEVIRTUAL, "java/util/LinkedHashMap", "isEmpty", "()Z", false));
        l.add(new JumpInsnNode(IFEQ, normal));
        l.add(new InsnNode(RETURN));
        l.add(normal); l.add(new FrameNode(F_SAME, 0, null, 0, null));
        m.instructions.insert(l);
    }

    static void fallback(InsnList l, LabelNode normal, String result) {
        l.add(normal);
        l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{result}));
        l.add(new InsnNode(POP));
    }

    static void economy(ClassNode node) {
        MethodNode m = method(node, "adjustMarketShare", "(" + LIST + ")V");
        calls(m, "java/util/Collections", "sort", "(" + LIST + "Ljava/util/Comparator;)V", 2);
        calls(m, API + "econ/MarketShareDataAPI", "setExportMarketShare", "(F)V", 2);
        calls(m, API + "econ/MarketShareDataAPI", "setMarketValueFraction", "(F)V", 2);
        LabelNode vanilla = new LabelNode();
        InsnList l = new InsnList();
        l.add(load(0)); l.add(load(1)); l.add(load(0));
        l.add(new FieldInsnNode(GETFIELD, DATA, "marketShareData", MAP));
        l.add(hook("Market", "adjust", "(L" + DATA + ";" + LIST + MAP + ")[" + LIST));
        l.add(new InsnNode(DUP)); l.add(new JumpInsnNode(IFNULL, vanilla));
        for (String field : List.of("sortedProducers", "sortedConsumers")) {
            check(node.fields.stream().anyMatch(f -> f.name.equals(field) && f.desc.equals(LIST)), field);
            l.add(new InsnNode(DUP)); l.add(new InsnNode(field.equals("sortedProducers") ? ICONST_0 : ICONST_1));
            l.add(new InsnNode(AALOAD)); l.add(load(0)); l.add(new InsnNode(SWAP));
            l.add(new FieldInsnNode(PUTFIELD, DATA, field, LIST));
        }
        l.add(new InsnNode(POP)); l.add(new InsnNode(RETURN));
        fallback(l, vanilla, "[" + LIST);
        m.instructions.insert(l);

        m = method(node, "getMarketSharePercentPerFaction", "()Ljava/util/Map;");
        calls(m, DATA, "getMarketSharePercent", null, 1);
        vanilla = new LabelNode();
        l = new InsnList();
        l.add(load(0)); l.add(load(0));
        l.add(new FieldInsnNode(GETFIELD, DATA, "marketShareData", MAP));
        l.add(hook("Market", "totals", "(L" + DATA + ";" + MAP + ")Ljava/util/Map;"));
        l.add(new InsnNode(DUP)); l.add(new JumpInsnNode(IFNULL, vanilla)); l.add(new InsnNode(ARETURN));
        fallback(l, vanilla, "java/util/Map");
        m.instructions.insert(l);

        // Return existing rows directly instead of putting them back into the same map.
        m = method(node, "getMarketShareData", "(L" + API + "econ/MarketAPI;)L" + C + "econ/reach/MarketShareData;");
        calls(m, "java/util/LinkedHashMap", "put", null, 1);
        JumpInsnNode found = (JumpInsnNode)op(m, IFNONNULL);
        local(previous(found), ALOAD, 2);
        var result = previous(op(m, ARETURN));
        local(result, ALOAD, 2);
        found.label = new LabelNode();
        m.instructions.insertBefore(result, found.label);
        m.instructions.insertBefore(result, new FrameNode(F_SAME, 0, null, 0, null));
    }

    /** Most commodities have nothing to update. The original loop body still handles the ones that do. */
    static void stocks(MethodNode m) {
        var days = calls(m, API + "CampaignClockAPI", "convertToDays", "(F)F", 1).get(0);
        local(next(days), FSTORE, 2);
        var list = calls(m, MARKET, "getCommodities", "()" + LIST, 1).get(0);
        var loop = next(list);
        check(loop instanceof MethodInsnNode i && i.name.equals("iterator") && i.owner.equals("java/util/List"), "commodity loop");
        local(next(loop), ASTORE, 5);
        calls(m, STAT, "advance", "(F)V", 5);
        calls(m, C + "econ/CommodityOnMarket", "reapplyEventMod", "()V", 1);
        m.instructions.insert(list, new VarInsnNode(FLOAD, 2));
        m.instructions.insert(list, load(0));
        m.instructions.set(loop, hook("Stock", "due", "(" + LIST + "L" + MARKET + ";F)Ljava/util/Iterator;"));
    }

    /** Distant markets take turns. The original loop still updates each market itself. */
    static void turns(MethodNode m) {
        var list = calls(m, ECONOMY, "getMarketsCopy", "()" + LIST, 1).get(0);
        var loop = next(list);
        check(loop instanceof MethodInsnNode i && i.name.equals("iterator") && i.owner.equals("java/util/List"), "market loop");
        local(next(loop), ASTORE, 3);
        var advance = calls(m, API + "econ/MarketAPI", "advance", "(F)V", 1).get(0);
        var amount = previous(advance);
        local(amount, FLOAD, 1);
        local(previous(amount), ALOAD, 2);
        m.instructions.set(amount, hook("MarketTurns", "amount", "()F"));
        m.instructions.insert(list, new VarInsnNode(FLOAD, 1));
        m.instructions.set(loop, hook("MarketTurns", "iterator", "(" + LIST + "F)Ljava/util/Iterator;"));
    }

    static void modifiers(ClassNode node) {
        int writes = 0;
        for (var m : node.methods) for (var i : m.instructions)
            if (i instanceof MethodInsnNode call && call.owner.startsWith("java/util/") && call.name.equals("put")) writes++;
        check(writes == 1, "temporary modifier writes");
        var m = method(node, "getMod", "(Ljava/lang/String;F)L" + STAT + "$TemporaryStatMod;");
        calls(m, "java/util/Map", "put", null, 1);
        m.instructions.insert(hook("Stock", "changed", "()V"));
    }

    static void spatial(ClassNode node) {
        for (String name : List.of("getNearbyStarSystems", "getNearbyStarSystem", "getNearestStarSystem",
                "getNearbyMarkets", "getNearbyFleets")) {
            boolean market = name.equals("getNearbyMarkets"), fleet = name.equals("getNearbyFleets");
            boolean nearest = name.equals("getNearestStarSystem");
            boolean single = nearest || name.equals("getNearbyStarSystem");
            MethodNode m = method(node, name, "(" + (market ? VECTOR : TOKEN) + (nearest ? "" : "F") + ")"
                + (single ? "L" + API + "StarSystemAPI;" : LIST));
            var source = calls(m, API + (market ? "econ/EconomyAPI" : fleet ? "LocationAPI" : "SectorAPI"),
                market ? "getMarketsCopy" : fleet ? "getFleets" : "getStarSystems", "()" + LIST, 1).get(0);
            calls(m, MISC, fleet ? "getDistance" : "getDistanceLY", "(" + VECTOR + VECTOR + ")F", 1);
            InsnList l = new InsnList();
            l.add(load(0));
            l.add(nearest ? new LdcInsnNode(Float.MAX_VALUE) : new VarInsnNode(FLOAD, 1));
            if (!market && !fleet) l.add(new InsnNode(single ? ICONST_1 : ICONST_0));
            l.add(hook("Spatial", market ? "markets" : fleet ? "fleets" : "systems",
                "(" + LIST + (market ? VECTOR : TOKEN) + (market || fleet ? "F" : "FZ") + ")" + LIST));
            m.instructions.insert(source, l);
        }
    }

    static void cursor(MethodNode m, int iterator, int center, int index, int loops, int checks, boolean reverse) {
        var loop = calls(m, "java/util/List", "iterator", "()Ljava/util/Iterator;", loops).get(index);
        local(next(loop), ASTORE, iterator);
        var distances = new ArrayList<MethodInsnNode>();
        for (var i : m.instructions) if (i instanceof MethodInsnNode call && call.owner.equals(UTILS)
                && call.desc.equals("(" + VECTOR + VECTOR + ")F")) distances.add(call);
        check(distances.size() == checks, m.name + " distances");
        var range = distances.get(index);
        if (reverse) local(previous(range), ALOAD, center);
        else local(previous(previous(previous(range))), ALOAD, center);
        m.instructions.insertBefore(loop, load(center));
        m.instructions.set(loop, hook("Cursor", "iterator", "(" + LIST + VECTOR + ")Ljava/util/Iterator;"));
        if (reverse) m.instructions.insertBefore(range, new InsnNode(SWAP));
        m.instructions.insertBefore(range, load(iterator));
        m.instructions.set(range, hook("Cursor", "distance", "(" + VECTOR + VECTOR + "Ljava/util/Iterator;)F"));
    }
}
