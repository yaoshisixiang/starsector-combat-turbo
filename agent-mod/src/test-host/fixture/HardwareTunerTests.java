package fixture;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Comprehensive tests for v1.0.0 HardwareTuner and Install --tune / --untune CLI. */
public final class HardwareTunerTests {
    record Result(int exit, String out) {}

    static void ok(boolean v, String msg) {
        if (!v) throw new AssertionError(msg);
    }

    static Result run(Path jar, List<String> jvmProps, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        cmd.add("-XX:-UsePerfData");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-Dsun.stdout.encoding=UTF-8");
        cmd.add("-Dsun.stderr.encoding=UTF-8");
        cmd.addAll(jvmProps);
        cmd.add("-jar");
        cmd.add(jar.toString());
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        return new Result(exit, out);
    }

    static long backups(Path root) throws Exception {
        try (var w = Files.walk(root)) {
            return w.filter(f -> f.getFileName().toString().contains(".bak-combatturbo-")).count();
        }
    }

    static Path makeGameRoot(Path base, String name, String vmparamsContent) throws Exception {
        Path root = Files.createTempDirectory(base, name + "-");
        Files.createDirectories(root.resolve("starsector-core"));
        Files.createDirectories(root.resolve("mods/starsector-combat-turbo/agent"));
        Files.createFile(root.resolve("mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"));
        Files.writeString(root.resolve("vmparams"), vmparamsContent, StandardCharsets.ISO_8859_1);
        Files.writeString(root.resolve("starsector.sh"),
            "#!/bin/sh\njava @vmparams\n", StandardCharsets.ISO_8859_1);
        return root;
    }

    static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");

