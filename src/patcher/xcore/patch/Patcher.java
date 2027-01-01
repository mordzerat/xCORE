package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Changes method bodies only, because the game has already loaded these classes. */
public class Patcher implements ClassFileTransformer {
    static final String C = "com/fs/starfarer/combat/", API = "com/fs/starfarer/api/combat/", H = "xcore/agent/AiPass";
    static final String ENGINE = C + "CombatEngine", AI = C + "ai/AI", SCRATCH = C + "ai/N", TASKS = C + "tasks/CombatTaskManager",
        STAT = API + "MutableStat", BONUS = API + "StatBonus", REPO = "com/fs/util/container/repo/ObjectRepository", FLAGS = API + "ShipwideAIFlags",
        MEMBER = "com/fs/starfarer/campaign/fleet/FleetMember", VARIANT = "com/fs/starfarer/loading/specs/HullVariantSpec",
        AIM = C + "ai/O00O", NEARBY = C + "E/G$o", SHIP = C + "entities/Ship", BASIC = C + "ai/BasicShipAI", FIGHTER = C + "ai/FighterAI",
        APPROACH = C + "ai/movement/maneuvers/C", LISTENERS = API + "listeners/CombatListenerUtil", MOTES = "com/fs/starfarer/api/impl/combat/MoteControlScript",
        TIMEOUTS = "com/fs/starfarer/api/util/TimeoutTrackerMap", SWARM = "com/fs/starfarer/api/impl/combat/threat/ConstructionSwarmSystemScript",
        ATTACK = C + "ai/attack/AttackAIModule", OUTLINE = C + "E/String", DYNAMIC = "com/fs/starfarer/util/DynamicStats", SEQUENCE = C + "ai/movement/maneuvers/oooO", MANEUVER = C + "ai/movement/maneuvers/N";
    /** Scratch field owner, name and type to slot. The ship list must be slot 0, which AiPass clears every pass. */
    final Map<String, Integer> slots = new HashMap<>();
    final Set<String> patched = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Set<?> targets;
    final Map<String, Object> shared;

    public Patcher(Map<String, Object> shared) {
        this.shared = shared;
        targets = (Set<?>) shared.get("targets");
        shared.put("slots", slots);
        shared.put("patched", patched);
    }

    // A field reference needs its owner's exact UTF-8 constant. Ignore unrelated classes before asking ASM to parse them.
    static final byte[] AI_OWNER = SCRATCH.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    static final byte[] MANEUVER_OWNER = APPROACH.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    static boolean references(byte[] b, byte[] owner) {
        for (int i = 3; i <= b.length - owner.length; i++)
            if (b[i - 1] == owner.length && b[i - 2] == 0 && b[i - 3] == 1 &&
                    Arrays.equals(b, i, i + owner.length, owner, 0, owner.length)) return true;
        return false;
    }

