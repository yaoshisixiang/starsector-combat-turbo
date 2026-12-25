package io.combatturbo.agent;
import io.combatturbo.agent.ai.SharedStateRuntime;
import java.util.*;
import java.util.concurrent.*;
public final class P0bGeometryTests{
    static void ck(boolean b,String s){if(!b)throw new AssertionError(s);}
    static void fleet(ClassLoader loader)throws Exception{
        String name=ThreatShipSnapshotPatch.D;
        byte[] input;try(var in=loader.getResourceAsStream(name+".class")){input=in.readAllBytes();}
        CombatPatch set=new AiFleetStrengthSetPatch(),snap=new ThreatShipSnapshotPatch(),loop=new AiThreatEvalFastloopPatch();
        for(var patches:List.of(List.of(loop,snap,set),List.of(set,snap,loop))){
            var e=new PatchEngine(new Config(new Properties()),patches);byte[] out=e.transform(loader,name,null,null,input);
            ck(out!=null,"strength transform");var cn=BytecodeChecks.read(out);
            for(var p:patches)ck(p.postVerify(cn),"combined postVerify "+p.id()+" "+TurboRuntime.entry(p.id()));
            ck(cn.methods.size()==BytecodeChecks.read(input).methods.size()&&cn.fields.size()==BytecodeChecks.read(input).fields.size(),"no D members");
            ck(e.transform(loader,name,null,null,out)==null,"sets idempotent");
        }
        for(String n:List.of("com.fs.starfarer.combat.ai.M","com.fs.starfarer.combat.CombatFleetManager$O0")){
            try(var in=loader.getResourceAsStream(n.replace('.','/')+".class")){var t=BytecodeChecks.read(in.readAllBytes());ck(t.superName.equals("java/lang/Object")&&t.methods.stream().noneMatch(m->m.name.equals("equals")&&m.desc.equals("(Ljava/lang/Object;)Z")||m.name.equals("hashCode")&&m.desc.equals("()I")),"real key equality");}
        }
        var threads=Executors.newFixedThreadPool(6);var barrier=new CyclicBarrier(6);
        try{var tasks=new ArrayList<Callable<Void>>();
            for(int t=0;t<6;t++)tasks.add(()->{var f=AiFleetStrengthScratch.acquire();try{
                barrier.await(10,TimeUnit.SECONDS);var stamp=(AiFleetStrengthScratch.StampSet)f.wings;
                for(int j=0;j<512;j++){Object key=new Object();ck(stamp.add(key)&&stamp.contains(key)&&!stamp.add(key)&&!f.deployed.contains(key),"grow/dedup");}
                ck(stamp.add(null)&&!stamp.add(null),"null key");
                record Foreign(int x){}ck(stamp.add(new Foreign(1))&&!stamp.add(new Foreign(1)),"custom equality");
                var nested=AiFleetStrengthScratch.acquire();try{ck(nested!=f&&nested.wings instanceof HashSet&&nested.deployed instanceof HashSet,"reentrant fallback");}finally{AiFleetStrengthScratch.release(nested);}
                stamp.epoch=Integer.MAX_VALUE;
            }finally{AiFleetStrengthScratch.release(f);}
            var same=AiFleetStrengthScratch.acquire();try{var set2=(AiFleetStrengthScratch.StampSet)same.wings;
                ck(same==f&&set2.epoch==1&&set2.size()==0&&!set2.contains(null)&&Arrays.stream(set2.keys).allMatch(Objects::isNull),"wrap/release");
            }finally{AiFleetStrengthScratch.release(same);}return null;});
            for(var f:threads.invokeAll(tasks))f.get();
        }finally{threads.shutdownNow();}
        System.out.println("PASS fleet strength: three real D patches both orders/postVerify, actual M + deployed member identity, 6 threads x 512 keys, reentry, wrap, subclass equality, unchanged members");
    }
    static Object inCall(Object src){SharedStateRuntime.enterParallelCall();try{return SharedStateRuntime.boundsView(src);}finally{SharedStateRuntime.exitParallelCall();}}
    static java.lang.ref.WeakReference<Object> disposable(Class<?> bt)throws Exception{
        Object src=bt.getConstructor().newInstance();
        ck(inCall(src)!=src,"disposable stock copy");return new java.lang.ref.WeakReference<>(src);
    }
    public static final class NullClone { public Object clone(){return null;} }
    static final AssertionError FATAL=new AssertionError("clone error identity");
    public static class ErrorClone{int calls;public Object clone(){calls++;throw FATAL;}}
    static void stockFailures(String bn,byte[] real,ClassLoader parent)throws Exception{
        for(int mode=0;mode<4;mode++){
            final int k=mode;
            var tree=BytecodeChecks.read(real);
            for(var m:tree.methods)if(m.name.equals("clone")&&m.desc.startsWith("()")){
                m.instructions.clear();m.tryCatchBlocks.clear();m.localVariables=null;
                if(k==0)m.visitInsn(org.objectweb.asm.Opcodes.ACONST_NULL);
                else if(k==1)m.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD,0);
                else {
                    String ex=k==2?"java/lang/IllegalArgumentException":"java/lang/AssertionError";
                    m.visitTypeInsn(org.objectweb.asm.Opcodes.NEW,ex);m.visitInsn(org.objectweb.asm.Opcodes.DUP);
                    m.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESPECIAL,ex,"<init>","()V",false);
                    m.visitInsn(org.objectweb.asm.Opcodes.ATHROW);m.maxStack=2;continue;
                }
                m.visitInsn(org.objectweb.asm.Opcodes.ARETURN);m.maxStack=1;
            }
            var cw=new org.objectweb.asm.ClassWriter(0);tree.accept(cw);byte[] outer=cw.toByteArray();
            var loader=new ClassLoader(parent){
                protected Class<?> loadClass(String n,boolean r)throws ClassNotFoundException{
                    if(!n.equals(bn)&&!n.startsWith(bn+"$"))return super.loadClass(n,r);
                    synchronized(getClassLoadingLock(n)){var c=findLoadedClass(n);if(c==null){
                        byte[] data=outer;if(!n.equals(bn))try(var in=parent.getResourceAsStream(n.replace('.','/')+".class")){data=in.readAllBytes();}
                        catch(java.io.IOException ex){throw new ClassNotFoundException(n,ex);}
                        c=defineClass(n,data,0,data.length);}if(r)resolveClass(c);return c;}
                }};
            Object o=loader.loadClass(bn).getConstructor().newInstance();
            for(boolean wave:new boolean[]{false,true}){
                if(wave)SharedStateRuntime.beginWave();else SharedStateRuntime.endWave();
                Throwable got=null;try{inCall(o);}catch(Throwable ex){got=ex;}
                ck(k==3?got instanceof AssertionError:got instanceof IllegalStateException,"stock broken clone escaped: "+k+" "+got);
            }
        }
        SharedStateRuntime.endWave();
    }
    static void customBounds(ClassLoader loader)throws Exception{
        var fatal=new ErrorClone();ck(SharedStateRuntime.canCloneBounds(null)&&!SharedStateRuntime.canCloneBounds(new Object())&&SharedStateRuntime.canCloneBounds(fatal)&&fatal.calls==0,"side-effect-free clone capability");
        try{inCall(fatal);throw new IllegalStateException("missing Error");}catch(AssertionError e){ck(e==FATAL&&fatal.calls==1,"original clone Error");}
        var api=loader.loadClass("com.fs.starfarer.api.combat.BoundsAPI");
        var fake=java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{api},(p,m,a)->{throw new AssertionError(m);});
        var log=java.nio.file.Files.createTempFile("bounds-fallback-", ".log");
        var file=TurboRuntime.class.getDeclaredField("file");file.setAccessible(true);
        var level=TurboRuntime.class.getDeclaredField("level");level.setAccessible(true);
        Object oldFile=file.get(null),oldLevel=level.get(null);file.set(null,log);level.set(null,java.util.logging.Level.ALL);
        try{
            for(boolean wave:new boolean[]{false,true}){
                if(wave)SharedStateRuntime.beginWave();else SharedStateRuntime.endWave();
                ck(inCall(fake)==fake,"unknown bounds isolation fallback");
                var nul=new NullClone();ck(inCall(nul)==nul,"null clone falls back");
            }
            ck(java.nio.file.Files.readAllLines(log).stream().filter(l->l.contains("Cannot snapshot bounds")).count()==1,"single bounds warning");
        }finally{SharedStateRuntime.endWave();file.set(null,oldFile);level.set(null,oldLevel);java.nio.file.Files.deleteIfExists(log);}
    }
    static void geometry(ClassLoader loader)throws Exception{
        customBounds(loader);
        String bn="com.fs.starfarer.combat.E."+(VersionProfile.current().isRc10()?"String":"o0OO"),internal=bn.replace('.','/');byte[] data;
        try(var in=loader.getResourceAsStream(internal+".class")){data=in.readAllBytes();}
        stockFailures(bn,data,loader);
        var te=new PatchEngine(new Config(new Properties()),Wave3Tess.patches());
        byte[] edited=te.transform(loader,internal,null,null,data);ck(edited!=null,"real Wave3 bounds carrier");
        var isolated=new ClassLoader(loader){protected Class<?> loadClass(String n,boolean resolve)throws ClassNotFoundException{
            if(!n.equals(bn)&&!n.startsWith(bn+"$"))return super.loadClass(n,resolve);
            synchronized(getClassLoadingLock(n)){Class<?> c=findLoadedClass(n);if(c==null){byte[] b=edited;
                if(!n.equals(bn))try(var in=loader.getResourceAsStream(n.replace('.','/')+".class")){b=in.readAllBytes();}catch(java.io.IOException e){throw new ClassNotFoundException(n,e);}
                c=defineClass(n,b,0,b.length);}if(resolve)resolveClass(c);return c;}
        }};
        var bt=isolated.loadClass(bn);Object src=bt.getConstructor().newInstance();var add=bt.getMethod("addSegment",float.class,float.class,float.class,float.class);
        add.invoke(src,1f,2f,3f,4f);var tess=bt.getDeclaredField("io$ct$tessCache");tess.setAccessible(true);
        var reset=SharedStateRuntime.class.getDeclaredMethod("resetBattle");reset.setAccessible(true);
        reset.invoke(null);SharedStateRuntime.beginWave();
        try{
            Object first=inCall(src);ck(first!=src&&first==inCall(src),"shared wave clone");tess.set(first,new Object());
            var sf=SharedStateRuntime.class.getDeclaredField("STATE");sf.setAccessible(true);
            Object st0=((ThreadLocal<?>)sf.get(null)).get();var cache=st0.getClass().getDeclaredField("waveBounds");cache.setAccessible(true);
            var map=(Map<?,?>)cache.get(st0);int before=map.size();var weak=disposable(bt);ck(map.size()==before+1,"weak entry created");
            for(int i=0;i<120&&map.size()!=before;i++){System.gc();Thread.sleep(10);ck(inCall(src)==first,"live entry retained");}
            ck(weak.refersTo(null)&&map.size()==before,"dead stock source and cache entry released");
            var floats=Arrays.stream(bt.getDeclaredFields()).filter(f->f.getType()==float.class&&!java.lang.reflect.Modifier.isStatic(f.getModifiers())).toList();
            int index=0;for(var f:floats){f.setAccessible(true);f.setFloat(src,++index*7);}
            var held=new ArrayList<Object>();for(String list:List.of("segments","origSegments")){
                var o=((List<?>)bt.getField(list).get(src)).get(0);var c=((List<?>)bt.getField(list).get(first)).get(0);held.add(c);
                var st=o.getClass();st.getField("isBreakEdge").setBoolean(o,true);
                for(String f:List.of("x1","y1","x2","y2"))st.getField(f).setFloat(o,++index);
                for(String f:List.of("p1","p2")){Object v=st.getField(f).get(o);v.getClass().getField("x").setFloat(v,++index);v.getClass().getField("y").setFloat(v,++index);}
            }
            SharedStateRuntime.beginWave();ck(inCall(src)==first&&tess.get(first)==null,"wave copy synced and tess invalidated");
            for(var f:floats)ck(f.getFloat(src)==f.getFloat(first),"outer float");
            index=0;for(String list:List.of("segments","origSegments")){
                var o=((List<?>)bt.getField(list).get(src)).get(0);var c=((List<?>)bt.getField(list).get(first)).get(0);
                ck(c==held.get(index++)&&c!=o,"segment reused");var st=o.getClass();
                ck(st.getField("isBreakEdge").getBoolean(c),"edge");
                for(String f:List.of("x1","y1","x2","y2"))ck(st.getField(f).getFloat(o)==st.getField(f).getFloat(c),"endpoint "+f);
                for(String f:List.of("p1","p2")){Object v=st.getField(f).get(o),v2=st.getField(f).get(c);
                    ck(v!=v2,"private vectors");for(String xy:List.of("x","y"))ck(v.getClass().getField(xy).getFloat(v)==v.getClass().getField(xy).getFloat(v2),"vector "+xy);}
            }
            var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
            long bytes=0;for(int i=0;i<24000;i++){SharedStateRuntime.beginWave();SharedStateRuntime.enterParallelCall();
                try{long start=bean.getCurrentThreadAllocatedBytes();Object copy=SharedStateRuntime.boundsView(src);long cost=bean.getCurrentThreadAllocatedBytes()-start;
                    if(i>=20000)bytes+=cost;ck(copy==first,"in-place wave");}finally{SharedStateRuntime.exitParallelCall();}}
            System.out.println("METRIC P0b bounds/cross-wave-sync bytes="+bytes+" calls=4000");ck(bytes==0,"steady-state sync allocated "+bytes);
            add.invoke(src,2f,3f,4f,5f);SharedStateRuntime.beginWave();var two=inCall(src);ck(two!=first,"addSegment reclone");
            bt.getMethod("clear").invoke(src);SharedStateRuntime.beginWave();var zero=inCall(src);ck(zero!=two,"clear reclone");
            reset.invoke(null);SharedStateRuntime.beginWave();ck(inCall(src)!=zero,"battle reset");
        }finally{reset.invoke(null);}
        System.out.println("PASS real bounds: one warning for unclonable/null-clone fallback, weak identity entry evicted after GC; independent non-wave calls, worker wave cache, exact original/current segment and vector sync, tess invalidation, size and battle fallback");
    }
}
