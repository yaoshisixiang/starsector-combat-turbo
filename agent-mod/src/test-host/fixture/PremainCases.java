package fixture;

import java.io.File;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.combatturbo.agent.CombatTurboPremain;
import io.combatturbo.shaded.org.objectweb.asm.ClassWriter;
import io.combatturbo.shaded.org.objectweb.asm.MethodVisitor;
import io.combatturbo.shaded.org.objectweb.asm.Opcodes;

/** v0.9.5 premain entry tests: duplicate load, StarCore-first/CT-first, SSOptimizer, startup summary and probe lines. */
public final class PremainCases {
    static final String DUP_LINE = "[combat-turbo] ERROR code=duplicate Combat Turbo agent is already loaded in this JVM";
    static final Pattern STARTUP = Pattern.compile("Startup summary: Combat Turbo 0\\.9\\.5 java=\\d+ vendor=.+? \\| co-loaded agents=\\[[^\\]]*\\] mods=(?:not-located|\\[[^\\]]*\\]) clues=\\[[^\\]]*\\]");
    static final Pattern PROBE = Pattern.compile("CflhNameVerifierProbe: strict=true java=\\d+ vendor=.+");
    static final Pattern COEXIST = Pattern.compile("co-loaded agents=\\[([^\\]]*)\\] mods=(?:not-located|\\[[^\\]]*\\]) clues=\\[([^\\]]*)\\]");

    record Proc(int exit, String out) {}
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    static String read(Path p) throws Exception {
        return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : "";
    }
    static Path javaExe() {
        Path p = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        return Files.isExecutable(p) ? p : Path.of(System.getProperty("java.home"), "bin", "java");
    }
    static Path writeCfg(Path dir, Path log) throws Exception {
        Files.createDirectories(dir);
        Path cfg = dir.resolve("combat_turbo.properties");
        String text = "enabled=true\nlog.level=INFO\nlog.path=" + log.toAbsolutePath().toString().replace('\\', '/') + "\ntelemetry.enabled=false\n";
        Files.writeString(cfg, text, StandardCharsets.UTF_8);
        return cfg;
    }

