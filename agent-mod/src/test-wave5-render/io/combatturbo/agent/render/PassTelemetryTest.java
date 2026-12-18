package io.combatturbo.agent.render;
/** Run with -Dcombatturbo.render.telemetry=true; all native calls are simulated by GlBridgeTests. */
public final class PassTelemetryTest {
    public static void main(String[] args){
        if(!RenderBatch.TELEMETRY)throw new AssertionError("enable render telemetry");
        GlBridgeTests.setup();RenderBatch.enterScope();
        for(int i=0;i<65536;i++)GlBridgeTests.submit(12,771,false,i);
        RenderBatch.exitScope();
        var x=RenderBatch.state().stats;
        if(x[0]!=65536||x[2]!=16||x[3]!=5242880||x[6]!=65536||x[7]!=1||x[8]!=1)
            throw new AssertionError("stream telemetry "+java.util.Arrays.toString(x));
        RenderBatch.exitPass();
        System.out.println("PASS production telemetry: 65,536 quads, 16 flushes, 5,242,880 uploaded bytes, 1 admission, 1 ring orphan (initial allocation excluded)");
    }
}