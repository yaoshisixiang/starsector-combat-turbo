package io.combatturbo.agent;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import io.combatturbo.agent.ai.ThreatShipSnapshot;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;

/**
 * Replaces the three full-repository Ship scans in D's prefix threat evaluators
 * and the four-argument ooOO/Object incoming scan with a read-only candidate
 * snapshot query. Falls back to the vanilla repository list outside WAVE1.
 */
public final class ThreatShipSnapshotPatch implements CombatPatch {
    static final String ID="fighter-ai-leader-threat-snapshot";
    static final String D="com/fs/starfarer/combat/ai/D",
        OO8="com/fs/starfarer/combat/ai/ooOO", OO10="com/fs/starfarer/combat/ai/Object",
        ENGINE="com/fs/starfarer/combat/CombatEngine",
        SHIP="com/fs/starfarer/combat/entities/Ship", SD="L"+SHIP+";",
        REPO="com/fs/util/container/repo/ObjectRepository",
        RLIST="(Ljava/lang/Class;)Ljava/util/List;",
        GET_OBJECTS="()L"+REPO+";",
        LD="L"+D+";",
        D_STATIC_DESC="("+SD+"F"+LD+")F",
        OO8_DESC="(FFFL"+OO8+"$o;)V", OO10_DESC="(FFFL"+OO10+"$o;)V",
        SNAPSHOT="io/combatturbo/agent/ai/ThreatShipSnapshot",
        QUERY="(Ljava/lang/Object;Ljava/lang/Object;FIZ)Ljava/util/List;",
        D_OWN="o00000",
        OO_OWN_RC10="\u00d200000", OO_OWN_RC8="new";
    static final float PREFIX_RADIUS=10000f;

    private enum Scan { D_INSTANCE, D_STATIC, OO_INSTANCE }

    public String id(){return ID;}
    public String description(){return "Index stock ship threat scans in an owner-published per-frame snapshot";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String name){
        VersionProfile profile=VersionProfile.current();
        if(profile==VersionProfile.UNKNOWN)return false;
        return D.equals(name)||(profile.isRc10()?OO10:OO8).equals(name);
    }

