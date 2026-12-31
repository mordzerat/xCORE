package xcore.patch;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import org.objectweb.asm.*;

/** Java 28 checks names again during retransformation. Normalize illegal member names on initial load only. */
public final class StartupNames implements ClassFileTransformer {
    private static String legal(String member) {
        return member.replace('.', '_');
    }

    @Override public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] bytes) {
        if (old != null || name == null || !(name.startsWith("com/fs/") || name.startsWith("sound/") ||
                name.startsWith("zzz/com/fs/"))) return null;
        // ASM 9.1 supports up to Java 17. Newer API/plugin classes already have legal member names.
        if ((bytes[7] & 255) > 61) return null;
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        class Names extends ClassVisitor {
            boolean changed;
            Names() { super(Opcodes.ASM9, writer); }
            String fix(String member) {
                if (member.indexOf('.') < 0) return member;
                changed = true;
                return legal(member);
            }
            @Override public void visitOuterClass(String owner, String method, String descriptor) {
                super.visitOuterClass(owner, method == null ? null : fix(method), descriptor);
            }
            @Override public FieldVisitor visitField(int flags, String field, String desc, String signature, Object value) {
                return super.visitField(flags, fix(field), desc, signature, value);
            }
            @Override public MethodVisitor visitMethod(int flags, String method, String desc, String signature, String[] exceptions) {
                var out = super.visitMethod(flags, fix(method), desc, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, out) {
                    @Override public void visitFieldInsn(int op, String owner, String field, String descriptor) {
                        super.visitFieldInsn(op, owner, fix(field), descriptor);
                    }
                    @Override public void visitMethodInsn(int op, String owner, String target, String descriptor, boolean itf) {
                        super.visitMethodInsn(op, owner, fix(target), descriptor, itf);
                    }
                };
            }
        }
        Names visitor = new Names();
        reader.accept(visitor, 0);
        return visitor.changed ? writer.toByteArray() : null;
    }
}
