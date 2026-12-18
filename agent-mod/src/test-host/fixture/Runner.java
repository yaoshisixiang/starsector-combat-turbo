package fixture;
import io.combatturbo.agent.TurboRuntime;
public final class Runner {
    public static void main(String[] a){
        if(!org.objectweb.asm.ClassReader.poison().equals("host-only"))throw new AssertionError("host shadowed");
        if(!Boolean.getBoolean("io.combatturbo.active"))throw new AssertionError("agent inactive");
        CombatLoop e=new CombatLoop();
        for(int i=0;i<40;i++)if(e.tick(-i)!=i+3)throw new AssertionError("changed result");
        var status=TurboRuntime.entry("method-timing");
        boolean on=a[0].equals("APPLIED");
        if(!status.state().name().equals(a[0])||TurboRuntime.samples()!=(on?40:0)||on&&TurboRuntime.totalNanos()<=0)throw new AssertionError(TurboRuntime.snapshot());
        new io.combatturbo.mod.TurboModPlugin().onApplicationLoad();
        System.out.println("E2E "+status.state()+" samples="+TurboRuntime.samples()+" hostASM=isolated");
    }
}
