package io.combatturbo.agent.render;

import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.render.SpriteBatchPatch.*;
import static org.objectweb.asm.Opcodes.*;

/** Scope is deliberately local: the five Sprite draws in vanilla overload/damage overlay I.super. */
final class SpriteScopePatch {
    static final String OWNER="com/fs/starfarer/renderers/damage/I", PULSE="com/fs/starfarer/renderers/damage/ooOO";
    static final String GLOW="com/fs/starfarer/renderers/if";
    static final String ENGINES="com/fs/starfarer/combat/entities/G";
    static final String JITTER="com/fs/starfarer/renderers/JitterRenderer", OFFSETS="com/fs/starfarer/renderers/O";
    private static final String JITTER_HASH="5bed2ed592672b5425c39596d859f2bbfda3554c38b5ce20934f65f1e7e742fe";
    private static final String OFFSETS_HASH="f728e3ca7adfeae53bcdb6a6aa76d7a4f8c65ac55b7ff1813859f8dc2802560e";
    static boolean loop(String n){return n.equals(JITTER)||n.equals(OFFSETS);}
    static boolean target(String n){return n.equals(OWNER)||n.equals(GLOW)||n.equals(ENGINES)||loop(n);}
    private static MethodNode loopMethod(ClassNode n) {
        if(n.name.equals(JITTER))return method(n,"renderWithJitter","(Lcom/fs/graphics/Sprite;FFFI)V");
        return method(n,"o00000","(Lcom/fs/graphics/Sprite;FFF)V");
    }
    static boolean loopVerified(ClassNode n){
        var m=loopMethod(n);
        if(m==null)return false;
        var calls=new ArrayList<String>();
        for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.owner.equals(HOOK))calls.add(x.name);
        return calls.equals(List.of("enterWorldScope","guardedReceiver","clear","exitWorldScope","exitWorldScope"));
    }
    private static MethodNode find(ClassNode n){return method(n,"super",n.name.equals(OWNER)?"(F)V":"(FFFZ)V");}
    private record Range(MethodNode method,MethodInsnNode first,MethodInsnNode last) {}
    private static List<Range> ranges(ClassNode n){
        if(n.name.equals(ENGINES)){
            var a=ranges(n,method(n,"o00000","(F)V"));var b=ranges(n,method(n,"class","(F)V"));
            return a.size()==1&&b.size()==1?List.of(a.get(0),b.get(0)):List.of();
        }
        return ranges(n,find(n));
    }
    private static List<Range> ranges(ClassNode n,MethodNode m){
        if(m==null)return List.of();
        var starts=new ArrayList<MethodInsnNode>();
        for(var i:m.instructions)if(i instanceof MethodInsnNode k && rendered(k))starts.add(k);
        List<Range> ranges;
        if(n.name.equals(OWNER)&&starts.size()==5)ranges=List.of(new Range(m,starts.get(0),starts.get(3)));
        else if(n.name.equals(GLOW)&&starts.size()==4)ranges=List.of(new Range(m,starts.get(0),starts.get(1)),new Range(m,starts.get(2),starts.get(3)));
        else if(n.name.equals(ENGINES)&&starts.size()==2)ranges=List.of(new Range(m,starts.get(0),starts.get(1)));
        else return List.of();
        for(var r:ranges){
          int first=m.instructions.indexOf(r.first),last=m.instructions.indexOf(r.last);
          for(var t:m.tryCatchBlocks){
              if(m.instructions.indexOf(t.start)<=last&&m.instructions.indexOf(t.end)>first)return List.of();
          }
          for(var i=(AbstractInsnNode)r.first;i!=r.last;i=i.getNext()){
            int op=i.getOpcode();
            if (i instanceof MethodInsnNode k && guard(k)) continue;
            if (i instanceof FieldInsnNode f && (op==GETFIELD || op==GETSTATIC && f.owner.equals("java/awt/Color") &&
                 f.name.equals("white")&&f.desc.equals("Ljava/awt/Color;"))) continue;
            if (i instanceof LineNumberNode || i instanceof FrameNode)continue;
            if (Set.of(ALOAD,FLOAD,ACONST_NULL,FCONST_0,FCONST_1,FCONST_2,FNEG,FMUL,FADD,FSUB,FDIV,LDC).contains(op)
                && (!(i instanceof LdcInsnNode l) || l.cst instanceof Float))continue;
            return List.of();
          }
        }
        return ranges;
    }
    static boolean shape(ClassNode n){
        if(loop(n.name))return same(n,n.name.equals(JITTER)?JITTER_HASH:OFFSETS_HASH);
        return !ranges(n).isEmpty();
    }
    private static boolean rendered(MethodInsnNode k){
        return k.getOpcode()==INVOKEVIRTUAL&&k.owner.equals(SPRITE)&&(k.name.equals("renderAtCenter")||k.name.equals("render"))&&k.desc.equals("(FF)V");
    }
    private static boolean guard(MethodInsnNode k){
        return rendered(k)||k.getOpcode()==INVOKEVIRTUAL&&(
                k.owner.equals(SPRITE)&&(
                     k.desc.equals("(F)V")&&Set.of("setAlphaMult","setAngle").contains(k.name)
                     || k.desc.equals("(FF)V")&&k.name.equals("setSize")
                     || k.desc.equals("(Ljava/awt/Color;)V")&&k.name.equals("setColor")) ||
                k.owner.equals(PULSE)&&k.desc.equals("()F"));
    }
    static boolean dependencies(ClassLoader l,ClassNode overlay){
        var sprite=read(l,SPRITE);var pulse=overlay.name.equals(OWNER)?read(l,PULSE):null;
        if(!same(sprite,ORIGINAL_SPRITE)||(overlay.name.equals(OWNER)&&pulse==null))return false;
        var r=method(sprite,"renderAtCenter","(FF)V");
        if(r==null)return false;
        var ro=ops(r);
        if(ro.size()!=15 || !(ro.get(13) instanceof MethodInsnNode c) || c.getOpcode()!=INVOKEVIRTUAL ||
            !c.owner.equals(SPRITE)||!c.name.equals("render")||!c.desc.equals("(FF)V"))return false;
        for(var i:ro)if(i instanceof FieldInsnNode f && (!f.owner.equals(SPRITE)||f.getOpcode()!=GETFIELD))return false;
        for(var range:ranges(overlay))for(var i=(AbstractInsnNode)range.first;i!=range.last;i=i.getNext())if(i instanceof MethodInsnNode k&&guard(k)&&!rendered(k)){
            var d=method(k.owner.equals(SPRITE)?sprite:pulse,k.name,k.desc);
            if(d==null||!d.tryCatchBlocks.isEmpty())return false;var a=ops(d);
            int[] op=switch(k.desc){
                case "(F)V"->new int[]{ALOAD,FLOAD,PUTFIELD,RETURN};
                case "(FF)V"->new int[]{ALOAD,FLOAD,PUTFIELD,ALOAD,FLOAD,PUTFIELD,RETURN};
                case "(Ljava/awt/Color;)V"->new int[]{ALOAD,ALOAD,PUTFIELD,RETURN};
                default->new int[]{ALOAD,GETFIELD,FRETURN};
            };
            if(a.size()!=op.length)return false;
            for(int j=0;j<op.length;j++)if(a.get(j).getOpcode()!=op[j])return false;
        }
        return true;
    }
    static void apply(ClassNode n) {
        if(loop(n.name)){insertLoop(loopMethod(n));return;}
        for(var r:ranges(n))insert(r.method,r.first,r.last);
    }
    private static void insertLoop(MethodNode m) {
        var start=new LabelNode();var end=new LabelNode();var normal=new LabelNode();var handler=new LabelNode();
        int scratch=m.maxLocals;m.maxLocals+=2;
        for(var i:m.instructions.toArray()){
            if(i.getOpcode()==RETURN)m.instructions.set(i,new JumpInsnNode(GOTO,normal));
            if(i instanceof MethodInsnNode k&&rendered(k)){
                var a=new InsnList();
                a.add(new VarInsnNode(FSTORE,scratch+1));a.add(new VarInsnNode(FSTORE,scratch));
                a.add(new InsnNode(DUP));a.add(new LdcInsnNode(Type.getObjectType(SPRITE)));a.add(new InsnNode(ICONST_1));
                a.add(call(HOOK,"guardedReceiver","(Ljava/lang/Object;Ljava/lang/Class;Z)V"));
                a.add(new VarInsnNode(FLOAD,scratch));a.add(new VarInsnNode(FLOAD,scratch+1));
                m.instructions.insertBefore(k,a);
                m.instructions.insert(k,call(HOOK,"clear","()V"));
            }
        }
        var head=new InsnList();head.add(call(HOOK,"enterWorldScope","()V"));head.add(start);m.instructions.insert(head);
        m.instructions.add(end);m.instructions.add(normal);m.instructions.add(call(HOOK,"exitWorldScope","()V"));
        m.instructions.add(new InsnNode(RETURN));m.instructions.add(handler);
        m.instructions.add(call(HOOK,"exitWorldScope","()V"));m.instructions.add(new InsnNode(ATHROW));
        m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
    }
    private static void insert(MethodNode m,MethodInsnNode first,MethodInsnNode last) {
        var middle=new ArrayList<MethodInsnNode>();
        for(var i=(AbstractInsnNode)first; ; i=i.getNext()){
            if(i instanceof MethodInsnNode k)middle.add(k);
            if(i==last)break;
        }
        var start=new LabelNode();var end=new LabelNode();var handler=new LabelNode();var done=new LabelNode();
        var head=new InsnList();head.add(call(HOOK,"enterScope","()V"));head.add(start);
        m.instructions.insertBefore(first,head);
        int scratch=m.maxLocals; m.maxLocals+=2;
        for(var k:middle){
            var a=new InsnList();int count=Type.getArgumentTypes(k.desc).length;
            var arg=Type.getArgumentTypes(k.desc);
            for(int j=count-1;j>=0;j--)a.add(new VarInsnNode(arg[j].getOpcode(ISTORE),scratch+j));
            a.add(new InsnNode(DUP));a.add(new LdcInsnNode(Type.getObjectType(k.owner)));
            a.add(new InsnNode(rendered(k)?ICONST_1:ICONST_0));
            a.add(call(HOOK,"guardedReceiver","(Ljava/lang/Object;Ljava/lang/Class;Z)V"));
            for(int j=0;j<count;j++)a.add(new VarInsnNode(arg[j].getOpcode(ILOAD),scratch+j));
            m.instructions.insertBefore(k,a);
            if(k!=last)m.instructions.insert(k,call(HOOK,"clear","()V"));
        }
        var tail=new InsnList();tail.add(end);tail.add(call(HOOK,"clear","()V"));
        tail.add(call(HOOK,"exitScope","()V"));tail.add(new JumpInsnNode(GOTO,done));tail.add(handler);
        tail.add(call(HOOK,"clear","()V"));tail.add(call(HOOK,"exitScope","()V"));tail.add(new InsnNode(ATHROW));
        tail.add(done);m.instructions.insert(last,tail);
        m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
    }
}
