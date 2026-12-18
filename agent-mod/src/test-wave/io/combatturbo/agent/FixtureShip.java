package io.combatturbo.agent;
import java.util.*;
// Test-only template; remapped in memory to the target internal names in an isolated loader.
public class FixtureShip {
    public final List<FixtureGroup> groups=new ArrayList<>();
    public final List<Object> payload=new ArrayList<>(), observed=new ArrayList<>();
    public void advance(float amount){
        Set<Object> commandSet=new HashSet<>();commandSet.add(this);
        Set<Object> set=new HashSet<>();
        for(FixtureGroup group:groups){set.addAll(group.getWeapons());group.step();}
        for(Object mod:payload){if(!set.contains(mod))observed.add(mod);}
    }
}
