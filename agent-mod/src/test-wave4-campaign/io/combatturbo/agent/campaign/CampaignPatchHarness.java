package io.combatturbo.agent;
import java.util.*;import java.nio.file.*;import java.util.zip.*;import java.lang.instrument.ClassFileTransformer;import io.combatturbo.agent.campaign.*;
/** Same engine as premain; the JVM only reads .class resources and never loads/starts the game. */
public final class CampaignPatchHarness{
 public static void main(String[] args)throws Exception{real(Path.of(args[0]));} public static ClassFileTransformer engine(List<CombatPatch> patches,boolean on){Properties p=new Properties();p.setProperty("verify.bytecode","true");
 for(var x:patches)p.setProperty("patch."+x.id(),String.valueOf(on));TurboRuntime.configure(null,"OFF",false);return new PatchEngine(new Config(p),patches);}
 public static Map<String,byte[]> real(Path core)throws Exception{
 var all=Wave4Campaign.patches();
 boolean rc10=VersionProfile.detect(ClassLoader.getSystemClassLoader()).isRc10();
 var unported=Set.of("campaign-reach-economy-cache","campaign-fleet-broadphase","mod-profiler");
 var patches=all.stream().filter(p->!rc10||!unported.contains(p.id())).toList();Map<String,byte[]> originals=new TreeMap<>();
 for(String name:List.of("starfarer_obf.jar","starfarer.api.jar","fs.common_obf.jar"))try(var z=new ZipFile(core.resolve(name).toFile())){
  var en=z.entries();while(en.hasMoreElements()){var e=en.nextElement();String n=e.getName();if(!n.endsWith(".class"))continue;String o=n.substring(0,n.length()-6);
   if(all.stream().anyMatch(x->x.targetCandidateFilter(o)))try(var in=z.getInputStream(e)){originals.put(o,in.readAllBytes());}
  }}
 if(rc10)for(var p:all)if(unported.contains(p.id())){
  var e=engine(List.of(p),true);
  for(var x:originals.entrySet())if(p.targetCandidateFilter(x.getKey())){
   if(e.transform(ClassLoader.getSystemClassLoader(),x.getKey(),null,null,x.getValue())!=null||TurboRuntime.entry(p.id()).state()!=TurboRuntime.State.SKIPPED_STRUCTURAL)
    throw new AssertionError("RC10 opt-in should fail open: "+p.id()+" "+x.getKey()+" "+TurboRuntime.entry(p.id()));
  }
  System.out.println("PASS RC10 opt-in fail-open: "+p.id());
 }
 originals.entrySet().removeIf(e->patches.stream().noneMatch(p->p.targetCandidateFilter(e.getKey())));
 Map<String,byte[]> out=new HashMap<>();ClassLoader sys=ClassLoader.getSystemClassLoader();int total=0;for(var p:patches){
 var e=engine(List.of(p),true);int cnt=0;for(var x:originals.entrySet())if(p.targetCandidateFilter(x.getKey())){
  var n=x.getKey();var b=e.transform(sys,n,null,null,x.getValue());if(b==null||TurboRuntime.entry(p.id()).state()!=TurboRuntime.State.APPLIED)throw new AssertionError(p.id()+" "+n+" "+TurboRuntime.entry(p.id()));
  if(e.transform(sys,n,null,null,b)!=null||!TurboRuntime.entry(p.id()).reason().contains("ownership"))throw new AssertionError("repeat "+n);
  cnt++;total++;}if(cnt==0)throw new AssertionError("no candidate "+p.id());System.out.println("PASS "+p.id()+" "+cnt+" real targets, 3 verifier passes, idempotent");
 }
 var e=engine(patches,true);for(var x:originals.entrySet()){
  String n=x.getKey();var b=e.transform(sys,n,null,null,x.getValue());if(b==null)throw new AssertionError(n);var tree=BytecodeChecks.read(b);
  var mark=tree.invisibleAnnotations.stream().filter(a->a.desc.endsWith("/Ownership;")).findFirst().orElseThrow();
  var ids=(List<?>)mark.values.get(1);for(var p:patches)if(p.targetCandidateFilter(n)&&!ids.contains(p.id()))throw new AssertionError("stacked missing "+p.id()+" on "+n+": "+TurboRuntime.entry(p.id()));out.put(n,b);
 }System.out.println("PASS stacked campaign patches: "+originals.size()+" real classes, "+total+" target/patch pairs");return out;
 }
}