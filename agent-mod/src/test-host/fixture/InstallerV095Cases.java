package fixture;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** v0.9.5 installer acceptance: real FR 1.0.10 bytes, presets, managed managers and conflicts. Never touches a real game dir. */
public final class InstallerV095Cases {
    /** Relative token for a launch whose Java working directory is GAME_ROOT/starsector-core. */
    static final String FLAG = "-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    /** Relative token for a launch whose Java working directory is GAME_ROOT. */
    static final String ROOT_FLAG = "-javaagent:mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final String PAYLOAD = "mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final String ISO = "ISO-8859-1";
    /** Plain valid argfile used by the B01/R01/R03/R05 regression fixtures. */
    static final byte[] PLAIN_VMP = "-Xms512m\n-Xmx4g\n-classpath\nstarfarer.api.jar\ncom.fs.starfarer.StarfarerLauncher\n".getBytes(StandardCharsets.ISO_8859_1);

    static String iso(byte[] b) { return new String(b, StandardCharsets.ISO_8859_1); }
    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + sub.length())) n++;
        return n;
    }

    static Path root(Path base, String name, boolean payload) throws Exception {
        Path r = Files.createTempDirectory(base, name + "-");
        if (payload) {
            Files.createDirectories(r.resolve("mods/starsector-combat-turbo/agent"));
            Files.createFile(r.resolve("mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"));
        }
        return r;
    }
    static Path write(Path root, String rel, byte[] b) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        return Files.write(p, b);
    }
    /** Minimal JAR with a manifest; used to model legacy/foreign agents for ownership checks (never loaded). */
    static Path writeJar(Path root, String rel, String premainClass, String implTitle, String extraEntry) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (premainClass != null) m.getMainAttributes().putValue("Premain-Class", premainClass);
        if (implTitle != null) m.getMainAttributes().putValue("Implementation-Title", implTitle);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(p), m)) {
            if (extraEntry != null) {
                out.putNextEntry(new JarEntry(extraEntry));
                out.write("placeholder".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return p;
    }
    /** JAR with caller-supplied main manifest attributes; models dual-entry manifests (never loaded). */
    static Path writeManifestJar(Path root, String rel, Map<String, String> attrs, String extraEntry) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        for (var e : attrs.entrySet()) m.getMainAttributes().putValue(e.getKey(), e.getValue());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(p), m)) {
            if (extraEntry != null) {
                out.putNextEntry(new JarEntry(extraEntry));
                out.write("placeholder".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return p;
    }
    static Map<String, byte[]> snapshot(Path root) throws Exception {
        Map<String, byte[]> m = new TreeMap<>();
        try (var w = Files.walk(root)) {
            for (Path p : w.sorted().toList()) {
                if (Files.isRegularFile(p)) m.put(root.relativize(p).toString(), Files.readAllBytes(p));
            }
        }
        return m;
    }
    static void sameSnapshot(Map<String, byte[]> a, Map<String, byte[]> b, String what) {
        ok(a.keySet().equals(b.keySet()), what + ": file set changed " + a.keySet() + " vs " + b.keySet());
        for (var e : a.entrySet()) ok(Arrays.equals(e.getValue(), b.get(e.getKey())), what + ": bytes changed in " + e.getKey());
    }
    static int cpStart(byte[] orig) {
        String s = iso(orig);
        int i = s.indexOf("\n-classpath");
        ok(i >= 0, "fixture has no line-leading -classpath");
        return i + 1;
    }
    static int lineNo(byte[] orig, int off) {
        int n = 1;
        for (int i = 0; i < off; i++) if (orig[i] == '\n') n++;
        return n;
    }
    static byte[] insertBeforeCp(byte[] orig, String flag, String nl) {
        int cp = cpStart(orig);
        byte[] ins = bytes(flag + nl);
        byte[] out = new byte[orig.length + ins.length];
        System.arraycopy(orig, 0, out, 0, cp);
        System.arraycopy(ins, 0, out, cp, ins.length);
        System.arraycopy(orig, cp, out, cp + ins.length, orig.length - cp);
        return out;
    }
    static long backupsNamed(Path root, String fileName) throws Exception {
        try (var w = Files.walk(root)) {
            return w.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().startsWith(fileName + ".bak-combatturbo-")).count();
        }
    }
    static byte[] crlf(byte[] in) {
        byte[] out = new byte[in.length + count(iso(in), "\n")];
        int o = 0;
        for (byte b : in) { if (b == '\n') out[o++] = '\r'; out[o++] = b; }
        return out;
    }
    static byte[] trailingLf(byte[] in) {
        byte[] out = Arrays.copyOf(in, in.length + 1);
        out[in.length] = '\n';
        return out;
    }
    static byte[] bom(byte[] in) {
        byte[] out = new byte[in.length + 3];
        out[0] = (byte) 0xEF; out[1] = (byte) 0xBB; out[2] = (byte) 0xBF;
        System.arraycopy(in, 0, out, 3, in.length);
        return out;
    }
    /** Extracts the -javaagent path that names combat-turbo-agent.jar (without options). */
    static String agentTokenPath(String text) {
        Matcher m = Pattern.compile("-javaagent:([^\\s\"'=]+?combat-turbo-agent\\.jar)").matcher(text);
        ok(m.find(), "no combat-turbo-agent.jar -javaagent token in:\n" + text);
        return m.group(1);
    }
    static boolean resolvesToPayload(Path root, String tokenPath) {
        String p = tokenPath.replace('\\', '/');
        String want = root.resolve(PAYLOAD).toAbsolutePath().normalize().toString().replace('\\', '/');
        if (p.startsWith("/") || p.matches("^[A-Za-z]:/.*")) {
            return Path.of(tokenPath).toAbsolutePath().normalize().toString().replace('\\', '/').equalsIgnoreCase(want);
        }
        for (Path cwd : List.of(root, root.resolve("starsector-core"))) {
            Path cand = cwd.resolve(tokenPath).toAbsolutePath().normalize();
            if (cand.toString().replace('\\', '/').equalsIgnoreCase(want)) return true;
        }
        return false;
    }
    /** Resolves one -javaagent path from a specific Java working directory to the managed payload. */
    static boolean resolvesFrom(Path cwd, String tokenPath, Path root) {
        String want = root.resolve(PAYLOAD).toAbsolutePath().normalize().toString().replace('\\', '/');
        Path cand = cwd.toAbsolutePath().normalize().resolve(Path.of(tokenPath.replace('\\', '/'))).toAbsolutePath().normalize();
        if (!Files.exists(cand)) return false;
        return cand.toString().replace('\\', '/').equalsIgnoreCase(want);
    }
    static boolean asciiPrintable(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 127) return false;
        }
        return true;
    }
    static void deleteTree(Path p) {
        if (p == null) return;
        try (var w = Files.walk(p)) {
            for (Path q : w.sorted(Comparator.reverseOrder()).toList()) {
                try { Files.deleteIfExists(q); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }
    /** ASCII-only writable base for R05 fixtures that prove the apostrophe (not a non-ASCII root) is what blocks encoding. */
    static Path createAsciiBase(String name) {
        for (String candidate : List.of("C:\\Users\\Public", "C:\\Windows\\Temp", "C:\\Temp")) {
            Path base;
            try { base = Path.of(candidate); } catch (Exception e) { continue; }
            if (!Files.isDirectory(base) || !Files.isWritable(base)) continue;
            Path r = base.resolve(name + "-" + UUID.randomUUID().toString().substring(0, 8));
            try {
                Files.createDirectory(r);
                if (!asciiPrintable(r.toAbsolutePath().toString())) { deleteTree(r); continue; }
                return r;
            } catch (Exception e) { /* try next candidate */ }
        }
        return null;
    }
    /** UTF-8 view of installer output in case the child was decoded with the platform charset. */
    static String utf8(InstallerCases.Result r) {
        try { return new String(r.out().getBytes(java.nio.charset.Charset.defaultCharset()), StandardCharsets.UTF_8); }
        catch (RuntimeException e) { return r.out(); }
    }

    /** dry-run + install + repeat-install + uninstall round trip for one argfile with expected insertion. */
    static InstallerCases.Result uninstallExpect(Path jar, Path r, int exit, String... required) throws Exception {
        var u = InstallerCases.any(jar, r, "--uninstall");
        String all = u.out() + "\n" + utf8(u);
        ok(u.exit() == exit, "uninstall exit=" + u.exit() + " want " + exit + "\n" + all);
        for (String m : required) ok(all.contains(m), "uninstall output lacks " + m + "\n" + all);
        if (exit == 0) ok(!all.contains("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN") && !all.contains("REMAINING_JAVAAGENT"), "zero-residual uninstall printed a residual marker\n" + all);
        return u;
    }
    static void roundTrip(Path jar, Path r, String rel, byte[] original, byte[] expected, String wrapperRel, byte[] wrapperOriginal, String flag, boolean ctTokenInPreimage, String what) throws Exception {
        write(r, rel, original);
        if (wrapperRel != null) write(r, wrapperRel, wrapperOriginal);
        Map<String, byte[]> before = snapshot(r);
        var dry = InstallerCases.any(jar, r, "--dry-run");
        ok(dry.exit() == 0, what + " dry-run exit=" + dry.exit() + "\n" + dry.out());
        String fn = Path.of(rel).getFileName().toString();
        ok(dry.out().contains(fn), what + " dry-run did not identify " + rel + "\n" + dry.out());
        ok(!dry.out().contains("SKIP unrecognized launcher: " + fn), what + " dry-run printed SKIP for " + rel);
        ok(!dry.out().contains("SKIP unrecognized launcher"), what + " dry-run printed an unrecognized launcher\n" + dry.out());
        ok(dry.out().contains("would change"), what + " dry-run printed no planned change\n" + dry.out());
        ok(dry.out().contains("plan: insert '" + flag + "' before -classpath at line " + lineNo(original, cpStart(original))), what + " dry-run plan line\n" + dry.out());
        sameSnapshot(before, snapshot(r), what + " dry-run");
        ok(InstallerCases.backups(r) == 0, what + " dry-run created backups");
        run(jar, r, "--install");
        byte[] installed = Files.readAllBytes(r.resolve(rel));
        ok(Arrays.equals(installed, expected), what + " install bytes differ from expected splice\n---got---\n" + iso(installed) + "\n---want---\n" + iso(expected));
        String t = iso(installed);
        ok(count(t, flag) == 1, what + " token appears " + count(t, flag) + " times");
        int flagAt = t.indexOf(flag);
        int cpAfter = iso(expected).indexOf("\n-classpath") + 1;
        ok(flagAt < cpAfter, what + " token not before -classpath");
        if (wrapperRel != null) ok(Arrays.equals(Files.readAllBytes(r.resolve(wrapperRel)), wrapperOriginal), what + " wrapper changed");
        long b = backupsNamed(r, fn);
        ok(b == 1, what + " backups for " + fn + "=" + b + "\n" + b);
        Map<String, byte[]> installedSnap = snapshot(r);
        run(jar, r, "--install");
        sameSnapshot(installedSnap, snapshot(r), what + " second install");
        ok(InstallerCases.backups(r) == 1, what + " second install created backups");
        var dry2 = InstallerCases.any(jar, r, "--dry-run");
        ok(dry2.exit() == 0 && dry2.out().contains("already installed") && !dry2.out().contains("would change"), what + " dry-run after install\n" + dry2.out());
        var st = InstallerCases.any(jar, r, "--status");
        ok(st.exit() == 0 && st.out().contains("1/1 launch line(s) currently installed"), what + " status\n" + st.out());
        if (ctTokenInPreimage) uninstallExpect(jar, r, 2, "RESTORED_PREIMAGE_WITH_EXISTING_TOKEN", "REMAINING_JAVAAGENT");
        else uninstallExpect(jar, r, 0);
        ok(Arrays.equals(Files.readAllBytes(r.resolve(rel)), original), what + " uninstall not byte-exact");
        if (wrapperRel != null) ok(Arrays.equals(Files.readAllBytes(r.resolve(wrapperRel)), wrapperOriginal), what + " wrapper changed after uninstall");
        long afterU = InstallerCases.backups(r);
        ok(afterU == 1 || afterU == 2, what + " unexpected backup count after uninstall " + afterU);
        if (ctTokenInPreimage) uninstallExpect(jar, r, 2, "REMAINING_JAVAAGENT");
        else uninstallExpect(jar, r, 0);
        ok(InstallerCases.backups(r) == afterU, what + " second uninstall created backups");
        ok(Arrays.equals(Files.readAllBytes(r.resolve(rel)), original), what + " second uninstall changed bytes");
    }
    static void run(Path jar, Path r, String action) throws Exception {
        InstallerCases.run(jar, r, action);
    }

    public static void main(String... args) throws Exception {
        Path jar = Path.of(args[0]);
        Path work = Files.createDirectories(Path.of(args[1]).resolve("v095"));
        Path data = Path.of(args[2]);
        byte[] fr = Files.readAllBytes(data.resolve("fr.vmparams"));
        byte[] frBat = Files.readAllBytes(data.resolve("fr.bat"));
        String frText = iso(fr);
        Path base = Files.createTempDirectory(work, "v095-base-");

        // ---- 1. Real FR 1.0.10 multi-line fr.vmparams + fr.bat in the real FR layout (starsector-core) ----
        {
            Path r = root(base, "fr-main", true);
            Files.createDirectories(r.resolve("starsector-core"));
            write(r, "starsector-core/fr.vmparams", fr);
            write(r, "starsector-core/fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "FR dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("fr.vmparams"), "FR dry-run not identifying fr.vmparams\n" + dry.out());
            ok(!dry.out().contains("SKIP unrecognized launcher"), "FR dry-run printed SKIP unrecognized launcher\n" + dry.out());
            ok(dry.out().contains("would change"), "FR dry-run printed no change plan\n" + dry.out());
            ok(dry.out().contains("plan: insert '" + FLAG + "' before -classpath at line " + lineNo(fr, cpStart(fr))), "FR dry-run plan\n" + dry.out());
            sameSnapshot(before, snapshot(r), "FR dry-run");
            ok(InstallerCases.backups(r) == 0, "FR dry-run created backups");
            run(jar, r, "--install");
            byte[] after = Files.readAllBytes(r.resolve("starsector-core/fr.vmparams"));
            byte[] expected = insertBeforeCp(fr, FLAG, "\n");
            ok(Arrays.equals(after, expected), "FR install bytes differ from splice\n---got---\n" + iso(after) + "\n---want---\n" + iso(expected));
            String t = iso(after);
            ok(count(t, FLAG) == 1, "FR token count=" + count(t, FLAG));
            int flagAt = t.indexOf(FLAG), cpAt = t.indexOf("-classpath");
            int frAgentAt = t.indexOf("-javaagent:fr.jar"), launcherAt = t.indexOf("com.fs.starfarer.StarfarerLauncher");
            ok(frAgentAt >= 0 && frAgentAt < flagAt, "FR token not after the FR -javaagent:fr.jar line");
            ok(launcherAt >= 0 && flagAt < launcherAt && flagAt < cpAt, "FR token not between FR line and -classpath");
            ok(t.startsWith(frText.substring(0, frText.indexOf("\n-classpath"))), "FR prefix/comments before -classpath changed");
            ok(iso(after).contains(frText.substring(frText.indexOf("\n-classpath"))), "FR classpath tail not preserved");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/fr.bat")), frBat), "FR fr.bat changed");
            ok(backupsNamed(r, "fr.vmparams") == 1 && InstallerCases.backups(r) == 1, "FR install backup count");
            Map<String, byte[]> installedSnap = snapshot(r);
            run(jar, r, "--install");
            sameSnapshot(installedSnap, snapshot(r), "FR repeat install");
            ok(InstallerCases.backups(r) == 1, "FR repeat install created backups");
            var dry2 = InstallerCases.any(jar, r, "--dry-run");
            ok(dry2.exit() == 0 && dry2.out().contains("already installed") && !dry2.out().contains("would change"), "FR dry-run after install\n" + dry2.out());
            var st = InstallerCases.any(jar, r, "--status");
            ok(st.exit() == 0 && st.out().contains("1/1 launch line(s) currently installed"), "FR status\n" + st.out());
            // R03: fr.jar alone is a third-party agent, not a Combat Turbo residual: restore bytes and exit 0.
            uninstallExpect(jar, r, 0);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams")), fr), "FR uninstall not byte-exact");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/fr.bat")), frBat), "FR fr.bat changed after uninstall");
            long afterU = InstallerCases.backups(r);
            ok(afterU == 2, "FR backups after uninstall=" + afterU);
            uninstallExpect(jar, r, 0);
            ok(InstallerCases.backups(r) == afterU, "FR second uninstall created backups");
            System.out.println("PASS installer v0.9.5: real FR 1.0.10 layout starsector-core/fr.vmparams+fr.bat dry-run recognized (no SKIP), plan before -classpath line "
                + lineNo(fr, cpStart(fr)) + " with ../mods token, 0 writes; install inserts single token after -javaagent:fr.jar before -classpath, preserves BOM/CRLF/bytes; repeat install 0 changes; uninstall restores byte-exact and exits 0 because the restored preimage carries only third-party -javaagent:fr.jar (no RESTORED_PREIMAGE_WITH_EXISTING_TOKEN/REMAINING_JAVAAGENT)");
        }

        // ---- 2. Byte-shape variants. The real FR file already has no trailing newline; add CRLF, BOM and trailing-LF forms ----
        {
            ok(fr[fr.length - 1] != '\n', "real FR fixture unexpectedly ends in newline; adjust variants");
            byte[] vCrlf = crlf(fr), vBom = bom(fr), vTrail = trailingLf(fr);
            String[] names = {"crlf-no-trailing-newline", "utf8-bom-lf", "lf-trailing-newline"};
            byte[][] variants = {vCrlf, vBom, vTrail};
            String[] nls = {"\r\n", "\n", "\n"};
            for (int i = 0; i < variants.length; i++) {
                Path r = root(base, "shape-" + names[i], true);
                Files.createDirectories(r.resolve("starsector-core"));
                roundTrip(jar, r, "starsector-core/fr.vmparams", variants[i], insertBeforeCp(variants[i], FLAG, nls[i]), "starsector-core/fr.bat", frBat, FLAG, false, names[i]);
                Path fr2 = r.resolve("starsector-core/fr.vmparams");
                ok(Files.readAllBytes(fr2).length == variants[i].length, names[i] + " restored length");
            }
            System.out.println("PASS installer v0.9.5: CRLF(no trailing newline) / UTF-8 BOM(LF) / LF+trailing-newline variants in starsector-core layout round-trip byte-exact with single ../mods token before -classpath");
        }

        // ---- 3. core/fr.vmparams (physical core/), starsector-core/fr.vmparams, starsector-core/vmparams ----
        {
            Path rCore = root(base, "core-alias", true);
            Files.createDirectories(rCore.resolve("core"));
            Files.createDirectories(rCore.resolve("starsector-core"));
            write(rCore, "starsector-core/fr.bat", bytes("..\\jre\\bin\\java.exe @../core/fr.vmparams || pause\r\n"));
            write(rCore, "core/fr.vmparams", fr);
            Map<String, byte[]> before = snapshot(rCore);
            var dry = InstallerCases.any(jar, rCore, "--dry-run");
            ok(dry.exit() == 0 && dry.out().contains("fr.vmparams") && !dry.out().contains("SKIP unrecognized launcher") && !dry.out().contains("SKIP argfile without proven consumer") && dry.out().contains("would change"), "core/fr.vmparams dry-run\n" + dry.out());
            sameSnapshot(before, snapshot(rCore), "core/fr.vmparams dry-run");
            run(jar, rCore, "--install");
            ok(Arrays.equals(Files.readAllBytes(rCore.resolve("core/fr.vmparams")), insertBeforeCp(fr, FLAG, "\n")), "core/fr.vmparams install bytes");
            ok(Arrays.equals(Files.readAllBytes(rCore.resolve("starsector-core/fr.bat")), bytes("..\\jre\\bin\\java.exe @../core/fr.vmparams || pause\r\n")), "core/fr.vmparams consumer wrapper changed");
            uninstallExpect(jar, rCore, 0);
            ok(Arrays.equals(Files.readAllBytes(rCore.resolve("core/fr.vmparams")), fr), "core/fr.vmparams uninstall bytes");
            ok(Arrays.equals(Files.readAllBytes(rCore.resolve("starsector-core/fr.bat")), bytes("..\\jre\\bin\\java.exe @../core/fr.vmparams || pause\r\n")), "core/fr.vmparams consumer wrapper changed after uninstall");

            Path rScF = root(base, "starsector-core-fr", true);
            Files.createDirectories(rScF.resolve("starsector-core"));
            roundTrip(jar, rScF, "starsector-core/fr.vmparams", fr, insertBeforeCp(fr, FLAG, "\n"), "starsector-core/fr.bat", frBat, FLAG, false, "starsector-core/fr.vmparams");

            Path rScV = root(base, "starsector-core-vm", true);
            Files.createDirectories(rScV.resolve("starsector-core"));
            byte[] scWrapper = bytes("..\\jre\\bin\\java.exe @vmparams || pause\r\n");
            roundTrip(jar, rScV, "starsector-core/vmparams", fr, insertBeforeCp(fr, FLAG, "\n"), "starsector-core/fr.bat", scWrapper, FLAG, false, "starsector-core/vmparams");
            System.out.println("PASS installer v0.9.5: core/fr.vmparams (physical core/, proven by a starsector-core consumer wrapper), starsector-core/fr.vmparams and starsector-core/vmparams with consumer wrappers recognized and round-trip with ../mods token; uninstall restores bytes with exit 0 (third-party fr.jar only)");
        }

        // ---- 4. Miko presets: root wrapper -> root Java cwd -> mods/... token ----
        {
            for (String preset : List.of("Miko_Simple", "Miko_Lite")) {
                Path r = root(base, preset, true);
                byte[] wrapper = bytes("..\\jre\\bin\\java.exe @" + preset + ".txt || pause\r\n");
                roundTrip(jar, r, preset + ".txt", fr, insertBeforeCp(fr, ROOT_FLAG, "\n"), preset + ".bat", wrapper, ROOT_FLAG, false, preset + " editable");
                var dry = InstallerCases.any(jar, r, "--dry-run");
                ok(!dry.out().contains("DETECTED_PRESET_NOT_EDITABLE"), preset + " single editable preset got NOT_EDITABLE\n" + dry.out());
                ok(dry.out().contains("plan: insert"), preset + " editable dry-run plan\n" + dry.out());
            }
            // multi preset -> both not editable, bytes untouched
            Path rm = root(base, "miko-multi", true);
            byte[] wSimple = bytes("..\\jre\\bin\\java.exe @Miko_Simple.txt || pause\r\n");
            byte[] wLite = bytes("..\\jre\\bin\\java.exe @Miko_Lite.txt || pause\r\n");
            write(rm, "Miko_Simple.txt", fr); write(rm, "Miko_Lite.txt", fr);
            write(rm, "Miko_Simple.bat", wSimple); write(rm, "Miko_Lite.bat", wLite);
            Map<String, byte[]> before = snapshot(rm);
            var dry = InstallerCases.any(jar, rm, "--dry-run");
            ok(dry.exit() == 2, "multi preset dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(count(dry.out(), "DETECTED_PRESET_NOT_EDITABLE") >= 2, "multi preset code count\n" + dry.out());
            ok(!dry.out().contains("would change"), "multi preset printed change plan\n" + dry.out());
            sameSnapshot(before, snapshot(rm), "multi preset dry-run");
            ok(InstallerCases.backups(rm) == 0, "multi preset dry-run backups");
            var inst = InstallerCases.any(jar, rm, "--install");
            ok(inst.exit() == 2 && inst.out().contains("DETECTED_PRESET_NOT_EDITABLE"), "multi preset install exit=" + inst.exit() + "\n" + inst.out());
            sameSnapshot(before, snapshot(rm), "multi preset install");
            ok(InstallerCases.backups(rm) == 0, "multi preset install backups");
            // unreferenced preset -> not editable
            Path ru = root(base, "miko-unref", true);
            write(ru, "Miko_Simple.txt", fr);
            Map<String, byte[]> beforeU = snapshot(ru);
            var dryU = InstallerCases.any(jar, ru, "--dry-run");
            ok(dryU.exit() == 2 && dryU.out().contains("DETECTED_PRESET_NOT_EDITABLE"), "unreferenced preset dry-run exit=" + dryU.exit() + "\n" + dryU.out());
            sameSnapshot(beforeU, snapshot(ru), "unreferenced preset dry-run");
            var instU = InstallerCases.any(jar, ru, "--install");
            ok(instU.exit() == 2 && instU.out().contains("DETECTED_PRESET_NOT_EDITABLE"), "unreferenced preset install exit=" + instU.exit() + "\n" + instU.out());
            sameSnapshot(beforeU, snapshot(ru), "unreferenced preset install");
            ok(InstallerCases.backups(ru) == 0, "unreferenced preset backups");
            System.out.println("PASS installer v0.9.5: Miko_Simple/Miko_Lite root-cwd editable single-preset edited with mods/... token; multi-preset and unreferenced preset -> DETECTED_PRESET_NOT_EDITABLE with 0 bytes changed");
        }

        // ---- 5. StarFG managed scripts freeze everything ----
        {
            Path r = root(base, "starfg", true);
            byte[] runtime = bytes("# StarFG managed launcher\r\n& $java -javaagent:starfg.jar -cp x com.fs.starfarer.StarfarerLauncher\r\n");
            byte[] launch = bytes("# StarFG launch\r\nStart-Process java -ArgumentList @('-cp','x','com.fs.starfarer.StarfarerLauncher')\r\n");
            write(r, "Runtime.ps1", runtime);
            write(r, "Launch.ps1", launch);
            write(r, "fr.vmparams", fr);
            write(r, "fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 2, "StarFG dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT"), "StarFG dry-run code\n" + dry.out());
            ok(dry.out().contains("Runtime.ps1") && dry.out().contains("Launch.ps1"), "StarFG dry-run did not name managed scripts\n" + dry.out());
            ok(!dry.out().contains("would change"), "StarFG dry-run printed a change plan\n" + dry.out());
            sameSnapshot(before, snapshot(r), "StarFG dry-run");
            ok(InstallerCases.backups(r) == 0, "StarFG dry-run backups");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 2 && inst.out().contains("MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT"), "StarFG install exit=" + inst.exit() + "\n" + inst.out());
            sameSnapshot(before, snapshot(r), "StarFG install");
            ok(InstallerCases.backups(r) == 0, "StarFG install backups");
            System.out.println("PASS installer v0.9.5: StarFG Runtime.ps1/Launch.ps1 -> MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT, managed/launcher files frozen (0 bytes changed, 0 backups)");
        }

        // ---- 6. SSOptimizer detection (warning only; its files untouched) ----
        {
            Path r = root(base, "ssoptimizer", true);
            write(r, "starsector.bat", bytes("@echo off\r\njava -cp x com.fs.starfarer.StarfarerLauncher\r\n"));
            byte[] ssoJar = bytes("SSO-PLACEHOLDER");
            write(r, "ssoptimizer/agent.jar", ssoJar);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "SSOptimizer dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("CONFLICT_SSOPTIMIZER_DETECTED"), "SSOptimizer dry-run code\n" + dry.out());
            sameSnapshot(before, snapshot(r), "SSOptimizer dry-run");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.out().contains("CONFLICT_SSOPTIMIZER_DETECTED"), "SSOptimizer install code\n" + inst.out());
            ok(Arrays.equals(Files.readAllBytes(r.resolve("ssoptimizer/agent.jar")), ssoJar), "SSOptimizer jar changed");
            System.out.println("PASS installer v0.9.5: ssoptimizer/agent.jar -> CONFLICT_SSOPTIMIZER_DETECTED, SSOptimizer files untouched");
        }

        // ---- 7. StarCore galaxy-kernel token in active chain -> conflict, no CT token ----
        {
            Path r = root(base, "starcore", true);
            byte[] galaxy = insertBeforeCp(fr, "-javaagent:../mods/starcore/galaxy-kernel-agent.jar", "\n");
            write(r, "fr.vmparams", galaxy);
            write(r, "fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 2, "StarCore dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("CONFLICT_STARCORE_DETECTED"), "StarCore dry-run code\n" + dry.out());
            sameSnapshot(before, snapshot(r), "StarCore dry-run");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 2 && inst.out().contains("CONFLICT_STARCORE_DETECTED"), "StarCore install exit=" + inst.exit() + "\n" + inst.out());
            sameSnapshot(before, snapshot(r), "StarCore install");
            ok(count(iso(Files.readAllBytes(r.resolve("fr.vmparams"))), FLAG) == 0, "StarCore conflict added a Combat Turbo token");
            ok(InstallerCases.backups(r) == 0, "StarCore conflict created backups");
            System.out.println("PASS installer v0.9.5: galaxy-kernel-agent.jar in active fr.vmparams chain -> CONFLICT_STARCORE_DETECTED, no second/CT token added, bytes unchanged");
        }

        // ---- 8. Standalone FR folder without mods payload: dry-run exits 0 and recognizes starsector-core/fr.vmparams ----
        {
            Path r = root(base, "fr-nopayload", false);
            Files.createDirectories(r.resolve("starsector-core"));
            write(r, "starsector-core/fr.vmparams", fr);
            write(r, "starsector-core/fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "no-payload FR dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("fr.vmparams") && !dry.out().contains("SKIP unrecognized launcher"), "no-payload FR dry-run not identified\n" + dry.out());
            ok(dry.out().contains("BLOCKED_MISSING_PAYLOAD") && dry.out().contains("would change"), "no-payload FR dry-run plan\n" + dry.out());
            ok(dry.out().contains("plan: insert '" + FLAG + "' before -classpath at line " + lineNo(fr, cpStart(fr))), "no-payload FR plan line\n" + dry.out());
            sameSnapshot(before, snapshot(r), "no-payload dry-run");
            ok(InstallerCases.backups(r) == 0, "no-payload dry-run backups");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() != 0 && inst.out().contains("copy mod folder into GAME_ROOT/mods first"), "no-payload install exit=" + inst.exit() + "\n" + inst.out());
            sameSnapshot(before, snapshot(r), "no-payload install");
            System.out.println("PASS installer v0.9.5: standalone FR folder without mods payload dry-run exits 0 and recognizes starsector-core/fr.vmparams (BLOCKED_MISSING_PAYLOAD, 0 writes); install refuses");
        }

        // ---- 9. M1/I-4: install, then StarFG manager scripts appear; uninstall still restores the ledger postimage first ----
        {
            Path r = root(base, "install-then-starfg", true);
            byte[] plain = bytes("-Xms512m\n-Xmx4g\n-classpath\nstarfarer.api.jar\ncom.fs.starfarer.StarfarerLauncher\n");
            byte[] wrapper = bytes("@echo off\r\njava @vmparams\r\n");
            write(r, "vmparams", plain);
            write(r, "starsector.bat", wrapper);
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "install-then-StarFG install exit=" + inst.exit() + "\n" + inst.out());
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), insertBeforeCp(plain, ROOT_FLAG, "\n")), "precondition: install did not patch root vmparams");
            ok(InstallerCases.backups(r) == 1, "precondition: install did not create one backup");
            byte[] runtime = bytes("# StarFG managed launcher\r\n& $java -cp x com.fs.starfarer.StarfarerLauncher\r\n");
            byte[] launch = bytes("# StarFG launch\r\nStart-Process java -ArgumentList @('-cp','x','com.fs.starfarer.StarfarerLauncher')\r\n");
            write(r, "Runtime.ps1", runtime);
            write(r, "Launch.ps1", launch);
            var un = uninstallExpect(jar, r, 0);
            String all = un.out() + "\n" + utf8(un);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), plain), "uninstall after StarFG introduction did not restore ledger preimage bytes");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "root wrapper changed after uninstall");
            ok(!all.contains("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN"), "restored preimage unexpectedly had a token\n" + all);
            ok(!all.contains("Exception") && !all.contains("cannot restore") && !all.contains("checksum mismatch"), "unexpected error in uninstall output\n" + all);
            long backupsAfter = InstallerCases.backups(r);
            var un2 = uninstallExpect(jar, r, 0);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), plain), "second uninstall changed bytes");
            ok(InstallerCases.backups(r) == backupsAfter, "second uninstall created backups");
            ok(un2.out().contains("unchanged") || un2.out().contains("already"), "second uninstall did not report unchanged\n" + un2.out());
            System.out.println("PASS installer v0.9.5 M1/I-4: install (root wrapper + vmparams, ledger recorded) -> StarFG Runtime.ps1/Launch.ps1 appear -> --uninstall restores ledger preimage bytes, exit 0 (zero residual), wrapper untouched, no error; second uninstall exit 0 and unchanged");
        }

        // ---- 10. M3/I-2 + M1/I-4: legal legacy agent migration, and uninstall restoring a preimage that already carries a token ----
        {
            Path r = root(base, "legacy-migration", true);
            Files.createDirectories(r.resolve("starsector-core"));
            Path legacyJar = writeJar(r, "mods/legacy-ct/combat-turbo-agent.jar",
                "io.combatturbo.agent.CombatTurboPremain", "Combat Turbo", "legacy.txt");
            byte[] legacyJarBytes = Files.readAllBytes(legacyJar);
            String legacyToken = "-javaagent:../mods/legacy-ct/combat-turbo-agent.jar=legacy.properties";
            String newToken = FLAG + "=legacy.properties";
            byte[] original = insertBeforeCp(fr, legacyToken, "\n");
            write(r, "starsector-core/fr.vmparams", original);
            write(r, "starsector-core/fr.bat", frBat);
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "legacy migration install exit=" + inst.exit() + "\n" + inst.out() + "\n" + utf8(inst));
            byte[] migrated = Files.readAllBytes(r.resolve("starsector-core/fr.vmparams"));
            ok(Arrays.equals(migrated, insertBeforeCp(fr, newToken, "\n")),
                "legacy migration did not replace the token with the current flag preserving options\n---got---\n" + iso(migrated) + "\n---want---\n" + iso(insertBeforeCp(fr, newToken, "\n")));
            ok(Arrays.equals(Files.readAllBytes(legacyJar), legacyJarBytes), "legacy agent jar changed during migration");
            var un = InstallerCases.any(jar, r, "--uninstall");
            String all = un.out() + "\n" + utf8(un);
            ok(un.exit() == 2, "uninstall restoring preimage-with-token exit=" + un.exit() + "\n" + all);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams")), original), "uninstall did not restore the token-bearing preimage bytes");
            ok(all.contains("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN"), "missing RESTORED_PREIMAGE_WITH_EXISTING_TOKEN in uninstall output\n" + all);
            ok(all.contains("REMAINING_JAVAAGENT"), "missing REMAINING_JAVAAGENT in uninstall output\n" + all);
            ok(all.contains("legacy-ct/combat-turbo-agent.jar"), "REMAINING_JAVAAGENT line does not name the remaining token\n" + all);
            ok(!all.contains("全部已清除") && !all.contains("放心删除"), "uninstall with remaining token printed an all-clear message\n" + all);
            ok(Arrays.equals(Files.readAllBytes(legacyJar), legacyJarBytes), "legacy agent jar changed during uninstall");
            System.out.println("PASS installer v0.9.5 I-2 legacy migration: manifest-owned mods/legacy-ct token with =options migrated to current flag preserving options; uninstall restores the token-bearing preimage byte-exact");
            System.out.println("PASS installer v0.9.5 M1/I-4 preimage-with-token: uninstall restored original bytes, exit 2, output has RESTORED_PREIMAGE_WITH_EXISTING_TOKEN + REMAINING_JAVAAGENT naming legacy-ct/combat-turbo-agent.jar, no all-clear text");
        }

        // ---- 10b. R02: legacy CT identity is the exact CT entry class; Premain-Class io.combatturbo.agent.AgentMain still migrates ----
        {
            Path r = root(base, "legacy-agentmain", true);
            Files.createDirectories(r.resolve("starsector-core"));
            Path legacyJar = writeJar(r, "mods/legacy-agentmain/combat-turbo-agent.jar",
                "io.combatturbo.agent.AgentMain", "Old Combat Turbo", "legacy.txt");
            byte[] legacyJarBytes = Files.readAllBytes(legacyJar);
            String legacyToken = "-javaagent:../mods/legacy-agentmain/combat-turbo-agent.jar=legacy.properties";
            String newToken = FLAG + "=legacy.properties";
            byte[] original = insertBeforeCp(fr, legacyToken, "\n");
            write(r, "starsector-core/fr.vmparams", original);
            write(r, "starsector-core/fr.bat", frBat);
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "AgentMain legacy migration install exit=" + inst.exit() + "\n" + inst.out() + "\n" + utf8(inst));
            byte[] migrated = Files.readAllBytes(r.resolve("starsector-core/fr.vmparams"));
            ok(Arrays.equals(migrated, insertBeforeCp(fr, newToken, "\n")),
                "AgentMain legacy migration did not replace the token with the current flag preserving options\n---got---\n" + iso(migrated));
            ok(Arrays.equals(Files.readAllBytes(legacyJar), legacyJarBytes), "AgentMain legacy agent jar changed during migration");
            var un = InstallerCases.any(jar, r, "--uninstall");
            String all = un.out() + "\n" + utf8(un);
            ok(un.exit() == 2, "AgentMain legacy uninstall exit=" + un.exit() + " (CT basename preimage still residually referenced)\n" + all);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams")), original), "AgentMain legacy uninstall did not restore original bytes");
            ok(all.contains("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN"), "AgentMain legacy uninstall lacks RESTORED_PREIMAGE_WITH_EXISTING_TOKEN\n" + all);
            ok(all.contains("REMAINING_JAVAAGENT"), "AgentMain legacy uninstall lacks REMAINING_JAVAAGENT\n" + all);
            ok(all.contains("legacy-agentmain/combat-turbo-agent.jar"), "AgentMain legacy REMAINING_JAVAAGENT does not name the remaining token\n" + all);
            ok(!all.contains("全部已清除") && !all.contains("放心删除"), "AgentMain legacy uninstall printed an all-clear message\n" + all);
            ok(Arrays.equals(Files.readAllBytes(legacyJar), legacyJarBytes), "AgentMain legacy agent jar changed during uninstall");
            System.out.println("PASS installer v0.9.5 R02 legacy AgentMain: mods/legacy-agentmain/combat-turbo-agent.jar with Premain-Class io.combatturbo.agent.AgentMain migrates to ../mods/... preserving options; uninstall restores CT-token preimage byte-exact with exit 2 + RESTORED_PREIMAGE_WITH_EXISTING_TOKEN/REMAINING_JAVAAGENT");
        }

        // ---- 11. uninstall.bat text: 'safe to delete' only on the exit-0 success branch; warning branch says keep ----
        {
            Path packBat = data.toAbsolutePath().normalize().getParent().getParent().getParent().resolve("pack").resolve("uninstall.bat");
            ok(Files.isRegularFile(packBat), "pack/uninstall.bat not found at " + packBat);
            String bat = Files.readString(packBat, StandardCharsets.UTF_8).replace("\uFEFF", "");
            ok(bat.contains("放心删除本文件夹"), "uninstall.bat has no exit-0 success phrase 放心删除本文件夹");
            // Split into labelled blocks (batch labels start with ':' at line start).
            Map<String, String> blocks = new LinkedHashMap<>();
            String cur = "<head>";
            StringBuilder sb = new StringBuilder();
            for (String line : bat.split("\\R", -1)) {
                if (line.matches("^:[A-Za-z0-9_]+\\s*$")) {
                    blocks.put(cur.toLowerCase(Locale.ROOT), sb.toString());
                    cur = line.trim().substring(1); sb.setLength(0);
                }
                sb.append(line).append('\n');
            }
            blocks.put(cur.toLowerCase(Locale.ROOT), sb.toString());
            ok(blocks.containsKey("warn"), "uninstall.bat has no :warn label:\n" + blocks.keySet());
            java.util.function.BiFunction<Map<String, String>, String, Set<String>> reach = (bs, start) -> {
                Set<String> seen = new LinkedHashSet<>();
                Deque<String> todo = new ArrayDeque<>(); todo.add(start);
                while (!todo.isEmpty()) {
                    String lab = todo.pop();
                    if (!seen.add(lab)) continue;
                    String body = bs.get(lab);
                    if (body == null) continue;
                    Matcher gm = Pattern.compile("(?i)\\bgoto\\s+:?([A-Za-z0-9_]+)").matcher(body);
                    while (gm.find()) if (bs.containsKey(gm.group(1).toLowerCase(Locale.ROOT))) todo.add(gm.group(1).toLowerCase(Locale.ROOT));
                }
                return seen;
            };
            String warnReachText = reach.apply(blocks, "warn").stream().map(blocks::get).filter(Objects::nonNull).reduce("", String::concat);
            ok(!warnReachText.contains("放心删除"), ":warn branch can reach the 放心删除本文件夹 success text:\n" + warnReachText);
            ok(Pattern.compile("(请勿|不要|切勿|不得)[^\\r\\n。]{0,10}(删除|删)").matcher(warnReachText).find() && warnReachText.contains("本文件夹"),
                ":warn branch lacks explicit do-not-delete wording:\n" + warnReachText);
            String okReachText = reach.apply(blocks, "ok").stream().map(blocks::get).filter(Objects::nonNull).reduce("", String::concat);
            ok(okReachText.contains("放心删除本文件夹"), ":ok success branch does not print 放心删除本文件夹:\n" + okReachText);
            for (String bad : List.of("failed", "nojava")) {
                if (!blocks.containsKey(bad)) continue;
                String text = reach.apply(blocks, bad).stream().map(blocks::get).filter(Objects::nonNull).reduce("", String::concat);
                ok(!text.contains("放心删除"), ":" + bad + " branch can reach 放心删除 success text:\n" + text);
            }
            System.out.println("PASS installer v0.9.5 M1 uninstall.bat text: 放心删除本文件夹 only reachable from :ok; :warn prints explicit do-not-delete wording and cannot reach the success tail; failed/nojava cannot reach it either");
        }

        // ---- 12. M2/I-1: root starsector.bat (Java cwd = root) referencing root vmparams -> mods/... token ----
        {
            Path r = root(base, "root-wrapper-cwd", true);
            byte[] wrapper = bytes("@echo off\r\njava @vmparams\r\n");
            write(r, "vmparams", fr);
            write(r, "starsector.bat", wrapper);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "root-cwd dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("vmparams") && dry.out().contains("would change"), "root-cwd dry-run output\n" + dry.out());
            ok(dry.out().contains("plan: insert '" + ROOT_FLAG + "'"), "root-cwd dry-run plan did not use mods/... token\n" + dry.out());
            ok(!dry.out().contains("plan: insert '" + FLAG + "'"), "root-cwd dry-run guessed ../mods\n" + dry.out());
            sameSnapshot(before, snapshot(r), "root-cwd dry-run");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "root-cwd install exit=" + inst.exit() + "\n" + inst.out());
            byte[] installed = Files.readAllBytes(r.resolve("vmparams"));
            ok(Arrays.equals(installed, insertBeforeCp(fr, ROOT_FLAG, "\n")),
                "root-cwd install bytes differ (must use mods/..., not ../mods)\n---got---\n" + iso(installed));
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "root wrapper changed");
            ok(!iso(installed).contains("../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"), "root-cwd token wrongly uses ../mods");
            ok(InstallerCases.backups(r) == 1, "root-cwd backup count");
            // R03: restored preimage carries only third-party -javaagent:fr.jar -> exit 0, no CT residual marker.
            uninstallExpect(jar, r, 0);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), fr), "root-cwd uninstall not byte-exact");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "root wrapper changed after uninstall");
            System.out.println("PASS installer v0.9.5 M2/I-1 root wrapper: root starsector.bat @vmparams (Java cwd=root) -> -javaagent:mods/... token (not ../mods), wrapper untouched, uninstall byte-exact with exit 0 (restored preimage carries only third-party -javaagent:fr.jar, no RESTORED_PREIMAGE_WITH_EXISTING_TOKEN/REMAINING_JAVAAGENT)");
        }

        // ---- 13. R05(c): two wrappers with different Java cwds share root vmparams; this fixture root lives under a
        // non-ASCII path (F:\agy手会话 ...), so the absolute-path fallback is not encodable -> BLOCKED_AMBIGUOUS_CWD ----
        {
            Path r = root(base, "shared-argfile-cwd", true);
            Files.createDirectories(r.resolve("starsector-core"));
            write(r, "vmparams", fr);
            byte[] rootBat = bytes("@echo off\r\njava @vmparams\r\n");
            byte[] coreBat = bytes("@echo off\r\ncd /d \"%~dp0\"\r\n..\\jre\\bin\\java.exe @..\\vmparams\r\n");
            write(r, "starsector.bat", rootBat);
            write(r, "starsector-core/starsector.bat", coreBat);
            String rootPath = r.toAbsolutePath().toString();
            ok(!asciiPrintable(rootPath), "R05(c) fixture requires a non-ASCII root path, got: " + rootPath);
            Map<String, byte[]> before = snapshot(r);
            var inst = InstallerCases.any(jar, r, "--install");
            String out = inst.out();
            ok(inst.exit() == 2, "non-ASCII ambiguous-cwd install exit=" + inst.exit() + "\n" + out);
            ok(out.contains("BLOCKED_AMBIGUOUS_CWD"), "non-ASCII ambiguous-cwd refusal lacks BLOCKED_AMBIGUOUS_CWD\n" + out);
            sameSnapshot(before, snapshot(r), "non-ASCII ambiguous-cwd refusal");
            ok(InstallerCases.backups(r) == 0, "non-ASCII ambiguous-cwd refusal created backups");
            System.out.println("PASS installer v0.9.5 R05(c) shared argfile under non-ASCII root: root wrapper (cwd=root) + core wrapper (cwd=starsector-core) share root vmparams -> BLOCKED_AMBIGUOUS_CWD (absolute path not encodable), exit 2, 0 bytes changed, 0 backups");
        }

        // ---- 14. M3/I-2: external same-basename JAR (manifest not Combat Turbo) is never claimed/replaced/removed ----
        {
            Path r = root(base, "foreign-same-name", true);
            Files.createDirectories(r.resolve("starsector-core"));
            Path foreignJar = writeJar(r, "custom-turbo/combat-turbo-agent.jar",
                "com.example.foreign.ForeignPremain", "Custom Agent", "foreign.txt");
            byte[] foreignBytes = Files.readAllBytes(foreignJar);
            String foreignToken = "-javaagent:../custom-turbo/combat-turbo-agent.jar=my.properties";
            write(r, "starsector-core/fr.vmparams", insertBeforeCp(fr, foreignToken, "\n"));
            write(r, "starsector-core/fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 2, "foreign same-name install exit=" + inst.exit() + "\n" + inst.out() + "\n" + utf8(inst));
            ok(inst.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "foreign same-name install lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + inst.out());
            sameSnapshot(before, snapshot(r), "foreign same-name install");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on install");
            var un = InstallerCases.any(jar, r, "--uninstall");
            ok(un.exit() == 2, "foreign same-name uninstall exit=" + un.exit() + "\n" + un.out() + "\n" + utf8(un));
            ok(un.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "foreign same-name uninstall lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + un.out());
            sameSnapshot(before, snapshot(r), "foreign same-name uninstall");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on uninstall");
            String launcherText = iso(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams")));
            ok(launcherText.contains(foreignToken), "foreign token was rewritten/migrated");
            System.out.println("PASS installer v0.9.5 M3/I-2: external custom custom-turbo/combat-turbo-agent.jar (non-CT manifest) with =options -> install and uninstall SKIPPED_FOREIGN_SAME_NAME_AGENT, exit 2, launcher+external jar 0 bytes changed, token not migrated");
        }

        // ---- 15. I-3: installer state path is a junction/reparse point escaping root -> refuse install and uninstall, no writes ----
        {
            Path outside = Files.createTempDirectory(base, "outside-");
            Path r = root(base, "reparse-junction", true);
            Path link = r.resolve("mods/starsector-combat-turbo/installer");
            Files.createDirectories(link.getParent());
            boolean linked = false;
            String linkMethod = "mklink /J";
            try {
                Process pb = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), outside.toString())
                    .redirectErrorStream(true).start();
                String mout = new String(pb.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
                if (pb.waitFor() == 0) linked = true;
                else linkMethod = "Files.createSymbolicLink (mklink /J exit " + mout.trim() + ")";
            } catch (Exception ignored) {}
            if (!linked) {
                try { Files.createSymbolicLink(link, outside); linked = true; }
                catch (Exception e) { linkMethod = "fallback symlink failed: " + e; }
            }
            if (!linked) {
                System.out.println("SKIP installer v0.9.5 I-3 junction case: cannot create directory junction/symlink on this account (" + linkMethod + ")");
            } else {
                byte[] rootBat = bytes("@echo off\r\njava @vmparams\r\n");
                write(r, "vmparams", insertBeforeCp(fr, ROOT_FLAG, "\n")); // looks installed; only ledger restore could proceed
                write(r, "starsector.bat", rootBat);
                Map<String, byte[]> outsideBefore = snapshot(outside);
                ok(outsideBefore.isEmpty(), "outside directory not empty before test");
                Map<String, byte[]> rootFilesBefore = new TreeMap<>();
                for (String rel : List.of("vmparams", "starsector.bat", PAYLOAD)) rootFilesBefore.put(rel, Files.readAllBytes(r.resolve(rel)));
                var inst = InstallerCases.any(jar, r, "--install");
                String instAll = inst.out() + "\n" + utf8(inst);
                ok(inst.exit() != 0, "junction install exit=" + inst.exit() + " (must refuse)\n" + instAll);
                ok(instAll.toLowerCase(Locale.ROOT).contains("reparse point"), "junction install output lacks 'reparse point'\n" + instAll);
                sameSnapshot(outsideBefore, snapshot(outside), "junction install outside dir");
                for (var e : rootFilesBefore.entrySet()) ok(Arrays.equals(e.getValue(), Files.readAllBytes(r.resolve(e.getKey()))), "junction install changed root file " + e.getKey());
                var un = InstallerCases.any(jar, r, "--uninstall");
                String unAll = un.out() + "\n" + utf8(un);
                ok(un.exit() != 0, "junction uninstall exit=" + un.exit() + " (must refuse)\n" + unAll);
                ok(unAll.toLowerCase(Locale.ROOT).contains("reparse point"), "junction uninstall output lacks 'reparse point'\n" + unAll);
                sameSnapshot(outsideBefore, snapshot(outside), "junction uninstall outside dir");
                for (var e : rootFilesBefore.entrySet()) ok(Arrays.equals(e.getValue(), Files.readAllBytes(r.resolve(e.getKey()))), "junction uninstall changed root file " + e.getKey());
                System.out.println("PASS installer v0.9.5 I-3: mods/starsector-combat-turbo/installer junction -> install and uninstall both exit nonzero with 'reparse point', outside dir got 0 files (no ledger/pre), launcher bytes unchanged");
            }
        }

        // ---- 16. R01 (reversed): @vmparams after the main class is an application argument, not a JVM argfile reference ----
        {
            Path r = root(base, "root-wrapper-after-main", true);
            byte[] wrapper = bytes("@echo off\r\njava -cp starsector-core/starfarer_obf.jar com.fs.starfarer.StarfarerLauncher @vmparams\r\n");
            write(r, "vmparams", fr);
            write(r, "starsector.bat", wrapper);
            Map<String, byte[]> before = snapshot(r);
            String batchFlag = "\"-javaagent:%~dp0mods/starsector-combat-turbo/agent/combat-turbo-agent.jar\"";
            byte[] expectedWrapper;
            {
                String w = iso(wrapper);
                int cp = w.indexOf("-cp ");
                ok(cp >= 0, "after-main wrapper fixture has no -cp");
                expectedWrapper = bytes(w.substring(0, cp) + batchFlag + " " + w.substring(cp));
            }
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "after-main wrapper dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("SKIP argfile without proven consumer: vmparams"), "after-main dry-run did not skip vmparams as having no proven consumer\n" + dry.out());
            ok(dry.out().contains("would change"), "after-main dry-run printed no planned wrapper change\n" + dry.out());
            ok(!dry.out().contains("SKIP unrecognized launcher: starsector.bat"), "after-main wrapper wrongly unrecognized\n" + dry.out());
            sameSnapshot(before, snapshot(r), "after-main dry-run");
            ok(InstallerCases.backups(r) == 0, "after-main dry-run created backups");
            var inst = InstallerCases.any(jar, r, "--install");
            String all = inst.out() + "\n" + utf8(inst);
            ok(inst.exit() == 0, "after-main wrapper install exit=" + inst.exit() + "\n" + all);
            byte[] installedWrapper = Files.readAllBytes(r.resolve("starsector.bat"));
            ok(Arrays.equals(installedWrapper, expectedWrapper),
                "after-main wrapper was not edited with the CT token before -cp\n---got---\n" + iso(installedWrapper) + "\n---want---\n" + iso(expectedWrapper));
            String wt = iso(installedWrapper);
            ok(count(wt, batchFlag) == 1, "after-main wrapper CT token count=" + count(wt, batchFlag));
            ok(wt.indexOf(batchFlag) < wt.indexOf("-cp "), "after-main wrapper token is not before -cp");
            ok(count(wt, "@vmparams") == 1 && wt.endsWith("StarfarerLauncher @vmparams\r\n"), "after-main wrapper @vmparams argument changed: " + wt);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), fr), "after-main root vmparams (no proven consumer) was modified\n" + iso(Files.readAllBytes(r.resolve("vmparams"))));
            ok(InstallerCases.backups(r) == 1 && backupsNamed(r, "starsector.bat") == 1 && backupsNamed(r, "vmparams") == 0,
                "after-main install backups: total=" + InstallerCases.backups(r) + " wrapper=" + backupsNamed(r, "starsector.bat") + " vmparams=" + backupsNamed(r, "vmparams"));
            uninstallExpect(jar, r, 0);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "after-main wrapper not restored byte-exact");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), fr), "after-main root vmparams changed after uninstall");
            System.out.println("PASS installer v0.9.5 R01 after-main @argfile: root starsector.bat 'java -cp ... StarfarerLauncher @vmparams' is a direct wrapper (single CT token inserted before -cp, @vmparams application argument byte-unchanged); root vmparams is SKIP argfile without proven consumer (untouched, 0 backup); uninstall restores wrapper byte-exact with exit 0");
        }

        // ---- 17. B01: native starsector.exe (root regular file) consumes root vmparams with Java cwd starsector-core ----
        {
            Path r = root(base, "native-exe", true);
            Files.write(r.resolve("starsector.exe"), bytes("MZ-placeholder"));
            Files.createDirectories(r.resolve("starsector-core"));
            byte[] plain = PLAIN_VMP;
            write(r, "vmparams", plain);
            Map<String, byte[]> before = snapshot(r);
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "B01 dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("plan: insert '" + FLAG + "' before -classpath at line " + lineNo(plain, cpStart(plain))), "B01 dry-run plan is not ../mods/...\n" + dry.out());
            ok(!dry.out().contains("SKIP argfile without proven consumer: vmparams"), "B01 dry-run treated the native EXE consumer as absent\n" + dry.out());
            sameSnapshot(before, snapshot(r), "B01 dry-run");
            ok(InstallerCases.backups(r) == 0, "B01 dry-run created backups");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "B01 install exit=" + inst.exit() + "\n" + inst.out());
            byte[] installed = Files.readAllBytes(r.resolve("vmparams"));
            byte[] expected = insertBeforeCp(plain, FLAG, "\n");
            ok(Arrays.equals(installed, expected), "B01 root vmparams not patched with the core-relative ../mods/... token\n---got---\n" + iso(installed) + "\n---want---\n" + iso(expected));
            String t = iso(installed);
            ok(count(t, FLAG) == 1, "B01 token count=" + count(t, FLAG));
            ok(!t.contains(ROOT_FLAG), "B01 root vmparams used the ROOT_FLAG mods/... token\n" + t);
            String absAgent = r.toAbsolutePath().normalize().toString().replace('\\', '/') + "/" + PAYLOAD;
            ok(!t.contains("-javaagent:" + absAgent) && !t.contains("-javaagent:" + absAgent.replace('/', '\\')), "B01 used an absolute -javaagent token\n" + t);
            String tokenPath = agentTokenPath(t);
            ok(tokenPath.equals("../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"), "B01 token path=" + tokenPath);
            ok(resolvesFrom(r.resolve("starsector-core"), tokenPath, r), "B01 token does not resolve to the payload from starsector-core: " + tokenPath);
            ok(!resolvesFrom(r, tokenPath, r), "B01 token must not resolve from GAME_ROOT: " + tokenPath);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.exe")), before.get("starsector.exe")), "B01 starsector.exe changed");
            ok(InstallerCases.backups(r) == 1 && backupsNamed(r, "vmparams") == 1 && backupsNamed(r, "starsector.exe") == 0,
                "B01 install backups: total=" + InstallerCases.backups(r) + " vmparams=" + backupsNamed(r, "vmparams") + " starsector.exe=" + backupsNamed(r, "starsector.exe"));
            uninstallExpect(jar, r, 0);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), plain), "B01 uninstall did not restore root vmparams byte-exact");
            ok(InstallerCases.backups(r) == 2, "B01 backups after uninstall=" + InstallerCases.backups(r));
            uninstallExpect(jar, r, 0);
            ok(InstallerCases.backups(r) == 2 && Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), plain), "B01 second uninstall added backups or changed bytes");
            System.out.println("PASS installer v0.9.5 B01 native starsector.exe: root vmparams token is exactly ../mods/... (no mods/... ROOT_FLAG, no absolute token) and resolves to the payload from starsector-core only; starsector.exe untouched; uninstall byte-exact exit 0, backups 1 then 2 with no extra backups");
        }

        // ---- 18. B01/R01: argfile without a proven consumer is skipped, never edited, and does not cause exit 2 ----
        {
            Path r = root(base, "no-consumer", true);
            byte[] plain = PLAIN_VMP;
            write(r, "vmparams", plain);
            byte[] wrapper = bytes("@echo off\r\njava -cp x com.fs.starfarer.StarfarerLauncher\r\n");
            write(r, "starsector.bat", wrapper);
            Map<String, byte[]> before = snapshot(r);
            var status = InstallerCases.any(jar, r, "--status");
            ok(status.exit() == 0, "no-consumer status exit=" + status.exit() + "\n" + status.out());
            ok(status.out().contains("SKIP argfile without proven consumer: vmparams"), "no-consumer status lacks SKIP argfile without proven consumer: vmparams\n" + status.out());
            sameSnapshot(before, snapshot(r), "no-consumer status");
            ok(InstallerCases.backups(r) == 0, "no-consumer status created backups");
            var dry = InstallerCases.any(jar, r, "--dry-run");
            ok(dry.exit() == 0, "no-consumer dry-run exit=" + dry.exit() + "\n" + dry.out());
            ok(dry.out().contains("SKIP argfile without proven consumer: vmparams"), "no-consumer dry-run lacks SKIP argfile without proven consumer: vmparams\n" + dry.out());
            ok(!dry.out().contains(ROOT_FLAG) && !dry.out().contains(FLAG), "no-consumer dry-run proposed a CT token for the skipped vmparams\n" + dry.out());
            sameSnapshot(before, snapshot(r), "no-consumer dry-run");
            ok(InstallerCases.backups(r) == 0, "no-consumer dry-run created backups");
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "no-consumer install exit=" + inst.exit() + "\n" + inst.out());
            ok(inst.out().contains("SKIP argfile without proven consumer: vmparams"), "no-consumer install lacks SKIP argfile without proven consumer: vmparams\n" + inst.out());
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), plain), "no-consumer vmparams was modified\n" + iso(Files.readAllBytes(r.resolve("vmparams"))));
            String wt = iso(Files.readAllBytes(r.resolve("starsector.bat")));
            ok(count(wt, "\"-javaagent:%~dp0" + PAYLOAD + "\"") == 1, "recognized wrapper was not patched with exactly one token\n" + wt);
            ok(InstallerCases.backups(r) == 1 && backupsNamed(r, "vmparams") == 0 && backupsNamed(r, "starsector.bat") == 1,
                "no-consumer install backups: total=" + InstallerCases.backups(r) + " vmparams=" + backupsNamed(r, "vmparams") + " wrapper=" + backupsNamed(r, "starsector.bat"));
            System.out.println("PASS installer v0.9.5 B01 no-consumer argfile: root vmparams without wrapper/exe/core consumer -> SKIP argfile without proven consumer in status/dry-run/install, no ROOT_FLAG/CORE_FLAG plan, 0 bytes changed, no exit 2; recognized wrapper alone installed (1 backup, 0 for vmparams)");
        }

        // ---- 19. R02: third-party same-name JAR under root/mods with a descriptive Combat Turbo title but a foreign Premain-Class ----
        {
            Path r = root(base, "foreign-in-mods", true);
            Files.createDirectories(r.resolve("starsector-core"));
            Path foreignJar = writeJar(r, "mods/helper/combat-turbo-agent.jar",
                "com.example.foreign.ForeignPremain", "Combat Turbo Helper", "helper.txt");
            byte[] foreignBytes = Files.readAllBytes(foreignJar);
            String foreignToken = "-javaagent:../mods/helper/combat-turbo-agent.jar=helper.properties";
            write(r, "starsector-core/fr.vmparams", insertBeforeCp(fr, foreignToken, "\n"));
            write(r, "starsector-core/fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var inst = InstallerCases.any(jar, r, "--install");
            String instAll = inst.out() + "\n" + utf8(inst);
            ok(inst.exit() == 2, "foreign same-name under mods install exit=" + inst.exit() + "\n" + instAll);
            ok(inst.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "foreign same-name under mods install lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + inst.out());
            sameSnapshot(before, snapshot(r), "foreign same-name under mods install");
            ok(InstallerCases.backups(r) == 0, "foreign same-name under mods install created backups");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on install");
            var un = InstallerCases.any(jar, r, "--uninstall");
            String unAll = un.out() + "\n" + utf8(un);
            ok(un.exit() == 2, "foreign same-name under mods uninstall exit=" + un.exit() + "\n" + unAll);
            ok(un.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "foreign same-name under mods uninstall lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + un.out());
            sameSnapshot(before, snapshot(r), "foreign same-name under mods uninstall");
            ok(InstallerCases.backups(r) == 0, "foreign same-name under mods uninstall created backups");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on uninstall");
            ok(iso(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams"))).contains(foreignToken), "foreign token was rewritten/migrated");
            System.out.println("PASS installer v0.9.5 R02 foreign same-name under mods: mods/helper/combat-turbo-agent.jar (Implementation-Title 'Combat Turbo Helper', Premain-Class com.example.foreign.ForeignPremain) -> SKIPPED_FOREIGN_SAME_NAME_AGENT on install and uninstall, exit 2, entire root snapshot 0 bytes changed, 0 backups, token not migrated");
        }

        // ---- 20. R05(a): ambiguous Java cwd shared by root/core wrappers + apostrophe in the root path (pure ASCII base) ----
        Path asciiA = createAsciiBase("turbo-apostrophe");
        if (asciiA == null) {
            System.out.println("SKIP installer v0.9.5 R05(a) apostrophe ambiguous-cwd: no ASCII writable base (C:\\Users\\Public, C:\\Windows\\Temp, C:\\Temp)");
        } else {
            try {
                Path r = root(asciiA, "Bob's-game", true);
                Files.createDirectories(r.resolve("starsector-core"));
                byte[] original = PLAIN_VMP;
                write(r, "vmparams", original);
                byte[] rootBat = bytes("@echo off\r\njava @vmparams\r\n");
                byte[] coreBat = bytes("@echo off\r\ncd /d \"%~dp0\"\r\n..\\jre\\bin\\java.exe @..\\vmparams\r\n");
                write(r, "starsector.bat", rootBat);
                write(r, "starsector-core/starsector.bat", coreBat);
                String rp = r.toAbsolutePath().toString();
                ok(rp.indexOf('\'') >= 0 && asciiPrintable(rp), "R05(a) root path is not ASCII with an apostrophe as the only unencodable character: " + rp);
                Map<String, byte[]> before = snapshot(r);
                var inst = InstallerCases.any(jar, r, "--install");
                String out = inst.out() + "\n" + utf8(inst);
                ok(inst.exit() == 2, "R05(a) ambiguous-cwd install exit=" + inst.exit() + "\n" + out);
                ok(inst.out().contains("BLOCKED_AMBIGUOUS_CWD"), "R05(a) refusal lacks BLOCKED_AMBIGUOUS_CWD\n" + out);
                sameSnapshot(before, snapshot(r), "R05(a) refusal");
                ok(InstallerCases.backups(r) == 0, "R05(a) refusal created backups");
                System.out.println("PASS installer v0.9.5 R05(a): shared root vmparams with root(cwd=root)/core(cwd=starsector-core) consumers and apostrophe root path " + rp + " -> BLOCKED_AMBIGUOUS_CWD, exit 2, 0 bytes changed, 0 backups");
            } finally { deleteTree(asciiA); }
        }

        // ---- 21. R05(b): same ambiguous cwd under a pure ASCII root -> absolute forward-slash token valid from both cwds ----
        Path asciiB = createAsciiBase("turbo-ambig");
        if (asciiB == null) {
            System.out.println("SKIP installer v0.9.5 R05(b) ASCII ambiguous-cwd: no ASCII writable base (C:\\Users\\Public, C:\\Windows\\Temp, C:\\Temp)");
        } else {
            try {
                Path r = root(asciiB, "shared-cwd", true);
                Files.createDirectories(r.resolve("starsector-core"));
                byte[] original = PLAIN_VMP;
                write(r, "vmparams", original);
                byte[] rootBat = bytes("@echo off\r\njava @vmparams\r\n");
                byte[] coreBat = bytes("@echo off\r\ncd /d \"%~dp0\"\r\n..\\jre\\bin\\java.exe @..\\vmparams\r\n");
                write(r, "starsector.bat", rootBat);
                write(r, "starsector-core/starsector.bat", coreBat);
                String rp = r.toAbsolutePath().toString();
                ok(asciiPrintable(rp), "R05(b) root path is not pure ASCII: " + rp);
                var inst = InstallerCases.any(jar, r, "--install");
                String all = inst.out() + "\n" + utf8(inst);
                ok(inst.exit() == 0, "R05(b) ambiguous-cwd install exit=" + inst.exit() + "\n" + all);
                byte[] installed = Files.readAllBytes(r.resolve("vmparams"));
                String t = iso(installed);
                String expectedPath = rp.replace('\\', '/') + "/" + PAYLOAD;
                String tokenPath = agentTokenPath(t);
                ok(tokenPath.equalsIgnoreCase(expectedPath), "R05(b) ambiguous-cwd token is not the absolute forward-slash payload path\n got=" + tokenPath + "\nwant=" + expectedPath);
                ok(!tokenPath.startsWith("../mods") && !tokenPath.startsWith("mods/"), "R05(b) token used a relative path: " + tokenPath);
                ok(resolvesFrom(r, tokenPath, r), "R05(b) token does not resolve to the payload from GAME_ROOT: " + tokenPath);
                ok(resolvesFrom(r.resolve("starsector-core"), tokenPath, r), "R05(b) token does not resolve to the payload from starsector-core: " + tokenPath);
                ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), rootBat), "R05(b) root wrapper changed");
                ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/starsector.bat")), coreBat), "R05(b) core wrapper changed");
                ok(InstallerCases.backups(r) == 1 && backupsNamed(r, "vmparams") == 1, "R05(b) install backups: total=" + InstallerCases.backups(r) + " vmparams=" + backupsNamed(r, "vmparams"));
                uninstallExpect(jar, r, 0);
                ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), original), "R05(b) uninstall did not restore vmparams byte-exact");
                ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), rootBat), "R05(b) root wrapper changed after uninstall");
                ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector-core/starsector.bat")), coreBat), "R05(b) core wrapper changed after uninstall");
                System.out.println("PASS installer v0.9.5 R05(b): shared root vmparams with root/core consumers under pure ASCII root -> absolute forward-slash token " + tokenPath + " resolves to the payload from both root and starsector-core, wrappers untouched, uninstall byte-exact exit 0");
            } finally { deleteTree(asciiB); }
        }

        // ---- 22. R03(a): uninstall zero-residual scan must cover wrappers that also referenced an @argfile ----
        {
            Path r = root(base, "wrapper-ct-token", true);
            byte[] original = PLAIN_VMP;
            write(r, "vmparams", original);
            byte[] wrapper = bytes("@echo off\r\njava -javaagent:mods/starsector-combat-turbo/agent/combat-turbo-agent.jar @vmparams -cp x com.fs.starfarer.StarfarerLauncher\r\n");
            write(r, "starsector.bat", wrapper);
            var inst = InstallerCases.any(jar, r, "--install");
            String instAll = inst.out() + "\n" + utf8(inst);
            ok(inst.exit() == 0, "R03(a) install exit=" + inst.exit() + "\n" + instAll);
            byte[] installedVm = Files.readAllBytes(r.resolve("vmparams"));
            ok(Arrays.equals(installedVm, insertBeforeCp(original, ROOT_FLAG, "\n")),
                "R03(a) root vmparams not patched with ROOT_FLAG from the root wrapper consumer\n---got---\n" + iso(installedVm));
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "R03(a) wrapper was modified during install");
            ok(InstallerCases.backups(r) == 1 && backupsNamed(r, "vmparams") == 1 && backupsNamed(r, "starsector.bat") == 0,
                "R03(a) install backups: total=" + InstallerCases.backups(r) + " vmparams=" + backupsNamed(r, "vmparams") + " wrapper=" + backupsNamed(r, "starsector.bat"));
            var un = uninstallExpect(jar, r, 2, "REMAINING_JAVAAGENT");
            String unAll = un.out() + "\n" + utf8(un);
            ok(Pattern.compile("REMAINING_JAVAAGENT[^\\r\\n]*starsector\\.bat").matcher(unAll).find(),
                "R03(a) REMAINING_JAVAAGENT does not name the wrapper starsector.bat\n" + unAll);
            ok(unAll.contains("combat-turbo-agent.jar"), "R03(a) REMAINING_JAVAAGENT does not name the CT token\n" + unAll);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), original), "R03(a) uninstall did not restore vmparams byte-exact");
            ok(Arrays.equals(Files.readAllBytes(r.resolve("starsector.bat")), wrapper), "R03(a) uninstall changed wrapper bytes");
            System.out.println("PASS installer v0.9.5 R03(a): wrapper with its own CT -javaagent plus @vmparams before the main class -> install edits only vmparams (ROOT_FLAG), wrapper untouched; uninstall restores vmparams byte-exact but exits 2 with REMAINING_JAVAAGENT naming starsector.bat/combat-turbo-agent.jar, wrapper 0 bytes changed");
        }

        // ---- 23. R03(b): ledger restore must still run when the recorded consumer wrapper has disappeared ----
        {
            Path r = root(base, "ledger-wrapper-gone", true);
            byte[] original = PLAIN_VMP;
            write(r, "vmparams", original);
            byte[] wrapper = bytes("@echo off\r\njava @vmparams\r\n");
            write(r, "starsector.bat", wrapper);
            var inst = InstallerCases.any(jar, r, "--install");
            ok(inst.exit() == 0, "R03(b) install exit=" + inst.exit() + "\n" + inst.out());
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), insertBeforeCp(original, ROOT_FLAG, "\n")), "R03(b) precondition: install did not patch root vmparams");
            ok(InstallerCases.backups(r) == 1, "R03(b) precondition: install backup count=" + InstallerCases.backups(r));
            Files.delete(r.resolve("starsector.bat"));
            var un = uninstallExpect(jar, r, 0);
            String all = un.out() + "\n" + utf8(un);
            ok(Arrays.equals(Files.readAllBytes(r.resolve("vmparams")), original), "R03(b) uninstall did not restore the ledger-managed argfile after the wrapper disappeared");
            ok(!Files.exists(r.resolve("starsector.bat")), "R03(b) uninstall recreated the deleted wrapper");
            ok(!all.contains("no recognizable launcher"), "R03(b) uninstall was short-circuited by 'no recognizable launcher'\n" + all);
            ok(!all.contains("Exception") && !all.contains("cannot restore") && !all.contains("checksum mismatch"), "R03(b) unexpected error in uninstall output\n" + all);
            ok(InstallerCases.backups(r) == 2, "R03(b) uninstall backups=" + InstallerCases.backups(r));
            System.out.println("PASS installer v0.9.5 R03(b): recorded consumer wrapper starsector.bat deleted after install -> uninstall still restores the ledger-managed root vmparams byte-exact, exit 0, no error/no 'no recognizable launcher', wrapper stays deleted, backups 1->2");
        }

        // ---- 24. R02(b): dual-entry manifests cannot prove Combat Turbo ownership ----
        for (String variant : List.of("main-install", "agent-main")) {
            Path r = root(base, "foreign-dual-" + variant, true);
            Files.createDirectories(r.resolve("starsector-core"));
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("Premain-Class", "com.thirdparty.Agent");
            if (variant.equals("main-install")) {
                attrs.put("Main-Class", "io.combatturbo.install.Install");
            } else {
                attrs.put("Agent-Class", "io.combatturbo.agent.AgentMain");
            }
            Path foreignJar = writeManifestJar(r, "mods/helper/combat-turbo-agent.jar", attrs, "helper.txt");
            byte[] foreignBytes = Files.readAllBytes(foreignJar);
            String foreignToken = "-javaagent:../mods/helper/combat-turbo-agent.jar=helper.properties";
            write(r, "starsector-core/fr.vmparams", insertBeforeCp(fr, foreignToken, "\n"));
            write(r, "starsector-core/fr.bat", frBat);
            Map<String, byte[]> before = snapshot(r);
            var inst = InstallerCases.any(jar, r, "--install");
            String instAll = inst.out() + "\n" + utf8(inst);
            ok(inst.exit() == 2, "dual-entry " + variant + " install exit=" + inst.exit() + "\n" + instAll);
            ok(inst.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "dual-entry " + variant + " install lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + inst.out());
            sameSnapshot(before, snapshot(r), "dual-entry " + variant + " install");
            ok(InstallerCases.backups(r) == 0, "dual-entry " + variant + " install created backups");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on install (" + variant + ")");
            var un = InstallerCases.any(jar, r, "--uninstall");
            String unAll = un.out() + "\n" + utf8(un);
            ok(un.exit() == 2, "dual-entry " + variant + " uninstall exit=" + un.exit() + "\n" + unAll);
            ok(un.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"), "dual-entry " + variant + " uninstall lacks SKIPPED_FOREIGN_SAME_NAME_AGENT\n" + un.out());
            sameSnapshot(before, snapshot(r), "dual-entry " + variant + " uninstall");
            ok(InstallerCases.backups(r) == 0, "dual-entry " + variant + " uninstall created backups");
            ok(Arrays.equals(Files.readAllBytes(foreignJar), foreignBytes), "foreign jar changed on uninstall (" + variant + ")");
            ok(iso(Files.readAllBytes(r.resolve("starsector-core/fr.vmparams"))).contains(foreignToken), "dual-entry " + variant + " foreign token was rewritten");
            System.out.println("PASS installer v0.9.5 R02(b) dual-entry manifest " + variant + ": Premain-Class com.thirdparty.Agent plus "
                + (variant.equals("main-install") ? "Main-Class io.combatturbo.install.Install" : "Agent-Class io.combatturbo.agent.AgentMain")
                + " -> SKIPPED_FOREIGN_SAME_NAME_AGENT on install and uninstall, exit 2, snapshot 0 bytes changed, 0 backups, token and launcher untouched");
        }
    }
}
