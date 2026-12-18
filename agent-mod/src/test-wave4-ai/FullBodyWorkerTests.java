package io.combatturbo.agent.ai;

import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import static org.objectweb.asm.Opcodes.*;

/** Full stock advance bodies, linked in a test-only game classloader. No game launch. */
public final class FullBodyWorkerTests {
    private static final String PREFIX="com/fs/starfarer/combat/";
    private static final String SHIP=PREFIX+"entities/Ship", AI=PREFIX+"ai/AI", WING=PREFIX+"ai/M";
    private static final String BASIC=PREFIX+"ai/BasicShipAI", FIGHTER=PREFIX+"ai/FighterAI";
    private static final String TEST_SHIP=SHIP+"$CombatTurboWorkerTest";
    // Profiler defaults disabled before its initializer loads a native LWJGL timer.
    private static final Set<String> SHELLS=Set.of(SHIP,BASIC,FIGHTER,"com/fs/profiler/Profiler");
    static final class CoreLoader extends URLClassLoader {
        final SortedSet<String> omittedInitializers=new TreeSet<>();
        CoreLoader(Path core)throws Exception{
            super(urls(core),FullBodyWorkerTests.class.getClassLoader());
        }
        private static URL[] urls(Path core)throws Exception {
            List<URL> urls=new ArrayList<>();
            try(var files=Files.list(core)){
                for(Path p:files.filter(f->f.toString().endsWith(".jar")).sorted().toList())urls.add(p.toUri().toURL());
            }
            return urls.toArray(URL[]::new);
        }
        static boolean privateGame(String n){return n.startsWith("com.fs.");}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            synchronized(getClassLoadingLock(name)){
                var c=findLoadedClass(name);
                if(c==null){
                    if(privateGame(name)){
                        try{c=findClass(name);}catch(ClassNotFoundException e){c=super.loadClass(name,false);}
                    }else c=super.loadClass(name,false);
                }
                if(resolve)resolveClass(c);
                return c;
            }
        }
        @Override protected Class<?> findClass(String binary)throws ClassNotFoundException{
            String owner=binary.replace('.','/');
            if(owner.equals(TEST_SHIP)){byte[] b=testShip();return defineClass(binary,b,0,b.length);}
            URL resource=findResource(owner+".class");
            if(resource==null)throw new ClassNotFoundException(binary);
            try(var in=resource.openStream()){
                var out=new ClassWriter(0);
                var names=new Remapper(){
                    @Override public String mapMethodName(String c,String n,String d){return legal(n);}
                    @Override public String mapFieldName(String c,String n,String d){return legal(n);}
                    @Override public String mapInvokeDynamicMethodName(String n,String d){return legal(n);}
                    private String legal(String n){return n.replace(".","$ct$dot$");}
                };
                var remap=new ClassRemapper(out,names);
                new ClassReader(in).accept(new ClassVisitor(ASM9,remap){
                    @Override public MethodVisitor visitMethod(int access,String name,String desc,String sig,String[] ex){
                        // These objects are allocated as shells without running game constructors
                        // or static application initialization. advance is never rewritten.
                        if(name.equals("<clinit>")&&SHELLS.contains(owner)){
                            synchronized(omittedInitializers){omittedInitializers.add(owner);}
                            return null;
                        }
                        return super.visitMethod(access,name,desc,sig,ex);
                    }
                },0);
                byte[] b=out.toByteArray(); return defineClass(binary,b,0,b.length);
            }catch(java.io.IOException e){throw new ClassNotFoundException(binary,e);}
        }
    }
    private static void getter(ClassWriter out,String name,String field,String desc,int ret){
        MethodVisitor m=out.visitMethod(ACC_PUBLIC,name,"()"+desc,null,null);
        m.visitCode();m.visitVarInsn(ALOAD,0);m.visitFieldInsn(GETFIELD,TEST_SHIP,field,desc);
        m.visitInsn(ret);m.visitMaxs(1,1);m.visitEnd();
    }
    private static byte[] testShip(){
        ClassWriter out=new ClassWriter(0);
        out.visit(V17,ACC_PUBLIC|ACC_SUPER,TEST_SHIP,null,SHIP,null);
        out.visitField(ACC_PUBLIC,"testAI","L"+AI+";",null,null).visitEnd();
        out.visitField(ACC_PUBLIC,"testWing","L"+WING+";",null,null).visitEnd();
        out.visitField(ACC_PUBLIC,"testHulk","Z",null,null).visitEnd();
        getter(out,"getAI","testAI","L"+AI+";",ARETURN);
        getter(out,"getWing","testWing","L"+WING+";",ARETURN);
        getter(out,"isHulk","testHulk","Z",IRETURN);
        MethodVisitor m=out.visitMethod(ACC_PUBLIC,"controlsLocked","()Z",null,null);
        m.visitCode();m.visitTypeInsn(NEW,"java/lang/IllegalStateException");m.visitInsn(DUP);
        m.visitLdcInsn("combat-turbo non-hulk boundary");
        m.visitMethodInsn(INVOKESPECIAL,"java/lang/IllegalStateException","<init>","(Ljava/lang/String;)V",false);
        m.visitInsn(ATHROW);m.visitMaxs(3,1);m.visitEnd();
        out.visitEnd();return out.toByteArray();
    }
    static final class Allocate {
        private final Object unsafe;
        private final Method alloc;
        Allocate()throws Exception{
            Class<?> c=Class.forName("sun.misc.Unsafe");
            Field f=c.getDeclaredField("theUnsafe");
            f.setAccessible(true);unsafe=f.get(null);alloc=c.getMethod("allocateInstance",Class.class);
        }
        Object get(Class<?> type)throws Exception{return alloc.invoke(unsafe,type);}
    }
    private record Fixture(Class<?> type,Class<?> shipType,Class<?> wingType,Allocate allocate, boolean fighter){
        String run(boolean nonHulk)throws Exception{
            Object ai=allocate.get(type), ship=allocate.get(shipType);
            set(type,ai,"ship",ship);
            set(shipType,ship,"testAI",ai);
            set(shipType,ship,"testHulk",!nonHulk);
            // Force the stock FighterAI.wing = ship.getWing() assignment to replace
            // a non-null stale wing prior to its natural null-wing return.
            Object attached=null;
            if(fighter){
                set(type,ai,"wing",allocate.get(wingType));
                if(nonHulk){
                    attached=allocate.get(wingType);
                    Class<?> spec=Class.forName("com.fs.starfarer.loading.specs.FighterWingSpec",false,wingType.getClassLoader());
                    var fields=Arrays.stream(wingType.getDeclaredFields()).filter(f->f.getType()==spec&&!Modifier.isStatic(f.getModifiers())).toList();
                    if(fields.size()!=1)throw new AssertionError("expected one instance wing spec");
                    Field specField=fields.get(0);specField.setAccessible(true);
                    specField.set(attached,allocate.get(spec));
                    set(shipType,ship,"testWing",attached);
                }
            }
            try{
                type.getMethod("advance",float.class).invoke(ai,.125f);
                if(nonHulk&&!fighter)throw new AssertionError("non-hulk controlsLocked boundary not reached");
            }catch(InvocationTargetException e){
                if(!nonHulk||fighter||!(e.getCause() instanceof IllegalStateException)||!"combat-turbo non-hulk boundary".equals(e.getCause().getMessage()))throw e;
                return "past hulk branch, reached Ship.controlsLocked";
            }
            if(fighter){
                Field wing=type.getDeclaredField("wing");wing.setAccessible(true);
                if(wing.get(ai)!=attached)throw new AssertionError("stock wing assignment did not replace stale wing");
            }
            return fighter?(nonHulk?"stock wing replacement, present wing spec and null-flocking return":"stock wing replacement and null-wing return"):"stock AI assignment check and hulk return";
        }
        static void set(Class<?> type,Object target,String name,Object value)throws Exception{
            Field f=type.getDeclaredField(name);f.setAccessible(true);f.set(target,value);
        }
    }
    private static void verify(Fixture fixture,CombatWorkerPool pool,boolean nonHulk)throws Exception{
        String baseline=fixture.run(nonHulk);
        var names=new ConcurrentSkipListSet<String>();
        var ran=new AtomicInteger();
        var worker=new CountDownLatch(1);
        var errors=new ConcurrentLinkedQueue<Throwable>();
        boolean ok=pool.run(120,i->{
            try{
                if(!CombatWorkerPool.isWorkerThread()&&!worker.await(10,TimeUnit.SECONDS))throw new AssertionError("no worker ran");
                if(!baseline.equals(fixture.run(nonHulk)))throw new AssertionError("worker differs from serial");
                ran.incrementAndGet();
                if(CombatWorkerPool.isWorkerThread()){names.add(Thread.currentThread().getName());worker.countDown();}
            }catch(Throwable ex){errors.add(ex);worker.countDown();throw new AssertionError(ex);}
        });
        if(!ok||ran.get()!=120||names.isEmpty()||!errors.isEmpty())throw new AssertionError("worker fixture: "+names+" total="+ran,errors.peek());
        System.out.printf("PASS untrimmed %s.advance: 120 serial-equivalent calls, worker threads=%s; exercised %s%n",fixture.type.getSimpleName(),names,baseline);
    }
    public static void main(String[] args)throws Exception{
        try(var loader=new CoreLoader(Path.of(args[0]));var pool=new CombatWorkerPool(6)){
            var alloc=new Allocate();
            var ship=Class.forName(TEST_SHIP.replace('/','.'),false,loader);
            var wing=Class.forName(WING.replace('/','.'),false,loader);
            var basic=new Fixture(Class.forName(BASIC.replace('/','.'),false,loader),ship,wing,alloc,false);
            var fighter=new Fixture(Class.forName(FIGHTER.replace('/','.'),false,loader),ship,wing,alloc,true);
            verify(basic,pool,false);
            verify(fighter,pool,false);
            verify(basic,pool,true);
            verify(fighter,pool,true);
            System.out.printf("FULL-BODY boundary: names legalized; synthetic ship, skipped only these initializers %s; no full AI tick%n",loader.omittedInitializers);
        }
    }
}
