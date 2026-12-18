package io.combatturbo.agent;

import java.io.Serial;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.function.Predicate;

/** Insertion-ordered set with lazily derived first-hit identity indexes. */
public final class DeployedMemberIndexSet extends LinkedHashSet<Object> {
    @Serial private static final long serialVersionUID = 1L;
    private transient IdentityHashMap<Object,Object> byShip, byWing;
    private transient int modVersion, indexedVersion = -1;

    private transient int indexedSize;

    public static java.util.Set<Object> newSet() { return new DeployedMemberIndexSet(); }

    // A mod may retain the live set returned by getDeployed(). Mutations use the same
    // monitor as the transformed manager's lookup, including Iterator.remove.
    private transient Object monitor=this;
    public static java.util.Set<Object> newSet(Object manager){
        var s=new DeployedMemberIndexSet();s.monitor=java.util.Objects.requireNonNull(manager);return s;
    }
    // Compile on 17, while overriding the four Java 21 SequencedSet mutation
    // methods by descriptor at runtime. The reversed view's iterator can still
    // remove directly from the backing map, so needsRebuild also checks size.
    private static final class Sequenced {
        static final java.lang.invoke.MethodHandle FIRST_ADD=method("addFirst",void.class,Object.class);
        static final java.lang.invoke.MethodHandle LAST_ADD=method("addLast",void.class,Object.class);
        static final java.lang.invoke.MethodHandle FIRST_REMOVE=method("removeFirst",Object.class);
        static final java.lang.invoke.MethodHandle LAST_REMOVE=method("removeLast",Object.class);
        private static java.lang.invoke.MethodHandle method(String name,Class<?> result,Class<?>... args){
            try {
                // The special caller and lookup class must be the subclass.
                return java.lang.invoke.MethodHandles.privateLookupIn(DeployedMemberIndexSet.class,java.lang.invoke.MethodHandles.lookup())
                    .findSpecial(LinkedHashSet.class,name,java.lang.invoke.MethodType.methodType(result,args),DeployedMemberIndexSet.class);
            } catch (ReflectiveOperationException ex) { throw new ExceptionInInitializerError(ex); }
        }
    }
    public void addFirst(Object x) { sequencedAdd(true,x); }
    public void addLast(Object x) { sequencedAdd(false,x); }
    private void sequencedAdd(boolean first,Object value){ synchronized(monitor){
        try { (first?Sequenced.FIRST_ADD:Sequenced.LAST_ADD).invokeExact(this,value); }
        catch(RuntimeException|Error ex){ throw ex; }
        catch(Throwable ex){ throw new AssertionError(ex); }
        invalidate();
    }}
    public Object removeFirst() { return sequencedRemove(true); }
    public Object removeLast() { return sequencedRemove(false); }
    private Object sequencedRemove(boolean first){ synchronized(monitor){
        Object value;
        try { value=(Object)(first?Sequenced.FIRST_REMOVE:Sequenced.LAST_REMOVE).invokeExact(this); }
        catch(RuntimeException|Error ex){ throw ex; }
        catch(Throwable ex){ throw new AssertionError(ex); }
        invalidate();
        return value;
    }}

    private void invalidate() {
        ++modVersion;
        discardIndex();
    }
    private void discardIndex() {
        // Deliberately different even at rollover / on repeated invalidations.
        indexedVersion = ~modVersion;
        // Drop removed members immediately, including on callers that never query again.
        if (byShip != null && !byShip.isEmpty()) byShip.clear();
        if (byWing != null && !byWing.isEmpty()) byWing.clear();
    }
    @Override public boolean add(Object value) { synchronized(monitor){
        boolean changed = super.add(value);
        if (changed) invalidate();
        return changed;
    }}
    @Override public boolean remove(Object value) { synchronized(monitor){
        boolean changed = super.remove(value);
        if (changed) invalidate();
        return changed;
    }}
    @Override public void clear() { synchronized(monitor){
        if (!isEmpty()) { super.clear(); invalidate(); }
    }}
    @Override public boolean removeIf(Predicate<? super Object> filter) { synchronized(monitor){
        return super.removeIf(filter); // Collection default uses the wrapped iterator.
    }}
    // AbstractSet.removeAll and AbstractCollection.retainAll use remove or iterator.remove.
    // AbstractCollection.addAll uses add.
    @Override public boolean addAll(java.util.Collection<?> c){synchronized(monitor){return super.addAll(c);}}
    @Override public boolean removeAll(java.util.Collection<?> c){synchronized(monitor){return super.removeAll(c);}}
    @Override public boolean retainAll(java.util.Collection<?> c){synchronized(monitor){return super.retainAll(c);}}
    @Override public Iterator<Object> iterator() {
        var it = super.iterator();
        return new Iterator<>() {
            public boolean hasNext() { return it.hasNext(); }
            public Object next() { return it.next(); }
            public void remove() { synchronized(monitor){ it.remove(); invalidate(); }}
            public void forEachRemaining(java.util.function.Consumer<? super Object> action) {
                it.forEachRemaining(action);
            }
        };
    }
    @Override public Object clone() { synchronized(monitor){
        var copy = (DeployedMemberIndexSet)super.clone();
        copy.indexedVersion = ~copy.modVersion;
        copy.monitor=copy;copy.byShip = null;
        copy.byWing = null;
        return copy;
    }}
    @Serial private Object writeReplace() { return new LinkedHashSet<>(this); }

    public boolean needsRebuild() { return indexedVersion != modVersion || indexedSize != size(); }
    public void beginRebuild() {
        discardIndex();
        if (byShip == null) byShip = new IdentityHashMap<>();
        if (byWing == null) byWing = new IdentityHashMap<>();
    }
    public void indexEntry(Object member, Object ship, Object wing) {
        if (ship != null) byShip.putIfAbsent(ship, member);
        // The direct wing overload compares null by identity too.
        byWing.putIfAbsent(wing, member);
    }
    public void finishRebuild() { indexedSize = size(); indexedVersion = modVersion; }
    public Object lookupShip(Object ship) { return byShip.get(ship); }
    public Object lookupWing(Object wing) { return byWing.get(wing); }
}



