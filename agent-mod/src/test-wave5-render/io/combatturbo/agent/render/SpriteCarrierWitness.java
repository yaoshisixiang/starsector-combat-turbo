package io.combatturbo.agent.render;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import java.awt.Color;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;

public final class SpriteCarrierWitness {
    private static final String CARRIER="com.fs.starfarer.renderers.if", SPRITE="com.fs.graphics.Sprite", TEXTURE="com.fs.graphics.Object",
        JITTER="com.fs.starfarer.renderers.JitterRenderer", OFFSETS="com.fs.starfarer.renderers.O";
    private static final class Mock implements RenderBatch.Driver {
        final Object ctx=new Object();
        int calls;
        public Object context(){return ctx;}
        public String admit(Object c){return null;}
        public void draw(RenderBatch.State s,ByteBuffer b) {
            calls++;
            if(b.remaining()!=160||s.texture!=417||s.src!=770||s.dst!=1||!s.clamp)
                throw new AssertionError("incorrect draw state/size");
            for(int i=0;i<8;i++){
                float x=b.getFloat(),y=b.getFloat(),u=b.getFloat(),v=b.getFloat();
                int rgb=b.getInt();
                int expected=i<4?0x311E140A:(calls%2==1?0x7FFFFFFF:0x3FFFFFFF);
                if(rgb!=expected)throw new AssertionError("color "+Integer.toHexString(rgb));
                float width=i<4?(calls%2==1?40:32):(calls%2==1?13.6f:9f);
                near(12 + (i%4>=2?width/2:-width/2),x);
                near(18 + (i%4==1||i%4==2?width/2:-width/2),y);
                near(i%4>=2?.875f:.125f,u);near(i%4==1||i%4==2?.75f:.25f,v);
            }
            near(.875f,s.lastU);near(.25f,s.lastV);
        }
        private void near(float a,float b){if(Math.abs(a-b)>0.00002f)throw new AssertionError(a+" != "+b);}
    }
    private static byte[] fixtureCtor(byte[] raw) {
        // The real method under test stays unchanged. Only the constructor is replaced because
        // it normally loads a PNG through the game's OpenGL resource manager.
        ClassNode n=new ClassNode();new ClassReader(raw).accept(n,0);
        for(var m:n.methods)if(m.name.equals("<init>")){
            m.instructions.clear();
            m.instructions.add(new VarInsnNode(ALOAD,0));
            m.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/lang/Object","<init>","()V",false));
            m.instructions.add(new InsnNode(RETURN));m.tryCatchBlocks.clear();m.localVariables=null;
        }
        var w=new ClassWriter(0);n.accept(w);return w.toByteArray();
    }
    private static byte[] fixtureOffsetLoop(byte[] raw){
        // Reflection resolves all method descriptors, including an unrelated UI class that strict
        // JVMs reject. Keep the exact transformed method body and omit only unrelated methods.
        ClassNode n=new ClassNode();new ClassReader(raw).accept(n,0);
        n.methods.removeIf(m->!(m.name.equals("o00000")&&m.desc.equals("(Lcom/fs/graphics/Sprite;FFF)V")));
        var w=new ClassWriter(0);n.accept(w);return w.toByteArray();
    }
    private static void set(Object target,String name,Object val)throws Exception {
        var f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,val);
    }
    private static byte[] throwingSprite(){
        var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V17,ACC_PUBLIC,"fixture/ThrowingSprite",null,"com/fs/graphics/Sprite",null);
        var c=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);c.visitCode();c.visitVarInsn(ALOAD,0);
        c.visitMethodInsn(INVOKESPECIAL,"com/fs/graphics/Sprite","<init>","()V",false);
        c.visitInsn(RETURN);c.visitMaxs(0,0);c.visitEnd();
        var m=w.visitMethod(ACC_PUBLIC,"renderAtCenter","(FF)V",null,null);m.visitCode();
        m.visitTypeInsn(NEW,"java/lang/IllegalStateException");m.visitInsn(DUP);m.visitLdcInsn("fixture opaque Sprite");
        m.visitMethodInsn(INVOKESPECIAL,"java/lang/IllegalStateException","<init>","(Ljava/lang/String;)V",false);
        m.visitInsn(ATHROW);m.visitMaxs(0,0);m.visitEnd();w.visitEnd();return w.toByteArray();
    }
    public static void run(ClassLoader jars,Map<String,byte[]> transformed)throws Exception {
        var l=new ClassLoader(jars){
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
                if(!Set.of(CARRIER,SPRITE,TEXTURE,JITTER,OFFSETS,"fixture.ThrowingSprite").contains(name))return super.loadClass(name,resolve);
                synchronized(getClassLoadingLock(name)){
                    Class<?> c=findLoadedClass(name);
                    if(c==null){
                        byte[] data=name.equals("fixture.ThrowingSprite")?throwingSprite():transformed.get(name.replace('.','/'));
                        if(data==null)try(var r=jars.getResourceAsStream(name.replace('.','/')+".class")){data=r.readAllBytes();}
                        catch(java.io.IOException e){throw new ClassNotFoundException(name,e);}
                        if(name.equals(CARRIER))data=fixtureCtor(data);
                        if(name.equals(OFFSETS))data=fixtureOffsetLoop(data);
                        c=defineClass(name,data,0,data.length);
                    }
                    if(resolve)resolveClass(c);return c;
                }
            }
        };
        Class<?> carrier=l.loadClass(CARRIER), sprite=l.loadClass(SPRITE), tex=l.loadClass(TEXTURE);
        Object c=carrier.getConstructor(float.class,float.class,Color.class).newInstance(0,0,null);
        Object s=sprite.getConstructor().newInstance();
        set(s,"texture",tex.getConstructor(int.class,int.class).newInstance(3553,417));
        set(s,"texX",.125f);set(s,"texY",.25f);set(s,"texWidth",.75f);set(s,"texHeight",.5f);
        set(s,"texClamp",true);set(s,"blendDest",1);
        set(c,"super",16f);set(c,"String",9f);
        for(var f:carrier.getDeclaredFields()){
            f.setAccessible(true);
            if(f.getType()==sprite)f.set(c,s);
            if(f.getType()==Color.class)f.set(c,new Color(10,20,30,99));
            if(f.getType()==float.class&&!Set.of("super","String").contains(f.getName()))f.setFloat(c,1);
        }
        var d=new Mock();RenderBatch.testDriver(d);RenderBatch.enterPass();
        var draw=carrier.getMethod("super",float.class,float.class,float.class,boolean.class);
        draw.invoke(c,12f,18f,.5f,true);draw.invoke(c,12f,18f,.5f,false);
        if(d.calls!=2||RenderBatch.active())throw new AssertionError("merged scope/cleanup");
        var field=Arrays.stream(carrier.getDeclaredFields()).filter(f->f.getType()==sprite).findFirst().orElseThrow();
        field.setAccessible(true);field.set(c,l.loadClass("fixture.ThrowingSprite").getConstructor().newInstance());
        try {draw.invoke(c,12f,18f,.5f,true);throw new AssertionError("expected opaque exception");}
        catch (InvocationTargetException e){if(!"fixture opaque Sprite".equals(e.getCause().getMessage()))throw e;}
        if(d.calls!=2||RenderBatch.active())throw new AssertionError("opaque draw or cleanup");
        field.set(c,s);draw.invoke(c,12f,18f,.5f,true);
        if(d.calls!=3||RenderBatch.active())throw new AssertionError("scope not reusable after opaque exception");
        RenderBatch.exitPass();
        checkLoops(l,sprite,s);
        System.out.println("Real hit-glow carrier: 2+2 -> 1+1 draw; texture, clamp, UV and alpha match; opaque subclass exception preserves cleanup");
    }
    private static void checkLoops(ClassLoader l,Class<?> sprite,Object s)throws Exception{
        class Batch implements RenderBatch.Driver{
            int draws,quads;
            public Object context(){return this;}
            public String admit(Object c){return null;}
            public void draw(RenderBatch.State state,ByteBuffer b){
                draws++;quads+=b.remaining()/80;
                float[] corners={b.getFloat(),b.getFloat()};
                float x=draws==1?16:draws==2?12:20, y=draws==1?26:draws==2?22:30;
                if(corners[0]!=x||corners[1]!=y)throw new AssertionError(Arrays.toString(corners));
            }
        }
        sprite.getMethod("setSize",float.class,float.class).invoke(s,8f,8f);
        sprite.getMethod("setAngle",float.class).invoke(s,0f);
        var b=new Batch();RenderBatch.testDriver(b);
        RenderBatch.enterPass();RenderBatch.beforeLayer();
        try{
            l.loadClass(JITTER).getMethod("renderWithJitter",sprite,float.class,float.class,float.class,int.class)
                .invoke(null,s,20f,30f,0f,50);
            var offsets=l.loadClass(OFFSETS).getDeclaredMethod("o00000",sprite,float.class,float.class,float.class);
            offsets.setAccessible(true);offsets.invoke(null,s,20f,30f,4f);
            SpriteHooks.enterWorldScope();
            try{
                SpriteHooks.guardedReceiver(s,sprite,true);sprite.getMethod("render",float.class,float.class).invoke(s,20f,30f);
            }finally{SpriteHooks.exitWorldScope();}
            if(b.draws!=3||b.quads!=59)throw new AssertionError("world sprite merged topology");
        }finally{RenderBatch.afterLayer();RenderBatch.exitPass();}
        System.out.println("Real RC8 Sprite world loops: 50 jitter draws -> 1, 8 offset draws -> 1; direct render(FF) exact corner");
    }
}