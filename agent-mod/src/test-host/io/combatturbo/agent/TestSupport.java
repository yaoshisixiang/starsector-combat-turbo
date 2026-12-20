package io.combatturbo.agent;

/** Test-only bridge (kept in the same package as the agent) so fixture classes can reset agent statics between premain calls. */
public final class TestSupport {
    private TestSupport() {}
    public static void resetForTests() { AgentMain.resetForTests(); }
    public static void resetPremainForTests() { CombatTurboPremain.resetForTests(); }
}
