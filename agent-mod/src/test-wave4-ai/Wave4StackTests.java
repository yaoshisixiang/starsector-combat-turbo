package io.combatturbo.agent;
import io.combatturbo.agent.ai.Wave4Ai;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.tree.ClassNode;

/** Apply the actual premain registry in production order to actual JAR bytes.
 * Inspect every ownership marker, not just PatchEngine's last result for each id.
 * No game class is instantiated. */
public final class Wave4StackTests {
    public static byte[] serializeAndVerifyNoLoad(byte[] raw, ClassNode cn, ClassLoader loader) throws Exception {
        var h = new Hierarchy(loader, cn);
        var cw = new NonLoadingClassWriter(h);
        cn.accept(cw);
        byte[] out = cw.toByteArray();
        BytecodeChecks.verify(raw, out, h);
        return out;
    }
    static Set<String> marks(byte[] data) {
        ClassNode n=BytecodeChecks.read(data);
        if(n.invisibleAnnotations!=null)for(var a:n.invisibleAnnotations)
            if("Lio/combatturbo/agent/Ownership;".equals(a.desc))
                return new TreeSet<>((List<String>)a.values.get(1));
        return Set.of();
    }
    static void need(boolean b,String why){if(!b)throw new AssertionError(why);}
    static byte[] verifierFixture(String name,String desc,int loadOpcode){
        var n=new org.objectweb.asm.tree.ClassNode();
        n.version=org.objectweb.asm.Opcodes.V1_5;n.access=org.objectweb.asm.Opcodes.ACC_PUBLIC;n.name=name;n.superName="java/lang/Object";
        var m=new org.objectweb.asm.tree.MethodNode(org.objectweb.asm.Opcodes.ACC_PUBLIC|org.objectweb.asm.Opcodes.ACC_STATIC,"m",desc,null,null);
        if(loadOpcode>=0)m.instructions.add(new org.objectweb.asm.tree.VarInsnNode(loadOpcode,0));
        m.instructions.add(new org.objectweb.asm.tree.MethodInsnNode(org.objectweb.asm.Opcodes.INVOKEINTERFACE,"java/lang/Runnable","run","()V",true));
        m.instructions.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.RETURN));
        n.methods.add(m);
        var cw=new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        n.accept(cw);return cw.toByteArray();
    }
    static Throwable verifierFailure(byte[] bytes,ClassLoader loader){
        try{BytecodeChecks.verify(bytes,new Hierarchy(loader,BytecodeChecks.read(bytes)));return null;}
        catch(Throwable t){return t;}
    }
    static String verifierMessages(Throwable t){
        var sb=new StringBuilder(String.valueOf(t.getMessage()));
        for(Throwable c=t.getCause();c!=null;c=c.getCause())sb.append(" | ").append(c.getMessage());
        return sb.toString();
    }
    static void verifierCases()throws Exception{
        var loader=ClassLoader.getSystemClassLoader();
        byte[] stringBytes=verifierFixture("probe/VerifierString","(Ljava/lang/String;)V",org.objectweb.asm.Opcodes.ALOAD);
        need(BytecodeChecks.verify(stringBytes,new Hierarchy(loader,BytecodeChecks.read(stringBytes)))!=null,"String -> Runnable.run must be accepted by the deferred interface check");
        System.out.println("PASS P1-04 verifier: String -> Runnable.run accepted");
        byte[] missingBytes=verifierFixture("probe/VerifierMissing","(Lmissing/AuditDummy;)V",org.objectweb.asm.Opcodes.ALOAD);
        Throwable missing=verifierFailure(missingBytes,loader);
        need(missing!=null,"missing/AuditDummy -> Runnable.run must fail closed");
        need(verifierMessages(missing).contains("missing class header: missing/AuditDummy"),"unexpected missing-header failure: "+verifierMessages(missing));
        System.out.println("PASS P1-04 verifier: missing/AuditDummy -> Runnable.run rejected: "+missing.getClass().getName());
        byte[] intBytes=verifierFixture("probe/VerifierInt","(I)V",org.objectweb.asm.Opcodes.ILOAD);
        need(verifierFailure(intBytes,loader)!=null,"int -> Runnable.run must be rejected");
        System.out.println("PASS P1-04 verifier: int -> Runnable.run rejected");
        byte[] emptyBytes=verifierFixture("probe/VerifierEmpty","()V",-1);
        need(verifierFailure(emptyBytes,loader)!=null,"empty stack -> Runnable.run must be rejected");
        System.out.println("PASS P1-04 verifier: empty stack -> Runnable.run rejected");
    }
    static void standAloneLoop(ClassLoader sys,byte[] raw,String owner)throws Exception{
        var loop=new io.combatturbo.agent.ai.ParallelAiLoopPatch();
        Properties opts=new Properties();opts.setProperty("patch.wave4-ai-parallel-loop","true");
        var cfg=new Config(opts);
        need(Wave4Ai.patches().stream().noneMatch(p->p.id().contains("snapshot")),"retired snapshot registered");
        for(var g:io.combatturbo.agent.ai.SharedStatePatches.patches())need(cfg.enabled(g),"individual loop lacks required guard "+g.id());
        var e=new PatchEngine(cfg,List.of(loop));
        byte[] out=e.transform(sys,owner,null,null,raw);
        need(out!=null&&marks(out).equals(Set.of(loop.id())),"standalone loop: "+TurboRuntime.entry(loop.id()));
        var n=BytecodeChecks.read(out);need(loop.postVerify(n),"standalone loop postcondition");
        for(String end:List.of("destroyInstance","doEndOfCombatProcessing")){
            var damaged=BytecodeChecks.read(out);
            var m=damaged.methods.stream().filter(x->x.name.equals(end)&&x.desc.equals("()V")).findFirst().orElseThrow();
            int hooks=0;
            for(var i:m.instructions.toArray())if(i instanceof org.objectweb.asm.tree.MethodInsnNode x&&x.name.equals("onCombatEnd")){
                need(x.getNext().getOpcode()==org.objectweb.asm.Opcodes.RETURN,"wrong hook position");
                m.instructions.remove(i);hooks++;
            }
            need(hooks>0&&!loop.postVerify(damaged),"teardown verification failed open "+end);
            m.instructions.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.RETURN));
            need(!loop.postVerify(damaged),"uncovered return accepted");
        }
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof org.objectweb.asm.tree.MethodInsnNode x)
            need(!x.owner.endsWith("/ai/CombatFrameSnapshot"),"standalone loop called diagnostic snapshot");
        need(e.transform(sys,owner,null,null,out)==null,"standalone idempotence");
        System.out.println("PASS individual loop request enables guards, verifies standalone real CombatEngine with no snapshot calls");
    }
    public static void main(String[] args)throws Exception{
        verifierCases();
        var patches=new ArrayList<>(AgentMain.patches(true));
        patches.removeIf(p->p instanceof MethodTimingProbe);
        if(VersionProfile.current().isRc10())patches.removeIf(p->Set.of("mod-profiler").contains(p.id()));
        var config=new Properties();for(var p:patches)config.setProperty("patch."+p.id(),"true");
        var sys=ClassLoader.getSystemClassLoader();
        TurboRuntime.configure(null,"OFF",false);
        var engine=new PatchEngine(new Config(config),patches);
        var hit=new TreeMap<String,Integer>();int classes=0,pairs=0;
        var seen=new HashSet<String>();
        for(var j:List.of("starfarer_obf.jar","fs.common_obf.jar","starfarer.api.jar")){
            try(var z=new ZipFile(Path.of(args[0],j).toFile())){
                for(var it=z.entries();it.hasMoreElements();){
                    var x=it.nextElement();String path=x.getName();if(!path.endsWith(".class"))continue;
                    String owner=path.substring(0,path.length()-6);
                    var ids=new TreeSet<String>();for(var p:patches)if(p.targetCandidateFilter(owner))ids.add(p.id());
                    if(ids.isEmpty())continue;
                    need(seen.add(owner),"ambiguous carrier "+owner);
                    byte[] raw;try(var in=z.getInputStream(x)){raw=in.readAllBytes();}
                    if(owner.equals("com/fs/starfarer/combat/CombatEngine"))standAloneLoop(sys,raw,owner);
                    // Raw and marked retransformation contracts are exercised by the engine suite.
                    byte[] out=engine.transform(sys,owner,null,null,raw);
                    Set<String> actual=out==null?Set.of():marks(out);
                    if(!actual.equals(ids)){
                        ids.removeAll(actual); for(var id:ids)System.err.println("Missing "+id+" on "+owner+": "+TurboRuntime.entry(id));
                        throw new AssertionError("stacked-transform missing "+ids+" on "+owner);
                    }
                    need(engine.transform(sys,owner,null,null,out)==null,"stack not idempotent: "+owner);
                    for(var id:actual){var e=TurboRuntime.entry(id);need(e.state()==TurboRuntime.State.APPLIED && owner.equals(e.target()) && e.reason().contains("ownership"), "repeat "+id+" "+e);hit.merge(id,1,Integer::sum);}
                    classes++;pairs+=actual.size();
                }
            }
        }
        var expected=new TreeSet<String>();
        for(var p:patches)if(!"render-shaderlib-cache".equals(p.id()))expected.add(p.id());
        need(expected.equals(hit.keySet()) && hit.size()==expected.size(),"not all expected core IDs reached "+hit+" / "+expected);
        System.out.println("PASS production registry stacked on original JARs: "+patches.size()+" IDs, "+classes+" carriers, "+pairs+" class/patch pairs, all marked and idempotent; "+hit);
    }
}
