package io.combatturbo.agent;
import java.lang.invoke.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.lwjgl.util.vector.Vector2f;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.FogOfWarRevealPatch.*;
import static io.combatturbo.agent.CombatEngineFogCachePatch.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;
import static io.combatturbo.agent.TurboRuntime.State.*;

public final class FowTests {
    static final ClassLoader SYS=ClassLoader.getSystemClassLoader();
    static String T,B,GD,SD,CT,TD;
    static final String TEST="io/combatturbo/agent/FowTests", TRACK=TEST+"$Track";
    static void ok(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    static byte[] fromJar(Path p,String name)throws Exception{try(var z=new ZipFile(p.toFile());var in=z.getInputStream(z.getEntry(name+".class"))){return in.readAllBytes();}}
    static byte[] encode(ClassNode n,int flags){var w=new ClassWriter(flags);n.accept(w);return w.toByteArray();}
    static PatchEngine engine(ShapePatch p){return new PatchEngine(new Config(new Properties()),List.of(p));}
    static byte[] transform(ShapePatch p,byte[] in){
        var engine=engine(p);var out=engine.transform(SYS,new ClassReader(in).getClassName(),null,null,in);
        ok(out!=null&&TurboRuntime.entry(p.id()).state()==APPLIED,TurboRuntime.snapshot());
        ok(engine.transform(SYS,new ClassReader(out).getClassName(),null,null,out)==null&&TurboRuntime.entry(p.id()).reason().contains("ownership"),"idempotence");return out;
    }
    static void drift(ShapePatch p,ClassNode n){
        var in=encode(n,0);var copy=in.clone();var out=engine(p).transform(SYS,new ClassReader(in).getClassName(),null,null,in);
        ok(out==null&&Arrays.equals(copy,in)&&TurboRuntime.entry(p.id()).state()==SKIPPED_STRUCTURAL,"drift: "+TurboRuntime.snapshot());
    }
    static MethodNode reveal(ClassNode n){return method(n,"revealAroundPoint",RD);}
    static MethodNode make(ClassNode n,int flags,String name,String desc){var m=new MethodNode(flags,name,desc,null,null);n.methods.add(m);return m;}
    static ClassNode empty(String name){var n=new ClassNode();n.version=V17;n.access=ACC_PUBLIC|ACC_SUPER;n.name=name;n.superName="java/lang/Object";return n;}
    static void field(ClassNode n,int access,String name,String desc){n.fields.add(new FieldNode(access,name,desc,null,null));}
    static InsnNode op(int code){return new InsnNode(code);}
    static MethodInsnNode ctor(String owner,String desc){return new MethodInsnNode(INVOKESPECIAL,owner,"<init>",desc,false);}
    static void base(MethodNode m){m.instructions.add(seq(ld(0),ctor("java/lang/Object","()V")));}
    static class Loader extends ClassLoader {
        final Map<String,byte[]> defs=new HashMap<>();
        Loader(){super(SYS);}
        synchronized Class<?> loadLocal(String name)throws ClassNotFoundException{return loadClass(name.replace('/','.'));}
        protected synchronized Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
            byte[] b=defs.get(name.replace('.','/'));if(b==null)return super.loadClass(name,resolve);
            var c=findLoadedClass(name);if(c==null)c=defineClass(name,b,0,b.length);if(resolve)resolveClass(c);return c;
        }
    }
    public static class Track {
        public float x,y,r;public final Object key;public int updates;
        public Track(Object key,float x,float y,float r){this.key=key;this.x=x;this.y=y;this.r=r;}
        public void update(float x,float y){this.x=x;this.y=y;updates++;}
    }
    public static class CountingMap extends HashMap<Integer,Object>{
        public int gets;
        public Object get(Object key){gets++;return super.get(key);}
    }


