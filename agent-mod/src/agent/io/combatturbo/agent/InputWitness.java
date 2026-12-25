package io.combatturbo.agent;
import java.security.ProtectionDomain;
/** Observe the incoming definition of a dependency without replacing its bytes or creating an ownership marker. */
public interface InputWitness {
    boolean observes(String name);
    void observe(ClassLoader loader,String name,ProtectionDomain domain,byte[] bytes);
}
