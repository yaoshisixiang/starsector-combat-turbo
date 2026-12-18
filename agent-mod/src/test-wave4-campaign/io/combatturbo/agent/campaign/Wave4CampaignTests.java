package io.combatturbo.agent.campaign;
import java.nio.file.*;
import io.combatturbo.agent.CampaignPatchHarness;
import java.util.Set;
public final class Wave4CampaignTests{
 public static void main(String[] args)throws Throwable{
  System.setProperty("combatturbo.profiler.denyPrefix","E:"); // never write to the development game drive
  Path core=Path.of(args[0]), artifacts=Path.of(args.length>1?args[1]:"build/14b-campaign/results").toAbsolutePath();
  if(!ModProfilerRuntime.permitted(artifacts))throw new IllegalArgumentException("unsafe test path");Files.createDirectories(artifacts);
  var on=Set.of("campaign-market-fastpath","campaign-entity-scripts-empty-guard","campaign-memory-empty-guard");
  for(var p:Wave4Campaign.patches())if(p.defaultEnabled()!=on.contains(p.id()))throw new AssertionError(p.id());
  var edit=CampaignPatchHarness.real(core);ReachTests.run();if(!io.combatturbo.agent.VersionProfile.current().isRc10())ReachTests.prologue();AllocationGuardTests.run(core,edit);io.combatturbo.agent.PatternCacheTests.run(core);FleetTests.run();MarketTests.run(core,edit);MarketSnapshot16Tests.run(core);MemoryEmptyGuardTests.run(core);ModProfilerTests.run(core,artifacts);
 }
}