    public static class ThrowingMap extends CountingMap {
        final RuntimeException failure=new IllegalStateException("injected put failure");
        boolean armed, mutate;
        @Override public Object put(Integer key,Object value){
            if(armed&&key==1){if(mutate)super.put(key,value);throw failure;}
            return super.put(key,value);
        }
    }
    static void failingPut(Loader l)throws Exception{
        var e=l.loadLocal(E);
        var get=e.getMethod("getFogOfWar",int.class);var set=e.getMethod("setCombatMap",l.loadLocal(B));
        for(boolean mutate:new boolean[]{false,true}){
            var m=new ThrowingMap(); m.mutate=mutate;
            var obj=e.getConstructor(Map.class).newInstance(m);
            set.invoke(obj,new Object[]{null});
            Object prior=get.invoke(obj,1);m.armed=true;
            try{set.invoke(obj,new Object[]{null});throw new AssertionError("expected put failure");}
            catch(InvocationTargetException x){ok(x.getCause()==m.failure,"exception identity");}
            ok((prior!=m.get(1))==mutate,"test map failure mode");
            ok(get.invoke(obj,0)==m.get(0)&&get.invoke(obj,1)==m.get(1),"failed put follows map state");
            var field=e.getDeclaredField(CACHE[1]);field.setAccessible(true);
            ok(field.get(obj)==null,"no cached failed publication");
        }
        System.out.println("PASS fog cache put throws before/after mutation: map identity and original exception");
    }
    static Class<?> failure(Reveal f,boolean[][] grid,int x,int y,float r)throws Exception{
        f.setup(grid,x,y);
        try{f.run(new Object(),0,0,r);return null;}catch(Throwable t){return t.getClass();}
    }
    static void malformedGrid(Reveal vanilla,Reveal fast)throws Exception{
        for(var grid:new boolean[][][]{null,new boolean[0][],new boolean[][]{null},new boolean[][]{new boolean[0]},new boolean[][]{new boolean[1],null}}){
            for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(float r:new float[]{0f,Float.NaN})
                ok(failure(vanilla,grid,x,y,r)==failure(fast,grid,x,y,r),"malformed grid exception differential");
        }
        System.out.println("PASS 90 malformed/empty/null fog grid control-flow cases");
    }

