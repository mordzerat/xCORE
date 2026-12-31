package xcore.agent;

import java.util.*;

/** Short-lived ranks for long repository lists during one executeRemoves call. */
public final class RemovalIndex {
    private static final ThreadLocal<IdentityHashMap<List<?>, RemovalIndex>> batch = new ThreadLocal<>();
    private static final ClassValue<Boolean> identity = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try { return type.getMethod("equals", Object.class).getDeclaringClass() == Object.class; }
            catch (ReflectiveOperationException | SecurityException ignored) { return false; }
        }
    };
    private final IdentityHashMap<Object,Integer> original;
    private final int[] removed;
    private int remaining;

    public static void begin() { if (AiPass.crowded) batch.set(new IdentityHashMap<>()); }
    public static void end() { batch.remove(); }

    private RemovalIndex(List<?> list) {
        remaining = list.size();
        original = new IdentityHashMap<>(remaining);
        removed = new int[remaining + 1];
        for (int i = 0; i < remaining; i++) original.putIfAbsent(list.get(i), i + 1);
    }

    public static boolean remove(List<?> list, Object entity) {
        if (list.size() < 1024 || list.getClass() != ArrayList.class || entity == null ||
                !identity.get(entity.getClass())) return list.remove(entity);
        var indexes = batch.get();
        if (indexes == null) return list.remove(entity);
        RemovalIndex index = indexes.computeIfAbsent(list, RemovalIndex::new);
        Integer rank = index.original.get(entity);
        if (rank != null && list.size() == index.remaining) {
            int at = rank - 1;
            for (int i = at; i > 0; i -= i & -i) at -= index.removed[i];
            // Recheck after any cleanup callbacks. Preserve list order and remove immediately.
            if (at >= 0 && at < list.size() && list.get(at) == entity) {
                list.remove(at);
                index.remaining--;
                for (int i = rank; i < index.removed.length; i += i & -i) index.removed[i]++;
                return true;
            }
        }
        indexes.remove(list);
        return list.remove(entity);
    }
}
