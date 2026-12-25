package io.combatturbo.install;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hardware-aware JVM deep tuner for Starsector Combat Turbo (--tune).
 * Detects physical RAM tier, probes target JRE major version, strips conflicting GC flags,
 * verifies candidate flags via a live 5s `java -version` dry-run before committing bytes.
 */
public final class HardwareTuner {
    private HardwareTuner() {}

    public static final int MAX_MANUAL_XMX_MB = 12288;
    public static final int STACK_SIZE_MB = 4;
    public static final long PROBE_TIMEOUT_SECONDS = 5L;

    private static final Pattern VERSION_PATTERN = Pattern.compile("version\\s+\"(\\d+)(?:\\.(\\d+))?[^\"]*\"");
    private static final Pattern MEM_FLAG_PATTERN = Pattern.compile("^-Xm[sx](\\d+)([kKmMgG]?)$");

    private static final Set<String> EXACT_CONFLICTING_GC_FLAGS = Set.of(
        "-XX:+UseSerialGC",
        "-XX:+UseParallelGC",
        "-XX:+UseConcMarkSweepGC",
        "-XX:+UseParNewGC",
        "-XX:+UseG1GC",
        "-XX:+UseShenandoahGC",
        "-XX:+UseZGC",
        "-XX:+ZGenerational",
        "-XX:-ZGenerational",
        "-XX:+UseCMSInitiatingOccupancyOnly",
        "-XX:+AlwaysPreTouch",
        "-XX:+DisableExplicitGC"
    );

    public static final class TuneOutcome {
        public final byte[] bytes;
        public final boolean tuned;
        public final long ramMb;
        public final long heapMb;
        public final int javaMajor;
        public final Path javaBin;
        public final List<String> gcFlags;
        public final String summary;
        public final List<String> warnings;

        TuneOutcome(byte[] bytes, boolean tuned, long ramMb, long heapMb, int javaMajor,
                    Path javaBin, List<String> gcFlags, String summary, List<String> warnings) {
            this.bytes = bytes;
            this.tuned = tuned;
            this.ramMb = ramMb;
            this.heapMb = heapMb;
            this.javaMajor = javaMajor;
            this.javaBin = javaBin;
            this.gcFlags = gcFlags;
            this.summary = summary;
            this.warnings = warnings;
        }
    }

