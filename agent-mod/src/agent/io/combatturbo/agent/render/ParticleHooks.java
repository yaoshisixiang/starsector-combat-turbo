package io.combatturbo.agent.render;

import java.awt.Color;
import java.lang.invoke.*;

/** Owned by an exact, authorized DynamicParticleGroup render loop. Native pre/post run untouched. */
public final class ParticleHooks {
    private ParticleHooks() {}
    private static final class Group {
        Object authorization, receiver, first;
        ClassLoader groupLoader;
        boolean preWitness;
        Class<?> particleClass;
        int texture;
        boolean entered, scoped, opaque;
    }
    private static final ThreadLocal<Group> GROUP = ThreadLocal.withInitial(Group::new);
    private static volatile Thread ownerThread;
    private static Group ownerGroup;
    private static Group group() {
        Thread t=Thread.currentThread();
        if(t==ownerThread)return ownerGroup;
        Group g=GROUP.get();
        if(ownerThread==null)synchronized(ParticleHooks.class){
            if(ownerThread==null){ownerGroup=g;ownerThread=t;}
        }
        return g;
    }
    private record Access(MethodHandle texture,Class<?> textureType) {}
    private static final Access UNKNOWN = new Access(null,null);
    private static final ClassValue<Access> PARTICLE = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> c) {
            try {
                var l=MethodHandles.privateLookupIn(c,MethodHandles.lookup());
                var f=c.getDeclaredField("texture");
                if(!f.getType().getName().equals("com.fs.graphics.Object"))return UNKNOWN;
                if(c.getName().equals("com.fs.graphics.particle.GenericTextureParticle"))
                    return new Access(l.unreflectGetter(f).asType(MethodType.methodType(Object.class,Object.class)),f.getType());
                if(c.getName().equals("com.fs.starfarer.renderers.fx.DetailedSmokeParticle"))
                    return new Access(MethodHandles.dropArguments(l.unreflectGetter(f).asType(MethodType.methodType(Object.class)),0,Object.class),f.getType());
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
            return UNKNOWN;
        }
    };
    public static void authorize(Object receiver) {
        Group g=group();
        if(!g.entered && RenderBatch.inPass() && receiver!=null
                && receiver.getClass().getName().equals("com.fs.graphics.particle.DynamicParticleGroup"))
            g.authorization=receiver;
    }
    private static final ClassValue<Boolean> PATCHED = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> c) {
            try {
                var f=c.getDeclaredField("combatTurbo$particle16");
                return f.isSynthetic()&&f.getType()==boolean.class&&f.getModifiers()==0x101a;
            }catch(NoSuchFieldException|RuntimeException|LinkageError e){return false;}
        }
    };
    public static boolean patchedCarrier(Object receiver,Class<?> expected){
        return receiver!=null&&receiver.getClass()==expected&&PATCHED.get(expected);
    }
    public static int authorizeSubgroup(Object receiver,Class<?> expected) {
        if(!RenderBatch.inPass())return 0;
        if(!patchedCarrier(receiver,expected)){RenderBatch.barrierBeforeOpaque();return 2;}
        authorize(receiver);
        return group().authorization==receiver?1:0;
    }
    public static void revokeSubgroup(int token) {
        if(token==2)RenderBatch.barrierAfterOpaque();
        if(token==1)revoke();
    }
    public static void revoke() {
        Group g=group();
        if(g.authorization!=null){
            g.authorization=null;
            // A skipped transform (or empty group) must not trust old state.
            RenderBatch.barrierBeforeOpaque();
            RenderBatch.barrierAfterOpaque();
        }
    }
    public static boolean enter(Object self,Object list) {
        Group g=group();
        if(g.entered || g.authorization!=self)return false;
        g.authorization=null;
        if(list==null||list.getClass()!=java.util.LinkedList.class)taint(g);
        g.entered=true;g.groupLoader=self.getClass().getClassLoader();
        return true;
    }
    private static void taint(Group g) {
        if(!g.opaque){RenderBatch.barrierBeforeOpaque();g.opaque=true;}
    }
    public static void beforePre(Object first,boolean owned) {
        if(!owned)return;
        Group g=group();
        if(g.opaque)return;
        if(first!=null){
            Class<?> type=first.getClass();
            Access a=type.getClassLoader()==g.groupLoader&&PATCHED.get(type)?PARTICLE.get(type):UNKNOWN;
            if(a!=UNKNOWN){
                try {
                    Object texture=(Object)a.texture.invokeExact(first);
                    g.texture=texture!=null&&texture.getClass()==a.textureType?SpriteHooks.textureId(texture):0;
                }catch(RuntimeException|LinkageError ignored){}
                 catch(Error e){throw e;}
                 catch(Throwable e){throw new IllegalStateException(e);}
                if(g.texture>0){g.particleClass=type;g.first=first;return;}
            }
        }
        taint(g);
    }
    public static void preWitness(Object self) {
        Group g=group();
        if(g.first==self)g.preWitness=true;
    }
    public static void afterPre(boolean owned) {
        if(!owned)return;
        Group g=group();
        if(!g.preWitness)taint(g);
        g.first=null;
        if(!g.opaque){RenderBatch.enterScope();g.scoped=true;}
    }
    public static void beforeDraw(Object p,boolean owned) {
        if(!owned)return;
        Group g=group();
        if(g.opaque)return;
        if(p==null||p.getClass()!=g.particleClass){taint(g);return;}
        g.receiver=p;
    }
    public static void beforePost(boolean owned) {
        if(!owned)return;
        Group g=group();g.receiver=null;
        if(g.scoped){g.scoped=false;RenderBatch.exitScope();}
    }
    public static void exit(boolean owned) {
        if(!owned)return;
        Group g=group();
        try {beforePost(true);}
        finally {
            try {if(g.opaque)RenderBatch.barrierAfterOpaque();}
            finally {g.entered=g.opaque=g.preWitness=false;g.texture=0;g.particleClass=null;g.groupLoader=null;g.first=null;}
        }
    }
    public static boolean armed(Object self) {
        Group g=group();
        boolean armed=g.receiver==self;
        if(armed)g.receiver=null;
        return armed && RenderBatch.active();
    }
    public static boolean submit(Color color,float brightness,int src,int dst,int count,
            float x,float y,float angle,float ox,float oy,float w,float h,float tw,float th) {
        Group g=group();
        if(color==null||color.getClass()!=Color.class||src!=770||(dst!=1&&dst!=771)
                ||count<=0||count>64||!Float.isFinite(x+y+angle+ox+oy+w+h+tw+th)){
            // An unknown Color can execute arbitrary code. Keep the remaining group native.
            taint(g);return false;
        }
        if(!RenderBatch.particle(g.texture,src,dst)){taint(g);return false;}
        int rgba=(color.getRGB()<<8)|((int)(color.getAlpha()*brightness)&255);
        float c=(float)Math.cos(Math.toRadians(angle)),s=(float)Math.sin(Math.toRadians(angle));
        for(int i=0;i<count;i++){
            if(i!=0 && !RenderBatch.particle(g.texture,src,dst))
                throw new IllegalStateException("particle scope became invalid mid-primitive");
            quad(x,y,c,s,ox+i,oy,w,h,tw,th,rgba);
        }
        return true;
    }
    static void quad(float x,float y,float c,float s,float ox,float oy,float w,float h,float tw,float th,int rgba) {
        float r=ox+w,t=oy+h;
        vertex(x,y,c,s,ox,oy,0,0,rgba);
        vertex(x,y,c,s,ox,t,0,th,rgba);
        vertex(x,y,c,s,r,t,tw,th,rgba);
        vertex(x,y,c,s,r,oy,tw,0,rgba);
        RenderBatch.post(tw,0,rgba);
    }
    private static void vertex(float x,float y,float c,float s,float u,float v,float tx,float ty,int rgba) {
        RenderBatch.vertex(x+(c*u-s*v),y+(s*u+c*v),tx,ty,rgba);
    }
}

