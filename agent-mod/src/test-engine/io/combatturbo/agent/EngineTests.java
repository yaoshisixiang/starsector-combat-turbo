package io.combatturbo.agent;
import java.util.*;
import java.util.function.Consumer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.TurboRuntime.State.*;
public final class EngineTests {
    static final String NAME="fixture/CombatLoop";
    static final ClassLoader SYS=ClassLoader.getSystemClassLoader();
    static int passed;
    static void ok(boolean x){if(!x)throw new AssertionError(TurboRuntime.snapshot());}
    static void pass(String name){passed++;System.out.println("PASS "+name);}
    static void method(ClassWriter w,String name,boolean broken){
        MethodVisitor m=w.visitMethod(ACC_PUBLIC,name,"(I)I",null,null);m.visitCode();m.visitVarInsn(ILOAD,1);
        if(!broken)m.visitMethodInsn(INVOKESTATIC,"java/lang/Math","abs","(I)I",false);
        m.visitVarInsn(ALOAD,0);m.visitFieldInsn(GETFIELD,NAME,"bias","I");m.visitInsn(IADD);m.visitInsn(IRETURN);m.visitMaxs(0,0);m.visitEnd();
    }
    static byte[] fixture(String caption,boolean broken,boolean ambiguous){
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_FRAMES);w.visit(V17,ACC_PUBLIC|ACC_SUPER,NAME,null,"java/lang/Object",null);
        w.visitField(ACC_PUBLIC,"bias","I",null,null).visitEnd();
        MethodVisitor init=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);init.visitCode();init.visitVarInsn(ALOAD,0);init.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);init.visitInsn(RETURN);init.visitMaxs(0,0);init.visitEnd();
        MethodVisitor s=w.visitMethod(ACC_PUBLIC,"caption","()Ljava/lang/String;",null,null);s.visitCode();s.visitLdcInsn(caption);s.visitInsn(ARETURN);s.visitMaxs(0,0);s.visitEnd();
        method(w,"tick",broken);if(ambiguous)method(w,"also",false);w.visitEnd();return w.toByteArray();
    }
    static int execute(byte[] b,String caption)throws Exception{
        class Specimen extends ClassLoader {Specimen(){super(SYS);}Class<?> define(){return defineClass(NAME.replace('/','.'),b,0,b.length);}}
        Class<?> c=new Specimen().define();Object x=c.getConstructor().newInstance();ok(c.getMethod("caption").invoke(x).equals(caption));return (int)c.getMethod("tick",int.class).invoke(x,-9);
    }
    static PatchEngine engine(CombatPatch... ps){
        Properties c=new Properties();c.setProperty("patch.method-timing.enabled","true");c.setProperty("telemetry.enabled","true");return new PatchEngine(new Config(c),List.of(ps));
    }
    static byte[] run(PatchEngine e,byte[] input){return e.transform(SYS,NAME,null,null,input);}
    static CombatPatch testPatch(String id,Consumer<MethodNode> edit){
        return new CombatPatch(){
            public String id(){return id;} public String description(){return "synthetic verification fixture";} public boolean defaultEnabled(){return true;}
            public boolean targetCandidateFilter(String n){return NAME.equals(n);}
            public MatchPlan inspect(ClassNode n){n.fields.clear();return MatchPlan.hit("tick","(I)I");} // intentionally mutates probe clone
            public void apply(ClassNode n,MatchPlan plan){edit.accept(n.methods.stream().filter(m->m.name.equals(plan.method())).findFirst().orElseThrow());}
            public boolean postVerify(ClassNode n){return n.fields.size()==1;}
        };
    }
    static void profileTests()throws Exception{
        var uri=new java.net.URI("file:/synthetic-marker").toURL();
        Set<String> eight=Set.of("new/T","O","ai/OO0O"),ten=Set.of("new/S","while","ai/N");
        class Probes extends ClassLoader{
            final Set<String> symbols;int n;
            Probes(Set<String> symbols){super(null);this.symbols=symbols;}
            @Override public java.net.URL getResource(String name){
                String p="com/fs/starfarer/combat/";ok(name.startsWith(p)&&name.endsWith(".class"));
                String key=name.substring(p.length(),name.length()-6);ok(eight.contains(key)||ten.contains(key));n++;
                return symbols.contains(key)?uri:null;
            }
        }
        var a=new Probes(eight);var b=new Probes(ten);var mixed=new HashSet<>(ten);mixed.addAll(eight);
        ok(VersionProfile.detect(a)==VersionProfile.RC8&&VersionProfile.detect(b)==VersionProfile.RC10);
        int before=a.n;ok(VersionProfile.detect(a)==VersionProfile.RC8&&before==a.n);
        ok(VersionProfile.detect(new Probes(mixed))==VersionProfile.UNKNOWN&&VersionProfile.detect(new Probes(Set.of("while","ai/N")))==VersionProfile.UNKNOWN);
        try(var x=VersionProfile.RC10.enter()){ok(VersionProfile.current().isRc10());try(var y=VersionProfile.RC8.enter()){ok(!VersionProfile.current().isRc10());}ok(VersionProfile.current().isRc10());}
        pass("loader-isolated profiles, marker-only probes and memoization, unknown/mixed safe fallback, nested scopes");
    }
    public static void main(String... args)throws Exception{
        TurboRuntime.configure(null,"OFF",true);
        profileTests();
        var demo=new DemoTimingPatch();
        for(String caption:List.of("battle","舰队交战")){
            byte[] in=fixture(caption,false,false);byte[] out=run(engine(demo),in);
            long prior=TurboRuntime.samples();ok(out!=null&&TurboRuntime.entry(demo.id()).state()==APPLIED&&execute(out,caption)==9&&TurboRuntime.samples()==prior+1);pass("translation contract: "+caption);
            ok(run(engine(demo),out)==null&&TurboRuntime.entry(demo.id()).reason().contains("ownership"));pass("ownership idempotence: "+caption);
        }
        for(boolean broken:List.of(true,false)){
            byte[] in=fixture("label",broken,!broken);ok(run(engine(demo),in)==null&&TurboRuntime.entry(demo.id()).state()==SKIPPED_STRUCTURAL&&execute(in,"label")==(broken?-9:9));pass(broken?"structural drift":"ambiguous two matches");
        }
        byte[] in=fixture("stable",false,false);
        var bad=testPatch("bad-stack",m->{m.instructions.set(m.instructions.getLast(),new InsnNode(ARETURN));});
        var typeBad=testPatch("bad-type",m->{m.instructions.insertBefore(m.instructions.getLast(),new InsnNode(POP));InsnList list=new InsnList();list.add(new VarInsnNode(ALOAD,0));list.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/String","length","()I",false));m.instructions.insertBefore(m.instructions.getLast(),list);});
        for(var p:List.of(bad,typeBad)){
            ok(run(engine(p),in)==null&&TurboRuntime.entry(p.id()).state()==FAILED_VERIFY&&TurboRuntime.entry(p.id()).reason().contains("AnalyzerException")&&execute(in,"stable")==9);pass("rollback: "+p.id()+" -> original class executable");
        }
        for(boolean first:List.of(true,false)){
            var e=first?engine(bad,demo):engine(demo,bad);
            byte[] out=run(e,in);ok(out!=null&&TurboRuntime.entry("bad-stack").state()==FAILED_VERIFY&&TurboRuntime.entry(demo.id()).state()==APPLIED&&execute(out,"stable")==9);pass("same-class independent commits, failure "+(first?"before":"after"));
        }
        var safe=testPatch("read-clone",m->{});ok(execute(run(engine(safe),in),"stable")==9);pass("inspect mutation isolated");
        var h=new Hierarchy(SYS,BytecodeChecks.read(in));ok(h.common("[[I","[[F").equals("[Ljava/lang/Object;")&&h.assign("[Ljava/lang/Object;","[[I")&&!h.assign("[Ljava/lang/Object;","[I"));pass("array hierarchy");
        class NoLoad extends ClassLoader{
            NoLoad(){super(SYS);}
            @Override protected Class<?> loadClass(String n,boolean resolve){throw new AssertionError("class loading prohibited: "+n);}
            @Override public java.io.InputStream getResourceAsStream(String name){return SYS.getResourceAsStream(name);}
        }
        Hierarchy nh=new Hierarchy(new NoLoad(),BytecodeChecks.read(in));
        ok(nh.assign("java/util/Collection","java/util/ArrayList")&&nh.common("java/util/ArrayList","java/util/LinkedList").equals("java/util/AbstractList"));pass("metadata-only hierarchy, target class loading forbidden");
        try{nh.common("unknown/A","unknown/B");throw new AssertionError("unknown hierarchy accepted");}catch(IllegalArgumentException expected){}pass("missing resource rejected");
        ok(engine(demo).transform(new NoLoad(),NAME,null,null,in)==null&&TurboRuntime.entry(demo.id()).state()==SKIPPED_STRUCTURAL);pass("invisible runtime bridge refused");
        String group="tesselator-bounds-cache";
        TurboRuntime.report(group,WAITING,"test","",0);
        TurboRuntime.report(group,APPLIED,"ok","bounds",1);
        TurboRuntime.report(group,SKIPPED_STRUCTURAL,"drift","callback",2);
        TurboRuntime.report(group,APPLIED,"ok","driver",3);
        ok(TurboRuntime.entry(group).state()==SKIPPED_STRUCTURAL&&TurboRuntime.entry(group).target().equals("callback"));
        TurboRuntime.report(group,DISABLED,"test reset","",0);
        ok(TurboRuntime.entry(group).state()==DISABLED);pass("multi-class tessellation drift is not hidden by a successful carrier");
        var cfgRoot=java.nio.file.Files.createTempDirectory(java.nio.file.Path.of("build"),"config12a-");
        var missing=Config.load(cfgRoot.resolve("absent"));ok(missing.bool("enabled",true)&&System.getProperty("io.combatturbo.configWarning").contains("absent"));
        var cfg=cfgRoot.resolve("mixed");java.nio.file.Files.writeString(cfg,"\ufeffgood=false\nbad=maybe\nbroken=\\uZZZZ\nlater=true\n");
        var mixed=Config.load(cfg);ok(!mixed.bool("good",true)&&mixed.bool("bad",true)&&mixed.bool("later",false));
        System.setProperty("combatturbo.patch.method-timing","invalid");try{ok(!mixed.enabled(demo));}finally{System.clearProperty("combatturbo.patch.method-timing");}
        var log=cfgRoot.resolve("warning.log");TurboRuntime.configure(log,"nonsense",false);
        TurboRuntime.report("multi",APPLIED,"good","a",5);TurboRuntime.report("multi",SKIPPED_STRUCTURAL,"partial","b",6);
        ok(TurboRuntime.entry("multi").state()==SKIPPED_STRUCTURAL&&TurboRuntime.snapshot().contains("a=Entry[state=APPLIED")&&java.nio.file.Files.readString(log).contains("WARNING multi"));
        pass("missing, BOM, malformed and invalid per-key config; degraded per-target state and warnings");
        var service=java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var grid=service.submit(()->new FastGridState(2,2)).get();grid.addCell(0,0,"old");
            FastGridState.publishReadOnlyAiPhase();
            try{
                ok(service.submit(()->{try{grid.addCell(1,1,"new");return false;}catch(IllegalStateException expected){return grid.query(0,1,0,1).next().equals("old");}}).get());
            }finally{FastGridState.endReadOnlyAiPhase();}
            grid.addCell(1,1,"new");ok(grid.query(1,1,1,1).next().equals("new"));
        }finally{service.shutdownNow();}
        pass("grid created by worker; owner publication blocks foreign writers; releases after barrier");
        System.out.println("ENGINE "+passed+"/"+passed);
    }
}
