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
    static Set<String> marks(byte[] data) {
        ClassNode n=BytecodeChecks.read(data);
        if(n.invisibleAnnotations!=null)for(var a:n.invisibleAnnotations)
            if("Lio/combatturbo/agent/Ownership;".equals(a.desc))
                return new TreeSet<>((List<String>)a.values.get(1));
        return Set.of();
    }
    static void need(boolean b,String why){if(!b)throw new AssertionError(why);}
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
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof org.objectweb.asm.tree.MethodInsnNode x)
            need(!x.owner.endsWith("/ai/CombatFrameSnapshot"),"standalone loop called diagnostic snapshot");
        need(e.transform(sys,owner,null,null,out)==null,"standalone idempotence");
        System.out.println("PASS individual loop request enables guards, verifies standalone real CombatEngine with no snapshot calls");
    }
    public static void main(String[] args)throws Exception{
        var patches=new ArrayList<>(AgentMain.patches(true));
        patches.removeIf(p->p instanceof MethodTimingProbe);
        if(VersionProfile.current().isRc10())patches.removeIf(p->Set.of("render-sprite-batch","render-engine-flame-batch","campaign-fleet-broadphase","campaign-reach-economy-cache","mod-profiler").contains(p.id()));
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
        need(hit.size()==patches.size(),"not all IDs reached "+hit+" / "+patches.size());
        System.out.println("PASS production registry stacked on original JARs: "+patches.size()+" IDs, "+classes+" carriers, "+pairs+" class/patch pairs, all marked and idempotent; "+hit);
    }
}
