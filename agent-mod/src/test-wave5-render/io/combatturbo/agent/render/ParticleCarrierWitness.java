package io.combatturbo.agent.render;

import java.awt.Color;
import java.nio.ByteBuffer;
import java.util.*;
import java.lang.reflect.InvocationTargetException;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class ParticleCarrierWitness {
    private static final String BASE=ParticlePatch.BASE.replace('/','.'),
        GROUP=ParticlePatch.GROUP.replace('/','.'), GENERIC=ParticlePatch.GENERIC.replace('/','.'),
        SMOKE=ParticlePatch.SMOKE.replace('/','.'), TEX="com.fs.graphics.Object";
    public static final class GL {
        static int matrix, texture, nativeQuads;
        static boolean blend, textureOn;
        public static void glPushMatrix(){matrix++;}
        public static void glPopMatrix(){matrix--;}
        public static void glTranslatef(float x,float y,float z){}
        public static void glRotatef(float a,float x,float y,float z){}
        public static void glBindTexture(int t,int id){texture=id;}
        public static void glEnable(int c){if(c==3553)textureOn=true;else if(c==3042)blend=true;}
        public static void glDisable(int c){if(c==3553)textureOn=false;else if(c==3042)blend=false;}
        public static void glBlendFunc(int s,int d){}
        public static void glColor4ub(byte r,byte g,byte b,byte a){}
        public static void glBegin(int mode){if(mode!=7)throw new AssertionError();nativeQuads++;}
        public static void glEnd(){}
        public static void glTexCoord2f(float u,float v){}
        public static void glVertex2f(float x,float y){}
    }
    private static final class Capture implements RenderBatch.Driver {
        int admits,flushes,quads;
        boolean smoke;
        public Object context(){return this;}
        public String admit(Object c){admits++;return null;}
        public void draw(RenderBatch.State s,ByteBuffer b){
            flushes++;
            if(GL.matrix!=1||!GL.blend||!GL.textureOn||GL.texture!=417)
                throw new AssertionError("flush outside group matrix/native batch state");
            if(s.kind!=3||s.texture!=417||s.src!=770||s.dst!=771)throw new AssertionError("draw state");
            int rgba=0x1223447f;
            while(b.hasRemaining()){
                int n=quads++;
                int i=smoke?n-128:n/2, q=smoke?0:n%2;
                double a=(i%37)*Math.PI/18;
                for(int k=0;k<4;k++){
                    double u=-4+q+(k>=2?8:0),v=-3+((k==1||k==2)?6:0);
                    // The smoke fixture uses square 8x8; its y offset is -4, not -3.
                    if(smoke)v=-4+((k==1||k==2)?8:0);
                    near(b.getFloat(),i+Math.cos(a)*u-Math.sin(a)*v,0.00002);
                    near(b.getFloat(),-i+Math.sin(a)*u+Math.cos(a)*v,0.00002);
                    near(b.getFloat(),k>=2?(smoke?1:.75):0,0);
                    near(b.getFloat(),(k==1||k==2)?(smoke?1:.5):0,0);
                    int c=0;for(int j=0;j<4;j++)c=(c<<8)|(b.get()&255);
                    if(c!=rgba)throw new AssertionError("rgba "+Integer.toHexString(c));
                }
            }
            if(s.lastU!=(smoke?1f:.75f)||s.lastV!=0||s.lastColor!=rgba)throw new AssertionError("current state");
        }
    }
    static void near(double a,double b,double tol){if(!(Math.abs(a-b)<=tol))throw new AssertionError(a+" != "+b);}
    private static void field(Class<?> c,Object o,String n,Object val)throws Exception{
        var f=c.getDeclaredField(n);f.setAccessible(true);f.set(o,val);
    }
    private static byte[] mockGl(byte[] raw){
        var node=new ClassNode();new ClassReader(raw).accept(node,0);
        String gl=GL.class.getName().replace('.','/');
        for(var m:node.methods)for(var i:m.instructions)
            if(i instanceof MethodInsnNode x&&x.owner.equals("org/lwjgl/opengl/GL11"))x.owner=gl;
        var w=new ClassWriter(0);node.accept(w);return w.toByteArray();
    }
    public static void run(ClassLoader jars,Map<String,byte[]> transformed)throws Exception{
        var classes=Set.of(GROUP,GENERIC,SMOKE,TEX,BASE);
        var loader=new ClassLoader(jars){
            @Override protected Class<?> loadClass(String n,boolean resolve)throws ClassNotFoundException{
                if(!classes.contains(n))return super.loadClass(n,resolve);
                synchronized(getClassLoadingLock(n)){
                    var c=findLoadedClass(n);
                    if(c==null){
                        String path=n.replace('.','/');
                        byte[] bytes=transformed.get(path);
                        if(bytes==null)try(var r=jars.getResourceAsStream(path+".class")){bytes=r.readAllBytes();}
                        catch(java.io.IOException e){throw new ClassNotFoundException(n,e);}
                        bytes=mockGl(bytes);c=defineClass(n,bytes,0,bytes.length);
                    }
                    if(resolve)resolveClass(c);return c;
                }
            }
        };
        var group=loader.loadClass(GROUP);var base=loader.loadClass(BASE);
        var gen=loader.loadClass(GENERIC);var smoke=loader.loadClass(SMOKE);var tex=loader.loadClass(TEX);
        Object texture=tex.getConstructor(int.class,int.class).newInstance(3553,417);
        var add=group.getMethod("add",base);var setPos=base.getMethod("setPos",float.class,float.class);
        var setAngle=base.getMethod("setAngle",float.class);var bright=base.getMethod("setBrightnessOverride",float.class);
        var render=group.getMethod("render",float.class,float.class);
        var genericGroup=group.getConstructor().newInstance();
        var smokeGroup=group.getConstructor().newInstance();
        field(smoke,null,"texture",texture);
        for(int i=0;i<64;i++){
            Object generic=gen.getConstructor(tex,float.class,float.class,float.class).newInstance(texture,8f,8f,0f);
            gen.getMethod("setSize",float.class,float.class).invoke(generic,8f,6f);
            gen.getMethod("setRenderCount",int.class).invoke(generic,2);
            field(gen,generic,"tw",.75f);field(gen,generic,"th",.5f);
            var c=new Color(0x12,0x23,0x44,255);field(gen,generic,"color",c);
            Object detailed=smoke.getConstructor(Color.class,float.class,float.class).newInstance(c,8f,8f);
            for(Object p:List.of(generic,detailed)){
                setPos.invoke(p,(float)i,-(float)i);setAngle.invoke(p,(float)(i%37)*10);bright.invoke(p,.5f);
            }
            add.invoke(genericGroup,generic);add.invoke(smokeGroup,detailed);
        }
        Capture d=new Capture();RenderBatch.testDriver(d);
        RenderBatch.enterPass();
        try{
            ParticleHooks.authorize(genericGroup);render.invoke(genericGroup,20f,40f);ParticleHooks.revoke();
            if(d.flushes!=1||d.quads!=128||GL.matrix!=0||GL.textureOn||!GL.blend)throw new AssertionError("generic group");
            d.smoke=true;
            ParticleHooks.authorize(smokeGroup);render.invoke(smokeGroup,1f,2f);ParticleHooks.revoke();
            if(d.flushes!=2||d.quads!=192||d.admits!=1||GL.matrix!=0||GL.textureOn||GL.nativeQuads!=0)
                throw new AssertionError("smoke group");
            // An exact but different carrier must use the original group draw after flushing.
            var mixed=group.getConstructor().newInstance();
            var genItems=(List<?>)group.getMethod("getParticles").invoke(genericGroup);
            var smokeItems=(List<?>)group.getMethod("getParticles").invoke(smokeGroup);
            add.invoke(mixed,genItems.get(0));add.invoke(mixed,smokeItems.get(0));
            d.quads=0;d.smoke=false;
            ParticleHooks.authorize(mixed);render.invoke(mixed,0f,0f);ParticleHooks.revoke();
            if(d.flushes!=3||d.quads!=2||GL.nativeQuads!=1||!RenderBatch.inPass())throw new AssertionError("mixed class fallback");
            // A null particle exercises the same opaque guard as an unknown subclass, then throws
            // in the game's unchanged invokevirtual. Pending known quads must flush before it.
            var mine=group.getConstructor().newInstance();
            var items=(List<?>)group.getMethod("getParticles").invoke(smokeGroup);
            add.invoke(mine,items.get(0));add.invoke(mine,new Object[]{null});
            ParticleHooks.authorize(mine);d.quads=128;d.smoke=true;
            try{render.invoke(mine,0f,0f);throw new AssertionError("null receiver accepted");}
            catch(InvocationTargetException e){if(!(e.getCause() instanceof NullPointerException))throw e;}
            finally{ParticleHooks.revoke();}
            if(d.flushes!=4||!RenderBatch.inPass()||RenderBatch.active())throw new AssertionError("opaque cleanup");
        }finally{
            RenderBatch.exitPass();
            GL.matrix=GL.texture=GL.nativeQuads=0;GL.blend=GL.textureOn=false;
        }
        System.out.println("Real RC8 particle carriers: 64 Generic x2 + 64 smoke -> 2 draws; 1 admit; 768 vertices within 0.00002 world units, UV/RGBA exact; mixed class vanilla fallback and opaque exception flush & cleanup passed");
    }
}

