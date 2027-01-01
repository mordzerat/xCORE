package xcore.agent;

import java.util.*;

/** Result of one "what is near here" lookup: same objects in the same order as the LinkedHashSet it replaces, without its entry objects. */
public final class NearbySet extends AbstractSet<Object> {
    /** Per-thread table. An entry counts only if its stamp matches, so nothing needs clearing between lookups. */
    static final class Table { Object[] key = new Object[512]; int[] stamp = new int[512]; int now; NearbySet owner;
        void forget() { Arrays.fill(key, null); owner = null; } }
    static final boolean CHECK = Boolean.getBoolean("xcore.checkgrid"); // test aid
    static final java.util.concurrent.atomic.AtomicLong checked = new java.util.concurrent.atomic.AtomicLong();

    static volatile boolean fast = true; // changed only by the benchmark
    private final LinkedHashSet<Object> plain = fast ? null : new LinkedHashSet<>();
    private Object[] items = new Object[16];
    private int size;
    private final LinkedHashSet<Object> expected = CHECK ? new LinkedHashSet<>() : null;

    @Override public boolean addAll(Collection<?> c) { return addAll(Local.get().table, c); }

    /** One search adds many lists, so the caller looks its table up once. */
    boolean addAll(Table t, Collection<?> c) {
        if (plain != null) return plain.addAll(c);
        if (t.owner != this) { t.owner = this; renew(t); }
        int before = size;
        if (c instanceof ArrayList<?> l) for (int i = 0, n = l.size(); i < n; i++) put(t, l.get(i)); else for (Object o : c) put(t, o);
        if (CHECK) expected.addAll(c);
        return size != before;
    }

    @Override public boolean add(Object o) { return addAll(Collections.singletonList(o)); }

    private void renew(Table t) {
        if (++t.now == 0) { Arrays.fill(t.stamp, 0); t.now = 1; }
        for (int i = 0; i < size; i++) mark(t, items[i]);
    }

    /** Game objects use identity equality. */
    private boolean mark(Table t, Object o) {
        int mask = t.key.length - 1;
        for (int i = System.identityHashCode(o) & mask; ; i = i + 1 & mask) {
            if (t.stamp[i] != t.now) { t.stamp[i] = t.now; t.key[i] = o; return true; }
            if (t.key[i] == o) return false;
        }
    }

    private void put(Table t, Object o) {
        if (!mark(t, o)) return;
        if (size == items.length) items = Arrays.copyOf(items, size * 2);
        items[size++] = o;
        if (size * 2 > t.key.length) { t.key = new Object[t.key.length * 2]; t.stamp = new int[t.key.length]; t.now = 0; renew(t); }
    }

    @Override public int size() { return plain != null ? plain.size() : size; }

    @Override public Iterator<Object> iterator() {
        if (plain != null) return plain.iterator();
        Local.get().table.owner = null;
        if (CHECK) {
            if (!Arrays.equals(expected.toArray(), Arrays.copyOf(items, size))) System.err.println("XCORE lookup mismatch");
            if (checked.incrementAndGet() % 1000000 == 0) System.out.println("XCORE lookups checked " + checked);
        }
        return new Iterator<>() {
            int at;
            @Override public boolean hasNext() { return at < size; }
            @Override public Object next() { if (at >= size) throw new NoSuchElementException(); return items[at++]; }
        };
    }
}
