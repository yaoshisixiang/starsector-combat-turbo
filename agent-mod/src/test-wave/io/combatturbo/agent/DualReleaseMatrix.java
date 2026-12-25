package io.combatturbo.agent;
import java.util.*;
import java.nio.file.*;
import java.net.*;
/** Independent Task 22 owner inventory; verify actual combined release defaults, not individual forced toggles. */
public final class DualReleaseMatrix {
  static final String TARGETS="""
ai-escort-single-read com/fs/starfarer/combat/ai/OO0O com/fs/starfarer/combat/ai/N
ai-escort-single-read-sequence com/fs/starfarer/combat/ai/movement/maneuvers/oooO com/fs/starfarer/combat/ai/movement/maneuvers/oooO
ai-threat-memo com/fs/starfarer/combat/ai/D com/fs/starfarer/combat/ai/D
ai-fast-flag-slots com/fs/starfarer/api/combat/ShipwideAIFlags com/fs/starfarer/api/combat/ShipwideAIFlags
ai-fast-dynamic-stats com/fs/starfarer/util/DynamicStats com/fs/starfarer/util/DynamicStats
ai-fast-dynamic-dp com/fs/starfarer/campaign/fleet/FleetMember com/fs/starfarer/campaign/fleet/FleetMember
ai-fast-weapon-tag com/fs/starfarer/loading/specs/BaseWeaponSpec com/fs/starfarer/loading/specs/BaseWeaponSpec
ai-listener-manager-fastbits com/fs/starfarer/combat/O com/fs/starfarer/combat/while
ai-ship-shuttlepod-cache com/fs/starfarer/combat/entities/Ship com/fs/starfarer/combat/entities/Ship
ai-ship-shuttlepod-cache com/fs/starfarer/loading/specs/HullVariantSpec com/fs/starfarer/loading/specs/HullVariantSpec
ai-ship-shuttlepod-cache com/fs/starfarer/loading/specs/g com/fs/starfarer/loading/specs/O00o
ai-ship-weapon-summary com/fs/starfarer/combat/ai/D com/fs/starfarer/combat/ai/D
geom-scalar-fastpath com/fs/util/oOOO com/fs/util/oOOO
geom-scalar-fastpath com/fs/starfarer/combat/ai/OO0O com/fs/starfarer/combat/ai/N
collision-grid com/fs/starfarer/combat/E/G com/fs/starfarer/combat/E/G
listener-range-fastpath com/fs/starfarer/api/combat/listeners/CombatListenerUtil com/fs/starfarer/api/combat/listeners/CombatListenerUtil
ship-advance-empty-modules-guard com/fs/starfarer/combat/entities/Ship com/fs/starfarer/combat/entities/Ship
ship-advance-commands-fastpath com/fs/starfarer/combat/entities/Ship com/fs/starfarer/combat/entities/Ship
ai-incoming-threat-nocopy com/fs/starfarer/combat/ai/ooOO com/fs/starfarer/combat/ai/Object
ai-fleet-strength-sets com/fs/starfarer/combat/ai/D com/fs/starfarer/combat/ai/D
ai-threat-eval-fastloop com/fs/starfarer/combat/ai/D com/fs/starfarer/combat/ai/D
fleet-manager-deployed-index com/fs/starfarer/combat/CombatFleetManager com/fs/starfarer/combat/CombatFleetManager
attack-ai-fastpath com/fs/starfarer/combat/ai/attack/AttackAIModule com/fs/starfarer/combat/ai/attack/AttackAIModule
repo-getlist-cache com/fs/util/container/repo/ObjectRepository com/fs/util/container/repo/ObjectRepository
fow-reveal-zero-alloc com/fs/starfarer/combat/new/T com/fs/starfarer/combat/new/S
fow-engine-cache com/fs/starfarer/combat/CombatEngine com/fs/starfarer/combat/CombatEngine
damage-color-cache com/fs/starfarer/combat/entities/ContrailEmitter com/fs/starfarer/combat/entities/ContrailEmitter
damage-color-cache com/fs/starfarer/renderers/damage/E com/fs/starfarer/renderers/damage/class
damage-color-cache com/fs/starfarer/renderers/damage/OOoO com/fs/starfarer/renderers/damage/OOoO
entities-a-no-boxing com/fs/starfarer/combat/entities/A com/fs/starfarer/combat/entities/oOOO
task-manager-readonly-view com/fs/starfarer/combat/tasks/A/o0OO com/fs/starfarer/combat/tasks/A/class
task-manager-readonly-view com/fs/starfarer/combat/tasks/CombatTaskManager com/fs/starfarer/combat/tasks/CombatTaskManager
tesselator-bounds-cache com/fs/starfarer/combat/E/o0OO com/fs/starfarer/combat/E/String
tesselator-bounds-cache com/fs/starfarer/util/Tesselator com/fs/starfarer/util/Tesselator
tesselator-bounds-cache com/fs/starfarer/util/oo0O com/fs/starfarer/util/P
wave4-ai-guard-profiler com/fs/profiler/Profiler com/fs/profiler/Profiler
wave4-ai-guard-oo0o com/fs/starfarer/combat/ai/OO0O com/fs/starfarer/combat/ai/N
wave4-ai-guard-attack-flag com/fs/starfarer/combat/ai/attack/AttackAIModule com/fs/starfarer/combat/ai/attack/AttackAIModule
wave4-ai-guard-bounds com/fs/starfarer/combat/entities/BaseEntity com/fs/starfarer/combat/entities/BaseEntity
wave4-ai-guard-mutable-stat com/fs/starfarer/api/combat/MutableStat com/fs/starfarer/api/combat/MutableStat
wave4-ai-guard-stat-bonus com/fs/starfarer/api/combat/StatBonus com/fs/starfarer/api/combat/StatBonus
wave4-ai-guard-ai-flags com/fs/starfarer/api/combat/ShipwideAIFlags com/fs/starfarer/api/combat/ShipwideAIFlags
wave4-ai-guard-ship-target com/fs/starfarer/combat/entities/Ship com/fs/starfarer/combat/entities/Ship
wave4-ai-parallel-loop com/fs/starfarer/combat/CombatEngine com/fs/starfarer/combat/CombatEngine
wave4-ai-guard-custom-data com/fs/starfarer/combat/CombatEngine com/fs/starfarer/combat/CombatEngine
wave4-ai-guard-behavior-commit com/fs/starfarer/combat/ai/N com/fs/starfarer/combat/ai/L
wave4-ai-guard-timeout-map com/fs/starfarer/api/util/TimeoutTrackerMap com/fs/starfarer/api/util/TimeoutTrackerMap
wave4-ai-guard-dynamic-stats com/fs/starfarer/util/DynamicStats com/fs/starfarer/util/DynamicStats
fighter-ai-target-wing-fastpath com/fs/starfarer/combat/ai/FighterAI com/fs/starfarer/combat/ai/FighterAI
fighter-ai-target-wing-fastpath com/fs/starfarer/combat/ai/M com/fs/starfarer/combat/ai/M
fighter-ai-returning-race-guard com/fs/starfarer/combat/ai/FighterAI com/fs/starfarer/combat/ai/FighterAI
fighter-ai-leader-threat-snapshot com/fs/starfarer/combat/ai/D com/fs/starfarer/combat/ai/D
fighter-ai-leader-threat-snapshot com/fs/starfarer/combat/ai/ooOO com/fs/starfarer/combat/ai/Object
fighter-ai-missile-squad-cache com/fs/starfarer/combat/ai/FighterAI com/fs/starfarer/combat/ai/FighterAI
campaign-market-fastpath com/fs/starfarer/api/combat/MutableStat com/fs/starfarer/api/combat/MutableStat
campaign-market-fastpath com/fs/starfarer/campaign/econ/Market com/fs/starfarer/campaign/econ/Market
campaign-entity-scripts-empty-guard com/fs/starfarer/campaign/BaseCampaignEntity com/fs/starfarer/campaign/BaseCampaignEntity
campaign-memory-empty-guard com/fs/starfarer/campaign/rules/Memory com/fs/starfarer/campaign/rules/Memory
""";
  private static final String ADMISSION_CLASSES="""
com/fs/starfarer/combat/ai/system/b com/fs/starfarer/combat/ai/system/c
com/fs/starfarer/combat/ai/system/X com/fs/starfarer/combat/ai/system/o0Oo
com/fs/starfarer/combat/ai/system/oO0o com/fs/starfarer/combat/ai/system/dosuper
com/fs/starfarer/combat/ai/system/drones/DroneAI com/fs/starfarer/combat/ai/system/drones/DroneAI
com/fs/starfarer/combat/ai/null com/fs/starfarer/combat/ai/null
com/fs/starfarer/combat/ai/private com/fs/starfarer/combat/ai/O00O
com/fs/starfarer/combat/ai/system/C com/fs/starfarer/combat/ai/system/C
com/fs/starfarer/combat/ai/system/T com/fs/starfarer/combat/ai/system/supersuper
com/fs/starfarer/combat/ai/system/ooOo com/fs/starfarer/combat/ai/system/U
com/fs/starfarer/combat/ai/system/oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO$1 com/fs/starfarer/combat/ai/system/A$1
com/fs/starfarer/combat/ai/system/oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO$2 com/fs/starfarer/combat/ai/system/A$2
com/fs/starfarer/combat/ai/system/oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO$3 com/fs/starfarer/combat/ai/system/A$3
com/fs/starfarer/combat/ai/system/oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO com/fs/starfarer/combat/ai/system/A
""";
  static void gateEvidence(ClassLoader loader,VersionProfile v)throws Exception{
    String ship="com/fs/starfarer/combat/entities/Ship.class";byte[] bad;
    try(var in=loader.getResourceAsStream(ship)){
      var n=new org.objectweb.asm.tree.ClassNode();new org.objectweb.asm.ClassReader(in).accept(n,0);
      var slot=n.fields.stream().filter(f->f.name.equals("stationSlot")).findFirst().orElseThrow();
      slot.desc="Ljava/lang/Object;";var w=new org.objectweb.asm.ClassWriter(0);n.accept(w);bad=w.toByteArray();
    }
    var drift=new ClassLoader(loader){@Override public java.io.InputStream getResourceAsStream(String path){
      return path.equals(ship)?new java.io.ByteArrayInputStream(bad):super.getResourceAsStream(path);}};
    need(GameSymbols.gateProblem(loader,v).isEmpty(),"stock gate fields");
    need(GameSymbols.gateProblem(drift,v).contains("stationSlot"),"same-name wrong-type gate drift escaped");
    int verified=0;for(String row:ADMISSION_CLASSES.split("\\R")){
      String n=row.split(" ")[v.isRc10()?1:0];need(loader.getResource(n+".class")!=null,"missing gate class "+n);verified++;
    }
    System.out.printf("PASS gate catalogue %s: 42 exact non-static owner/name/descriptors; wrong stationSlot descriptor rejected; %d blocked/whitelisted class mappings present%n",v,verified);
  }
  static void need(boolean b,String s){if(!b)throw new AssertionError(s);}
  public static void main(String[] args)throws Exception{
    var loader=ClassLoader.getSystemClassLoader();var v=VersionProfile.detect(loader);
    need(v.name().equals(args[1]),"wrong game profile from loader: "+v+" expected "+args[1]);
    gateEvidence(loader,v);
    var expected=new TreeMap<String,Set<String>>();var ids=new TreeSet<String>();
    for(String line:TARGETS.split("\\R")){String[] f=line.split(" ");ids.add(f[0]);expected.computeIfAbsent(f[v.isRc10()?2:1],k->new TreeSet<>()).add(f[0]);}
    need(ids.size()==47,"oracle ids "+ids.size());
    var config=Config.load(Path.of(args[0]));var all=AgentMain.patches(true);var on=new TreeSet<String>();
    for(var p:all)if(config.enabled(p))on.add(p.id());
    need(on.equals(ids),"release defaults mismatch "+on);
    var weaponSummary=all.stream().filter(p->p.id().equals("ai-ship-weapon-summary")).findFirst()
        .orElseThrow(()->new AssertionError("ai-ship-weapon-summary not registered"));
    need(weaponSummary.defaultEnabled()==true&&config.enabled(weaponSummary),"ai-ship-weapon-summary must be default-on");
    var geomFastpath=all.stream().filter(p->p.id().equals("geom-scalar-fastpath")).findFirst()
        .orElseThrow(()->new AssertionError("geom-scalar-fastpath not registered"));
    need(geomFastpath.defaultEnabled()==true&&config.enabled(geomFastpath),"geom-scalar-fastpath must be default-on");
    TurboRuntime.configure(null,"OFF",false);var engine=new PatchEngine(config,all);int checks=0,fail=0;
    for(var ent:expected.entrySet()){
      String name=ent.getKey();try(var in=loader.getResourceAsStream(name+".class")){
        need(in!=null,name+" missing");byte[] raw=in.readAllBytes(),out=engine.transform(loader,name,null,null,raw);Set<String> marks=new TreeSet<>();
        if(out!=null){var n=BytecodeChecks.read(out);for(var a:n.invisibleAnnotations)if(a.desc.equals("Lio/combatturbo/agent/Ownership;"))for(Object val:(List<?>)a.values.get(1))marks.add((String)val);}
        for(String id:ent.getValue()){boolean ok=marks.contains(id);
          System.out.printf("MATRIX %s %s %s %s %s%n",v,id,name,ok?"APPLIED":"FAIL",TurboRuntime.entry(id));checks++;if(!ok)fail++;}
        need(ent.getValue().containsAll(marks),"unexpected markers "+marks+" at "+name);
        if(out!=null)need(engine.transform(loader,name,null,null,out)==null,"not idempotent "+name);
      }
    }
    need(fail==0,"failed release default carrier checks "+fail+" of "+checks);
    System.out.printf("PASS MATRIX %s defaults=%d carrier-checks=%d all APPLIED twice idempotently%n",v,on.size(),checks);
  }
}
