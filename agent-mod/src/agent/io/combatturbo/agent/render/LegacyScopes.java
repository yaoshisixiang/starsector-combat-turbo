package io.combatturbo.agent.render;

/** Narrow compatibility loops use fresh native state. Flame's caller-chain
 * decision is local to one verified G method invocation, never a shared permit. */
public final class LegacyScopes {
    private LegacyScopes() {}
    private static final boolean FLAMES=enabled("combatturbo.render.legacyScopes");
    private static final boolean SPRITES=enabled("combatturbo.render.legacySpriteScopes");
    private static boolean enabled(String property) {return Boolean.parseBoolean(System.getProperty(property,"true"));}
    private static final ThreadLocal<Frame> LOCAL=ThreadLocal.withInitial(Frame::new);
    private static final class Frame {
        int depth, opaque, layerDepth;
        boolean opened;
    }
    // -1 unknown, 0 denied, 1 trusted but GL not admitted, 2 trusted and active.
    public static int enterFlameScope(int prior){return enter(FLAMES,prior);}
    static boolean enterFlameScope(){return enterFlameScope(-1)==2;}
    public static void exitFlameScope(){exit(FLAMES);}
    public static void enterScope(){enter(SPRITES,-1);}
    public static void exitScope(){exit(SPRITES);}
    private static int enter(boolean enabled,int prior) {
        int trust=prior==2?1:prior;
        if(!enabled){RenderBatch.barrierBeforeOpaque();return trust;}
        var f=LOCAL.get();
        if(f.depth++!=0){block(f);return trust;}
        var s=RenderBatch.state();
        f.opened=false;
        if(s.pass!=1||!s.world||s.scope!=0||s.opaque!=s.layerDepth){block(f);return trust;}
        try {
            if(trust<0)trust=trusted(s)?1:0;
            if(trust==0){RenderBatch.barrierBeforeOpaque();return trust;}
            RenderBatch.flush();
            f.opaque=s.opaque;f.layerDepth=s.layerDepth;
            invalidate(s);
            s.opaque=s.layerDepth=0;
            f.opened=true;
            s.legacyCheck=true;
            try {RenderBatch.enterScope();}
            catch(RuntimeException|Error ex){restore(s,f);throw ex;}
            finally{s.legacyCheck=false;}
            return RenderBatch.active()?2:1;
        } catch(RuntimeException|Error ex){f.depth--;throw ex;}
    }
    private static void block(Frame f) {
        try{RenderBatch.barrierBeforeOpaque();}
        catch(RuntimeException|Error ex){f.depth--;throw ex;}
    }
    private static void exit(boolean enabled) {
        if(!enabled){RenderBatch.barrierAfterOpaque();return;}
        var f=LOCAL.get();
        if(--f.depth!=0||!f.opened){RenderBatch.barrierAfterOpaque();return;}
        var s=RenderBatch.state();
        try {RenderBatch.exitScope();}
        finally {restore(s,f);}
    }
    private static boolean trusted(RenderBatch.State s) {
        try{RenderBatch.noteLegacyWorldCheck();return s.driver.worldPass();}
        catch(RuntimeException|LinkageError ex){return false;}
    }
    private static void invalidate(RenderBatch.State s) {
        s.checked=s.admitted=false;s.context=null;
    }
    private static void restore(RenderBatch.State s,Frame f) {
        invalidate(s);
        s.scope=0;s.opaque=f.opaque;s.layerDepth=f.layerDepth;
        f.opened=false;
    }
}
