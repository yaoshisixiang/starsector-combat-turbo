package io.combatturbo.agent;
import java.util.*;
public class FixtureGroup {
    public final List<Object> weapons=new ArrayList<>();
    public Runnable callback=()->{};
    public List<Object> getWeapons(){return weapons;}
    public void step(){callback.run();}
}
