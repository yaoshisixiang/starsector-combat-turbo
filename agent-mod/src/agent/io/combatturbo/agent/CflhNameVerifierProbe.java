package io.combatturbo.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Probes whether the running HotSpot JVM strictly enforces legal field/method names on classes
 * returned by a JVMTI ClassFileLoadHook transformer (true on Java 26 or when -Xverify:all is active;
 * false on Java 17/21/23/24 with Starsector's default -noverify / -XX:-BytecodeVerificationRemote).
 */
final class CflhNameVerifierProbe {
    private static final String PROBE_INTERNAL = "io/combatturbo/agent/CflhDottedProbe";
    private static final String PROBE_BINARY = "io.combatturbo.agent.CflhDottedProbe";

    private CflhNameVerifierProbe() {}

    static boolean isStrict(Instrumentation inst) {
        if (inst == null) return Runtime.version().feature() >= 25;
        final byte[] probeBytes = buildProbeClass();
        final ClassFileTransformer probeTransformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(
                ClassLoader loader,
                String className,
                Class<?> classBeingRedefined,
                ProtectionDomain protectionDomain,
                byte[] classfileBuffer
            ) {
                return PROBE_INTERNAL.equals(className) ? probeBytes.clone() : null;
            }
        };
        inst.addTransformer(probeTransformer, false);
        try {
            class ProbeLoader extends ClassLoader {
                ProbeLoader() { super(CflhNameVerifierProbe.class.getClassLoader()); }
                Class<?> loadProbe() {
                    return defineClass(PROBE_BINARY, probeBytes, 0, probeBytes.length);
                }
            }
            new ProbeLoader().loadProbe();
            return false;
        } catch (ClassFormatError e) {
            return true;
        } catch (Throwable t) {
            return Runtime.version().feature() >= 25;
        } finally {
            inst.removeTransformer(probeTransformer);
        }
    }

    private static byte[] buildProbeClass() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, PROBE_INTERNAL, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE, "a.b", "I", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }
}
