package io.combatturbo.agent.render;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** RC8's three immediate-mode flame strip bodies, with a bytecode-exact drift guard. */
public final class EngineFlameBatchPatch implements CombatPatch {
    static final String TARGET="com/fs/starfarer/combat/entities/G";
    static final String GL="org/lwjgl/opengl/GL11", COLOR="com/fs/graphics/util/B";
    static final String HOOK="io/combatturbo/agent/render/FlameHooks", BATCH="io/combatturbo/agent/render/LegacyScopes", STRIP="L"+HOOK+"$Strip;";
    static final Map<String,String> RC8=Map.of(
        "o00000","833d24787b652a6b1cb137e732b559fb3c10571cf925f929fdee1143265c2e52",
        "class","f91074b840c951233e6ebe315a21465312aeeeaa5ed1643f3ef3e13ce4bf9026");
    private static final String SPRITE_HOOK="io/combatturbo/agent/render/SpriteHooks";
    private static final Map<String,String> AFTER_SPRITE=Map.of(
        "o00000","86fddcc89341fe327ba556bf38a4196b681602b29e8d2e1a8df96fb1e26e086b",
        "class","11ea85ddb3d9c343ff851772628992a8b20235d3096baef86985ca3dde9844d4");
    private static boolean ownsSprite(ClassNode n) {
        if(n.invisibleAnnotations==null) return false;
        for(var a:n.invisibleAnnotations) if(a.desc.equals("Lio/combatturbo/agent/Ownership;") &&
             a.values!=null && a.values.size()==2 && a.values.get(1) instanceof List<?> ids)
            return ids.contains("render-sprite-batch");
        return false;
    }
    // Inclusive opcode indices: scope entry, push, pop, and last loop back-edge.
    private record Scope(int entry,int push,int pop,int tail,int colorLocal) {}
    public String id(){return "render-engine-flame-batch";}
    public String description(){return "Stream RC8 engine flame strips under their original texture and parent modelview";}
    public boolean defaultEnabled(){return false;}
    public boolean targetCandidateFilter(String n){return TARGET.equals(n);}
    private static MethodNode method(ClassNode node,String name) {
        return node.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals("(F)V")).findFirst().orElseThrow();
    }
    static String proof(MethodNode m) throws Exception {
        var scratch=new ClassWriter(0);
        scratch.visit(61,0,"FlameProof",null,"java/lang/Object",null);
        m.accept(scratch);
        scratch.visitEnd();
        var stripped=new ClassNode();
        new ClassReader(scratch.toByteArray()).accept(stripped,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        var canonical=new ClassWriter(0);
        stripped.accept(canonical);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()));
    }
    public MatchPlan inspect(ClassNode n) {
        if(!targetCandidateFilter(n.name)) return MatchPlan.miss("not RC8 G");
        try {
            for(var e:(ownsSprite(n)?AFTER_SPRITE:RC8).entrySet()) if(!e.getValue().equals(proof(method(n,e.getKey()))))
                return MatchPlan.miss("RC8 flame loop drift: "+e.getKey());
            return MatchPlan.hit("o00000/class","(F)V");
        } catch(Exception e){return MatchPlan.miss("no RC8 flame loop proof: "+e.getMessage());}
    }
    public MatchPlan inspectDependencies(ClassLoader loader,ClassNode n,MatchPlan p) {
        if(loader!=ClassLoader.getSystemClassLoader()) return MatchPlan.miss("flame requires system-loader bridge");
        if(!SpriteBatchPatch.textureBinding(loader))return MatchPlan.miss("flame texture bind drift");
        try(var in=loader.getResourceAsStream(COLOR+".class")) {
            if(in==null) return MatchPlan.miss("RC8 flame color helper absent");
            var owner=new ClassNode();
            new ClassReader(in).accept(owner,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            var helper=owner.methods.stream().filter(m->m.name.equals("o00000")&&m.desc.equals("(Ljava/awt/Color;I)V")).findFirst().orElseThrow();
            var ops=Arrays.stream(helper.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
            int[] code={ALOAD,INVOKEVIRTUAL,I2B,ALOAD,INVOKEVIRTUAL,I2B,ALOAD,INVOKEVIRTUAL,I2B,ILOAD,I2B,INVOKESTATIC,RETURN};
            if(ops.size()!=code.length) return MatchPlan.miss("RC8 color helper size drift");
            for(int i=0;i<code.length;i++) if(ops.get(i).getOpcode()!=code[i]) return MatchPlan.miss("RC8 color helper opcode drift");
            for(int i:new int[]{0,3,6}) if(((VarInsnNode)ops.get(i)).var!=0) return MatchPlan.miss("RC8 color source drift");
            if(((VarInsnNode)ops.get(9)).var!=1) return MatchPlan.miss("RC8 alpha source drift");
            String[] rgb={"getRed","getGreen","getBlue"};
            for(int i=0;i<3;i++) {
                var c=(MethodInsnNode)ops.get(i*3+1);
                if(!c.owner.equals("java/awt/Color")||!c.name.equals(rgb[i])||!c.desc.equals("()I"))
                    return MatchPlan.miss("RC8 color component drift");
            }
            var end=(MethodInsnNode)ops.get(11);
            return end.owner.equals(GL)&&end.name.equals("glColor4ub")&&end.desc.equals("(BBBB)V")
                ?p:MatchPlan.miss("RC8 color upload drift");
        } catch(Exception e) {return MatchPlan.miss("RC8 color proof unavailable");}
    }
    public void apply(ClassNode n,MatchPlan p){
        patch(method(n,"o00000"),new Scope(423,428,628,646,15),new Scope(662,665,746,754,15));
        patch(method(n,"class"),new Scope(280,283,456,470,13));
    }
    private static MethodInsnNode call(String owner,String name,String desc){return new MethodInsnNode(INVOKESTATIC,owner,name,desc,false);}
    private static void patch(MethodNode m,Scope... scopes) {
        var ops=Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
        int strip=m.maxLocals++, allowed=m.maxLocals++;
        var init=new InsnList();init.add(new InsnNode(ICONST_M1));
        init.add(new VarInsnNode(ISTORE,allowed));m.instructions.insert(init);
        boolean paired=scopes.length==2;
        LabelNode start=new LabelNode(), end=new LabelNode(), handler=new LabelNode();
        for(var s:scopes) {
            var push=ops.get(s.push); var pop=ops.get(s.pop);
            LabelNode fallback=new LabelNode(), next=new LabelNode();
            if(s==scopes[0]) {
            var entry=new InsnList(); entry.add(new VarInsnNode(ILOAD,allowed)); entry.add(call(BATCH,"enterFlameScope","(I)I")); entry.add(new VarInsnNode(ISTORE,allowed)); entry.add(start);
            m.instructions.insertBefore(ops.get(s.entry),entry);
            } else {
                // The RC8-pinned instructions between the two loops rotate and scale
                // the current modelview and bind the next texture. Draw before the
                // matrix changes; the native admission remains valid only for the
                // exact, bytecode-verified vanilla bind receiver.
                m.instructions.insertBefore(ops.get(647),call(HOOK,"flushBeforeTransform","()V"));
                var guard=new InsnList();guard.add(new InsnNode(DUP));
                guard.add(call(HOOK,"textureBarrier","(Ljava/lang/Object;)V"));
                m.instructions.insertBefore(ops.get(661),guard);
            }
            var cpu=new InsnList();
            cpu.add(new VarInsnNode(ILOAD,allowed)); cpu.add(new InsnNode(ICONST_2)); cpu.add(new JumpInsnNode(IF_ICMPNE,fallback));
            cpu.add(new VarInsnNode(ALOAD,s.colorLocal));
            cpu.add(call(HOOK,"prepare","(Ljava/awt/Color;)"+STRIP));
            cpu.add(new VarInsnNode(ASTORE,strip)); cpu.add(new VarInsnNode(ALOAD,strip)); cpu.add(new JumpInsnNode(IFNULL,fallback));
            var labels=new IdentityHashMap<LabelNode,LabelNode>();
            for(var i=push;i!=pop;i=i.getNext()) if(i instanceof LabelNode l) labels.put(l,new LabelNode());
            for(var i=push.getNext();i!=pop;i=i.getNext()) {
                if(i instanceof LineNumberNode || i instanceof FrameNode) continue;
                if(i instanceof MethodInsnNode c) {
                    if(c.owner.equals(GL)) {
                        switch(c.name) {
                            case "glBegin" -> cpu.add(new InsnNode(POP)); // consume GL_QUAD_STRIP
                            case "glEnd" -> {} // commit after all vertices have been calculated
                            case "glRotatef","glTranslatef","glScalef","glTexCoord2f","glVertex2f" ->
                                emit(cpu,c.name,c.desc,strip);
                            default -> throw new IllegalStateException("unknown GL call in flame body "+c.name);
                        }
                        continue;
                    }
                    if(c.owner.equals(COLOR)) {emit(cpu,"color",c.desc,strip); continue;}
                    if(!c.owner.equals("java/awt/Color") || !c.name.equals("getAlpha") || !c.desc.equals("()I"))
                        throw new IllegalStateException("opaque call inside flame body "+c.owner+"."+c.name);
                }
                cpu.add(i.clone(labels));
            }
            emit(cpu,"commit","()Z",strip);
            cpu.add(new JumpInsnNode(IFNE,next));
            cpu.add(fallback);
            m.instructions.insertBefore(push,cpu);
            m.instructions.insert(pop,next);
            if(paired&&s==scopes[0])continue;
            var exit=new InsnList(); exit.add(end); exit.add(call(BATCH,"exitFlameScope","()V"));
            m.instructions.insert(ops.get(s.tail),exit);
            // The JVM places the original Throwable on stack at the handler. No local or
            // wrapping exception is required, and the original vanilla failure propagates.
            m.instructions.add(handler);
            m.instructions.add(call(BATCH,"exitFlameScope","()V"));
            m.instructions.add(new InsnNode(ATHROW));
            m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
        }
    }
    private static void emit(InsnList cpu,String name,String desc,int strip) {
        cpu.add(new VarInsnNode(ALOAD,strip));
        int end=desc.indexOf(')');
        cpu.add(call(HOOK,name,desc.substring(0,end)+STRIP+desc.substring(end)));
    }
    private static long count(MethodNode m,String owner,String n) {
        return Arrays.stream(m.instructions.toArray()).filter(x->x instanceof MethodInsnNode c&&c.owner.equals(owner)&&n.equals(c.name)).count();
    }
    public boolean postVerify(ClassNode n) {
        int sprite=ownsSprite(n)?1:0;
        return check(method(n,"o00000"),1,2,10,sprite) && check(method(n,"class"),1,1,6,sprite);
    }
    private static boolean check(MethodNode m,int scopes,int strips,int vertices,int sprite) {
        return count(m,BATCH,"enterFlameScope")==scopes && count(m,BATCH,"exitFlameScope")==2*scopes
            && count(m,HOOK,"commit")==strips
            && count(m,HOOK,"textureBarrier")==strips-scopes && count(m,HOOK,"flushBeforeTransform")==strips-scopes && count(m,HOOK,"glVertex2f")==vertices
            && count(m,GL,"glVertex2f")==vertices && count(m,SPRITE_HOOK,"enterScope")==sprite && count(m,SPRITE_HOOK,"exitScope")==2*sprite
            && m.tryCatchBlocks.size()==scopes+sprite;
    }
}






