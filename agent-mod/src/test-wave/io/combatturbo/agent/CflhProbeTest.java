package io.combatturbo.agent;

import java.io.InputStream;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** E2E check for CflhNameVerifierProbe property and real starfarer_obf.jar dotted-name classification. */
public final class CflhProbeTest {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if ("probe".equals(mode)) {
            boolean expectedStrict = Boolean.parseBoolean(args[1]);
            String actualProp = System.getProperty("io.combatturbo.cflhStrictDotted");
            if (!Boolean.toString(expectedStrict).equals(actualProp)) {
                throw new AssertionError("expected io.combatturbo.cflhStrictDotted=" + expectedStrict + " got=" + actualProp);
            }
            System.out.println("PASS CflhNameVerifierProbe strict=" + actualProp);
            return;
        }
        if ("jar".equals(mode)) {
            String coreDir = args[1];
            String profile = args[2];
            String obf = coreDir + "/starfarer_obf.jar";
            List<String> expectedDotted = "RC10".equals(profile)
                ? List.of("com/fs/starfarer/combat/CombatEngine", "com/fs/starfarer/combat/entities/Ship", "com/fs/starfarer/renderers/damage/class")
                : List.of("com/fs/starfarer/combat/CombatEngine", "com/fs/starfarer/combat/entities/Ship", "com/fs/starfarer/renderers/damage/E");
            List<String> expectedClean = List.of("com/fs/starfarer/campaign/BaseLocation", "com/fs/starfarer/campaign/econ/Economy");
            try (JarFile jf = new JarFile(obf)) {
                for (String c : expectedDotted) {
                    JarEntry e = jf.getJarEntry(c + ".class");
                    if (e == null) throw new AssertionError("missing " + c + " in " + obf);
                    byte[] b;
                    try (InputStream in = jf.getInputStream(e)) { b = in.readAllBytes(); }
                    if (!BytecodeChecks.hasDottedMemberName(b)) {
                        throw new AssertionError("expected dotted=true for " + c);
                    }
                }
                for (String c : expectedClean) {
                    JarEntry e = jf.getJarEntry(c + ".class");
                    if (e == null) throw new AssertionError("missing " + c + " in " + obf);
                    byte[] b;
                    try (InputStream in = jf.getInputStream(e)) { b = in.readAllBytes(); }
                    if (BytecodeChecks.hasDottedMemberName(b)) {
                        throw new AssertionError("expected dotted=false for " + c);
                    }
                }
            }
            System.out.println("PASS real " + profile + " starfarer_obf.jar dotted-name scan");
            return;
        }
        throw new IllegalArgumentException("unknown mode: " + mode);
    }
}
