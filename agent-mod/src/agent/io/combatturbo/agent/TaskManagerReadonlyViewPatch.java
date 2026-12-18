package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;

// The worker fast path only reads an owner-published, stable task list; all
// traversal state lives in method locals. Task/list mutations remain owner-only.
public final class TaskManagerReadonlyViewPatch implements CombatPatch {
    static final String M="com/fs/starfarer/combat/tasks/CombatTaskManager",
        C="com/fs/starfarer/combat/tasks/A/o0OO", T="com/fs/starfarer/combat/tasks/CombatTask",
        E=T+"$CombatTaskType", ET="L"+E+";", LIST="java/util/List", ARRAY="java/util/ArrayList",
        GET="()Ljava/util/List;", VIEW="io$ct$tasksView";
    static final String C_RC10="com/fs/starfarer/combat/tasks/A/class";
    static String companion(boolean rc10){return rc10?C_RC10:C;}
    static boolean callerName(String name){return C.equals(name)||C_RC10.equals(name);}
    static final String ID=Config.TASK_READONLY, OBJ="java/lang/Object";
    static final int ACCESS=ACC_PUBLIC|ACC_SYNTHETIC;

    public String id(){return ID;}
    public String description(){return "Use live task list for four pure assignment queries"; }
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String n){
        var profile=VersionProfile.current();
        return M.equals(n)||(profile==VersionProfile.UNKNOWN?callerName(n):companion(profile.isRc10()).equals(n));
    }

    private static MethodNode find(ClassNode n,String name,String desc){
        var x=n.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).toList();
        need(x.size()==1,"unique "+name+desc);return x.get(0);
    }
    static String backing(ClassNode n){
        var m=find(n,"getAllTasks",GET); var a=ops(m);
        need(m.access==ACC_PUBLIC&&m.tryCatchBlocks.isEmpty()&&a.size()==6
            &&type(a.get(0),NEW,ARRAY)&&a.get(1).getOpcode()==DUP&&v(a.get(2),ALOAD,0)
            &&f(a.get(3),GETFIELD,M,null,"Ljava/util/List;")
            &&call(a.get(4),INVOKESPECIAL,ARRAY,"<init>","(Ljava/util/Collection;)V")
            &&a.get(5).getOpcode()==ARETURN,"defensive-copy getter");
        String field=((FieldInsnNode)a.get(3)).name;
        need(n.fields.stream().filter(x->x.name.equals(field)&&x.desc.equals("Ljava/util/List;")
            &&(x.access&(ACC_STATIC|ACC_PRIVATE))==ACC_PRIVATE).count()==1,"backing list field");
        return field;
    }

    record Query(MethodNode method,FieldInsnNode manager,List<AbstractInsnNode> predicate){}
    static List<Query> queries(ClassNode n){
        var out=new ArrayList<Query>(); var kinds=new HashSet<String>(); int advance=0;
        for(var m:n.methods){
            var a=ops(m);
            long hits=count(a,i->call(i,INVOKEVIRTUAL,M,"getAllTasks",GET));
            if(hits==0)continue;
            need(hits==1,"one snapshot per caller");
            // Advance calls target, fleet, fog and task callbacks. Preserve its snapshot.
            if(m.desc.equals("(F)V")){advance++;continue;}
            boolean arg=m.desc.equals("("+ET+")Z");
            need((arg||m.desc.equals("()Z"))&&m.access==ACC_PUBLIC&&m.tryCatchBlocks.isEmpty(),"query signature");
            int t=arg?2:1,s=t+1;
            need((a.size()==21||a.size()==27)&&v(a.get(0),ALOAD,0)
                &&f(a.get(1),GETFIELD,n.name,null,"L"+M+";")
                &&call(a.get(2),INVOKEVIRTUAL,M,"getAllTasks",GET)
                &&call(a.get(3),INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;")
                &&v(a.get(4),ASTORE,s)&&v(a.get(6),ALOAD,s)
                &&call(a.get(7),INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;")
                &&type(a.get(8),CHECKCAST,T)&&v(a.get(9),ASTORE,t)
                &&v(a.get(10),ALOAD,t)&&isTaskGetter(a.get(11),"()"+ET),"query head/type getter");
            String kind;
            if(arg) {need(v(a.get(12),ALOAD,1),"type arg");kind=a.size()==21?"type":"unfilled";}
            else{
                need(f(a.get(12),GETSTATIC,E,null,ET)&&a.size()==27,"fixed enum load");
                kind=((FieldInsnNode)a.get(12)).name;
                need(kind.equals("STRIKE")||kind.equals("STRIKE_FORCE"),"known fixed enum");
            }
            int p=a.size()-5;
            need(jumps(a.get(5),GOTO,a.get(p))&&jumps(a.get(13),IF_ACMPNE,a.get(p))
                &&a.get(p-2).getOpcode()==ICONST_1&&a.get(p-1).getOpcode()==IRETURN
                &&v(a.get(p),ALOAD,s)&&call(a.get(p+1),INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")
                &&jumps(a.get(p+2),IFNE,a.get(6))&&a.get(p+3).getOpcode()==ICONST_0
                &&a.get(p+4).getOpcode()==IRETURN,"exact query branches");
            if(a.size()==27)need(v(a.get(14),ALOAD,t)&&isTaskGetter(a.get(15),"()F")
                &&v(a.get(16),ALOAD,t)&&isTaskGetter(a.get(17),"()F")
                &&a.get(18).getOpcode()==FCMPG&&jumps(a.get(19),IFGE,a.get(p)),"exact float test");
            need(kinds.add(kind),"unique query kind");
            out.add(new Query(m,(FieldInsnNode)a.get(1),a.subList(10,p)));
        }
        need(advance==1&&out.size()==4,"four queries and one untouched advance");
        return out;
    }
    static boolean isTaskGetter(AbstractInsnNode i,String d){
        return i instanceof MethodInsnNode x&&call(i,INVOKEVIRTUAL,T,x.name,d);
    }
    static void pureGetters(ClassNode task,List<Query> query){
        need(T.equals(task.name),"task resource owner");
        for(var q:query)for(var i:q.predicate)if(i instanceof MethodInsnNode x){
            var m=find(task,x.name,x.desc);var a=ops(m);
            String d=Type.getReturnType(x.desc).getDescriptor();
            need(m.access==ACC_PUBLIC&&m.tryCatchBlocks.isEmpty()&&a.size()==3&&v(a.get(0),ALOAD,0)
                &&f(a.get(1),GETFIELD,T,null,d)&&a.get(2).getOpcode()==(d.equals("F")?FRETURN:ARETURN),"task pure field getter");
        }
    }
    private static void original(ClassNode n){
        if(M.equals(n.name)){backing(n);need(n.methods.stream().noneMatch(m->m.name.equals(VIEW))," accessor reserved");}
        else if(callerName(n.name))queries(n);
        else throw new Drift("unexpected class");
    }
    public MatchPlan inspect(ClassNode n){
        try{original(n);return MatchPlan.hit(ID,"Verified defensive copy and four pure task queries");}
        catch(Drift|IndexOutOfBoundsException ex){return MatchPlan.miss(ID+": "+ex.getMessage());}
    }
    static ClassNode read(ClassLoader l,String n)throws java.io.IOException{
        try(var i=l==null?ClassLoader.getSystemResourceAsStream(n+".class"):l.getResourceAsStream(n+".class")){
            if(i==null)throw new java.io.IOException("missing "+n);
            return BytecodeChecks.read(i.readAllBytes());
        }
    }
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p){
        try{
            var profile=VersionProfile.detect(l);
            need(profile!=VersionProfile.UNKNOWN,"unknown core symbols");
            String companion=companion(profile.isRc10());
            need(M.equals(n.name)||companion.equals(n.name),"defining loader/profile mismatch");
            var staff=M.equals(n.name)?n:read(l,M);
            var caller=companion.equals(n.name)?n:read(l,companion);
            need(M.equals(staff.name)&&companion.equals(caller.name),"dependency owners");
            original(staff);
            pureGetters(read(l,T),queries(caller));
            return p;
        }catch(java.io.IOException|RuntimeException ex){return MatchPlan.miss(ID+": "+ex.getMessage());}
    }
    public void apply(ClassNode n,MatchPlan p){
        if(M.equals(n.name)){
            var m=new MethodNode(ACCESS,VIEW,GET,null,null);
            m.instructions.add(seq(ld(0),fld(GETFIELD,M,backing(n),"Ljava/util/List;"),new InsnNode(ARETURN)));
            n.methods.add(m);
        }else for(var q:queries(n))prepend(q);
    }
    private static final String CLASS="()Ljava/lang/Class;";
    private static void prepend(Query q){
        var m=q.method;
        int l=m.maxLocals++, i=m.maxLocals++, size=m.maxLocals++;
        var test=new LabelNode(); var next=new LabelNode(); var fail=new LabelNode();var handler=new LabelNode();
        var getStart=new LabelNode();var getEnd=new LabelNode();var begin=new LabelNode();var end=new LabelNode();
        var f=q.manager;
        var code=seq(ld(0),fld(GETFIELD,f.owner,f.name,f.desc),new InsnNode(DUP),new VarInsnNode(ASTORE,l),
            new JumpInsnNode(IFNULL,fail),ld(l),new MethodInsnNode(INVOKEVIRTUAL,OBJ,"getClass",CLASS,false),
            new LdcInsnNode(Type.getObjectType(M)),new JumpInsnNode(IF_ACMPNE,fail),
            ld(l),begin,new MethodInsnNode(INVOKEVIRTUAL,M,VIEW,GET,false),end,
            new VarInsnNode(ASTORE,l),ld(l),new JumpInsnNode(IFNULL,fail),
            ld(l),new MethodInsnNode(INVOKEVIRTUAL,OBJ,"getClass",CLASS,false),
            new LdcInsnNode(Type.getObjectType(ARRAY)),new JumpInsnNode(IF_ACMPNE,fail),
            ld(l),iface(LIST,"size","()I"),new VarInsnNode(ISTORE,size),
            new InsnNode(ICONST_0),new VarInsnNode(ISTORE,i),test,
            ld(l),iface(LIST,"size","()I"),new VarInsnNode(ILOAD,size),new JumpInsnNode(IF_ICMPNE,fail),
            new VarInsnNode(ILOAD,i),new VarInsnNode(ILOAD,size),new JumpInsnNode(IF_ICMPGE,next),
            ld(l),new VarInsnNode(ILOAD,i),getStart,iface(LIST,"get","(I)Ljava/lang/Object;"),getEnd,
            new VarInsnNode(ASTORE,size+1));
        // Before invoking any modded task override (or reporting an invalid element),
        // restart the untouched snapshot code. All previous predicate reads were pure.
        m.maxLocals++;
        int t=m.desc.equals("()Z")?1:2;
        code.add(seq(ld(size+1),new JumpInsnNode(IFNULL,fail),ld(size+1),
            new MethodInsnNode(INVOKEVIRTUAL,OBJ,"getClass",CLASS,false),new LdcInsnNode(Type.getObjectType(T)),
            new JumpInsnNode(IF_ACMPNE,fail),ld(size+1),new TypeInsnNode(CHECKCAST,T),new VarInsnNode(ASTORE,t)));
        var skip=new LabelNode();var labels=new HashMap<LabelNode,LabelNode>();
        for(var x:q.predicate){
            if(x instanceof JumpInsnNode j){labels.put(j.label,skip);}
            code.add(x.clone(labels));
        }
        code.add(seq(skip,new IincInsnNode(i,1),new JumpInsnNode(GOTO,test),next,
            new InsnNode(ICONST_0),new InsnNode(IRETURN),handler,new InsnNode(POP),fail));
        m.instructions.insert(code);
        m.tryCatchBlocks.add(new TryCatchBlockNode(begin,end,handler,"java/lang/NoSuchMethodError"));
        m.tryCatchBlocks.add(new TryCatchBlockNode(getStart,getEnd,handler,"java/lang/IndexOutOfBoundsException"));
    }

    public boolean postVerify(ClassNode n){
        try{
            if(M.equals(n.name)){
                var m=find(n,VIEW,GET);var a=ops(m);
                return m.access==ACCESS&&m.tryCatchBlocks.isEmpty()&&a.size()==3&&v(a.get(0),ALOAD,0)
                    &&f(a.get(1),GETFIELD,M,backing(n),"Ljava/util/List;")&&a.get(2).getOpcode()==ARETURN;
            }
            return n.methods.stream().filter(m->count(ops(m),i->call(i,INVOKEVIRTUAL,M,VIEW,GET))==1
                &&count(ops(m),i->call(i,INVOKEVIRTUAL,M,"getAllTasks",GET))==1
                &&count(ops(m),i->call(i,INVOKEINTERFACE,LIST,"get","(I)Ljava/lang/Object;"))==1
                &&m.tryCatchBlocks.size()==2&&m.tryCatchBlocks.get(1).type.equals("java/lang/IndexOutOfBoundsException")&&m.tryCatchBlocks.get(0).type.equals("java/lang/NoSuchMethodError")).count()==4;
        }catch(RuntimeException ex){return false;}
    }
    public boolean postVerify(ClassNode before,ClassNode after){
        if(!postVerify(after)||before.fields.size()!=after.fields.size())return false;
        if(M.equals(before.name))return before.methods.size()+1==after.methods.size()
            &&mapCode(find(before,"getAllTasks",GET)).equals(mapCode(find(after,"getAllTasks",GET)));
        if(before.methods.size()!=after.methods.size())return false;
        return queries(before).stream().allMatch(q->{
            var m=find(after,q.method.name,q.method.desc);
            var a=ops(m);var b=ops(q.method);
            // Original instruction nodes remain as the complete fallback suffix.
            return a.size()>b.size()&&a.subList(a.size()-b.size(),a.size()).stream().map(AbstractInsnNode::getOpcode).toList()
                .equals(b.stream().map(AbstractInsnNode::getOpcode).toList());
        });
    }
}

