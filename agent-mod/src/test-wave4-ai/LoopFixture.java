package io.combatturbo.agent.ai;

import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Run the actual transformed RC8 AI protected region. Prefix (grid/list obtained by the
 * engine), suffix (unrelated game simulation), and game getters are synthetic; iterator,
 * dt arithmetic, original dispatch, hook branches and exception cleanup come from the JAR. */
final class LoopFixture {
    static final String C="com/fs/starfarer/combat/", ENGINE=C+"CombatEngine",SHIP=C+"entities/Ship",AI=C+"ai/AI",
        STATS=C+RuntimeFixtureTests.symbol("entities/ship/o0OO","entities/ship/E"),MULT="com/fs/starfarer/api/combat/MutableStat";
    static void out(Path root,ClassNode n)throws Exception{
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS){
            protected String getCommonSuperClass(String a,String b){return a.equals(b)?a:"java/lang/Object";}
        };
        n.accept(w);Path p=root.resolve(n.name+".class");Files.createDirectories(p.getParent());Files.write(p,w.toByteArray());
    }
    static ClassNode read(byte[] b){var n=new ClassNode();new ClassReader(b).accept(n,ClassReader.SKIP_FRAMES|ClassReader.SKIP_DEBUG);return n;}
    static ClassNode file(Path root,String n)throws Exception{return read(Files.readAllBytes(root.resolve(n+".class")));}
    static void getter(ClassNode n,String method,String field,String result){
        var m=new MethodNode(ACC_PUBLIC,method,"()"+result,null,null);
        var f=n.fields.stream().filter(v->v.name.equals(field)).findFirst().orElseThrow();
        m.visitVarInsn(ALOAD,0);m.visitFieldInsn(GETFIELD,n.name,field,f.desc);
        if(result.startsWith("L")){m.visitTypeInsn(CHECKCAST,result.substring(1,result.length()-1));m.visitInsn(ARETURN);}else m.visitInsn(FRETURN);
        n.methods.add(m);
    }
    static void write(Path root)throws Exception{
        ClassNode raw;try(var in=ClassLoader.getSystemResourceAsStream(ENGINE+".class")){raw=read(in.readAllBytes());}
        var patch=new ParallelAiLoopPatch();var site=ParallelAiLoopPatch.scan(raw);
        patch.apply(raw,patch.inspect(raw));if(!patch.postVerify(raw))throw new AssertionError("RC8 fixture transform");
        var source=site.method();var tc=source.tryCatchBlocks.get(source.tryCatchBlocks.size()-1);
        var end=((JumpInsnNode)ParallelAiLoopPatch.real(tc.end)).label;
        var region=new MethodNode(ACC_PUBLIC,"fixtureLoop","(FLjava/util/List;)V",null,null);
        int gridSlot=((VarInsnNode)ParallelAiLoopPatch.real(ParallelAiLoopPatch.real(tc.start).getNext())).var;
        region.visitVarInsn(ALOAD,0);region.visitVarInsn(ASTORE,gridSlot);
        region.visitVarInsn(ALOAD,2);region.visitVarInsn(ASTORE,site.list().var);
        // RC8 pre-AI locals: maximum acceleration = 1, empty accelerated-ship list.
        region.visitInsn(FCONST_1);region.visitVarInsn(FSTORE,10);
        region.visitTypeInsn(NEW,"java/util/ArrayList");region.visitInsn(DUP);
        region.visitMethodInsn(INVOKESPECIAL,"java/util/ArrayList","<init>","()V",false);region.visitVarInsn(ASTORE,11);
        var labels=new IdentityHashMap<LabelNode,LabelNode>();
        for(AbstractInsnNode x=tc.start;;x=x.getNext()){if(x instanceof LabelNode l)labels.put(l,new LabelNode());if(x==end)break;}
        String entity=null;
        for(AbstractInsnNode x=tc.start;;x=x.getNext()){
            if(x instanceof MethodInsnNode g&&g.name.equals("getAI"))entity=g.owner;
            if(x instanceof FieldInsnNode f&&f.owner.equals(ENGINE)){
                // The fixture's player and shuttle are null; no real Ship initialization.
                if(!f.name.equals(site.player().name)&&!f.name.equals(site.shuttle().name))throw new AssertionError(f.name);
                region.visitInsn(POP);region.visitInsn(ACONST_NULL);
            }else region.instructions.add(x.clone(labels));
            if(x==end)break;
        }
        region.visitInsn(RETURN);region.tryCatchBlocks.add(new TryCatchBlockNode(labels.get(tc.start),labels.get(tc.end),labels.get(tc.handler),null));
        Objects.requireNonNull(entity);
        // The obfuscated Entity basename exceeds Windows' 255-byte component limit.
        // Change only the symbolic interface name, retaining invocation kinds and branches.
        String alias="fixture/Entity";
        for(var i:region.instructions){
            if(i instanceof TypeInsnNode k&&k.desc.equals(entity))k.desc=alias;
            if(i instanceof MethodInsnNode m&&m.owner.equals(entity))m.owner=alias;
        }
        entity=alias;var ent=new ClassNode();ent.visit(V17,ACC_PUBLIC|ACC_ABSTRACT|ACC_INTERFACE,entity,null,"java/lang/Object",null);
        ent.visitMethod(ACC_PUBLIC|ACC_ABSTRACT,"getAI","()L"+AI+";",null,null);out(root,ent);
        var ship=file(root,SHIP);ship.interfaces.add(entity);getter(ship,"getAI","ai","L"+AI+";");getter(ship,"getStats","stats","L"+STATS+";");out(root,ship);
        var stats=file(root,STATS);getter(stats,"getTimeMult","\u00f5o0000","L"+MULT+";");out(root,stats);
        var mult=file(root,MULT);getter(mult,"getModifiedValue","modified","F");out(root,mult);
        var engine=file(root,ENGINE);engine.methods.add(region);out(root,engine);
    }
}
