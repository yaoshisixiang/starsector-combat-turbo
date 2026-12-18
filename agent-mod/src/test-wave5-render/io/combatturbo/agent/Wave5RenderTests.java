package io.combatturbo.agent;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import io.combatturbo.agent.render.*;

/** Offline entry point, also exercises both launch switches independently via the production registry. */
public final class Wave5RenderTests {
    static void need(boolean good,String why){if(!good)throw new AssertionError(why);}
    public static void main(String[] args)throws Throwable{
        Path core=Path.of(args[0]);ClassLoader sys=ClassLoader.getSystemClassLoader();
        TurboRuntime.configure(null,"OFF",false);
        var both=Wave5Render.patches();var raw=new TreeMap<String,byte[]>();
        for(String name:List.of("starfarer_obf.jar","fs.common_obf.jar"))
        try(var z=new ZipFile(core.resolve(name).toFile())){
            for(var it=z.entries();it.hasMoreElements();){var h=it.nextElement();String n=h.getName();
                if(!n.endsWith(".class"))continue;String k=n.substring(0,n.length()-6);
                if(both.stream().anyMatch(p->p.targetCandidateFilter(k)))try(var in=z.getInputStream(h)){raw.put(k,in.readAllBytes());}
            }
        }
        var expected=VersionProfile.valueOf(args[1]);
        need(expected!=VersionProfile.UNKNOWN&&VersionProfile.detect(sys)==expected,"independent profile mismatch: expected "+expected+" got "+VersionProfile.detect(sys));
        if(expected==VersionProfile.RC10){
            // RC10 render batching is intentionally unsupported: every opted-in carrier must stay byte-identical.
            for(var p:both){
                need(!p.defaultEnabled(),"not opt-in");var props=new Properties();props.setProperty("patch."+p.id(),"true");
                var engine=new PatchEngine(new Config(props),List.of(p));int seen=0;
                for(var x:raw.entrySet())if(p.targetCandidateFilter(x.getKey())){
                    byte[] frozen=x.getValue().clone();need(engine.transform(sys,x.getKey(),null,null,x.getValue())==null
                      && Arrays.equals(frozen,x.getValue())&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"unsafe RC10 opt-in "+p.id()+" "+x.getKey());seen++;
                }need(seen>=3,"no RC10 opt-in carriers");System.out.println("PASS RC10 safe skip "+p.id()+" on "+seen+" real carriers");
            }
            SpriteRenderOracle.main(new String[0]);PassAdmissionTest.main(new String[0]);FlameMathTest.main(new String[0]);FlameMockTest.main(new String[0]);GlBridgeTests.main(new String[0]);return;
        }
        for(var p:both){
            need(!p.defaultEnabled(),"not opt-in");Properties props=new Properties();props.setProperty("patch."+p.id(),"true");
            var e=new PatchEngine(new Config(props),List.of(p));int n=0;
            for(var x:raw.entrySet())if(p.targetCandidateFilter(x.getKey())){
                var out=e.transform(sys,x.getKey(),null,null,x.getValue());
                need(out!=null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.APPLIED,x.getKey()+": "+TurboRuntime.entry(p.id()));
                need(e.transform(sys,x.getKey(),null,null,out)==null&&TurboRuntime.entry(p.id()).reason().contains("ownership"),"repeat "+x.getKey());
                System.out.printf("PASS %s %s %d -> %d B [three verifiers; ownership retransform]%n",p.id(),x.getKey(),x.getValue().length,out.length);n++;
            }need(n>=3,"missing render targets");
        }
        var props=new Properties();for(var p:both)props.setProperty("patch."+p.id(),"true");
        var stacked=new PatchEngine(new Config(props),both);
        for(var x:raw.entrySet()){
            var out=stacked.transform(sys,x.getKey(),null,null,x.getValue());need(out!=null,"stacked "+x.getKey());
            var n=BytecodeChecks.read(out);var mark=n.invisibleAnnotations.stream().filter(a->a.desc.endsWith("/Ownership;")).findFirst().orElseThrow();
            for(var p:both)if(p.targetCandidateFilter(x.getKey()))need(((List<?>)mark.values.get(1)).contains(p.id())&&p.postVerify(n),"stacked "+x.getKey()+": "+TurboRuntime.entry(p.id()));
        }
        System.out.println("PASS stacked render carriers="+raw.size()+" (shared callback adapters single-wrapped)");
        SpriteAsmCheck.main(new String[]{core.toString()});SpriteRenderOracle.main(new String[0]);FlamePatchTest.main(new String[]{core.resolve("starfarer_obf.jar").toString()});
        PassProof.main(new String[0]);PassAdmissionTest.main(new String[0]);FlameMathTest.main(new String[0]);FlameMockTest.main(new String[0]);GlBridgeTests.main(new String[0]);
        System.out.println("PASS Wave 5 render offline suite");
    }
}