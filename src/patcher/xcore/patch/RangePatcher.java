package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.zip.CRC32;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static xcore.patch.CampaignPatcher.*;

/** Optional adapters for known range utilities. Ignore incompatible builds and isolated mod loaders. */
public final class RangePatcher implements ClassFileTransformer {
    private static final String BASE = "org/lazywizard/lazylib/", AI = BASE + "combat/AIUtils",
        COMBAT = BASE + "combat/CombatUtils", MATH = BASE + "MathUtils",
        ENTITY = "Lcom/fs/starfarer/api/combat/CombatEntityAPI;";
    private static final Map<String, Long> supported = Map.of(
        AI, 0xc2cefe4fL, COMBAT, 0x71ef4185L,
        "data/scripts/util/NSP_Util", 0x9152faceL,
        "data/scripts/util/SWP_Util", 0x2f2cf950L,
        "data/scripts/util/UW_Util", 0x588f2e94L);
    private final Class<?> bridge;

    public RangePatcher(Map<String, Object> state) {
        bridge = (Class<?>)state.get("bridge");
        state.put("targets", supported.keySet());
    }

    static boolean matches(ClassLoader loader, String name, long expected) throws Exception {
        try (var stream = loader.getResourceAsStream(name + ".class")) {
            if (stream == null) return false;
            CRC32 crc = new CRC32();
            crc.update(stream.readAllBytes());
            return crc.getValue() == expected;
        }
    }

    public byte[] transform(ClassLoader loader, String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
        if (loader == null || name == null || !supported.containsKey(name)) return null;
        String key = "xcore.range." + name.substring(name.lastIndexOf('/') + 1);
        try {
            boolean ai = name.equals(AI);
            if (Class.forName(bridge.getName(), false, loader) != bridge
                    || !matches(loader, name, supported.get(name))
                    || !matches(loader, MATH, 0x4ab92146L)) {
                System.setProperty(key, "skipped (different library or loader)");
                return null;
            }
            ClassNode n = new ClassNode();
            new ClassReader(bytes).accept(n, 0);
            if (ai) {
                for (String m : List.of("getNearbyEnemies", "getNearbyAllies", "getNearbyEnemyMissiles"))
                    filter(n, m, "nearby", ENTITY, 1, 1);
            } else {
                filter(n, "getShipsWithinRange", "around", VECTOR, 1, 1);
                filter(n, "getEntitiesWithinRange", "around", VECTOR, name.equals(COMBAT) ? 2 : 3, 3);
                filter(n, "getProjectilesWithinRange", "projectiles", VECTOR, 1, 1);
                if (!name.equals(COMBAT)) {
                    filter(n, "getMissilesWithinRange", "projectiles", VECTOR, 1, 1);
                    filter(n, "getAsteroidsWithinRange", "around", VECTOR, 1, 1);
                }
            }
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            n.accept(w);
            byte[] result = w.toByteArray();
            System.setProperty(key, "on");
            System.out.println("XCORE batched ranges " + name);
            return result;
        } catch (Throwable t) {
            System.setProperty(key, "skipped (" + t + ")");
            return null;
        }
    }

    static void filter(ClassNode n, String method, String hook, String center, int lists, int tests) {
        MethodNode m = method(n, method, "(" + center + "F)" + LIST);
        check((m.access & ACC_STATIC) != 0, method);
        String first = hook.equals("projectiles") ? VECTOR : ENTITY;
        calls(m, MATH, "isWithinRange", "(" + first + center + "F)Z", tests);
        for (MethodInsnNode iter : calls(m, "java/util/List", "iterator", "()Ljava/util/Iterator;", lists)) {
            m.instructions.insertBefore(iter, load(0));
            m.instructions.insertBefore(iter, new VarInsnNode(FLOAD, 1));
            m.instructions.set(iter, hook("Range", hook, "(" + LIST + center + "F)Ljava/util/Iterator;"));
        }
    }
}
