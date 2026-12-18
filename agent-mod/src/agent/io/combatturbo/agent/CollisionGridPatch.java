package io.combatturbo.agent;

import java.util.*;
import java.util.function.Predicate;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** RC8 collision grid: the public coordinate arithmetic and update loops are left in place. */
public final class CollisionGridPatch implements SystemBridgePatch {
    static final String G="com/fs/starfarer/combat/E/G", INNER=G+"$o", API="com/fs/starfarer/api/combat/CollisionGridAPI";
    static final String VEC="Lorg/lwjgl/util/vector/Vector2f;", OBJECT="Ljava/lang/Object;", ITER="Ljava/util/Iterator;";
    static final String CT="(FFFFF)V", CELL="(II"+OBJECT+")V", EDIT="("+OBJECT+VEC+"FF)V", QUERY="("+VEC+"FF)"+ITER;
    static final String S="io/combatturbo/agent/FastGridState", STATE="io$ct$state", SD="L"+S+";", SQ="(IIII)"+ITER;
    static final String ARRAY="[[Ljava/util/List;", MAP="Ljava/util/Map;", HM="java/util/HashMap", AL="java/util/ArrayList";
    public String id(){return "collision-grid";}
    public String description(){return "Flat cell arena and stable ordered snapshot queries";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String name){return G.equals(name);}
    static class Drift extends RuntimeException{Drift(String why){super(why);}}
    static void need(boolean ok,String why){if(!ok)throw new Drift(why);}
    static MethodNode method(ClassNode n,String name,String desc){
        var a=n.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).toList();
        need(a.size()==1,"method "+name+desc);return a.get(0);
    }
    static List<AbstractInsnNode> ops(MethodNode m){return Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();}
    static int one(List<AbstractInsnNode> a,Predicate<AbstractInsnNode> match,String context){
        int index=-1;for(int i=0;i<a.size();i++)if(match.test(a.get(i))){need(index<0,"ambiguous "+context);index=i;}
        need(index>=0,"missing "+context);return index;
    }
    static boolean call(AbstractInsnNode i,int op,String owner,String name,String desc){
        return i instanceof MethodInsnNode m && m.getOpcode()==op && m.owner.equals(owner) && (name==null||m.name.equals(name)) && m.desc.equals(desc);
    }
    static boolean type(AbstractInsnNode i,int op,String desc){return i instanceof TypeInsnNode t && t.getOpcode()==op && t.desc.equals(desc);}
    static boolean field(AbstractInsnNode i,int op,String d){return i instanceof FieldInsnNode f && f.getOpcode()==op && f.owner.equals(G) && f.desc.equals(d);}
    static void aload0(AbstractInsnNode i){need(i instanceof VarInsnNode v && v.getOpcode()==ALOAD && v.var==0,"expected this");}
    static void counts(List<AbstractInsnNode> a,int... pairs){
        for(int i=0;i<pairs.length;i+=2){int op=pairs[i];need(a.stream().filter(x->x.getOpcode()==op).count()==pairs[i+1],"opcode count "+op);}
    }
    static void hasFlags(MethodNode m,int flags){need((m.access&(ACC_PUBLIC|ACC_PRIVATE|ACC_PROTECTED|ACC_STATIC))==flags,"access flags "+m.name);}
    static void checkCoord(List<AbstractInsnNode> a){counts(a,FDIV,8,FSUB,2,FADD,6,F2I,4,FCONST_2,4,I2F,4);}
    static String helper(ClassNode n,String entry,boolean add){
        MethodNode m=method(n,entry,EDIT);hasFlags(m,ACC_PUBLIC);
        var a=ops(m);checkCoord(a);counts(a,IINC,2,IF_ICMPLE,2,INVOKEVIRTUAL,1);
        var invoke=(MethodInsnNode)a.get(one(a,i->call(i,INVOKEVIRTUAL,G,null,CELL),entry+" cell call"));
        m=method(n,invoke.name,CELL);hasFlags(m,ACC_PRIVATE);need(m.tryCatchBlocks.isEmpty(),"cell exceptions");
        a=ops(m);one(a,i->call(i,INVOKEINTERFACE,"java/util/List",add?"add":"remove","("+OBJECT+")Z"),"list mutation");
        counts(a,AALOAD,add?5:4,AASTORE,add?1:0,INVOKEINTERFACE,1,NEW,add?1:0,INVOKESPECIAL,add?1:0,INVOKESTATIC,0,INVOKEVIRTUAL,0);
        if(add){one(a,i->type(i,NEW,AL),"new list");one(a,i->call(i,INVOKESPECIAL,AL,"<init>","()V"),"list init");}
        return invoke.name;
    }
    @Override public MatchPlan inspect(ClassNode n){
        try{return inspectChecked(n);}catch(Drift|IndexOutOfBoundsException ex){return MatchPlan.miss("grid shape: "+ex.getMessage());}
    }
    private MatchPlan inspectChecked(ClassNode n){
        need(G.equals(n.name) && (n.access&ACC_INTERFACE)==0 && "java/lang/Object".equals(n.superName) && n.interfaces.equals(List.of(API)),"header");
        var fields=new HashMap<String,Integer>();
        for(var f:n.fields){need(!STATE.equals(f.name),"marker field");fields.merge(((f.access&ACC_STATIC)!=0?"static ":"")+f.desc,1,Integer::sum);}
        need(fields.equals(Map.of(ARRAY,1,MAP,1,"F",1,"I",6,"static J",1,"static F",2)),"fields");
        need(n.methods.size()==11 && n.methods.stream().noneMatch(m->(m.access&(ACC_ABSTRACT|ACC_NATIVE))!=0),"methods");
        hasFlags(method(n,"main","([Ljava/lang/String;)V"),ACC_STATIC|ACC_PUBLIC);
        hasFlags(method(n,"getTime","()D"),ACC_STATIC|ACC_PUBLIC);hasFlags(method(n,"<clinit>","()V"),ACC_STATIC);
        var benchmarks=n.methods.stream().filter(m->m.desc.equals("([L"+G+"$oo;)Ljava/util/Set;")).toList();
        need(benchmarks.size()==2,"benchmark descriptors");benchmarks.forEach(m->hasFlags(m,ACC_STATIC|ACC_PRIVATE));
        var ct=method(n,"<init>",CT);hasFlags(ct,ACC_PUBLIC);need(ct.tryCatchBlocks.isEmpty(),"ctor handlers");
        var c=ops(ct);counts(c,FDIV,4,F2D,4,D2I,4,INEG,2,IADD,2,NEW,1,MULTIANEWARRAY,1);
        for(String fn:List.of("floor","ceil"))need(c.stream().filter(i->call(i,INVOKESTATIC,"java/lang/Math",fn,"(D)D")).count()==2,fn);
        int h=one(c,i->type(i,NEW,HM),"hashmap");aload0(c.get(h-1));
        int mapIndex=one(c,i->field(i,PUTFIELD,MAP),"cache field");
        need(c.get(h+1).getOpcode()==DUP && call(c.get(h+2),INVOKESPECIAL,HM,"<init>","()V") && mapIndex==h+3,"cache init sequence");
        int pos=one(c,i->i instanceof MultiANewArrayInsnNode a && a.dims==2 && a.desc.equals(ARRAY),"cells array");
        aload0(c.get(pos-5));aload0(c.get(pos-4));aload0(c.get(pos-2));
        need(field(c.get(pos-3),GETFIELD,"I") && field(c.get(pos-1),GETFIELD,"I") && field(c.get(pos+1),PUTFIELD,ARRAY) && pos==c.size()-3 && c.get(pos+2).getOpcode()==RETURN,"ctor tail");
        String w=((FieldInsnNode)c.get(pos-3)).name, he=((FieldInsnNode)c.get(pos-1)).name;
        String cells=((FieldInsnNode)c.get(pos+1)).name,map=((FieldInsnNode)c.get(mapIndex)).name;
        need(!w.equals(he),"dimension roles");
        String add=helper(n,"addObject",true), remove=helper(n,"removeObject",false);need(!add.equals(remove),"helper roles");
        var qm=method(n,"getCheckIterator",QUERY);hasFlags(qm,ACC_PUBLIC);need(qm.tryCatchBlocks.isEmpty(),"query handlers");
        var q=ops(qm);checkCoord(q);counts(q,ICONST_0,1,NEW,1);
        need(q.stream().filter(i->field(i,GETFIELD,MAP)).count()==2,"dead cache reads"); // get and put each load the cache
        one(q,i->call(i,INVOKEINTERFACE,"java/util/Map","get","("+OBJECT+")"+OBJECT),"Map.get");
        one(q,i->call(i,INVOKEINTERFACE,"java/util/Map","put","("+OBJECT+OBJECT+")"+OBJECT),"Map.put");
        // Do not drop unexpected side effects from a third-party transformer.
        for(var i:q)if(i instanceof MethodInsnNode m){
            boolean known=call(i,INVOKESTATIC,"java/lang/Long","valueOf","(J)Ljava/lang/Long;")
                || call(i,INVOKEINTERFACE,"java/util/Map","get","("+OBJECT+")"+OBJECT)
                || call(i,INVOKEINTERFACE,"java/util/Map","put","("+OBJECT+OBJECT+")"+OBJECT)
                || call(i,INVOKESPECIAL,INNER,"<init>","(L"+G+";IIII)V") || call(i,INVOKEVIRTUAL,INNER,null,"()L"+INNER+";");
            need(known,"unexpected query method");
        }
        int marker=one(q,i->i.getOpcode()==ICONST_0,"dead flag");
        need(q.get(marker+1) instanceof VarInsnNode st && st.getOpcode()==ISTORE && q.get(marker+2) instanceof VarInsnNode ld && ld.getOpcode()==ILOAD && st.var==ld.var && q.get(marker+3).getOpcode()==IFEQ,"dead flag window");
        int alloc=one(q,i->type(i,NEW,INNER),"snapshot allocation");
        int init=one(q,i->call(i,INVOKESPECIAL,INNER,"<init>","(L"+G+";IIII)V"),"snapshot constructor");
        one(q,i->call(i,INVOKEVIRTUAL,INNER,null,"()L"+INNER+";"),"cache clone");
        var jump=((JumpInsnNode)q.get(marker+3)).label.getNext();while(jump!=null && jump.getOpcode()<0)jump=jump.getNext();
        need(alloc>marker && jump==q.get(alloc) && alloc==init-7 && q.get(alloc+1).getOpcode()==DUP,"live branch");aload0(q.get(alloc+2));
        var slots=new int[4];for(int j=0;j<4;j++){var i=q.get(init-4+j);need(i instanceof VarInsnNode && i.getOpcode()==ILOAD,"query bounds");slots[j]=((VarInsnNode)i).var;}
        need(Arrays.stream(slots).distinct().count()==4,"distinct query slots");
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof FieldInsnNode f && f.owner.equals(G)){
            if(f.desc.equals(ARRAY))need(f.name.equals(cells) && (m==ct || m.name.equals(add)&&m.desc.equals(CELL) || m.name.equals(remove)&&m.desc.equals(CELL)),"other cells use");
            if(f.desc.equals(MAP))need(f.name.equals(map) && (m==ct || m==qm),"other cache use");
        }
        return new MatchPlan(true,"<init>",CT,"RC8 collision-grid structural contract",new MatchPlan.Grid(w,he,cells,map,add,remove,slots[0],slots[1],slots[2],slots[3]));
    }
    private static void cut(MethodNode m,AbstractInsnNode first,AbstractInsnNode last){
        var after=last.getNext();for(var i=first;i!=after;){var next=i.getNext();m.instructions.remove(i);i=next;}
        m.localVariables=null;m.visibleLocalVariableAnnotations=null;m.invisibleLocalVariableAnnotations=null;
    }
    static VarInsnNode self(){return new VarInsnNode(ALOAD,0);}
    static FieldInsnNode state(int op){return new FieldInsnNode(op,G,STATE,SD);}
    private static void bridge(MethodNode m,String method){
        cut(m,m.instructions.getFirst(),m.instructions.getLast());
        var a=m.instructions;a.add(self());a.add(state(GETFIELD));a.add(new VarInsnNode(ILOAD,1));a.add(new VarInsnNode(ILOAD,2));a.add(new VarInsnNode(ALOAD,3));
        a.add(new MethodInsnNode(INVOKEVIRTUAL,S,method,CELL,false));a.add(new InsnNode(RETURN));
    }
    public void apply(ClassNode n,MatchPlan plan){
        var g=Objects.requireNonNull(plan.grid());n.fields.add(new FieldNode(ACC_PRIVATE|ACC_SYNTHETIC,STATE,SD,null,null));
        var ct=method(n,"<init>",CT);var c=ops(ct);
        int h=one(c,i->type(i,NEW,HM),"cache");cut(ct,c.get(h-1),c.get(h+3));
        int pos=one(c,i->i.getOpcode()==MULTIANEWARRAY,"cells");var a=new InsnList();
        a.add(self());a.add(new TypeInsnNode(NEW,S));a.add(new InsnNode(DUP));a.add(self());a.add(new FieldInsnNode(GETFIELD,G,g.width(),"I"));
        a.add(self());a.add(new FieldInsnNode(GETFIELD,G,g.height(),"I"));a.add(new MethodInsnNode(INVOKESPECIAL,S,"<init>","(II)V",false));a.add(state(PUTFIELD));
        ct.instructions.insertBefore(c.get(pos-5),a);cut(ct,c.get(pos-5),c.get(pos+1));
        bridge(method(n,g.add(),CELL),"addCell");bridge(method(n,g.remove(),CELL),"removeCell");
        var qm=method(n,"getCheckIterator",QUERY);var q=ops(qm);int z=one(q,i->i.getOpcode()==ICONST_0,"dead flag");
        cut(qm,q.get(z),qm.instructions.getLast());a=qm.instructions;a.add(self());a.add(state(GETFIELD));
        for(int slot:new int[]{g.sx(),g.ex(),g.sy(),g.ey()})a.add(new VarInsnNode(ILOAD,slot));
        a.add(new MethodInsnNode(INVOKEVIRTUAL,S,"query",SQ,false));a.add(new InsnNode(ARETURN));
    }
    public boolean postVerify(ClassNode n){
        if(n.fields.stream().filter(f->f.name.equals(STATE)).count()!=1 ||
            n.fields.stream().noneMatch(f->f.name.equals(STATE)&&f.desc.equals(SD)&&f.access==(ACC_PRIVATE|ACC_SYNTHETIC)))return false;
        var c=ops(method(n,"<init>",CT));
        if(c.stream().filter(i->type(i,NEW,S)).count()!=1 || c.stream().anyMatch(i->type(i,NEW,HM)||i.getOpcode()==MULTIANEWARRAY))return false;
        for(String entry:List.of("addObject","removeObject")){
            var a=ops(method(n,entry,EDIT));var j=(MethodInsnNode)a.get(one(a,i->call(i,INVOKEVIRTUAL,G,null,CELL),"helper"));
            var b=ops(method(n,j.name,CELL));if(b.size()!=7 || !call(b.get(5),INVOKEVIRTUAL,S,entry.equals("addObject")?"addCell":"removeCell",CELL))return false;
        }
        var q=ops(method(n,"getCheckIterator",QUERY));
        return q.stream().noneMatch(i->type(i,NEW,INNER)||i instanceof MethodInsnNode m && m.owner.equals("java/util/Map"))
            && q.stream().filter(i->call(i,INVOKEVIRTUAL,S,"query",SQ)).count()==1;
    }
}