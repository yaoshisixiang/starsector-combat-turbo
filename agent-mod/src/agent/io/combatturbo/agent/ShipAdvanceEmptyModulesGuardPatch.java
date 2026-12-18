package io.combatturbo.agent;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
public final class ShipAdvanceEmptyModulesGuardPatch extends ShipEpochPatch {
    static final String TARGET="com/fs/starfarer/combat/entities/Ship", WG="com/fs/starfarer/combat/systems/WeaponGroup",
        SET="java/util/Set", HS="java/util/HashSet", LIST="java/util/List", D="Ljava/util/List;", COLL="(Ljava/util/Collection;)Z";
    public ShipAdvanceEmptyModulesGuardPatch(){super("ship-advance-empty-modules-guard","Skip or reuse the temporary weapon set","io$ct$weaponSet");}
    record Sites(MethodNode m,List<AbstractInsnNode>a,int alloc,int add,int test,int end,int slot,String field){}
    void check(ClassNode n,boolean patched){if(patched)checkPatched(n,2);else sites(n,false);}
    Sites sites(ClassNode n,boolean patched){
        var m=method(n,"advance","(F)V");need((m.access&(ACC_STATIC|ACC_NATIVE|ACC_ABSTRACT))==0,"advance flags");
        var a=ops(m);
        int add=one(a,i->call(i,INVOKEINTERFACE,SET,"addAll",COLL),"weapon union");
        need(call(a.get(add-1),INVOKEVIRTUAL,WG,"getWeapons","()"+D)&&a.get(add+1).getOpcode()==POP,"weapon group accumulation");
        int s=slot(a.get(add-3),ALOAD);need(s>1&&slot(a.get(add-2),ALOAD)!=s,"separate group and set slots");

        int alloc=-1;
        for(int k=0;k<add;k++)if(type(a.get(k),NEW,HS)&&a.get(k+1).getOpcode()==DUP&&call(a.get(k+2),INVOKESPECIAL,HS,"<init>","()V")&&v(a.get(k+3),ASTORE,s)){
            need(alloc<0,"ambiguous set initialization");alloc=k;
        }
        need(alloc>=0,"matching set initialization");
        int test=-1;
        for(int k=add+2;k<a.size();k++)if(call(a.get(k),INVOKEINTERFACE,SET,"contains","(Ljava/lang/Object;)Z")&&v(a.get(k-2),ALOAD,s)&&a.get(k-1).getOpcode()==ALOAD){
            need(test<0,"ambiguous set use");test=k;
        }
        need(test>=0&&(a.get(test+1).getOpcode()==IFEQ||a.get(test+1).getOpcode()==IFNE),"contains branch");
        int modules=-1;
        for(int k=add+2;k<test;k++)if(v(a.get(k),ALOAD,0)&&f(a.get(k+1),GETFIELD,TARGET,null,D)&&call(a.get(k+2),INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;")){
            need(modules<0,"ambiguous module iterator");modules=k;
        }
        need(modules>=0,"missing module iterator");String field=((FieldInsnNode)a.get(modules+1)).name;
        need(n.fields.stream().filter(x->x.name.equals(field)&&x.desc.equals(D)&&(x.access&ACC_STATIC)==0).count()==1,"module list field");
        // Follow the iterator's hasNext/backedge (ECJ bottom-tested or javac top-tested).
        int iter=slot(a.get(modules+3),ASTORE), end=-1;
        for(int j=modules+4;j<a.size();j++)if(v(a.get(j),ALOAD,iter)&&call(a.get(j+1),INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")&&a.get(j+2) instanceof JumpInsnNode branch){
            int dest=a.indexOf(real(branch.label));
            if(j>test&&branch.getOpcode()==IFNE&&dest>modules+3&&dest<test)end=j+2;
            if(j<test&&branch.getOpcode()==IFEQ&&dest>test)end=dest-1;
            break;
        }
        need(end>test,"module loop bounds");
        for(int k=alloc+4;k<=end;k++)if(a.get(k) instanceof VarInsnNode x&&x.var==s)
            need(k==add-3||k==test-2||patched&&(k==add-5||k==test-4),"other set slot use");
        Set<AbstractInsnNode> exits=new HashSet<>();
        for(int i=modules+4;i<=end;i++)if(jumps(a.get(i),IFEQ,a.get(end+1))&&v(a.get(i-2),ALOAD,iter)&&call(a.get(i-1),INVOKEINTERFACE,ITER,"hasNext","()Z"))exits.add(a.get(i));
        region(n,m,a,alloc+4,end,exits);
        noReadAfter(m,a.get(alloc+3),a.get(end),s);
        return new Sites(m,a,alloc,add,test,end,s,field);
    }
    public void apply(ClassNode n,MatchPlan plan){
        var p=sites(n,false);var a=p.a();var ins=p.m().instructions;
        var start=new LabelNode();int s=p.slot();
        replaceAllocation(n,p.m(),a,p.alloc(),s,p.field(),null,start);
        var done=new LabelNode();ins.insert(a.get(p.add()+1),done);
        ins.insertBefore(a.get(p.add()-3),seq(ld(s),new JumpInsnNode(IFNULL,done)));
        var b=(JumpInsnNode)a.get(p.test()+1);var no=b.label;
        if(b.getOpcode()==IFNE){no=new LabelNode();ins.insert(b,no);}
        ins.insertBefore(a.get(p.test()-2),seq(ld(s),new JumpInsnNode(IFNULL,no)));
        cleanup(p.m(),a.get(p.end()),start,s,List.of());
        for(int i=p.test()-1;i>p.add();i--)if(jumps(a.get(i),IFEQ,a.get(p.end()+1))&&call(a.get(i-1),INVOKEINTERFACE,ITER,"hasNext","()Z"))
            ((JumpInsnNode)a.get(i)).label=p.m().tryCatchBlocks.get(0).end;
    }
}