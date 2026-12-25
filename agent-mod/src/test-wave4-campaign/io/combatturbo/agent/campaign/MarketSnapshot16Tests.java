package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import java.lang.invoke.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.commons.*;
import static org.objectweb.asm.Opcodes.*;

/** Execute the two real Market.advance loops independently of the game/GL. Retain branches,
 * casts, getter, callbacks, iterator operations, and +/- bytecode exactly inside the slices. */
public final class MarketSnapshot16Tests {
    static final String M=MarketFastpathPatch.M, ECON="com/fs/starfarer/api/campaign/econ/";
    public interface Tick { void advance(float dt); }
    public interface Condition { Tick getPlugin(); }
    public static class Stub {
        public List<?> conditions,industries; public int gets;
        public List<?> getConditions(){gets++;return conditions;}
    }
    static final class Fixture {
        final Stub instance; final MethodHandle tick;
        Fixture(byte[] bytes)throws Throwable{
            var m=MemoryEmptyGuardPatch.method(read(bytes),"advance","(F)V");
            var code=m.instructions.toArray();int from=-1,cut=-1,resume=-1;
            for(int i=0;i<code.length;i++){
                var n=code[i];
                if(n instanceof MethodInsnNode a&&a.name.equals("updatePrices"))from=i+1;
                if(n instanceof FieldInsnNode f&&f.name.equals("submarkets"))cut=m.instructions.indexOf(MarketFastpathPatch.prev(n));
                if(n instanceof MethodInsnNode a&&a.name.equals("reapplyEventMod")){
                    var end=n;while(end.getOpcode()!=IFNE)end=end.getNext();resume=m.instructions.indexOf(end)+1;
                }
            }
            check(from>=0&&cut>from&&resume>cut,"RC8 slice boundaries");
            for(int i=0;i<code.length;i++)if(code[i].getOpcode()>=0&&(i<from||i>=cut&&i<resume))m.instructions.remove(code[i]);
            String name="io/combatturbo/agent/campaign/BoundMarketLoops",sup=Type.getInternalName(Stub.class);
            var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
            w.visit(V17,ACC_PUBLIC,name,null,sup,null);
            var ctor=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
            ctor.visitCode();ctor.visitVarInsn(ALOAD,0);ctor.visitMethodInsn(INVOKESPECIAL,sup,"<init>","()V",false);
            ctor.visitInsn(RETURN);ctor.visitMaxs(0,0);ctor.visitEnd();
            var map=new SimpleRemapper(Map.of(M,name,ECON+"Industry",Type.getInternalName(Tick.class),ECON+"MarketConditionPlugin",Type.getInternalName(Tick.class),ECON+"MarketConditionAPI",Type.getInternalName(Condition.class)));
            m.accept(new MethodRemapper(w.visitMethod(ACC_PUBLIC,"advance","(F)V",null,null),map));w.visitEnd();byte[] generated=w.toByteArray();
            var c=new ClassLoader(Stub.class.getClassLoader()){Class<?> make(){return defineClass(null,generated,0,generated.length);}}.make();
            instance=(Stub)c.getConstructor().newInstance();tick=MethodHandles.publicLookup().unreflect(c.getMethod("advance",float.class)).bindTo(instance);
        }
        void run()throws Throwable{tick.invokeExact(.5f);}
    }
    static ClassNode read(byte[] b){var c=new ClassNode();new ClassReader(b).accept(c,ClassReader.SKIP_FRAMES|ClassReader.SKIP_DEBUG);return c;}
    static byte[] emit(ClassNode c){var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);c.accept(w);return w.toByteArray();}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static byte[] transform(byte[] b)throws Exception{
        var e=CampaignPatchHarness.engine(List.of(new MarketFastpathPatch()),true);
        byte[] out=e.transform(ClassLoader.getSystemClassLoader(),M,null,null,b);
        check(out!=null,"real Market transform "+TurboRuntime.entry("campaign-market-fastpath"));
        check(e.transform(ClassLoader.getSystemClassLoader(),M,null,null,out)==null,"ownership replay");return out;
    }
    static class Probe<T> extends ArrayList<T>{
        int copied;public boolean isEmpty(){throw new AssertionError("custom isEmpty");}
        public Object[] toArray(){copied++;return super.toArray();}
    }
    static List<String> trace(Fixture f,boolean custom)throws Throwable{
        List<String> log=new ArrayList<>();ArrayList<Condition> conditions=custom?new Probe<>():new ArrayList<>();
        ArrayList<Tick> industries=custom?new Probe<>():new ArrayList<>();var s=f.instance;s.conditions=conditions;s.industries=industries;s.gets=0;
        Tick next=d->log.add("next:"+d);Tick extra=d->log.add("new industry");
        conditions.add(()->{log.add("cond1");return d->{log.add("mutate:"+d);conditions.clear();industries.add(extra);};});
        conditions.add(()->{log.add("cond2");return next;});industries.add(d->{log.add("industry1");industries.clear();});
        f.run();check(s.gets==1,"one getConditions call");check(log.equals(List.of("cond1","mutate:0.5","cond2","next:0.5","industry1","new industry")),"reentrant snapshot trace "+log);
        if(custom)check(((Probe<?>)conditions).copied==1&&((Probe<?>)industries).copied==1,"custom copy once per site");
        f.run();if(custom)check(((Probe<?>)conditions).copied==2&&((Probe<?>)industries).copied==2,"empty subclass calls toArray");
        return log;
    }
    static void exceptional(Fixture f)throws Throwable{
        var s=f.instance;
        for(boolean first:new boolean[]{false,true}){
            s.conditions=first?null:new ArrayList<>();s.industries=first?new ArrayList<>():null;
            try{f.run();throw new AssertionError("missed vanilla NPE");}catch(NullPointerException expected){}
        }
        var boom=new ConcurrentModificationException("user callback");
        s.conditions=new ArrayList<>(List.of((Condition)()->d->{throw boom;}));s.industries=new ArrayList<>();
        try{f.run();throw new AssertionError("exception swallowed");}catch(ConcurrentModificationException actual){check(actual==boom,"exception identity");}
        s.conditions=new ArrayList<>(){public Object[] toArray(){throw boom;}};try{f.run();throw new AssertionError("custom copy swallowed");}
        catch(ConcurrentModificationException actual){check(actual==boom,"copy exception identity");}
    }
    public static void run(Path core)throws Throwable{
        byte[] raw=MarketTests.bytes(core.resolve("starfarer_obf.jar"),M);byte[] patched=transform(raw);
        var drift=read(raw);var m=MemoryEmptyGuardPatch.method(drift,"advance","(F)V");
        for(var x:m.instructions)if(x instanceof MethodInsnNode a&&a.name.equals("getPlugin")&&a.owner.equals(ECON+"MarketConditionAPI"))a.name="unknownPlugin";
        check(!new MarketFastpathPatch().inspect(drift).matched(),"callback drift declined");
        var stock=new Fixture(raw);var fix=new Fixture(patched);
        for(boolean custom:new boolean[]{false,true})check(trace(stock,custom).equals(trace(fix,custom)),"trace parity");
        var v=stock.instance;var w=fix.instance;
        Tick noOp=d->{};Condition cond=()->noOp;
        for(int n:new int[]{0,1,7}){
            var cs=new ArrayList<>(Collections.nCopies(n,cond));var is=new ArrayList<>(Collections.nCopies(n,noOp));
            v.conditions=w.conditions=cs;v.industries=w.industries=is;
            long a=AllocationGuardTests.allocation(stock.tick),b=AllocationGuardTests.allocation(fix.tick);
            check(n!=0||b==0,"empty "+b);check(b<=a,"nonempty allocation increased "+a+" -> "+b);
            System.out.printf("PASS Market exact vanilla snapshot loops n=%d/side: stock %.2f vs fixed %.2f B/tick (100000 calls, best of 5)%n",n,a/100000d,b/100000d);
        }
        exceptional(stock);exceptional(fix);
        // CampaignBenchAgent.patchTimer places precisely these entry and exit hooks.
        var timer=read(raw);var tm=MemoryEmptyGuardPatch.method(timer,"advance","(F)V");String hook="bench/campaign/CampaignHooks";
        tm.instructions.insert(new MethodInsnNode(INVOKESTATIC,hook,"onMarketEnter","()V",false));
        for(var n:tm.instructions.toArray())if(n.getOpcode()==RETURN)tm.instructions.insertBefore(n,new MethodInsnNode(INVOKESTATIC,hook,"onMarketExit","()V",false));
        verifyTimer(emit(timer));
        System.out.println("PASS Market timing probes retained, drift/wrong callbacks declined, getter/subclass/null/reentrant/throwing callbacks preserved");
    }
    static void verifyTimer(byte[] instrumented)throws Exception{
        var m=MemoryEmptyGuardPatch.method(read(transform(instrumented)),"advance","(F)V");String hook="bench/campaign/CampaignHooks";
        check(StructuralMatcher.calls(m,INVOKESTATIC,hook,"onMarketEnter","()V")==1&&StructuralMatcher.calls(m,INVOKESTATIC,hook,"onMarketExit","()V")==1,"timer lost");
    }
    // Optional historical A/B fixture: load the Task 15 staged production jar child-first,
    // without invoking premain or initializing the game. Use its real transformer and verifier.
    static byte[] historical(Path jar,byte[] raw)throws Exception{
        try(var l=new java.net.URLClassLoader(new java.net.URL[]{jar.toUri().toURL()},MarketSnapshot16Tests.class.getClassLoader()){
            protected Class<?> loadClass(String n,boolean resolve)throws ClassNotFoundException{
                if(!n.startsWith("io.combatturbo."))return super.loadClass(n,resolve);
                synchronized(getClassLoadingLock(n)){var v=findLoadedClass(n);if(v==null)v=findClass(n);if(resolve)resolveClass(v);return v;}
            }
        }){
            String p="io.combatturbo.agent.";var cc=l.loadClass(p+"Config");var ctor=cc.getDeclaredConstructor(Properties.class);ctor.setAccessible(true);
            var props=new Properties();props.setProperty("patch.campaign-market-fastpath","true");props.setProperty("verify.bytecode","true");var conf=ctor.newInstance(props);
            var ep=l.loadClass(p+"PatchEngine").getDeclaredConstructor(cc,List.class);ep.setAccessible(true);
            var patch=l.loadClass(p+"campaign.MarketFastpathPatch").getConstructor().newInstance();
            var engine=(java.lang.instrument.ClassFileTransformer)ep.newInstance(conf,List.of(patch));
            var b=engine.transform(ClassLoader.getSystemClassLoader(),M,null,null,raw);
            check(b!=null&&StructuralMatcher.calls(MemoryEmptyGuardPatch.method(read(b),"advance","(F)V"),INVOKESTATIC,MarketFastpathPatch.H,"iterator","(Ljava/util/List;)Ljava/util/Iterator;")==2,"not v080 iterator helper");
            return b;
        }
    }
    static void historicalBench(Path core,Path jar)throws Throwable{
        var raw=MarketTests.bytes(core.resolve("starfarer_obf.jar"),M);
        Fixture[] fixtures={new Fixture(raw),new Fixture(historical(jar,raw)),new Fixture(transform(raw))};
        Tick t=dt->{};Condition c=()->t;
        for(int n:new int[]{0,1,7}){
            var cs=new ArrayList<>(Collections.nCopies(n,c));var is=new ArrayList<>(Collections.nCopies(n,t));
            long[] v=new long[3];for(int i=0;i<3;i++){var f=fixtures[i];f.instance.conditions=cs;f.instance.industries=is;v[i]=AllocationGuardTests.allocation(f.tick);}
            System.out.printf("HISTORICAL same RC8 loops n=%d/side: stock %.2f, staged v080 %.2f, fixed %.2f B/tick%n",n,v[0]/100000d,v[1]/100000d,v[2]/100000d);
        }
    }
    public static void main(String[] args)throws Throwable{
        Path core=Path.of(args[0]);run(core);if(args.length>2)historicalBench(core,Path.of(args[2]));
        if(args.length>1){try(var l=new java.net.URLClassLoader(new java.net.URL[]{Path.of(args[1]).toUri().toURL()},MarketSnapshot16Tests.class.getClassLoader())){
            var c=Class.forName("bench.campaign.CampaignBenchAgent$CampaignTransformer",false,l);var m=c.getDeclaredMethod("patchTimer",byte[].class,String.class);m.setAccessible(true);
            var raw=MarketTests.bytes(core.resolve("starfarer_obf.jar"),M);verifyTimer((byte[])m.invoke(null,raw,"Market"));System.out.println("PASS actual CampaignBenchAgent.patchTimer -> real Market replay");
        }}
    }
}
