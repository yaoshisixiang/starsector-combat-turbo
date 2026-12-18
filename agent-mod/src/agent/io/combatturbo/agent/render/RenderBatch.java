package io.combatturbo.agent.render;

import java.nio.*;
import java.util.concurrent.atomic.*;
import java.util.logging.Logger;

/** Admission lifetime and geometry lifetime deliberately differ: a scope never carries buffered
 * vertices across parent matrix changes, but sibling scopes in an audited pass reuse its baseline. */
public final class RenderBatch {
    private RenderBatch() {}
    static final int STRIDE=20, BYTES=4096*4*STRIDE;
    static final boolean TELEMETRY=Boolean.getBoolean("combatturbo.render.telemetry");
    private static final long[] total=new long[13];
    private static final AtomicBoolean logged=new AtomicBoolean();
    private static volatile String fallback="none";
    static {
        if(TELEMETRY) Runtime.getRuntime().addShutdownHook(new Thread(()->{
            synchronized(total){long n=total[2];
                System.err.printf("[CombatTurbo/render] spritesBatched=%d flamesBatched=%d flushes=%d vboBytesUploaded=%d bypassedOpaque=%d bypassedMismatch=%d avgBatchLen=%.2f fallbackReason=%s admitCalls=%d vboOrphans=%d particlesBatched=%d passWorldChecks=%d legacyWorldChecks=%d legacyAdmitCalls=%d%n",
                    total[0],total[1],n,total[3],total[4],total[5],n==0?0d:(double)total[6]/n,fallback,total[7],total[8],total[9],total[10],total[11],total[12]);}
        },"combat-turbo-render-summary"));
    }
    interface Driver {
        Object context() throws Throwable;
        default boolean worldPass(){return true;}
        String admit(Object context) throws Throwable;
        void draw(State s,ByteBuffer data) throws Throwable;
    }
    static final class State {
        Driver driver; Object context;
        ByteBuffer data; int pass,scope,opaque,used,reserved,kind,texture,src,dst;
        int entryOpaque,layerDepth,entryLayer; int[] nesting;
        float lastU,lastV; int lastColor; boolean clamp,admitted,checked,world,legacyCheck;
        final long[] stats=TELEMETRY?new long[13]:null;
        State(Driver d){driver=d;}
    }
    private static final ThreadLocal<State> LOCAL=ThreadLocal.withInitial(()->new State(new GlBridge()));
    private static volatile Thread owner;
    private static State primary;
    static State state(){
        Thread t=Thread.currentThread(); if(owner==t)return primary;
        State s=LOCAL.get();
        if(owner==null)synchronized(RenderBatch.class){if(owner==null){primary=s;owner=t;}}
        return s;
    }
    static void testDriver(Driver driver){State s=new State(driver);LOCAL.set(s);if(owner==Thread.currentThread())primary=s;}
    static void reason(String r){
        fallback=r;
        if(logged.compareAndSet(false,true)) Logger.getLogger("CombatTurbo").info("Render batch vanilla fallback: "+r);
    }
    static void noteLegacyWorldCheck(){if(TELEMETRY)state().stats[11]++;}
    static void noteOrphan(){if(TELEMETRY)state().stats[8]++;}
    private static void invalidate(State s){s.checked=false;s.admitted=false;s.context=null;}
    public static boolean beforeCarrier(Object obj,Class<?> expected){
        if(ParticleHooks.patchedCarrier(obj,expected))return true;
        barrierBeforeOpaque();return false;
    }
    public static void afterCarrier(boolean allowed){if(!allowed)barrierAfterOpaque();}
    public static boolean inPass(){State s=state();return s.pass==1&&s.world&&s.opaque==0;}
    public static void enterPass(){
        State s=state();
        if(s.pass!=0){
            flush(); int i=(s.pass-1)*3;
            if(s.nesting==null||s.nesting.length<i+3)s.nesting=s.nesting==null?new int[12]:java.util.Arrays.copyOf(s.nesting,Math.max(i+3,s.nesting.length*2));
            s.nesting[i]=s.opaque;s.nesting[i+1]=s.layerDepth;s.nesting[i+2]=s.scope;
            s.pass++;invalidate(s);return;
        }
        s.pass=1;
        s.entryLayer=s.layerDepth;s.entryOpaque=s.opaque;invalidate(s);
        try{if(TELEMETRY&&s.opaque==0)s.stats[10]++;s.world=s.opaque==0&&s.driver.worldPass();}
        catch(RuntimeException|LinkageError ex){s.world=false;reason("world pass unavailable");}
    }
    public static void exitPass(){
        State s=state(); if(s.pass==0)return;
        try{flush();}finally{
            invalidate(s);
            if(--s.pass==0){s.world=false;s.opaque=s.entryOpaque;s.layerDepth=s.entryLayer;s.scope=0;
                if(TELEMETRY)synchronized(total){for(int i=0;i<total.length;i++){total[i]+=s.stats[i];s.stats[i]=0;}}}else{int i=(s.pass-1)*3;s.opaque=s.nesting[i];s.layerDepth=s.nesting[i+1];s.scope=s.nesting[i+2];}
        }
    }
    private static void admit(State s) {
        if(s.checked||!inPass())return;
        s.checked=true;
        try{
            if(Boolean.getBoolean("combatturbo.render.forceNoVBO")){reason("forceNoVBO");return;}
            Object c=s.driver.context(); if(c==null){reason("no GL context");return;}
            s.context=c;if(TELEMETRY){s.stats[7]++;if(s.legacyCheck)s.stats[12]++;}String why=s.driver.admit(c);
            if(why!=null){if(TELEMETRY)s.stats[5]++;reason(why);return;}
            if(s.data==null)s.data=ByteBuffer.allocateDirect(BYTES).order(ByteOrder.nativeOrder());
            s.admitted=true;
        }catch(LinkageError|Exception e){reason(e.getClass().getSimpleName());}
         catch(Throwable t){throw unchecked(t);}
    }
    public static void enterScope(){
        State s=state();flush();s.scope++;
        if(!inPass()){if(TELEMETRY&&s.pass!=0)s.stats[4]++;return;}
        admit(s);
    }
    public static void exitScope(){State s=state();try{flush();}finally{if(s.scope>0)s.scope--;}}
    public static boolean active(){State s=state();return s.admitted&&s.opaque==0&&s.pass==1&&s.scope>0;}
    public static void barrierBeforeOpaque(){State s=state();flush();invalidate(s);s.opaque++;}
    public static void barrierAfterOpaque(){State s=state();if(s.opaque>0)s.opaque--;invalidate(s);}
    public static void beforeLayer(){barrierBeforeOpaque();state().layerDepth++;}
    public static void afterLayer(){State s=state();if(s.layerDepth>0)s.layerDepth--;barrierAfterOpaque();}
    public static boolean sprite(int tex,int src,int dst,boolean clamp){return reserve(1,1,tex,src,dst,clamp);}
    public static boolean flame(int quads){return reserve(2,quads,0,0,0,false);}
    public static boolean particle(int tex,int src,int dst){return reserve(3,1,tex,src,dst,false);}
    private static boolean reserve(int kind,int n,int tex,int src,int dst,boolean clamp){
        State s=state();if(!active()||n<=0||n>BYTES/(4*STRIDE))return false;
        if(s.reserved!=0)throw new IllegalStateException("unfinished render primitive");
        if(s.used!=0&&(s.kind!=kind||s.texture!=tex||s.src!=src||s.dst!=dst||s.clamp!=clamp||s.used+4*n*STRIDE>s.data.capacity()))flush();
        if(!active())return false;
        s.kind=kind;s.texture=tex;s.src=src;s.dst=dst;s.clamp=clamp;s.reserved=s.used+4*n*STRIDE;
        return true;
    }
    public static void vertex(float x,float y,float u,float v,int rgba){
        ByteBuffer b=state().data;
        b.putFloat(x).putFloat(y).putFloat(u).putFloat(v).put((byte)(rgba>>>24)).put((byte)(rgba>>>16)).put((byte)(rgba>>>8)).put((byte)rgba);
    }
    public static void post(float u,float v,int rgba){
        State s=state();if(s.reserved!=s.data.position()||s.reserved==0)throw new IllegalStateException("incomplete quad");
        s.lastU=u;s.lastV=v;s.lastColor=rgba;s.used=s.reserved;s.reserved=0;
        if(TELEMETRY)s.stats[s.kind==3?9:s.kind-1]++;
    }
    public static void flush(){
        State s=state(); if(s.reserved!=0){s.data.position(s.used);s.reserved=0;}
        if(s.used==0)return;
        try{
            if(s.driver.context()!=s.context){invalidate(s);reason("context changed before draw");return;}
            s.data.limit(s.used).position(0);s.driver.draw(s,s.data);
            if(TELEMETRY){s.stats[2]++;s.stats[3]+=s.used;s.stats[6]+=s.used/(4*STRIDE);}
        }catch(Throwable e){invalidate(s);throw unchecked(e);}
        finally{s.data.clear();s.used=0;}
    }
    static RuntimeException unchecked(Throwable t){if(t instanceof Error e)throw e;return t instanceof RuntimeException r?r:new IllegalStateException(t);}
}