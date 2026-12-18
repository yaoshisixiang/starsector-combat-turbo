package io.combatturbo.agent.render;

import java.nio.ByteBuffer;

public final class PassAdmissionTest {
    static class Count implements RenderBatch.Driver {
        final Object token=new Object(); int worlds,admits,draws,postColor; boolean trusted=true,shader;
        public boolean worldPass(){worlds++;return trusted;}
        public Object context(){return token;}
        public String admit(Object t){admits++;return shader?"foreign program":null;}
        public void draw(RenderBatch.State s,ByteBuffer b){if(b.remaining()!=80)throw new AssertionError("bytes");draws++;postColor=s.lastColor;}
    }
    static void require(boolean ok){if(!ok)throw new AssertionError("pass/admission invariant");}
    static void put(int rgb){require(RenderBatch.particle(3,770,771));for(int i=0;i<4;i++)RenderBatch.vertex(i,0,0,1,rgb);RenderBatch.post(0,1,rgb);}
    public static void main(String[] args){
        Count c=new Count();RenderBatch.testDriver(c);
        RenderBatch.enterScope();require(!RenderBatch.active()&&c.worlds==0);RenderBatch.exitScope();
        RenderBatch.enterPass();
        for(int i=0;i<100;i++){RenderBatch.enterScope();put(i);RenderBatch.exitScope();}
        require(c.worlds==1&&c.admits==1&&c.draws==100&&c.postColor==99);
        RenderBatch.enterScope();put(123);
        RenderBatch.barrierBeforeOpaque();require(c.draws==101&&c.postColor==123&&!RenderBatch.active());
        c.shader=true;
        RenderBatch.enterPass();RenderBatch.beforeLayer();RenderBatch.exitPass(); // exception bypasses afterLayer
        require(RenderBatch.state().opaque==1&&RenderBatch.state().layerDepth==0&&!RenderBatch.active());
        RenderBatch.barrierAfterOpaque();RenderBatch.exitScope();
        RenderBatch.enterScope();require(!RenderBatch.active()&&c.admits==2);RenderBatch.exitScope();
        RenderBatch.barrierBeforeOpaque();c.shader=false;RenderBatch.barrierAfterOpaque();
        RenderBatch.enterScope();put(234);RenderBatch.exitScope();require(c.admits==3&&c.worlds==1);
        require(!RenderBatch.beforeCarrier(new Object(),Object.class)&&!RenderBatch.inPass());
        RenderBatch.afterCarrier(false);RenderBatch.exitPass();require(!RenderBatch.inPass());
        c.trusted=false;RenderBatch.enterPass();RenderBatch.enterScope();require(!RenderBatch.active()&&c.worlds==2&&c.admits==3);RenderBatch.exitScope();RenderBatch.exitPass();
        System.out.println("PASS 100 sibling scopes: 100 nonempty draws, 1 admission, 1 world check; opaque flush+post-state, nested exceptional exit, foreign shader rejection, lazy re-admit, uncertified receiver and untrusted pass denied");
    }
}