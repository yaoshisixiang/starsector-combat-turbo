package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import java.lang.invoke.*;
import java.lang.reflect.Field;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class MemoryEmptyGuardTests {
    private static final String M=MemoryEmptyGuardPatch.TARGET;
    private static final String E="com/fs/starfarer/campaign/CampaignEngine", C="com/fs/starfarer/campaign/CampaignClock";
    public static boolean paused;
    public static int probes;
    public static void probe(){probes++;}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Field field(Class<?> c,String name)throws Exception {
        Field f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static String host(){return Type.getInternalName(MemoryEmptyGuardTests.class);}
    private static byte[] stub(String name){
        var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V17,ACC_PUBLIC,name,null,"java/lang/Object",null);
        var m=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);m.visitCode();
        m.visitVarInsn(ALOAD,0);m.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();
        if(name.equals(E)){
            for(String method:List.of("getInstance","getClock")){
                String type=method.equals("getClock")?C:E;
                m=w.visitMethod(ACC_PUBLIC|(type.equals(E)?ACC_STATIC:0),method,"()L"+type+";",null,null);
                m.visitCode();m.visitFieldInsn(GETSTATIC,name,type.equals(E)?"instance":"clock","L"+type+";");
                m.visitInsn(ARETURN);m.visitMaxs(0,0);m.visitEnd();
            }
            w.visitField(ACC_PUBLIC|ACC_STATIC|ACC_FINAL,"instance","L"+E+";",null,null).visitEnd();
            w.visitField(ACC_PUBLIC|ACC_STATIC|ACC_FINAL,"clock","L"+C+";",null,null).visitEnd();
            m=w.visitMethod(ACC_STATIC,"<clinit>","()V",null,null);m.visitCode();
            for(String type:List.of(E,C)){
                m.visitTypeInsn(NEW,type);m.visitInsn(DUP);m.visitMethodInsn(INVOKESPECIAL,type,"<init>","()V",false);
                m.visitFieldInsn(PUTSTATIC,name,type.equals(E)?"instance":"clock","L"+type+";");
            }
            m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();
            m=w.visitMethod(ACC_PUBLIC,"isPaused","()Z",null,null);m.visitCode();
            m.visitFieldInsn(GETSTATIC,host(),"paused","Z");m.visitInsn(IRETURN);m.visitMaxs(0,0);m.visitEnd();
        }else{
            m=w.visitMethod(ACC_PUBLIC,"convertToDays","(F)F",null,null);m.visitCode();
            m.visitVarInsn(FLOAD,1);m.visitInsn(FRETURN);m.visitMaxs(0,0);m.visitEnd();
        }
        w.visitEnd();return w.toByteArray();
    }
    private static Class<?> load(Path jar,byte[] memory)throws Exception{
        var l=new ClassLoader(MemoryEmptyGuardTests.class.getClassLoader()){
            @Override protected Class<?> loadClass(String n,boolean resolve)throws ClassNotFoundException{
                String i=n.replace('.','/');
                if(!(i.equals(M)||i.startsWith(M+"$")||i.equals(E)||i.equals(C)))return super.loadClass(n,resolve);
                var c=findLoadedClass(n);
                if(c==null)try{
                    byte[] b=i.equals(E)||i.equals(C)?stub(i):i.equals(M)?memory:MarketTests.bytes(jar,i);
                    c=defineClass(n,b,0,b.length);
                }catch(Exception e){throw new ClassNotFoundException(n,e);}
                if(resolve)resolveClass(c);return c;
            }
        };return l.loadClass(M.replace('/','.'));
    }
    private record Mem(Class<?> c,Object o,MethodHandle advance,Field expire,Field require,Field data,Field restored){
        @SuppressWarnings("unchecked") List<Object> exp()throws Exception{return (List<Object>)expire.get(o);}
        @SuppressWarnings("unchecked") Map<String,Object> req()throws Exception{return (Map<String,Object>)require.get(o);}
        @SuppressWarnings("unchecked") Map<String,Object> values()throws Exception{return (Map<String,Object>)data.get(o);}
        void step(float f)throws Throwable{advance.invokeExact(f);}
    }
    private static Mem memory(Class<?> c)throws Exception{
        var o=c.getConstructor().newInstance();
        return new Mem(c,o,MethodHandles.publicLookup().findVirtual(c,"advance",MethodType.methodType(void.class,float.class)).bindTo(o),
            field(c,"expire"),field(c,"require"),field(c,"data"),field(c,"restored"));
    }
    private static void expect(Mem m,Class<? extends Throwable> type)throws Throwable{
        try{m.step(1f);}catch(Throwable e){if(type.isInstance(e))return;throw e;}
        throw new AssertionError("expected "+type);
    }
    private static void addExpire(Mem m,String key,float days)throws ReflectiveOperationException{
        m.c.getMethod("set",String.class,Object.class,float.class).invoke(m.o,key,23,days);
    }
    private static void addRequire(Mem m,String key,String required)throws ReflectiveOperationException{
        m.c.getMethod("set",String.class,Object.class).invoke(m.o,key,23);
        m.c.getMethod("addRequired",String.class,String.class).invoke(m.o,key,required);
    }
    private static Iterator<Object> trace(Iterator<Object> original,List<String> calls,String tag){
        return new Iterator<>(){
            public boolean hasNext(){calls.add(tag+"hasNext");return original.hasNext();}
            public Object next(){calls.add(tag+"next");return original.next();}
            public void remove(){calls.add(tag+"remove");original.remove();}
        };
    }
    private static void behavior(Class<?> c,boolean rc10)throws Throwable{
        var m=memory(c);m.expire.set(m.o,null);m.require.set(m.o,null);
        paused=true;try{m.step(1f);check(m.restored.getBoolean(m.o),"restore before pause");}finally{paused=false;}
        expect(m,NullPointerException.class);
        m.expire.set(m.o,new ArrayList<>());expect(m,NullPointerException.class);
        m.require.set(m.o,new LinkedHashMap<>());m.step(1f);
        var calls=new ArrayList<String>();
        m.expire.set(m.o,new ArrayList<Object>(){
            public boolean isEmpty(){throw new AssertionError("Mod List.isEmpty");}
            public Iterator<Object> iterator(){calls.add("Literator");return trace(super.iterator(),calls,"L");}
        });
        m.require.set(m.o,new LinkedHashMap<String,Object>(){
            public boolean isEmpty(){throw new AssertionError("Mod Map.isEmpty");}
            public Collection<Object> values(){
                calls.add("Mvalues");var live=super.values();
                return new AbstractCollection<>() {
                    public int size(){return live.size();}
                    public Iterator<Object> iterator(){calls.add("Miterator");return trace(live.iterator(),calls,"M");}
                };
            }
        });
        m.step(1f);
        check(calls.equals(List.of("Literator","LhasNext","Mvalues","Miterator","MhasNext")),"Mod callbacks: "+calls);
        addExpire(m,"$expire",0.5f);m.c.getMethod("set",String.class,Object.class).invoke(m.o,"$dep",true);
        addRequire(m,"$keep","$dep");calls.clear();m.step(1f);
        check(!m.values().containsKey("$expire")&&m.exp().size()==0&&m.values().containsKey("$keep")&&m.req().size()==1,"expiry/removal and live requirement");
        check(calls.equals(List.of("Literator","LhasNext","Lnext","Lremove","LhasNext","Mvalues","Miterator","MhasNext","Mnext","MhasNext")),"Mod nonempty callbacks: "+calls);
        m.values().remove("$dep");m.step(1f);
        check(!m.values().containsKey("$keep")&&m.req().size()==0,"dependent unset effects");
        var reentrant=memory(c);addExpire(reentrant,"$a",0.5f);addExpire(reentrant,"$b",0.5f);
        var live=reentrant.exp();
        var reentrantData=new LinkedHashMap<String,Object>(reentrant.values()){
            @Override public Object remove(Object k){if(k.equals("$a"))live.add(live.get(1));return super.remove(k);}
        };
        reentrant.data.set(reentrant.o,reentrantData);expect(reentrant,ConcurrentModificationException.class);
        check(!reentrantData.containsKey("$a")&&reentrantData.containsKey("$b")&&live.size()==3,"effects before reentrant CME preserved");
        var mapCme=memory(c);
        addRequire(mapCme,"$first","$missing1");addRequire(mapCme,"$second","$missing2");
        if(rc10){
            mapCme.step(1f);
            check(mapCme.values().isEmpty()&&mapCme.req().isEmpty(),"RC10 all deferred removals");
        }else{
            expect(mapCme,ConcurrentModificationException.class);
            check(!mapCme.values().containsKey("$first")&&mapCme.values().containsKey("$second")&&
                mapCme.req().keySet().equals(Set.of("$second")),"require map live iterator CME/effect order preserved");
        }
    }
    private static long alloc(Mem m,int n)throws Throwable{
        for(int i=0;i<100_000;i++)m.step(0);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().getId();
        bean.getThreadAllocatedBytes(tid);
        long before=bean.getThreadAllocatedBytes(tid);
        for(int i=0;i<n;i++)m.step(0);
        return bean.getThreadAllocatedBytes(tid)-before;
    }
    private static byte[] timed(byte[] raw,boolean exit){
        var n=MarketSnapshot16Tests.read(raw);var m=MemoryEmptyGuardPatch.method(n,"advance","(F)V");
        m.instructions.insert(new MethodInsnNode(INVOKESTATIC,host(),"probe","()V",false));
        for(var x:m.instructions.toArray())if(exit&&x.getOpcode()==RETURN)
            m.instructions.insertBefore(x,new MethodInsnNode(INVOKESTATIC,host(),"probe","()V",false));
        return MarketSnapshot16Tests.emit(n);
    }
    private static byte[] verified(byte[] raw)throws Exception{
        var p=new MemoryEmptyGuardPatch();
        var e=CampaignPatchHarness.engine(List.of(p),true);
        var l=ClassLoader.getSystemClassLoader();
        var b=e.transform(l,M,null,null,raw);
        check(b!=null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.APPLIED,"real Memory 3 verifier stages: "+TurboRuntime.entry(p.id()));
        check(e.transform(l,M,null,null,b)==null&&TurboRuntime.entry(p.id()).reason().contains("ownership"),"idempotent");
        check(!p.inspectDependencies(new ClassLoader(){},MarketSnapshot16Tests.read(raw),p.inspect(MarketSnapshot16Tests.read(raw))).matched(),"unknown loader rejected");
        return b;
    }
    public static void run(Path core)throws Throwable {
        Path jar=core.resolve("starfarer_obf.jar");byte[] raw=MarketTests.bytes(jar,M), patched=verified(raw);
        var old=load(jar,raw);var next=load(jar,patched);
        boolean rc10=VersionProfile.detect(ClassLoader.getSystemClassLoader()).isRc10();
        behavior(old,rc10);behavior(next,rc10);
        var timedMem=memory(load(jar,verified(timed(raw,false))));
        probes=0;timedMem.step(1f);check(probes==1,"timing entry retained on unpaused path");
        paused=true;try{timedMem.step(1f);check(probes==2,"timing entry retained on paused path");}finally{paused=false;}
        check(!new MemoryEmptyGuardPatch().inspect(MarketSnapshot16Tests.read(timed(raw,true))).matched(),
            "unknown terminal continuation must decline");
        int n=100_000;
        var vanilla=memory(old);var candidate=memory(next);
        long eb=alloc(vanilla,n), ep=alloc(candidate,n);
        check(ep<0.1*n&&ep<=eb+0.1*n,"empty patched alloc "+ep);
        addExpire(vanilla,"$persist",100f);addExpire(candidate,"$persist",100f);
        for(var m:List.of(vanilla,candidate)){
            m.c.getMethod("set",String.class,Object.class).invoke(m.o,"$dep",true);
            addRequire(m,"$dependent","$dep");
        }
        long nb=alloc(vanilla,n), np=alloc(candidate,n);
        check(np<=nb+0.1*n,"non-empty patched alloc "+np+" vs "+nb);
        System.out.printf(Locale.ROOT,"PASS real Memory guard: three verifiers, idempotent, timing, pause/restore, null, Mod callbacks, effects/CME; empty %.4f -> %.4f B/op, nonempty %.4f -> %.4f B/op%n",
            (double)eb/n,(double)ep/n,(double)nb/n,(double)np/n);
    }
    public static void main(String[] args)throws Throwable{run(Path.of(args[0]));}
}
