package io.combatturbo.agent.ai;

import io.combatturbo.agent.VersionProfile;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** In-memory / test-temp FR-shaped inputs derived from stock class bytes. No game entry point or GL. */
public final class Phase2DFrCompatTests implements Opcodes {
    private static final ClassLoader SYSTEM=ClassLoader.getSystemClassLoader();
    private static final String WING="com/fs/starfarer/combat/ai/M", LIST="Ljava/util/List;",
        BOUNDS="com/fs/starfarer/combat/E/o0OO", CACHE="cachedPolygons", CT="io$ct$tessCache", OBJ="Ljava/lang/Object;";
    private static void ck(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static byte[] raw(String name)throws IOException{
        try(var in=Objects.requireNonNull(SYSTEM.getResourceAsStream(name+".class"),name)){return in.readAllBytes();}
    }
    private static ClassNode tree(byte[] b){var n=new ClassNode();new ClassReader(b).accept(n,0);return n;}
    private static byte[] bytes(ClassNode n){var w=new ClassWriter(0);n.accept(w);return w.toByteArray();}
    private static int rename(ClassNode n,String old,String replacement,String desc){
        int count=0;
        for(var f:n.fields)if(f.name.equals(old)&&f.desc.equals(desc)){f.name=replacement;count++;}
        for(var m:n.methods)for(var op:m.instructions)if(op instanceof FieldInsnNode f
                &&f.owner.equals(n.name)&&f.name.equals(old)&&f.desc.equals(desc))f.name=replacement;
        return count;
    }
    private static void overlays(Path dir)throws Exception{
        Files.createDirectories(dir);var n=tree(raw(WING));ck(rename(n,"new.super","new_super",LIST)==1,"stock M members");
        byte[] b=bytes(n);
        for(String filename:List.of("starfarer_obf.jar","other.jar"))try(var z=new JarOutputStream(Files.newOutputStream(dir.resolve(filename)))){
            z.putNextEntry(new JarEntry(WING+".class"));z.write(b);z.closeEntry();
        }
    }
    private static void weapon(boolean rc10)throws Exception{
        var p=new WeaponTagPatch();var input=tree(raw(WeaponTagPatch.W));
        if(!rc10)ck(rename(input,"void.new","void_new",WeaponTagPatch.ST)==1,"real RC8 tag");
        byte[] saved=bytes(input);var plan=p.inspect(tree(saved));ck(plan.matched(),plan.reason());
        var edited=tree(saved);p.apply(edited,plan);byte[] emitted=bytes(edited);
        ck(p.postVerify(tree(emitted))&&p.postVerify(tree(saved),tree(emitted)),"fresh output postVerify");
        if(!rc10){
            for(boolean both:new boolean[]{false,true}){
                var bad=tree(saved);
                if(both)bad.fields.add(new FieldNode(ACC_PUBLIC,"void.new",WeaponTagPatch.ST,null,null));
                else bad.fields.removeIf(f->f.name.equals("void_new"));
                ck(!p.inspect(bad).matched(),both?"two tag fields":"no tag field");
                var before=bytes(bad);try{p.apply(bad,plan);throw new AssertionError("invalid apply");}
                catch(IllegalStateException expected){ck(Arrays.equals(before,bytes(bad)),"rejected before mutation");}
                ck(!p.postVerify(bad),"invalid tag field accepted at postVerify");
            }
            var switched=tree(emitted);ck(rename(switched,"void_new","void.new",WeaponTagPatch.ST)==1,"switch output spelling");
            ck(p.postVerify(switched)&&!p.postVerify(tree(saved),switched),"one internally consistent output, wrong input name");
        }
        System.out.println("PASS Phase2D weapon "+(rc10?"RC10 original":"RC8 void_new, both/neither rejected and input/output spelling drift rejected")+" inspect/apply/emitted postVerify");
    }
    private static void escort()throws Exception{
        var p=new EscortSnapshotPatch(false);var n=tree(raw(SharedStatePatches.helper(VersionProfile.RC10)));
        String desc="()Lcom/fs/starfarer/combat/E/OoOO;";int renamed=0;
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.owner.equals(EscortSnapshotPatch.ESC)&&x.name.equals("super.super")&&x.desc.equals(desc)){
            x.name="super_super";renamed++;
        }
        ck(renamed==8,"expected 4 repeated calls, got "+renamed);
        byte[] in=bytes(n);var plan=p.inspect(tree(in));ck(plan.matched(),plan.reason());
        for(boolean owner:new boolean[]{false,true}){
            var wrong=tree(in);for(var m:wrong.methods)for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.name.equals("super_super")){
                if(owner)x.owner=EscortSnapshotPatch.SHIP;else x.desc="()Ljava/lang/Object;";
            }ck(!p.inspect(wrong).matched(),"widened owner/descriptor");
        }
        var out=tree(in);p.apply(out,plan);out=tree(bytes(out));ck(p.postVerify(out),"escort postVerify");
        int remaining=0;for(var m:out.methods){var ops=EscortSnapshotPatch.ops(m);for(int i=0;i<ops.size();i++)
            if(ops.get(i) instanceof MethodInsnNode x&&x.name.equals("super_super")){
                ck(x.owner.equals(EscortSnapshotPatch.ESC)&&x.desc.equals(desc)&&ops.get(i+1).getOpcode()==DUP,"snapshot source");
                var slot=(VarInsnNode)ops.get(i+2);ck(slot.getOpcode()==ASTORE&&ops.get(i+5) instanceof VarInsnNode get&&get.getOpcode()==ALOAD&&get.var==slot.var,"same saved receiver result");
                remaining++;
            }}
        ck(remaining==4,"escort remaining");
        System.out.println("PASS Phase2D escort RC10 super_super: 8 reads -> 4 saved values + 4 local reuses; owner/descriptor drift rejected; emitted postVerify");
    }
    private static Class<?> bounds(String desc,int flags,boolean extra,boolean tess)throws Exception{
        var n=tree(raw(BOUNDS));n.fields.add(new FieldNode(flags,CACHE,desc,null,null));
        if(extra)n.fields.add(new FieldNode(ACC_PUBLIC,"unknownSixth",OBJ,null,null));
        if(tess)n.fields.add(new FieldNode(ACC_PUBLIC,CT,OBJ,null,null));
        // Deliberately make this clone share the source FR cache until stockClone detaches it.
        if(flags==ACC_PUBLIC&&OBJ.equals(desc))for(var m:n.methods)if(m.name.equals("clone")&&m.desc.equals("()L"+BOUNDS+";"))
            for(var op:m.instructions.toArray())if(op.getOpcode()==ARETURN){
                var add=new InsnList();add.add(new InsnNode(DUP));add.add(new VarInsnNode(ALOAD,0));
                add.add(new FieldInsnNode(GETFIELD,BOUNDS,CACHE,OBJ));add.add(new FieldInsnNode(PUTFIELD,BOUNDS,CACHE,OBJ));
                m.instructions.insertBefore(op,add);m.maxStack+=2;
            }
        byte[] outer=bytes(n);String binary=BOUNDS.replace('/','.');
        ClassLoader isolated=new ClassLoader(SYSTEM){
            protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
                if(!name.equals(binary)&&!name.startsWith(binary+"$"))return super.loadClass(name,resolve);
                synchronized(getClassLoadingLock(name)){
                    var c=findLoadedClass(name);
                    if(c==null)try{var b=name.equals(binary)?outer:raw(name.replace('.','/'));c=defineClass(name,b,0,b.length);}
                    catch(IOException ex){throw new ClassNotFoundException(name,ex);}
                    if(resolve)resolveClass(c);return c;
                }
            }
        };
        return isolated.loadClass(binary);
    }
    private static Object view(Object s){
        SharedStateRuntime.enterParallelCall();try{return SharedStateRuntime.boundsView(s);}finally{SharedStateRuntime.exitParallelCall();}
    }
    private static void boundsTests()throws Exception{
        var af=SharedStateRuntime.class.getDeclaredField("ACCESS");af.setAccessible(true);var access=(ClassValue<?>)af.get(null);
        for(boolean tess:new boolean[]{false,true}){
            var bt=bounds(OBJ,ACC_PUBLIC,false,tess);ck(access.get(bt)!=null,"FR cache layout");
            var src=bt.getConstructor().newInstance();bt.getMethod("addSegment",float.class,float.class,float.class,float.class).invoke(src,1f,2f,3f,4f);
            var cache=bt.getField(CACHE);var marker=new Object();cache.set(src,marker);
            var ct=tess?bt.getField(CT):null;if(tess)ct.set(src,marker);
            var rawClone=bt.getMethod("clone").invoke(src);ck(cache.get(rawClone)==marker,"shallow copy control");
            SharedStateRuntime.resetBattle();
            try{
                Object callOnly=view(src);ck(callOnly!=src&&cache.get(callOnly)==null&&cache.get(src)==marker,"non-wave clone cache");
                SharedStateRuntime.beginWave();Object dest=view(src);ck(dest!=src&&cache.get(dest)==null&&cache.get(src)==marker,"wave clone cache");
                ck(view(src)==dest,"first wave reuse");cache.set(dest,new Object());if(tess)ct.set(dest,new Object());
                var floats=Arrays.stream(bt.getDeclaredFields()).filter(f->f.getType()==float.class).toList();
                var f=floats.get(0);f.setAccessible(true);f.setFloat(src,1234f);
                var segs=bt.getField("origSegments");var ss=((List<?>)segs.get(src)).get(0);var ds=((List<?>)segs.get(dest)).get(0);
                ck(ss!=ds,"independent segment");var x=ss.getClass().getField("x1");x.setFloat(ss,876f);
                SharedStateRuntime.endWave();SharedStateRuntime.beginWave();
                ck(view(src)==dest&&f.getFloat(dest)==1234f&&x.getFloat(ds)==876f,"sync in place geometry");
                ck(cache.get(dest)==null&&cache.get(src)==marker&&(!tess||(ct.get(dest)==null&&ct.get(src)==marker)),"copy-only invalidation");
            }finally{SharedStateRuntime.endWave();SharedStateRuntime.resetBattle();}
        }
        for(var bt:List.of(bounds(OBJ,ACC_PUBLIC,true,false),bounds("Ljava/lang/String;",ACC_PUBLIC,false,false),
                bounds(OBJ,ACC_PUBLIC|ACC_STATIC,false,false),bounds(OBJ,ACC_PUBLIC|ACC_FINAL,false,false)))
            ck(access.get(bt)==null,"unsupported bounds cache/extra field admitted");
        System.out.println("PASS Phase2D bounds RC8: FR-only 5 fields and CT+FR 6 fields; shallow-clone control, copy-only invalidation, next-wave identity/geometry; extra/wrong/static/final rejected");
    }
    private static final String FR_LOADER="com.genir.renderer.overrides.loading.MultiThreadedJaninoClassLoader";
    private static final String SCRIPT="data.shipsystems.scripts.Phase2DStats";

    // Templates are renamed into a private fixture jar / loader, never into the production artifact.
    public static class LoaderShape extends ClassLoader {
        public LoaderShape(ClassLoader parent){super(parent);}
        public Class<?> define(String name,byte[] bytes){return super.defineClass(name,bytes,0,bytes.length);}
    }
    public static class ScriptShape extends com.fs.starfarer.api.impl.combat.BaseShipSystemScript {
        @Override public void apply(com.fs.starfarer.api.combat.MutableShipStatsAPI stats,String id,State state,float level){
            stats.getMaxSpeed().modifyMult(id,level);
        }
        @Override public void unapply(com.fs.starfarer.api.combat.MutableShipStatsAPI stats,String id){
            stats.getMaxSpeed().unmodify(id);
        }
    }
    private static ClassNode namedShape(Class<?> template,String binary)throws IOException{
        var n=tree(raw(template.getName().replace('.','/')));
        n.name=binary.replace('.','/');n.innerClasses.removeIf(i->i.name.equals(template.getName().replace('.','/')));
        n.nestHostClass=null;return n; // neither template refers to itself, its nest nor the enclosing class
    }
    private static Class<?> defineScript(Class<?> loaderType,byte[] code)throws Exception{
        var loader=(ClassLoader)loaderType.getConstructor(ClassLoader.class).newInstance(SYSTEM);
        var c=(Class<?>)loaderType.getMethod("define",String.class,byte[].class).invoke(loader,SCRIPT,code);
        ck(c.getClassLoader()==loader&&c.getName().equals(SCRIPT),"script definition identity");return c;
    }
    private static void checkFrJanino()throws Exception{
        var trusted=Class.forName(FR_LOADER,false,SYSTEM);
        ck(trusted.getClassLoader()==SYSTEM&&trusted.getSuperclass()==ClassLoader.class
            &&trusted.getMethod("equals",Object.class).getDeclaringClass()==Object.class
            &&trusted.getMethod("hashCode").getDeclaringClass()==Object.class,"system FR-shaped loader");
        var n=namedShape(ScriptShape.class,SCRIPT);byte[] pure=bytes(n);
        var apply=n.methods.stream().filter(m->m.name.equals("apply")).findFirst().orElseThrow();
        var effect=new InsnList();effect.add(new LdcInsnNode("phase2d.never.executed"));effect.add(new LdcInsnNode("true"));
        effect.add(new MethodInsnNode(INVOKESTATIC,"java/lang/System","setProperty",
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",false));effect.add(new InsnNode(POP));
        apply.instructions.insert(effect);byte[] impure=bytes(n);
        // Same script name; full VM define callback and production proof, not just accepts()/a mock.
        ck(PureSystemScriptObserver.isProvenPure(defineScript(trusted,pure)),"FR pure script rejected");
        ck(!PureSystemScriptObserver.isProvenPure(defineScript(trusted,impure)),"FR script with reachable effect admitted");
        var parent=new LoaderShape(SYSTEM);
        var foreign=parent.define(FR_LOADER,raw(FR_LOADER.replace('.','/')));
        ck(foreign.getName().equals(trusted.getName())&&foreign.getClassLoader()==parent&&foreign!=trusted,"foreign namesake identity");
        ck(!PureSystemScriptObserver.isProvenPure(defineScript(foreign,pure)),"pure script from foreign FR namesake admitted");
        System.out.println("PASS Phase2D-2 FR Janino: system pure=true, system impure=false, foreign same-name identical loader/script=false; VM PatchEngine callback");
    }
    private static void runFrJanino(Path dir)throws Exception{
        // This matrix entry normally has no instrumentation. Reuse its existing Phase2A test premain
        // in a synchronous child of the same JRE; the test jar supplies only the loader shape.
        Files.createDirectories(dir);Path jar=dir.resolve("fr-janino-fixture.jar").toAbsolutePath();
        var mf=new Manifest();mf.getMainAttributes().putValue("Manifest-Version","1.0");
        mf.getMainAttributes().putValue("Premain-Class","io.combatturbo.agent.Phase2APremain");
        try(var z=new JarOutputStream(Files.newOutputStream(jar),mf)){
            z.putNextEntry(new JarEntry(FR_LOADER.replace('.','/')+".class"));
            z.write(bytes(namedShape(LoaderShape.class,FR_LOADER)));z.closeEntry();
        }
        Path wave=Path.of(Phase2DFrCompatTests.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path premain=wave.resolveSibling("wave4-ai");
        ck(Files.isRegularFile(premain.resolve("io/combatturbo/agent/Phase2APremain.class")),"existing test premain missing");
        String cp=jar+File.pathSeparator+premain+File.pathSeparator+System.getProperty("java.class.path");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xverify:all",
            "-javaagent:"+jar,"-Dcombatturbo.ai.pureSystemScripts=true","-cp",cp,
            Phase2DFrCompatTests.class.getName(),"--fr-janino-child").inheritIO().start();
        ck(p.waitFor()==0,"FR Janino instrumentation child failed");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--fr-janino-child")){checkFrJanino();return;}
        var profile=VersionProfile.current();ck(profile.name().equals(args[0]),"wrong test profile");
        boolean rc10=profile.isRc10();weapon(rc10);
        if(rc10)escort();else{boundsTests();overlays(Path.of(args[1]));}
        runFrJanino(Path.of(args[1]));
    }
}
