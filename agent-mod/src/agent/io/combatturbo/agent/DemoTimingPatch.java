package io.combatturbo.agent;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.StructuralMatcher.*;
/** No production combat target is guessed before Track A supplies evidence. */
public final class DemoTimingPatch extends MethodTimingProbe {
    public String id(){return "method-timing";}
    public String description(){return "Measure normal returns of the synthetic combat loop contract";}
    public boolean targetCandidateFilter(String n){return n.equals("fixture/CombatLoop");}
    private boolean contract(ClassNode n,MethodNode m){
        return (m.access&(ACC_STATIC|ACC_ABSTRACT|ACC_NATIVE))==0
            && calls(m,INVOKESTATIC,"java/lang/Math","abs","(I)I")==1
            && fields(m,GETFIELD,n.name,"bias","I")==1
            && windows(m,ILOAD,INVOKESTATIC,ALOAD,GETFIELD,IADD)==1
            && windows(m,IRETURN)==1;
    }
    public MatchPlan inspect(ClassNode n){
        if(!"java/lang/Object".equals(n.superName))return MatchPlan.miss("superclass");
        var hits=methods(n,"(I)I").stream().filter(m->contract(n,m)).toList();
        return hits.size()==1?MatchPlan.hit(hits.get(0).name,"(I)I"):MatchPlan.miss("expected one method, got "+hits.size());
    }
    public boolean postVerify(ClassNode n){return methods(n,"(I)I").stream().filter(m->contract(n,m)&&calls(m,INVOKESTATIC,BRIDGE,"sample","(J)V")==1&&calls(m,INVOKESTATIC,"java/lang/System","nanoTime","()J")==1).count()==1;}
}