    private static long countAll(ClassNode n,Predicate<AbstractInsnNode> match){
        return n.methods.stream().mapToLong(m->count(ops(m),match)).sum();
    }
    private static boolean hasPrefixSite(MethodNode m,boolean patched){
        List<AbstractInsnNode> a=ops(m);
        long count=count(a,i->call(i,INVOKEVIRTUAL,ENGINE,"getObjects",GET_OBJECTS));
        if(count!=1)return false;
        int g=one(a,i->call(i,INVOKEVIRTUAL,ENGINE,"getObjects",GET_OBJECTS),"getObjects");
        long queries=count(a,i->call(i,INVOKESTATIC,SNAPSHOT,"tryQuery",QUERY));
        if(patched)return queries==1;
        if(queries!=0)return false;
        return g+3<a.size()
            &&a.get(g+1) instanceof LdcInsnNode literal&&literal.cst instanceof Type type&&SD.equals(type.getDescriptor())
            &&call(a.get(g+2),INVOKEVIRTUAL,REPO,"getList",RLIST)
            &&a.get(g+3) instanceof VarInsnNode store&&store.getOpcode()==ASTORE;
    }
    private static int engineSlot(List<AbstractInsnNode> a){
        int at=one(a,i->call(i,INVOKESTATIC,ENGINE,"getInstance","()L"+ENGINE+";"),"CombatEngine.getInstance");
        need(at+1<a.size(),"engine local store");
        return slot(a.get(at+1),ASTORE);
    }
    private static boolean readsOwner(AbstractInsnNode i){
        return call(i,INVOKEVIRTUAL,SHIP,"getOwner","()I")&&!((MethodInsnNode)i).itf;
    }
    private static String ownField(Scan kind){
        return kind==Scan.D_INSTANCE?D_OWN:(VersionProfile.current().isRc10()?OO_OWN_RC10:OO_OWN_RC8);
    }
    // The store is in the straight-line entry block. Forward branches after it are
    // real vanilla code: allow them within the prefix, but never a re-entry from the tail.
    private static int ownerSlot(MethodNode m,List<AbstractInsnNode> a,int g,ClassNode n,Scan kind){
        int ow=one(a.subList(0,g),ThreatShipSnapshotPatch::readsOwner,"entry Ship.getOwner");
        need(ow+1<g,"owner store before getObjects");
        if(kind==Scan.D_STATIC)need(ow>=1&&v(a.get(ow-1),ALOAD,0),"owner comes from ship parameter");
        else need(ow>=2&&v(a.get(ow-2),ALOAD,0)&&f(a.get(ow-1),GETFIELD,n.name,ownField(kind),SD),
                "owner comes from this ship field");
        int local=slot(a.get(ow+1),ISTORE);
        need(local>=0,"owner local");
        int store=m.instructions.indexOf(a.get(ow+1));
        int last=m.instructions.indexOf(a.get(g));
        // If already rewritten, protect the injected argument evaluation through tryQuery as well.
        if(g+1<a.size()&&a.get(g+1).getOpcode()==DUP){
            int query=one(a,i->call(i,INVOKESTATIC,SNAPSHOT,"tryQuery",QUERY),"guarded query");
            need(query>g,"query after getObjects");
            last=m.instructions.indexOf(a.get(query));
        }
        if(!m.tryCatchBlocks.isEmpty()){
            need(kind==Scan.D_STATIC,"owner prefix handlers");
            AiFleetStrengthSetPatch.scoped(m);
            var h=m.tryCatchBlocks.get(0);
            need(m.instructions.indexOf(h.start)>last&&m.instructions.indexOf(h.handler)>last,"owner prefix must not be handler-covered");
        }
        for(int k=0;k<a.size();k++){
            AbstractInsnNode i=a.get(k);
            int op=i.getOpcode(),pc=m.instructions.indexOf(i);
            if(pc<=store)need(!(i instanceof JumpInsnNode||i instanceof TableSwitchInsnNode||i instanceof LookupSwitchInsnNode
                    ||op==ATHROW||op==RET||(op>=IRETURN&&op<=RETURN)),"nonlinear entry before owner store");
            need(op!=JSR&&op!=RET,"unproven subroutine return into owner prefix");
            if(pc>store&&pc<=last){
                if(i instanceof IincInsnNode inc)need(inc.var!=local,"owner incremented");
                if(i instanceof VarInsnNode w&&op>=ISTORE&&op<=ASTORE)
                    need(w.var!=local&&(!(op==LSTORE||op==DSTORE)||w.var+1!=local),"owner local overwritten");
            }
            if(i instanceof JumpInsnNode j)checkOwnerEdge(m,pc,j.label,store,last);
            if(i instanceof TableSwitchInsnNode t){
                checkOwnerEdge(m,pc,t.dflt,store,last);
                for(LabelNode l:t.labels)checkOwnerEdge(m,pc,l,store,last);
            }
            if(i instanceof LookupSwitchInsnNode t){
                checkOwnerEdge(m,pc,t.dflt,store,last);
                for(LabelNode l:t.labels)checkOwnerEdge(m,pc,l,store,last);
            }
        }
        return local;
    }
    private static void checkOwnerEdge(MethodNode m,int source,LabelNode label,int store,int last){
        AbstractInsnNode dest=label;
        while(dest!=null&&dest.getOpcode()<0)dest=dest.getNext();
        int to=dest==null?-1:m.instructions.indexOf(dest);
        need(to>=0,"missing branch target");
        need(to>last||(to>store&&source>store&&source<=last),"external entry or jump into owner definition");
    }
    private static void verifyPrefix(MethodNode m,ClassNode n,boolean patched,Scan kind){
        List<AbstractInsnNode> a=ops(m);
        int g=one(a,i->call(i,INVOKEVIRTUAL,ENGINE,"getObjects",GET_OBJECTS),"getObjects");
        int engine=engineSlot(a),owner=ownerSlot(m,a,g,n,kind);
        need(v(a.get(g-1),ALOAD,engine),"getObjects engine receiver");
        need(count(a,i->call(i,INVOKESTATIC,SNAPSHOT,"tryQuery",QUERY))==(patched?1:0),"snapshot call count");
        if(!patched){
            need(g+3<a.size()
                &&a.get(g+1) instanceof LdcInsnNode literal&&literal.cst instanceof Type type&&SD.equals(type.getDescriptor()),
                "ship class literal");
            need(call(a.get(g+2),INVOKEVIRTUAL,REPO,"getList",RLIST),"repository getList");
            need(a.get(g+3) instanceof VarInsnNode store&&store.getOpcode()==ASTORE,"list store");
            return;
        }
        need(a.get(g+1).getOpcode()==DUP,"preserve original repository receiver");
        int i=g+2;
        if(kind==Scan.D_STATIC){
            need(v(a.get(i++),ALOAD,0)&&v(a.get(i++),FLOAD,1),"D static center/radius");
        }else{
            need(v(a.get(i++),ALOAD,0)&&f(a.get(i++),GETFIELD,n.name,ownField(kind),SD),"instance center");
            AbstractInsnNode radius=a.get(i++);
            need(kind==Scan.D_INSTANCE?radius instanceof LdcInsnNode r&&Float.valueOf(PREFIX_RADIUS).equals(r.cst)
                    :v(radius,FLOAD,3),"instance radius");
        }
        need(v(a.get(i++),ILOAD,owner)
                &&a.get(i++).getOpcode()==(kind==Scan.D_STATIC?ICONST_1:ICONST_0)
                &&call(a.get(i++),INVOKESTATIC,SNAPSHOT,"tryQuery",QUERY),"tryQuery arguments and descriptor");
        need(a.get(i++).getOpcode()==DUP,"duplicate nullable hit");
        AbstractInsnNode hit=a.get(i++);
        need(hit instanceof JumpInsnNode&&hit.getOpcode()==IFNONNULL,"branch to hit");
        need(a.get(i++).getOpcode()==POP,"discard null on miss");
        need(a.get(i++) instanceof LdcInsnNode lit&&Type.getType(SD).equals(lit.cst)
                &&call(a.get(i++),INVOKEVIRTUAL,REPO,"getList",RLIST),"original caller literal and virtual call");
        AbstractInsnNode done=a.get(i++);
        need(done instanceof JumpInsnNode&&done.getOpcode()==GOTO,"miss jumps to merge");
        need(target((JumpInsnNode)hit)==a.get(i)&&a.get(i++).getOpcode()==SWAP&&a.get(i++).getOpcode()==POP,
                "hit drops original receiver");
        need(target((JumpInsnNode)done)==a.get(i)&&a.get(i) instanceof VarInsnNode store&&store.getOpcode()==ASTORE,
                "both paths merge at original list store");
    }
    private static AbstractInsnNode target(JumpInsnNode jump){
        AbstractInsnNode node=jump.label;
        while(node!=null&&node.getOpcode()<0)node=node.getNext();
        return node;
    }
    private static void verifyD(ClassNode n,boolean patched){
        need(D.equals(n.name),"D class");
        need(countAll(n,i->call(i,INVOKEVIRTUAL,REPO,"getList",RLIST))==2,"D getList(Ship) count");
        var prefix=n.methods.stream()
            .filter(m->m.desc.equals("(F)V")&&(m.access&ACC_STATIC)==0&&hasPrefixSite(m,patched)).toList();
        need(prefix.size()==1,"unique D prefix scan");
        var instance=prefix.get(0);
        hasFlags(instance,ACC_PRIVATE);
        need(instance.tryCatchBlocks.isEmpty(),"D prefix scan handlers");
        verifyPrefix(instance,n,patched,Scan.D_INSTANCE);
        var staticScan=n.methods.stream()
            .filter(m->m.desc.equals(D_STATIC_DESC)&&(m.access&ACC_STATIC)!=0&&hasPrefixSite(m,patched)).toList();
        need(staticScan.size()==1,"unique D static prefix scan");
        var stat=staticScan.get(0);
        hasFlags(stat,ACC_PUBLIC|ACC_STATIC);
        // ownerSlot certifies the optional fleet-strength cleanup strictly after the prefix.
        verifyPrefix(stat,n,patched,Scan.D_STATIC);
    }
    private static void verifyOo(ClassNode n,boolean patched){
        VersionProfile profile=VersionProfile.current();
        need(profile!=VersionProfile.UNKNOWN,"known profile for incoming scan");
        boolean rc10=profile.isRc10();
        need(n.name.equals(rc10?OO10:OO8),"incoming class for profile");
        need(countAll(n,i->call(i,INVOKEVIRTUAL,REPO,"getList",RLIST))==1,"incoming getList(Ship) count");
        String desc=rc10?OO10_DESC:OO8_DESC;
        var matches=n.methods.stream()
            .filter(m->m.desc.equals(desc)&&(m.access&ACC_STATIC)==0&&hasPrefixSite(m,patched)).toList();
        need(matches.size()==1,"unique incoming prefix scan");
        var incoming=matches.get(0);
        need((incoming.access&(ACC_PUBLIC|ACC_PRIVATE|ACC_PROTECTED))==ACC_PUBLIC,"incoming scan access");
        need(incoming.tryCatchBlocks.isEmpty(),"incoming scan handlers");
        verifyPrefix(incoming,n,patched,Scan.OO_INSTANCE);
    }
    private void verify(ClassNode n,boolean patched){
        need(targetCandidateFilter(n.name),"target class for profile");
        if(D.equals(n.name))verifyD(n,patched);
        else verifyOo(n,patched);
    }

