package fixture;
import io.combatturbo.agent.TurboRuntime;
import io.combatturbo.shaded.org.objectweb.asm.*;
import io.combatturbo.shaded.org.objectweb.asm.tree.*;
import java.lang.instrument.*;
import java.security.ProtectionDomain;

/** Separate test-only agent, registered after the released agent. Does not launch the game. */
public final class CoexistProbe implements ClassFileTransformer {
    static Instrumentation inst; static byte[] owned; static int calls,patchlibCalls;
    public static void premain(String args,Instrumentation i){inst=i;i.addTransformer(new CoexistProbe(),true);i.addTransformer(new PatchLibLike(),true);}
    @Override public byte[] transform(ClassLoader l,String name,Class<?> re,ProtectionDomain pd,byte[] in){
        if(!"fixture/CombatLoop".equals(name))return null;
        try{ClassNode n=new ClassNode();new ClassReader(in).accept(n,0);
        int hooks=0;for(MethodNode m:n.methods)for(var op:m.instructions){
            if(op instanceof MethodInsnNode x&&x.owner.equals("io/combatturbo/agent/TurboRuntime")&&x.name.equals("sample"))hooks++;
            if(m.name.equals("caption")&&op instanceof LdcInsnNode c)c.cst="peer-agent";
        }
        if(hooks!=1||n.invisibleAnnotations==null||n.invisibleAnnotations.stream().noneMatch(a->a.desc.equals("Lio/combatturbo/agent/Ownership;")))throw new IllegalStateException("unexpected hook count="+hooks);
        owned=in.clone();calls++;ClassWriter w=new ClassWriter(0);n.accept(w);return w.toByteArray();}catch(Throwable t){t.printStackTrace();return null;}
    }
    /** Independent retransform-capable agent stage editing the same method after the first peer. */
    static final class PatchLibLike implements ClassFileTransformer {
        public byte[] transform(ClassLoader l,String name,Class<?> re,ProtectionDomain pd,byte[] raw){
            if(!"fixture/CombatLoop".equals(name))return null;
            ClassNode n=new ClassNode();new ClassReader(raw).accept(n,0);int edited=0;
            for(MethodNode m:n.methods)if(m.name.equals("caption"))for(var op:m.instructions.toArray()){
                if(op instanceof LdcInsnNode c && "peer-agent".equals(c.cst)){c.cst="peer-agent+patchlib";edited++;}
                if(op instanceof LdcInsnNode c && "peer-agent+patchlib+patchlib".equals(c.cst))throw new AssertionError("duplicate peer hook");
            }
            if(edited!=1)return null;
            patchlibCalls++;ClassWriter w=new ClassWriter(0);n.accept(w);return w.toByteArray();
        }
    }
    public static void main(String... args)throws Exception{Exercise.run();}
    static final class Exercise {
    static void verify(CombatLoop loop,int expected){
        long n=TurboRuntime.samples();
        if(calls!=expected||patchlibCalls!=expected||loop.tick(-6)!=9||TurboRuntime.samples()!=n+1||!"peer-agent+patchlib".equals(loop.caption()))
            throw new AssertionError("lost/duplicate transform; calls="+calls+" status="+TurboRuntime.snapshot());
    }
    static void run()throws Exception{
        CombatLoop loop=new CombatLoop();verify(loop,1);
        inst.retransformClasses(CombatLoop.class);verify(loop,2);
        inst.retransformClasses(CombatLoop.class);verify(loop,3);
        inst.redefineClasses(new ClassDefinition(CombatLoop.class,owned));verify(loop,4);
        if(!TurboRuntime.entry("method-timing").reason().contains("ownership"))throw new AssertionError("not marker reentry");
        try(var r=CombatLoop.class.getResourceAsStream("CombatLoop.class")){
            inst.redefineClasses(new ClassDefinition(CombatLoop.class,r.readAllBytes()));verify(loop,5);
        }
        System.out.println("PASS real two-agent JVM: load, 2x retransform, owned/raw redefine; all 3 transformer stages retained exactly once (PatchLib-style overlapping RETRANSFORMATION)");
    }
}
}
