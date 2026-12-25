package io.combatturbo.agent.ai;
/** Conditional linkage: callers always retain their original fallback for a foreign or unpatched DynamicStats. */
public interface Phase2BEffective { float getModEffectiveOrDefault(String key,float base); }
