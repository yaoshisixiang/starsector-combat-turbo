package io.combatturbo.agent;

import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.TurboRuntime.State.*;

public final class AiIncomingThreatTests {
    static void require(boolean pass,String what){if(!pass)throw new AssertionError(what);}
    static ClassNode fixture(){
        ClassNode n=new ClassNode(); n.visit(V17,ACC_PUBLIC,"IncomingLoopFixture",null,"java/lang/Object",null);
        var m=(MethodNode)n.visitMethod(ACC_PUBLIC|ACC_STATIC,"loop","(Ljava/util/List;)Ljava/lang/String;",null,null);
        var next=new Label();var test=new Label();
        m.visitTypeInsn(NEW,"java/lang/StringBuilder");m.visitInsn(DUP);
        m.visitMethodInsn(INVOKESPECIAL,"java/lang/StringBuilder","<init>","()V",false);
        m.visitVarInsn(ASTORE,1);
        m.visitVarInsn(ALOAD,0);
        m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","iterator","()Ljava/util/Iterator;",true);
        m.visitVarInsn(ASTORE,2);m.visitJumpInsn(GOTO,test);
        m.visitLabel(next);m.visitVarInsn(ALOAD,2);
        m.visitMethodInsn(INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;",true);
        m.visitTypeInsn(CHECKCAST,"java/lang/String");m.visitVarInsn(ASTORE,3);
        m.visitVarInsn(ALOAD,3);m.visitJumpInsn(IFNULL,test);
        m.visitVarInsn(ALOAD,1);m.visitVarInsn(ALOAD,3);
        m.visitMethodInsn(INVOKEVIRTUAL,"java/lang/StringBuilder","append","(Ljava/lang/String;)Ljava/lang/StringBuilder;",false);
        m.visitInsn(POP);
        m.visitLabel(test);m.visitVarInsn(ALOAD,2);
        m.visitMethodInsn(INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z",true);m.visitJumpInsn(IFNE,next);
        m.visitVarInsn(ALOAD,1);m.visitMethodInsn(INVOKEVIRTUAL,"java/lang/StringBuilder","toString","()Ljava/lang/String;",false);
        m.visitInsn(ARETURN);m.visitMaxs(2,4);return n;
    }
    static Class<?> define(ClassNode n){
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES);n.accept(w);byte[] b=w.toByteArray();
        class Child extends ClassLoader {Class<?> load(){return defineClass(null,b,0,b.length);}}
        return new Child().load();
    }
    static Object loop(Class<?> c,List<?> l)throws Exception{
        try{return c.getMethod("loop",List.class).invoke(null,new Object[]{l});}
        catch(java.lang.reflect.InvocationTargetException e){return e.getCause().getClass();}
    }
    static void iteratorLifetime(){
        for(int mode=0;mode<3;mode++){
            var m=fixture().methods.get(0);
            var a=ops(m);
            var it=a.get(one(a,x->call(x,INVOKEINTERFACE,"java/util/List","iterator","()Ljava/util/Iterator;"),"iterator"));
            var end=a.get(one(a,x->x.getOpcode()==IFNE,"loop test"));
            var prefix=new InsnList();var read=new LabelNode();
            if(mode==2){prefix.add(new InsnNode(ICONST_0));prefix.add(new JumpInsnNode(IFEQ,read));}
            if(mode!=0){prefix.add(new InsnNode(ACONST_NULL));prefix.add(new VarInsnNode(ASTORE,2));}
            prefix.add(read);prefix.add(new VarInsnNode(ALOAD,2));prefix.add(new InsnNode(POP));
            m.instructions.insert(end,prefix);
            boolean accepted=true;
            try{RandomAccessLoop.inspect(m,it,"java/lang/String");}
            catch(Drift ex){accepted=false;}
            require(accepted==(mode==1),"post-loop iterator lifetime mode "+mode);
        }
        System.out.println("PASS iterator lifetime: direct reuse, dominating overwrite, branch bypass");
    }
    static void differential()throws Exception{
        ClassNode f=fixture();Class<?> before=define(f);
        MethodNode m=f.methods.get(0);
        var a=ops(m);var it=a.get(one(a,x->call(x,INVOKEINTERFACE,"java/util/List","iterator","()Ljava/util/Iterator;"),"iterator"));
        RandomAccessLoop.inspect(m,it,"java/lang/String").apply();Class<?> after=define(f);
        class SnapshotList extends java.util.concurrent.CopyOnWriteArrayList<String>{
            @Override public Iterator<String> iterator(){var snapshot=super.iterator();clear();return snapshot;}
            @Override public String get(int n){throw new AssertionError("CopyOnWrite snapshot lost");}
        }
        var cow=new SnapshotList();cow.addAll(List.of("keep","me"));
        require("keepme".equals(loop(after,cow)) && cow.isEmpty(),"COW mutation retains iterator snapshot");
        var r=new Random(62);
        for(int i=0;i<1024;i++){
            List<Object> l=i%2==0?new ArrayList<>():new LinkedList<>();
            for(int j=r.nextInt(15);j>0;j--)l.add(r.nextBoolean()?null:""+r.nextInt(5));
            if(i%11==0)l.add(1);
            require(Objects.equals(loop(before,l),loop(after,l)),"iteration differential "+i);
        }
        require(loop(before,null)==loop(after,null),"null input exception");
        class NoIterator extends ArrayList<String> {
            @Override public Iterator<String> iterator(){throw new AssertionError("indexed path touched iterator");}
        }
        var indexed=new NoIterator();indexed.add("a");indexed.add(null);indexed.add("b");
        require("ab".equals(loop(after,indexed)),"indexed path avoids iterator");
        System.out.println("PASS RandomAccessLoop execution differential: 1024 lists, both backings, null input, skips, order, cast errors and no iterator allocation");
    }
    // Execute the actual emitted snapshot fragments in a small verifier-valid
    // shell; the game-only Ship.getGroups receiver is replaced by the list input.
    static void snapshot(byte[] out)throws Exception{
        var src=AiIncomingThreatNoCopyPatch.target(BytecodeChecks.read(out));
        var a=ops(src);
        int g=one(a,x->call(x,INVOKEVIRTUAL,AiIncomingThreatNoCopyPatch.SHIP,"getGroups","()Ljava/util/List;"),"snapshot source");
        var constructors=a.stream().filter(x->call(x,INVOKESPECIAL,"java/util/ArrayList","<init>","(Ljava/util/Collection;)V")).toList();
        int initial=a.indexOf(constructors.get(0)), positive=a.indexOf(constructors.get(1));
        int groups=ShapePatch.slot(a.get(initial+1),ASTORE);
        var f=new ClassNode(); f.visit(V17,ACC_PUBLIC,"IncomingSnapshotFixture",null,"java/lang/Object",null);
        var m=(MethodNode)f.visitMethod(ACC_PUBLIC|ACC_STATIC,"select","(Ljava/util/List;Z)Ljava/util/List;",null,null);
        var labels=new IdentityHashMap<LabelNode,LabelNode>();
        for(var x:src.instructions)if(x instanceof LabelNode l)labels.put(l,new LabelNode());
        m.instructions.add(new VarInsnNode(ALOAD,0));
        appendRange(m,a.get(g+1),a.get(initial+2),labels);
        var done=new LabelNode();
        m.instructions.add(new VarInsnNode(ILOAD,1));
        m.instructions.add(new JumpInsnNode(IFEQ,done));
        appendRange(m,a.get(positive-5),a.get(positive+2),labels);
        m.instructions.add(new VarInsnNode(ALOAD,groups));
        m.instructions.add(new LdcInsnNode("synthetic"));
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","add","(Ljava/lang/Object;)Z",true));
        m.instructions.add(new InsnNode(POP));
        m.instructions.add(done);
        m.instructions.add(new VarInsnNode(ALOAD,groups));
        m.instructions.add(new InsnNode(ARETURN));
        var select=define(f).getMethod("select",List.class,boolean.class);
        for(var l:List.of(new ArrayList<>(Arrays.asList("first",null,"last")),new LinkedList<>(Arrays.asList("first",null,"last")),new ArrayList<String>())){
            Object borrowed=select.invoke(null,l,false); Object copied=select.invoke(null,l,true);
            var expected=new ArrayList<>(l);expected.add("synthetic");
            require(l.equals(borrowed)&&l!=copied&&expected.equals(copied),"snapshot equality, ordering and no input mutation");
            require((l.getClass()==ArrayList.class)==(l==borrowed),"borrow exact ArrayList only");
        }
        try{select.invoke(null,null,false);throw new AssertionError("expected null group list failure");}
        catch(java.lang.reflect.InvocationTargetException e){require(e.getCause() instanceof NullPointerException,"null group list");}
        System.out.println("PASS actual emitted incoming threat snapshot fragments: exact ArrayList reuse, LinkedList fallback, empty/null lists, synthetic append ordering");
    }
    static void appendRange(MethodNode m,AbstractInsnNode start,AbstractInsnNode stop,Map<LabelNode,LabelNode> labels){
        for(var x=start;x!=stop;x=x.getNext())if(x.getOpcode()>=0||x instanceof LabelNode)m.instructions.add(x.clone(labels));
    }
    public static void main(String... args)throws Exception{
        Path core=Path.of(args[0]);Path obf=core.resolve("starfarer_obf.jar");
        var p=new AiIncomingThreatNoCopyPatch();
        String target=VersionProfile.detect(AiIncomingThreatTests.class.getClassLoader()).isRc10()?AiIncomingThreatNoCopyPatch.OWNER10:p.owner;
        byte[] in;
        try(var z=new ZipFile(obf.toFile());var r=z.getInputStream(z.getEntry(target+".class"))){in=r.readAllBytes();}
        var u=new ArrayList<URL>();
        try(var files=Files.list(core)){for(var x:files.filter(y->y.toString().endsWith(".jar")).toList())u.add(x.toUri().toURL());}
        try(var loader=new URLClassLoader(u.toArray(URL[]::new),AiIncomingThreatTests.class.getClassLoader())){
            TurboRuntime.configure(null,"OFF",false);
            var e=new PatchEngine(new Config(new Properties()),List.of(p));
            var renamed=BytecodeChecks.read(in);
            AiIncomingThreatNoCopyPatch.target(renamed).name="renamedIncoming";
            require(p.inspect(renamed).matched(),"opaque target method name does not control matching");
            ClassNode drift=BytecodeChecks.read(in);
            var m=AiIncomingThreatNoCopyPatch.target(drift);
            for(var x:m.instructions)if(x instanceof MethodInsnNode call&&call.name.equals("getThreatAmount"))call.name="changedName";
            var w=new ClassWriter(0);drift.accept(w);
            byte[] input=w.toByteArray(), copy=input.clone();
            require(e.transform(loader,target,null,null,input)==null&&TurboRuntime.entry(p.id()).state()==SKIPPED_STRUCTURAL
                &&Arrays.equals(input,copy),"drift fail-open");
            byte[] out=e.transform(loader,target,null,null,in);
            require(out!=null&&TurboRuntime.entry(p.id()).state()==APPLIED,TurboRuntime.snapshot());
            require(e.transform(loader,target,null,null,out)==null,"idempotence");
            snapshot(out);
            System.out.printf("PASS real "+target+" %d -> %d; verified all methods; drift SKIPPED_STRUCTURAL; idempotent%n",in.length,out.length);
        }
        iteratorLifetime();differential();
    }
}



