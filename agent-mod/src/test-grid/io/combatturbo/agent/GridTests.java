package io.combatturbo.agent;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import java.lang.reflect.*;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import org.lwjgl.util.vector.Vector2f;
import static io.combatturbo.agent.TurboRuntime.State.*;

public final class GridTests {
    static final String G=CollisionGridPatch.G, ID="collision-grid";
    static final ClassLoader SYS=ClassLoader.getSystemClassLoader();
    static record Key(int key){public int hashCode(){return key%3;}}
    static Vector2f v(float x,float y){return new Vector2f(x,y);}
    static final Vector2f mid=v(0,0);
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void same(Iterator<?> a,Iterator<?> b){
        while(a.hasNext())check(b.hasNext()&&a.next()==b.next(),"identity/order/length");
        check(!b.hasNext(),"unexpected tail");
    }
    static void expect(Class<? extends Throwable> type,Runnable r){
        try{r.run();}catch(Throwable ex){if(type.isInstance(ex))return;throw ex;}
        throw new AssertionError("expected "+type.getSimpleName());
    }
    static class Isolated extends ClassLoader{
        Class<?> define(byte[] b){return defineClass(G.replace('/','.'),b,0,b.length);}
    }
    interface Factory{CollisionGridAPI make(float a,float b,float c,float d,float size);}
    static Factory patched(String jar,Path classpath)throws Exception{
        byte[] in;try(var z=new ZipFile(jar);var s=z.getInputStream(z.getEntry(G+".class"))){in=s.readAllBytes();}
        var patch=new CollisionGridPatch();var cfg=new Config(new Properties());
        var probe=BytecodeChecks.read(in);var plan=patch.inspect(probe);check(plan.matched(),plan.reason());
        var f=classpath.resolve(G+".class");Files.createDirectories(f.getParent());Files.write(f,in); // test-only system-loader E2E
        for(String key:List.of("enabled","verify.bytecode","patch.collision-grid.enabled")){
            var flags=new Properties();flags.setProperty(key,"false");var off=new PatchEngine(new Config(flags),List.of(patch));
            check(off.transform(SYS,G,null,null,in)==null&&TurboRuntime.entry(ID).state()==DISABLED,key);
        }
        var engine=new PatchEngine(cfg,List.of(patch));
        check(engine.transform(new Isolated(),G,null,null,in)==null&&TurboRuntime.entry(ID).state()==SKIPPED_STRUCTURAL,"loader");
        probe.fields.remove(0);var cw=new ClassWriter(0);probe.accept(cw);byte[] broken=cw.toByteArray();
        check(engine.transform(SYS,G,null,null,broken)==null&&TurboRuntime.entry(ID).state()==SKIPPED_STRUCTURAL,"drift");
        byte[] out=engine.transform(SYS,G,null,null,in);
        check(out!=null&&TurboRuntime.entry(ID).state()==APPLIED,TurboRuntime.snapshot());
        check(engine.transform(SYS,G,null,null,broken)==null,"latest drift must not emit bytes");
        var skipped=TurboRuntime.entry(ID);
        check(skipped.state()==SKIPPED_STRUCTURAL&&G.equals(skipped.target())&&!skipped.reason().isBlank(),
            "latest same-target drift must be visible after earlier APPLIED: "+TurboRuntime.snapshot());
        check(engine.transform(SYS,G,null,null,out)==null&&TurboRuntime.entry(ID).state()==APPLIED
            &&TurboRuntime.entry(ID).reason().contains("ownership"),"valid owned input restores APPLIED without injecting a second copy");
        var fresh=new PatchEngine(cfg,List.of(patch));
        check(fresh.transform(new Isolated(),G,null,null,out)==null&&TurboRuntime.entry(ID).state()==SKIPPED_STRUCTURAL,"loader guard precedes marker");
        var loader=new Isolated();var c=loader.define(out);check(c.getClassLoader()==loader,"isolated definition");
        var ctor=c.getConstructor(float.class,float.class,float.class,float.class,float.class);
        System.out.printf("PASS real G.class %d -> %d bytes APPLIED, CheckClassAdapter/BasicVerifier/SimpleVerifier, isolated JVM definition, drift, guard, idempotence%n",in.length,out.length);
        return (a,b,y,d,size)->{try{return (CollisionGridAPI)ctor.newInstance(a,b,y,d,size);}
            catch(InvocationTargetException e){if(e.getCause() instanceof Error t)throw t;if(e.getCause() instanceof RuntimeException t)throw t;throw new AssertionError(e);}
            catch(ReflectiveOperationException e){throw new AssertionError(e);}};
    }
    static final Factory REF=(a,b,c,d,s)->new RefGrid(a,b,c,d,s,false), FAST=(a,b,c,d,s)->new RefGrid(a,b,c,d,s,true);
    static void vals(Iterator<?> it,Object... items){same(Arrays.asList(items).iterator(),it);}
    static void directed(Factory fn)throws Exception{
        expect(NegativeArraySizeException.class,()->fn.make(10,-20,0,20,1));
        expect(NegativeArraySizeException.class,()->fn.make(-10,20,-10,20,-1));
        for(float[] r:new float[][]{{0,0,0,0,0},{0,0,0,30,10},{0,30,0,0,10},{-10000,10000,-10000,10000,300},{-1000.5f,1000.5f,-780.5f,858.7f,1500},{-1024,1024,-1024,1024,300}}){
            var g=fn.make(r[0],r[1],r[2],r[3],r[4]);var ref=new RefGrid(r[0],r[1],r[2],r[3],r[4],false);
            FastGridState state;
            if(g instanceof RefGrid kgrid)state=kgrid.fast;
            else{var st=g.getClass().getDeclaredField(CollisionGridPatch.STATE);st.setAccessible(true);state=(FastGridState)st.get(g);}
            for(String dimension:List.of("width","height")){
                var df=FastGridState.class.getDeclaredField(dimension);df.setAccessible(true);
                check(df.getInt(state)==(dimension.equals("width")?ref.width:ref.height),"original ctor dimensions");
            }
            if(r[4]==0){g.addObject(null,mid,0,0);vals(g.getCheckIterator(mid,0,0));continue;} // 0/0 -> zero; original inclusive int loops can overflow on infinite bounds
            var points=new ArrayList<Vector2f>();
            for(int k=-5;k<=5;k++)for(float eps:new float[]{0,.0001f,-.0001f,r[4]/2}){
                var p=v(k*r[4]+eps,-k*r[4]-eps);points.add(p);Object o=new Object();ref.addObject(o,p,0,0);g.addObject(o,p,0,0);
            }
            for(var p:points)same(ref.getCheckIterator(p,0,0),g.getCheckIterator(p,0,0));
            same(ref.getCheckIterator(mid,100000,100000),g.getCheckIterator(mid,100000,100000));
        }
        var g=fn.make(-20,20,-20,20,10);
        Key a=new Key(1),equal=new Key(1),b=new Key(2);Object c=new Object();
        var empty=g.getCheckIterator(mid,0,0);vals(empty);expect(NoSuchElementException.class,empty::next);expect(UnsupportedOperationException.class,empty::remove);
        g.addObject(a,mid,14,14);g.addObject(a,mid,14,14);g.addObject(equal,mid,0,0);
        vals(g.getCheckIterator(mid,0,0),a);g.removeObject(equal,mid,14,14);vals(g.getCheckIterator(mid,0,0),a);
        g.removeObject(equal,mid,14,14);vals(g.getCheckIterator(mid,0,0),equal);
        g.removeObject(equal,v(-15,-15),0,0);vals(g.getCheckIterator(mid,0,0),equal);
        g.addObject(null,mid,0,0);g.addObject(null,mid,0,0);g.addObject(b,mid,0,0);
        var old=g.getCheckIterator(mid,100000,100000);var other=g.getCheckIterator(mid,0,0);
        expect(UnsupportedOperationException.class,old::remove);check(old.next()==equal,"first instance");
        g.removeObject(b,mid,0,0);g.addObject(c,mid,0,0);check(other.next()==equal && old.next()==null,"interleave");
        vals(g.getCheckIterator(mid,0,0),equal,null,c);vals(old,b);vals(other,null,b);
        for(var it:List.of(old,other)){check(!it.hasNext()&&!it.hasNext(),"exhausted");expect(NoSuchElementException.class,it::next);expect(UnsupportedOperationException.class,it::remove);}
        for(var p:List.of(v(-100,0),v(100,0),v(0,-100),v(0,100)))vals(g.getCheckIterator(p,0,0));
        for(int i=0;i<128;i++){g.addObject(b,mid,0,0);g.removeObject(b,mid,0,0);vals(g.getCheckIterator(mid,0,0),equal,null,c);}
        // Drop a live iterator; it cannot reserve the next iterator or change its start.
        g.getCheckIterator(mid,0,0).next();vals(g.getCheckIterator(mid,0,0),equal,null,c);
        var pool=Executors.newFixedThreadPool(4);
        var go=new CountDownLatch(1);var jobs=new ArrayList<Future<?>>();
        try{
            for(int t=0;t<4;t++)jobs.add(pool.submit(()->{go.await();for(int i=0;i<2000;i++)vals(g.getCheckIterator(mid,22,22),equal,null,c);return null;}));
            go.countDown();for(int i=0;i<2000;i++)vals(g.getCheckIterator(mid,22,22),equal,null,c);for(var j:jobs)j.get();
        }finally{pool.shutdownNow();}
    }
    static void random(Factory fn){
        var rng=new Random(0xC0FFEE);
        var objects=new Object[40];for(int i=1;i<objects.length;i++)objects[i]=i%2==0?new Key(i/4):new Object();
        for(int s=0;s<200;s++){
            float size=3+rng.nextInt(12);var g=fn.make(-3.1f*size,5*size,-4*size,4*size,size);
            var r=REF.make(-3.1f*size,5*size,-4*size,4*size,size);
            for(int i=0;i<1000;i++){
                var p=v((rng.nextInt(29)-14)*size/2,(rng.nextInt(29)-14)*size/2);
                float w=(rng.nextInt(9)-2)*size/2,h=(rng.nextInt(9)-2)*size/2;Object o=objects[rng.nextInt(objects.length)];
                switch(rng.nextInt(3)){case 0->{g.addObject(o,p,w,h);r.addObject(o,p,w,h);}
                    case 1->{g.removeObject(o,p,w,h);r.removeObject(o,p,w,h);}default->{}}
                if(i%31==0){w=100000;h=100000;}
                same(r.getCheckIterator(p,w,h),g.getCheckIterator(p,w,h));
            }
        }
    }
    // Side effects on the stamp table must not survive nested owner reads, user
    // hashCode exceptions, epoch wrap, or removal of all grid references.
    static void scratchLifecycle()throws Exception{
        var g=new FastGridState(2,1);Object keep=new Object();g.addCell(1,0,keep);
        class Callback{
            boolean armed=true,fail;
            public int hashCode(){
                if(armed){armed=false;try{vals(g.query(1,1,0,0),keep);}finally{armed=true;}}
                if(fail)throw new IllegalStateException("fixture");
                return 17;
            }
        }
        Callback cb=new Callback();Object a=new Object();g.addCell(0,0,a);g.addCell(0,0,cb);
        Object c=new Object(),d=new Object();g.addCell(0,0,c);g.addCell(0,0,d);
        vals(g.query(0,1,0,0),a,cb,c,d,keep);cb.fail=true;
        expect(IllegalStateException.class,()->g.query(0,1,0,0));cb.fail=false;
        var scratch=GridV2Tests.field(g,"ownerScratch");
        var ep=scratch.getClass().getDeclaredField("epoch");ep.setAccessible(true);ep.setInt(scratch,Integer.MAX_VALUE);
        vals(g.query(0,1,0,0),a,cb,c,d,keep);
        for(String name:List.of("keys","scratchOut")){
            var f=scratch.getClass().getDeclaredField(name);f.setAccessible(true);
            check(Arrays.stream((Object[])f.get(scratch)).allMatch(Objects::isNull),"retained scratch object");
        }
        g.removeCell(0,0,a);g.removeCell(0,0,cb);var one=g.query(1,1,0,0);g.removeCell(1,0,keep);
        expect(UnsupportedOperationException.class,one::remove);vals(one,keep);expect(NoSuchElementException.class,one::next);
        System.out.println("PASS reentrant read, exception cleanup, stamp wrap, released keys, singleton snapshot");
    }
    public static void main(String... args)throws Exception{
        GridV2Tests.run();scratchLifecycle();GridSchemeDTests.run();
        TurboRuntime.configure(null,"OFF",false);var real=patched(args[0],Path.of(args[1]));
        for(Factory f:List.of(FAST,real)){directed(f);random(f);System.out.println("PASS "+(f==FAST?"FastGridState":"transformed G")+" directed+200x1000 seed=0xC0FFEE, 0 identity/order mismatches");}
        expect(OutOfMemoryError.class,()->new FastGridState(65536,65536));
        var ref=REF.make(0,20,0,20,10);Object k=new Object();ref.addObject(k,mid,0,0);
        var it=(RefGrid.Snapshot)ref.getCheckIterator(mid,0,0);it.next();vals(it.rewind(),k);
        check(!new CollisionGridPatch().targetCandidateFilter(G+"$o"),"T15 private cache clone class must remain untouched");
        System.out.println("PASS T15 private cache-clone unmodified by target filter; reference rewind verified (not a public Iterator method)");
        GridBench.run(real);
    }
}