    @Override public byte[] transform(ClassLoader l, String name, Class<?> c, ProtectionDomain d, byte[] b) {
        if (name == null || l != shared.get("loader") || shared.containsKey("rollback")) return null;
        if (!targets.contains(name) && (!name.startsWith(C) || !references(b, AI_OWNER) && !references(b, MANEUVER_OWNER))) return null;
        try {
            ClassNode n = new ClassNode();
            new ClassReader(b).accept(n, 0);
            boolean changed = scratch(n), target = true;
            switch (name) {
                case ENGINE -> {
                    pass(n);
                    CombatHooks.removals(n);
                    expect(locked(n, m -> Set.of("addObject", "removeObject", "isShipAlive").contains(m.name)) == 3, "engine lists");
                    CombatHooks.alive(n);
                    customData(n);
                    end(n);
                }
                case TASKS -> expect(locked(n, m -> (m.access & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC) > 10, "fleet orders");
                case SCRATCH -> {
                    CombatHooks.blockers(n);
                    expect(locked(n, m -> m.desc.equals("(L" + C + "entities/Ship;)L" + FLAGS + ";")) == 1, "AI flag lookup");
                }
                // Lists are created on first use.
                case REPO -> {
                    CombatHooks.repository(n);
                    expect(guard(n, m -> m.name.equals("getList") && m.desc.equals("(Ljava/lang/Class;)Ljava/util/List;"), true) == 1, "object lists");
                }
                case C + "CombatFleetManager" -> CombatHooks.members(n);
                case ATTACK -> { CombatHooks.retry(n); CombatHooks.evaluation(n); }
                case C + "ai/D" -> CombatHooks.timer(n, "(F)L" + C + "ai/D$o;");
                case C + "ai/Object" -> CombatHooks.timer(n, "(FL" + C + "ai/D;Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Z)V");
                case AIM -> aim(n);
                case APPROACH -> expect(changed, "maneuver scratch data");
                case LISTENERS -> listeners(n);
                case MOTES -> motes(n);
                case TIMEOUTS -> expect(guard(n, m -> (m.access & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC, true) == 9, "timed custom data");
                // The first caller sets the initialized flag before it finishes building the shared list.
                case SWARM -> expect(locked(n, m -> m.name.equals("init") && m.desc.equals("()V") && (m.access & ACC_STATIC) != 0) == 1, "swarm list");
                case NEARBY -> CombatHooks.nearby(n);
                case SHIP -> ship(n);
                case OUTLINE -> CombatHooks.outline(n, this);
                case DYNAMIC -> CombatHooks.dynamic(n, this);
                case BASIC, FIGHTER -> expect(view(n, "getCurrentManeuver", MANEUVER, "maneuver") == 1, "current maneuver");
                case SEQUENCE -> sequence(n);
                case MEMBER -> strength(n);
                case VARIANT -> expect(locked(n, m -> m.name.equals("updateStatsForOpCosts") && m.desc.equals("()V")) == 1, "variant costs");
                case STAT, BONUS -> stat(n);
                case FLAGS -> flags(n);
                default -> target = false;
            }
            if (!changed && !target) return null;
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            if (name.equals(ATTACK)) shorten(n, w);
            n.accept(w);
            byte[] out = w.toByteArray();
            patched.add(name);
            return shared.containsKey("apply") && !shared.containsKey("rollback") ? out : null;
        } catch (Throwable t) {
            shared.putIfAbsent("error", name.substring(name.lastIndexOf('/') + 1) + ": " + t.getMessage());
            return null;
        }
    }

    /**
     * Java never compiles a method above 8,000 bytes unless -XX:-DontCompileHugeMethods is set. The attack AI's target evaluation
     * has 8,146. Constants among the first 255 need two bytes instead of three, so give those places to the long method.
     * One call for weapon.getDamage().getDamage() saves five bytes each time. Together they bring it below the limit.
     */
    static void shorten(ClassNode n, ClassWriter w) {
        MethodNode longest = null;
        for (MethodNode m : n.methods) if (longest == null || m.instructions.size() > longest.instructions.size()) longest = m;
        for (AbstractInsnNode i : longest.instructions)
            if (i instanceof LdcInsnNode l && !(l.cst instanceof Long) && !(l.cst instanceof Double)) w.newConst(l.cst);
        String weapon = C + "systems/Q", damage = C + "E/F";
        for (AbstractInsnNode i : longest.instructions.toArray())
            if (i instanceof MethodInsnNode a && a.owner.equals(weapon) && a.name.equals("getDamage") && a.desc.equals("()L" + damage + ";") &&
                    a.getNext() instanceof MethodInsnNode b && b.owner.equals(damage) && b.name.equals("getDamage") && b.desc.equals("()F")) {
                longest.instructions.remove(a);
                longest.instructions.set(b, new MethodInsnNode(INVOKESTATIC, "xcore/agent/CombatCache", "damage", "(L" + weapon + ";)F", false));
            }
    }

    static boolean fail(String what) { throw new IllegalStateException("unexpected code: " + what); }
    static void expect(boolean ok, String what) { if (!ok) fail(what); }
    static MethodInsnNode hook(String n, String desc) { return new MethodInsnNode(INVOKESTATIC, H, n, desc, false); }

    void pass(ClassNode n) {
        if (Boolean.getBoolean("xcore.bench")) for (MethodNode m : n.methods) if (m.name.equals("advanceInner")) {
            for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == RETURN) m.instructions.insertBefore(i, hook("stepEnd", "()V"));
            m.instructions.insert(hook("stepBegin", "()V"));
        }
        for (MethodNode m : n.methods) {
            if (!m.name.equals("advanceInner")) continue;
            boolean in = false, done = false;
            int entity = -1;
            for (AbstractInsnNode i : m.instructions.toArray()) {
                if (i instanceof LdcInsnNode s && "Advancing entity AI".equals(s.cst)) in = true;
                if (!in || !(i instanceof MethodInsnNode c)) continue;
                if (!done && c.name.equals("getAI") && c.getPrevious() instanceof VarInsnNode v) entity = v.var;
                if (!done && c.owner.equals(AI) && c.name.equals("advance")) {
                    if (entity < 0) fail("AI owner");
                    m.instructions.insertBefore(c, new VarInsnNode(ALOAD, entity));
                    m.instructions.set(c, hook("ai", "(L" + AI + ";FLjava/lang/Object;)V"));
                    done = true;
                } else if (done && c.owner.equals("com/fs/profiler/Profiler")) {
                    m.instructions.insertBefore(c, hook("endPass", "()V"));
                    return;
                }
            }
        }
        fail("AI pass");
    }

    /** Preserve the engine's map semantics, including nulls, and synchronize each individual operation. */
    void customData(ClassNode n) {
        String field = null;
        for (MethodNode m : n.methods) if (m.name.equals("getCustomData") && m.desc.equals("()Ljava/util/Map;"))
            for (AbstractInsnNode i : m.instructions) if (i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD &&
                    f.owner.equals(ENGINE) && f.desc.equals("Ljava/util/Map;")) field = f.name;
        int k = 0;
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions.toArray())
            if (i instanceof FieldInsnNode f && f.getOpcode() == PUTFIELD && f.owner.equals(ENGINE) && f.name.equals(field) && f.desc.equals("Ljava/util/Map;")) {
                expect(real(f) instanceof MethodInsnNode init && init.owner.equals("java/util/HashMap") && init.name.equals("<init>"), "custom data map");
                m.instructions.insertBefore(f, new MethodInsnNode(INVOKESTATIC, "java/util/Collections", "synchronizedMap", "(Ljava/util/Map;)Ljava/util/Map;", false));
                k++;
            }
        expect(k == 2, "custom data initialization and reset");
    }

