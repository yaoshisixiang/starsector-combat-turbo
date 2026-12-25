package io.combatturbo.agent.ai;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import java.util.*;
import org.objectweb.asm.Type;

/** Pin the original RC8 grid/list/iterator and protect the entire dispatch region. */
public final class ParallelAiLoopPatch implements CombatPatch {
    static final String ENGINE="com/fs/starfarer/combat/CombatEngine";
    private static final String SHIP="Lcom/fs/starfarer/combat/entities/Ship;";
    private static final String REPO="com/fs/util/container/repo/ObjectRepository";
    private static final String AI="com/fs/starfarer/combat/ai/AI", AI_DESC="()L"+AI+";";
    private static final String PROF="com/fs/profiler/Profiler", LIST="java/util/List", ITER="java/util/Iterator";
    private static final String BEGIN="(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V";

    record Site(MethodNode method, AbstractInsnNode pop, VarInsnNode list,
                AbstractInsnNode actor, AbstractInsnNode exit, FieldInsnNode player, FieldInsnNode shuttle,
                MethodInsnNode grid) {}

    @Override public String id(){return "wave4-ai-parallel-loop";}
    @Override public String description(){return "Barrier-partition audited vanilla AI calls across owner and combat workers";}
    @Override public boolean defaultEnabled(){return false;}
    @Override public boolean targetCandidateFilter(String name){return ENGINE.equals(name);}

