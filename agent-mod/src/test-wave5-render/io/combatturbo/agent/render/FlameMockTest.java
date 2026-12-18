package io.combatturbo.agent.render;

import java.awt.Color;
import java.nio.ByteBuffer;
import java.util.ArrayList;

public final class FlameMockTest {
    private static final Color BLUE=new Color(12,34,56);
    private record Vertex(float x,float y,float u,float v,int color) {}
    public static void main(String[] args) throws ReflectiveOperationException {

        var all=new ArrayList<Vertex>();
        int[] draws={0}, admissions={0}, walks={0};
        Object context=new Object();
        boolean[] trusted={true};
        RenderBatch.testDriver(new RenderBatch.Driver() {
            public Object context(){return context;}
            public boolean worldPass(){walks[0]++;return trusted[0];}
            public String admit(Object c){admissions[0]++;return null;}
            public void draw(RenderBatch.State s,ByteBuffer data) {
                draws[0]++;
                if(s.lastU!=2f||s.lastV!=1f||s.lastColor!=0x0c223800)
                    throw new AssertionError("wrong final immediate UV/color");
                while(data.remaining()>0)
                    all.add(new Vertex(data.getFloat(),data.getFloat(),data.getFloat(),data.getFloat(),
                        ((data.get()&255)<<24)|((data.get()&255)<<16)|((data.get()&255)<<8)|(data.get()&255)));
            }
        });
        if(!Boolean.parseBoolean(System.getProperty("combatturbo.render.legacyScopes","true"))) {
            boolean admitted=LegacyScopes.enterFlameScope();
            try {if(admitted||strip(0))throw new AssertionError("disabled flame admitted");}
            finally {LegacyScopes.exitFlameScope();}
            if(draws[0]!=0||admissions[0]!=0||walks[0]!=0)
                throw new AssertionError("disabled flame touched native bridge");
            System.out.println("FlameMockTest: explicit disable produced zero captured strips, GL admits, walks, or draws");
            return;
        }
        RenderBatch.enterPass();
        LegacyScopes.enterFlameScope();
        try {
            for(int i=0;i<50;i++) if(!strip(i))throw new AssertionError("flame rejected");
        } finally {LegacyScopes.exitFlameScope();}
        if(draws[0]!=1||all.size()!=400) throw new AssertionError("50 strips must become one draw");
        int[] index={0,1,3,2,2,3,5,4};
        for(int i=0;i<50;i++) for(int j=0;j<8;j++) {
            int k=index[j], step=k/2, side=k%2;
            var expected=new Vertex(i+step,side,step,side,0x0c223800|new int[]{255,237,0}[step]);
            if(!expected.equals(all.get(i*8+j))) throw new AssertionError("quad ordering/alpha");
        }

        LegacyScopes.enterFlameScope();
        try {
            if(!strip(0))throw new AssertionError("flame rejected");
            if(FlameHooks.prepare(new Color(12,34,56){})!=null) throw new AssertionError("Color subclass admitted");
            if(FlameHooks.prepare(BLUE)!=null)throw new AssertionError("virtual Color fallback left stale admission");
            if(draws[0]!=2) throw new AssertionError("pending work must flush before vanilla callback");
        } finally {LegacyScopes.exitFlameScope();}
        RenderBatch.barrierBeforeOpaque();
        try {

        LegacyScopes.enterFlameScope();
            try {if(FlameHooks.prepare(BLUE)!=null) throw new AssertionError("opaque admitted");}
            finally {LegacyScopes.exitFlameScope();}
        } finally {RenderBatch.barrierAfterOpaque();}
        if(admissions[0]!=2||walks[0]!=3)throw new AssertionError("compatibility query/walk count");
        RenderBatch.beforeLayer();
        try {
            if(!LegacyScopes.enterFlameScope())throw new AssertionError("trusted layer rejected");
            try {if(!strip(0))throw new AssertionError("trusted layer strip rejected");}
            finally {LegacyScopes.exitFlameScope();}
            var s=RenderBatch.state();
            if(s.admitted||s.checked||s.context!=null||s.opaque!=1||s.layerDepth!=1||s.pass!=1)
                throw new AssertionError("legacy leaked baseline or caller state");
            RenderBatch.barrierBeforeOpaque();
            try {
                boolean admitted=LegacyScopes.enterFlameScope();
                try {if(admitted)throw new AssertionError("explicit opaque callback bypassed");}
                finally {LegacyScopes.exitFlameScope();}
            } finally {RenderBatch.barrierAfterOpaque();}
            trusted[0]=false;
            boolean admitted=LegacyScopes.enterFlameScope();
            try {if(admitted)throw new AssertionError("untrusted stack bypassed");}
            finally {LegacyScopes.exitFlameScope();}
        } finally {RenderBatch.afterLayer();}
        if(draws[0]!=3||admissions[0]!=3||walks[0]!=5)
            throw new AssertionError("layer compatibility failed to isolate callback/query ownership");
        if(io.combatturbo.agent.VersionProfile.current().isRc10()){
            // No certified RC10 texture binding: the production render patches are skipped.
            trusted[0]=true; if(!LegacyScopes.enterFlameScope())throw new AssertionError("mock scope unavailable");
            try{FlameHooks.textureBarrier(new Object());if(strip(0))throw new AssertionError("unknown texture incorrectly retained baseline");}
            finally{LegacyScopes.exitFlameScope();RenderBatch.exitPass();}
            System.out.println("PASS RC10 offline flame math/ordering, 50 strips, layer isolation, unsupported texture fail-open");return;
        }
        var texture=Class.forName("com.fs.graphics.Object").getConstructor(int.class,int.class).newInstance(3553,42);
        trusted[0]=true;
        if(!LegacyScopes.enterFlameScope())throw new AssertionError("paired flame not admitted");
        try {
            if(!strip(0))throw new AssertionError("first strip denied");
            FlameHooks.flushBeforeTransform();
            if(draws[0]!=4)throw new AssertionError("first draw crossed matrix boundary");
            FlameHooks.textureBarrier(texture);
            if(!strip(0))throw new AssertionError("exact bind discarded fresh admission");
            FlameHooks.flushBeforeTransform();
            FlameHooks.textureBarrier(new Object());
            if(strip(0))throw new AssertionError("unknown bind receiver retained baseline");
        } finally {LegacyScopes.exitFlameScope();}
        if(draws[0]!=5||admissions[0]!=4||walks[0]!=6)
            throw new AssertionError("paired scope expected exactly one admit/walk, two draws");
        int token=-1;
        for(int i=0;i<10;i++){
            token=LegacyScopes.enterFlameScope(token);
            try {if(token!=2||!strip(i))throw new AssertionError("fixture repeated slot rejected");}
            finally {LegacyScopes.exitFlameScope();}
        }
        RenderBatch.barrierBeforeOpaque();
        try {
            int denied=LegacyScopes.enterFlameScope(token);
            try {if(denied==2||strip(0))throw new AssertionError("stored permit bypassed hard opaque guard");}
            finally {LegacyScopes.exitFlameScope();}
        } finally {RenderBatch.barrierAfterOpaque();RenderBatch.exitPass();}
        if(draws[0]!=15||admissions[0]!=14||walks[0]!=7)
            throw new AssertionError("ten repeated slots must use ten fresh native admits with a single caller-chain check");
        System.out.println("FlameMockTest: 50 strips / 100 quads / 400 vertices → one ordered draw, final UV/color and opaque barriers preserved; paired native bind/matrix segments: one admission, two draws; ten slots: one stack check + ten fresh admissions");
    }
    private static boolean strip(int base) {
        var s=FlameHooks.prepare(BLUE); if(s==null) return false;
        FlameHooks.glTranslatef(base,0,0,s);
        int[] alpha={-1,493,0};
        for(int j=0;j<3;j++){
            FlameHooks.color(BLUE,alpha[j],s);
            FlameHooks.glTexCoord2f(j,0,s); FlameHooks.glVertex2f(j,0,s);
            FlameHooks.glTexCoord2f(j,1,s); FlameHooks.glVertex2f(j,1,s);
        }
        return FlameHooks.commit(s);
    }
}