    /** Two callers can miss the same key. Return the winner of putIfAbsent without locking around ship or script code. */
    void motes(ClassNode n) {
        String data = MOTES + "$SharedMoteAIData";
        String twoObjects = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";
        int k = 0;
        for (MethodNode m : n.methods) if (m.name.equals("getSharedData") && m.desc.equals("(L" + API + "ShipAPI;)L" + data + ";"))
            for (AbstractInsnNode i : m.instructions.toArray()) {
                if (!(i instanceof MethodInsnNode call) || !call.owner.equals("java/util/Map") ||
                        !call.name.equals("put") || !call.desc.equals(twoObjects)) continue;
                AbstractInsnNode pop = call.getNext();
                if (!(real(call) instanceof VarInsnNode value) || value.getOpcode() != ALOAD || pop.getOpcode() != POP) fail("mote data assignment");
                int local = ((VarInsnNode)real(call)).var;
                call.name = "putIfAbsent";
                InsnList useWinner = new InsnList();
                useWinner.add(new VarInsnNode(ALOAD, local));
                useWinner.add(new MethodInsnNode(INVOKESTATIC, "java/util/Objects", "requireNonNullElse", twoObjects, false));
                useWinner.add(new TypeInsnNode(CHECKCAST, data));
                useWinner.add(new VarInsnNode(ASTORE, local));
                m.instructions.insert(call, useWinner);
                m.instructions.remove(pop);
                k++;
            }
        expect(k == 1, "shared mote data");
    }

