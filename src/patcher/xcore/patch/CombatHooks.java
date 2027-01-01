package xcore.patch;

import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static xcore.patch.Patcher.*;

final class CombatHooks {
    private static final String CACHE = "xcore/agent/CombatCache", REMOVE = "xcore/agent/RemovalIndex", STAGGER = "xcore/agent/Stagger";
    private static final String SHIP_API = "L" + API + "ShipAPI;";

    static void retry(ClassNode n) {
        for (MethodNode m : n.methods) if (m.desc.equals("(L" + C + "ai/D;)V")) {
            FieldInsnNode ship = null, interval = null;
            boolean empty = false;
            for (var i : m.instructions) {
                if (i instanceof MethodInsnNode c && c.owner.equals("java/util/List") && c.name.equals("isEmpty")) empty = true;
                if (i instanceof FieldInsnNode f && f.owner.equals(n.name)) {
                    if (f.getOpcode() == GETFIELD && f.desc.equals("L" + SHIP + ";")) ship = f;
                    if (empty && f.getOpcode() == PUTFIELD && f.desc.equals("F") && real(i).getOpcode() == FCONST_1) {
                        expect(interval == null, "ambiguous retry");
                        interval = f;
                    }
                }
            }
            if (ship == null || interval == null) continue;
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, n.name, ship.name, ship.desc));
            l.add(new MethodInsnNode(INVOKESTATIC, CACHE, "retry", "(F" + SHIP_API + ")F", false));
            m.instructions.insertBefore(interval, l);
            return;
        }
        fail("fighter retry");
    }

    /** In its evaluation state the module calls super(D) and then tidies up. Leave it in that state until its turn. */
    static void evaluation(ClassNode n) {
        JumpInsnNode guard = null;
        LabelNode skip = null;
        for (MethodNode m : n.methods) if (m.desc.equals("(FL" + C + "ai/D;Lorg/lwjgl/util/vector/Vector2f;)V"))
            for (var i : m.instructions) {
                if (!(i instanceof MethodInsnNode c) || !c.owner.equals(n.name) || !c.desc.equals("(L" + C + "ai/D;)V")) continue;
                // if (state == EVALUATE) { evaluate(threats); update(); } else ...
                if (!(real(real(real(c))) instanceof JumpInsnNode j) || j.getOpcode() != IF_ACMPNE) continue;
                var end = c.getNext();
                while (end != null && !(end instanceof JumpInsnNode)) end = end.getNext();
                expect(guard == null && end instanceof JumpInsnNode g && g.getOpcode() == GOTO, "attack evaluation");
                guard = j;
                skip = ((JumpInsnNode)end).label;
                InsnList l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new MethodInsnNode(INVOKESTATIC, STAGGER, "defer", "(Ljava/lang/Object;)Z", false));
                l.add(new JumpInsnNode(IFNE, skip));
                m.instructions.insert(j, l);
            }
        expect(guard != null, "attack evaluation");
    }

    /** These two modules repeat their evaluation when an interval runs out. */
    static void timer(ClassNode n, String desc) {
        String type = "com/fs/starfarer/util/IntervalTracker";
        int k = 0;
        for (MethodNode m : n.methods) if (m.desc.equals(desc)) for (var i : m.instructions.toArray())
            if (i instanceof MethodInsnNode c && c.owner.equals(type) && c.name.equals("advance") && c.desc.equals("(F)V")) {
                m.instructions.set(i, new MethodInsnNode(INVOKESTATIC, STAGGER, "tick", "(L" + type + ";F)V", false));
                k++;
            }
        expect(k == 1, "evaluation timer");
    }

    private static final String OUTLINES = "xcore/agent/Outlines", VECTOR = "Lorg/lwjgl/util/vector/Vector2f;";

    /** Calls a static check with the method's own arguments and returns early if it says so. */
    private static InsnList leaveIf(String check) {
        InsnList l = outlineCall(check, "Z");
        LabelNode go = new LabelNode();
        l.add(new JumpInsnNode(IFEQ, go));
        l.add(new InsnNode(RETURN));
        l.add(go);
        l.add(new FrameNode(F_SAME, 0, null, 0, null));
        return l;
    }

    private static InsnList outlineCall(String name, String result) {
        InsnList l = new InsnList();
        l.add(new VarInsnNode(ALOAD, 0));
        l.add(new VarInsnNode(FLOAD, 1));
        l.add(new VarInsnNode(ALOAD, 2));
        l.add(new MethodInsnNode(INVOKESTATIC, OUTLINES, name, "(Ljava/lang/Object;F" + VECTOR + ")" + result, false));
        return l;
    }

    /** Turning an outline: check, take its monitor, check again, run the game's own code, publish. */
    static void outline(ClassNode n, Patcher p) {
        for (MethodNode m : n.methods) if (m.name.equals("rotateAndTranslate") && m.desc.equals("(F" + VECTOR + ")V")) {
            for (var i : m.instructions) expect(!(i instanceof VarInsnNode v) || v.var > 2 || v.getOpcode() < ISTORE, "outline arguments");
            for (var i : m.instructions.toArray()) if (i.getOpcode() == RETURN) m.instructions.insertBefore(i, outlineCall("done", "V"));
            m.instructions.insert(leaveIf("begin"));
            expect(p.guard(n, x -> x == m, true) == 1, "outline");
            m.instructions.insert(leaveIf("ready"));
            return;
        }
        fail("outline");
    }

    /**
     * Both lookups add a missing entry to a plain HashMap, and several AI threads can ask for the same ship.
     * An entry that exists needs no lock. Adding one does, and so does looking again in case the map was growing.
     */
    static void dynamic(ClassNode n, Patcher p) {
        int k = 0;
        for (MethodNode m : n.methods) {
            boolean stat = m.name.equals("getStat") && m.desc.equals("(Ljava/lang/String;)L" + STAT + ";");
            if (!stat && !(m.name.equals("getMod") && m.desc.equals("(Ljava/lang/String;)L" + BONUS + ";"))) continue;
            String type = stat ? STAT : BONUS;
            FieldInsnNode map = null;
            for (var i : m.instructions) if (i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD && f.desc.equals("Ljava/util/Map;")) {
                expect(map == null || map.name.equals(f.name), "dynamic stats");
                map = f;
            }
            expect(map != null && map.owner.equals(n.name), "dynamic stats");
            expect(p.guard(n, x -> x == m, true) == 1, "dynamic stats");
            LabelNode miss = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, n.name, map.name, map.desc));
            l.add(new VarInsnNode(ALOAD, 1));
            l.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", true));
            l.add(new TypeInsnNode(CHECKCAST, type));
            l.add(new InsnNode(DUP));
            l.add(new JumpInsnNode(IFNULL, miss));
            l.add(new InsnNode(ARETURN));
            l.add(miss);
            l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{type}));
            l.add(new InsnNode(POP));
            m.instructions.insert(l);
            k++;
        }
        expect(k == 2, "dynamic stats");
        expect(p.guard(n, m -> m.name.equals("removeUmodified") && m.desc.equals("()V"), true) == 1, "dynamic stats");
    }

    /** The line-of-fire check walks its own list of large ships. It gets an iterator over the ones near the line instead. */
    static void blockers(ClassNode n) {
        String thing = "L" + C + "E/OoOO;";
        int k = 0;
        for (MethodNode m : n.methods) if (m.desc.equals("(L" + SHIP + ";" + thing + VECTOR + VECTOR + "Z)Z"))
            for (var i : m.instructions.toArray()) {
                // The list itself is scratch data, which the patcher has already turned into a call and a cast.
                if (!(i instanceof MethodInsnNode c) || !c.owner.equals("java/util/List") || !c.name.equals("iterator") || real(c).getOpcode() != CHECKCAST) continue;
                InsnList l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 1));
                l.add(new MethodInsnNode(INVOKEINTERFACE, C + "E/OoOO", "getLocation", "()" + VECTOR, true));
                l.add(new VarInsnNode(ALOAD, 2));
                l.add(new VarInsnNode(ALOAD, 3));
                l.add(new MethodInsnNode(INVOKESTATIC, "xcore/agent/Blockers", "near", "(Ljava/util/List;" + VECTOR + VECTOR + VECTOR + ")Ljava/util/Iterator;", false));
                m.instructions.insert(c, l);
                m.instructions.remove(c);
                k++;
            }
        expect(k == 1, "line of fire, found " + k);
    }

    /** Runs before the engine's list lock. The original decides whenever a ship was removed before. */
    static void alive(ClassNode n) {
        for (MethodNode m : n.methods) if (m.name.equals("isShipAlive") && m.desc.equals("(" + SHIP_API + ")Z")) {
            // Exactly two lists, and the second answers "alive" both when the ship is in it and when it is not.
            int lists = 0, removed = 0;
            for (var i : m.instructions) if (i instanceof MethodInsnNode c) {
                if (c.name.equals("contains")) lists++;
                if (c.name.equals("wasRemoved")) removed++;
            }
            expect(lists == 3 && removed == 1, "ship alive");
            LabelNode ask = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 1));
            l.add(new MethodInsnNode(INVOKESTATIC, CACHE, "alive", "(" + SHIP_API + ")I", false));
            l.add(new InsnNode(DUP));
            l.add(new JumpInsnNode(IFLT, ask));
            l.add(new InsnNode(IRETURN));
            l.add(ask);
            l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{INTEGER}));
            l.add(new InsnNode(POP));
            m.instructions.insert(l);
            return;
        }
        fail("ship alive");
    }

    static void members(ClassNode n) {
        String type = n.name + "$O0";
        String key = "Ljava/util/Set;" + SHIP_API;
        for (MethodNode m : n.methods) if (m.desc.equals("(L" + SHIP + ";Ljava/util/Set;)L" + type + ";")) {
            for (var i : m.instructions.toArray()) if (i.getOpcode() == ARETURN) {
                InsnList l = new InsnList();
                l.add(new InsnNode(DUP));
                l.add(new VarInsnNode(ALOAD, 2));
                l.add(new VarInsnNode(ALOAD, 1));
                l.add(new MethodInsnNode(INVOKESTATIC, CACHE, "remember", "(Ljava/lang/Object;" + key + ")V", false));
                m.instructions.insertBefore(i, l);
            }
            InsnList l = new InsnList();
            LabelNode miss = new LabelNode();
            l.add(new VarInsnNode(ALOAD, 2));
            l.add(new VarInsnNode(ALOAD, 1));
            l.add(new MethodInsnNode(INVOKESTATIC, CACHE, "find", "(" + key + ")L" + CACHE + "$Member;", false));
            l.add(new InsnNode(DUP));
            l.add(new JumpInsnNode(IFNULL, miss));
            l.add(new MethodInsnNode(INVOKEVIRTUAL, CACHE + "$Member", "value", "()Ljava/lang/Object;", false));
            l.add(new TypeInsnNode(CHECKCAST, type));
            l.add(new InsnNode(ARETURN));
            l.add(miss);
            l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{CACHE + "$Member"}));
            l.add(new InsnNode(POP));
            m.instructions.insert(l);
            return;
        }
        fail("deployment lookup");
    }

    static void nearby(ClassNode n) {
        String grid = C + "E/G";
        for (MethodNode m : n.methods) if (m.name.equals("<init>") && m.desc.equals("(L" + grid + ";IIII)V")) {
            AbstractInsnNode start = null, stop = null;
            FieldInsnNode cells = null, result = null;
            Map<String,FieldInsnNode> dims = new LinkedHashMap<>();
            int calls = 0;
            for (var i : m.instructions) {
                if (i instanceof TypeInsnNode t && t.getOpcode() == NEW && t.desc.equals("java/util/LinkedHashSet")) start = i;
                if (i instanceof FieldInsnNode f && f.owner.equals(grid)) {
                    if (f.desc.equals("I")) dims.put(f.name, f);
                    if (f.desc.equals("[[Ljava/util/List;")) cells = f;
                }
                if (i instanceof FieldInsnNode f && f.owner.equals(n.name) && f.getOpcode() == PUTFIELD && f.desc.equals("Ljava/util/Set;")) result = f;
                if (i instanceof MethodInsnNode c && c.owner.equals("java/util/Set")) {
                    if (c.name.equals("addAll")) calls++;
                    if (c.name.equals("iterator")) stop = real(real(real(c)));
                }
            }
            expect(start != null && stop != null && cells != null && dims.size() == 2 && result != null &&
                    calls == 1 && stop.getOpcode() == ALOAD && m.tryCatchBlocks.isEmpty(), "nearby lookup");
            // Keep the engine's outer instance, result field and iterator initialization.
            InsnList l = new InsnList();
            for (FieldInsnNode f : List.of(cells, dims.values().iterator().next(), new ArrayList<>(dims.values()).get(1))) {
                l.add(new VarInsnNode(ALOAD, 1));
                l.add(new FieldInsnNode(GETFIELD, grid, f.name, f.desc));
            }
            for (int i = 2; i <= 5; i++) l.add(new VarInsnNode(ILOAD, i));
            l.add(new MethodInsnNode(INVOKESTATIC, CACHE, "nearby", "([[Ljava/util/List;IIIIII)Ljava/util/Set;", false));
            l.add(new FieldInsnNode(PUTFIELD, n.name, result.name, result.desc));
            m.instructions.insertBefore(start, l);
            for (var i = start; i != stop; ) {
                var next = i.getNext();
                m.instructions.remove(i);
                i = next;
            }
            m.localVariables = null;
            return;
        }
        fail("grid constructor");
    }

    static void repository(ClassNode n) {
        for (MethodNode m : n.methods) if (m.name.equals("remove")) for (var i : m.instructions)
            if (i instanceof MethodInsnNode c && c.owner.equals("java/util/List") && c.name.equals("remove") && c.desc.equals("(Ljava/lang/Object;)Z")) {
                m.instructions.set(i, new MethodInsnNode(INVOKESTATIC, REMOVE, "remove", "(Ljava/util/List;Ljava/lang/Object;)Z", false));
                return;
            }
        fail("repository removal");
    }

    static void removals(ClassNode n) {
        for (MethodNode m : n.methods) if (m.name.equals("executeRemoves") && m.desc.equals("()V")) {
            LabelNode start = new LabelNode(), end = new LabelNode(), handler = new LabelNode();
            m.instructions.insert(start);
            m.instructions.insert(new MethodInsnNode(INVOKESTATIC, REMOVE, "begin", "()V", false));
            for (var i : m.instructions.toArray()) if (i.getOpcode() == RETURN)
                m.instructions.insertBefore(i, new MethodInsnNode(INVOKESTATIC, REMOVE, "end", "()V", false));
            m.instructions.add(end);
            m.instructions.add(handler);
            m.instructions.add(new FrameNode(F_FULL, 1, new Object[]{n.name}, 1, new Object[]{"java/lang/Throwable"}));
            m.instructions.add(new MethodInsnNode(INVOKESTATIC, REMOVE, "end", "()V", false));
            m.instructions.add(new InsnNode(ATHROW));
            m.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
            return;
        }
        fail("removal queue");
    }
}