    @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode n,MatchPlan plan){
        if(loader!=ClassLoader.getSystemClassLoader())return MatchPlan.miss("AI loop bridge requires system loader");
        String problem=io.combatturbo.agent.GameSymbols.gateProblem(loader,io.combatturbo.agent.VersionProfile.detect(loader));
        return problem.isEmpty()?plan:MatchPlan.miss(problem);
    }
    static void need(boolean ok,String what){ if(!ok)throw new IllegalArgumentException(what); }
    static List<AbstractInsnNode> ops(MethodNode m){
        return Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
    }
    static AbstractInsnNode real(AbstractInsnNode i){while(i!=null && i.getOpcode()<0)i=i.getNext();return i;}
    static boolean op(List<AbstractInsnNode>a,int i,int opcode){return a.get(i).getOpcode()==opcode;}
    static boolean var(List<AbstractInsnNode>a,int i,int opcode,int slot){
        return a.get(i) instanceof VarInsnNode v && v.getOpcode()==opcode && v.var==slot;
    }
    static int slot(List<AbstractInsnNode>a,int i,int opcode){
        need(a.get(i) instanceof VarInsnNode v && v.getOpcode()==opcode,"expected local operand");
        return ((VarInsnNode)a.get(i)).var;
    }
    static boolean method(AbstractInsnNode i,int opcode,String owner,String n,String d){
        return i instanceof MethodInsnNode m && m.getOpcode()==opcode && m.owner.equals(owner)
            && (n==null||n.equals(m.name)) && (d==null||d.equals(m.desc));
    }
    static boolean jump(List<AbstractInsnNode>a,int i,int opcode,int to){
        return a.get(i) instanceof JumpInsnNode j && j.getOpcode()==opcode && real(j.label)==a.get(to);
    }
    static int one(List<AbstractInsnNode>a,java.util.function.Predicate<AbstractInsnNode> pred,String why){
        int found=-1;
        for(int i=0;i<a.size();i++)if(pred.test(a.get(i))){need(found<0,"ambiguous "+why);found=i;}
        need(found>=0,"missing "+why);return found;
    }
    static boolean constant(AbstractInsnNode i,String s){return i instanceof LdcInsnNode c && s.equals(c.cst);}
    static FieldInsnNode field(AbstractInsnNode i,String desc){
        need(i instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD&&f.owner.equals(ENGINE)&&f.desc.equals(desc),"field owner/type");
        return (FieldInsnNode)i;
    }

    static Site scan(ClassNode n){
        need(ENGINE.equals(n.name),"candidate owner");
        var ms=n.methods.stream().filter(m->m.name.equals("advanceInner")
            && ops(m).stream().anyMatch(i->constant(i,"Advancing entity AI"))).toList();
        need(ms.size()==1,"unique engine advanceInner with AI section");
        MethodNode m=ms.get(0);
        need((m.access&(ACC_STATIC|ACC_SYNCHRONIZED))==0 && m.desc.startsWith("(F"),"advanceInner receiver and amount");
        var p=n.methods.stream().filter(x->x.name.equals("getPlayerShip") && x.desc.equals("()"+SHIP)).toList();
        need(p.size()==1,"unique concrete player getter");
        var pa=ops(p.get(0));
        need(pa.size()==11&&p.get(0).tryCatchBlocks.isEmpty()&&var(pa,0,ALOAD,0)&&jump(pa,2,IFNONNULL,8)
            &&var(pa,3,ALOAD,0)&&method(pa.get(4),INVOKEVIRTUAL,ENGINE,null,"()V")
            &&var(pa,5,ALOAD,0)&&op(pa,7,ARETURN)&&var(pa,8,ALOAD,0)&&op(pa,10,ARETURN),"player getter fallback shape");
        FieldInsnNode player=field(pa.get(1),SHIP), shuttle=field(pa.get(6),SHIP);
        need(player.name.equals(field(pa.get(9),SHIP).name)&&!player.name.equals(shuttle.name)
            && n.fields.stream().filter(f->(f.access&ACC_STATIC)==0&&f.desc.equals(SHIP)
                    &&(f.name.equals(player.name)||f.name.equals(shuttle.name))).count()==2,"player/shuttle instance identities");

        var a=ops(m);
        int bin=one(a,i->constant(i,"Binning collidables"),"grid section");
        int start=one(a,i->constant(i,"Advancing entity AI"),"AI section");
        int next=one(a,i->constant(i,"Advancing entities"),"post-AI section");
        need(bin+6<start && start+16<next,"section order");
        need(method(a.get(bin+1),INVOKESTATIC,PROF,null,"(Ljava/lang/String;)V")
            && var(a,bin+2,ALOAD,0) && method(a.get(bin+3),INVOKEVIRTUAL,ENGINE,"resetAiGrids","()V")
            && var(a,bin+4,ALOAD,0) && method(a.get(bin+5),INVOKEVIRTUAL,ENGINE,"getAiGrid",null)
            && op(a,bin+6,POP),"AI grid result anchor");
        MethodInsnNode grid=(MethodInsnNode)a.get(bin+5);
        need(Type.getArgumentTypes(grid.desc).length==0 && Type.getReturnType(grid.desc).getSort()==Type.OBJECT,"AI grid descriptor");
        need(method(a.get(start+1),INVOKESTATIC,PROF,null,"(Ljava/lang/String;)V")
            && var(a,start+2,ALOAD,0),"AI section profiler/repository receiver");
        field(a.get(start+3),"L"+REPO+";");
        need(a.get(start+4) instanceof LdcInsnNode x && x.cst instanceof Type t
             && t.getSort()==Type.OBJECT,"entity list type");
        String entity=((Type)((LdcInsnNode)a.get(start+4)).cst).getInternalName();
        need(method(a.get(start+5),INVOKEVIRTUAL,REPO,"getList","(Ljava/lang/Class;)Ljava/util/List;"),"getList contract");
        int list=slot(a,start+6,ASTORE);
        need(var(a,start+7,ALOAD,list)&&method(a.get(start+8),INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;"),"entity iterator entry");
        int iter=slot(a,start+9,ASTORE);
        need(var(a,start+11,ALOAD,iter)&&method(a.get(start+12),INVOKEINTERFACE,ITER,"next","()Ljava/lang/Object;")
            &&a.get(start+13) instanceof TypeInsnNode cast&&cast.getOpcode()==CHECKCAST&&cast.desc.equals(entity),"iterator entity origin");
        int ship=slot(a,start+14,ASTORE);
        int ai=one(a.subList(start+15,next),i->method(i,INVOKEINTERFACE,entity,"getAI",AI_DESC),"loop AI getter")+start+15;
        int aiSlot=slot(a,ai+1,ASTORE);
        need(var(a,ai-1,ALOAD,ship)&&var(a,ai+2,ALOAD,aiSlot)&&var(a,ai+4,ALOAD,aiSlot)
            &&var(a,ai+5,FLOAD,1)&&op(a,ai+6,FLOAD)&&op(a,ai+7,FMUL)
            &&method(a.get(ai+8),INVOKEINTERFACE,AI,"advance","(F)V"),"AI advance receiver/amount");
        need(ai+14==next && var(a,ai+9,ALOAD,iter)
            &&method(a.get(ai+10),INVOKEINTERFACE,ITER,"hasNext","()Z")
            &&jump(a,ai+11,IFNE,start+11)&&jump(a,start+10,GOTO,ai+9)&&jump(a,ai+3,IFNULL,ai+9)
            &&method(a.get(ai+12),INVOKESTATIC,PROF,null,"()V")&&method(a.get(ai+13),INVOKESTATIC,PROF,null,"()V"),
            "normal loop backedge and exit");

        // No branch can enter the initialized-grid/active region, bypass normal
        // cleanup, or enter the injected actor point with unexpected provenance.
        var index=new IdentityHashMap<AbstractInsnNode,Integer>();
        for(int i=0;i<a.size();i++)index.put(a.get(i),i);
        int gridStore=bin+6, region=start+7, end=ai+11;
        for(int i=0;i<a.size();i++){
            var ins=a.get(i); var labels=new ArrayList<LabelNode>();
            if(ins instanceof JumpInsnNode j)labels.add(j.label);
            if(ins instanceof TableSwitchInsnNode s){labels.add(s.dflt);labels.addAll(s.labels);}
            if(ins instanceof LookupSwitchInsnNode s){labels.add(s.dflt);labels.addAll(s.labels);}
            if(i>=region&&i<=end)need(!(ins.getOpcode()>=IRETURN&&ins.getOpcode()<=RETURN)
                && ins.getOpcode()!=RET && ins.getOpcode()!=JSR,"early exit from active loop");
            for(LabelNode l:labels){
                int to=index.getOrDefault(real(l),a.size());
                if(to>=gridStore&&to<=end)need(i>=gridStore&&i<=end,"incoming control flow bypasses grid initialization");
                if(i>=region&&i<=end)need(to>=region&&to<=end,"loop branch bypasses cleanup");
                if(i<region)need(to<region||to>end,"branch bypasses begin");
                need(to<ai+4||to>ai+8,"branch bypasses actor provenance");
            }
        }
        for(var h:m.tryCatchBlocks){
            int hs=index.getOrDefault(real(h.start),a.size()), he=index.getOrDefault(real(h.end),a.size());
            int handler=index.getOrDefault(real(h.handler),a.size());
            need((he<=gridStore||hs>end) && (handler<gridStore||handler>end),"existing exception range or handler intersects scope");
        }
        return new Site(m,a.get(gridStore),(VarInsnNode)a.get(start+6),a.get(ai+4),a.get(end),player,shuttle,grid);
    }

    @Override public MatchPlan inspect(ClassNode n){
        try{for(String name:END_METHODS)endMethod(n,name,false);var s=scan(n);return MatchPlan.hit(s.method.name,s.method.desc);}
        catch(RuntimeException e){return MatchPlan.miss("AI loop scope: "+e.getMessage());}
    }


    private static final String RUN="io/combatturbo/agent/ai/ParallelAiRuntime", QUEUE="(Ljava/lang/Object;Ljava/lang/Object;F)Z", VOID="()V";
    private static MethodInsnNode call(String n,String d){return new MethodInsnNode(INVOKESTATIC,RUN,n,d,false);}
    private static final List<String> END_METHODS=List.of("doEndOfCombatProcessing","destroyInstance");
    private static MethodNode endMethod(ClassNode n,String name,boolean patched){
        var ms=n.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(VOID)).toList();
        need(ms.size()==1,"missing or ambiguous "+name);
        MethodNode m=ms.get(0);
        need(((m.access&ACC_STATIC)!=0)==name.equals("destroyInstance"),"end method shape");
        int exits=0,calls=0;
        for(var i:m.instructions){
            if(method(i,INVOKESTATIC,RUN,"onCombatEnd",VOID))calls++;
            if(i.getOpcode()!=RETURN)continue;
            exits++;
            if(patched){
                // No branch target, handler or exception boundary can bypass the hook.
                need(method(i.getPrevious(),INVOKESTATIC,RUN,"onCombatEnd",VOID),"unguarded "+name+" return");
            }
        }
        need(exits>0&&calls==(patched?exits:0),"teardown return/hook count "+name);
        return m;
    }
    public void apply(ClassNode node,MatchPlan plan){
        standalone(scan(node),plan);
        for(String name:END_METHODS){
            var m=endMethod(node,name,false);
            for(var i:m.instructions.toArray())if(i.getOpcode()==RETURN)m.instructions.insertBefore(i,call("onCombatEnd",VOID));
        }
    }
    private static void guard(MethodNode m,AbstractInsnNode push,AbstractInsnNode advance,int entity,int ai,int factor){
        var guard=new InsnList();var done=new LabelNode();
        guard.add(new VarInsnNode(ALOAD,entity));guard.add(new VarInsnNode(ALOAD,ai));
        guard.add(new VarInsnNode(FLOAD,1));guard.add(new VarInsnNode(FLOAD,factor));
        guard.add(new InsnNode(FMUL));guard.add(call("queue",QUEUE));guard.add(new JumpInsnNode(IFNE,done));
        m.instructions.insertBefore(push,guard);m.instructions.insert(advance,done);
    }
    private static void standalone(Site site,MatchPlan plan){
        var m=site.method();
        need(m.name.equals(plan.method())&&m.desc.equals(plan.desc()),"AI loop plan drift");
        var a=ops(m);int at=a.indexOf(site.actor());
        int entity=slot(a,at-5,ALOAD),ai=slot(a,at,ALOAD),factor=slot(a,at+2,FLOAD);
        int grid=m.maxLocals++, error=m.maxLocals++;
        m.instructions.set(site.pop(),new VarInsnNode(ASTORE,grid));
        LabelNode open=new LabelNode(),close=new LabelNode(),handler=new LabelNode(),done=new LabelNode();
        var begin=new InsnList();
        begin.add(open);begin.add(new VarInsnNode(ALOAD,0));begin.add(new VarInsnNode(ALOAD,grid));
        begin.add(new VarInsnNode(ALOAD,site.list().var));
        for(FieldInsnNode field:new FieldInsnNode[]{site.player(),site.shuttle()}){
            begin.add(new VarInsnNode(ALOAD,0));begin.add(new FieldInsnNode(GETFIELD,field.owner,field.name,field.desc));
        }
        begin.add(call("begin",BEGIN));m.instructions.insert(site.list(),begin);
        guard(m,site.actor(),a.get(at+4),entity,ai,factor);
        var end=new InsnList();end.add(call("finish",VOID));end.add(close);end.add(new JumpInsnNode(GOTO,done));
        end.add(handler);end.add(new VarInsnNode(ASTORE,error));end.add(call("abort",VOID));
        end.add(new VarInsnNode(ALOAD,error));end.add(new InsnNode(ATHROW));end.add(done);
        m.instructions.insert(site.exit(),end);m.tryCatchBlocks.add(new TryCatchBlockNode(open,close,handler,null));
    }
    @Override public boolean postVerify(ClassNode node){
        if(!ENGINE.equals(node.name))return false;
        try{for(String name:END_METHODS)endMethod(node,name,true);}catch(RuntimeException ex){return false;}
        for(var m:node.methods)if(m.name.equals("advanceInner")){
            var a=ops(m);
            if(a.stream().noneMatch(i->method(i,INVOKESTATIC,RUN,"queue",QUEUE)))continue;
            try {
                int q=one(a,i->method(i,INVOKESTATIC,RUN,"queue",QUEUE),"queue guard");
                int b=one(a,i->method(i,INVOKESTATIC,RUN,"begin",BEGIN),"dispatcher begin");
                int f=one(a,i->method(i,INVOKESTATIC,RUN,"finish",VOID),"dispatcher finish");
                int e=one(a,i->method(i,INVOKESTATIC,RUN,"abort",VOID),"dispatcher abort");
                var t=m.tryCatchBlocks.get(m.tryCatchBlocks.size()-1);
                return b<q&&q<f&&f<e&&a.get(f+1)==real(t.end)&&t.type==null
                    &&method(a.get(q+6),INVOKEINTERFACE,AI,"advance","(F)V")
                    &&jump(a,q+1,IFNE,q+7)&&a.get(e+2).getOpcode()==ATHROW;
            } catch(RuntimeException ignored){return false;}
        }
        return false;
    }
    @Override public boolean postVerify(ClassNode before,ClassNode after){
        return before.methods.size()==after.methods.size()&&before.fields.size()==after.fields.size()&&postVerify(after);
    }
}