    // Isolated loadable fixture: actual instruction graph, neutral tracking record + math stand-in;
    // no game constructors, game singletons, or graphics infrastructure execute.
    static byte[] tFixture(byte[] original){
        var n=empty(T);var m=reveal(BytecodeChecks.read(original));n.methods.add(m);
        m.localVariables=null;
        var names=new LinkedHashMap<String,String>();var origins=new LinkedHashMap<String,String>();
        for(var i:m.instructions){
            if(i instanceof FieldInsnNode f){
                if(f.owner.equals(T)){if(f.desc.equals(MD))f.name="tracks";else if(f.desc.equals("[[Z"))f.name="grid";
                    else if(f.desc.equals("I"))f.name=origins.computeIfAbsent(f.name,k->origins.isEmpty()?"ox":"oy");}
                else if(!f.owner.equals(V)){
                    f.owner=TRACK;f.name=f.getOpcode()==PUTFIELD?"r":names.computeIfAbsent(f.name,k->names.isEmpty()?"x":"y");
                }
            }else if(i instanceof MethodInsnNode x){
                if(x.owner.equals(U)&&x.desc.equals(DD))x.name="distance";
                else if(x.owner.startsWith(T+"$")){x.owner=TRACK;if(!x.name.equals("<init>"))x.name="update";}
            }else if(i instanceof TypeInsnNode x&&x.desc.startsWith(T+"$"))x.desc=TRACK;
        }
        field(n,ACC_PUBLIC,"tracks",MD);field(n,ACC_PUBLIC,"grid","[[Z");field(n,ACC_PUBLIC,"ox","I");field(n,ACC_PUBLIC,"oy","I");
        var init=make(n,ACC_PUBLIC,"<init>",CT);base(init);
        init.instructions.add(seq(ld(0),new TypeInsnNode(NEW,"java/util/HashMap"),op(DUP),ctor("java/util/HashMap","()V"),fld(PUTFIELD,T,"tracks",MD),op(RETURN)));
        return encode(n,ClassWriter.COMPUTE_FRAMES);
    }
    static byte[] eFixture(){
        var n=empty(E);field(n,ACC_PRIVATE,"teams",MD);
        var init=make(n,ACC_PUBLIC,"<init>","(Ljava/util/Map;)V");base(init);init.instructions.add(seq(ld(0),ld(1),fld(PUTFIELD,E,"teams",MD),op(RETURN)));
        var set=make(n,ACC_PUBLIC,"setCombatMap",SD);
        for(int c:new int[]{ICONST_0,ICONST_1})set.instructions.add(seq(ld(0),fld(GETFIELD,E,"teams",MD),op(c),
              new MethodInsnNode(INVOKESTATIC,INT,"valueOf","(I)Ljava/lang/Integer;",false),new TypeInsnNode(NEW,T),op(DUP),ld(1),op(c),ctor(T,CT),iface(M,"put",PUT),op(POP)));
        set.instructions.add(op(RETURN));
        make(n,ACC_PUBLIC,"getFogOfWar",GD).instructions.add(seq(ld(0),fld(GETFIELD,E,"teams",MD),new VarInsnNode(ILOAD,1),new MethodInsnNode(INVOKESTATIC,INT,"valueOf","(I)Ljava/lang/Integer;",false),iface(M,"get",GET),new TypeInsnNode(CHECKCAST,T),op(ARETURN)));
        // Static writer: receiver lives on the operand stack, never assume local 0 is "this".
        make(n,ACC_PUBLIC|ACC_STATIC,"destroyInstance","(L"+E+";)V").instructions.add(seq(ld(0),op(ACONST_NULL),fld(PUTFIELD,E,"teams",MD),op(RETURN)));
        return encode(n,ClassWriter.COMPUTE_FRAMES);
    }
    static Loader fixtures(byte[] fog,byte[] eng){
        var l=new Loader();l.defs.put(B,encode(empty(B),0));l.defs.put(T,fog);l.defs.put(E,eng);
        var utils=empty(U);make(utils,ACC_PUBLIC|ACC_STATIC,"distance",DD).instructions.add(seq(ld(0),ld(1),new MethodInsnNode(INVOKESTATIC,"io/combatturbo/agent/FowPremain","distance",DD,false),op(FRETURN)));
        l.defs.put(U,encode(utils,ClassWriter.COMPUTE_FRAMES));return l;
    }
    static class Reveal {
        final Object t;final MethodHandle invoke;final Field grid,ox,oy,tracks;
        Reveal(Loader l)throws Throwable{
            var cl=l.loadLocal(T);t=cl.getConstructor(l.loadLocal(B),int.class).newInstance(null,0);
            grid=cl.getField("grid");ox=cl.getField("ox");oy=cl.getField("oy");tracks=cl.getField("tracks");
            invoke=MethodHandles.publicLookup().unreflect(cl.getMethod("revealAroundPoint",Object.class,float.class,float.class,float.class)).bindTo(t);
        }
        void setup(boolean[][] g,int a,int b)throws Exception{grid.set(t,g);ox.setInt(t,a);oy.setInt(t,b);}
        void run(Object k,float x,float y,float r)throws Throwable{invoke.invokeExact(k,x,y,r);}
        Track track(Object k)throws Exception{return (Track)((Map<?,?>)tracks.get(t)).get(k);}
    }
    static void engineBehavior(Loader l)throws Throwable{
        var e=l.loadLocal(E);var m=new CountingMap();var obj=e.getConstructor(Map.class).newInstance(m);
        var get=e.getMethod("getFogOfWar",int.class);var set=e.getMethod("setCombatMap",l.loadLocal(B));
        ok(get.invoke(obj,0)==null&&m.gets==1,"pre-set fallback");
        set.invoke(obj,new Object[]{null});Object a=get.invoke(obj,0),b=get.invoke(obj,1);
        ok(a!=null&&b!=null&&a!=b&&m.gets==1,"both cache hits");
        m.put(2,b);ok(get.invoke(obj,2)==b&&m.gets==2&&get.invoke(obj,-1)==null&&m.gets==3,"other keys");
        set.invoke(obj,new Object[]{null});ok(get.invoke(obj,0)!=a&&get.invoke(obj,1)!=b&&m.gets==3,"refresh");
        e.getMethod("destroyInstance",e).invoke(null,obj);
        for(String s:CACHE){var f=e.getDeclaredField(s);f.setAccessible(true);ok(f.get(obj)==null,"released "+s);}
        try{get.invoke(obj,0);throw new AssertionError("expected vanilla null map");}catch(InvocationTargetException ex){ok(ex.getCause() instanceof NullPointerException,"destroyed fallback");}
    }
    static boolean[][] copy(boolean[][] a){var b=new boolean[a.length][];for(int i=0;i<b.length;i++)b[i]=a[i].clone();return b;}
    static void differential(Reveal vanilla,Reveal patched)throws Throwable{
        var rng=new Random(0xF09_040L);Object k=new Object();int checked=0;
        for(int i=0;i<1000;i++){
            int w=1+rng.nextInt(48),h=1+rng.nextInt(43),ox=rng.nextInt(w),oy=rng.nextInt(h);
            var g=new boolean[w][h];for(var row:g)for(int j=0;j<h;j++)row[j]=rng.nextInt(5)==0;
            float x=(rng.nextFloat()-.5f)*w*750f,y=(rng.nextFloat()-.5f)*h*750f;
            float r=switch(i%16){case 0->0f;case 1->-37.5f;case 2->Float.NaN;case 3->2500f;case 4->Math.nextDown(2500f);case 5->Math.nextUp(2500f);default->500f+rng.nextFloat()*5500f;};
            if(i%16>=3&&i%16<=5){x=0;y=0;}
            var a=copy(g);var b=copy(g);vanilla.setup(a,ox,oy);patched.setup(b,ox,oy);
            vanilla.run(k,x,y,r);patched.run(k,x,y,r);FogOfWarHelper.revealGrid(g,ox,oy,x,y,r);
            ok(Arrays.deepEquals(a,b)&&Arrays.deepEquals(a,g),"cell mismatch, seed case "+i);checked+=w*h;
        }
        k=new Object();patched.run(k,1,2,3);var before=patched.track(k);patched.run(k,50,51,52);
        ok(patched.track(k)==before&&before.key==k&&before.x==50&&before.y==51&&before.r==52&&before.updates==1,"tracking identity/update");
        patched.run(k,500,501,502);ok(before!=patched.track(k)&&patched.track(k).x==500,"tracking replacement");
        System.out.printf("PASS 1000 differential cases, %,d cells, 0 differences (actual vanilla loop / transformed fixture / direct helper); tracking preserved%n",checked);
    }
    static final int N=50_000, K=88;
    static final Object[] keys=new Object[K];static final float[] px=new float[K],py=new float[K],radius=new float[K];
    static {var rnd=new Random(861);for(int i=0;i<K;i++){keys[i]=new Object();px[i]=(rnd.nextFloat()-.5f)*38_000;py[i]=(rnd.nextFloat()-.5f)*34_000;radius[i]=500+rnd.nextFloat()*3000;}}
    static final com.sun.management.ThreadMXBean MX=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static record Sample(long bytes,long ns,int cells){}
    static Sample sample(Reveal f,boolean[][] g,int n)throws Throwable{
        long start=System.nanoTime(),alloc=MX.getCurrentThreadAllocatedBytes();
        for(int i=0;i<n;i++){int k=i%K;if(k==0)for(var row:g)Arrays.fill(row,false);
            f.run(keys[k],px[k],py[k],radius[k]);}
        long bytes=MX.getCurrentThreadAllocatedBytes()-alloc,elapsed=System.nanoTime()-start;
        int sum=0;for(var row:g)for(boolean c:row)if(c)sum++;
        return new Sample(bytes,elapsed,sum);
    }
    static void bench(Reveal a,Reveal b)throws Throwable{
        ok(MX.isThreadAllocatedMemorySupported(),"ThreadMXBean unavailable");MX.setThreadAllocatedMemoryEnabled(true);
        var ga=new boolean[96][82];var gb=copy(ga);a.setup(ga,48,41);b.setup(gb,48,41);
        for(int i=0;i<3;i++){sample(a,ga,15000);sample(b,gb,15000);}
        long[][] ns=new long[2][5],alloc=new long[2][5];int cells=0;
        for(int i=0;i<5;i++){
            Sample va,pa;if((i&1)==0){va=sample(a,ga,N);pa=sample(b,gb,N);}else{pa=sample(b,gb,N);va=sample(a,ga,N);}
            ok(va.cells>0&&va.cells==pa.cells&&Arrays.deepEquals(ga,gb),"benchmark equivalence");cells=va.cells;
            ns[0][i]=va.ns;ns[1][i]=pa.ns;alloc[0][i]=va.bytes;alloc[1][i]=pa.bytes;
        }
        for(var arr:ns)Arrays.sort(arr);for(var arr:alloc)Arrays.sort(arr);
        ok(alloc[1][2]==0,"expected zero steady-state B, got "+Arrays.toString(alloc[1]));
        System.out.printf(Locale.ROOT,"FOW BENCH 50000 calls / 88 stable revealers, 5 alternating pairs median, cells=%d: vanilla %d B %.3f ms %.0f calls/s; patched %d B %.3f ms %.0f calls/s%n",
            cells,alloc[0][2],ns[0][2]/1e6,N*1e9/ns[0][2],alloc[1][2],ns[1][2]/1e6,N*1e9/ns[1][2]);
    }