    static List<String> writeMockJava(Path root, String shBody, String cmdBody) throws Exception {
        Path bin = root.resolve("jre/bin");
        Files.createDirectories(bin);
        if (IS_WINDOWS) {
            Path cmd = bin.resolve("mock-java.cmd");
            Files.writeString(cmd, cmdBody.replace("\n", "\r\n"), StandardCharsets.ISO_8859_1);
            return List.of("-Dcombatturbo.tune.javaBin=" + cmd.toAbsolutePath());
        }
        Path java = bin.resolve("java");
        Files.writeString(java, shBody, StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(java, Set.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
                PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_EXECUTE,
                PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_EXECUTE));
        } catch (UnsupportedOperationException ignored) {}
        return List.of();
    }

    public static void main(String[] args) throws Exception {
        Path jar = Path.of(args[0]);
        Path work = Files.createDirectories(Path.of(args[1]));
        int passed = 0;

        String cmsVmparams =
            "-Xms1536m\n"
            + "-Xmx1536m\n"
            + "-Xss1m\n"
            + "-XX:+UseConcMarkSweepGC\n"
            + "-XX:CMSInitiatingOccupancyFraction=75\n"
            + "-XX:+UseCMSInitiatingOccupancyOnly\n"
            + "-classpath\n"
            + "starfarer.api.jar\n"
            + "com.fs.starfarer.StarfarerLauncher\n";

        // 1. RAM tiers on live JDK 21 (8G -> 4096m, 16G -> 6144m, 24G -> 8192m, 32G -> 10240m)
        int[][] tiers = {
            {8192, 4096},
            {16384, 6144},
            {24576, 8192},
            {32768, 10240}
        };
        for (int[] t : tiers) {
            Path root = makeGameRoot(work, "tier-" + t[0], cmsVmparams);
            Result dry = run(jar, List.of("-Dcombatturbo.tune.ramMb=" + t[0]), "--tune", "--dry-run", root.toString());
            ok(dry.exit == 0, "dry-run failed for " + t[0] + ": " + dry.out);
            ok(Files.readString(root.resolve("vmparams")).equals(cmsVmparams), "dry-run mutated vmparams");
            ok(backups(root) == 0, "dry-run created backups");

            Result r = run(jar, List.of("-Dcombatturbo.tune.ramMb=" + t[0]), "--tune", root.toString());
            ok(r.exit == 0, "tune failed for " + t[0] + ": " + r.out);
            String tuned = Files.readString(root.resolve("vmparams"));
            ok(tuned.contains("-javaagent:mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"), "missing agent: " + tuned);
            ok(tuned.contains("-Xms" + t[1] + "m"), "expected -Xms" + t[1] + "m in:\n" + tuned);
            ok(tuned.contains("-Xmx" + t[1] + "m"), "expected -Xmx" + t[1] + "m in:\n" + tuned);
            ok(tuned.contains("-Xss4m"), "expected -Xss4m in:\n" + tuned);
            ok(tuned.contains("-XX:+UseZGC") && tuned.contains("-XX:+ZGenerational"), "expected ZGC Gen in:\n" + tuned);
            ok(tuned.contains("-XX:+AlwaysPreTouch") && tuned.contains("-XX:+DisableExplicitGC"), "missing AlwaysPreTouch/DisableExplicitGC");
            ok(!tuned.contains("UseConcMarkSweepGC") && !tuned.contains("CMSInitiatingOccupancyFraction"), "CMS flags not stripped:\n" + tuned);
            passed++;
        }

        // 2. Preserve manual larger -Xmx (capped at 12288m)
        {
            String bigXmx = "-Xms2048m\n-Xmx10240m\n-classpath\nstarfarer.api.jar\ncom.fs.starfarer.StarfarerLauncher\n";
            Path root = makeGameRoot(work, "manual-xmx", bigXmx);
            Result r = run(jar, List.of("-Dcombatturbo.tune.ramMb=16384"), "--tune", root.toString());
            ok(r.exit == 0, "manual-xmx failed: " + r.out);
            String tuned = Files.readString(root.resolve("vmparams"));
            ok(tuned.contains("-Xmx10240m") && tuned.contains("-Xms10240m"), "did not preserve manual 10240m:\n" + tuned);

            String hugeXmx = "-Xms2048m\n-Xmx16g\n-classpath\nstarfarer.api.jar\ncom.fs.starfarer.StarfarerLauncher\n";
            Path root2 = makeGameRoot(work, "huge-xmx", hugeXmx);
            Result r2 = run(jar, List.of("-Dcombatturbo.tune.ramMb=16384"), "--tune", root2.toString());
            ok(r2.exit == 0, "huge-xmx failed: " + r2.out);
            String tuned2 = Files.readString(root2.resolve("vmparams"));
            ok(tuned2.contains("-Xmx12288m") && tuned2.contains("-Xms12288m"), "did not cap huge manual Xmx at 12288m:\n" + tuned2);
            passed++;
        }

        // 3. Java 17 Shenandoah selection (mock JDK 17 accepting Shenandoah)
        {
            Path root = makeGameRoot(work, "jdk17-shen", cmsVmparams);
            List<String> props = new ArrayList<>(List.of("-Dcombatturbo.tune.ramMb=16384"));
            props.addAll(writeMockJava(root,
                "#!/bin/sh\necho 'openjdk version \"17.0.10\" 2024-01-16' >&2\nexit 0\n",
                "@echo off\necho openjdk version \"17.0.10\" 2024-01-16 1>&2\nexit /b 0\n"));
            Result r = run(jar, props, "--tune", root.toString());
            ok(r.exit == 0, "jdk17-shen failed: " + r.out);
            String tuned = Files.readString(root.resolve("vmparams"));
            ok(tuned.contains("-XX:+UseShenandoahGC"), "expected Shenandoah:\n" + tuned);
            ok(!tuned.contains("UseZGC"), "unexpected ZGC on Java 17:\n" + tuned);
            passed++;
        }

        // 4. Java 17 fallback to G1GC when build lacks Shenandoah
        {
            Path root = makeGameRoot(work, "jdk17-g1", cmsVmparams);
            List<String> props = new ArrayList<>(List.of("-Dcombatturbo.tune.ramMb=16384"));
            props.addAll(writeMockJava(root,
                "#!/bin/sh\n"
                + "for arg in \"$@\"; do\n"
                + "  if [ \"$arg\" = \"-XX:+UseShenandoahGC\" ]; then exit 1; fi\n"
                + "done\n"
                + "echo 'openjdk version \"17.0.10\" 2024-01-16' >&2\n"
                + "exit 0\n",
                "@echo off\n"
                + ":loop\n"
                + "if \"%~1\"==\"\" goto ok\n"
                + "if \"%~1\"==\"-XX:+UseShenandoahGC\" exit /b 1\n"
                + "shift\n"
                + "goto loop\n"
                + ":ok\n"
                + "echo openjdk version \"17.0.10\" 2024-01-16 1>&2\n"
                + "exit /b 0\n"));
            Result r = run(jar, props, "--tune", root.toString());
            ok(r.exit == 0, "jdk17-g1 failed: " + r.out);
            String tuned = Files.readString(root.resolve("vmparams"));
            ok(tuned.contains("-XX:+UseG1GC") && tuned.contains("-XX:MaxGCPauseMillis=15"), "expected G1 fallback:\n" + tuned);
            passed++;
        }

        // 5. Legacy Java 8 JRE: no Java 17/21 flags injected, bilingual warning emitted
        {
            Path root = makeGameRoot(work, "jdk8-legacy", cmsVmparams);
            List<String> props = new ArrayList<>(List.of("-Dcombatturbo.tune.ramMb=16384"));
            props.addAll(writeMockJava(root,
                "#!/bin/sh\necho 'java version \"1.8.0_391\"' >&2\nexit 0\n",
                "@echo off\necho java version \"1.8.0_391\" 1>&2\nexit /b 0\n"));
            Result r = run(jar, props, "--tune", root.toString());
            ok(r.exit == 0, "jdk8 failed: " + r.out);
            ok(r.out.contains("TUNE_SKIPPED_LEGACY_JAVA_8") && r.out.contains("建议升级游戏 JRE"), "missing bilingual warning: " + r.out);
            String after = Files.readString(root.resolve("vmparams"));
            ok(after.contains("UseConcMarkSweepGC"), "legacy Java 8 CMS flags should be preserved:\n" + after);
            ok(!after.contains("UseZGC") && !after.contains("UseShenandoahGC"), "injected modern GC into Java 8!");
            passed++;
        }

        // 6. Live dry-run verification guard: reject all GC flags -> abort tuning safely
        {
            Path root = makeGameRoot(work, "verify-fail", cmsVmparams);
            List<String> props = new ArrayList<>(List.of("-Dcombatturbo.tune.ramMb=16384"));
            props.addAll(writeMockJava(root,
                "#!/bin/sh\n"
                + "if [ \"$1\" = \"-version\" ]; then echo 'openjdk version \"21.0.5\"' >&2; exit 0; fi\n"
                + "exit 1\n",
                "@echo off\n"
                + "if \"%~1\"==\"-version\" (\n"
                + "  echo openjdk version \"21.0.5\" 1>&2\n"
                + "  exit /b 0\n"
                + ")\n"
                + "exit /b 1\n"));
            Result r = run(jar, props, "--tune", root.toString());
            ok(r.exit == 0, "verify-fail exit: " + r.out);
            ok(r.out.contains("TUNE_VERIFICATION_FAILED"), "missing TUNE_VERIFICATION_FAILED: " + r.out);
            String after = Files.readString(root.resolve("vmparams"));
            ok(after.contains("UseConcMarkSweepGC"), "verification failure should not strip original GC flags:\n" + after);
            passed++;
        }

        // 7. Idempotency: repeated --tune produces identical bytes and no extra backup
        {
            Path root = makeGameRoot(work, "idempotent", cmsVmparams);
            Result r1 = run(jar, List.of("-Dcombatturbo.tune.ramMb=24576"), "--tune", root.toString());
            ok(r1.exit == 0, "first tune failed: " + r1.out);
            String first = Files.readString(root.resolve("vmparams"));
            long b1 = backups(root);
            Result r2 = run(jar, List.of("-Dcombatturbo.tune.ramMb=24576"), "--tune", root.toString());
            ok(r2.exit == 0, "second tune failed: " + r2.out);
            ok(Files.readString(root.resolve("vmparams")).equals(first), "second tune changed bytes");
            ok(backups(root) == b1, "second tune created extra backup");
            passed++;
        }

        // 8. Exact restoration: --install -> --tune -> --uninstall restores ORIGINAL untuned bytes
        {
            Path root = makeGameRoot(work, "roundtrip", cmsVmparams);
            ok(run(jar, List.of(), "--install", root.toString()).exit == 0, "install failed");
            String afterInstall = Files.readString(root.resolve("vmparams"));
            ok(!afterInstall.equals(cmsVmparams), "install did not change vmparams");
            ok(run(jar, List.of("-Dcombatturbo.tune.ramMb=32768"), "--tune", root.toString()).exit == 0, "tune after install failed");
            String afterTune = Files.readString(root.resolve("vmparams"));
            ok(afterTune.contains("-Xmx10240m"), "tune did not apply 10240m");
            Result un = run(jar, List.of(), "--uninstall", root.toString());
            ok(un.exit == 0, "uninstall failed: " + un.out);
            ok(Files.readString(root.resolve("vmparams")).equals(cmsVmparams),
                "uninstall did not restore EXACT pre-install/pre-tune bytes!\nGOT:\n" + Files.readString(root.resolve("vmparams")));
            passed++;
        }

        // 9. Exact restoration via --untune
        {
            Path root = makeGameRoot(work, "untune", cmsVmparams);
            ok(run(jar, List.of("-Dcombatturbo.tune.ramMb=16384"), "--tune", root.toString()).exit == 0, "tune failed");
            Result unt = run(jar, List.of(), "--untune", root.toString());
            ok(unt.exit == 0, "untune failed: " + unt.out);
            ok(Files.readString(root.resolve("vmparams")).equals(cmsVmparams), "untune did not restore original bytes");
            passed++;
        }

        System.out.println("PASS HardwareTunerTests: " + passed + "/" + passed + " cases passed");
    }
}