    /** Live JVM child: -cp host;agent fixture.PremainCases child-ok (with or without -javaagent). */
    static Proc run(Path java, Path workDir, Path hostDir, Path agent, List<String> jvm, String... mainArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(java.toString());
        cmd.addAll(jvm);
        cmd.add("-cp");
        cmd.add(hostDir + File.pathSeparator + agent);
        cmd.add("fixture.PremainCases");
        cmd.addAll(Arrays.asList(mainArgs));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        // Inherit the parent's working directory and pass only ASCII relative paths:
        // ProcessBuilder on this Windows JDK encodes argv in the ANSI code page.
        pb.environment().remove("JAVA_TOOL_OPTIONS");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), Charset.defaultCharset());
        int exit = p.waitFor();
        return new Proc(exit, out);
    }
    static String rel(Path p) {
        String s = Path.of("").toAbsolutePath().normalize().relativize(p.toAbsolutePath().normalize()).toString();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) throw new IllegalArgumentException("non-ASCII child argument: " + s);
        return s;
    }
    /** ASCII-only path of p relative to an explicit child working directory. */
    static String relFrom(Path cwd, Path p) {
        String s = cwd.toAbsolutePath().normalize().relativize(p.toAbsolutePath().normalize()).toString();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) throw new IllegalArgumentException("non-ASCII child argument: " + s);
        return s;
    }
    /** Live JVM child with an explicit working directory; host/agent/jvm args must already be ASCII-relative to cwd. */
    static Proc runIn(Path java, Path cwd, String relHost, String relAgent, List<String> jvm, String... mainArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(java.toString());
        cmd.addAll(jvm);
        cmd.add("-cp");
        cmd.add(relHost + File.pathSeparator + relAgent);
        cmd.add("fixture.PremainCases");
        cmd.addAll(Arrays.asList(mainArgs));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd.toFile());
        pb.environment().remove("JAVA_TOOL_OPTIONS");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), Charset.defaultCharset());
        int exit = p.waitFor();
        return new Proc(exit, out);
    }
    static List<String> listOf(String s) {
        List<String> out = new ArrayList<>();
        for (String part : s.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }
    static String startupLine(String text) {
        return text.lines().filter(l -> l.startsWith("Startup summary: Combat Turbo 0.9.5")).findFirst().orElse("");
    }

    static byte[] peerClassBytes() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "peer/PeerAgent", null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "premain",
            "(Ljava/lang/String;Ljava/lang/instrument/Instrumentation;)V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 2);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }
    /** No-op peer agent JAR; optionally carries io/combatturbo/agent/AgentMain.class like the real StarCore agent. */
    static Path mkPeerJar(Path dir, String fileName, Path agentJarForStarcore) throws Exception {
        Files.createDirectories(dir);
        Path jar = dir.resolve(fileName);
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().putValue("Premain-Class", "peer.PeerAgent");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), m)) {
            out.putNextEntry(new JarEntry("peer/PeerAgent.class"));
            out.write(peerClassBytes());
            out.closeEntry();
            if (agentJarForStarcore != null) {
                try (JarFile jf = new JarFile(agentJarForStarcore.toFile())) {
                    JarEntry e = jf.getJarEntry("io/combatturbo/agent/AgentMain.class");
                    ok(e != null, "agent jar has no io/combatturbo/agent/AgentMain.class: " + agentJarForStarcore);
                    byte[] b;
                    try (var in = jf.getInputStream(e)) { b = in.readAllBytes(); }
                    out.putNextEntry(new JarEntry("io/combatturbo/agent/AgentMain.class"));
                    out.write(b);
                    out.closeEntry();
                }
            }
        }
        return jar;
    }

    static final class Recorder implements InvocationHandler {
        final List<ClassFileTransformer> active = new CopyOnWriteArrayList<>();
        int adds, removes;
        Instrumentation proxy;

        Instrumentation proxy() {
            proxy = (Instrumentation) Proxy.newProxyInstance(PremainCases.class.getClassLoader(),
                new Class<?>[]{Instrumentation.class}, this);
            return proxy;
        }
        @Override public Object invoke(Object p, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "addTransformer":
                    synchronized (this) { adds++; active.add((ClassFileTransformer) a[0]); }
                    return null;
                case "removeTransformer":
                    synchronized (this) { removes++; active.remove((ClassFileTransformer) a[0]); }
                    return Boolean.TRUE;
                case "isRetransformClassesSupported":
                case "isRedefineClassesSupported":
                    return Boolean.TRUE;
                case "getAllLoadedClasses":
                case "getInitiatedClasses":
                    return new Class<?>[0];
                case "isModifiableClass":
                case "isModifiableModule":
                    return Boolean.FALSE;
                case "toString":
                    return "RecordingInstrumentation";
                case "hashCode":
                    return System.identityHashCode(p);
                case "equals":
                    return p == a[0];
                default:
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == int.class) return 0;
                    if (rt == long.class) return 0L;
                    if (rt == void.class) return null;
                    if (rt.isArray()) return Array.newInstance(rt.getComponentType(), 0);
                    return null;
            }
        }
    }

    /** In-process: two premain calls on the same JVM entry -> 0 new transformers on the second call, duplicate ERROR, no crash. */
    static void dupProxy(Path cfg) {
        Recorder r = new Recorder();
        Instrumentation inst = r.proxy();
        CombatTurboPremain.premain(cfg.toString(), inst);
        int adds1 = r.adds, active1 = r.active.size();
        CombatTurboPremain.premain(cfg.toString(), inst);
        int adds2 = r.adds, active2 = r.active.size();
        System.out.println("DUP_PROXY_OK addsFirst=" + adds1 + " activeFirst=" + active1 + " addsAfterSecond=" + (adds2 - adds1) + " activeAfterSecond=" + active2);
        ok(adds1 >= 1, "first premain registered no transformer (adds=" + adds1 + ")");
        ok(active1 == 1, "first premain left " + active1 + " active transformers, expected 1");
        ok(adds2 == adds1, "second premain added " + (adds2 - adds1) + " transformer(s)");
        ok(active2 == active1, "second premain changed active transformer count: " + active1 + " -> " + active2);
    }

    public static void main(String... args) throws Exception {
        if (args.length > 0 && "child-ok".equals(args[0])) { System.out.println("CHILD_OK"); return; }
        if (args.length > 0 && "dup-proxy".equals(args[0])) { dupProxy(Path.of(args[1])); return; }

        Path agent = Path.of(args[0]).toAbsolutePath().normalize();
        Path base = Files.createDirectories(Path.of(args[1]).resolve("premain"));
        Path host = Path.of(PremainCases.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String javaOverride = System.getenv("TURBO_TEST_JAVA");
        Path java = javaOverride == null || javaOverride.isBlank() ? javaExe() : Path.of(javaOverride);
        Path relAgent = Path.of(rel(agent));
        Path relHost = Path.of(rel(host));
        Path work = Files.createTempDirectory(base, "child-work-");

        // 1. Clean -javaagent run with -Xverify:all: startup summary block + CFLH probe line.
        {
            Path d = Files.createDirectories(base.resolve("clean"));
            Path log = d.resolve("combat-turbo.log");
            Path cfg = writeCfg(d, log);
            Proc p = run(java, work, relHost, relAgent, List.of("-Xverify:all", "-javaagent:" + relAgent + "=" + rel(cfg)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "clean child exit=" + p.exit + "\n" + p.out);
            ok(STARTUP.matcher(text).find(), "Startup summary line missing/malformed in log:\n" + all);
            ok(text.contains("Startup summary: Combat Turbo 0.9.5 java="), "startup summary lacks 0.9.5/version:\n" + all);
            ok(PROBE.matcher(text).find(), "CflhNameVerifierProbe strict=true line missing for -Xverify:all:\n" + all);
            ok(!all.contains("[combat-turbo] ERROR"), "clean run logged an ERROR:\n" + all);
            System.out.println("PASS premain: clean -javaagent -Xverify:all logs Startup summary (CT 0.9.5, java/vendor, co-loaded agents/mods/clues) and CflhNameVerifierProbe: strict=true line");
        }

        // 2. Same JAR passed twice as -javaagent in a real JVM.
        {
            Path d = Files.createDirectories(base.resolve("dup-arg"));
            Path log = d.resolve("combat-turbo.log");
            Path cfg = writeCfg(d, log);
            Proc p = run(java, work, relHost, relAgent, List.of("-javaagent:" + relAgent + "=" + rel(cfg), "-javaagent:" + relAgent + "=" + rel(cfg)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "duplicate-arg child exit=" + p.exit + "\n" + p.out);
            ok(all.contains(DUP_LINE), "duplicate ERROR line missing from stderr/log:\n" + all);
            ok(text.contains("ERROR code=duplicate"), "duplicate ERROR not written to combat-turbo.log:\n" + text);
            System.out.println("PASS premain: two -javaagent:<agent> loads -> stderr+log contain '" + DUP_LINE + "', JVM exits normally");
        }

        // 3. In-process duplicate premain with recording Instrumentation: second call adds 0 transformers.
        {
            Path d = Files.createDirectories(base.resolve("dup-proxy"));
            Path log = d.resolve("combat-turbo.log");
            Path cfg = writeCfg(d, log);
            Proc p = run(java, work, relHost, relAgent, List.of(), "dup-proxy", rel(cfg));
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("DUP_PROXY_OK"), "dup-proxy child exit=" + p.exit + "\n" + p.out);
            ok(p.out.contains("addsAfterSecond=0"), "second premain registered a transformer:\n" + p.out);
            ok(all.contains(DUP_LINE), "dup-proxy ERROR line missing:\n" + all);
            ok(text.contains("ERROR code=duplicate"), "dup-proxy ERROR not in log:\n" + text);
            System.out.println("PASS premain: same-JVM second premain via CombatTurboPremain.premain -> 0 new transformers registered, ERROR code=duplicate, JVM survives (" + p.out.lines().filter(l -> l.startsWith("DUP_PROXY_OK")).findFirst().orElse("?") + ")");
        }

        // 4. StarCore-first: no-op peer jar named galaxy-kernel-agent.jar (carrying io/combatturbo/agent/AgentMain.class) loaded before CT.
        Path fakeStarCore = mkPeerJar(base.resolve("starcore-first"), "galaxy-kernel-agent.jar", agent);
        {
            Path d = Files.createDirectories(base.resolve("starcore-first-run"));
            Path log = d.resolve("combat-turbo.log");
            Path cfg = writeCfg(d, log);
            Proc p = run(java, work, relHost, relAgent, List.of("-javaagent:" + rel(fakeStarCore), "-javaagent:" + relAgent + "=" + rel(cfg)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "StarCore-first child exit=" + p.exit + "\n" + p.out);
            ok(all.contains("[combat-turbo] ERROR code=CONFLICT_STARCORE_DETECTED"), "StarCore-first conflict not reported:\n" + all);
            ok(!text.contains("Startup summary:"), "StarCore-first must not reach startup summary:\n" + text);
            ok(!text.contains("CflhNameVerifierProbe:"), "StarCore-first must not run probe/register transforms:\n" + text);
            System.out.println("PASS premain: StarCore-first (fake galaxy-kernel-agent.jar containing io/combatturbo/agent/AgentMain.class, then CT) -> CONFLICT_STARCORE_DETECTED, no startup summary/probe/transformer");
        }

        // 5. CT-first: CT -javaagent before the galaxy-kernel agent jar on the command line.
        {
            Path d = Files.createDirectories(base.resolve("starcore-after"));
            Path log = d.resolve("combat-turbo.log");
            Path cfg = writeCfg(d, log);
            Proc p = run(java, work, relHost, relAgent, List.of("-javaagent:" + relAgent + "=" + rel(cfg), "-javaagent:" + rel(fakeStarCore)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "CT-first child exit=" + p.exit + "\n" + p.out);
            ok(all.contains("[combat-turbo] ERROR code=CONFLICT_STARCORE_DETECTED"), "CT-first StarCore conflict not reported:\n" + all);
            ok(!text.contains("Startup summary:"), "CT-first must not reach startup summary:\n" + text);
            ok(!text.contains("CflhNameVerifierProbe:"), "CT-first must not run probe/register transforms:\n" + text);
            System.out.println("PASS premain: CT-first followed by -javaagent:.../galaxy-kernel-agent.jar -> CONFLICT_STARCORE_DETECTED, no startup summary/probe/transformer");
        }

        // 6. SSOptimizer: peer agent jar under an ssoptimizer/ path; both load orders (CT-first and SSOptimizer-first).
        {
            Path fakeSso = mkPeerJar(base.resolve("ssoptimizer"), "agent.jar", null);
            for (boolean ssoFirst : new boolean[]{false, true}) {
                String order = ssoFirst ? "SSOptimizer-first" : "CT-first";
                Path d = Files.createDirectories(base.resolve(ssoFirst ? "ssoptimizer-first-run" : "ssoptimizer-ct-first-run"));
                Path log = d.resolve("combat-turbo.log");
                Path cfg = writeCfg(d, log);
                List<String> jvm = ssoFirst
                    ? List.of("-javaagent:" + rel(fakeSso), "-javaagent:" + relAgent + "=" + rel(cfg))
                    : List.of("-javaagent:" + relAgent + "=" + rel(cfg), "-javaagent:" + rel(fakeSso));
                Proc p = run(java, work, relHost, relAgent, jvm, "child-ok");
                String text = read(log), all = p.out + "\n" + text;
                ok(p.exit == 0 && p.out.contains("CHILD_OK"), "SSOptimizer " + order + " child exit=" + p.exit + "\n" + p.out);
                ok(all.contains("[combat-turbo] ERROR code=CONFLICT_SSOPTIMIZER_DETECTED"), "SSOptimizer " + order + " conflict not reported:\n" + all);
                ok(!text.contains("Startup summary:"), "SSOptimizer " + order + " conflict must not reach startup summary:\n" + text);
                ok(!text.contains("CflhNameVerifierProbe:"), "SSOptimizer " + order + " conflict must not run probe/register transforms:\n" + text);
            }
            System.out.println("PASS premain: ssoptimizer/agent.jar peer in both load orders (CT-first and SSOptimizer-first) -> CONFLICT_SSOPTIMIZER_DETECTED, no startup summary/probe/transformer");
        }

        // 7. Tightened detection: a user working directory whose name contains 'starcore' is not a StarCore agent.
        {
            Path cfgDir = Files.createDirectories(base.resolve("cwd-cfg"));
            Path log = cfgDir.resolve("combat-turbo.log");
            Path cfg = writeCfg(cfgDir, log);
            Path cwd = Files.createDirectories(base.resolve("starcore-work"));
            Proc p = runIn(java, cwd, relFrom(cwd, host), relFrom(cwd, agent),
                List.of("-Xverify:all", "-javaagent:" + relFrom(cwd, agent) + "=" + relFrom(cwd, cfg)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "starcore-cwd child exit=" + p.exit + "\n" + p.out);
            ok(!all.contains("CONFLICT_STARCORE_DETECTED"), "cwd named starcore-work falsely reported CONFLICT_STARCORE_DETECTED:\n" + all);
            ok(!all.contains("[combat-turbo] ERROR"), "starcore-cwd run logged an ERROR:\n" + all);
            ok(STARTUP.matcher(text).find(), "starcore-cwd Startup summary missing/malformed:\n" + all);
            ok(PROBE.matcher(text).find(), "starcore-cwd CflhNameVerifierProbe strict=true line missing:\n" + all);
            System.out.println("PASS premain: cwd named starcore-work (no StarCore agent) -> exit 0, Startup summary + probe present, no CONFLICT_STARCORE_DETECTED");
        }

        // 8. Tightened detection: benign -javaagent under a starcore-named directory with no StarCore identity is not a conflict.
        {
            Path benign = mkPeerJar(base.resolve("starcore-user"), "benign-agent.jar", null);
            Path cfgDir = Files.createDirectories(base.resolve("cwd2-cfg"));
            Path log = cfgDir.resolve("combat-turbo.log");
            Path cfg = writeCfg(cfgDir, log);
            Path cwd = Files.createDirectories(base.resolve("starcore-work-2"));
            Proc p = runIn(java, cwd, relFrom(cwd, host), relFrom(cwd, agent),
                List.of("-Xverify:all",
                    "-javaagent:" + relFrom(cwd, agent) + "=" + relFrom(cwd, cfg),
                    "-javaagent:" + relFrom(cwd, benign)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "benign starcore-user agent child exit=" + p.exit + "\n" + p.out);
            ok(!all.contains("CONFLICT_STARCORE_DETECTED"), "benign jar under starcore-user falsely reported CONFLICT_STARCORE_DETECTED:\n" + all);
            ok(!all.contains("[combat-turbo] ERROR"), "benign starcore-user run logged an ERROR:\n" + all);
            String startup = startupLine(text);
            ok(!startup.isEmpty(), "benign starcore-user Startup summary line missing:\n" + all);
            Matcher cm = COEXIST.matcher(startup);
            ok(cm.find(), "benign starcore-user Startup summary fields malformed: " + startup);
            ok(listOf(cm.group(1)).contains("benign-agent.jar"), "benign-agent.jar not listed as co-loaded: " + startup);
            ok(PROBE.matcher(text).find(), "benign starcore-user probe line missing:\n" + all);
            System.out.println("PASS premain: benign -javaagent under starcore-user/benign-agent.jar (no StarCore manifest/entries) -> exit 0, co-loaded agents include benign-agent.jar, no CONFLICT_STARCORE_DETECTED");
        }

        // 9. Co-existence clues keep command-line order and are not folded/sorted; multiple KNOWN_CLUES keys appear in clues
        //    (patchlib + mixinlib + fr.jar), asserted by clue key so the index>=0 order checks are unconditional.
        {
            Path orderDir = Files.createDirectories(base.resolve("coexist-order"));
            Path zeta = mkPeerJar(orderDir, "zeta-agent.jar", null);
            Path patchlib = mkPeerJar(orderDir, "patchlib-agent.jar", null);
            Path alpha = mkPeerJar(orderDir, "alpha-agent.jar", null);
            Path mixinlib = mkPeerJar(orderDir, "mixinlib-agent.jar", null);
            Path frPeer = mkPeerJar(orderDir, "fr.jar", null);
            Path cfgDir = Files.createDirectories(base.resolve("coexist-cfg"));
            Path log = cfgDir.resolve("combat-turbo.log");
            Path cfg = writeCfg(cfgDir, log);
            Path cwd = Files.createDirectories(base.resolve("coexist-cwd"));
            Proc p = runIn(java, cwd, relFrom(cwd, host), relFrom(cwd, agent),
                List.of("-Xverify:all",
                    "-javaagent:" + relFrom(cwd, agent) + "=" + relFrom(cwd, cfg),
                    "-javaagent:" + relFrom(cwd, zeta),
                    "-javaagent:" + relFrom(cwd, patchlib),
                    "-javaagent:" + relFrom(cwd, alpha),
                    "-javaagent:" + relFrom(cwd, mixinlib),
                    "-javaagent:" + relFrom(cwd, frPeer)), "child-ok");
            String text = read(log), all = p.out + "\n" + text;
            ok(p.exit == 0 && p.out.contains("CHILD_OK"), "coexist child exit=" + p.exit + "\n" + p.out);
            ok(!all.contains("[combat-turbo] ERROR"), "coexist run logged an ERROR:\n" + all);
            String startup = startupLine(text);
            Matcher cm = COEXIST.matcher(startup);
            ok(cm.find(), "coexist Startup summary fields missing/malformed: " + startup + "\n" + all);
            List<String> agents = listOf(cm.group(1));
            List<String> clues = listOf(cm.group(2));
            ok(agents.equals(List.of("zeta-agent.jar", "patchlib-agent.jar", "alpha-agent.jar", "mixinlib-agent.jar", "fr.jar")),
                "co-loaded agents not in declaration order excluding CT: " + agents + " | " + startup);
            // Clue keys are the recognition names from KNOWN_CLUES, not the JAR file names. Declaration order here is
            // patchlib-agent.jar -> mixinlib-agent.jar -> fr.jar, so clues must be [patchlib, mixinlib, fr.jar].
            ok(clues.equals(List.of("patchlib", "mixinlib", "fr.jar")),
                "clues are not exactly [patchlib, mixinlib, fr.jar] in declaration order: " + clues + " | " + startup);
            int pi = clues.indexOf("patchlib"), mi = clues.indexOf("mixinlib"), fi = clues.indexOf("fr.jar");
            ok(pi >= 0 && mi >= 0 && fi >= 0, "expected clue keys missing from clues: " + clues);
            ok(pi < mi, "clue order did not preserve patchlib before mixinlib (alphabetical would reverse them): " + clues);
            ok(mi < fi, "clue order did not preserve mixinlib before fr.jar: " + clues);
            Set<String> distinct = new LinkedHashSet<>(clues);
            ok(distinct.size() == clues.size(), "duplicate clues present: " + clues);
            System.out.println("PASS premain: co-loaded agents=[zeta-agent.jar, patchlib-agent.jar, alpha-agent.jar, mixinlib-agent.jar, fr.jar] in declaration order (CT excluded), clues=" + clues + " exact clue-key order patchlib -> mixinlib -> fr.jar (not sorted/folded)");
        }
    }
}