    public MatchPlan inspect(ClassNode input){
        try{
            verify(input,false);
            return MatchPlan.hit(ID,VersionProfile.current().name());
        }catch(Drift|IndexOutOfBoundsException failure){
            return MatchPlan.miss(ID+": "+failure.getMessage());
        }
    }
    public void apply(ClassNode n,MatchPlan plan){
        need(targetCandidateFilter(n.name),"target class for profile");
        if(D.equals(n.name)){
            verifyD(n,false);
            for(MethodNode m:n.methods){
                if(!hasPrefixSite(m,false))continue;
                if(m.desc.equals("(F)V")&&(m.access&ACC_STATIC)==0)replace(m,Scan.D_INSTANCE,n);
                else if(m.desc.equals(D_STATIC_DESC)&&(m.access&ACC_STATIC)!=0)replace(m,Scan.D_STATIC,n);
                else throw new Drift("unexpected D prefix method "+m.name+m.desc);
            }
            verifyD(n,true);
        }else{
            verifyOo(n,false);
            boolean rc10=VersionProfile.current().isRc10();
            String desc=rc10?OO10_DESC:OO8_DESC;
            for(MethodNode m:n.methods){
                if(!hasPrefixSite(m,false))continue;
                need(m.desc.equals(desc)&&(m.access&ACC_STATIC)==0,"incoming prefix method");
                replace(m,Scan.OO_INSTANCE,n);
            }
            verifyOo(n,true);
        }
    }
    @Override public void onCommit(ClassLoader loader,String internalName){
        ThreatShipSnapshot.enable(loader,internalName);
    }
    @Override public void onReject(ClassLoader loader,String internalName){
        ThreatShipSnapshot.disable(loader,internalName);
    }
    private static InsnList replacement(Scan kind,ClassNode n,int ownerSlot){
        InsnList query=kind==Scan.D_STATIC?seq(ld(0),new VarInsnNode(FLOAD,1)):
            seq(ld(0),fld(GETFIELD,n.name,ownField(kind),SD),
                kind==Scan.D_INSTANCE?new LdcInsnNode(PREFIX_RADIUS):new VarInsnNode(FLOAD,3));
        query.add(new VarInsnNode(ILOAD,ownerSlot));
        query.add(new InsnNode(kind==Scan.D_STATIC?ICONST_1:ICONST_0));
        query.add(new MethodInsnNode(INVOKESTATIC,SNAPSHOT,"tryQuery",QUERY,false));
        return query;
    }
    private static void replace(MethodNode m,Scan kind,ClassNode n){
        List<AbstractInsnNode> a=ops(m);
        int g=one(a,i->call(i,INVOKEVIRTUAL,ENGINE,"getObjects",GET_OBJECTS),"getObjects");
        AbstractInsnNode literal=a.get(g+1), list=a.get(g+2);
        need(literal instanceof LdcInsnNode&&list instanceof MethodInsnNode,"repository site nodes");
        guardVanillaSite(m,literal,list,replacement(kind,n,ownerSlot(m,a,g,n,kind)));
    }

