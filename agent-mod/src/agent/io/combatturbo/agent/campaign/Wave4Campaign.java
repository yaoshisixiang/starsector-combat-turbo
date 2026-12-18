package io.combatturbo.agent.campaign;
import io.combatturbo.agent.CombatPatch;
import java.util.List;
public final class Wave4Campaign {
 private Wave4Campaign(){}
 public static List<CombatPatch> patches(){return List.of(new ReachCachePatch(),new MarketFastpathPatch(),new FleetBroadphasePatch(),new ModProfilerPatch(),new EntityScriptsEmptyGuardPatch(),new PatternCachePatch(),new MemoryEmptyGuardPatch());}
}