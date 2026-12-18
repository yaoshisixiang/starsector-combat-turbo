package io.combatturbo.agent;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class DeployedMemberIndexTests {
    record Member(Object ship, Object wing, int id) implements Serializable {}
    static void ok(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    static void rebuild(DeployedMemberIndexSet set){
        if(!set.needsRebuild())return;
        set.beginRebuild();
        for(Object x:set){var m=(Member)x;set.indexEntry(m,m.ship,m.wing);}
        set.finishRebuild();
    }
    static Member scan(Set<Object> set,Object ship,Object wing,boolean direct){
        for(Object x:set){var m=(Member)x;if(direct?m.wing==wing:(m.ship==ship||wing!=null&&m.wing==wing))return m;}
        return null;
    }
    static Object query(DeployedMemberIndexSet set,Object ship,Object wing){
        rebuild(set);
        Object sh=set.lookupShip(ship), wi=wing==null?null:set.lookupWing(wing);
        return sh==null?wi:wi==null||sh==wi?sh:scan(set,ship,wing,false);
    }
    static void units() throws Exception {
        var owner=new Object();var live=(DeployedMemberIndexSet)DeployedMemberIndexSet.newSet(owner);
        var threads=java.util.concurrent.Executors.newFixedThreadPool(4);
        try{var gate=new java.util.concurrent.CyclicBarrier(4);var jobs=new ArrayList<java.util.concurrent.Future<Void>>();
            for(int i=0;i<4;i++){int n=i;jobs.add(threads.submit(()->{var ship=new Object();var token=new Member(ship,null,n);gate.await();
                for(int j=0;j<1500;j++)if((n&1)==0){live.add(token);live.remove(token);}else synchronized(owner){rebuild(live);query(live,ship,null);}
                return null;}));}for(var job:jobs)job.get(20,java.util.concurrent.TimeUnit.SECONDS);
            ok(live.isEmpty(),"unbalanced deployed membership writes");
        }finally{threads.shutdownNow();}
        var s=new DeployedMemberIndexSet();var r=new LinkedHashSet<Object>();
        var rng=new Random(721150); var pool=new Object[12];
        for(int i=1;i<pool.length;i++)pool[i]=new String("same-hash-and-equals");
        var members=new ArrayList<Member>();
        for(int i=0;i<100;i++)members.add(new Member(pool[rng.nextInt(12)],pool[rng.nextInt(12)],i));
        for(int i=0;i<20000;i++){
            var m=members.get(rng.nextInt(100));var n=members.get(rng.nextInt(100));
            rebuild(s);
            var before=new ArrayList<>(s);
            switch(rng.nextInt(12)){
                case 0,1,2 -> ok(s.add(m)==r.add(m),"add");
                case 3 -> ok(s.remove(m)==r.remove(m),"remove");
                case 4 -> ok(s.addAll(List.of(m,n))==r.addAll(List.of(m,n)),"addAll");
                case 5 -> ok(s.removeAll(List.of(m,n))==r.removeAll(List.of(m,n)),"removeAll remove path");
                case 6 -> {var copy=new ArrayList<>(members); copy.removeAll(List.of(m,n));
                    ok(s.removeAll(copy)==r.removeAll(copy),"removeAll iterator path");}
                case 7 -> ok(s.retainAll(List.of(m,n))==r.retainAll(List.of(m,n)),"retainAll");
                case 8 -> ok(s.removeIf(x->((Member)x).id%7==0)==r.removeIf(x->((Member)x).id%7==0),"removeIf");
                case 9 -> { if(!s.isEmpty()){ var a=s.iterator(); var b=r.iterator(); a.next();b.next();a.remove();b.remove(); } }
                case 10 -> {if(i%13==0){s.clear();r.clear();}}
            }
            ok(new ArrayList<>(s).equals(new ArrayList<>(r)),"order");
            ok(s.needsRebuild()==!before.equals(new ArrayList<>(s)),"invalidation");
            var ship=pool[rng.nextInt(11)+1]; var wing=pool[rng.nextInt(12)];
            ok(query(s,ship,wing)==scan(r,ship,wing,false),"ship query");
            ok(s.lookupWing(wing)==scan(r,ship,wing,true),"wing query");
        }
        var a=new Member(pool[1],pool[2],101);var b=new Member(pool[2],pool[1],102);
        s.clear();s.add(a);s.add(b);
        ok(query(s,pool[2],pool[2])==a,"cross conflict (earlier wing)");
        ok(query(s,pool[1],pool[1])==a,"cross conflict (earlier ship)");
        var copy=(DeployedMemberIndexSet)s.clone();copy.remove(a);
        ok(query(copy,pool[2],pool[2])==b&&query(s,pool[2],pool[2])==a,"clone cache independence");
        var buffer=new ByteArrayOutputStream();
        try(var out=new ObjectOutputStream(buffer)){out.writeObject(s);}
        try(var in=new ObjectInputStream(new ByteArrayInputStream(buffer.toByteArray()))){
            Object decoded=in.readObject();
            ok(decoded.getClass()==LinkedHashSet.class&&decoded.equals(s),"serialization downgrade");
        }
        if(Runtime.version().feature()>=21){
            var direct=new DeployedMemberIndexSet();direct.add(a);direct.add(b);
            rebuild(direct);
            direct.addFirst(b);
            ok(direct.needsRebuild()&&direct.iterator().next()==b,"addFirst reorder");
            rebuild(direct);
            direct.addLast(b);
            ok(direct.needsRebuild()&&direct.iterator().next()==a,"addLast reorder");
            rebuild(direct);
            Set<?> reversed=(Set<?>)LinkedHashSet.class.getMethod("reversed").invoke(direct);
            var it=reversed.iterator();ok(it.next()==b,"reverse order");it.remove();
            ok(direct.needsRebuild(),"reverse iterator invalidation");
            rebuild(direct);
            ok(direct.removeFirst()==a&&direct.needsRebuild(),"removeFirst");
            direct.add(a);rebuild(direct);
            ok(direct.removeLast()==a&&direct.needsRebuild(),"removeLast");
        }
        System.out.println("PASS fleet helper: 20,000 deterministic differential states, mutation paths, both cross conflicts, clone, serialization");
    }

    static void audit(Path core) throws Exception {
        var p=new FleetManagerDeployedIndexPatch(true);
        var loader=DeployedMemberIndexTests.class.getClassLoader();
        byte[] in,drift;
        String member=p.owner+"$O0", ship=FleetManagerDeployedIndexPatch.SHIP;
        var jar=core.resolve("starfarer_obf.jar");
        try(var zip=new ZipFile(jar.toFile()); var stream=zip.getInputStream(zip.getEntry(p.owner+".class"))){in=stream.readAllBytes();}
        int writes=0;
        try(var paths=Files.newDirectoryStream(core,"*.jar")){
            for(var path:paths)try(var zip=new ZipFile(path.toFile())){
                var entries=zip.entries();
                while(entries.hasMoreElements()){
                    var e=entries.nextElement();if(!e.getName().endsWith(".class"))continue;
                    byte[] binary;try(var stream=zip.getInputStream(e)){binary=stream.readAllBytes();}
                    // Constant-pool field references include these UTF-8 names.
                    var raw=new String(binary,java.nio.charset.StandardCharsets.ISO_8859_1);
                    if(!raw.contains(member)||!raw.contains("shipIfShip")&&!raw.contains("wingIfFighter"))continue;
                    var n=BytecodeChecks.read(binary);
                    for(var m:n.methods)for(var i:m.instructions)
                        if(i instanceof FieldInsnNode f&&f.getOpcode()==PUTFIELD&&f.owner.equals(member)
                            &&(f.name.equals("shipIfShip")||f.name.equals("wingIfFighter"))){
                            ok(n.name.equals(member)&&m.name.equals("<init>"),"unexpected member key write "+n.name+"."+m.name);
                            writes++;
                        }
                }
            }
        }
        ok(writes==2,"two constructor-only member key writes: "+writes);
        var n=BytecodeChecks.read(in);var plan=p.inspect(n);ok(plan.matched(),plan.reason());
        for(var m:n.methods) if(m.desc.startsWith("(L"+ship+";Ljava/util/Set;)")) {
            for(var i:m.instructions)if(i instanceof MethodInsnNode c&&c.name.equals("getWing")){c.name="changed";break;}
        }
        var w=new ClassWriter(0);n.accept(w);drift=w.toByteArray();
        TurboRuntime.configure(null,"OFF",false);
        byte[] changedGetter;
        try(var zip=new ZipFile(jar.toFile());var stream=zip.getInputStream(zip.getEntry(ship+".class"))){
            var shipNode=BytecodeChecks.read(stream.readAllBytes());
            var getter=shipNode.methods.stream().filter(m->m.name.equals("getWing")&&m.desc.endsWith("/M;")).findFirst().orElseThrow();
            getter.instructions.insert(new InsnNode(NOP));
            var writer=new ClassWriter(0);shipNode.accept(writer);changedGetter=writer.toByteArray();
        }
        var altered=new ClassLoader(loader){
            @Override public InputStream getResourceAsStream(String path){
                if(path.equals(ship+".class"))return new ByteArrayInputStream(changedGetter);
                return super.getResourceAsStream(path);
            }
        };
        ok(!p.inspectDependencies(altered,BytecodeChecks.read(in),plan).matched(),"Ship getter dependency drift");
        var engine=new PatchEngine(new Config(new Properties()),List.of(p));
        ok(engine.transform(loader,p.owner,null,null,drift)==null&&
            TurboRuntime.entry(p.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"fleet structural drift");
        var out=engine.transform(loader,p.owner,null,null,in);
        ok(out!=null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.APPLIED,TurboRuntime.snapshot());
        var safeEngine=new PatchEngine(new Config(new Properties()),List.of(new FleetManagerDeployedIndexPatch(true)));
        var safeBytes=safeEngine.transform(loader,p.owner,null,null,in);
        ok(safeBytes!=null,TurboRuntime.snapshot());
        var orig=BytecodeChecks.read(in);var safe=BytecodeChecks.read(safeBytes);
        var accessor=orig.methods.stream().filter(m->m.name.equals("getDeployed")&&m.desc.equals("()Ljava/util/Set;")).findFirst().orElseThrow();
        String deployed=((FieldInsnNode)CollisionGridPatch.ops(accessor).get(1)).name;
        int checked=0;
        for(var m:orig.methods)if(!m.name.startsWith("<")&&CollisionGridPatch.ops(m).stream().anyMatch(op->op instanceof FieldInsnNode fld&&fld.name.equals(deployed)&&fld.owner.equals(p.owner))){
            var guarded=CollisionGridPatch.method(safe,m.name,m.desc);
            ok((guarded.access&ACC_SYNCHRONIZED)!=0,"unguarded deployed access "+m.name+m.desc);checked++;
        }
        ok(checked>=7,"unexpected deployed-access coverage");System.out.println("PASS workerSafe real fleet: "+checked+" deployed-field accessors/readers/writers share manager monitor; live set mutation contention also passed");
        System.out.println("PASS real fleet bytecode: APPLIED, field-writes whole-core audit, drift SKIPPED_STRUCTURAL");
        behavior(jar,p.owner,in,out,BytecodeChecks.read(in));
    }
    static byte[] fixture(String name,String superName,String[] fields,String[] types,MethodNode... methods){
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS){
            @Override protected String getCommonSuperClass(String x,String y) {return "java/lang/Object";}
        };
        w.visit(V17,ACC_PUBLIC,name,null,superName,null);
        for(int i=0;i<fields.length;i++)w.visitField(ACC_PUBLIC,fields[i],types[i],null,null).visitEnd();
        for(var m:methods)m.accept(w);
        return w.toByteArray();
    }
    static MethodNode ctor(String name,String field,String type){
        var m=new MethodNode(ACC_PUBLIC,"<init>","(Ljava/lang/Object;"+type+")V",null,null);
        m.visitVarInsn(ALOAD,0);m.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        m.visitVarInsn(ALOAD,0);m.visitVarInsn(ALOAD,2);m.visitFieldInsn(PUTFIELD,name,field,type);
        m.visitInsn(RETURN);return m;
    }
    public static int getterCalls;
    public static void countGetter(){getterCalls++;}
    static Map<String,byte[]> fixtures(byte[] bytes,String target,String rawField){
        String ship=FleetManagerDeployedIndexPatch.SHIP, wing="com/fs/starfarer/combat/ai/M", mem=target+"$O0";
        String sd="L"+ship+";",wd="L"+wing+";",md="L"+mem+";",obj="java/lang/Object";
        var n=BytecodeChecks.read(bytes);
        var methods=n.methods.stream().filter(m->(m.name.equals("getDeployedFleetMember")&&
            (m.desc.equals("("+sd+")"+md)||m.desc.equals("("+wd+")"+md)))||m.desc.equals("("+sd+"Ljava/util/Set;)"+md)).toList();
        ok(methods.size()==3,"three lookup fixtures");
        for(var m:methods)for(var x:m.instructions)if(x instanceof FieldInsnNode f&&f.owner.equals(target)&&f.name.equals(rawField))f.name="deployed";
        var get=new MethodNode(ACC_PUBLIC,"getWing","()"+wd,null,null);
        get.visitMethodInsn(INVOKESTATIC,"io/combatturbo/agent/DeployedMemberIndexTests","countGetter","()V",false);
        get.visitVarInsn(ALOAD,0);get.visitFieldInsn(GETFIELD,ship,"wing",wd);get.visitInsn(ARETURN);
        var set=new MethodNode(ACC_PUBLIC,"setWing","("+wd+")V",null,null);
        set.visitVarInsn(ALOAD,0);set.visitVarInsn(ALOAD,1);set.visitFieldInsn(PUTFIELD,ship,"wing",wd);set.visitInsn(RETURN);
        return Map.of(target.replace('/','.'),fixture(target,obj,new String[]{"deployed"},new String[]{"Ljava/util/Set;"},methods.toArray(MethodNode[]::new)),
            ship.replace('/','.'),fixture(ship,obj,new String[]{"wing"},new String[]{wd},get,set),
            wing.replace('/','.'),fixture(wing,obj,new String[0],new String[0]),
            mem.replace('/','.'),fixture(mem,obj,new String[]{"shipIfShip","wingIfFighter"},new String[]{sd,wd},ctor(mem,"shipIfShip",sd),ctor(mem,"wingIfFighter",wd)));
    }

    static void behavior(Path jar,String target,byte[] oldBytes,byte[] newBytes,ClassNode tree)throws Exception{
        String name=target.replace('/','.');
        var lookup=tree.methods.stream().filter(m->m.name.equals("getDeployedFleetMember") &&
            m.desc.startsWith("(L"+FleetManagerDeployedIndexPatch.SHIP+";)")).findFirst().orElseThrow();
        String key=((FieldInsnNode)CollisionGridPatch.ops(lookup).get(3)).name;
        class Loader extends ClassLoader {
            final Map<String,byte[]> classes;
            Loader(Map<String,byte[]> classes, ClassLoader parent){super(parent);this.classes=classes;}
            @Override protected Class<?> findClass(String cn)throws ClassNotFoundException{
                byte[] data=classes.get(cn);if(data==null)throw new ClassNotFoundException(cn);
                return defineClass(cn,data,0,data.length);
            }
            @Override protected Class<?> loadClass(String cn,boolean resolve)throws ClassNotFoundException{
                if(!classes.containsKey(cn))return super.loadClass(cn,resolve);
                Class<?> loaded=findLoadedClass(cn); if(loaded==null)loaded=findClass(cn);
                if(resolve)resolveClass(loaded);return loaded;
            }
        }
        var a=fixtures(oldBytes,target,key);var b=fixtures(newBytes,target,key);
        String sn=FleetManagerDeployedIndexPatch.SHIP.replace('/','.'),wn="com/fs/starfarer/combat/ai/M".replace('/','.');
        var parent=new Loader(Map.of(sn,a.get(sn),wn,a.get(wn)),DeployedMemberIndexTests.class.getClassLoader());
        var unsafe=Class.forName("sun.misc.Unsafe");
        var uf=unsafe.getDeclaredField("theUnsafe");uf.setAccessible(true);
        Object u=uf.get(null); var alloc=unsafe.getMethod("allocateInstance",Class.class);
        Class<?> ship=parent.loadClass(sn);
        Class<?> wing=parent.loadClass(wn);
        Class<?> fleet=Object.class;
        var setWing=ship.getMethod("setWing",wing);
        var managers=new Object[2];var methods=new Method[2][2];
        var items=new Object[2][200];var sets=List.<Set<Object>>of(new LinkedHashSet<>(),new DeployedMemberIndexSet());
        var ships=new Object[16];var wings=new Object[16];
        for(int i=1;i<16;i++){ships[i]=alloc.invoke(u,ship);wings[i]=alloc.invoke(u,wing);}
        var pairs=new IdentityHashMap<Object,Object>();
        for(int l=0;l<2;l++){
            var c=Class.forName(name,true,new Loader(Map.of(name,(l==0?a:b).get(name), name+"$O0",a.get(name+"$O0")),parent));
            managers[l]=alloc.invoke(u,c);
            methods[l][0]=c.getMethod("getDeployedFleetMember",ship);
            methods[l][1]=c.getMethod("getDeployedFleetMember",wing);
            var m=CollisionGridPatch.method(tree,methods[l][0].getName(),org.objectweb.asm.Type.getMethodDescriptor(methods[l][0]));
            var f=c.getDeclaredField("deployed");
            f.setAccessible(true);f.set(managers[l],sets.get(l));
            var sc=methods[l][0].getReturnType().getConstructor(fleet,ship);
            var wc=methods[l][1].getReturnType().getConstructor(fleet,wing);
            var rng=new Random(405);
            for(int i=0;i<200;i++){
                int k=rng.nextInt(16);
                items[l][i]=((i&1)==0?sc:wc).newInstance(null,(i&1)==0?ships[k]:wings[k]);
                sets.get(l).add(items[l][i]);
                if(l==1)pairs.put(items[0][i],items[1][i]);
            }
        }
        var rng=new Random(202);
        for(int i=0;i<16000;i++){
            if(i==12000){
                // Directly exercise the ordinary-set fallback as used by
                // all-ever-deployed and disabled members.
                var f=managers[1].getClass().getDeclaredField("deployed");
                f.set(managers[1],new LinkedHashSet<>(sets.get(1)));
            }
            if(i>=12000){
                int sh=rng.nextInt(16),wi=rng.nextInt(16);
                if(sh!=0)setWing.invoke(ships[sh],wings[wi]);
                ok(pairs.get(methods[0][0].invoke(managers[0],ships[sh]))==methods[1][0].invoke(managers[1],ships[sh]),"ordinary fallback");
                continue;
            }
            int k=rng.nextInt(200),s=rng.nextInt(16),w=rng.nextInt(16);
            for(int l=0;l<2;l++)if((i&1)==0)sets.get(l).remove(items[l][k]);else sets.get(l).add(items[l][k]);
            if(s!=0)setWing.invoke(ships[s],wings[w]);
            for(int l=0;l<2;l++){
                Object arg=l==0?ships[s]:wings[w];
                ok(pairs.get(methods[0][l].invoke(managers[0],arg))==methods[1][l].invoke(managers[1],arg),"real fleet behavior");
            }
        }
        Object probe=alloc.invoke(u,ship);
        setWing.invoke(probe,wings[1]);
        var f=managers[1].getClass().getDeclaredField("deployed");
        for(boolean custom:new boolean[]{false,true}){
            Set<Object> probeSet=custom?new LinkedHashSet<Object>(){}:new LinkedHashSet<>();
            probeSet.add(items[1][0]);probeSet.add(items[1][2]);
            f.set(managers[1],probeSet);getterCalls=0;
            ok(methods[1][0].invoke(managers[1],probe)==null&&getterCalls==(custom?4:1),
                "ordinary getter hoist versus custom set's original getter calls");
        }
        System.out.println("PASS extracted real fleet lookup original/transformed: 28,000 lookup results with set mutations, changing query wings, and ordinary fallback");
    }

    static volatile int benchSink;
    static void bench(){
        var idx=new DeployedMemberIndexSet(); var ref=new LinkedHashSet<Object>();
        Object[] keys=new Object[200], queries=new Object[4096]; var rng=new Random(454);
        for(int i=0;i<keys.length;i++){keys[i]=new Object();var m=new Member(keys[i],null,i);idx.add(m);ref.add(m);}
        for(int i=0;i<queries.length;i++)queries[i]=keys[rng.nextInt(keys.length)];
        rebuild(idx);
        for(int i=0;i<10;i++){benchRun(idx,ref,queries,100000,true);benchRun(idx,ref,queries,100000,false);}
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        ok(bean.isThreadAllocatedMemorySupported(),"allocation counter");
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().getId();int count=1_000_000;
        for(boolean fast:new boolean[]{false,true}){
            long allocation=bean.getThreadAllocatedBytes(tid);long start=System.nanoTime();
            benchRun(idx,ref,queries,count,fast);
            long dt=System.nanoTime()-start;
            System.out.printf(Locale.ROOT,"fleet 200 members %s: %.2f ns/op, %.2f B/op (%d queries)%n",
                fast?"warm index":"linear scan",(double)dt/count,(double)(bean.getThreadAllocatedBytes(tid)-allocation)/count,count);
        }
    }
    static void benchRun(DeployedMemberIndexSet idx,Set<Object> ref,Object[] q,int n,boolean fast){
        int sum=0;
        if(fast)for(int i=0;i<n;i++)sum+=((Member)idx.lookupShip(q[i&(q.length-1)])).id;
        else for(int i=0;i<n;i++)sum+=scan(ref,q[i&(q.length-1)],null,false).id;
        benchSink=sum;
    }

    public static void main(String...args)throws Exception{
        units();
        if(args.length!=0)audit(Path.of(args[0]));
        if(args.length>1&&args[1].equals("--bench"))bench();
    }
}









