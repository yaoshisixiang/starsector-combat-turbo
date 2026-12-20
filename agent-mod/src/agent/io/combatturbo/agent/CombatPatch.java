package io.combatturbo.agent;
import org.objectweb.asm.tree.ClassNode;
/** inspect and postVerify see disposable snapshots. Plans contain values, never ASM node references. */
public interface CombatPatch {
    String id();
    String description();
    boolean defaultEnabled();
    boolean targetCandidateFilter(String internalName);
    MatchPlan inspect(ClassNode input);
    default MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan){return plan;}
    void apply(ClassNode working, MatchPlan plan);
    boolean postVerify(ClassNode output);
    default boolean postVerify(ClassNode original,ClassNode output){return postVerify(output);}
    /** Idempotent, non-throwing notification that this patch owns the accepted bytes for the given loader. */
    default void onCommit(ClassLoader loader,String internalName){}
    /** Idempotent, non-throwing notification: this candidate did not retain ownership. */
    default void onReject(ClassLoader loader,String internalName){}
}
