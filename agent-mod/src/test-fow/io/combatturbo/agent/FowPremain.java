package io.combatturbo.agent;
import java.util.*;
/** Run in a separate JVM with the shipped relocated agent and system-loader fixtures (never the game). */
public final class FowPremain {
    public static float distance(org.lwjgl.util.vector.Vector2f a,org.lwjgl.util.vector.Vector2f b){
        float dx=a.x-b.x,dy=a.y-b.y;return(float)Math.sqrt((double)(dx*dx+dy*dy));
    }
    public static void main(String[] args)throws Exception{
        boolean enabled=Boolean.parseBoolean(args[0]);
        boolean rc10=VersionProfile.detect(FowPremain.class.getClassLoader()).isRc10();
        var b=Class.forName(rc10?"com.fs.starfarer.combat.oOOO.B":"com.fs.starfarer.combat.A.B");
        var t=Class.forName(rc10?"com.fs.starfarer.combat.new.S":"com.fs.starfarer.combat.new.T");
        var e=Class.forName("com.fs.starfarer.combat.CombatEngine");
        var map=new HashMap<Integer,Object>();var engine=e.getConstructor(Map.class).newInstance(map);
        e.getMethod("setCombatMap",b).invoke(engine,new Object[]{null});
        Object fog=e.getMethod("getFogOfWar",int.class).invoke(engine,0);
        if(fog!=map.get(0)||e.getMethod("getFogOfWar",int.class).invoke(engine,1)!=map.get(1))throw new AssertionError("team identity");
        boolean[][] grid=new boolean[16][12];t.getField("grid").set(fog,grid);
        t.getMethod("revealAroundPoint",Object.class,float.class,float.class,float.class).invoke(fog,new Object(),500f,500f,500f);
        if(!grid[1][1]||!grid[2][1]||grid[2][2])throw new AssertionError("packaged loop");
        String state=enabled?"APPLIED":"DISABLED";
        for(String id:List.of("fow-engine-cache","fow-reveal-zero-alloc"))if(!TurboRuntime.entry(id).state().name().equals(state))throw new AssertionError(TurboRuntime.snapshot());
        System.out.println("PASS packaged -javaagent FOW: "+state+", stable team identity / grid boundary");
    }
}
