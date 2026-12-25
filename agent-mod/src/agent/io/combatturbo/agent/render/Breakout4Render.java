package io.combatturbo.agent.render;

import io.combatturbo.agent.CombatPatch;
import java.util.List;

/**
 * Opt-in patch bundle and combat-lifecycle hook for Breakout #4 rendering optimizations.
 */
public final class Breakout4Render {
    private Breakout4Render() {
    }

    public static List<CombatPatch> patches() {
        return List.of(new ContrailCullPatch(), new ShaderLibCachePatch());
    }

    public static void onCombatEnd() {
        ContrailCullRuntime.onCombatEnd();
        ShaderLibCacheRuntime.onCombatEnd();
    }

    public static String statsLine() {
        return "contrailTested=" + ContrailCullRuntime.testedTrails()
                + " contrailCulled=" + ContrailCullRuntime.culledTrails()
                + " contrailRendered=" + ContrailCullRuntime.renderedTrails()
                + " contrailFallback=" + ContrailCullRuntime.fallbackTrails()
                + " wpnHit=" + ShaderLibCacheRuntime.weaponHits()
                + " wpnMiss=" + ShaderLibCacheRuntime.weaponMisses()
                + " tdHit=" + ShaderLibCacheRuntime.texDataHits()
                + " tdMiss=" + ShaderLibCacheRuntime.texDataMisses()
                + " visReuse=" + ShaderLibCacheRuntime.visibleListReuses()
                + " inv=" + ShaderLibCacheRuntime.invalidations();
    }
}
