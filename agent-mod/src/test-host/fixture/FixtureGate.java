package fixture;

import io.combatturbo.agent.TurboRuntime;

/** A fixture targeted by an explicitly enabled probe must not transform by default. */
public final class FixtureGate {
    public static void main(String... args){
        if(Boolean.getBoolean("combatturbo.testFixtures")||!Boolean.getBoolean("io.combatturbo.active"))
            throw new AssertionError("invalid production fixture-gate witness configuration");
        if(new CombatLoop().tick(-2)!=5 || TurboRuntime.samples()!=0 ||
            TurboRuntime.entry("method-timing").state()!=TurboRuntime.State.WAITING)
            throw new AssertionError(TurboRuntime.snapshot());
        System.out.println("PASS fixture gate: enabled timing probe cannot transform fixture/ without explicit test opt-in");
    }
}
