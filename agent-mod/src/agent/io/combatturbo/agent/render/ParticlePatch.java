package io.combatturbo.agent.render;

import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.render.SpriteBatchPatch.*;
import static org.objectweb.asm.Opcodes.*;

/** Exact RC8 particle group and two direct-GL quad carriers. */
final class ParticlePatch {
    static final String BASE="com/fs/graphics/particle/BaseParticle";
    static final String GROUP="com/fs/graphics/particle/DynamicParticleGroup";
    static final String GENERIC="com/fs/graphics/particle/GenericTextureParticle";
    static final String SMOKE="com/fs/starfarer/renderers/fx/DetailedSmokeParticle";
    static final String DEBRIS="com/fs/starfarer/renderers/damage/DebrisParticleSystem";
    static final String EXPLOSIONS="com/fs/starfarer/renderers/damage/ExplosionParticleSystem";
    private static final String HOOKS="io/combatturbo/agent/render/ParticleHooks";
    private static final Map<String,String> HASHES=Map.of(
        DEBRIS,"990ccf76d3ea1f6e0f8c42fdebf5a140a5e7b99d1ae9c420d7b0f56a95c4a242",
        EXPLOSIONS,"3122ed80c7f448cd49ff4f9872ac464824cfbe4c98f5fc0a832eb8b127961f7c",
        GROUP,"5d6749099e0d87a0048a3214e58d515bde983341279085f0de22437af2f5a16d",
        GENERIC,"6442ee36a4003d1ec73f652e25c8a067a8107f43d4a5a8d4b7012b1dba4ee870",
        BASE,"252f9d230432fa41f0dde6206210c1bbb715c8ff5a52926ae8aaa97eb95ac934",
        SMOKE,"57263beb5931c2f0dfa71b62fc1918c2540cddb27a3f0c4a7fd71dbf42e41a47");
    static boolean target(String n){return n.equals(GROUP)||n.equals(GENERIC)||n.equals(SMOKE)||n.equals(EXPLOSIONS)||n.equals(DEBRIS);}
    static boolean shape(ClassNode n){return target(n.name)&&same(n,HASHES.get(n.name));}
    static boolean dependencies(ClassLoader l) {
        return same(read(l,BASE),HASHES.get(BASE))
            && same(read(l,GENERIC),HASHES.get(GENERIC))
            && same(read(l,SMOKE),HASHES.get(SMOKE))
            && same(read(l,GROUP),HASHES.get(GROUP))
            && textureBinding(l);
    }
    static void apply(ClassNode n) {
        n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC|ACC_FINAL|ACC_SYNTHETIC,"combatTurbo$particle16","Z",null,1));
        if((n.name.equals(EXPLOSIONS)||n.name.equals(DEBRIS))){explosions(method(n,"render","(FF)V"));return;}
        if(n.name.equals(GROUP)){group(method(n,"render","(FF)V"));return;}
        particle(n,method(n,"render","()V"));
        var pre=method(n,"preBatch","()V");
        for(var i:pre.instructions.toArray())if(i.getOpcode()==RETURN){
            var a=new InsnList();a.add(new VarInsnNode(ALOAD,0));a.add(call(HOOKS,"preWitness","(Ljava/lang/Object;)V"));
            pre.instructions.insertBefore(i,a);
        }
    }
    private static InsnList withFlag(int local,String name,String desc) {
        var a=new InsnList();a.add(new VarInsnNode(ILOAD,local));a.add(call(HOOKS,name,desc));return a;
    }
    private static void explosions(MethodNode m) {
        for(var i:m.instructions.toArray())if(i instanceof MethodInsnNode x&&x.owner.equals(GROUP)&&x.name.equals("render")&&x.desc.equals("(FF)V")){
            var start=new LabelNode();var end=new LabelNode();var handler=new LabelNode();var done=new LabelNode();
            int scratch=m.maxLocals;m.maxLocals+=3;
            var a=new InsnList();a.add(new VarInsnNode(FSTORE,scratch+1));a.add(new VarInsnNode(FSTORE,scratch));
            a.add(new InsnNode(DUP));a.add(new LdcInsnNode(Type.getObjectType(GROUP)));
            a.add(call(HOOKS,"authorizeSubgroup","(Ljava/lang/Object;Ljava/lang/Class;)I"));
            a.add(new VarInsnNode(ISTORE,scratch+2));
            a.add(start);a.add(new VarInsnNode(FLOAD,scratch));a.add(new VarInsnNode(FLOAD,scratch+1));
            m.instructions.insertBefore(x,a);
            var b=new InsnList();b.add(end);b.add(withFlag(scratch+2,"revokeSubgroup","(I)V"));
            b.add(new JumpInsnNode(GOTO,done));b.add(handler);b.add(withFlag(scratch+2,"revokeSubgroup","(I)V"));
            b.add(new InsnNode(ATHROW));b.add(done);m.instructions.insert(x,b);
            m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
        }
    }
    private static void group(MethodNode m) {
        int own=m.maxLocals++;
        var start=new LabelNode();var end=new LabelNode();var normal=new LabelNode();var error=new LabelNode();
        for(var i:m.instructions.toArray()){
            if(i.getOpcode()==RETURN)m.instructions.set(i,new JumpInsnNode(GOTO,normal));
            if(i instanceof MethodInsnNode x&&x.owner.equals(BASE)){
                switch(x.name){
                    case "preBatch","render" -> {
                        var a=new InsnList();a.add(new InsnNode(DUP));
                        a.add(withFlag(own,x.name.equals("preBatch")?"beforePre":"beforeDraw","(Ljava/lang/Object;Z)V"));
                        m.instructions.insertBefore(x,a);
                        if(x.name.equals("preBatch"))m.instructions.insert(x,withFlag(own,"afterPre","(Z)V"));
                    }
                    case "postBatch" -> m.instructions.insertBefore(x,withFlag(own,"beforePost","(Z)V"));
                    default -> throw new IllegalStateException("unexpected particle call "+x.name);
                }
            }
        }
        var a=new InsnList();a.add(new VarInsnNode(ALOAD,0));field(a,GROUP,"particles","Ljava/util/LinkedList;");
        a.add(call(HOOKS,"enter","(Ljava/lang/Object;Ljava/lang/Object;)Z"));
        a.add(new VarInsnNode(ISTORE,own));a.add(start);m.instructions.insert(a);
        m.instructions.add(end);m.instructions.add(normal);m.instructions.add(withFlag(own,"exit","(Z)V"));
        m.instructions.add(new InsnNode(RETURN));m.instructions.add(error);m.instructions.add(withFlag(own,"exit","(Z)V"));
        m.instructions.add(new InsnNode(ATHROW));
        m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,error,null));
    }
    private static void field(InsnList a,String owner,String name,String desc) {
        a.add(new VarInsnNode(ALOAD,0));a.add(new FieldInsnNode(GETFIELD,owner,name,desc));
    }
    private static void particle(ClassNode n,MethodNode m) {
        boolean smoke=n.name.equals(SMOKE);
        var o=ops(m);
        int gl=0;
        while(!(o.get(gl) instanceof MethodInsnNode x && x.owner.equals("org/lwjgl/opengl/GL11")))gl++;
        // The stock fullyFadedIn/brightness update precedes this insertion and still runs exactly once.
        AbstractInsnNode at=o.get(smoke?3:gl-4);
        var a=new InsnList();var nativePath=new LabelNode();
        a.add(new VarInsnNode(ALOAD,0));a.add(call(HOOKS,"armed","(Ljava/lang/Object;)Z"));
        a.add(new JumpInsnNode(IFEQ,nativePath));
        field(a,n.name,"color","Ljava/awt/Color;");a.add(new VarInsnNode(FLOAD,1));
        if(smoke){a.add(new IntInsnNode(SIPUSH,770));a.add(new IntInsnNode(SIPUSH,771));a.add(new InsnNode(ICONST_1));}
        else for(String f:List.of("src","dst","renderCount"))field(a,n.name,f,"I");
        for(String f:List.of("getX","getY","getAngle")){
            a.add(new VarInsnNode(ALOAD,0));a.add(new MethodInsnNode(INVOKEVIRTUAL,n.name,f,"()F",false));
        }
        for(String f:List.of("offsetX","offsetY"))field(a,n.name,f,"F");
        if(smoke){
            field(a,n.name,"size","F");a.add(new InsnNode(DUP));a.add(new InsnNode(FCONST_1));a.add(new InsnNode(FCONST_1));
        }else for(String f:List.of("width","height","tw","th"))field(a,n.name,f,"F");
        a.add(call(HOOKS,"submit","(Ljava/awt/Color;FIIIFFFFFFFFF)Z"));
        a.add(new JumpInsnNode(IFEQ,nativePath));a.add(new InsnNode(RETURN));a.add(nativePath);
        m.instructions.insertBefore(at,a);
    }
    static boolean postVerify(ClassNode n) {
        if(n.fields.stream().filter(f->f.name.equals("combatTurbo$particle16")&&f.desc.equals("Z")&&Objects.equals(f.value,1)
            &&f.access==(ACC_PRIVATE|ACC_STATIC|ACC_FINAL|ACC_SYNTHETIC)).count()!=1)return false;
        var seen=new ArrayList<String>();
        var m=method(n,"render",(n.name.equals(GROUP)||(n.name.equals(EXPLOSIONS)||n.name.equals(DEBRIS)))?"(FF)V":"()V");
        if(m==null)return false;
        for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.owner.equals(HOOKS))seen.add(x.name);
        if((n.name.equals(EXPLOSIONS)||n.name.equals(DEBRIS)))return seen.equals(List.of("authorizeSubgroup","revokeSubgroup","revokeSubgroup"));
        if(!n.name.equals(GROUP)){
            var pre=method(n,"preBatch","()V");
            if(pre==null||Arrays.stream(pre.instructions.toArray()).filter(i->i instanceof MethodInsnNode x&&x.owner.equals(HOOKS)&&x.name.equals("preWitness")).count()!=1)
                return false;
        }
        return seen.equals(n.name.equals(GROUP)
            ? List.of("enter","beforePre","afterPre","beforeDraw","beforePost","exit","exit") : List.of("armed","submit"));
    }
}

