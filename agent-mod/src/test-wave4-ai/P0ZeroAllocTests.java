package io.combatturbo.agent.ai;

import io.combatturbo.agent.FastGridState;
import java.lang.reflect.Field;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** No game bootstrap. Allocation budgets are for fixture operations, not FPS or live JFR. */
public final class P0ZeroAllocTests {
    static volatile Object escaped;
    static final com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static Field field(Class<?> c,String name)throws Exception{
        var f=c.getDeclaredField(name);f.setAccessible(true);return f;
    }
    static Object[] backing(Iterator<?> it)throws Exception{return (Object[])field(it.getClass(),"values").get(it);}
    static void empty(Object[] a){for(Object o:a)check(o==null,"retained reference");}
    interface Op {void run()throws Exception;}
    static void budget(String id,Op op,int count,double limit)throws Exception{
        for(int i=0;i<3000;i++)op.run();
        long before=bean.getCurrentThreadAllocatedBytes();
        for(int i=0;i<count;i++)op.run();
        double b=(bean.getCurrentThreadAllocatedBytes()-before)/(double)count;
        System.out.printf(Locale.ROOT,"METRIC P0 %s %.2f B/op%n",id,b);
        check(b<limit,id+" allocation guard: "+b);
    }
    static Iterator<Object> query(FastGridState g){return g.query(0,0,0,0);}
    static void callbackRemove()throws Exception{
        // Two cells put the callback at the head or middle with both short and spilled output.
        for(boolean nested:new boolean[]{false,true})for(int prefix:new int[]{1,3,4,5,7})
        for(boolean head:new boolean[]{false,true})for(boolean hash:new boolean[]{false,true})
        for(boolean equal:new boolean[]{false,true}){
            if(hash&&prefix<4||!hash&&prefix>4)continue;
            var g=new FastGridState(3,1);var expected=new ArrayList<Object>();
            Object tail=new Object(),extra=new Object(),freeA=new Object(),freeB=new Object();
            for(int i=0;i<prefix;i++){Object o=new Object();expected.add(o);g.addCell((head||i!=prefix-1)?0:1,0,o);}
            // A pre-existing free-list node would be followed by the old iterator.
            class Del {
                boolean armed=true;
                void del(){if(!armed)return;armed=false;g.removeCell(1,0,this);g.addCell(1,0,extra);}
                public int hashCode(){if(hash)del();return 11475;}
                public boolean equals(Object x){if(!hash&&armed){del();return equal;}return this==x;}
            }
            var bad=new Del();g.addCell(1,0,bad);g.addCell(1,0,tail);
            g.addCell(2,0,freeA);g.addCell(2,0,freeB);g.removeCell(2,0,freeA);g.removeCell(2,0,freeB);
            expected.add(tail);expected.add(extra);Iterator<?> out;
            if(nested){
                class Trigger{
                    Iterator<?> captured;
                    public boolean equals(Object x){if(captured==null)captured=g.query(0,1,0,0);return this==x;}
                }
                var trigger=new Trigger();g.addCell(2,0,new Object());g.addCell(2,0,trigger);
                g.query(2,2,0,0);out=trigger.captured;
            }else out=g.query(0,1,0,0);
            check(!bad.armed,"removal callback never ran");
            for(Object e:expected)check(out.hasNext()&&out.next()==e,"removed/reused node escaped or wrong successor");
            check(!out.hasNext(),"traversed free list or duplicated reused slot");
        }
        System.out.println("PASS P0c mutable grid: head/middle, linear equal true/false, spill promotion/hash, recursive local, ABA reuse and owner append");
    }
    static void grid()throws Exception{
        int n=512;Object[] keys=new Object[n];var g=new FastGridState(200,100);
        for(int i=0;i<n;i++){
            keys[i]=new Object();g.addCell(0,0,keys[i]);
            if(i==0)check(((int[])field(FastGridState.class,"next").get(g)).length==64,"no sparse upfront growth");
            if(i==63)check(((int[])field(FastGridState.class,"next").get(g)).length==128,"normal doubling on first overflow");
        }
        var held=new ArrayList<Iterator<Object>>();
        var live=Collections.newSetFromMap(new IdentityHashMap<Object[],Boolean>());
        for(int i=0;i<12;i++){var it=query(g);check(it.next()==keys[0]&&live.add(backing(it)),"exclusive early break");held.add(it);}
        g.removeCell(0,0,keys[1]);
        for(var it:held){for(int i=1;i<n;i++)check(it.next()==keys[i],"stable order after mutation");check(backing(it)==null&&!it.hasNext(),"release once");}
        for(Object[] a:live)empty(a);
        var one=query(g);Object[] a=backing(one);while(one.hasNext())one.next();
        var two=query(g);check(backing(two)==a&&!one.hasNext(),"reuse only backing");while(two.hasNext())two.next();
        try{one.next();throw new AssertionError("revived");}catch(NoSuchElementException ok){}
        class ErrorKey {
            boolean armed;
            public int hashCode(){if(armed)throw new IllegalStateException("expected");return 7;}
        }
        var bad=new ErrorKey();g.addCell(0,0,bad);bad.armed=true;
        try{query(g);throw new AssertionError("missing original failure");}catch(IllegalStateException e){check("expected".equals(e.getMessage()),"original error");}
        Object ownerScratch=((ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null)).get();
        checkFailedScratch(ownerScratch);bad.armed=false;
        var retry=query(g);check(backing(retry)==a,"exception returns original buffer");for(int j=0;j<n;j++)if(j!=1)check(retry.next()==keys[j],"retry identity/order "+j);
        check(retry.next()==bad&&!retry.hasNext(),"complete 512 retry sequence");
        var bar=new CyclicBarrier(6);var workers=Executors.newFixedThreadPool(6);
        FastGridState.publishReadOnlyAiPhase();
        try{var jobs=new ArrayList<Callable<Object[]>>();
            for(int t=0;t<6;t++)jobs.add(()->{
                var it=query(g);Object[] ar=backing(it);bar.await(10,TimeUnit.SECONDS);
                for(int i=0;i<n;i++)if(i!=1)check(it.next()==keys[i],"frozen order");
                check(it.next()==bad&&!it.hasNext(),"frozen tail");return ar;
            });
            var uniq=Collections.newSetFromMap(new IdentityHashMap<Object[],Boolean>());
            for(var f:workers.invokeAll(jobs)){var ar=f.get();empty(ar);check(uniq.add(ar),"worker buffers distinct");}
            budget("grid/512-drained",()->{var it=query(g);escaped=it;while(it.hasNext())it.next();},12000,128);
        }finally{workers.shutdownNow();FastGridState.endReadOnlyAiPhase();}
        // Reentrant >4 spill uses a distinct LinkedHashSet result. A hash
        // callback also expands the owner's live grid after the outer scan
        // has begun. Only the frozen path may cache array references.
        var nestedGrid=new FastGridState(2,1);
        class Callback {
            Iterator<Object> nested;boolean once;
            public int hashCode(){
                if(!once){once=true;nested=nestedGrid.query(1,1,0,0);
                    for(int i=10;i<110;i++)nestedGrid.addCell(0,0,keys[i]);}
                return 17;
            }
        }
        var cb=new Callback();nestedGrid.addCell(0,0,cb);
        for(int i=1;i<10;i++)nestedGrid.addCell(0,0,keys[i]);
        for(int i=0;i<32;i++)nestedGrid.addCell(1,0,keys[i]);
        var outside=nestedGrid.query(0,0,0,0);
        check(outside.next()==cb,"outer hash callback");for(int i=1;i<110;i++)check(outside.next()==keys[i],"owner growth visible");
        check(!outside.hasNext(),"outer end");nestedGrid.removeCell(1,0,keys[2]);
        for(int i=0;i<32;i++)check(cb.nested.next()==keys[i],"long-held recursive snapshot");
        check(!cb.nested.hasNext(),"recursive end");
        var oversize=new FastGridState(2,1);
        for(int i=0;i<32769;i++)oversize.addCell(0,0,new Object());
        var huge=query(oversize);var ar=backing(huge);while(huge.hasNext())huge.next();
        check(ar.length==32769,"oversize detached exact");empty(ar);
        Object hugeScratch=((ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null)).get();
        // Scheme D intentionally retains the peak until 64 completed small scans.
        for(int i=0;i<6;i++)oversize.addCell(1,0,keys[i]);
        for(int i=0;i<64;i++){var it=oversize.query(1,1,0,0);while(it.hasNext())it.next();}
        for(String name:List.of("scratchOut","keys","hash","stamp","touched","idHash","idStamp","idTouched")){
            Object arr=field(hugeScratch.getClass(),name).get(hugeScratch);
            check(arr==null||java.lang.reflect.Array.getLength(arr)<=(List.of("stamp","touched","idStamp","idTouched").contains(name)?16384:8192),"high-water "+name);
        }
        var small=oversize.query(1,1,0,0);for(int i=0;i<6;i++)check(small.next()==keys[i],"small after oversize");
        check(!small.hasNext(),"small exhausted");
        var free=((ThreadLocal<?>)field(FastGridState.class,"FREE").get(null)).get();
        Object[][] bins=(Object[][])field(free.getClass(),"entries").get(free);
        check(bins.length==13*4,"13 capped buckets");
        for(int i=0;i<bins.length;i++)if(bins[i]!=null){Object[] v=bins[i];check(v!=ar&&v.length<=32768,"oversize retained");empty(v);
            check(32-Integer.numberOfLeadingZeros(Math.max(8,v.length)-1)-3==i/4,"bucket mismatch");}
        var clear=FastGridState.class.getDeclaredMethod("clearRefs",Object[].class,int.class);clear.setAccessible(true);
        var give=FastGridState.class.getDeclaredMethod("giveBack",Object[].class,int.class);give.setAccessible(true);
        for(int dirty:new int[]{15,16,4095,4096,4097,32769}){
            Object[] probe=new Object[dirty+1];Arrays.fill(probe,bad);clear.invoke(null,probe,dirty);
            check(probe[dirty]==bad,"only dirty prefix cleared");probe[dirty]=null;empty(probe);
            probe=new Object[dirty];Arrays.fill(probe,bad);give.invoke(null,probe,dirty);empty(probe);
            if(dirty==32769)for(Object[] bin:bins)check(bin!=probe,"oversize giveBack not pooled");
        }
        ((ThreadLocal<?>)field(FastGridState.class,"FREE").get(null)).remove(); // independent cold-pool fixture
        var mix=new FastGridState(2,1);for(int i=0;i<300;i++){mix.addCell(1,0,keys[i]);if(i<6)mix.addCell(0,0,keys[i]);}
        Iterator<Object> seed=mix.query(1,1,0,0);while(seed.hasNext())seed.next();
        Object sc=((ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null)).get();
        var f=field(sc.getClass(),"scratchOut");Object[] persistent=(Object[])f.get(sc);
        for(int i=0;i<600;i++){int cell=i&1;var it=mix.query(cell,cell,0,0);
            check(backing(it)!=persistent&&backing(it).length==(cell==0?6:300)&&it.next()==keys[0],"abandoned detached result size/isolation");
            check(persistent==f.get(sc),"insert reallocated after warmup");}
        empty(persistent);
        budget("grid/mixed-6+300-break",()->{for(int c=0;c<2;c++){var it=mix.query(c,c,0,0);escaped=it;it.next();}},10000,1360);
        System.out.println("PASS P0b grid: mixed 6/300 early break; persistent scratch, exact detached size, cleared references, 13 x 4 cap and bucket isolation");
    }
    static void checkFailedScratch(Object sc)throws Exception{
        Object[] out=(Object[])field(sc.getClass(),"scratchOut").get(sc);
        check(field(sc.getClass(),"used").getInt(sc)==0&&out!=null&&out==field(sc.getClass(),"keys").get(sc),"failed scan scratch state");
        empty(out);
    }
    static void gridPhase2()throws Exception{
        FastGridState.releaseThreadCaches();
        class Custom { public boolean equals(Object o){return this==o;} }
        var id=field(FastGridState.class,"identityOnly");var nx=field(FastGridState.class,"next");
        Object[] k=new Object[900];var g=new FastGridState(19,5);
        for(int i=0;i<k.length;i++){k[i]=i==0?null:new Object();g.addCell(1,0,k[i]);g.addCell(1,0,k[i]);}
        check(id.getBoolean(g),"identity/null only");var iter=g.query(1,1,0,0);
        for(Object o:k)check(iter.next()==o,"order through linear-to-hash promotion");check(!iter.hasNext(),"prev/duplicate");
        Object sc=((ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null)).get();
        var copy=new FastGridState(19,5);copy.addCell(1,0,k[1]);copy.addCell(1,0,k[2]);copy.query(1,1,0,0);
        check(((int[])nx.get(copy)).length==2048,"same dimensions warm hint");
        var ge=field(FastGridState.class,"gen");check(ge.get(g)==null&&ge.get(copy)==null,"identity init/grow without generations");
        empty((Object[])field(sc.getClass(),"scratchOut").get(sc));
        // Same dimensions with only two entities: hold the observed peak then decay by tier.
        int last=2048;boolean decayed=false;for(int i=0;i<160;i++){var small=new FastGridState(19,5);small.addCell(0,0,k[1]);
            int cap=((int[])nx.get(small)).length;check(cap>=64&&cap<=last&&cap<=16384,"hint bounds");if(i<6)check(cap==2048,"no per-get halving");
            if(cap<last)decayed=true;last=cap;}check(decayed&&last==64,"low sustained demand decays");
        g.removeCell(1,0,k[3]);check(((int[])ge.get(g)).length==((int[])nx.get(g)).length,"first remove allocates gen");
        var ab=new FastGridState(2,1);for(int i=0;i<20;i++)ab.addCell(0,0,k[i]);for(int i=0;i<500;i++)ab.addCell(0,0,k[i%2]);
        var abIt=ab.query(0,0,0,0);for(int i=0;i<20;i++)check(abIt.next()==k[i],"ABAB order including null");check(!abIt.hasNext(),"ABAB unique");empty((Object[])field(sc.getClass(),"scratchOut").get(sc));
        System.out.println("PASS Phase2C identity generation lazy through growth; first remove allocates, ABAB/null and clean sparse table, peak hysteresis 2048 -> 64");
        var cold=new FastGridState(19,6);cold.addCell(0,0,k[1]);check(((int[])nx.get(cold)).length==64,"different dimensions cold");
        var custom=new Custom();copy.addCell(1,0,custom);copy.removeCell(1,0,custom);
        check(!id.getBoolean(copy),"permanently non-identity after custom equality");
        check(sc==((ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null)).get(),"cross-grid owner scratch");
        System.out.println("PASS Phase2A identity null/duplicate/promotion, sticky demotion, dimensions hint and shared producer");
    }
    static void lifecycle()throws Exception{
        Object[] orphan={null};Thread t=new Thread(()->orphan[0]=FastGridState.publishReadOnlyAiPhaseToken());
        t.start();t.join();check(orphan[0]!=null&&!FastGridState.readOnlyAiPhase(),"dead owner not frozen");
        var g=new FastGridState(1,1);for(int i=0;i<7;i++)g.addCell(0,0,new Object());
        Object tok=FastGridState.publishReadOnlyAiPhaseToken();
        try{
            try{FastGridState.publishReadOnlyAiPhaseToken();throw new AssertionError("duplicate owner");}catch(IllegalStateException ok){}
            try{FastGridState.endReadOnlyAiPhase(orphan[0]);throw new AssertionError("stale owner");}catch(IllegalStateException ok){}
            java.util.concurrent.atomic.AtomicBoolean rejected=new java.util.concurrent.atomic.AtomicBoolean();
            Thread stranger=new Thread(()->{try{FastGridState.endReadOnlyAiPhase(tok);}catch(IllegalStateException ok){rejected.set(true);}});
            stranger.start();stranger.join();check(rejected.get()&&FastGridState.readOnlyAiPhase(),"live owner exclusive");
            var q=(ThreadLocal<?>)field(FastGridState.class,"QUERY").get(null);
            var f=(ThreadLocal<?>)field(FastGridState.class,"FREE").get(null);
            var st=(ThreadLocal<?>)field(SharedStateRuntime.class,"STATE").get(null);
            var weak=new java.util.concurrent.atomic.AtomicReferenceArray<java.lang.ref.WeakReference<?>>(3);
            CountDownLatch captured=new CountDownLatch(1);
            try(var pool=new CombatWorkerPool(1)){
                check(pool.run(64,i->{
                    if(CombatWorkerPool.isWorkerThread()){
                        var iter=query(g);while(iter.hasNext())iter.next();
                        weak.set(0,new java.lang.ref.WeakReference<>(q.get()));weak.set(1,new java.lang.ref.WeakReference<>(f.get()));
                        weak.set(2,new java.lang.ref.WeakReference<>(st.get()));captured.countDown();
                    }else try{check(captured.await(10,TimeUnit.SECONDS),"worker cache fixture timed out");}
                    catch(InterruptedException e){throw new AssertionError(e);}
                }),"worker query task");
            }
            check(captured.getCount()==0,"captured worker caches");
            for(int i=0;i<100&&(!weak.get(0).refersTo(null)||!weak.get(1).refersTo(null)||!weak.get(2).refersTo(null));i++){
                System.gc();Thread.sleep(10);
            }
            for(int i=0;i<3;i++)check(weak.get(i).refersTo(null),"worker cache reachable after close "+i);
        }finally{FastGridState.endReadOnlyAiPhase(tok);}
        Class<?> lc=Class.forName(ParallelAiRuntime.class.getName()+"$Live");var ctor=lc.getDeclaredConstructor();ctor.setAccessible(true);
        Object live=ctor.newInstance();var clear=lc.getDeclaredMethod("clear");clear.setAccessible(true);
        ((Runnable)field(lc,"publish").get(live)).run();check(FastGridState.readOnlyAiPhase(),"live published");clear.invoke(live);clear.invoke(live);
        check(!FastGridState.readOnlyAiPhase()&&field(lc,"phaseToken").get(live)==null,"Live clear idempotent");
        try(var batch=new ParallelAiRuntime.Batch(1)){
            batch.begin();batch.allowWorkersForTests();int n=ParallelAiRuntime.MIN_FAST,total=n+2;Object[] actors=new Object[total];
            for(int i=0;i<n;i++){actors[i]=new Object();batch.add(ParallelAiRuntime.WAVE1,actors[i],i);}
            for(int i=n;i<total;i++){actors[i]=new Object();batch.add(ParallelAiRuntime.SAFE,actors[i],i);}
            var replay=new ArrayList<Object>();var owner=Thread.currentThread();var dispatched=new java.util.concurrent.atomic.AtomicInteger();
            var parallelCounts=new java.util.concurrent.atomic.AtomicIntegerArray(total);var ownerCounts=new int[total];
            var seen=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var failure=new IllegalStateException("cleanup"){
                @Override public void printStackTrace(java.io.PrintWriter out){seen.set(this);super.printStackTrace(out);}
            };
            var poolField=field(batch.getClass(),"pool");Object[] prior={null};
            try{
                boolean ok=batch.finish((actor,dt)->{
                    int idx=(int)dt;
                    check(actor==actors[idx],"actor/dt identity");
                    if(CombatWorkerPool.inParallelTask()){dispatched.incrementAndGet();parallelCounts.incrementAndGet(idx);}
                    else{check(Thread.currentThread()==owner,"replay owner");ownerCounts[idx]++;replay.add(actor);}
                },()->{},()->{try{prior[0]=poolField.get(batch);}catch(Exception e){throw new AssertionError(e);}throw failure;});
                check(!ok&&batch.tripped()&&seen.get()==failure&&(failure.getClass().getSimpleName()+": cleanup").equals(System.getProperty("io.combatturbo.ai.lastTrip")),"cleanup fault identity");
                check(prior[0]!=null&&poolField.get(batch)==null&&!((CombatWorkerPool)prior[0]).run(1,i->{}),"worker pool closed");
                check(dispatched.get()==n&&replay.equals(Arrays.asList(actors[n],actors[n+1])),"only undispatched SAFE actors replayed in owner order");
                for(int i=0;i<total;i++)check(parallelCounts.get(i)+ownerCounts[i]==1,"exactly-once actor "+i);
            }catch(Throwable ex){if(ex instanceof Error e)throw e;throw new AssertionError(ex);}
        }
        System.out.println("PASS grid lifecycle: orphan recovery, token ownership, cleanup trip/closed pool/exactly-once undispatched owner replay, Live.clear and worker cache collection");
    }
    static final class Types {Object value=new Object();}
    static final class Loader extends ClassLoader {
        Loader(){super(P0ZeroAllocTests.class.getClassLoader());}
        Object twins()throws Exception{
            String name="fixture/P0Twin";
            var cw=new ClassWriter(0);cw.visit(V17,ACC_PUBLIC,name,null,"java/lang/Object",null);
            cw.visitField(ACC_PUBLIC,"same","Ljava/lang/Object;",null,null).visitEnd();
            cw.visitField(ACC_PUBLIC,"same","Ljava/lang/String;",null,null).visitEnd();
            var m=cw.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);m.visitCode();
            m.visitVarInsn(ALOAD,0);m.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
            m.visitInsn(RETURN);m.visitMaxs(1,1);m.visitEnd();cw.visitEnd();var bytes=cw.toByteArray();
            return defineClass("fixture.P0Twin",bytes,0,bytes.length).getConstructor().newInstance();
        }
    }
    static void typed()throws Exception{
        Object[] objs={new Loader().twins(),new Loader().twins()};Object[] markers={new Object(),new Object()};
        for(int i=0;i<2;i++)for(Field f:objs[i].getClass().getDeclaredFields())
            f.set(objs[i],f.getType()==String.class?"string":markers[i]);
        try{DualLaneGate.typed(objs[0],"fixture.P0Twin","absent","int");throw new AssertionError();}
        catch(NoSuchFieldException e){check(e.getMessage().equals("fixture.P0Twin.absent:int"),"diagnostic exact");}
        var ex=Executors.newFixedThreadPool(6);
        try{var jobs=new ArrayList<Callable<Void>>();
            for(int w=0;w<6;w++)jobs.add(()->{for(int i=0;i<3000;i++){
                int j=i&1;check(DualLaneGate.typed(objs[j],"fixture.P0Twin","same","java.lang.Object")==markers[j],"loader/descriptor");
                check(DualLaneGate.typed(objs[j],"fixture.P0Twin","same","java.lang.String")=="string","same-name descriptor");
            }return null;});for(var f:ex.invokeAll(jobs))f.get();
        }finally{ex.shutdownNow();}
        var node=new ClassNode();
        try(var in=DualLaneGate.class.getResourceAsStream("DualLaneGate.class")){new ClassReader(in).accept(node,0);}
        var expected=Map.of("actor",2,"vanillaSystemAI",2,"typed",1,"vanillaTime",1,"bayType",1,"listener",1);
        var checked=new HashMap<String,Integer>();
        for(var m:node.methods)if(expected.containsKey(m.name)){
            int concat=0;for(var ins:m.instructions)if(ins instanceof InvokeDynamicInsnNode d&&d.bsm.getOwner().equals("java/lang/invoke/StringConcatFactory"))concat++;
            check(concat==(m.name.equals("typed")?1:0),"concat bytecode: "+m.name);checked.merge(m.name,1,Integer::sum);
        }
        check(checked.equals(expected),"all six original paths and both reason-aware overloads: "+checked);
        budget("typed/hit",()->escaped=DualLaneGate.typed(objs[0],"fixture.P0Twin","same","java.lang.Object"),80000,1);
        System.out.println("PASS P0 typed: all eight concat paths, exact diagnostic, duplicate descriptors and two loaders x six threads");
    }
    enum Key {K0,K1,K2,K3,K4,K5,K6,K7,K8,K9,K10,K11,K12,K13,K14,K15,K16,K17,K18,K19,K20,K21,K22,K23,K24,K25,K26,K27,K28,K29,K30,K31,K32,K33,K34,K35,K36,K37,K38,K39,K40,K41,K42,K43,K44,K45,K46,K47,K48,K49,K50,K51,K52,K53,K54,K55,K56,K57,K58,K59,K60,K61,K62,K63,K64,K65,K66,K67,K68,K69,K70,K71,K72,K73,K74,K75,K76,K77,K78,K79,K80,K81,K82,K83,K84,K85,K86,K87,K88,K89,K90,K91,K92,K93,K94,K95,K96,K97,K98,K99,K100,K101,K102,K103,K104,K105,K106,K107,K108,K109,K110,K111,K112,K113,K114,K115,K116,K117,K118,K119,K120,K121,K122,K123,K124,K125,K126,K127,K128,K129,K130,K131,K132,K133,K134,K135,K136,K137,K138,K139,K140,K141,K142,K143,K144,K145,K146,K147,K148,K149,K150,K151,K152,K153,K154,K155,K156,K157,K158,K159,K160,K161,K162,K163,K164,K165,K166,K167,K168,K169,K170,K171,K172,K173,K174,K175,K176,K177,K178,K179,K180,K181,K182,K183,K184,K185,K186,K187,K188,K189,K190,K191,K192,K193,K194,K195,K196,K197,K198,K199,K200,K201,K202,K203,K204,K205,K206,K207,K208,K209,K210,K211,K212,K213,K214,K215,K216,K217,K218,K219,K220,K221,K222,K223,K224,K225,K226,K227,K228,K229,K230,K231,K232,K233,K234,K235,K236,K237,K238,K239,K240,K241,K242,K243,K244,K245,K246,K247,K248,K249,K250,K251,K252,K253,K254,K255}
    enum Other {A,B}
    static final class Data {Object custom;Data(Object o){custom=o;}}
    static final Class<?> SH=SharedStateRuntime.class;
    static Map<?,?> active()throws Exception{return (Map<?,?>)field(SH,"FLAG_SNAPSHOTS").get(null);}
    static int idle()throws Exception{return field(SH,"freeCount").getInt(null);}
    static Object[][] pool()throws Exception{return (Object[][])field(SH,"FREE").get(null);}
    static void flags()throws Exception{
        SharedStateRuntime.resetBattle();
        var keys=Key.values();Object id=new Object(),mark=new Object();var raw=new EnumMap<Key,Data>(Key.class);
        raw.put(keys[0],new Data(mark));raw.put(keys[1],new Data(null));SharedStateRuntime.enterParallelCall();
        try{
            SharedStateRuntime.beforeFlagsWrite(id,raw);var first=(Object[])active().get(id);
            check(SharedStateRuntime.foreignGetCustom(id,keys[0])==mark&&SharedStateRuntime.foreignHasFlag(id,keys[1])==1,"flag values");
            SharedStateRuntime.beginWave();empty(first);check(idle()==1&&pool()[0]==first,"wave returns");
            raw.remove(keys[1]);SharedStateRuntime.beforeFlagsWrite(id,raw);
            check(active().get(id)==first&&SharedStateRuntime.foreignHasFlag(id,keys[1])==0,"wave 2 reuse/clean");
            SharedStateRuntime.endWave();
            var broken=new LinkedHashMap<Key,Object>();broken.put(keys[0],new Data(mark));broken.put(keys[1],new Object());
            try{SharedStateRuntime.beforeFlagsWrite(id,broken);throw new AssertionError("missing reflection failure");}
            catch(IllegalStateException e){check(e.getCause() instanceof NoSuchFieldException,"exception type");}
            check(idle()==1&&pool()[0]==first&&active().isEmpty(),"exception returns unpublished array");empty(first);
            SharedStateRuntime.beforeFlagsWrite(id,Map.of(Other.A,new Data(mark)));
            var small=(Object[])active().get(id);int smallLength=Other.values().length+1; // null key has its own final slot.
            check(small.length==smallLength&&small[smallLength-1]==null&&idle()==1&&pool()[0]==first,"mismatched enum length preserved with empty null-key tail");SharedStateRuntime.endWave();
            SharedStateRuntime.beforeFlagsWrite(id,raw);check(active().get(id)==first&&idle()==1&&pool()[0]==small&&pool()[0].length==smallLength,"matched array swap removal");SharedStateRuntime.endWave();
            budget("flags/cycle-"+keys.length,()->{SharedStateRuntime.beforeFlagsWrite(id,raw);SharedStateRuntime.endWave();},30000,500);
            for(int i=0;i<4103;i++)SharedStateRuntime.beforeFlagsWrite(new Object(),raw);
            SharedStateRuntime.endWave();check(idle()==4096&&active().isEmpty(),"pool capped");
            for(Object[] arr:pool())empty(arr);
            SharedStateRuntime.resetBattle();check(idle()==0&&active().isEmpty(),"battle reset");empty(pool());
        }finally{SharedStateRuntime.exitParallelCall();SharedStateRuntime.resetBattle();}
        // Force six overlapping pre-publication snapshots of the same key.
        // This exercises defensive putIfAbsent losers even without the usual flags monitor.
        var executor=Executors.newFixedThreadPool(6);var barrier=new CyclicBarrier(6);
        try{var jobs=new ArrayList<Callable<Void>>();
            for(int w=0;w<6;w++)jobs.add(()->{
                var entry=new AbstractMap.SimpleImmutableEntry<Key,Object>(keys[0],new Data(mark)){
                    @Override public Object getValue(){try{barrier.await(10,TimeUnit.SECONDS);}catch(Exception e){throw new AssertionError(e);}return super.getValue();}
                };
                var src=new AbstractMap<Key,Object>(){public Set<Map.Entry<Key,Object>> entrySet(){return Collections.singleton(entry);}};
                SharedStateRuntime.enterParallelCall();
                try{SharedStateRuntime.beforeFlagsWrite(id,src);check(SharedStateRuntime.foreignGetCustom(id,keys[0])==mark,"winner value");}
                finally{SharedStateRuntime.exitParallelCall();}return null;
            });for(var f:executor.invokeAll(jobs))f.get();
            check(active().size()==1&&idle()==5,"all five losers recycled");SharedStateRuntime.endWave();
            check(idle()==6,"winner returned after rendezvous");for(int i=0;i<6;i++)empty(pool()[i]);
        }finally{executor.shutdownNow();SharedStateRuntime.resetBattle();}
        System.out.println("PASS P0 flags: two waves, mismatched enum length, exception, five race losers, 4103/4096 pool cap and battle reset");
    }
    public static void faultingAdvance(Object actor,float dt){throw MARKER;}
    static final RuntimeException MARKER=new IllegalStateException("expected serial callback");
    static void phaseFailure()throws Exception{
        Object token=FastGridState.publishReadOnlyAiPhaseToken();
        try{
            try{FastGridState.endReadOnlyAiPhase(new Object());throw new AssertionError("wrong token");}catch(IllegalStateException good){}
            var state=(ThreadLocal)field(ParallelAiRuntime.class,"LIVE").get(null);
            Class<?> lc=Class.forName(ParallelAiRuntime.class.getName()+"$Live");
            var ctor=lc.getDeclaredConstructor();ctor.setAccessible(true);Object live=ctor.newInstance();state.set(live);
            try{
                field(lc,"depth").setInt(live,1);field(lc,"staged").setBoolean(live,true);
                field(lc,"handle").set(live,java.lang.invoke.MethodHandles.lookup().findStatic(P0ZeroAllocTests.class,"faultingAdvance",
                    java.lang.invoke.MethodType.methodType(void.class,Object.class,float.class)));
                var batch=(ParallelAiRuntime.Batch)field(lc,"batch").get(live);batch.begin();batch.allowWorkersForTests();
                for(int i=0;i<ParallelAiRuntime.MIN_FAST;i++)batch.add(ParallelAiRuntime.WAVE1,new Object(),0);
                try{ParallelAiRuntime.finish();throw new AssertionError("missing serial fault");}catch(Throwable e){check(e==MARKER,"original serial exception "+e);}
                check(FastGridState.readOnlyAiPhase()&&field(lc,"depth").getInt(live)==0&&!field(lc,"staged").getBoolean(live),"publish failure ownership/depth");
                batch.close();
            }finally{state.remove();}
        }finally{FastGridState.endReadOnlyAiPhase(token);}
        System.out.println("PASS DSH #2: failed real Live.publish leaves older token active; serial callback throws same object, Live.depth=0");
    }
    public static void main(String[] args)throws Exception{
        bean.setThreadAllocatedMemoryEnabled(true);
        Phase2AOfflineTests.run();callbackRemove();grid();gridPhase2();lifecycle();phaseFailure();typed();flags();escaped=null;
    }
}
