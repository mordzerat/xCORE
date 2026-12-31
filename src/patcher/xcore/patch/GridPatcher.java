package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static xcore.patch.CampaignPatcher.*;

/** Only substitute the four cell coordinates. Keep the game's actual insertion and collision loops. */
public final class GridPatcher implements ClassFileTransformer {
    static final String COMBAT = "com/fs/starfarer/combat/", GRID = COMBAT + "E/G",
        COLLISION = COMBAT + "E/A", BATTLE = COMBAT + "CombatEngine";
    final Map<String, Object> state;
    final Set<String> done = ConcurrentHashMap.newKeySet();
    final Set<String> names = Set.of(GRID, COLLISION, BATTLE);

    public GridPatcher(Map<String, Object> state) {
        this.state = state;
        state.put("targets", names);
        state.put("done", done);
    }

    public byte[] transform(ClassLoader loader, String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
        if (c == null || name == null || !names.contains(name) || loader != state.get("loader")) return null;
        try {
            ClassNode n = new ClassNode();
            new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES);
            switch (name) {
                case GRID -> coordinates(n);
                case COLLISION -> batch(method(n, "o00000", "(Lcom/fs/util/container/repo/ObjectRepository;F)V"), 4, 1);
                case BATTLE -> batch(method(n, "recreateAiGridsIfNeeded", "()V"), 1, 4);
            }
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            n.accept(w);
            byte[] out = w.toByteArray();
            done.add(name);
            return state.containsKey("apply") ? out : null;
        } catch (Throwable t) {
            state.putIfAbsent("error", name + " " + t);
            return null;
        }
    }

    static void batch(MethodNode method, int slot, int grids) {
        MethodInsnNode init = calls(method, GRID, "<init>", "(FFFFF)V", grids).getLast();
        AbstractInsnNode put = next(init);
        check(put.getOpcode() == PUTFIELD, "grid assignment");
        local(next(put), ALOAD, slot);
        MethodInsnNode iter = (MethodInsnNode)next(next(put));
        check(iter.owner.equals("java/util/List") && iter.name.equals("iterator")
            && iter.desc.equals("()Ljava/util/Iterator;"), "grid objects");
        method.instructions.set(iter, hook("Grid", "iterator", "(" + LIST + ")Ljava/util/Iterator;"));
    }

    static void fields(InsnList code, FieldInsnNode... fields) {
        for (FieldInsnNode f : fields) {
            code.add(load(0));
            code.add(new FieldInsnNode(GETFIELD, GRID, f.name, f.desc));
        }
    }

    static void coordinates(ClassNode n) {
        MethodNode add = method(n, "addObject", "(Ljava/lang/Object;" + VECTOR + "FF)V");
        AbstractInsnNode first = add.instructions.getFirst();
        while (first.getOpcode() < 0) first = first.getNext();
        AbstractInsnNode p = first;
        FieldInsnNode[] origin = new FieldInsnNode[2];
        FieldInsnNode size = null;
        for (int i = 0; i < 4; i++) {
            int axis = i % 2;
            local(p, ALOAD, 0);
            FieldInsnNode offset = (FieldInsnNode)next(p);
            check(offset.getOpcode() == GETFIELD && offset.owner.equals(GRID) && offset.desc.equals("I")
                && next(offset).getOpcode() == I2F, "grid offset");
            if (i < 2) origin[axis] = offset;
            else check(offset.name.equals(origin[axis].name), "grid axis");
            local(next(next(offset)), ALOAD, 2);
            FieldInsnNode coordinate = (FieldInsnNode)next(next(next(offset)));
            check(coordinate.getOpcode() == GETFIELD && coordinate.name.equals(axis == 0 ? "x" : "y")
                && coordinate.desc.equals("F"), "position");
            p = next(coordinate);
            local(p, FLOAD, 3+axis);
            for (int opcode : new int[]{FCONST_2, FDIV, i < 2 ? FSUB : FADD})
                check((p = next(p)).getOpcode() == opcode, "grid radius");
            local(next(p), ALOAD, 0);
            FieldInsnNode cell = (FieldInsnNode)next(next(p));
            check(cell.getOpcode() == GETFIELD && cell.owner.equals(GRID) && cell.desc.equals("F")
                && (size == null || size.name.equals(cell.name)), "cell size");
            size = cell;
            p = cell;
            for (int opcode : new int[]{FDIV, FADD, F2I})
                check((p = next(p)).getOpcode() == opcode, "grid index");
            local(next(p), ISTORE, 5+i);
            p = next(next(p));
        }
        local(p, ILOAD, 5);
        MethodNode ctor = method(n, "<init>", "(FFFFF)V");
        InsnList announce = new InsnList();
        fields(announce, origin[0], origin[1], size);
        announce.add(hook("Grid", "layout", "(IIF)V"));
        ctor.instructions.insertBefore(op(ctor, RETURN), announce);

        LabelNode original = new LabelNode(), insert = new LabelNode();
        Object[] locals = {GRID, "java/lang/Object", VECTOR.substring(1, VECTOR.length()-1), FLOAT, FLOAT,
            INTEGER, INTEGER, INTEGER, INTEGER};
        InsnList fast = new InsnList();
        fast.add(load(2));
        fast.add(new VarInsnNode(FLOAD, 3));
        fast.add(new VarInsnNode(FLOAD, 4));
        fields(fast, origin[0], origin[1], size);
        fast.add(hook("Grid", "lookup", "(" + VECTOR + "FFIIF)[I"));
        fast.add(new InsnNode(DUP));
        fast.add(new JumpInsnNode(IFNULL, original));
        for (int i = 0; i < 4; i++) {
            if (i < 3) fast.add(new InsnNode(DUP));
            fast.add(new InsnNode(ICONST_0+i));
            fast.add(new InsnNode(IALOAD));
            fast.add(new VarInsnNode(ISTORE, 5+i));
        }
        fast.add(new JumpInsnNode(GOTO, insert));
        fast.add(original);
        fast.add(new FrameNode(F_NEW, 5, locals, 1, new Object[]{"[I"}));
        fast.add(new InsnNode(POP));
        add.instructions.insertBefore(first, fast);
        add.instructions.insertBefore(p, insert);
        add.instructions.insert(insert, new FrameNode(F_NEW, 9, locals, 0, null));
    }
}
