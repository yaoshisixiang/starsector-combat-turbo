package io.combatturbo.agent;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

/** Only replace an entire loop if every operation and control-flow edge agrees with the helper. */
public final class FogOfWarRevealPatch extends ShapePatch implements SystemBridgePatch {
    static final String T="com/fs/starfarer/combat/new/T", T10="com/fs/starfarer/combat/new/S", V="org/lwjgl/util/vector/Vector2f",
        U="com/fs/starfarer/prototype/Utils", DD="(L"+V+";L"+V+";)F",
        M="java/util/Map", GET="(Ljava/lang/Object;)Ljava/lang/Object;", PUT="(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
        RD="(Ljava/lang/Object;FFF)V", H="io/combatturbo/agent/FogOfWarHelper", HD="([[ZIIFFF)V";
    public FogOfWarRevealPatch(){super(T,T10,"fow-reveal-zero-alloc","Preserve revealer tracking; scan grid without vector objects");}

    private static class Loop {
        final List<AbstractInsnNode> a; int i; final String owner; final Map<String,String> names=new HashMap<>();
        final Map<String,AbstractInsnNode> labels=new HashMap<>(); final Map<JumpInsnNode,String> edges=new HashMap<>();
        Loop(List<AbstractInsnNode>a,int i,String owner){this.a=a;this.i=i;this.owner=owner;}
        AbstractInsnNode next(){return a.get(i++);}
        void op(int... codes){for(int code:codes)need(next().getOpcode()==code,"loop opcode "+code);}
        void var(int op,int slot){need(v(next(),op,slot),"loop local "+slot);}
        void ldF(int s){var(FLOAD,s);} void stF(int s){var(FSTORE,s);}
        void c500(){var n=next();need(n instanceof LdcInsnNode l&&Float.valueOf(500f).equals(l.cst),"cell size");}
        void fn(int op,String own,String name,String d){need(call(next(),op,own,name,d),"loop call "+own);}
        void vec(){need(type(next(),NEW,V),"vector");op(DUP);}
        void coord(String axis,int operation,int target){var(ALOAD,6);need(f(next(),GETFIELD,V,axis,"F"),"vector axis");ldF(7);op(operation);stF(target);}
        void member(String key,String d){var(ALOAD,0);var n=next();need(f(n,GETFIELD,owner,null,d),"field "+key);
            String s=((FieldInsnNode)n).name;need(names.computeIfAbsent(key,k->s).equals(s),"inconsistent "+key);}
        void index(String key,int fs,int is){member(key,"I");ldF(fs);c500();op(FDIV,F2I,IADD);var(ISTORE,is);}
        void cell(){member("grid","[[Z");var(ILOAD,14);op(AALOAD);var(ILOAD,15);}
        void step(int s){ldF(s);c500();op(FADD);stF(s);}
        void jump(int op,String to){var n=next();need(n instanceof JumpInsnNode&&n.getOpcode()==op,"loop edge");edges.put((JumpInsnNode)n,to);}
        void label(String s){labels.put(s,a.get(i));}
        void run(){
            vec();ldF(2);ldF(3);fn(INVOKESPECIAL,V,"<init>","(FF)V");var(ASTORE,6);
            ldF(4);c500();op(FDIV,F2D);fn(INVOKESTATIC,"java/lang/Math","ceil","(D)D");op(D2F);c500();op(FMUL);stF(7);
            coord("x",FSUB,8);coord("y",FSUB,9);coord("x",FADD,10);coord("y",FADD,11);
            ldF(8);stF(12);jump(GOTO,"testX");label("outer");ldF(9);stF(13);jump(GOTO,"testY");
            label("inner");index("ox",12,14);index("oy",13,15);need(!names.get("ox").equals(names.get("oy")),"distinct origins");
            var(ILOAD,14);jump(IFLT,"stepY");var(ILOAD,14);member("grid","[[Z");op(ARRAYLENGTH);jump(IF_ICMPLT,"yBound");jump(GOTO,"stepY");
            label("yBound");var(ILOAD,15);jump(IFLT,"stepY");var(ILOAD,15);member("grid","[[Z");op(ICONST_0,AALOAD,ARRAYLENGTH);
            jump(IF_ICMPLT,"read");jump(GOTO,"stepY");label("read");cell();op(BALOAD);jump(IFEQ,"distance");jump(GOTO,"stepY");
            label("distance");vec();ldF(12);ldF(13);fn(INVOKESPECIAL,V,"<init>","(FF)V");var(ALOAD,6);fn(INVOKESTATIC,U,null,DD);
            stF(16);ldF(16);ldF(4);op(FCMPL);jump(IFLE,"write");jump(GOTO,"stepY");
            label("write");cell();op(ICONST_1,BASTORE);label("stepY");step(13);
            label("testY");ldF(13);ldF(11);op(FCMPG);jump(IFLE,"inner");step(12);
            label("testX");ldF(12);ldF(10);op(FCMPG);jump(IFLE,"outer");op(RETURN);
            need(i==a.size(),"extra tail");edges.forEach((j,k)->need(real(j.label)==labels.get(k),"loop target "+k));
        }
    }
    static List<LabelNode> targets(AbstractInsnNode n){
        if(n instanceof JumpInsnNode j)return List.of(j.label);
        if(n instanceof TableSwitchInsnNode t){var l=new ArrayList<>(t.labels);l.add(t.dflt);return l;}
        if(n instanceof LookupSwitchInsnNode t){var l=new ArrayList<>(t.labels);l.add(t.dflt);return l;}
        return List.of();
    }
    void check(ClassNode n,boolean patched){visit(n,patched,false);}
    public void apply(ClassNode n,MatchPlan p){visit(n,false,true);}
    private void visit(ClassNode n,boolean patched,boolean edit){
        String owner=n.name;
        var m=method(n,"revealAroundPoint",RD);hasFlags(m,ACC_PUBLIC);need(m.tryCatchBlocks.isEmpty(),"handlers");
        var a=ops(m);int at=patched?a.size()-11:-1;
        // three (aload 0, getfield) pairs, three floats, call, return
        if(!patched)for(int i=0;i<a.size();i++)if(type(a.get(i),NEW,V)){at=i;break;}
        need(at>0,"loop boundary");var pre=a.subList(0,at);
        need(count(pre,i->call(i,INVOKEINTERFACE,M,"get",GET))==1&&count(pre,i->call(i,INVOKEINTERFACE,M,"put",PUT))==1
             &&count(pre,i->call(i,INVOKESTATIC,"java/lang/Math","abs","(F)F"))==2,"tracking calls");
        need(count(pre,i->call(i,INVOKESTATIC,"java/lang/Math","ceil","(D)D")||call(i,INVOKESPECIAL,V,"<init>","(FF)V")||
            call(i,INVOKESTATIC,U,null,DD)||call(i,INVOKESTATIC,H,"revealGrid",HD)||(i.getOpcode()>=IRETURN&&i.getOpcode()<=RETURN))==0,"unexpected prefix");
        var boundary=a.get(at);for(var i:pre)for(var l:targets(i))need(m.instructions.indexOf(l)<m.instructions.indexOf(boundary),"cross-boundary branch");
        if(patched){
            for(int j=0;j<3;j++)need(v(a.get(at+2*j),ALOAD,0)&&f(a.get(at+2*j+1),GETFIELD,owner,null,j==0?"[[Z":"I"),"helper fields");
            for(int j=0;j<3;j++)need(v(a.get(at+6+j),FLOAD,2+j),"helper floats");
            need(call(a.get(at+9),INVOKESTATIC,H,"revealGrid",HD)&&a.get(at+10).getOpcode()==RETURN,"helper return");return;
        }
        var loop=new Loop(a,at,owner);loop.run();
        for(var kv:loop.names.entrySet())need(n.fields.stream().anyMatch(x->x.name.equals(kv.getValue())&&x.desc.equals(kv.getKey().equals("grid")?"[[Z":"I")&&(x.access&ACC_STATIC)==0),"field declaration");
        if(!edit)return;
        for(var i=boundary;i!=null;){var next=i.getNext();m.instructions.remove(i);i=next;}
        if(m.localVariables!=null)m.localVariables.removeIf(l->!m.instructions.contains(l.start)||!m.instructions.contains(l.end));
        // Type-annotated local ranges are not part of the verified RC8 shape.
        need(m.visibleLocalVariableAnnotations==null&&m.invisibleLocalVariableAnnotations==null,"local annotations");
        m.instructions.add(seq(ld(0),fld(GETFIELD,owner,loop.names.get("grid"),"[[Z"),ld(0),fld(GETFIELD,owner,loop.names.get("ox"),"I"),
                ld(0),fld(GETFIELD,owner,loop.names.get("oy"),"I"),new VarInsnNode(FLOAD,2),new VarInsnNode(FLOAD,3),new VarInsnNode(FLOAD,4),
                new MethodInsnNode(INVOKESTATIC,H,"revealGrid",HD,false),new InsnNode(RETURN)));
    }
}
