package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Serialize only the stock cooldown decision and marker commit, not the ship scan. */
final class BehaviorCommitPatch implements CombatPatch, Opcodes {
    private static final String E=CollectionGuardPatch.ENGINE,T=CollectionGuardPatch.TIMEOUT;
    private static final String GET_TIMEOUT="()L"+T+";";
    public String id(){return "wave4-ai-guard-behavior-commit";}
    public String description(){return "Wave 4 stock behavior cooldown decision and marker commit";}
    public boolean defaultEnabled(){return false;}
    static String target(){return target(VersionProfile.current());}
    static String target(VersionProfile p){return "com/fs/starfarer/combat/ai/"+(p.isRc10()?"L":"N");}
    public boolean targetCandidateFilter(String n){return target().equals(n);}
    private static MethodNode method(ClassNode n){
        var m=n.methods.stream().filter(x->x.name.equals("o00000")&&x.desc.equals("()Ljava/util/List;")&&(x.access&ACC_STATIC)==0).toList();
        return m.size()==1?m.get(0):null;
    }
    private static boolean call(AbstractInsnNode n,String owner,String name,String desc){
        return n instanceof MethodInsnNode m&&m.owner.equals(owner)&&m.name.equals(name)&&m.desc.equals(desc);
    }
    private static AbstractInsnNode previous(AbstractInsnNode n){
        do{n=n.getPrevious();}while(n!=null&&n.getOpcode()<0);
        return n;
    }
    private static List<AbstractInsnNode> tail(MethodNode m){
        if(m==null||!m.tryCatchBlocks.isEmpty())return List.of();
        var ops=Arrays.stream(m.instructions.toArray()).filter(x->x.getOpcode()>=0).toList();
        int i=-1;
        for(int j=0;j<ops.size();j++)if(call(ops.get(j),T,"contains","(Ljava/lang/Object;)Z")){if(i>=0)return List.of();i=j;}
        if(i<7||!call(ops.get(i-3),E,"getInstance","()L"+E+";")||!call(ops.get(i-2),E,"getCustomDataWithTimeout",GET_TIMEOUT)
            ||!(ops.get(i-7) instanceof VarInsnNode score)||score.getOpcode()!=FLOAD||score.var!=8
            ||!(ops.get(i-6) instanceof LdcInsnNode limit)||!Float.valueOf(4f).equals(limit.cst)
            ||ops.get(i-5).getOpcode()!=FCMPL||ops.get(i-4).getOpcode()!=IFLT)return List.of();
        var tail=ops.subList(i-7,ops.size());
        // Pin the complete tail's calls. In particular, no ship/AI/Mod callbacks under this monitor.
        var actual=tail.stream().filter(x->x instanceof MethodInsnNode).map(x->{var c=(MethodInsnNode)x;return c.owner+"."+c.name+c.desc;}).toList();
        String instance=E+".getInstance()L"+E+";", timeout=E+".getCustomDataWithTimeout"+GET_TIMEOUT;
        String empty="java/util/List.isEmpty()Z",bool="java/lang/Boolean.valueOf(Z)Ljava/lang/Boolean;",
            set=T+".set(Ljava/lang/Object;Ljava/lang/Object;F)V";
        if(!actual.equals(List.of(instance,timeout,T+".contains(Ljava/lang/Object;)Z",empty,instance,timeout,bool,"java/lang/Math.random()D",set,
            empty,instance,E+".getCustomData()Ljava/util/Map;",bool,"java/util/Map.put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
            instance,timeout,bool,set)))return List.of();
        if(tail.stream().filter(x->x.getOpcode()==ARETURN).count()!=2||tail.get(tail.size()-1).getOpcode()!=ARETURN)return List.of();
        var start=tail.get(0);
        var nodes=Arrays.asList(m.instructions.toArray());
        // The only outside edge into the critical section must enter at its beginning.
        for(var n:nodes)if(n instanceof JumpInsnNode jump){
            int from=nodes.indexOf(n),to=nodes.indexOf(jump.label),begin=nodes.indexOf(start);
            if(from<begin&&to>=begin)return List.of();
            if(from>=begin&&to<begin){
                var q=jump.label.getNext();
                while(q!=null&&q.getOpcode()<0)q=q.getNext();
                if(q!=start)return List.of();
            }
        }
        return tail;
    }
    public MatchPlan inspect(ClassNode n){return targetCandidateFilter(n.name)&&VersionProfile.current()!=VersionProfile.UNKNOWN&&!tail(method(n)).isEmpty()
        ?MatchPlan.hit(id(),n.name):MatchPlan.miss(id()+": stock cooldown commit changed");}
    public void apply(ClassNode n,MatchPlan p){
        var m=method(n);var t=tail(m);int lock=m.maxLocals++;
        var begin=new LabelNode();var end=new LabelNode();var handler=new LabelNode();var unlockReturn=new LabelNode();
        var enter=new InsnList();
        enter.add(new MethodInsnNode(INVOKESTATIC,E,"getInstance","()L"+E+";",false));
        enter.add(new MethodInsnNode(INVOKEVIRTUAL,E,"getCustomDataWithTimeout",GET_TIMEOUT,false));
        enter.add(new InsnNode(DUP));enter.add(new VarInsnNode(ASTORE,lock));enter.add(new InsnNode(MONITORENTER));enter.add(begin);
        m.instructions.insertBefore(t.get(0),enter);
        // Return value remains on the stack across GOTO and unlock.
        for(var i:t)if(i.getOpcode()==ARETURN)m.instructions.set(i,new JumpInsnNode(GOTO,unlockReturn));
        m.instructions.add(end);m.instructions.add(unlockReturn);m.instructions.add(new VarInsnNode(ALOAD,lock));
        m.instructions.add(new InsnNode(MONITOREXIT));m.instructions.add(new InsnNode(ARETURN));
        m.instructions.add(handler);m.instructions.add(new VarInsnNode(ALOAD,lock));
        m.instructions.add(new InsnNode(MONITOREXIT));m.instructions.add(new InsnNode(ATHROW));
        m.tryCatchBlocks.add(new TryCatchBlockNode(begin,end,handler,null));
    }
    public boolean postVerify(ClassNode n){
        var m=method(n);
        if(!targetCandidateFilter(n.name)||m==null||m.tryCatchBlocks.size()!=1)return false;
        var t=m.tryCatchBlocks.get(0);
        if(t.type!=null||previous(t.start).getOpcode()!=MONITORENTER)return false;
        var save=previous(previous(t.start));
        if(!(save instanceof VarInsnNode lock)||lock.getOpcode()!=ASTORE||
            !call(previous(previous(save)),E,"getCustomDataWithTimeout",GET_TIMEOUT))return false;
        int enter=0,exit=0,ret=0,throwsEx=0;
        var nodes=Arrays.asList(m.instructions.toArray());
        int start=nodes.indexOf(t.start),end=nodes.indexOf(t.end),handler=nodes.indexOf(t.handler);
        for(int i=0;i<nodes.size();i++){
            var op=nodes.get(i);
            switch(op.getOpcode()){
                case MONITORENTER -> enter++;
                case MONITOREXIT -> {
                    if(!(previous(op) instanceof VarInsnNode v)||v.getOpcode()!=ALOAD||v.var!=lock.var||i<end)return false;
                    exit++;
                }
                case ARETURN -> {
                    if(i>=start&&i<end)return false;
                    if(i>=end&&i<handler&&previous(op).getOpcode()==MONITOREXIT)ret++;
                }
                case ATHROW -> {if(i>handler&&previous(op).getOpcode()==MONITOREXIT)throwsEx++;}
                default -> {}
            }
        }
        return enter==1&&exit==2&&ret==1&&throwsEx==1;
    }
}
