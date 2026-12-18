package io.combatturbo.agent.render;

import java.util.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import java.security.*;
import org.objectweb.asm.tree.*;
import io.combatturbo.agent.*;
import static org.objectweb.asm.Opcodes.*;

public final class SpriteBatchPatch implements CombatPatch {
    static final String SPRITE="com/fs/graphics/Sprite", HOOK="io/combatturbo/agent/render/SpriteHooks";
    static final String BATCH="io/combatturbo/agent/render/RenderBatch";
    private static final String REGION="(FFFFFFZ)V";
    static final String ORIGINAL_SPRITE="66a9a78732daa717fc73d998cef3effa7dbe269f52d636d0c9a16db712de895c";
    private static final String ORIGINAL_TEXTURE="cd0ea5af5210bfa62fab24e41903388e04109e9c1a83493f9db8e0f16fcc91a1";
    private static final String ORIGINAL_WRAP="6e4de1d3f60f1dcbc8dba19d0e4c123c59e5b7ccf8099380d70d06ec52ab6883";
    static boolean same(ClassNode input,String expected){
        if(input==null)return false;
        var w=new ClassWriter(0);input.accept(w);
        var stripped=new ClassWriter(0);
        new ClassReader(w.toByteArray()).accept(stripped,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stripped.toByteArray())).equals(expected);
        } catch(NoSuchAlgorithmException e){return false;}
    }
    public String id(){return "render-sprite-batch";}
    public String description(){return "adjacent fixed-function Sprite quads inside audited renderer scopes";}
    public boolean defaultEnabled(){return false;}
    public boolean targetCandidateFilter(String n){return n.equals(SPRITE)||SpriteScopePatch.target(n)||ParticlePatch.target(n);}
    static MethodNode method(ClassNode n,String name,String desc){
        for(var m:n.methods)if(m.name.equals(name)&&m.desc.equals(desc))return m;
        return null;
    }
    static MethodInsnNode call(String o,String n,String d){return new MethodInsnNode(INVOKESTATIC,o,n,d,false);}
    private static boolean shape(MethodNode m){
        if(m==null || !m.tryCatchBlocks.isEmpty()) return false;
        var gl=new ArrayList<String>();
        for(var i:m.instructions)if(i instanceof MethodInsnNode x && x.owner.equals("org/lwjgl/opengl/GL11"))gl.add(x.name);
        return gl.equals(List.of("glPushMatrix","glColor4ub","glTranslatef","glTranslatef","glRotatef",
            "glTranslatef","glTranslatef","glRotatef","glTranslatef","glEnable","glEnable","glBlendFunc",
            "glBegin","glTexCoord2f","glVertex2f","glTexCoord2f","glVertex2f","glTexCoord2f","glVertex2f",
            "glTexCoord2f","glVertex2f","glEnd","glDisable","glPopMatrix"));
    }
    public MatchPlan inspect(ClassNode n){
        if(ParticlePatch.target(n.name))return ParticlePatch.shape(n)
            ? MatchPlan.hit(id(),"RC8 direct particle quad group") : MatchPlan.miss("particle shape drift");
        if(SpriteScopePatch.target(n.name))return SpriteScopePatch.shape(n)
            ? MatchPlan.hit(id(),SpriteScopePatch.loop(n.name)?"RC8 fixed-parent Sprite loop":"RC8 adjacent damage-overlay draws") : MatchPlan.miss("overlay shape drift");
        return n.name.equals(SPRITE)&&same(n,ORIGINAL_SPRITE)&&shape(method(n,"render","(FF)V"))&&shape(method(n,"renderRegion",REGION)
            ) ? MatchPlan.hit(id(),"RC8 Sprite render and renderRegion") : MatchPlan.miss("Sprite shape drift");
    }
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p) {
        if(SpriteScopePatch.target(n.name) && !SpriteScopePatch.dependencies(l,n))
            return MatchPlan.miss("Sprite/damage non-render callees drift");
        if(ParticlePatch.target(n.name)&&!ParticlePatch.dependencies(l))return MatchPlan.miss("particle dependency drift");
        if(n.name.equals(SPRITE) && !textureBinding(l))return MatchPlan.miss("texture bind drift");
        try {
            return Class.forName(SpriteHooks.class.getName(),false,l)==SpriteHooks.class?p:MatchPlan.miss("different bridge class");
        } catch(ClassNotFoundException | LinkageError e){return MatchPlan.miss("bridge unavailable");}
    }
    static boolean textureBinding(ClassLoader l){
        ClassNode n=read(l,"com/fs/graphics/Object");
        if(!same(n,ORIGINAL_TEXTURE)||!same(read(l,"com/fs/graphics/util/B"),ORIGINAL_WRAP))return false;
        for(var m:n.methods){
            if(!m.desc.equals("()V"))continue;
            var a=ops(m);
            if(a.size()==6 && a.get(0).getOpcode()==ALOAD && a.get(2).getOpcode()==ALOAD &&
               a.get(1) instanceof FieldInsnNode t && t.getOpcode()==GETFIELD && t.name.equals("\u00f600000") &&
               a.get(3) instanceof FieldInsnNode id && id.getOpcode()==GETFIELD && id.name.equals("\u00f400000") &&
               a.get(4) instanceof MethodInsnNode gl && gl.owner.equals("org/lwjgl/opengl/GL11") &&
               gl.name.equals("glBindTexture") && gl.desc.equals("(II)V") && a.get(5).getOpcode()==RETURN)return true;
        }
        return false;
    }
    static ClassNode read(ClassLoader l,String n){
        if(l==null)return null;
        try(var f=l.getResourceAsStream(n+".class")){
            if(f==null)return null;
            var c=new ClassNode(); new ClassReader(f).accept(c,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            return c;
        }catch(java.io.IOException|RuntimeException e){return null;}
    }
    static List<AbstractInsnNode> ops(MethodNode m){
        var a=new ArrayList<AbstractInsnNode>();
        for(var i:m.instructions)if(i.getOpcode()>=0)a.add(i);
        return a;
    }
    public void apply(ClassNode n,MatchPlan p){
        if(ParticlePatch.target(n.name)){ParticlePatch.apply(n);return;}
        if(SpriteScopePatch.target(n.name)){SpriteScopePatch.apply(n);return;}
        insert(method(n,"render","(FF)V"),false);
        insert(method(n,"renderRegion",REGION),true);
    }
    private static void field(InsnList a,String n,String d){
        a.add(new VarInsnNode(ALOAD,0)); a.add(new FieldInsnNode(GETFIELD,SPRITE,n,d));
    }
    private static void insert(MethodNode m,boolean region) {
        var a=new InsnList();var vanilla=new LabelNode();
        a.add(call(BATCH,"active","()Z"));a.add(new JumpInsnNode(IFEQ,vanilla));
        a.add(new VarInsnNode(ALOAD,0));
        field(a,"texture","Lcom/fs/graphics/Object;");field(a,"color","Ljava/awt/Color;");
        field(a,"alphaMult","F");field(a,"blendSrc","I");field(a,"blendDest","I");
        if(region)a.add(new VarInsnNode(ILOAD,7));else field(a,"texClamp","Z");
        a.add(new VarInsnNode(FLOAD,1));a.add(new VarInsnNode(FLOAD,2));
        field(a,"offsetX","I");field(a,"offsetY","I");
        for(var f:List.of("width","height","centerX","centerY","angle"))field(a,f,"F");
        if(!region){field(a,"texX","F");field(a,"texY","F");}
        field(a,"texWidth","F");field(a,"texHeight","F");
        if(region)for(int i=3;i<=6;i++)a.add(new VarInsnNode(FLOAD,i));
        a.add(call(HOOK,region?"region":"render","(Ljava/lang/Object;Ljava/lang/Object;Ljava/awt/Color;FIIZFFII"
            +(region?"FFFFFFFFFFF":"FFFFFFFFF")+")Z"));
        a.add(new JumpInsnNode(IFEQ,vanilla));a.add(new InsnNode(RETURN));a.add(vanilla);
        m.instructions.insert(a);
    }
    public boolean postVerify(ClassNode n){
        if(ParticlePatch.target(n.name))return ParticlePatch.postVerify(n);
        if(SpriteScopePatch.loop(n.name))return SpriteScopePatch.loopVerified(n);
        int hooks=0;
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof MethodInsnNode x && x.owner.equals(HOOK) &&
            List.of("render","region","guardedReceiver").contains(x.name))hooks++;
        return n.name.equals(SPRITE)?hooks==2:SpriteScopePatch.target(n.name)&&hooks>=4;
    }
}
