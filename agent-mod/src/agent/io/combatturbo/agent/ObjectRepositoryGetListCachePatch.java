package io.combatturbo.agent;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
public final class ObjectRepositoryGetListCachePatch extends ShapePatch {
    static final String R="com/fs/util/container/repo/ObjectRepository",K="io$ct$listKey", V="io$ct$listVal", KD="Ljava/lang/Class;",VD="Ljava/util/List;",GD="("+KD+")"+VD;
    static final int FLAGS=ACC_PRIVATE|ACC_TRANSIENT|ACC_SYNTHETIC;
    private final boolean workerSafe;
    public ObjectRepositoryGetListCachePatch(){this(false);}
    public ObjectRepositoryGetListCachePatch(boolean workerSafe){super(R,"repo-getlist-cache","Four-slot class identity cache retaining live list identity");this.workerSafe=workerSafe;}
    static FieldInsnNode cache(int op,String name){return fld(op,R,name,name.startsWith(K)?KD:VD);}
    static boolean cf(AbstractInsnNode i,int op,String name){return f(i,op,R,name,name.startsWith(K)?KD:VD);}
    static final int SLOTS=4, PROBE=9, INVALID=SLOTS*6;
    static InsnList invalid(){
        var il=new InsnList();
        for(int i=0;i<SLOTS;i++)for(String f:List.of(K,V))
            il.add(seq(ld(0),new InsnNode(ACONST_NULL),cache(PUTFIELD,f+i)));
        return il;
    }
    static void cleared(List<AbstractInsnNode>a,int k){
        for(int i=0;i<SLOTS;i++)for(String f:List.of(K,V)){
            need(v(a.get(k),ALOAD,0)&&a.get(k+1).getOpcode()==ACONST_NULL&&cf(a.get(k+2),PUTFIELD,f+i),"invalidate "+f+i);
            k+=3;
        }
    }
    void check(ClassNode n,boolean patched){
        for(int i=0;i<SLOTS;i++)for(String prefix:List.of(K,V)){
            String name=prefix+i;
            var fs=n.fields.stream().filter(x->x.name.equals(name)).toList();
            need(fs.size()==(patched?1:0)&&(!patched||fs.get(0).access==FLAGS&&fs.get(0).desc.equals(prefix.equals(K)?KD:VD)),"cache field "+name);
        }
        need(n.fields.stream().filter(x->x.name.equals("lists")&&x.desc.equals(MAP)&&(x.access&ACC_STATIC)==0).count()==1,"lists map");
        var m=method(n,"getList",GD);hasFlags(m,ACC_PUBLIC);need(m.tryCatchBlocks.isEmpty(),"getList handlers");
        need(((m.access&ACC_SYNCHRONIZED)!=0)==(patched&&workerSafe),"repository getList monitor");
        for (var writer : List.of(method(n,"clear","()V"),method(n,"readResolve","()Ljava/lang/Object;")))
            need(((writer.access&ACC_SYNCHRONIZED)!=0)==(patched&&workerSafe),"repository cache writer monitor");
        var a=ops(m);int k=patched?SLOTS*PROBE:0;
        int size=20+k+(patched?(SLOTS-1)*8+6+1:0);
        need(a.size()==size,"getList size");
        if(patched)for(int i=0;i<SLOTS;i++){
            int b=i*PROBE;
            need(v(a.get(b),ALOAD,0)&&cf(a.get(b+1),GETFIELD,K+i)&&v(a.get(b+2),ALOAD,1)&&jumps(a.get(b+3),IF_ACMPNE,a.get(b+PROBE))
                &&v(a.get(b+4),ALOAD,0)&&cf(a.get(b+5),GETFIELD,V+i)&&a.get(b+6).getOpcode()==DUP
                &&jumps(a.get(b+7),IFNONNULL,a.get(size-1))&&a.get(b+8).getOpcode()==POP&&a.get(size-1).getOpcode()==ARETURN,"hit path "+i);
        }
        need(v(a.get(k),ALOAD,0)&&f(a.get(k+1),GETFIELD,R,"lists",MAP)&&v(a.get(k+2),ALOAD,1)&&call(a.get(k+3),INVOKEINTERFACE,"java/util/Map","get","("+OBJECT+")"+OBJECT)
            &&type(a.get(k+4),CHECKCAST,"java/util/List")&&v(a.get(k+5),ASTORE,2)&&v(a.get(k+6),ALOAD,2)&&jumps(a.get(k+7),IFNONNULL,a.get(k+18))
            &&type(a.get(k+8),NEW,AL)&&a.get(k+9).getOpcode()==DUP&&call(a.get(k+10),INVOKESPECIAL,AL,"<init>","()V")&&v(a.get(k+11),ASTORE,2)
            &&v(a.get(k+12),ALOAD,0)&&f(a.get(k+13),GETFIELD,R,"lists",MAP)&&v(a.get(k+14),ALOAD,1)&&v(a.get(k+15),ALOAD,2)&&call(a.get(k+16),INVOKEINTERFACE,"java/util/Map","put","("+OBJECT+OBJECT+")"+OBJECT)&&a.get(k+17).getOpcode()==POP,"vanilla lookup");
        int ret=k+18;
        if(patched){
            for(int i=SLOTS-1;i>0;i--)for(String f:List.of(K,V)){
                need(v(a.get(ret),ALOAD,0)&&v(a.get(ret+1),ALOAD,0)&&cf(a.get(ret+2),GETFIELD,f+(i-1))&&cf(a.get(ret+3),PUTFIELD,f+i),"shift "+f+i);
                ret+=4;
            }
            need(v(a.get(ret),ALOAD,0)&&v(a.get(ret+1),ALOAD,1)&&cf(a.get(ret+2),PUTFIELD,K+0)&&v(a.get(ret+3),ALOAD,0)&&v(a.get(ret+4),ALOAD,2)&&cf(a.get(ret+5),PUTFIELD,V+0),"slow cache write");ret+=6;}
        need(v(a.get(ret),ALOAD,2)&&a.get(ret+1).getOpcode()==ARETURN,"return list");
        var c=ops(method(n,"clear","()V"));
        int lists=one(c,i->f(i,GETFIELD,R,"lists",MAP),"clear lists");
        need(v(c.get(lists-1),ALOAD,0)&&call(c.get(lists+1),INVOKEINTERFACE,"java/util/Map","clear","()V")&&one(c,i->i.getOpcode()==RETURN,"clear return")==c.size()-1,"clear layout");
        var r=ops(method(n,"readResolve","()Ljava/lang/Object;"));
        int reset=one(r,i->f(i,PUTFIELD,R,"lists",MAP),"rebuild lists");
        need(one(r,i->i.getOpcode()==ARETURN,"resolve return")==r.size()-1,"resolve layout");
        if(patched){cleared(c,c.size()-1-INVALID);cleared(r,reset+1);cleared(r,r.size()-1-INVALID);}
    }
    @Override int expectedMethodAccess(ClassNode owner,MethodNode m){
        if (!workerSafe) return m.access;
        return switch(m.name+m.desc){
            case "getList"+GD, "getMap(Ljava/lang/Class;)Ljava/util/Map;", "clear()V", "readResolve()Ljava/lang/Object;",
                 "writeReplace()Ljava/lang/Object;", "add(Ljava/lang/Object;)Z", "remove(Ljava/lang/Object;)Z",
                 "addAll(Ljava/util/Collection;)Z", "removeAll(Ljava/util/Collection;)Z", "retainAll(Ljava/util/Collection;)Z",
                 "contains(Ljava/lang/Object;)Z", "containsAll(Ljava/util/Collection;)Z", "isEmpty()Z", "size()I",
                 "toArray()[Ljava/lang/Object;", "toArray([Ljava/lang/Object;)[Ljava/lang/Object;", "iterator()Ljava/util/Iterator;" -> m.access|ACC_SYNCHRONIZED;
            default -> m.access;
        };
    }
    public void apply(ClassNode n,MatchPlan plan){
        for(int i=0;i<SLOTS;i++){
            n.fields.add(new FieldNode(FLAGS,K+i,KD,null,null));n.fields.add(new FieldNode(FLAGS,V+i,VD,null,null));
        }
        var m=method(n,"getList",GD);
        // Keep the cache key/value pair and lazy miss insertion atomic. Repository
        // contents are live lists; callers still need externally phased mutations.
        if(workerSafe)for(var method:n.methods)method.access=expectedMethodAccess(n,method);
        var a=ops(m);var hit=new LabelNode();
        var probes=new InsnList();var write=new InsnList();
        for(int i=0;i<SLOTS;i++){
            var next=new LabelNode();
            probes.add(seq(ld(0),cache(GETFIELD,K+i),ld(1),new JumpInsnNode(IF_ACMPNE,next),ld(0),cache(GETFIELD,V+i),new InsnNode(DUP),new JumpInsnNode(IFNONNULL,hit),new InsnNode(POP),next));
        }
        for(int i=SLOTS-1;i>0;i--)for(String f:List.of(K,V))
            write.add(seq(ld(0),ld(0),cache(GETFIELD,f+(i-1)),cache(PUTFIELD,f+i)));
        write.add(seq(ld(0),ld(1),cache(PUTFIELD,K+0),ld(0),ld(2),cache(PUTFIELD,V+0)));
        m.instructions.insertBefore(a.get(0),probes);
        m.instructions.insertBefore(a.get(18),write);
        m.instructions.add(seq(hit,new InsnNode(ARETURN)));
        var c=method(n,"clear","()V");c.instructions.insertBefore(ops(c).get(ops(c).size()-1),invalid());
        var r=method(n,"readResolve","()Ljava/lang/Object;");var z=ops(r);
        // Replay calls add() and can expose the repository through callbacks. Invalidate before replay and again on return.
        r.instructions.insert(z.get(one(z,i->f(i,PUTFIELD,R,"lists",MAP),"resolve map reset")),invalid());
        r.instructions.insertBefore(z.get(z.size()-1),invalid());
    }
}
