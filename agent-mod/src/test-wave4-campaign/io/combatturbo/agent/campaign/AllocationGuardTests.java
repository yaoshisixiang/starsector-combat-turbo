package io.combatturbo.agent.campaign;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.combat.MutableStatWithTempMods;
import io.combatturbo.agent.CampaignPatchHarness;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class AllocationGuardTests {
    public static final class Pause {
        static boolean paused;
        public static Pause getInstance(){ return instance; }
        private static final Pause instance=new Pause();
        public boolean isPaused(){ return paused; }
    }
    static final class TempProbe extends MutableStatWithTempMods {
        final List<String> removed=new ArrayList<>();
        int calls;
        TempProbe(){super(1);}
        @Override public Map<String,TemporaryStatMod> getMods(){calls++;return super.getMods();}
        @Override public void unmodify(String id){removed.add(id);super.unmodify(id);}
    }
    static final class ProbeList extends ArrayList<EveryFrameScript> {
        int copies;
        @Override public Object[] toArray(){copies++;return super.toArray();}
        @Override public boolean isEmpty(){throw new AssertionError("custom isEmpty");}
    }
    record Fixture(MethodHandle tick,java.lang.reflect.Field scripts,Object target) {
        void set(List<EveryFrameScript> list)throws Exception{scripts.set(target,list);}
        void run()throws Throwable{tick.invokeExact(.5f);}
    }
    static Fixture fixture(byte[] bytes)throws Exception{
        String target=EntityScriptsEmptyGuardPatch.TARGET;
        String name="io/combatturbo/agent/campaign/EntitySnapshotFixture";
        var out=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
        out.visit(V17,ACC_PUBLIC,name,null,"java/lang/Object",null);
        out.visitField(ACC_PUBLIC,"scripts","Ljava/util/List;",null,null).visitEnd();
        var ctor=out.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        ctor.visitCode();ctor.visitVarInsn(ALOAD,0);ctor.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        ctor.visitInsn(RETURN);ctor.visitMaxs(0,0);ctor.visitEnd();
        new ClassReader(bytes).accept(new ClassVisitor(ASM9){
            @Override public MethodVisitor visitMethod(int access,String method,String desc,String sig,String[] exceptions){
                if(!method.equals("runScripts")||!desc.equals("(F)V"))return null;
                var map=new SimpleRemapper(Map.of(target,name,"com/fs/starfarer/campaign/CampaignEngine",Type.getInternalName(Pause.class)));
                return new MethodRemapper(out.visitMethod(ACC_PUBLIC,method,desc,null,null),map);
            }
        },ClassReader.SKIP_FRAMES|ClassReader.SKIP_DEBUG);
        out.visitEnd();byte[] generated=out.toByteArray();
        var c=new ClassLoader(AllocationGuardTests.class.getClassLoader()){
            Class<?> make(){return defineClass(name.replace('/','.'),generated,0,generated.length);}
        }.make();
        var instance=c.getConstructor().newInstance();
        return new Fixture(MethodHandles.publicLookup().unreflect(c.getMethod("runScripts",float.class)).bindTo(instance),c.getField("scripts"),instance);
    }
    static List<String> trace(Fixture f,boolean paused)throws Throwable{
        Pause.paused=paused;
        var events=new ArrayList<String>();var scripts=new ArrayList<EveryFrameScript>();f.set(scripts);
        class Script implements EveryFrameScript {
            final String name;final boolean pause;boolean done;Runnable action=()->{};
            Script(String n,boolean p,boolean d){name=n;pause=p;done=d;}
            public boolean isDone(){events.add(name+".done");return done;}
            public boolean runWhilePaused(){events.add(name+".pause");return pause;}
            public void advance(float dt){events.add(name+"."+dt);action.run();}
            public String toString(){return name;}
        }
        var a=new Script("a",true,false);var b=new Script("b",false,false);var c=new Script("c",true,true);
        var d=new Script("d",true,false);
        a.action=()->{scripts.remove(b);scripts.add(d);a.done=true;};
        scripts.addAll(List.of(a,b,c));
        f.run();events.add(scripts.toString());f.run();events.add(scripts.toString());
        return events;
    }
    static long allocation(MethodHandle h)throws Throwable{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported())throw new AssertionError("allocation counter unavailable");
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().getId();
        for(int i=0;i<100_000;i++)h.invokeExact(.5f);
        long best=Long.MAX_VALUE;
        for(int trial=0;trial<5;trial++){
            long before=bean.getThreadAllocatedBytes(thread);
            for(int i=0;i<100_000;i++)h.invokeExact(.5f);
            best=Math.min(best,bean.getThreadAllocatedBytes(thread)-before);
        }
        return best;
    }
    public static void run(Path core,Map<String,byte[]> patched)throws Exception{
        try{
            String target=EntityScriptsEmptyGuardPatch.TARGET;
            byte[] raw=MarketTests.bytes(core.resolve("starfarer_obf.jar"),target);
            byte[] transformed=Objects.requireNonNull(patched.get(target),"entity guard missing");
            var patch=new EntityScriptsEmptyGuardPatch();
            var engine=CampaignPatchHarness.engine(List.of(patch),true);
            if(engine.transform(new ClassLoader(){},target,null,null,raw)!=null)throw new AssertionError("wrong loader");
            var node=new ClassNode();new ClassReader(raw).accept(node,0);
            var method=node.methods.stream().filter(m->m.name.equals("runScripts")).findFirst().orElseThrow();
            method.instructions.insert(new InsnNode(NOP));
            if(patch.inspect(node).matched())throw new AssertionError("drift admitted");
            var vanilla=fixture(raw);var fast=fixture(transformed);
            for(boolean paused:new boolean[]{false,true}){
                var a=trace(vanilla,paused);var b=trace(fast,paused);
                if(!a.equals(b)||!a.contains("[d]")||a.contains("b.0.5")==paused||!a.contains("d.0.5"))
                    throw new AssertionError("script trace paused="+paused+" "+a+" vs "+b);
            }
            for(var f:List.of(vanilla,fast)){
                var list=new ProbeList();f.set(list);f.run();
                if(list.copies!=1)throw new AssertionError("custom snapshot was skipped");
                f.set(null);try{f.run();throw new AssertionError("missed vanilla NPE");}catch(NullPointerException expected){}
                f.set(new ArrayList<>());
            }
            long stock=allocation(vanilla.tick()),guarded=allocation(fast.tick());
            if(guarded!=0)throw new AssertionError("guard allocated "+guarded);
            var temp=new MutableStatWithTempMods(1);
            var advance=MethodHandles.publicLookup().unreflect(MutableStatWithTempMods.class.getMethod("advance",float.class));
            long tempEmpty=allocation(advance.bindTo(temp));
            if(tempEmpty!=0)throw new AssertionError("vanilla empty temp mods allocated "+tempEmpty);
            var mapField=MutableStatWithTempMods.class.getDeclaredField("tempMods");mapField.setAccessible(true);
            var probe=new TempProbe();
            probe.advance(1);
            if(probe.calls!=1)throw new AssertionError("virtual isEmpty getter count");
            mapField.set(probe,null);probe.advance(1);
            if(probe.calls!=1||mapField.get(probe)!=null)throw new AssertionError("vanilla null semantics");
            probe.addTemporaryModFlat(.25f,"a",1);
            probe.addTemporaryModFlat(2f,"b",1);
            probe.addTemporaryModFlat(.25f,"c",1);
            int before=probe.calls;probe.advance(1);
            if(probe.calls!=before+2||!probe.removed.equals(List.of("a","c"))||!probe.hasMod("b"))
                throw new AssertionError("vanilla removal order/getters");
            System.out.println("PASS allocation guards (100000 calls, min of 5 after warmup): entity stock "+stock+" B; guarded "+guarded+" B; vanilla empty tempmods "+tempEmpty+" B; custom list/null, paused/done/reentrant script trace, tempmods getter/expiration order and drift check");
        }catch(Throwable t){throw new AssertionError("allocation guards",t);}
    }
    public static void main(String[] args)throws Exception{
        Path core=Path.of(args[0]);String t=EntityScriptsEmptyGuardPatch.TARGET;
        var e=CampaignPatchHarness.engine(List.of(new EntityScriptsEmptyGuardPatch()),true);
        var sys=ClassLoader.getSystemClassLoader();
        byte[] edited=e.transform(sys,t,null,null,MarketTests.bytes(core.resolve("starfarer_obf.jar"),t));
        if(edited==null||e.transform(sys,t,null,null,edited)!=null)
            throw new AssertionError("real RC8 3-level verifier/ownership idempotence");
        run(core,Map.of(t,edited));
    }
}
