package io.combatturbo.agent;

import java.nio.file.Path;
import java.util.*;
import java.lang.reflect.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.ShapePatch.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.WaveTests.*;

public final class ThreatTests {
    public static void main(String... args)throws Throwable{
        Path core=Path.of(args[0]);
        var p=new AiThreatEvalFastloopPatch();
        byte[] in=jar(core.resolve("starfarer_obf.jar"),p.owner);
        var before=BytecodeChecks.read(in);
        var n=BytecodeChecks.read(in);
        var m=AiThreatEvalFastloopPatch.target(n);
        for(var i:m.instructions)if(i instanceof MethodInsnNode mi&&mi.owner.equals(AiThreatEvalFastloopPatch.GROUP)&&mi.name.equals("getWeapons"))mi.name="getArcs";
        ClassLoader cl=ThreatTests.class.getClassLoader();
        TurboRuntime.configure(null,"OFF",false);
        var engine=new PatchEngine(new Config(new Properties()),List.of(p));
        ok(engine.transform(cl,p.owner,null,null,bytes(n))==null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"D drift");
        String vector=AiThreatEvalFastloopPatch.VEC;
        var dependency=BytecodeChecks.read(jar(core.resolve("lwjgl_util.jar"),vector));
        var square=method(dependency,"lengthSquared","()F");
        for(var i:square.instructions)if(i.getOpcode()==FADD){square.instructions.set(i,new InsnNode(FSUB));break;}
        byte[] dependencyDrift=bytes(dependency);
        ClassLoader driftLoader=new ClassLoader(cl){
            @Override public java.io.InputStream getResourceAsStream(String name){
                return (vector+".class").equals(name)?new java.io.ByteArrayInputStream(dependencyDrift):super.getResourceAsStream(name);
            }
        };
        ok(engine.transform(driftLoader,p.owner,null,null,in)==null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL
            &&TurboRuntime.entry(p.id()).reason().contains("pure helper opcode drift"),"D dependency drift");
        byte[] out=engine.transform(cl,p.owner,null,null,in);
        ok(out!=null&&TurboRuntime.entry(p.id()).state()==TurboRuntime.State.APPLIED,TurboRuntime.snapshot());
        var after=BytecodeChecks.read(out);
        ok(p.postVerify(before,after),"class and methods preserved");
        // All pre-existing gameplay calls (including the vector normalization)
        // and their relative order must remain identical in the edited method.
        List<String> originalCalls=calls(AiThreatEvalFastloopPatch.target(before),false);
        var changed=AiThreatEvalFastloopPatch.target(after);
        ok(originalCalls.equals(calls(changed,true)),"gameplay call sequence");
        ok(engine.transform(cl,p.owner,null,null,out)==null,"ownership");
        for(int i=0;i<before.methods.size();i++)if(before.methods.get(i)!=AiThreatEvalFastloopPatch.target(before))
            ok(ops(before.methods.get(i)).size()==ops(after.methods.get(i)).size(),"unrelated opcode count");
        differential(); vectorDifferential(AiThreatEvalFastloopPatch.target(before),changed,jar(core.resolve("starfarer_obf.jar"),"com/fs/starfarer/prototype/Utils"));
        System.out.printf("PASS real D %d -> %d, APPLIED; caller + helper drift SKIPPED_STRUCTURAL; gameplay calls unchanged; 5000 loop and 10000 vector differential cases%n",in.length,out.length);
    }
    static List<String> calls(MethodNode m,boolean edited){
        var s=new ArrayList<String>();
        for(var i:m.instructions)if(i instanceof MethodInsnNode c){
            if(edited&&c.owner.equals("java/util/List")&&(c.name.equals("size")||c.name.equals("get")))continue;
            s.add(c.getOpcode()+":"+c.owner+":"+c.name+":"+c.desc);
        }
        return s;
    }
    static Method fixture(boolean edit)throws Exception{
        String cn="fixture/ThreatTailLoop";
        var c=new ClassNode();c.visit(V17,ACC_PUBLIC,cn,null,"java/lang/Object",null);
        var m=new MethodNode(ACC_PUBLIC|ACC_STATIC,"run","(Ljava/util/List;Ljava/lang/StringBuilder;)V",null,null);
        c.methods.add(m);m.maxLocals=4;
        var next=new LabelNode();var test=new LabelNode();var cast=new TypeInsnNode(CHECKCAST,"java/lang/Integer");
        var source=iface("java/util/List","iterator","()Ljava/util/Iterator;");
        var brk=new LabelNode();
        m.instructions.add(seq(ld(0),source,new VarInsnNode(ASTORE,2),new JumpInsnNode(GOTO,test),next,ld(2),
            iface("java/util/Iterator","next","()Ljava/lang/Object;"),cast,new VarInsnNode(ASTORE,3),ld(3),new JumpInsnNode(IFNULL,test),
            ld(3),new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Integer","intValue","()I",false),new IntInsnNode(BIPUSH,17),
            new JumpInsnNode(IF_ICMPEQ,brk),ld(1),ld(3),
            new MethodInsnNode(INVOKEVIRTUAL,"java/lang/StringBuilder","append","(Ljava/lang/Object;)Ljava/lang/StringBuilder;",false),new InsnNode(POP),
            test,ld(2),iface("java/util/Iterator","hasNext","()Z"),new JumpInsnNode(IFNE,next),brk,new InsnNode(RETURN)));
        if(edit)RandomAccessLoop.inspect(m,source,"java/lang/Integer").apply();
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);c.accept(w);
        byte[] b=w.toByteArray();
        return new ClassLoader(){Class<?> define(){return defineClass(null,b,0,b.length);}}.define().getMethod("run",List.class,StringBuilder.class);
    }
    static String result(Method m,List<?> row)throws Exception{
        var sb=new StringBuilder();
        try{m.invoke(null,row,sb);return sb+"#OK";}catch(InvocationTargetException e){return sb+"#"+e.getCause().getClass().getName();}
    }
    static final class Indexed extends ArrayList<Object>{
        int iteratorCalls,reads;
        Indexed(Collection<?> c){super(c);}
        @Override public Iterator<Object> iterator(){iteratorCalls++;return super.iterator();}
        @Override public Object get(int n){reads++;return super.get(n);}
    }
    static final class Sequential extends LinkedList<Object>{
        int iteratorCalls,reads;
        Sequential(Collection<?> c){super(c);}
        @Override public Iterator<Object> iterator(){iteratorCalls++;return super.iterator();}
        @Override public Object get(int n){reads++;return super.get(n);}
    }
    static Method vectorFixture(MethodNode source,boolean edited,byte[] utils)throws Exception{
        String owner="fixture/ThreatVectorSpan";
        String vec=AiThreatEvalFastloopPatch.VEC;
        var c=new ClassNode();c.visit(V17,ACC_PUBLIC,owner,null,"java/lang/Object",null);
        var m=new MethodNode(ACC_PUBLIC|ACC_STATIC,"run","(L"+vec+";L"+vec+";)V",null,null);
        c.methods.add(m);
        // Clone the real helper body: the complete Utils class has invalid obfuscated names.
        var code=ops(source);
        int k=one(code,i->type(i,NEW,vec),"vector differential producer");
        var normal=(MethodInsnNode)code.get(k+6);
        var u=method(BytecodeChecks.read(utils),normal.name,normal.desc);
        var normalized=new MethodNode(ACC_STATIC,"normalize",u.desc,null,null);
        u.accept(normalized);c.methods.add(normalized);
        int first=edited?k-8:k, end=k+8;
        var targets=new HashMap<LabelNode,LabelNode>();
        var entryLabels=new HashMap<AbstractInsnNode,LabelNode>();
        for(int j=first;j<end;j++)if(code.get(j) instanceof JumpInsnNode b)
            targets.put(b.label,entryLabels.computeIfAbsent(real(b.label),it->new LabelNode()));
        m.instructions.add(seq(ld(0),ld(1)));
        for(int j=first;j<end;j++){
            var i=code.get(j);if(entryLabels.containsKey(i))m.instructions.add(entryLabels.get(i));
            var clone=i.clone(targets);
            if(clone instanceof MethodInsnNode call&&call.owner.equals("com/fs/starfarer/prototype/Utils")){
                call.owner=owner;call.name="normalize";
            }
            m.instructions.add(clone);
        }
        if(entryLabels.containsKey(code.get(end)))m.instructions.add(entryLabels.get(code.get(end)));
        m.instructions.add(new InsnNode(RETURN));
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);c.accept(w);
        byte[] b=w.toByteArray();
        Class<?> v=Class.forName(vec.replace('/','.'));
        return new ClassLoader(){Class<?> define(){return defineClass(null,b,0,b.length);}}.define().getMethod("run",v,v);
    }
    static Class<?> exception(Method m,Object a,Object b)throws Exception{
        try{m.invoke(null,a,b);return null;}catch(InvocationTargetException e){return e.getCause().getClass();}
    }
    static void vectorDifferential(MethodNode a,MethodNode b,byte[] utils)throws Exception{
        var base=vectorFixture(a,false,utils);var edited=vectorFixture(b,true,utils);
        var vec=base.getParameterTypes()[0];var make=vec.getConstructor(float.class,float.class);
        var x=vec.getField("x");var y=vec.getField("y");
        var r=new Random(817238);
        float[] edge={0f,-0f,Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.MIN_VALUE,Float.MAX_VALUE};
        for(int i=0;i<10000;i++){
            float f=i<49?edge[i/7]:Float.intBitsToFloat(r.nextInt()),g=i<49?edge[i%7]:Float.intBitsToFloat(r.nextInt());
            float h=i<49?0f:Float.intBitsToFloat(r.nextInt()),j=i<49?0f:Float.intBitsToFloat(r.nextInt());
            var left=make.newInstance(f,g);var right=make.newInstance(h,j);
            Object l=i==49||i==50?null:left, rr=i==50||i==51?null:right;
            var expected=exception(base,l,rr);
            ok(expected==(l==null||rr==null?NullPointerException.class:null)&&expected==exception(edited,l,rr),"vector outcome "+i+" original="+expected+" edited="+exception(edited,l,rr));
            ok(Float.floatToRawIntBits(x.getFloat(left))==Float.floatToRawIntBits(f)&&Float.floatToRawIntBits(y.getFloat(left))==Float.floatToRawIntBits(g)
                &&Float.floatToRawIntBits(x.getFloat(right))==Float.floatToRawIntBits(h)&&Float.floatToRawIntBits(y.getFloat(right))==Float.floatToRawIntBits(j),"input vector mutation "+i);
        }
    }

    static void differential()throws Exception{
        var base=fixture(false);var edited=fixture(true);var random=new Random(7122111);
        ok(result(base,null).equals(result(edited,null)),"null receiver");
        for(int i=0;i<5000;i++){
            var row=new ArrayList<Object>();
            for(int j=random.nextInt(40);j>0;j--){int value=random.nextInt(31);row.add(value==0?null:value==1?"bad cast":value);}
            var indexed=new Indexed(row);var sequential=new Sequential(row);
            String reference=result(base,row);
            ok(reference.equals(result(edited,indexed))&&reference.equals(result(edited,sequential)),"order, breaks, continues, exceptions "+i);
            ok(indexed.iteratorCalls==0&&sequential.iteratorCalls==1&&sequential.reads==0,"indexed/fallback selection");
        }
    }
}



