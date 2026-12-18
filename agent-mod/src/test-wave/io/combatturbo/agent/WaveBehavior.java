package io.combatturbo.agent;
import java.util.*;
import java.io.*;
import java.lang.reflect.*; import java.lang.reflect.Method;
import java.lang.invoke.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.commons.*;
import com.fs.starfarer.api.combat.*;
import com.fs.starfarer.api.combat.listeners.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.WaveTests.*;

public final class WaveBehavior {
    public static int allocations;
    public static void allocated(){allocations++;}
    static final class Isolated extends ClassLoader{
        final Map<String,byte[]> override;
        Isolated(Map<String,byte[]> m){super(SYS);override=m;}
        @Override protected Class<?> loadClass(String key, boolean resolve)throws ClassNotFoundException{
            synchronized(getClassLoadingLock(key)){
                byte[] b=override.get(key.replace('.','/'));
                if(b==null)return super.loadClass(key,resolve);
                var c=findLoadedClass(key);if(c==null)c=defineClass(key,b,0,b.length);if(resolve)resolveClass(c);return c;
            }
        }
        Class<?> get(String internal)throws Exception{return loadClass(internal.replace('/','.'));}
    }
    // Observe execution of a specific NEW, not global heap traffic. No instrumentation is distributed.
    static byte[] counted(byte[] b,String alloc,boolean ship){
        var n=BytecodeChecks.read(b);for(var m:n.methods){
            if(ship?!m.name.equals("advance"):!m.name.matches("getWeapon(Base)?Range(Percent|Flat|Mult)Mod"))continue;
            int hits=0;for(var i:m.instructions.toArray())if(CollisionGridPatch.type(i,NEW,alloc)&&(!ship||++hits==2))
                m.instructions.insertBefore(i,new MethodInsnNode(INVOKESTATIC,"io/combatturbo/agent/WaveBehavior","allocated","()V",false));
        }return bytes(n);
    }
    static Object proxy(Class<?> t,InvocationHandler h){return Proxy.newProxyInstance(SYS,new Class<?>[]{t},h);}
    record Res(int bits,int calls,int alloc,int gets,Throwable failure){}
    static Res listener(Method fn,Class<?> it,String scenario)throws Throwable{
        List<Object> live=new ArrayList<>();int[] counts={0,0};
        var marker=new IllegalStateException("listener failure");
        Object manager=proxy(CombatListenerManagerAPI.class,(p,m,a)->{throw new AssertionError(m);});
        Object ship=proxy(ShipAPI.class,(p,m,a)->switch(m.getName()){
            case "getListenerManager" -> scenario.equals("manager-null")?null:manager;
            case "getListeners" -> {counts[1]++;ok(a[0]==it,"query type");yield live;}
            case "hasListenerOfClass" -> {ok(a[0]==it,"presence type");yield !scenario.equals("mismatched")&&!live.isEmpty();}
            case "addListener" -> {live.add(a[0]);yield null;}
            case "removeListener" -> {live.removeIf(x->x==a[0]);yield null;}
            default -> throw new AssertionError(m);});
        float[] values=switch(scenario){case "one","mismatched"->new float[]{2f};case "negative"->new float[]{-3,2};case "zero"->new float[]{0,-0f,1};case "nan"->new float[]{1,Float.intBitsToFloat(0x7fc00021),2};case "mutate","throw"->new float[]{1,-2,3};default->new float[0];};
        for(float f:values)live.add(proxy(it,(p,m,a)->{
            ok(m.getName().equals(fn.getName())&&a[0]==ship&&a[1]==null,"callback args");counts[0]++;
            if(scenario.equals("mutate")&&counts[0]==1){((ShipAPI)ship).removeListener(live.get(1));((ShipAPI)ship).addListener(p);}
            if(scenario.equals("throw")&&counts[0]==2)throw marker;
            return f;}));
        allocations=0;float out=0;Throwable ex=null;
        try{out=(float)fn.invoke(null,scenario.equals("ship-null")?null:ship,null);}
        catch(InvocationTargetException e){if(e.getCause()!=marker)throw e.getCause();ex=marker;}
        return new Res(Float.floatToRawIntBits(out),counts[0],allocations,counts[1],ex);
    }
    static byte[] exactShip(){
        String api=ListenerRangeFastpathPatch.SHIP;
        String ship="com/fs/starfarer/combat/entities/Ship",manager="L"+ListenerRangeFastpathPatch.L+"CombatListenerManagerAPI;";
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V17,ACC_PUBLIC|ACC_SUPER,ship,null,"java/lang/Object",new String[]{api});
        w.visitField(ACC_PUBLIC,"manager",manager,null,null).visitEnd();
        var c=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);c.visitCode();c.visitVarInsn(ALOAD,0);c.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);c.visitInsn(RETURN);c.visitMaxs(0,0);c.visitEnd();
        c=w.visitMethod(ACC_PUBLIC,"getListenerManager","()"+manager,null,null);c.visitCode();c.visitVarInsn(ALOAD,0);c.visitFieldInsn(GETFIELD,ship,"manager",manager);c.visitInsn(ARETURN);c.visitMaxs(0,0);c.visitEnd();
        c=w.visitMethod(ACC_PUBLIC,"hasListenerOfClass","(Ljava/lang/Class;)Z",null,null);c.visitCode();c.visitInsn(ICONST_0);c.visitInsn(IRETURN);c.visitMaxs(0,0);c.visitEnd();
        // No getListeners implementation: any attempted invocation fails the test.
        w.visitEnd();return w.toByteArray();
    }
    static void listeners(Pair pair)throws Throwable{
        var target=ListenerRangeFastpathPatch.TARGET;
        var a=new Isolated(Map.of(target,counted(pair.original(),"java/util/ArrayList",false))).get(target);
        var b=new Isolated(Map.of(target,counted(pair.edited(),"java/util/ArrayList",false))).get(target);
        for(String stem:List.of("WeaponRange","WeaponBaseRange"))for(String kind:List.of("Percent","Mult","Flat")){
            String name="get"+stem+kind+"Mod";Class<?> it=stem.equals("WeaponRange")?WeaponRangeModifier.class:WeaponBaseRangeModifier.class;
            var f=a.getMethod(name,ShipAPI.class,WeaponAPI.class);var g=b.getMethod(name,ShipAPI.class,WeaponAPI.class);
            for(var scenario:List.of("ship-null","manager-null","none","one","negative","zero","nan","mutate","throw","mismatched")){
                var x=listener(f,it,scenario);var y=listener(g,it,scenario);
                ok(x.bits()==y.bits()&&x.calls()==y.calls()&&(x.failure()==null)==(y.failure()==null),name+" "+scenario);
                if(scenario.equals("none"))ok(x.alloc()==1&&x.gets()==1&&y.alloc()==1&&y.gets()==1,"empty allocation");
                if(scenario.equals("mutate"))ok(x.calls()==3&&y.alloc()==1,"snapshot");
                if(scenario.equals("throw"))ok(y.failure()!=null,"exception identity");
            }
        }
        String shipName="com/fs/starfarer/combat/entities/Ship";
        var exact=new Isolated(Map.of(shipName,exactShip(),target,counted(pair.edited(),"java/util/ArrayList",false)));
        var ship=exact.get(shipName).getConstructor().newInstance();
        ship.getClass().getField("manager").set(ship,proxy(CombatListenerManagerAPI.class,(p,m,args)->{throw new AssertionError();}));
        allocations=0;
        for(String stem:List.of("WeaponRange","WeaponBaseRange"))for(String kind:List.of("Percent","Mult","Flat")){
            float result=(float)exact.get(target).getMethod("get"+stem+kind+"Mod",ShipAPI.class,WeaponAPI.class).invoke(null,ship,null);
            ok(result==(kind.equals("Mult")?1f:0f)&&allocations==0,"vanilla empty fast exit");
        }
        System.out.println("PASS exact-Ship typed fixture: all six empty paths retain zero snapshots and zero getListeners calls");
        System.out.println("PASS P1 real bytecode: 6 x 10 custom ShipAPI callback scenarios; raw float bits; live add/remove snapshot; exception identity; mismatched hasListener/getListeners preserves callback");
    }
    static byte[] template(Class<?> c,Map<String,String> remapping)throws Exception{
        try(var in=c.getResourceAsStream(c.getSimpleName()+".class")){var w=new ClassWriter(0);new ClassReader(in).accept(new ClassRemapper(w,new SimpleRemapper(remapping)),0);return w.toByteArray();}
    }
    static String name(Class<?> c){return c.getName().replace('.','/');}
    static void shipFixture()throws Throwable{
        var p=new ShipAdvanceEmptyModulesGuardPatch();String s=p.owner,g=ShipAdvanceEmptyModulesGuardPatch.WG;
        var map=Map.of(name(FixtureShip.class),s,name(FixtureGroup.class),g);var ship=template(FixtureShip.class,map);var gp=template(FixtureGroup.class,map);
        var eng=new PatchEngine(new Config(new Properties()),List.of(p));
        var out=eng.transform(SYS,s,null,null,ship);ok(out!=null,TurboRuntime.snapshot());
        for(boolean fast:new boolean[]{false,true})for(String mode:List.of("empty","populated","late")){
            var ld=new Isolated(Map.of(s,counted(fast?out:ship,"java/util/HashSet",true),g,gp));var c=ld.get(s);var h=ld.get(g);
            var me=c.getConstructor().newInstance();var gr=h.getConstructor().newInstance();
            var modules=(List)c.getField("payload").get(me);var groups=(List)c.getField("groups").get(me);var seen=(List)c.getField("observed").get(me);
            Object covered=new Object(),uncovered=new Object();((List)h.getField("weapons").get(gr)).add(covered);groups.add(gr);
            if(mode.equals("populated"))modules.addAll(List.of(covered,uncovered));
            if(mode.equals("late"))h.getField("callback").set(gr,(Runnable)()->modules.addAll(List.of(covered,uncovered)));
            allocations=0;c.getMethod("advance",float.class).invoke(me,1f);
            ok(allocations==(fast?0:1),"module-set allocation");
            ok(seen.equals(mode.equals("empty")?List.of():fast&&mode.equals("late")?List.of(covered,uncovered):List.of(uncovered)),"fixture behavior "+mode);
        }
        System.out.println("PASS P2 transformed executable fixture: target HashSet NEW 1 -> 0 in both cases; nonempty identity/order unchanged; late callback insertion uses not-contained branch without NPE");
    }
    static volatile Object sink;
    static final class Key{}
    static class CountingMap extends HashMap{int gets; public Object get(Object k){gets++;return super.get(k);}}
    static long bench(MethodHandle fn,Object repo,Class<?> key)throws Throwable{
        // Opaque invocation + escaped result per call; timings include a common dispatch/consumption cost.
        long t=System.nanoTime();for(int i=0;i<200000;i++)sink=(List)fn.invokeExact(repo,(Class)key);return System.nanoTime()-t;
    }
    static void clearSlots(Class<?> c,Object o)throws Exception{
        for(int i=0;i<4;i++)for(String prefix:List.of("io$ct$listKey","io$ct$listVal")){
            var f=c.getDeclaredField(prefix+i);f.setAccessible(true);ok(f.get(o)==null,"not invalidated: "+f);
        }
    }
    static void repositories(Pair pair)throws Throwable{
        String target=ObjectRepositoryGetListCachePatch.R;var ld0=new Isolated(Map.of(target,pair.original()));var ld1=new Isolated(Map.of(target,pair.edited()));
        var cl=new Class<?>[]{ld0.get(target),ld1.get(target)};MethodHandle[] fn=new MethodHandle[2];Object[] instances=new Object[2];
        byte[] key;try(var in=Key.class.getResourceAsStream("WaveBehavior$Key.class")){key=in.readAllBytes();}
        var name=name(Key.class);var k1=new Isolated(Map.of(name,key)).get(name);var k2=new Isolated(Map.of(name,key)).get(name);
        // In-memory Ship fixture Class only: the key is an opaque identity, not an initialized game ship.
        var ship=ShipAdvanceEmptyModulesGuardPatch.TARGET;var keyMap=Map.of(name(FixtureShip.class),ship);
        var hot=new Isolated(Map.of(ship,template(FixtureShip.class,keyMap))).get(ship);
        for(int j=0;j<2;j++){
            var c=cl[j];var o=c.getConstructor().newInstance();var other=c.getConstructor().newInstance();var m=c.getMethod("getList",Class.class);
            var a=(List)m.invoke(o,k1);a.add("visible");
            ok(m.invoke(o,k1)==a&&a.contains("visible")&&m.invoke(o,k2)!=a&&m.invoke(o,String.class)!=a&&m.invoke(other,k1)!=a,"live class identity and per-instance isolation");
            var nil=(List)m.invoke(o,new Object[]{null});ok(nil!=null&&m.invoke(o,new Object[]{null})==nil,"null key");
            m.invoke(o,k1);c.getMethod("clear").invoke(o);ok(m.invoke(o,k1)!=a&&((List)m.invoke(o,k1)).isEmpty(),"clear");
            var live=(List)m.invoke(o,String.class);c.getMethod("add",Object.class).invoke(o,"value");ok(live.equals(List.of("value")),"add visibility");
            c.getMethod("remove",Object.class).invoke(o,"value");ok(m.invoke(o,String.class)==live&&live.isEmpty(),"remove visibility");
            var stale=(List)m.invoke(o,String.class);((List)c.getMethod("getSaved").invoke(o)).add("replay");
            var resolve=c.getDeclaredMethod("readResolve");resolve.setAccessible(true);ok(resolve.invoke(o)==o&&m.invoke(o,String.class)!=stale&&((List)m.invoke(o,String.class)).equals(List.of("replay")),"readResolve rebuild");
            var probe=c.getConstructor().newInstance();var field=c.getDeclaredField("lists");field.setAccessible(true);var cm=new CountingMap();field.set(probe,cm);
            for(int i=0;i<200000;i++)m.invoke(probe,hot);ok(cm.gets==(j==0?200000:1),"map probe count");
            var alt=c.getConstructor().newInstance();var counts=new CountingMap();field.set(alt,counts);
            Class<?>[] keys={hot,k1,k2,String.class};Object[] live4=new Object[4];
            for(int i=0;i<200000;i++){
                int slot=i&3;Object got=m.invoke(alt,keys[slot]);
                if(i<4)live4[slot]=got;else ok(got==live4[slot],"alternating identity");
            }
            ok(counts.gets==(j==0?200000:4),"alternating map.get "+counts.gets);
            if(j==1){
                m.invoke(alt,keys[0]);m.invoke(alt,Long.class);ok(counts.gets==5,"fifth cold miss");
                for(int i=1;i<4;i++)ok(m.invoke(alt,keys[i])==live4[i],"resident identity");
                ok(counts.gets==5,"unexpected eviction");
                ok(m.invoke(alt,keys[0])==live4[0] && counts.gets==6,"evicted oldest miss; Map list still live");
                c.getMethod("clear").invoke(alt);clearSlots(c,alt);
                for(int i=0;i<4;i++)ok(m.invoke(alt,keys[i])!=live4[i],"stale after clear");
                ((List)c.getMethod("getSaved").invoke(alt)).add("replay");resolve.invoke(alt);clearSlots(c,alt);
                ok(((List)m.invoke(alt,String.class)).equals(List.of("replay")),"replay stale");
            }
            instances[j]=o;fn[j]=MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(List.class,Object.class,Class.class));m.invoke(o,hot);
        }
        for(int i=0;i<5;i++)for(int j=0;j<2;j++)bench(fn[j],instances[j],hot);
        long[][] times=new long[2][7];for(int i=0;i<7;i++)for(int ord=0;ord<2;ord++){int j=(ord+i)&1;times[j][i]=bench(fn[j],instances[j],hot);}
        Arrays.sort(times[0]);Arrays.sort(times[1]);
        System.out.printf(Locale.ROOT,"PASS P3 real ObjectRepository; 4 alternating keys x 200000 total Map.get 200000 -> 4, fifth-key eviction, all clear/readResolve slots null; repeated 200000 getList(Ship.class) map.get 200000 -> 1; median of 7 x 200000 after warmup, original %.3f ms, transformed %.3f ms (%.2fx). Synthetic, not FPS.%n",times[0][3]/1e6,times[1][3]/1e6,(double)times[0][3]/times[1][3]);
    }

    static void concurrentRepositoryReads(Pair pair) throws Exception {
        String target=ObjectRepositoryGetListCachePatch.R;
        var repository=new Isolated(Map.of(target,pair.edited())).get(target);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(8);
        var gate=new java.util.concurrent.CyclicBarrier(8);
        var jobs=new ArrayList<java.util.concurrent.Future<Object[]>>();
        var method=repository.getMethod("getList",Class.class);
        var instance=repository.getConstructor().newInstance();
        Class<?>[] keys={String.class,Integer.class,Long.class,Float.class,Double.class,Byte.class,Short.class,Boolean.class};
        try {
            for(int i=0;i<8;i++){
                int offset=i;
                jobs.add(pool.submit(()->{
                    var seen=new Object[keys.length];
                    gate.await(10,java.util.concurrent.TimeUnit.SECONDS);
                    for(int step=0;step<4_000;step++){
                        int k=(offset+step)&7;
                        Object list=method.invoke(instance,keys[k]);
                        if(seen[k]==null) seen[k]=list;
                        else ok(seen[k]==list,"repository returned wrong class list during cache churn");
                    }
                    return seen;
                }));
            }
            Object[] first=jobs.get(0).get(20,java.util.concurrent.TimeUnit.SECONDS);
            for(var job:jobs) {
                Object[] result=job.get(20,java.util.concurrent.TimeUnit.SECONDS);
                for(int k=0;k<keys.length;k++)
                    ok(first[k]==result[k],"repository returned split live lists after concurrent cold miss");
            }
            var mixed=new ArrayList<java.util.concurrent.Future<Void>>();var start=new java.util.concurrent.CyclicBarrier(8);
            var add=repository.getMethod("add",Object.class);var remove=repository.getMethod("remove",Object.class);
            for(int i=0;i<8;i++){final int worker=i;mixed.add(pool.submit(()->{start.await();
                for(int j=0;j<400;j++){String val=worker+":"+j;
                    if((worker&1)==0){ok(Boolean.TRUE.equals(add.invoke(instance,val)),"repo add");ok(Boolean.TRUE.equals(remove.invoke(instance,val)),"repo remove");}
                    else ok(method.invoke(instance,String.class)==first[0],"repo live list identity under write");}
                return null;}));}
            for(var task:mixed)task.get(20,java.util.concurrent.TimeUnit.SECONDS);
            ok(((java.util.List)method.invoke(instance,String.class)).isEmpty(),"stale repository writes");
            var distinct=Collections.newSetFromMap(new IdentityHashMap<Object,Boolean>());
            distinct.addAll(Arrays.asList(first));
            ok(distinct.size()==keys.length,"repository cache key alias");
        } finally {
            pool.shutdownNow();
        }
        System.out.println("PASS P3 concurrent real ObjectRepository: 8 workers, 32000 lookups plus 1600 concurrent add/remove pairs and 1600 reads");
    }
}