    /** Global.setCombatEngine(null) ends the battle. */
    void end(ClassNode n) {
        int k = 0;
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions.toArray())
            if (i instanceof MethodInsnNode c && c.owner.equals("com/fs/starfarer/api/Global") && c.name.equals("setCombatEngine") &&
                    c.desc.equals("(L" + API + "CombatEngineAPI;)V") && real(c).getOpcode() == ACONST_NULL) {
                m.instructions.insert(c, hook("battleOver", "()V"));
                k++;
            }
        expect(k == 1, "end of battle");
    }

    /** A null snapshot leaves the original listener calls intact. */
    void listeners(ClassNode n) {
        List<String> kinds = List.of("getWeaponRangePercentMod", "getWeaponRangeMultMod", "getWeaponRangeFlatMod",
            "getWeaponBaseRangePercentMod", "getWeaponBaseRangeMultMod", "getWeaponBaseRangeFlatMod");
        String args = "(L" + API + "ShipAPI;L" + API + "WeaponAPI;";
        int k = 0;
        for (MethodNode m : n.methods) {
            int kind = kinds.indexOf(m.name);
            if (kind < 0 || (m.access & ACC_STATIC) == 0 || !m.desc.equals(args + ")F")) continue;
            LabelNode ask = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new VarInsnNode(ALOAD, 1));
            l.add(new InsnNode(ICONST_0 + kind));
            l.add(new MethodInsnNode(INVOKESTATIC, "xcore/agent/Ranges", "get", args + "I)[F", false));
            l.add(new InsnNode(DUP));
            l.add(new JumpInsnNode(IFNULL, ask));
            l.add(new InsnNode(ICONST_0 + kind));
            l.add(new InsnNode(FALOAD));
            l.add(new InsnNode(FRETURN));
            l.add(ask);
            l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{"[F"}));
            l.add(new InsnNode(POP));
            m.instructions.insert(l);
            k++;
        }
        expect(k == kinds.size(), "weapon range listeners");
    }

    synchronized int slot(FieldInsnNode f) {
        String key = f.owner + "." + f.name + f.desc;
        Integer s = slots.get(key);
        if (s == null) {
            s = (int) slots.keySet().stream().filter(k -> k.endsWith(f.desc)).count();
            if (s >= 8 || f.desc.startsWith("L") && s > 0) fail("AI scratch data");
            slots.put(key, s);
        }
        return s;
    }

    boolean scratch(ClassNode n) {
        boolean changed = false;
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions.toArray()) {
            if (!(i instanceof FieldInsnNode f) || !f.owner.equals(SCRATCH) && !f.owner.equals(APPROACH) || f.getOpcode() != GETSTATIC && f.getOpcode() != PUTSTATIC) continue;
            if (!Set.of("F", "Z", "Ljava/util/List;").contains(f.desc)) continue;
            boolean get = f.getOpcode() == GETSTATIC, list = f.desc.startsWith("L");
            String t = list ? "O" : f.desc, d = list ? "Ljava/lang/Object;" : f.desc;
            String call = get ? "get" : "set";
            InsnList l = new InsnList();
            l.add(new LdcInsnNode(slot(f)));
            l.add(hook(call + t, get ? "(I)" + d : "(" + d + "I)V"));
            if (get && list) l.add(new TypeInsnNode(CHECKCAST, "java/util/List"));
            m.instructions.insertBefore(f, l);
            m.instructions.remove(f);
            changed = true;
        }
        return changed;
    }

    int locked(ClassNode n, java.util.function.Predicate<MethodNode> pick) { return guard(n, pick, false); }

    /** Holds the shared lock, or the object's own monitor, for the whole of each chosen method. */
    int guard(ClassNode n, java.util.function.Predicate<MethodNode> pick, boolean monitor) {
        int k = 0;
        for (MethodNode m : n.methods) {
            if (m.name.startsWith("<") || (m.access & (ACC_ABSTRACT | ACC_NATIVE)) != 0 || !pick.test(m)) continue;
            LabelNode from = new LabelNode(), to = new LabelNode(), handler = new LabelNode();
            for (AbstractInsnNode i : m.instructions.toArray())
                if (i.getOpcode() >= IRETURN && i.getOpcode() <= RETURN) m.instructions.insertBefore(i, edge(monitor, false));
            InsnList l = edge(monitor, true);
            l.add(from);
            m.instructions.insert(l);
            m.instructions.add(to);
            m.instructions.add(handler);
            Object[] locals = monitor ? new Object[]{n.name} : new Object[0];
            m.instructions.add(new FrameNode(F_FULL, locals.length, locals, 1, new Object[]{"java/lang/Throwable"}));
            m.instructions.add(edge(monitor, false));
            m.instructions.add(new InsnNode(ATHROW));
            m.tryCatchBlocks.add(new TryCatchBlockNode(from, to, handler, null));
            k++;
        }
        return k;
    }

    static InsnList edge(boolean monitor, boolean enter) {
        InsnList l = new InsnList();
        if (!monitor) { l.add(hook(enter ? "lock" : "unlock", "()V")); return l; }
        l.add(new VarInsnNode(ALOAD, 0));
        l.add(new InsnNode(enter ? MONITORENTER : MONITOREXIT));
        return l;
    }

    static MethodInsnNode fence(String n) { return new MethodInsnNode(INVOKESTATIC, "java/lang/invoke/VarHandle", n, "()V", false); }

    /** Stats cache their value on first read. Let one thread fill the cache and publish it last. */
    void stat(ClassNode n) {
        boolean done = false;
        for (MethodNode m : n.methods) {
            if (!m.name.equals("recompute") || !m.desc.equals("()V")) continue;
            AbstractInsnNode clear = null, lastPut = null;
            for (AbstractInsnNode i : m.instructions) if (i instanceof FieldInsnNode f && f.getOpcode() == PUTFIELD) { lastPut = f; if (f.name.equals("needsRecompute")) clear = f; }
            if (clear == null) fail("stat cache");
            if (clear != lastPut) {
                // Move "this, 0, putfield needsRecompute" to just before every return.
                AbstractInsnNode zero = clear.getPrevious(), self = zero.getPrevious();
                if (zero.getOpcode() != ICONST_0 || self.getOpcode() != ALOAD) fail("stat cache order");
                m.instructions.remove(self); m.instructions.remove(zero); m.instructions.remove(clear);
                for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == RETURN) {
                    m.instructions.insertBefore(i, new VarInsnNode(ALOAD, 0));
                    m.instructions.insertBefore(i, new InsnNode(ICONST_0));
                    m.instructions.insertBefore(i, new FieldInsnNode(PUTFIELD, n.name, "needsRecompute", "Z"));
                }
            }
            LabelNode go = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, n.name, "needsRecompute", "Z"));
            l.add(new JumpInsnNode(IFNE, go));
            l.add(new InsnNode(RETURN));
            l.add(go);
            l.add(new FrameNode(F_SAME, 0, null, 0, null));
            m.instructions.insert(l);
            done = true;
        }
        if (!done) fail("stat cache");
        // Publish the cached value before the flag, and read it after the flag.
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions.toArray())
            if (i instanceof FieldInsnNode f && f.name.equals("needsRecompute")) {
                if (f.getOpcode() == PUTFIELD) m.instructions.insertBefore(f, fence("releaseFence"));
                else m.instructions.insert(f, fence("acquireFence"));
            }
        // Changing a stat must not overlap with another thread filling its cache.
        guard(n, m -> m.name.equals("recompute") && m.desc.equals("()V") || (m.access & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC
            && (m.name.startsWith("modify") || m.name.startsWith("unmodify") || m.name.equals("applyMods")), true);
    }

    /** Ship strength is worked out on first use, which can run hullmod scripts. One thread does that, later reads need no lock. */
    void strength(ClassNode n) {
        expect(locked(n, m -> m.name.equals("getMemberStrength") && m.desc.equals("()F")) == 1, "ship strength");
        for (MethodNode m : n.methods) {
            if (!m.name.equals("getMemberStrength") || !m.desc.equals("()F")) continue;
            LabelNode go = new LabelNode();
            InsnList l = new InsnList();
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, n.name, "cachedStrength", "F"));
            l.add(new InsnNode(FCONST_0));
            l.add(new InsnNode(FCMPL));
            l.add(new JumpInsnNode(IFLT, go));
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, n.name, "cachedStrength", "F"));
            l.add(new InsnNode(FRETURN));
            l.add(go);
            l.add(new FrameNode(F_SAME, 0, null, 0, null));
            m.instructions.insert(l);
        }
        expect(n.fields.stream().anyMatch(f -> f.name.equals("cachedStrength") && f.desc.equals("F")), "ship strength");
    }

    /** Weapon AI: "if (elapsed >= interval) search()". Skips the search if it was done early and reports when the next one is due. */
    void aim(ClassNode n) {
        for (MethodNode m : n.methods) {
            if (!m.name.equals("advance") || !m.desc.equals("(F)V")) continue;
            for (AbstractInsnNode i : m.instructions.toArray()) {
                if (!(i instanceof MethodInsnNode c) || !c.owner.equals(AIM) || !c.desc.equals("()V")) continue;
                AbstractInsnNode self = real(c), jump = real(self), compare = real(jump), interval = real(compare), self2 = real(interval), elapsed = real(self2);
                if (jump.getOpcode() != IFLT || compare.getOpcode() != FCMPL || !(interval instanceof FieldInsnNode b) || !(elapsed instanceof FieldInsnNode a)) continue;
                shared.put("search", c.name);
                LabelNode skip = new LabelNode();
                InsnList l = new InsnList();
                l.add(hook("searched", "(Ljava/lang/Object;)Z"));
                l.add(new JumpInsnNode(IFNE, skip));
                l.add(new VarInsnNode(ALOAD, 0));
                m.instructions.insertBefore(c, l);
                m.instructions.insert(c, new FrameNode(F_SAME, 0, null, 0, null));
                m.instructions.insert(c, skip);
                AbstractInsnNode end = m.instructions.getLast();
                while (end.getOpcode() != RETURN) end = end.getPrevious();
                l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new FieldInsnNode(GETFIELD, a.owner, a.name, "F"));
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new FieldInsnNode(GETFIELD, b.owner, b.name, "F"));
                l.add(new VarInsnNode(FLOAD, 1));
                l.add(hook("aimed", "(Ljava/lang/Object;FFF)V"));
                m.instructions.insertBefore(end, l);
                return;
            }
        }
        fail("weapon targeting");
    }

    static AbstractInsnNode real(AbstractInsnNode i) { do i = i.getPrevious(); while (i != null && i.getOpcode() < 0); return i; }

    static final String VIEW = "xcore/agent/View";

    /** Before each return, passes the result (and "this") through the reading ship's view. */
    static int view(ClassNode n, String name, String type, String kind) {
        int k = 0;
        for (MethodNode m : n.methods) if (m.name.equals(name) && m.desc.equals("()L" + type + ";")) {
            for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == ARETURN) {
                InsnList l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new LdcInsnNode(kind));
                l.add(new MethodInsnNode(INVOKESTATIC, VIEW, "read", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
                l.add(new TypeInsnNode(CHECKCAST, type));
                m.instructions.insertBefore(i, l);
            }
            k++;
        }
        return k;
    }

    void ship(ClassNode n) {
        expect(view(n, "getShipTarget", SHIP, "target") == 1, "ship target");
        int k = 0;
        for (MethodNode m : n.methods) if (m.name.equals("setShipTarget") && m.desc.equals("(L" + API + "ShipAPI;)V"))
            for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == RETURN) {
                InsnList l = new InsnList();
                l.add(new VarInsnNode(ALOAD, 1));
                l.add(new VarInsnNode(ALOAD, 0));
                l.add(new LdcInsnNode("target"));
                l.add(new MethodInsnNode(INVOKESTATIC, VIEW, "wrote", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V", false));
                m.instructions.insertBefore(i, l);
                k++;
            }
        expect(k == 1, "ship target");
    }

    /** "current == null ? null : current.maneuver()" reads the field twice. Read it once. */
    void sequence(ClassNode n) {
        for (MethodNode m : n.methods) {
            if (!m.name.equals("return") || !m.desc.equals("()L" + MANEUVER + ";")) continue;
            FieldInsnNode field = null; MethodInsnNode call = null; int size = 0;
            for (AbstractInsnNode i : m.instructions) {
                if (i.getOpcode() >= 0) size++;
                if (i instanceof FieldInsnNode f) field = f;
                if (i instanceof MethodInsnNode c) call = c;
            }
            expect(size == 9 && field != null && call != null && call.desc.equals(m.desc), "current maneuver");
            m.instructions.clear();
            if (m.localVariables != null) m.localVariables.clear();
            LabelNode some = new LabelNode();
            InsnList l = m.instructions;
            l.add(new VarInsnNode(ALOAD, 0));
            l.add(new FieldInsnNode(GETFIELD, field.owner, field.name, field.desc));
            l.add(new InsnNode(DUP));
            l.add(new JumpInsnNode(IFNONNULL, some));
            l.add(new InsnNode(POP));
            l.add(new InsnNode(ACONST_NULL));
            l.add(new InsnNode(ARETURN));
            l.add(some);
            l.add(new FrameNode(F_SAME1, 0, null, 1, new Object[]{Type.getType(field.desc).getInternalName()}));
            l.add(new MethodInsnNode(INVOKEVIRTUAL, call.owner, call.name, call.desc, false));
            l.add(new InsnNode(ARETURN));
            return;
        }
        fail("current maneuver");
    }

    void flags(ClassNode n) {
        String args = "(L" + FLAGS + ";L" + FLAGS + "$AIFlags;)V", after = "L" + FLAGS + ";L" + FLAGS + "$AIFlags;)";
        int k = 0;
        for (MethodNode m : n.methods) {
            if (m.name.equals("<init>")) continue;
            for (AbstractInsnNode i : m.instructions.toArray()) {
                if (i.getOpcode() < IRETURN || i.getOpcode() > RETURN) continue;
                InsnList l = new InsnList();
                if (!m.name.equals("advance")) { l.add(new VarInsnNode(ALOAD, 0)); l.add(new VarInsnNode(ALOAD, 1)); }
                String hook = switch (m.name) { case "getCustom" -> "custom"; case "hasFlag" -> "has"; case "advance" -> "expired"; case "setFlag", "unsetFlag", "removeFlag" -> "changed"; default -> null; };
                expect(hook != null, "AI flags");
                String desc = switch (hook) { case "custom" -> "(Ljava/lang/Object;" + after + "Ljava/lang/Object;"; case "has" -> "(Z" + after + "Z"; case "expired" -> "()V"; default -> args; };
                l.add(new MethodInsnNode(INVOKESTATIC, VIEW, hook, desc, false));
                m.instructions.insertBefore(i, l);
            }
            k++;
        }
        expect(k == 8, "AI flags");
        guard(n, m -> true, true);
    }
}
