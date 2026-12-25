package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.campaign.MarketFastpathPatch.*;

/** Skip only the first hasNext()==false for exact empty vanilla containers.
 * Both loops otherwise retain their live iterators, callbacks, removes, and fail-fast behavior. */
public final class MemoryEmptyGuardPatch implements CombatPatch {
    static final String TARGET="com/fs/starfarer/campaign/rules/Memory", MAP="java/util/LinkedHashMap", ARR="java/util/ArrayList";
    static final String ITER="()Ljava/util/Iterator;";
    public String id(){return "campaign-memory-empty-guard";}
    public String description(){return "Avoid iterators on empty exact expire/require stores in Memory.advance";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String n){return TARGET.equals(n);}
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode c,MatchPlan p){
        return l==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("system loader required");
    }
    public MatchPlan inspect(ClassNode c){try{edit(c,false);return MatchPlan.hit(id(),"two verified empty continuations");}
        catch(RuntimeException e){return MatchPlan.miss("unexpected Memory advance loops");}}
    public void apply(ClassNode c,MatchPlan p){edit(c,true);}
    static MethodNode method(ClassNode c,String n,String d){return c.methods.stream().filter(m->m.name.equals(n)&&m.desc.equals(d)).findFirst().orElseThrow();}
    static boolean field(AbstractInsnNode a,int op,String owner,String name,String desc){return a instanceof FieldInsnNode f&&f.getOpcode()==op&&f.owner.equals(owner)&&f.name.equals(name)&&f.desc.equals(desc);}
    static boolean load0(AbstractInsnNode a){return a instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==0;}
    public boolean postVerify(ClassNode c){var m=method(c,"advance","(F)V");
        long lists=StructuralMatcher.calls(m,INVOKEINTERFACE,"java/util/List","iterator",ITER);
        return StructuralMatcher.calls(m,INVOKEVIRTUAL,ARR,"isEmpty","()Z")==1&&StructuralMatcher.calls(m,INVOKEVIRTUAL,MAP,"isEmpty","()Z")==1&&
            lists==(VersionProfile.current().isRc10()?2:1)&&StructuralMatcher.calls(m,INVOKEVIRTUAL,MAP,"values","()Ljava/util/Collection;")==2;}
    private static void edit(ClassNode c,boolean apply){
        var m=method(c,"advance","(F)V");check(c.name.equals(TARGET)&&m.tryCatchBlocks.isEmpty());
        long lists=StructuralMatcher.calls(m,INVOKEINTERFACE,"java/util/List","iterator",ITER);
        check(lists==(VersionProfile.current().isRc10()?2:1));
        int count=0;
        for(var x:m.instructions.toArray()){
            if(!(x instanceof FieldInsnNode f)||!f.owner.equals(TARGET)||f.getOpcode()!=GETFIELD)continue;
            boolean exp=f.name.equals("expire");
            if(!exp&&!f.name.equals("require"))continue;
            if(!exp&& !call(next(f),INVOKEVIRTUAL,MAP,"values","()Ljava/util/Collection;"))continue; // nonempty body also uses require.remove
            check(load0(prev(f))&&f.desc.equals(exp?"Ljava/util/List;":"L"+MAP+";")&&c.fields.stream().anyMatch(z->z.access==ACC_PRIVATE&&z.name.equals(f.name)&&z.desc.equals(f.desc)));
            var iterator=exp?next(f):next(next(f));
            check(call(iterator,INVOKEINTERFACE,exp?"java/util/List":"java/util/Collection","iterator",ITER));
            var store=next(iterator);var go=next(store);
            boolean deferred=!exp&&lists==2;
            if(deferred){
                check(go.getOpcode()==ACONST_NULL&&local(next(go),ASTORE,5));
                go=next(next(go));
            }
            check(store instanceof VarInsnNode v&&v.getOpcode()==ASTORE&&go instanceof JumpInsnNode j&&j.getOpcode()==GOTO);
            int local=((VarInsnNode)store).var;
            var body=next(go);var test=next(((JumpInsnNode)go).label);var has=next(test);var back=next(has);
            check(body instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==local&&call(next(body),INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;")&&
                test instanceof VarInsnNode t&&t.getOpcode()==ALOAD&&t.var==local&&call(has,INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")&&
                back instanceof JumpInsnNode j&&j.getOpcode()==IFNE&&next(j.label)==body);
            var after=next(back);check(exp?load0(after)&&field(next(after),GETFIELD,TARGET,"require","L"+MAP+";"):deferred?deferredTail(after):after.getOpcode()==RETURN);
            // Branches into the original iterator prologue can bypass source capture or add side effects.
            var region=Collections.newSetFromMap(new IdentityHashMap<AbstractInsnNode,Boolean>());
            for(var k=next(f);k!=body;k=next(k))region.add(k);
            for(var k:m.instructions){if(k instanceof JumpInsnNode j)check(!region.contains(next(j.label)));
                if(k instanceof TableSwitchInsnNode||k instanceof LookupSwitchInsnNode)throw new IllegalStateException("unknown switch");}
            check(exp==(count==0));count++;
            if(!apply)continue;
            var done=new LabelNode();var slow=new LabelNode();var g=new InsnList();String cls=exp?ARR:MAP;
            g.add(new InsnNode(DUP));g.add(new JumpInsnNode(IFNULL,slow));
            g.add(new InsnNode(DUP));g.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false));
            g.add(new LdcInsnNode(Type.getObjectType(cls)));g.add(new JumpInsnNode(IF_ACMPNE,slow));
            g.add(new InsnNode(DUP));g.add(new TypeInsnNode(CHECKCAST,cls));g.add(new MethodInsnNode(INVOKEVIRTUAL,cls,"isEmpty","()Z",false));
            g.add(new JumpInsnNode(IFEQ,slow));if(!exp)g.add(next(f).clone(null)); // preserve values() lazy cached view
            g.add(new InsnNode(POP));
            // Empty RC10 require must initialize the deferred list local and enter its vanilla tail.
            if(deferred){g.add(new InsnNode(ACONST_NULL));g.add(new VarInsnNode(ASTORE,5));}
            g.add(new JumpInsnNode(GOTO,done));g.add(slow);
            m.instructions.insert(f,g);m.instructions.insert(back,done);
        }
        check(count==2);
    }
    private static boolean local(AbstractInsnNode n,int opcode,int slot){
        return n instanceof VarInsnNode v&&v.getOpcode()==opcode&&v.var==slot;
    }
    private static boolean deferredTail(AbstractInsnNode start){
        var branch=next(start);
        if(!local(start,ALOAD,5)||!(branch instanceof JumpInsnNode j)||j.getOpcode()!=IFNULL)return false;
        var reload=next(branch);
        if(!local(reload,ALOAD,5)||!call(next(reload),INVOKEINTERFACE,"java/util/List","iterator",ITER))return false;
        var ret=next(j.label);
        return ret!=null&&ret.getOpcode()==RETURN&&next(ret)==null;
    }
}


