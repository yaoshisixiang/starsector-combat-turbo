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
    static void ok(boolean x,String message){if(!x)throw new AssertionError(message+"\n"+TurboRuntime.snapshot());}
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
        v094Tests();
        v095Tests();
        PatchCommitTests.run();
        System.out.println("ENGINE "+passed+"/"+passed);
    }
    static void v094Tests()throws Exception{
        // 1. Pure-Java Hierarchy.parseHeader ignores future major versions (70 = Java 26, 75 = Java 31) and handles all CP tags.
        ClassWriter cw=new ClassWriter(0);
        cw.visit(Opcodes.V17,ACC_PUBLIC|ACC_SUPER,"fixture/FutureChild",null,"java/util/AbstractList",new String[]{"java/io/Serializable","java/lang/Cloneable"});
        cw.visitField(ACC_PRIVATE|ACC_STATIC|ACC_FINAL,"LVAL","J",null,42L).visitEnd();
        cw.visitField(ACC_PRIVATE|ACC_STATIC|ACC_FINAL,"DVAL","D",null,3.5d).visitEnd();
        byte[] baseBytes=cw.toByteArray();
        for(int major:List.of(70,75)){
            byte[] future=baseBytes.clone();
            future[6]=(byte)(major>>>8);future[7]=(byte)(major&0xff);
            var info=Hierarchy.parseHeader(future,"fixture/FutureChild");
            ok("java/util/AbstractList".equals(info.parent())&&info.interfaces().equals(List.of("java/io/Serializable","java/lang/Cloneable"))&&!info.itf());
        }
        // Verify ASM 9.9.1 ClassReader parses Java 26 (major 70) without Unsupported class file major version 70.
        byte[] j26=baseBytes.clone();j26[6]=0;j26[7]=70;
        var parsed=new ClassNode();new ClassReader(j26).accept(parsed,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        ok("fixture/FutureChild".equals(parsed.name));
        // 2. Verify Hierarchy handles major-70 class loaded from a custom ClassLoader in common()/assign().
        class FutureLoader extends ClassLoader{
            FutureLoader(){super(SYS);}
            @Override public java.io.InputStream getResourceAsStream(String name){
                if("fixture/FutureChild.class".equals(name))return new java.io.ByteArrayInputStream(j26);
                return SYS.getResourceAsStream(name);
            }
        }
        var fh=new Hierarchy(new FutureLoader(),BytecodeChecks.read(fixture("h",false,false)));
        ok(fh.assign("java/util/List","fixture/FutureChild")&&fh.common("fixture/FutureChild","java/util/ArrayList").equals("java/util/AbstractList"));
        pass("v0.9.4 pure-Java Hierarchy.parseHeader (major 70/75) and ASM 9.9.1 major-70 ClassReader");

        // 3. Exact dotted-name detection: declared dotted field, declared dotted method, NameAndType ref, and clean class.
        ClassWriter df=new ClassWriter(0);df.visit(V17,ACC_PUBLIC|ACC_SUPER,"com/fs/fake/DottedField",null,"java/lang/Object",null);
        df.visitField(ACC_PRIVATE,"String.super","F",null,null).visitEnd();df.visitEnd();
        ClassWriter dm=new ClassWriter(0);dm.visit(V17,ACC_PUBLIC|ACC_SUPER,"com/fs/fake/DottedMethod",null,"java/lang/Object",null);
        MethodVisitor dmm=dm.visitMethod(ACC_PRIVATE,"return.super","()V",null,null);dmm.visitCode();dmm.visitInsn(RETURN);dmm.visitMaxs(0,0);dmm.visitEnd();dm.visitEnd();
        ClassWriter dr=new ClassWriter(0);dr.visit(V17,ACC_PUBLIC|ACC_SUPER,"com/fs/fake/DottedRef",null,"java/lang/Object",null);
        MethodVisitor drm=dr.visitMethod(ACC_PUBLIC,"go","(Lcom/fs/fake/DottedField;)F",null,null);drm.visitCode();drm.visitVarInsn(ALOAD,1);drm.visitFieldInsn(GETFIELD,"com/fs/fake/DottedField","String.super","F");drm.visitInsn(FRETURN);drm.visitMaxs(1,2);drm.visitEnd();dr.visitEnd();
        ClassWriter cl=new ClassWriter(0);cl.visit(V17,ACC_PUBLIC|ACC_SUPER,"com/fs/fake/CleanCore",null,"java/lang/Object",null);
        cl.visitField(ACC_PRIVATE,"ok","I",null,null).visitEnd();
        MethodVisitor clm=cl.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);clm.visitCode();clm.visitVarInsn(ALOAD,0);clm.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);clm.visitInsn(RETURN);clm.visitMaxs(1,1);clm.visitEnd();cl.visitEnd();
        ok(BytecodeChecks.hasDottedMemberName(df.toByteArray()));
        ok(BytecodeChecks.hasDottedMemberName(dm.toByteArray()));
        ok(BytecodeChecks.hasDottedMemberName(dr.toByteArray()));
        ok(!BytecodeChecks.hasDottedMemberName(cl.toByteArray()));
        pass("v0.9.4 BytecodeChecks.hasDottedMemberName (field/method/NameAndType/clean)");

        // 4. PatchEngine strictCflhDottedNames skips dotted com/fs/* classes while still patching clean com/fs/* classes.
        CombatPatch anyFs=new CombatPatch(){
            public String id(){return "strict-cflh-test";} public String description(){return "test";} public boolean defaultEnabled(){return true;}
            public boolean targetCandidateFilter(String n){return n.startsWith("com/fs/fake/");}
            public MatchPlan inspect(ClassNode n){return MatchPlan.hit("probe","()V");}
            public void apply(ClassNode n,MatchPlan p){}
            public boolean postVerify(ClassNode n){return true;}
        };
        Properties sp=new Properties();sp.setProperty("patch.strict-cflh-test","true");
        PatchEngine strict=new PatchEngine(new Config(sp),List.of(anyFs),true);
        ok(strict.transform(SYS,"com/fs/fake/DottedField",null,null,df.toByteArray())==null);
        ok(TurboRuntime.entry("strict-cflh-test").state()==SKIPPED_STRUCTURAL);
        ok(TurboRuntime.entry("strict-cflh-test").reason().contains("strict ClassFileLoadHook"));
        ok(strict.transform(SYS,"com/fs/fake/CleanCore",null,null,cl.toByteArray())!=null);
        ok(TurboRuntime.snapshot().contains("com/fs/fake/CleanCore=Entry[state=APPLIED"));
        pass("v0.9.4 PatchEngine strictCflhDottedNames skips dotted com/fs/* and patches clean com/fs/*");
    }
    // v0.9.5 strict CFLH exit recheck: fast precheck sees no dotted member on the clean input, the full visitor sees the
    // dotted name introduced by the trial (bootstrap-handle name, field, method, invokedynamic name, annotation element,
    // none of which CheckClassAdapter rejects on its own).
    static CombatPatch classTrial(String id, Consumer<ClassNode> edit) {
        return new CombatPatch(){
            public String id(){return id;} public String description(){return "fixture introducing a dotted constant-pool/declared member name";} public boolean defaultEnabled(){return true;}
            public boolean targetCandidateFilter(String n){return NAME.equals(n);}
            public MatchPlan inspect(ClassNode n){n.fields.clear();return MatchPlan.hit("tick","(I)I");}
            public void apply(ClassNode n,MatchPlan plan){edit.accept(n);}
            public boolean postVerify(ClassNode n){return true;}
        };
    }
    static void strictDottedTrial(String id, Consumer<ClassNode> edit) throws Exception {
        byte[] clean=fixture("stable",false,false);
        ok(!BytecodeChecks.hasDottedMemberName(clean)&&BytecodeChecks.dottedNames(clean).isEmpty(),id+": fixture is not clean");
        CombatPatch p=classTrial(id,edit);
        PatchEngine strict=new PatchEngine(new Config(new Properties()),List.of(p),true);
        byte[] refused=strict.transform(SYS,NAME,null,null,clean);
        ok(refused==null,id+": strict CFLH engine returned a trial with a post-transform dotted name");
        ok(TurboRuntime.entry(id).state()==SKIPPED_STRUCTURAL,id+": strict state "+TurboRuntime.entry(id).state());
        ok(TurboRuntime.entry(id).reason()!=null&&!TurboRuntime.entry(id).reason().isEmpty(),id+": strict reason empty");
        ok(execute(clean,"stable")==9,id+": clean input was altered");
        pass("v0.9.5 strict CFLH exit recheck: "+id+" trial refused (SKIPPED_STRUCTURAL, reason includes "+TurboRuntime.entry(id).reason()+"), original class still executable");
    }
    static void v095Tests() throws Exception {
        byte[] clean=fixture("stable",false,false);
        ok(!BytecodeChecks.hasDottedMemberName(clean),"v0.9.5 fixture: fast dotted precheck should be false on clean input");
        ok(BytecodeChecks.dottedNames(clean).isEmpty(),"v0.9.5 fixture: clean input has dotted names "+BytecodeChecks.dottedNames(clean));
        var bsm=new Handle(H_INVOKESTATIC,"java/lang/invoke/LambdaMetafactory","bootstrap.dotted","(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",false);
        String pid="cflh-post-dotted";
        CombatPatch dotted=new CombatPatch(){
            public String id(){return pid;} public String description(){return "fixture introducing a dotted constant-pool member name";} public boolean defaultEnabled(){return true;}
            public boolean targetCandidateFilter(String n){return NAME.equals(n);}
            public MatchPlan inspect(ClassNode n){n.fields.clear();return MatchPlan.hit("tick","(I)I");}
            public void apply(ClassNode n,MatchPlan plan){
                MethodNode m=n.methods.stream().filter(x->x.name.equals(plan.method())).findFirst().orElseThrow();
                InsnList list=new InsnList();
                list.add(new InvokeDynamicInsnNode("run","()Ljava/lang/Runnable;",bsm));
                list.add(new InsnNode(POP));
                m.instructions.insert(list);
            }
            public boolean postVerify(ClassNode n){return n.fields.size()==1;}
        };
        PatchEngine strict=new PatchEngine(new Config(new Properties()),List.of(dotted),true);
        byte[] refused=strict.transform(SYS,NAME,null,null,clean);
        ok(refused==null,"v0.9.5 strict CFLH engine returned a trial with a post-transform dotted member name");
        ok(TurboRuntime.entry(pid).state()==SKIPPED_STRUCTURAL,"v0.9.5 strict state "+TurboRuntime.entry(pid).state());
        ok(TurboRuntime.entry(pid).reason().contains("post-transform dotted member name"),"v0.9.5 strict reason "+TurboRuntime.entry(pid).reason());
        ok(execute(clean,"stable")==9,"v0.9.5 clean input was altered");
        pass("v0.9.5 strict CFLH exit recheck: fast precheck=false, full visitor finds post-transform dotted member name, trial refused");
        PatchEngine loose=new PatchEngine(new Config(new Properties()),List.of(dotted),false);
        byte[] applied=loose.transform(SYS,NAME,null,null,clean);
        ok(applied!=null,"v0.9.5 strict=false no longer applies (behavior changed)");
        ok(TurboRuntime.entry(pid).state()==APPLIED,"v0.9.5 strict=false state "+TurboRuntime.entry(pid).state());
        ok(BytecodeChecks.dottedNames(applied).contains("bootstrap.dotted"),"v0.9.5 strict=false trial lost the dotted name");
        pass("v0.9.5 strict=false CFLH gate keeps pre-existing behavior: trial applied and returned");

        // Field: a dotted declared field name introduced only by the trial.
        strictDottedTrial("cflh-post-field", n -> n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC,"dotted.field","I",null,null)));
        // Method: a dotted declared method name (with valid code) introduced only by the trial.
        strictDottedTrial("cflh-post-method", n -> {
            MethodNode m=new MethodNode(ACC_PUBLIC|ACC_STATIC,"dotted.method","()V",null,null);
            m.instructions.add(new InsnNode(RETURN));
            n.methods.add(m);
        });
        // invokedynamic name: a clean bootstrap handle, only the dynamic call-site name is dotted.
        Handle cleanBsm=new Handle(H_INVOKESTATIC,"java/lang/invoke/LambdaMetafactory","metafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",false);
        strictDottedTrial("cflh-post-indy-name", n -> {
            MethodNode m=n.methods.stream().filter(x->x.name.equals("tick")).findFirst().orElseThrow();
            InsnList list=new InsnList();
            list.add(new InvokeDynamicInsnNode("dotted.run","()Ljava/lang/Runnable;",cleanBsm));
            list.add(new InsnNode(POP));
            m.instructions.insertBefore(m.instructions.getLast(),list);
        });
        // Clean counter-example: a trial with an ordinary added field still applies under strict CFLH and executes.
        {
            byte[] cleanIn=fixture("stable",false,false);
            CombatPatch cleanPatch=classTrial("cflh-clean-trial", n -> n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC,"extra","I",null,null)));
            PatchEngine cleanStrict=new PatchEngine(new Config(new Properties()),List.of(cleanPatch),true);
            byte[] cleanOut=cleanStrict.transform(SYS,NAME,null,null,cleanIn);
            ok(cleanOut!=null&&TurboRuntime.entry("cflh-clean-trial").state()==APPLIED,
                "clean trial under strict CFLH was refused: "+TurboRuntime.entry("cflh-clean-trial"));
            ok(BytecodeChecks.dottedNames(cleanOut).isEmpty(),"clean trial introduced dotted names "+BytecodeChecks.dottedNames(cleanOut));
            ok(execute(cleanOut,"stable")==9,"clean trial changed result");
            pass("v0.9.5 strict CFLH clean counter-example: ordinary added field trial applies (APPLIED) and executes, no dotted names");
        }
        // Annotation element: a dotted annotation element name on a class annotation.
        strictDottedTrial("cflh-post-annotation-element", n -> {
            AnnotationNode ann=new AnnotationNode("Lfixture/Marker;");
            ann.values=new ArrayList<Object>();
            ann.values.add("dotted.element");
            ann.values.add(1);
            if(n.visibleAnnotations==null)n.visibleAnnotations=new ArrayList<>();
            n.visibleAnnotations.add(ann);
        });
    }
}