    /** Detects physical RAM in MiB, honoring -Dcombatturbo.tune.ramMb for deterministic testing. */
    public static long detectRamMb() {
        String override = System.getProperty("combatturbo.tune.ramMb");
        if (override != null && !override.isBlank()) {
            try {
                long v = Long.parseLong(override.trim());
                if (v > 0) return v;
            } catch (NumberFormatException ignored) {}
        }
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        for (String methodName : new String[]{"getTotalMemorySize", "getTotalPhysicalMemorySize"}) {
            try {
                Method m = os.getClass().getMethod(methodName);
                m.setAccessible(true);
                Object val = m.invoke(os);
                if (val instanceof Number n) {
                    long bytes = n.longValue();
                    if (bytes > 0) return bytes / (1024L * 1024L);
                }
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    /** Maps physical RAM (MiB) to heap size tier (MiB). */
    public static int tierHeapMb(long ramMb) {
        if (ramMb < 12288L) return 4096;
        if (ramMb < 20480L) return 6144;
        if (ramMb < 28672L) return 8192;
        return 10240;
    }

    /** Computes effective heap size: never shrinks a manual -Xmx larger than tier (capped at 12288m). */
    public static int effectiveHeapMb(int tierMb, long existingXmxMb) {
        if (existingXmxMb > tierMb) {
            return (int) Math.min(existingXmxMb, MAX_MANUAL_XMX_MB);
        }
        return tierMb;
    }

    /** Parses -Xmx/-Xms size into MiB, or -1 if not a matching memory flag. */
    public static long parseMemoryMb(String tokenValue) {
        Matcher m = MEM_FLAG_PATTERN.matcher(tokenValue);
        if (!m.matches()) return -1L;
        long val;
        try {
            val = Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return -1L;
        }
        String unit = m.group(2).toLowerCase(Locale.ROOT);
        return switch (unit) {
            case "g" -> val * 1024L;
            case "m" -> val;
            case "k" -> Math.max(1L, val / 1024L);
            default -> Math.max(1L, val / (1024L * 1024L));
        };
    }

    public static boolean isManagedMemoryOrStackFlag(String tokenValue) {
        if (tokenValue == null || tokenValue.length() < 5) return false;
        return tokenValue.startsWith("-Xms")
            || tokenValue.startsWith("-Xmx")
            || tokenValue.startsWith("-Xss");
    }

    public static boolean isConflictingGcFlag(String tokenValue) {
        if (tokenValue == null) return false;
        if (EXACT_CONFLICTING_GC_FLAGS.contains(tokenValue)) return true;
        return tokenValue.startsWith("-XX:CMSInitiatingOccupancyFraction=")
            || tokenValue.startsWith("-XX:MaxGCPauseMillis=");
    }

    public static boolean shouldStripForTune(String tokenValue) {
        return isManagedMemoryOrStackFlag(tokenValue) || isConflictingGcFlag(tokenValue);
    }

    /** Locates the game's actual Java binary, falling back to current java.home. */
    public static Path locateJavaBinary(Path root, byte[] launcherBytes, LauncherDiscovery.Kind kind) {
        String override = System.getProperty("combatturbo.tune.javaBin");
        if (override != null && !override.isBlank()) {
            Path p = Path.of(override.trim());
            if (Files.isRegularFile(p)) return p;
        }
        if (root != null) {
            for (String rel : new String[]{"jre/bin/java.exe", "jre/bin/java"}) {
                Path p = root.resolve(rel).toAbsolutePath().normalize();
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) return p;
            }
        }
        if (kind != LauncherDiscovery.Kind.ARGFILE && launcherBytes != null) {
            Path fromWrapper = extractJavaFromWrapper(root, launcherBytes, kind == LauncherDiscovery.Kind.SHELL);
            if (fromWrapper != null && Files.isRegularFile(fromWrapper)) return fromWrapper;
        }
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && !javaHome.isBlank()) {
            for (String exe : new String[]{"java.exe", "java"}) {
                Path p = Path.of(javaHome, "bin", exe);
                if (Files.isRegularFile(p)) return p;
            }
        }
        return null;
    }

    private static Path extractJavaFromWrapper(Path root, byte[] bytes, boolean sh) {
        String work = LauncherDiscovery.parseWork(bytes);
        for (int[] g : LauncherTokens.logicalGroups(work, sh)) {
            int gs = g[0], ge = g[1];
            if (LaunchPlanner.skipLine(work, gs, ge, sh)) continue;
            if (!work.substring(gs, ge).contains(LaunchPlanner.MAIN)) continue;
            for (LauncherTokens.Token t : LauncherTokens.words(work, gs, ge)) {
                String v = t.value();
                String norm = v.toLowerCase(Locale.ROOT).replace('\\', '/');
                int s = norm.lastIndexOf('/');
                String base = s >= 0 ? norm.substring(s + 1) : norm;
                if (base.equals("java") || base.equals("java.exe") || base.equals("javaw") || base.equals("javaw.exe")) {
                    if (v.indexOf('%') >= 0 || v.indexOf('$') >= 0) continue;
                    try {
                        Path p = Path.of(v);
                        if (!p.isAbsolute() && root != null) p = root.resolve(p);
                        p = p.toAbsolutePath().normalize();
                        if (Files.isRegularFile(p)) return p;
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    /** Runs `<javaBin> -version` (5s timeout) and extracts the Java major version, or -1 on failure. */
    public static int probeJavaVersion(Path javaBin) {
        if (javaBin == null) return -1;
        String out = runProcess(List.of(javaBin.toString(), "-version"), PROBE_TIMEOUT_SECONDS);
        if (out == null) return -1;
        return parseJavaMajor(out);
    }

    public static int parseJavaMajor(String versionOutput) {
        if (versionOutput == null) return -1;
        Matcher m = VERSION_PATTERN.matcher(versionOutput);
        if (!m.find()) return -1;
        try {
            int first = Integer.parseInt(m.group(1));
            if (first == 1 && m.group(2) != null) {
                return Integer.parseInt(m.group(2));
            }
            return first;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Verifies candidate GC/XX flags via live `-Xms128m -Xmx256m <flags> -version` dry-run (5s timeout). */
    public static boolean verifyFlags(Path javaBin, List<String> xxFlags) {
        if (javaBin == null) return false;
        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin.toString());
        cmd.add("-Xms128m");
        cmd.add("-Xmx256m");
        cmd.addAll(xxFlags);
        cmd.add("-version");
        return runProcessExitCode(cmd, PROBE_TIMEOUT_SECONDS) == 0;
    }

    private static String runProcess(List<String> cmd, long timeoutSec) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] tmp = new byte[1024];
                int n;
                while ((n = in.read(tmp)) >= 0) buf.write(tmp, 0, n);
            }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            if (p.exitValue() != 0) return null;
            return buf.toString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return null;
        }
    }

    private static int runProcessExitCode(List<String> cmd, long timeoutSec) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            return p.exitValue();
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return -1;
        }
    }

    /** Selects and live-verifies the best low-pause GC flags for the detected Java major version. */
    public static List<String> selectAndVerifyGcFlags(Path javaBin, int javaMajor, List<String> warnings) {
        if (javaMajor <= 0) {
            warnings.add("TUNE_SKIPPED_UNKNOWN_JAVA: Could not probe target JRE version from " + javaBin + "; GC flags left unchanged.");
            return null;
        }
        if (javaMajor <= 8) {
            warnings.add("TUNE_SKIPPED_LEGACY_JAVA_" + javaMajor
                + ": Detected legacy Java " + javaMajor + " JRE (" + javaBin
                + "). Skipping Java 17/21 GC tuning to protect startup. "
                + "建议升级游戏 JRE 至 Java 17/21/24（如使用 Miko 启动器或替换 jre 目录）以启用低延迟 ZGC/Shenandoah。");
            return null;
        }

        List<List<String>> candidates = new ArrayList<>();
        if (javaMajor >= 21) {
            candidates.add(List.of("-XX:+UseZGC", "-XX:+ZGenerational", "-XX:+AlwaysPreTouch", "-XX:+DisableExplicitGC"));
            candidates.add(List.of("-XX:+UseZGC", "-XX:+AlwaysPreTouch", "-XX:+DisableExplicitGC"));
        } else {
            // Java 17..20: prefer Shenandoah, fall back to tuned G1 if JDK build lacks Shenandoah
            candidates.add(List.of("-XX:+UseShenandoahGC", "-XX:+AlwaysPreTouch", "-XX:+DisableExplicitGC"));
            candidates.add(List.of("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=15", "-XX:+AlwaysPreTouch", "-XX:+DisableExplicitGC"));
        }

        for (List<String> cand : candidates) {
            if (verifyFlags(javaBin, cand)) {
                return cand;
            }
        }
        warnings.add("TUNE_VERIFICATION_FAILED: Live `java -version` dry-run rejected all candidate GC flags on "
            + javaBin + " (Java " + javaMajor + "); tuning aborted safely.");
        return null;
    }

    /** Computes tuned bytes for a single already-installed (or install-planned) launcher/argfile. */
    public static TuneOutcome tune(Path root, Path launcherPath, byte[] orig,
                                   LauncherDiscovery.Kind kind, LaunchPlanner.Ownership own,
                                   String flag, long ramMb) {
        List<String> warnings = new ArrayList<>();
        Path javaBin = locateJavaBinary(root, orig, kind);
        int javaMajor = probeJavaVersion(javaBin);
        List<String> gcFlags = selectAndVerifyGcFlags(javaBin, javaMajor, warnings);
        if (gcFlags == null) {
            return new TuneOutcome(orig, false, ramMb, 0, javaMajor, javaBin,
                Collections.emptyList(), "GC tuning skipped", warnings);
        }

        String work = LauncherDiscovery.parseWork(orig);
        LaunchPlanner.Scan scan = kind == LauncherDiscovery.Kind.ARGFILE
            ? LaunchPlanner.analyzeArgfile(work, flag, launcherPath, own)
            : LaunchPlanner.analyzeWrapper(work, flag, kind == LauncherDiscovery.Kind.SHELL, launcherPath, own);
        if (!scan.accepted || scan.cpStart < 0) {
            warnings.add("TUNE_SKIPPED_UNRECOGNIZED: " + launcherPath.getFileName());
            return new TuneOutcome(orig, false, ramMb, 0, javaMajor, javaBin,
                Collections.emptyList(), "unrecognized launcher", warnings);
        }

        List<LauncherTokens.Token> activeTokens = activePreMainTokens(work, kind);
        long existingXmxMb = -1L;
        List<LauncherTokens.Token> toRemove = new ArrayList<>();
        for (LauncherTokens.Token t : activeTokens) {
            String v = t.value();
            if (v.startsWith("-Xmx")) {
                long mb = parseMemoryMb(v);
                if (mb > existingXmxMb) existingXmxMb = mb;
            }
            if (shouldStripForTune(v)) {
                toRemove.add(t);
            }
        }

        int tierMb = tierHeapMb(ramMb);
        int heapMb = effectiveHeapMb(tierMb, existingXmxMb);

        List<String> desired = new ArrayList<>();
        desired.add("-Xms" + heapMb + "m");
        desired.add("-Xmx" + heapMb + "m");
        desired.add("-Xss" + STACK_SIZE_MB + "m");
        desired.addAll(gcFlags);

        // If the exact desired flags are already present in order and no extra managed/conflicting flags exist, no-op
        if (alreadyTuned(activeTokens, desired)) {
            String summary = "RAM=" + ramMb + "MB -> Heap=" + heapMb + "m Stack=" + STACK_SIZE_MB + "m Java=" + javaMajor
                + " GC=" + String.join(" ", gcFlags) + " (already tuned)";
            return new TuneOutcome(orig, true, ramMb, heapMb, javaMajor, javaBin, gcFlags, summary, warnings);
        }

        List<LaunchPlanner.Edit> edits = new ArrayList<>();
        for (LauncherTokens.Token t : toRemove) {
            edits.add(removeTokenEdit(work, t));
        }

        String nl = scan.cpNewline == null ? "\n" : scan.cpNewline;
        boolean ownLine = scan.argfile && scan.addLine && indentOnly(work, scan.cpLineStart, scan.cpStart);
        String insertion;
        if (ownLine) {
            StringBuilder sb = new StringBuilder();
            for (String f : desired) sb.append(f).append(nl).append(scan.indent);
            insertion = sb.toString();
        } else {
            insertion = String.join(" ", desired) + " ";
        }
        edits.add(new LaunchPlanner.Edit(scan.cpStart, scan.cpStart, insertion));

        byte[] next = LaunchPlanner.apply(orig, edits);
        String summary = "RAM=" + ramMb + "MB -> Heap=" + heapMb + "m Stack=" + STACK_SIZE_MB + "m Java=" + javaMajor
            + " GC=" + String.join(" ", gcFlags);
        return new TuneOutcome(next, true, ramMb, heapMb, javaMajor, javaBin, gcFlags, summary, warnings);
    }

    private static boolean alreadyTuned(List<LauncherTokens.Token> activeTokens, List<String> desired) {
        List<String> present = new ArrayList<>();
        for (LauncherTokens.Token t : activeTokens) {
            String v = t.value();
            if (shouldStripForTune(v)) {
                present.add(v);
            }
        }
        return present.equals(desired);
    }

    private static List<LauncherTokens.Token> activePreMainTokens(String work, LauncherDiscovery.Kind kind) {
        List<LauncherTokens.Token> out = new ArrayList<>();
        if (kind == LauncherDiscovery.Kind.ARGFILE) {
            for (LauncherTokens.Token t : LauncherTokens.argfile(work)) {
                String v = t.value();
                if (v.equals(LaunchPlanner.MAIN)) break;
                out.add(t);
            }
        } else {
            boolean sh = kind == LauncherDiscovery.Kind.SHELL;
            for (int[] g : LauncherTokens.logicalGroups(work, sh)) {
                int gs = g[0], ge = g[1];
                if (LaunchPlanner.skipLine(work, gs, ge, sh)) continue;
                if (!work.substring(gs, ge).contains(LaunchPlanner.MAIN)) continue;
                int args = LaunchPlanner.javaArgsStart(work, gs, ge, sh);
                if (args <= gs) continue;
                for (LauncherTokens.Token t : LauncherTokens.words(work, args, ge)) {
                    String v = t.value();
                    if (v.equals(LaunchPlanner.MAIN)) break;
                    out.add(t);
                }
            }
        }
        return out;
    }

    private static LaunchPlanner.Edit removeTokenEdit(String work, LauncherTokens.Token t) {
        int ls = lineStart(work, t.start());
        int le = t.end();
        while (le < work.length() && work.charAt(le) != '\r' && work.charAt(le) != '\n') le++;
        boolean before = indentOnly(work, ls, t.start());
        boolean after = true;
        for (int i = t.end(); i < le; i++) {
            char c = work.charAt(i);
            if (c != ' ' && c != '\t') { after = false; break; }
        }
        if (before && after && le < work.length()) {
            int e = le;
            if (work.charAt(e) == '\r' && e + 1 < work.length() && work.charAt(e + 1) == '\n') e += 2;
            else e++;
            return new LaunchPlanner.Edit(ls, e, "");
        }
        int e = t.end();
        if (e < work.length() && work.charAt(e) == ' ') e++;
        return new LaunchPlanner.Edit(t.start(), e, "");
    }

    private static int lineStart(String work, int off) {
        int s = off;
        while (s > 0 && work.charAt(s - 1) != '\n' && work.charAt(s - 1) != '\r') s--;
        return s;
    }

    private static boolean indentOnly(String work, int ls, int off) {
        for (int i = ls; i < off; i++) {
            char c = work.charAt(i);
            if (c != ' ' && c != '\t') return false;
        }
        return true;
    }
}
