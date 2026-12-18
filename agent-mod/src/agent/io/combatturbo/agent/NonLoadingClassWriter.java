package io.combatturbo.agent;
import org.objectweb.asm.*;
final class NonLoadingClassWriter extends ClassWriter {
    private final Hierarchy h;
    NonLoadingClassWriter(Hierarchy h){super(COMPUTE_FRAMES|COMPUTE_MAXS);this.h=h;}
    @Override protected String getCommonSuperClass(String a,String b){return h.common(a,b);}
}
