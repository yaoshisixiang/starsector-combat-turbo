package io.combatturbo.agent;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import org.lwjgl.util.vector.Vector2f;
/** Production shaded agent with its actual system loader; only G.class is exposed. */
public final class GridPremain {
    public static void main(String[] args)throws Exception{
        Class<?> c=Class.forName("com.fs.starfarer.combat.E.G");
        if(c.getClassLoader()!=ClassLoader.getSystemClassLoader()||TurboRuntime.entry("collision-grid").state()!=TurboRuntime.State.APPLIED)
            throw new AssertionError(TurboRuntime.snapshot());
        var g=(CollisionGridAPI)c.getConstructor(float.class,float.class,float.class,float.class,float.class).newInstance(0,20,0,20,10);
        Object o=new Object();var p=new Vector2f(5,5);g.addObject(o,p,0,0);
        var it=g.getCheckIterator(p,0,0);g.removeObject(o,p,0,0);
        if(it.next()!=o||it.hasNext()||g.getCheckIterator(p,0,0).hasNext())throw new AssertionError("snapshot");
        System.out.println("PASS shaded -javaagent real G APPLIED on system loader, original game JAR not on classpath");
    }
}