    /** Keep the literal and virtual call in their original caller (class identity and exception semantics). */
    static void guardVanillaSite(MethodNode m,AbstractInsnNode literal,AbstractInsnNode list,InsnList query){
        LabelNode hit=new LabelNode(),done=new LabelNode();
        InsnList before=new InsnList();
        before.add(new InsnNode(DUP));
        before.add(query);
        before.add(new InsnNode(DUP));
        before.add(new JumpInsnNode(IFNONNULL,hit));
        before.add(new InsnNode(POP));
        m.instructions.insertBefore(literal,before);
        m.instructions.insert(list,seq(new JumpInsnNode(GOTO,done),hit,new InsnNode(SWAP),new InsnNode(POP),done));
    }
    public boolean postVerify(ClassNode output){
        try{
            verify(output,true);
            return true;
        }catch(RuntimeException failure){
            return false;
        }
    }
    public boolean postVerify(ClassNode original,ClassNode output){
        if(!postVerify(output))return false;
        try{
            need(original.name.equals(output.name),"class name");
            need(original.fields.size()==output.fields.size()&&original.methods.size()==output.methods.size(),"member count");
            for(int i=0;i<original.fields.size();i++){
                var before=original.fields.get(i);var after=output.fields.get(i);
                need(before.access==after.access&&before.name.equals(after.name)&&before.desc.equals(after.desc)
                    &&Objects.equals(before.signature,after.signature)&&Objects.equals(before.value,after.value),
                    "field unchanged "+before.name);
            }
            for(int i=0;i<original.methods.size();i++){
                var before=original.methods.get(i);var after=output.methods.get(i);
                need(before.name.equals(after.name)&&before.desc.equals(after.desc)&&before.access==after.access,
                    "method unchanged "+before.name+before.desc);
                if(hasPrefixSite(after,true))
                    need(count(ops(before),ThreatShipSnapshotPatch::readsOwner)==count(ops(after),ThreatShipSnapshotPatch::readsOwner),
                        "Ship.getOwner invocation count changed "+before.name+before.desc);
                need(before.tryCatchBlocks.size()==after.tryCatchBlocks.size(),"handler count "+before.name+before.desc);
                for(int j=0;j<before.tryCatchBlocks.size();j++){
                    need(Objects.equals(before.tryCatchBlocks.get(j).type,after.tryCatchBlocks.get(j).type),
                        "handler type "+before.name+before.desc);
                }
            }
            return true;
        }catch(RuntimeException failure){
            return false;
        }
    }
}