    public static void main(String[] args)throws Throwable{
        TurboRuntime.configure(null,"OFF",false);var jar=Path.of(args[0]);var reveal=new FogOfWarRevealPatch();var cache=new CombatEngineFogCachePatch();
        var profile=VersionProfile.detect(SYS);
        var sym=CombatEngineFogCachePatch.symbols(profile);
        T=sym.fog(); B=sym.map(); GD=sym.gd(); SD=sym.sd(); CT=sym.ct(); TD=sym.td();
        var t=fromJar(jar,T);var e=fromJar(jar,E);
        var bad=BytecodeChecks.read(t);for(var i:reveal(bad).instructions)if(i.getOpcode()==BASTORE){reveal(bad).instructions.set(i,op(IASTORE));break;}drift(reveal,bad);
        bad=BytecodeChecks.read(e);var get=method(bad,"getFogOfWar",GD);String mapName=((FieldInsnNode)ops(get).get(1)).name;
        make(bad,ACC_PRIVATE,"drift","()V").instructions.add(seq(ld(0),fld(GETFIELD,E,mapName,MD),iface(M,"clear","()V"),op(RETURN)));drift(cache,bad);
        for(var p:List.of(reveal,cache)){
            var cfg=new Properties();cfg.setProperty("patch."+p.id(),"false");
            ok(!new Config(cfg).enabled(p),"config switch");String key="combatturbo.patch."+p.id();
            System.setProperty(key,"false");try{ok(!new Config(new Properties()).enabled(p),"system override");}finally{System.clearProperty(key);}
        }
        ok(engine(reveal).transform(new Loader(),T,null,null,t)==null&&TurboRuntime.entry(reveal.id()).state()==SKIPPED_STRUCTURAL,"bridge loader");
        var tout=transform(reveal,t);var eout=transform(cache,e);var m=reveal(BytecodeChecks.read(tout));var a=ops(m);
        ok(count(a,i->type(i,NEW,V)||call(i,INVOKESPECIAL,V,"<init>","(FF)V")||call(i,INVOKESTATIC,U,null,DD))==0
            &&count(a,i->call(i,INVOKESTATIC,H,"revealGrid",HD))==1,"real reveal postconditions");
        var nd=BytecodeChecks.read(eout);var dest=ops(method(nd,"destroyInstance","()V"));
        int clear=one(dest,i->f(i,PUTFIELD,E,mapName,MD),"real destroy map");
        ok(f(dest.get(clear-5),PUTFIELD,E,CACHE[0],TD)&&f(dest.get(clear-2),PUTFIELD,E,CACHE[1],TD)
           &&dest.get(clear-6).getOpcode()==ACONST_NULL&&dest.get(clear-3).getOpcode()==ACONST_NULL,"real destroy invalidation");
        System.out.printf("PASS real %s.class %d -> %d and CombatEngine.class %d -> %d APPLIED; CheckClassAdapter + BasicVerifier + metadata SimpleVerifier; destroyInstance clears both. Both drifts SKIPPED_STRUCTURAL/original intact.%n",
            T,t.length,tout.length,e.length,eout.length);
        var tf=tFixture(t);var ef=eFixture();var vanilla=new Reveal(fixtures(tf,ef));var patched=fixtures(transform(reveal,tf),transform(cache,ef));
        var fast=new Reveal(patched);engineBehavior(patched);System.out.println("PASS both cache hits, unknown-key and pre-set fallback, replacement, destroy releases both");
        failingPut(patched);malformedGrid(vanilla,fast);differential(vanilla,fast);bench(vanilla,fast);
        if(args.length>1){
            Path root=Path.of(args[1]);
            var defs=fixtures(tf,ef).defs;
            for(String marker:profile.isRc10()?List.of("com/fs/starfarer/combat/while","com/fs/starfarer/combat/ai/N")
                :List.of("com/fs/starfarer/combat/O","com/fs/starfarer/combat/ai/OO0O")){
                defs.put(marker,fromJar(jar,marker)); // resources for detection only, never defined
            }
            for(var kv:defs.entrySet()){
                Path file=root.resolve(kv.getKey()+".class");Files.createDirectories(file.getParent());Files.write(file,kv.getValue());
            }
        }
    }
}
