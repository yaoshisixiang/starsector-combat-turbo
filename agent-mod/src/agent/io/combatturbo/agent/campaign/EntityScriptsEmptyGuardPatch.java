package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Elide a guaranteed empty snapshot, without changing custom List or vanilla null semantics. */
public final class EntityScriptsEmptyGuardPatch implements CombatPatch {
    static final String TARGET="com/fs/starfarer/campaign/BaseCampaignEntity";
    static final String LIST="Ljava/util/List;", ARRAY="java/util/ArrayList";
    public String id(){ return "campaign-entity-scripts-empty-guard"; }
    public String description(){ return "Skip empty vanilla entity-script snapshots"; }
    public boolean defaultEnabled(){ return true; }
    public boolean targetCandidateFilter(String name){ return TARGET.equals(name); }
    public MatchPlan inspectDependencies(ClassLoader loader,ClassNode c,MatchPlan p){
        return loader==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("system loader required");
    }
    private static MethodNode method(ClassNode c){
        return c.methods.stream().filter(m->m.name.equals("runScripts")&&m.desc.equals("(F)V")).findFirst().orElseThrow();
    }
    private static AbstractInsnNode[] shape(ClassNode c) {
        MethodNode m=method(c);
        var a=java.util.Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toArray(AbstractInsnNode[]::new);
        if (!TARGET.equals(c.name)||m.access!=ACC_PRIVATE||!m.tryCatchBlocks.isEmpty()||
            c.fields.stream().noneMatch(f->f.name.equals("scripts")&&f.desc.equals(LIST)&&f.access==ACC_PRIVATE)||
            a.length!=44||
            !(a[0] instanceof TypeInsnNode t&&t.getOpcode()==NEW&&t.desc.equals(ARRAY))||
            a[1].getOpcode()!=DUP||!(a[2] instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==0)||
            !(a[3] instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD&&f.owner.equals(TARGET)&&f.name.equals("scripts")&&f.desc.equals(LIST))||
            !MarketFastpathPatch.call(a[4],INVOKESPECIAL,ARRAY,"<init>","(Ljava/util/Collection;)V")||
            !(a[5] instanceof VarInsnNode s&&s.getOpcode()==ASTORE&&s.var==2)||
            !(a[6] instanceof VarInsnNode l&&l.getOpcode()==ALOAD&&l.var==2)||
            !MarketFastpathPatch.call(a[7],INVOKEINTERFACE,"java/util/List","iterator","()Ljava/util/Iterator;")||
            !(a[8] instanceof VarInsnNode captured&&captured.getOpcode()==ASTORE&&captured.var==4)||
            a[a.length-1].getOpcode()!=RETURN)throw new IllegalStateException("RC8 snapshot shape changed");
        int snapshots=0;
        for(var i:a){
            if(MarketFastpathPatch.call(i,INVOKESPECIAL,ARRAY,"<init>","(Ljava/util/Collection;)V"))snapshots++;
            if(i instanceof JumpInsnNode j){
                var destination=MarketFastpathPatch.next(j.label);
                for(int k=0;k<10;k++)if(destination==a[k])throw new IllegalStateException("branch into snapshot prologue");
            }else if(i instanceof LookupSwitchInsnNode||i instanceof TableSwitchInsnNode)
                throw new IllegalStateException("unexpected script switch");
        }
        if(snapshots!=1)throw new IllegalStateException("snapshot count");
        // Empty snapshots skip the exact same path as vanilla's first hasNext()==false.
        if(!(a[9] instanceof JumpInsnNode entry&&entry.getOpcode()==GOTO&&
             MarketFastpathPatch.next(entry.label)==a[a.length-4]&&
             a[a.length-4] instanceof VarInsnNode it&&it.getOpcode()==ALOAD&&it.var==4&&
             MarketFastpathPatch.call(a[a.length-3],INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")&&
             a[a.length-2] instanceof JumpInsnNode loop&&loop.getOpcode()==IFNE&&MarketFastpathPatch.next(loop.label)==a[10]))
            throw new IllegalStateException("RC8 empty continuation changed");
        return a;
    }
    public MatchPlan inspect(ClassNode c){
        try{shape(c);return MatchPlan.hit(id(),"RC8 entity script snapshot");}
        catch(RuntimeException ex){return MatchPlan.miss("unexpected entity script snapshot shape");}
    }
    public void apply(ClassNode c,MatchPlan p){
        var a=shape(c);MethodNode m=method(c);int list=m.maxLocals++;
        var g=new InsnList();var slow=new LabelNode();
        g.add(new VarInsnNode(ALOAD,0));g.add(a[3].clone(null));g.add(new VarInsnNode(ASTORE,list));
        g.add(new VarInsnNode(ALOAD,list));g.add(new JumpInsnNode(IFNULL,slow));
        g.add(new VarInsnNode(ALOAD,list));
        g.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false));
        g.add(new LdcInsnNode(Type.getObjectType(ARRAY)));g.add(new JumpInsnNode(IF_ACMPNE,slow));
        g.add(new VarInsnNode(ALOAD,list));g.add(new TypeInsnNode(CHECKCAST,ARRAY));
        g.add(new MethodInsnNode(INVOKEVIRTUAL,ARRAY,"isEmpty","()Z",false));g.add(new JumpInsnNode(IFEQ,slow));
        g.add(new InsnNode(RETURN));g.add(slow);
        // Prepend before all original labels: no existing branch can enter with an uninitialized local.
        m.instructions.insert(g);
        m.instructions.set(a[2],new VarInsnNode(ALOAD,list));m.instructions.remove(a[3]);
    }
    public boolean postVerify(ClassNode c){
        return StructuralMatcher.calls(method(c),INVOKEVIRTUAL,ARRAY,"isEmpty","()Z")==1&&
               StructuralMatcher.calls(method(c),INVOKESPECIAL,ARRAY,"<init>","(Ljava/util/Collection;)V")==1;
    }
}


