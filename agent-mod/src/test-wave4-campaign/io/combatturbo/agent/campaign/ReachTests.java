package io.combatturbo.agent.campaign;

import java.util.*;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import io.combatturbo.agent.CampaignPatchHarness;
import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.TurboRuntime;
import static org.objectweb.asm.Opcodes.*;

public final class ReachTests {
    static final class Loc {String name; Loc(String s){name=s;}}
    static final class Ent {Loc loc; Ent(Loc l){loc=l;}}
    static class Market {String id; Ent primary; Market(String i,Ent e){id=i;primary=e;}}
    static final class ModMarket extends Market {ModMarket(){super("mod",null);}}
    static final ReachIndexState.Access ACCESS=new ReachIndexState.Access(){
        public Object primary(Object m){return ((Market)m).primary;}
        public String marketId(Object m){return ((Market)m).id;}
        public Object location(Object e){return ((Ent)e).loc;}
        public String locationName(Object l){return ((Loc)l).name;}
    };
    record Index(LinkedHashMap<String,List<Market>> byLocation, LinkedHashMap<String,Market> byId,LinkedHashSet<Loc> locations) {}
    static Index rebuild(List<Market> markets) {
        var out=new Index(new LinkedHashMap<>(),new LinkedHashMap<>(),new LinkedHashSet<>());
        for(var m:markets)if(m.primary!=null&&m.primary.loc!=null){
            Loc l=m.primary.loc;
            out.byLocation.computeIfAbsent(l.name.toLowerCase(), k->new ArrayList<>()).add(m);
            out.locations.add(l);out.byId.put(m.id,m);
        }
        return out;
    }
    static void check(boolean b,String label){if(!b)throw new AssertionError(label);}
    static void equivalent(Index a,Index b,String label){
        check(new ArrayList<>(a.byLocation.entrySet()).equals(new ArrayList<>(b.byLocation.entrySet())),label+" ordered buckets");
        check(new ArrayList<>(a.byId.entrySet()).equals(new ArrayList<>(b.byId.entrySet())),label+" ordered IDs");
        check(new ArrayList<>(a.locations).equals(new ArrayList<>(b.locations)),label+" ordered locations");
    }
    static final class Fixture {
        final ArrayList<Market> markets=new ArrayList<>();
        ReachIndexState.Snapshot snapshot;
        Index index;
        int rebuilds, hits;
        void step(String label,boolean wantHit)throws ReflectiveOperationException{
            boolean hit=snapshot!=null&&snapshot.matches(markets,ACCESS);
            check(hit==wantHit,label+" expected hit="+wantHit);
            if(hit)hits++;else {
                rebuilds++;
                index=rebuild(markets);
                snapshot=ReachIndexState.Snapshot.take(markets,ACCESS,0,0,index.locations,index.byId,index.byLocation);
            }
            equivalent(index,rebuild(markets),label);
        }
    }
    private static final class CarrierLoader extends ClassLoader {
        CarrierLoader(){super(ReachTests.class.getClassLoader());}
        Class<?> make(byte[] b){return defineClass(null,b,0,b.length);}
    }
    /** A tiny carrier with the same reflective fields. This is not a game class or a game launch. */
    static Class<?> carrier(CarrierLoader loader){
        var cw=new ClassWriter(ClassWriter.COMPUTE_MAXS|ClassWriter.COMPUTE_FRAMES);
        cw.visit(V17,ACC_PUBLIC,ReachCachePatch.R,null,"java/lang/Object",new String[]{"java/io/Serializable"});
        for(var n:List.of("markets","locationsWithMarkets","idToMarket","locationToMarket",ReachCachePatch.STATE))
            cw.visitField(ACC_PUBLIC|(n.equals(ReachCachePatch.STATE)?ACC_TRANSIENT:0),n,"Ljava/lang/Object;",null,null).visitEnd();
        for(var n:List.of("locationCacheNeedsUpdate",ReachCachePatch.EXP,ReachCachePatch.BUCKET))
            cw.visitField(ACC_PUBLIC|(n.equals("locationCacheNeedsUpdate")?0:ACC_TRANSIENT),n,"Z",null,null).visitEnd();
        cw.visitField(ACC_PUBLIC|ACC_TRANSIENT,ReachCachePatch.EPOCH,"J",null,null).visitEnd();
        for(String n:List.of(ReachCachePatch.EXP,ReachCachePatch.BUCKET)){
            var m=new org.objectweb.asm.tree.MethodNode(ACC_PUBLIC,"expose"+n,"()V",null,null);
            m.instructions.add(ReachCachePatch.exposure(n));m.instructions.add(new org.objectweb.asm.tree.InsnNode(RETURN));m.accept(cw);
        }
        var ctor=cw.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        ctor.visitCode();ctor.visitVarInsn(ALOAD,0);ctor.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        ctor.visitInsn(RETURN);ctor.visitMaxs(0,0);ctor.visitEnd();cw.visitEnd();
        return loader.make(cw.toByteArray());
    }
    static void lifecycle()throws ReflectiveOperationException{
        Class<?> carrier=carrier(new CarrierLoader());Object r=carrier.getConstructor().newInstance();
        carrier.getField("markets").set(r,new ArrayList<>());
        for(var n:List.of("locationsWithMarkets","idToMarket","locationToMarket"))carrier.getField(n).set(r,new LinkedHashMap<>());
        check(!ReachIndexState.reuse(r),"first call misses");
        ReachIndexState.capture(r);
        check(ReachIndexState.reuse(r),"real bridge hits stable carrier");
        var dirty=carrier.getField("locationCacheNeedsUpdate");
        dirty.setBoolean(r,true);
        check(!ReachIndexState.reuse(r),"dirty marker misses");
        dirty.setBoolean(r,false);
        check(!ReachIndexState.reuse(r),"failed rebuild cannot reuse past snapshot");
        ReachIndexState.capture(r);ReachIndexState.mutation();
        check(!ReachIndexState.reuse(r),"setter epoch changed");
        ReachIndexState.capture(r);carrier.getField(ReachCachePatch.EPOCH).setLong(r,1);
        check(!ReachIndexState.reuse(r),"Reach generation changed");
        ReachIndexState.capture(r);
        var exposed=carrier.getField(ReachCachePatch.BUCKET);carrier.getMethod("expose"+ReachCachePatch.BUCKET).invoke(r);
        check(!ReachIndexState.reuse(r),"returned bucket must detach");
        var liveBucket=new ArrayList<>();carrier.getField("locationToMarket").set(r,Map.of("bucket",liveBucket));
        liveBucket.add("outside mutation");ReachIndexState.capture(r);
        check(!ReachIndexState.reuse(r),"bucket exposed across rebuild and later mutation");
        // Round-trip this synthetic carrier with its runtime cache and exposure flags transient.
        try{
            var buffer=new java.io.ByteArrayOutputStream();
            try(var out=new java.io.ObjectOutputStream(buffer)){out.writeObject(r);}
            try(var in=new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(buffer.toByteArray())){
                protected Class<?> resolveClass(java.io.ObjectStreamClass desc)throws java.io.IOException,ClassNotFoundException{
                    return desc.getName().equals(carrier.getName())?carrier:super.resolveClass(desc);
                }
            }){r=in.readObject();}
        }catch(java.io.IOException e){throw new AssertionError(e);}
        check(!exposed.getBoolean(r)&&carrier.getField(ReachCachePatch.STATE).get(r)==null,"round-trip clears derived state");
        ReachIndexState.capture(r);
        check(ReachIndexState.reuse(r),"fresh ReachEconomy isolated from previous bucket exposure");
        var state=carrier.getField(ReachCachePatch.STATE);
        var markets=(ArrayList<Object>)carrier.getField("markets").get(r);markets.add(new ModMarket());
        check(!ReachIndexState.reuse(r),"mod subclass triggers original rebuild");ReachIndexState.capture(r);
        var scratch=(ReachIndexState.Snapshot)state.get(r);
        check(scratch.blockedSlot==0&&scratch.blockedType==ModMarket.class,"unsupported type negatively cached");
        for(int i=0;i<1000;i++){ReachIndexState.capture(r);check(!ReachIndexState.reuse(r)&&state.get(r)==scratch,"held negative entry");}
        markets.clear();ReachIndexState.capture(r);check(ReachIndexState.reuse(r),"removed unsupported input recovers");
        var map=carrier.getField("idToMarket");map.set(r,new Object());
        check(!ReachIndexState.reuse(r),"backing map replaced");
        ReachIndexState.capture(r);
        var log=new java.io.ByteArrayOutputStream();var prev=System.err;
        try(var sink=new java.io.PrintStream(log)){
            System.setErr(sink);
            for(int i=0;i<4;i++)carrier.getMethod("expose"+ReachCachePatch.EXP).invoke(r);
        }finally{System.setErr(prev);}
        check(log.toString().lines().filter(line->line.contains("live idToMarket exposed")).count()==1,"one diagnostic for four exposures");
        check(!ReachIndexState.reuse(r),"live id map exposed");
        ReachIndexState.capture(r);
        check(!ReachIndexState.reuse(r),"live id exposure precludes new publication");
    }
    private static Class<?> shape(CarrierLoader loader,String name,String parent,String... fields){
        var cw=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V17,ACC_PUBLIC,name,null,parent,null);
        for(String field:fields)cw.visitField(ACC_PUBLIC,field,
            field.equals("id")||field.equals("baseName")?"Ljava/lang/String;":"Ljava/lang/Object;",null,null).visitEnd();
        // Getter bodies are deliberately unused: Reach accesses only guarded fields.
        String getter=name.endsWith("/StarSystem")?"getId":name.endsWith("/BaseCampaignEntity")?"getContainingLocation":null;
        if(getter!=null){
            var m=cw.visitMethod(ACC_PUBLIC,getter,"()Ljava/lang/Object;",null,null);
            m.visitCode();m.visitInsn(ACONST_NULL);m.visitInsn(ARETURN);m.visitMaxs(0,0);m.visitEnd();
        }
        var ctor=cw.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        ctor.visitCode();ctor.visitVarInsn(ALOAD,0);ctor.visitMethodInsn(INVOKESPECIAL,parent,"<init>","()V",false);
        ctor.visitInsn(RETURN);ctor.visitMaxs(0,0);ctor.visitEnd();cw.visitEnd();
        return loader.make(cw.toByteArray());
    }
    private static void sample(Object r,boolean expect,boolean capture,int count){
        int hits=0;
        for(int i=0;i<count;i++){
            if(capture)ReachIndexState.capture(r);
            if(ReachIndexState.reuse(r))hits++;
        }
        check(hits==(expect?count:0),"warmed reflective registry hit count");
    }
    private static double allocation(Object r,boolean expect,boolean capture,String label){
        final int count=50_000;
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().getId();
        sample(r,expect,capture,count);
        for(int i=0;i<2;i++){bean.getThreadAllocatedBytes(tid);System.nanoTime();}
        long before=bean.getThreadAllocatedBytes(tid), now=System.nanoTime();
        sample(r,expect,capture,count);
        long elapsed=System.nanoTime()-now, bytes=bean.getThreadAllocatedBytes(tid)-before;
        System.out.printf(Locale.ROOT,"Reach reflection %s: %.4f B/op, %.1f ns/op%n",label,(double)bytes/count,(double)elapsed/count);
        return (double)bytes/count;
    }
    static void allocation()throws ReflectiveOperationException{
        var loader=new CarrierLoader();String c=ReachCachePatch.C;
        Class<?> rc=carrier(loader), ec=shape(loader,c+"BaseCampaignEntity","java/lang/Object","containingLocation"),
            mc=shape(loader,ReachCachePatch.M,"java/lang/Object","primaryEntity","id"),
            lc=shape(loader,c+"StarSystem","java/lang/Object","baseName");
        Object r=rc.getConstructor().newInstance(), e=ec.getConstructor().newInstance(), l=lc.getConstructor().newInstance();
        var name=lc.getField("baseName");name.set(l,"System");var location=ec.getField("containingLocation");location.set(e,l);
        var markets=new ArrayList<>();
        for(int i=0;i<200;i++){
            Object m=mc.getConstructor().newInstance();mc.getField("primaryEntity").set(m,e);mc.getField("id").set(m,"m"+i);markets.add(m);
        }
        rc.getField("markets").set(r,markets);rc.getField("locationsWithMarkets").set(r,new LinkedHashSet<>());
        for(String n:List.of("idToMarket","locationToMarket"))rc.getField(n).set(r,new LinkedHashMap<>());
        ReachIndexState.capture(r);
        check(allocation(r,true,false,"200-market warm hit")<0.1,"registry hit allocated");
        name.set(l,null);
        check(!ReachIndexState.reuse(r),"null name cannot reuse stale snapshot");
        check(allocation(r,false,true,"null-name capture miss")<0.1,"null-name decline allocated");
        location.set(e,new Object());
        check(allocation(r,false,true,"unsupported location capture miss")<0.1,"unsupported location decline allocated");
        var primary=mc.getField("primaryEntity");
        primary.set(markets.get(0),new Object());
        check(allocation(r,false,true,"unsupported entity capture miss")<0.1,"unsupported entity decline allocated");
        primary.set(markets.get(0),e);
        location.set(e,l);name.set(l,"Recovered");
        ReachIndexState.capture(r);check(ReachIndexState.reuse(r),"recovery after unsupported location");
        var custom=new ArrayList<>(markets){@Override public int size(){throw new AssertionError("Mod list callback");}};
        rc.getField("markets").set(r,custom);
        check(allocation(r,false,true,"custom registry List declined")<0.1,"custom registry rejection allocated");
    }
    public static void run() throws ReflectiveOperationException {
        lifecycle();
        allocation();
        Fixture f=new Fixture();
        Loc one=new Loc("Ȧlpha"), two=new Loc("Beta"), sameName=new Loc("Beta");
        Ent e1=new Ent(one), e2=new Ent(two);
        Market a=new Market("dup",e1), b=new Market("dup",e2), c=new Market("loose",null), d=new Market(null,new Ent(sameName));
        Collections.addAll(f.markets,a,b,c,d);
        f.step("initial",false);
        var scratch=f.snapshot;var rows=scratch.rows;var row=rows[0];
        for(int k=0;k<128;k++)scratch.fill(f.markets,ACCESS,k,k,f.index.locations,f.index.byId,f.index.byLocation);
        check(scratch.rows==rows&&scratch.rows[0]==row&&scratch.matches(f.markets,ACCESS),"no Row/Row[] reallocation on equal-size misses");
        check(f.index.byId.get("dup")==b,"last ID wins");
        check(!f.index.byId.containsKey("loose")&&f.index.byId.get(null)==d,"detached excluded; null ID included");
        check(f.index.byLocation.get("beta").equals(List.of(b,d))&&f.index.locations.size()==3,"duplicate location key, distinct locations");
        for(int i=0;i<12;i++)f.step("steady substep "+i,true);
        var copy=new ArrayList<>(f.markets);
        Market fresh=new Market("new",e2);
        f.markets.add(fresh);f.step("add",false);
        check(copy.size()==4&&!copy.contains(fresh),"getMarketsCopy snapshot");
        f.markets.remove(fresh);f.step("remove",false);
        a.primary=new Ent(one);f.step("setPrimaryEntity same location new identity",false);
        a.primary=e2;f.step("setPrimaryEntity moved",false);
        a.id="unique";f.step("setId",false);
        c.primary=new Ent(null);f.step("detached token",false);
        c.primary.loc=one;f.step("same entity attached",false);
        e2.loc=null;f.step("same entity detached",false);
        e2.loc=one;f.step("same entity moved",false);
        one.name="Renamed";f.step("location renamed",false);
        Collections.swap(f.markets,0,3);f.step("live list reordered",false);
        check(!f.snapshot.matches(new ArrayList<>(f.markets),ACCESS),"same-dimension list replacement declined");
        var previous=Locale.getDefault();
        try{
            Locale.setDefault(previous.equals(Locale.JAPAN)?Locale.US:Locale.JAPAN);f.step("default locale changed",false);
        }finally{Locale.setDefault(previous);}
        f.step("locale restored",false);
        f.step("stable again",true);
        check(f.hits==13&&f.rebuilds==14,"expected accounting");
        check(!ReachIndexState.reuse(new Object())&&!ReachIndexState.reuse(null),"unknown object/native null keep vanilla");
        System.out.println("PASS Reach ordered rebuild equivalence: "+f.hits+" hits, "+f.rebuilds+" rebuilds");
    }
    static ClassNode read(byte[] b){var n=new ClassNode();new ClassReader(b).accept(n,ClassReader.EXPAND_FRAMES);return n;}
    static byte[] emit(ClassNode n){var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);n.accept(w);return w.toByteArray();}
    // Reproduce the historical sampling agent's actual ()V entry/exit calls without starting the game.
    static final String HOOK="bench/campaign/CampaignHooks";
    static void prologue()throws Exception {
        var ps=List.<CombatPatch>of(new ReachCachePatch(),new MarketFastpathPatch(),new FleetBroadphasePatch());
        var engine=CampaignPatchHarness.engine(ps,true); var sys=ClassLoader.getSystemClassLoader(); int count=0;
        for(String name:List.of(ReachCachePatch.E,ReachCachePatch.R,ReachCachePatch.M,MarketFastpathPatch.S,ReachCachePatch.C+"BaseLocation")){
            byte[] src;
            try(var in=sys.getResourceAsStream(name+".class")){src=Objects.requireNonNull(in).readAllBytes();}
            if(name.equals(ReachCachePatch.E)){
                var n=read(src);var m=ReachCachePatch.method(n,"advance","(F)V");
                var prefix=new InsnList();prefix.add(new MethodInsnNode(INVOKESTATIC,HOOK,"onEconomyEnter","()V",false));
                prefix.add(new MethodInsnNode(INVOKESTATIC,"java/lang/System","nanoTime","()J",false));
                prefix.add(new VarInsnNode(LSTORE,m.maxLocals));m.maxLocals+=2;m.instructions.insert(prefix);
                for(var x:m.instructions.toArray()) if(x.getOpcode()==RETURN)
                    m.instructions.insertBefore(x,new MethodInsnNode(INVOKESTATIC,HOOK,"onEconomyExit","()V",false));
                src=emit(n);
                var p=ps.get(0); var broken=read(src);var bm=ReachCachePatch.method(broken,"advance","(F)V");
                for(var x:bm.instructions)if(ReachCachePatch.call(x,ReachCachePatch.R,"updateLocationMap","()V"))((MethodInsnNode)x).name="other";
                check(!p.inspect(broken).matched(),"modified rebuild call rejected");
                broken=read(src);bm=ReachCachePatch.method(broken,"advance","(F)V");
                bm.instructions.insert(new JumpInsnNode(GOTO,new LabelNode()));check(!p.inspect(broken).matched(),"non-probe control flow rejected");
            }
            byte[] out=engine.transform(sys,name,null,null,src);check(out!=null,"stacked "+name);
            for(var p:ps)if(p.targetCandidateFilter(name)){
                check(TurboRuntime.entry(p.id()).state()==TurboRuntime.State.APPLIED,p.id()+" "+name+" "+TurboRuntime.entry(p.id()));count++;
            }
            if(name.equals(ReachCachePatch.E)){
                var ops=ReachCachePatch.ops(ReachCachePatch.method(read(out),"advance","(F)V"));
                check(ReachCachePatch.call(ops.get(0),HOOK,"onEconomyEnter","()V") &&
                      ReachCachePatch.call(ops.get(1),"java/lang/System","nanoTime","()J") &&
                      ops.get(2).getOpcode()==LSTORE &&
                      ops.stream().anyMatch(x->ReachCachePatch.call(x,HOOK,"onEconomyExit","()V")),"instrumentation preserved");
            }
            check(engine.transform(sys,name,null,null,out)==null,"idempotent "+name);
        }
        check(count==6,"historical six target pairs");
        System.out.println("PASS instrumented Economy: historical campaign trio 6/6 real patch-class pairs, triple verifier, probes retained, drift declined, idempotent");
    }
    public static void main(String[] args)throws ReflectiveOperationException {run();}
}

