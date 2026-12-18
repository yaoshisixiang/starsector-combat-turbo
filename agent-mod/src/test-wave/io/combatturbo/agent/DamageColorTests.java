package io.combatturbo.agent;

import java.awt.Color;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.DamageColorCachePatch.*;

/** Real input classfiles are verified whole; standalone differential executes their actual RGBA
 * block (including jumps and stores) with no game initialization or particle renderer. */
public final class DamageColorTests {
    private static final float[] EDGE = {-50f,-1.01f,-1f,Math.nextUp(-1f),-0f,0f,.5f,100.7f,
        101.6f,254.9f,255f,256f,500f,Float.NaN,Float.intBitsToFloat(0xffa00001),
        Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.MAX_VALUE,-Float.MAX_VALUE};

    public static void main(String[] args) throws Exception {
        var loader=ClassLoader.getSystemClassLoader();
        var patch=new DamageColorCachePatch();
        var cfg=new Config(new Properties());
        var engine=new PatchEngine(cfg,List.of(patch));
        try(var jar=new JarFile(Path.of(args[0]).resolve("starfarer_obf.jar").toFile())){
            for(String name:List.of(BURST,VersionProfile.detect(loader).isRc10()?SPARK_RC10:SPARK,TRAIL)){
                byte[] original;
                try(var in=jar.getInputStream(jar.getJarEntry(name+".class"))){original=in.readAllBytes();}
                var origin=BytecodeChecks.read(original);
                var site=locate(origin,false);
                check(site!=null,"not matched "+name);
                var changed=engine.transform(loader,name,null,null,original);
                check(changed!=null,"transform failed "+name);
                var output=BytecodeChecks.verify(original,changed,new Hierarchy(loader,origin));
                var replacement=locate(output,true);
                check(replacement!=null,"bad postcondition");
                check(engine.transform(loader,name,null,null,changed)==null,"idempotence");

                var originalMethod=extract(name,site);
                var rewrittenMethod=extract(name,replacement);
                var random=new Random(7);
                int count=0;
                for(Color from:List.of(new Color(28,94,178,255),new Color(250,2,33,17),
                        new Color(0,255,0,0),new OddColor())){
                    for(float a:EDGE){compare(originalMethod,rewrittenMethod,from,a);count++;}
                    for(int k=0;k<20000;k++){
                        float a=k%2==0?Float.intBitsToFloat(random.nextInt()):random.nextFloat()*257f-1f;
                        compare(originalMethod,rewrittenMethod,from,a);count++;
                    }
                }
                // Color whose virtual getter throws, and null input: original order preserved.
                if(name.equals(TRAIL)){
                    compare(originalMethod,rewrittenMethod,null,0.5f);
                    compare(originalMethod,rewrittenMethod,new Color(1) {
                        @Override public int getGreen(){throw new IllegalStateException("green");}
                    },0.5f);
                    count+=2;
                }

                for(int kind=0;kind<3;kind++){
                    var drift=BytecodeChecks.read(original);
                    var d=locate(drift,false);
                    if(kind==0) d.method().instructions.set(d.instructions().get(d.start()+2),new InsnNode(d.instructions().get(d.start()+2).getOpcode()==FCMPG?FCMPL:FCMPG));
                    else if(kind==1) d.method().instructions.set(d.instructions().get(d.allocation()+1),new InsnNode(NOP));
                    else d.method().instructions.set(d.instructions().get(d.constructor()-1),new InsnNode(NOP));
                    var w=new ClassWriter(0);drift.accept(w);byte[] fixture=w.toByteArray(), snapshot=fixture.clone();
                    check(new PatchEngine(cfg,List.of(patch)).transform(loader,name,null,null,fixture)==null && Arrays.equals(fixture,snapshot),"drift not byte-identical");
                    check(TurboRuntime.entry(patch.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"drift state");
                }
                var off=new Properties();
                off.setProperty("patch.damage-color-cache.enabled","false");
                check(new PatchEngine(new Config(off),List.of(patch)).transform(loader,name,null,null,original)==null,"disabled");
                System.out.printf("PASS %s: %,d differential inputs, 3 byte-identical drift cases, dual verifier and disabled path%n",name,count);
            }
        }
    }

    private static class OddColor extends Color {
        OddColor(){super(0);}
        @Override public int getRed(){return 256;}
        @Override public int getBlue(){return -4;}
        @Override public int getAlpha(){return 255;}
    }

    private static Method extract(String owner, Site s) throws Exception {
        boolean trail=owner.equals(TRAIL);
        var cw=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
        cw.visit(V17,ACC_PUBLIC,"DamageColorSpecimen",null,"java/lang/Object",null);
        var desc="(Ljava/awt/Color;F)Ljava/awt/Color;";
        var mv=cw.visitMethod(ACC_PUBLIC|ACC_STATIC,"sample",desc,null,null);
        mv.visitCode();
        var labels=new IdentityHashMap<LabelNode,LabelNode>();
        for(var n:s.method().instructions) if(n instanceof LabelNode l)labels.put(l,new LabelNode());
        for(AbstractInsnNode n=s.instructions().get(s.start());;n=n.getNext()){
            boolean last=n==s.instructions().get(s.end()-1);
            if(n instanceof FieldInsnNode f && trail && f.owner.equals(owner)){
                // Local 0 holds the original color field value; preceding ALOAD is unchanged.
            } else if(n instanceof VarInsnNode v && trail && (v.var==7 || v.var==8)){
                new VarInsnNode(v.getOpcode(),v.var==7?1:2).accept(mv);
            } else if(n.getOpcode()>=0 || n instanceof LabelNode){
                n.clone(labels).accept(mv);
            }
            if(last)break;
        }
        if(trail){mv.visitVarInsn(ALOAD,2);mv.visitInsn(ARETURN);}
        mv.visitMaxs(0,0);mv.visitEnd();cw.visitEnd();
        class SpecLoader extends ClassLoader {
            Class<?> load(byte[] b){return defineClass(null,b,0,b.length);}
        }
        return new SpecLoader().load(cw.toByteArray()).getMethod("sample",Color.class,float.class);
    }

    private static Object outcome(Method m,Color c,float a) throws Exception {
        try {return ((Color)m.invoke(null,c,a)).getRGB();}
        catch(InvocationTargetException e){
            var cause=e.getCause();
            // Helpful NPE diagnostic depends on inlined projection local vs real field.
            return cause instanceof NullPointerException?cause.getClass():
                List.of(cause.getClass(),String.valueOf(cause.getMessage()));
        }
    }
    private static void compare(Method ref,Method changed,Color c,float a) throws Exception {
        var a1=outcome(ref,c,a);var a2=outcome(changed,c,a);
        check(a1.equals(a2),"differential mismatch alpha="+a+": "+a1+" != "+a2);
    }
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
}

