package io.combatturbo.agent.ai;
import java.util.*;
import java.lang.ref.WeakReference;
import java.lang.invoke.*;
import java.lang.reflect.*;
import java.util.function.Predicate;
import org.objectweb.asm.*;
/** Shallow spec clones share this ordered set, not each other's cached byte. No strong owner retention. */
public class TrackedTagSet<E> extends LinkedHashSet<E> {
    private static final long serialVersionUID=1L;
    private transient ArrayList<WeakReference<Object>> owners=new ArrayList<>();
    private static final ClassValue<VarHandle> CACHE=new ClassValue<>(){protected VarHandle computeValue(Class<?> c){
        for(Class<?> t=c;t!=null;t=t.getSuperclass())if(t.getName().equals("com.fs.starfarer.loading.specs.BaseWeaponSpec"))try{
            return MethodHandles.privateLookupIn(t,MethodHandles.lookup()).findVarHandle(t,"$fixedRangeCache",byte.class);
        }catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
        throw new IllegalStateException("not a stock spec");
    }};
    private ArrayList<WeakReference<Object>> owners(){if(owners==null)owners=new ArrayList<>();return owners;}
    public static void bind(Set<?> set,Object owner){if(set instanceof TrackedTagSet<?> t)t.attach(owner);}
    private transient java.lang.ref.ReferenceQueue<Object> staleOwners=new java.lang.ref.ReferenceQueue<>();
    private synchronized void attach(Object o){
        VarHandle vh=CACHE.get(o.getClass()); // Validate the owner before mutating the registry.
        if(!vh.isAccessModeSupported(VarHandle.AccessMode.SET_VOLATILE))throw new IllegalStateException("unwritable cache");
        var refs=owners();
        if(staleOwners==null)staleOwners=new java.lang.ref.ReferenceQueue<>();
        if(staleOwners.poll()!=null){
            while(staleOwners.poll()!=null){} // Batch compaction; preserve live clones.
            refs.removeIf(ref->ref.get()==null);
        }
        refs.add(new WeakReference<>(o,staleOwners));
        vh.setVolatile(o,(byte)-1);
    }
    public synchronized boolean cold(Object owner){boolean value=super.contains("fixed_range");CACHE.get(owner.getClass()).setVolatile(owner,(byte)(value?1:0));return value;}
    public synchronized void changed(){
        var refs=owners();
        for(int i=refs.size()-1;i>=0;i--){
            Object o=refs.get(i).get();
            if(o==null){refs.remove(i);continue;}
            try{CACHE.get(o.getClass()).setVolatile(o,(byte)-1);}
            catch(RuntimeException invalidOwner){refs.remove(i);}
        }
    }
    public synchronized boolean add(E e){boolean b=super.add(e);if(b)changed();return b;}
    public synchronized boolean remove(Object e){boolean b=super.remove(e);if(b)changed();return b;}
    public synchronized void clear(){super.clear();changed();}
    public synchronized boolean addAll(Collection<? extends E> c){try{return super.addAll(c);}finally{changed();}}
    public synchronized boolean removeAll(Collection<?> c){try{return super.removeAll(c);}finally{changed();}}
    public synchronized boolean retainAll(Collection<?> c){try{return super.retainAll(c);}finally{changed();}}
    public synchronized boolean removeIf(Predicate<? super E> p){try{return super.removeIf(p);}finally{changed();}}
    public synchronized Object clone(){TrackedTagSet<?> copy=(TrackedTagSet<?>)super.clone();copy.owners=new ArrayList<>();copy.staleOwners=new java.lang.ref.ReferenceQueue<>();return copy;}
    public Iterator<E> iterator(){return tracked(super.iterator());}
    private <T> Iterator<T> tracked(Iterator<T> it){return new Iterator<>(){public boolean hasNext(){return it.hasNext();}public T next(){return it.next();}public void forEachRemaining(java.util.function.Consumer<? super T> c){it.forEachRemaining(c);}public void remove(){synchronized(TrackedTagSet.this){it.remove();changed();}}};}
    // Java 21 SequencedSet did not exist on Java 17. Add only the extra erased JDK21 methods to a private subclass on 21+.
    public Object wrapReverse(Object raw){Class<?> api;try{api=Class.forName("java.util.SequencedSet");}catch(ClassNotFoundException e){throw new AssertionError(e);}
        return Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{api},(proxy,m,args)->{
            synchronized(this){try{Object out=m.invoke(raw,args);return m.getName().equals("iterator")?tracked((Iterator<?>)out):out;}
            catch(InvocationTargetException x){throw x.getCause();}finally{if(Set.of("add","addFirst","addLast","addAll","clear","remove","removeAll","removeFirst","removeIf","removeLast","retainAll").contains(m.getName()))changed();}}
        });
    }
    private static final MethodHandle FACTORY=factory();
    private static MethodHandle factory(){try{
        var l=MethodHandles.lookup();if(Runtime.version().feature()<21)return l.findConstructor(TrackedTagSet.class,MethodType.methodType(void.class));
        String base=org.objectweb.asm.Type.getInternalName(TrackedTagSet.class),name=base+"21";
        var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);w.visit(Opcodes.V17,Opcodes.ACC_FINAL|Opcodes.ACC_SUPER,name,null,base,null);
        var m=w.visitMethod(Opcodes.ACC_PUBLIC,"<init>","()V",null,null);m.visitCode();m.visitVarInsn(Opcodes.ALOAD,0);m.visitMethodInsn(Opcodes.INVOKESPECIAL,base,"<init>","()V",false);m.visitInsn(Opcodes.RETURN);m.visitMaxs(0,0);m.visitEnd();
        for(String op:List.of("addFirst","addLast","removeFirst","removeLast","reversed")){
            boolean add=op.startsWith("add"),reverse=op.equals("reversed");String d=add?"(Ljava/lang/Object;)V":reverse?"()Ljava/util/SequencedSet;":"()Ljava/lang/Object;";
            m=w.visitMethod(Opcodes.ACC_PUBLIC|Opcodes.ACC_SYNCHRONIZED,op,d,null,null);m.visitCode();
            if(reverse)m.visitVarInsn(Opcodes.ALOAD,0);
            m.visitVarInsn(Opcodes.ALOAD,0);if(add)m.visitVarInsn(Opcodes.ALOAD,1);m.visitMethodInsn(Opcodes.INVOKESPECIAL,base,op,d,false);
            if(reverse){m.visitMethodInsn(Opcodes.INVOKEVIRTUAL,base,"wrapReverse","(Ljava/lang/Object;)Ljava/lang/Object;",false);m.visitTypeInsn(Opcodes.CHECKCAST,"java/util/SequencedSet");}
            else{m.visitVarInsn(Opcodes.ALOAD,0);m.visitMethodInsn(Opcodes.INVOKEVIRTUAL,base,"changed","()V",false);}
            m.visitInsn(add?Opcodes.RETURN:Opcodes.ARETURN);m.visitMaxs(0,0);m.visitEnd();
        }w.visitEnd();var derived=l.defineClass(w.toByteArray());return l.findConstructor(derived,MethodType.methodType(void.class));
    }catch(ReflectiveOperationException ex){throw new ExceptionInInitializerError(ex);}}
    public static Set<?> create(){try{return (Set<?>)FACTORY.invoke();}catch(RuntimeException|Error e){throw e;}catch(Throwable e){throw new AssertionError(e);}}
}
