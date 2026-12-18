package io.combatturbo.agent;

import java.util.*;
import java.time.DayOfWeek;

public class FixtureShipWave3 {
    public List<TestCommand> commands=new ArrayList<>();
    public List<FixtureGroup> groups=new ArrayList<>();
    public List<Object> modules=new ArrayList<>(), observed=new ArrayList<>();
    public Runnable commandHook=()->{};
    public int auto, calls;
    public void advance(float amount){
        Set<DayOfWeek> processed=new HashSet<>();
        Iterator<TestCommand> commandsIterator=commands.iterator();
        while(commandsIterator.hasNext()){
            TestCommand c=commandsIterator.next();
            if(processed.contains(c.kind))commandsIterator.remove();
            else processed.add(c.kind);
        }
        if(!processed.contains(DayOfWeek.MONDAY)&&!processed.contains(DayOfWeek.TUESDAY)
          &&!processed.contains(DayOfWeek.WEDNESDAY)&&!processed.contains(DayOfWeek.THURSDAY)
          &&!processed.contains(DayOfWeek.FRIDAY)){
            auto++;
        }
        commandHook.run();
        for(TestCommand c:new ArrayList<>(commands)){
            calls++;
            observed.add(c.kind);
            commands.clear();
        }
        Set<Object> weapons=new HashSet<>();
        for(FixtureGroup group:groups){weapons.addAll(group.getWeapons());group.step();}
        for(Object mod:modules){if(!weapons.contains(mod))observed.add(mod);}
    }
}
