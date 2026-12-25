package io.combatturbo.agent;
import java.security.ProtectionDomain;
import org.objectweb.asm.tree.ClassNode;
/** A marker alone is not evidence that the currently presented implementation is ours. */
public interface OriginCheckedPatch extends CombatPatch {
    String validateInput(ClassLoader loader, ProtectionDomain origin, ClassNode actual, boolean marked);
}