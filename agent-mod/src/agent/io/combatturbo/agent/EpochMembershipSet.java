package io.combatturbo.agent;

import java.util.*;

/** Thread-affine scratch set. Borrowed instances must not escape the call that acquires them. */
public final class EpochMembershipSet extends AbstractSet<Object> {
    private final Thread owner = Thread.currentThread();
    private Object[] keys = new Object[16];
    private int[] stamp = new int[16], hash = new int[16], touched = new int[16];
    private int epoch = 1, mask = 15, used, version;
    private boolean busy;

    public Set<Object> acquire() {
        if (Thread.currentThread() != owner || busy || used != 0) return new HashSet<>();
        if (++epoch <= 0) {
            Arrays.fill(stamp, 0);
            epoch = 1;
        }
        busy = true;
        return this;
    }
    public static void release(Set<?> value) {
        if (value instanceof EpochMembershipSet s && Thread.currentThread() == s.owner && s.busy) {
            s.clear();
            s.busy = false;
        }
    }
    private static int spread(Object value) {
        int h = value == null ? 0 : value.hashCode();
        return h ^ (h >>> 16);
    }
    private int probe(Object value, int h) {
        int p = h & mask;
        while (stamp[p] == epoch) {
            Object key = keys[p];
            if (hash[p] == h && (value == key || (value != null && value.equals(key)))) return p;
            p = (p + 1) & mask;
        }
        return p;
    }
    @Override public boolean add(Object value) {
        int h = spread(value), p = probe(value, h);
        if (stamp[p] == epoch) return false;
        if (used >= (keys.length >>> 1)) {
            grow();
            p = h & mask;
            while (stamp[p] == epoch) p = (p + 1) & mask;
        }
        keys[p] = value; hash[p] = h; stamp[p] = epoch; touched[used++] = p; version++;
        return true;
    }
    private void grow() {
        int n = Math.multiplyExact(keys.length, 2), nextMask = n - 1;
        Object[] nextKeys = new Object[n];
        int[] nextStamp = new int[n], nextHash = new int[n], nextTouched = new int[n];
        for (int i = 0; i < used; i++) {
            int old = touched[i], h = hash[old], p = h & nextMask;
            while (nextStamp[p] == epoch) p = (p + 1) & nextMask;
            nextKeys[p] = keys[old]; nextHash[p] = h; nextStamp[p] = epoch; nextTouched[i] = p;
        }
        keys = nextKeys; stamp = nextStamp; hash = nextHash; touched = nextTouched; mask = nextMask;
    }
    @Override public boolean contains(Object value) { return stamp[probe(value, spread(value))] == epoch; }
    @Override public int size() { return used; }
    @Override public void clear() {
        for (int i = 0; i < used; i++) {
            int p = touched[i];
            keys[p] = null;
            stamp[p] = 0;
        }
        if (used != 0) version++;
        used = 0;
    }
    @Override public boolean addAll(Collection<?> source) {
        if (source instanceof List<?> list && list instanceof RandomAccess && !(list instanceof java.util.concurrent.CopyOnWriteArrayList<?>)) {
            boolean changed = false;
            for (int i = 0, n = list.size(); i < n; i++) changed |= add(list.get(i));
            return changed;
        }
        return super.addAll(source);
    }
    @Override public Iterator<Object> iterator() {
        final int expected = version;
        return new Iterator<>() {
            int i;
            @Override public boolean hasNext() { return i < used; }
            @Override public Object next() {
                if (expected != version) throw new ConcurrentModificationException();
                if (!hasNext()) throw new NoSuchElementException();
                return keys[touched[i++]];
            }
        };
    }
}
