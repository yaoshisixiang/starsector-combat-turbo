package io.combatturbo.agent;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.FogOfWarRevealPatch.*;

/** Cache only the two proven map insertions. Refuse new aliases/unknown consumers rather than guessing. */
public final class CombatEngineFogCachePatch extends ShapePatch {
    static final String E="com/fs/starfarer/combat/CombatEngine",
        MD="Ljava/util/Map;", INT="java/lang/Integer";
    record Symbols(String fog,String map) {
        String td(){return "L"+fog+";";}
        String gd(){return "(I)"+td();}
        String sd(){return "(L"+map+";)V";}
        String ct(){return "(L"+map+";I)V";}
    }
    static Symbols symbols(VersionProfile profile){
        return profile.isRc10() ? new Symbols(T10,"com/fs/starfarer/combat/oOOO/B")
            : new Symbols(T,"com/fs/starfarer/combat/A/B");
    }
    static final String[] CACHE={"io$ctFog0","io$ctFog1"};
    public CombatEngineFogCachePatch(){super(E,"fow-engine-cache","Cache team 0/1 fog objects until the backing map is replaced");}
    private static boolean box(AbstractInsnNode n){return call(n,INVOKESTATIC,INT,"valueOf","(I)Ljava/lang/Integer;");}
    private static boolean read(AbstractInsnNode n){return call(n,INVOKEINTERFACE,M,"get",GET);}
    private static InsnNode op(int code){return new InsnNode(code);}
    private static FieldInsnNode cache(Symbols z,int op,int i){return fld(op,E,CACHE[i],z.td());}
    private static boolean cached(Symbols z,AbstractInsnNode n,int op,int i){return f(n,op,E,CACHE[i],z.td());}
    private static String getter(Symbols z,MethodNode m,boolean patched){
        var a=ops(m);int k=patched?16:0;
        need(m.tryCatchBlocks.isEmpty()&&a.size()==k+7&&v(a.get(k),ALOAD,0)&&f(a.get(k+1),GETFIELD,E,null,MD)&&v(a.get(k+2),ILOAD,1)
             &&box(a.get(k+3))&&read(a.get(k+4))&&type(a.get(k+5),CHECKCAST,z.fog())&&a.get(k+6).getOpcode()==ARETURN,"getter fallback");
        if(patched){
            need(v(a.get(0),ILOAD,1)&&jumps(a.get(1),IFNE,a.get(7))&&v(a.get(7),ILOAD,1)&&a.get(8).getOpcode()==ICONST_1
                &&jumps(a.get(9),IF_ICMPNE,a.get(16))&&a.get(15).getOpcode()==POP,"getter dispatch");
            for(int i=0;i<2;i++){int j=i==0?2:10;need(v(a.get(j),ALOAD,0)&&cached(z,a.get(j+1),GETFIELD,i)&&a.get(j+2).getOpcode()==DUP
                &&jumps(a.get(j+3),IFNULL,a.get(15))&&a.get(j+4).getOpcode()==ARETURN,"getter hit");}
        }
        return ((FieldInsnNode)a.get(k+1)).name;
    }
    // Only accept RC8's direct reads. Even storing the map in a local is structural drift.
    private static void readOnly(Symbols z,List<AbstractInsnNode> a,int i){
        int j=i+1;var key=a.get(j);
        if(call(key,INVOKEINTERFACE,M,"values","()Ljava/util/Collection;")){
            need(call(a.get(j+1),INVOKEINTERFACE,"java/util/Collection","iterator","()Ljava/util/Iterator;"),"values view escape");
            int it=slot(a.get(j+2),ASTORE);
            need(jumps(a.get(j+3),GOTO,a.get(j+10))&&v(a.get(j+4),ALOAD,it)&&call(a.get(j+5),INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;")
                 &&type(a.get(j+6),CHECKCAST,z.fog())&&v(a.get(j+8),ALOAD,slot(a.get(j+7),ASTORE))&&call(a.get(j+9),INVOKEVIRTUAL,z.fog(),"updateVisibility","()V")
                 &&v(a.get(j+10),ALOAD,it)&&call(a.get(j+11),INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")&&jumps(a.get(j+12),IFNE,a.get(j+4)),"values read loop");
            // After the first loop the compiler can reuse the slot. Follow all live edges until overwritten.
            var q=new ArrayDeque<Integer>();var seen=new HashSet<Integer>();q.add(j+13);
            while(!q.isEmpty()){int t=q.removeFirst();if(!seen.add(t))continue;var node=a.get(t);
                if(v(node,ASTORE,it))continue;need(!v(node,ALOAD,it),"values iterator escapes");
                int code=node.getOpcode();need(code!=JSR&&code!=RET,"legacy subroutine");
                for(var edge:targets(node))q.add(a.indexOf(real(edge)));
                if(code!=GOTO&&code!=ATHROW&&code!=TABLESWITCH&&code!=LOOKUPSWITCH&&(code<IRETURN||code>RETURN))q.add(t+1);
            }return;
        }
        if(v(key,ALOAD,0)){
            String ship="com/fs/starfarer/combat/entities/Ship";
            need(call(a.get(j+1),INVOKEVIRTUAL,E,"getPlayerShip","()L"+ship+";")&&call(a.get(j+2),INVOKEVIRTUAL,ship,"getOwner","()I"),"unknown fog key");j+=3;
        }else{need(key.getOpcode()==ICONST_0||key.getOpcode()==ICONST_1||key.getOpcode()==ILOAD,"unrecognized fog map consumer");j++;}
        need(box(a.get(j))&&read(a.get(j+1)),"fog map consumer is not get");
    }
    void check(ClassNode n,boolean patched){visit(n,patched,false);}
    public void apply(ClassNode n,MatchPlan p){visit(n,false,true);}
    private void visit(ClassNode n,boolean patched,boolean edit){
        var z=symbols(VersionProfile.current());
        var get=method(n,"getFogOfWar",z.gd());var set=method(n,"setCombatMap",z.sd());hasFlags(get,ACC_PUBLIC);hasFlags(set,ACC_PUBLIC);
        var name=getter(z,get,patched);need(n.fields.stream().anyMatch(x->name.equals(x.name)&&MD.equals(x.desc)&&(x.access&ACC_PRIVATE)!=0),"private map declaration");
        for(String cn:CACHE){
            var fields=n.fields.stream().filter(x->cn.equals(x.name)).toList();
            need(patched?(fields.size()==1&&fields.get(0).access==(ACC_PRIVATE|ACC_TRANSIENT|ACC_VOLATILE)&&z.td().equals(fields.get(0).desc)):fields.isEmpty(),"cache field conflict/flags");
        }
        var s=ops(set);var reads=s.stream().filter(x->f(x,GETFIELD,E,name,MD)).toList();
        need(reads.size()==2&&count(s,x->call(x,INVOKESPECIAL,z.fog(),"<init>",z.ct()))==2&&count(s,x->call(x,INVOKEINTERFACE,M,"put",PUT))==2,"setter counts");
        for(int i=0;i<2;i++){
            int j=s.indexOf(reads.get(i)), c=ICONST_0+i;
            need(v(s.get(j-1),ALOAD,0)&&s.get(j+1).getOpcode()==c&&box(s.get(j+2))&&type(s.get(j+3),NEW,z.fog())&&s.get(j+4).getOpcode()==DUP
               &&v(s.get(j+5),ALOAD,1)&&s.get(j+6).getOpcode()==c&&call(s.get(j+7),INVOKESPECIAL,z.fog(),"<init>",z.ct()),"key/constructor "+i);
            int p=j+8, saved=-1;
            if(patched){
                need(s.get(p).getOpcode()==DUP,"save candidate");
                saved=slot(s.get(p+1),ASTORE);
                p+=2;
            }
            need(call(s.get(p),INVOKEINTERFACE,M,"put",PUT)&&s.get(p+1).getOpcode()==POP,"insertion");
            if(patched){
                need(v(s.get(j-4),ALOAD,0)&&s.get(j-3).getOpcode()==ACONST_NULL
                    &&cached(z,s.get(j-2),PUTFIELD,i)&&v(s.get(p+2),ALOAD,0)
                    &&v(s.get(p+3),ALOAD,saved)&&cached(z,s.get(p+4),PUTFIELD,i),"cache publication order");
            }
            if(edit){
                saved=set.maxLocals++;
                // Invalidate at entry to this side's update; fall back to Map.get even
                // when a custom map mutates and then throws. Publish only on success.
                set.instructions.insertBefore(s.get(j-1),seq(ld(0),op(ACONST_NULL),cache(z,PUTFIELD,i)));
                set.instructions.insert(s.get(j+7),seq(op(DUP),new VarInsnNode(ASTORE,saved)));
                set.instructions.insert(s.get(p+1),seq(ld(0),ld(saved),cache(z,PUTFIELD,i)));
            }
        }
        for(var m:n.methods){var a=ops(m);
            for(int j=0;j<a.size();j++){var x=a.get(j);
                if(m!=set&&f(x,GETFIELD,E,name,MD)){need(m.tryCatchBlocks.isEmpty(),"map consumer handlers");readOnly(z,a,j);}
                if(!m.name.equals("<init>")&&f(x,PUTFIELD,E,name,MD)){
                    if(patched)need(a.get(j-8).getOpcode()==SWAP&&a.get(j-7).getOpcode()==DUP&&a.get(j-6).getOpcode()==ACONST_NULL&&cached(z,a.get(j-5),PUTFIELD,0)
                        &&a.get(j-4).getOpcode()==DUP&&a.get(j-3).getOpcode()==ACONST_NULL&&cached(z,a.get(j-2),PUTFIELD,1)&&a.get(j-1).getOpcode()==SWAP,"cache invalidate");
                    if(edit)m.instructions.insertBefore(x,seq(op(SWAP),op(DUP),op(ACONST_NULL),cache(z,PUTFIELD,0),op(DUP),op(ACONST_NULL),cache(z,PUTFIELD,1),op(SWAP)));
                }
            }
        }
        if(edit){
            for(String cn:CACHE)n.fields.add(new FieldNode(ACC_PRIVATE|ACC_TRANSIENT|ACC_VOLATILE,cn,z.td(),null,null));
            var second=new LabelNode();var drop=new LabelNode();var fallback=new LabelNode();
            get.instructions.insert(seq(new VarInsnNode(ILOAD,1),new JumpInsnNode(IFNE,second),ld(0),cache(z,GETFIELD,0),op(DUP),new JumpInsnNode(IFNULL,drop),op(ARETURN),
                second,new VarInsnNode(ILOAD,1),op(ICONST_1),new JumpInsnNode(IF_ICMPNE,fallback),ld(0),cache(z,GETFIELD,1),op(DUP),new JumpInsnNode(IFNULL,drop),op(ARETURN),drop,op(POP),fallback));
        }
    }
}
