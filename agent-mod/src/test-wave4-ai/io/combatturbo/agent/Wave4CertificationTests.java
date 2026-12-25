package io.combatturbo.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import io.combatturbo.agent.ai.CombatWorkerPool;
import io.combatturbo.agent.ai.ParallelAiRuntime;
import io.combatturbo.agent.ai.Wave4Ai;

/** v0.9.5 Wave 4 dual-lane certification line + fail-closed worker admission. Runs in its own JVM on JDK21 and Zulu17. */
public final class Wave4CertificationTests {
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    static Set<String> workerThreads() {
        Set<String> names = new TreeSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.isAlive() && t.getName().startsWith("combat-turbo-ai-")) names.add(t.getName());
        }
        return names;
    }
    static long schedulerLines(String text) {
        return text.lines().filter(l -> l.contains("[combat-turbo] Wave 4 Dual-Lane scheduler:")).count();
    }

    public static void main(String[] args) throws Throwable {
        Path log = Path.of(args[0]).toAbsolutePath();
        Files.deleteIfExists(log);
        TurboRuntime.configure(log, "INFO", false);
        Wave4Ai.resetForTests();
        System.setProperty("io.combatturbo.ai.requested", "true");
        ok(workerThreads().isEmpty(), "worker threads exist before certification test: " + workerThreads());

        // Uncertified engine (bootstrap-loaded java.lang.Object): requested=true but certified=false with reason, 0 workers.
        Object engine = new Object();
        ok(!Wave4Ai.certified(engine), "uncertified engine admitted");
        ok(!Wave4Ai.certified(engine), "uncertified engine admitted on repeat evaluation");
        String text = Files.readString(log, StandardCharsets.UTF_8);
        ok(schedulerLines(text) == 1, "dedup: expected 1 Wave 4 line after two identical evaluations, got " + schedulerLines(text) + "\n" + text);
        Pattern p = Pattern.compile("\\[combat-turbo\\] Wave 4 Dual-Lane scheduler: requested=true certified=false workers=\\d+ required_ok=0/17 reason=system_loader_unavailable");
        ok(p.matcher(text).find(), "Wave 4 certification line mismatch:\n" + text);

        // Fail-closed production path with requested=true: begin/queue/finish with an uncertified engine must not
        // create or use workers, and re-evaluating the same message must not add a line (dedup).
        ParallelAiRuntime.begin(engine, null, List.of(), null, null);
        ok(!ParallelAiRuntime.queue(new Object(), new Object(), 1f), "queue accepted without certification");
        ParallelAiRuntime.finish();
        ParallelAiRuntime.abort();
        ok(workerThreads().isEmpty(), "uncertified begin/queue/finish created workers: " + workerThreads());
        text = Files.readString(log, StandardCharsets.UTF_8);
        ok(schedulerLines(text) == 1, "begin() with uncertified engine re-logged the same requested=true admission line (" + schedulerLines(text) + ")\n" + text);

        // requested=false variation: distinct message -> second line, still certified=false + reason.
        System.clearProperty("io.combatturbo.ai.requested");
        ok(!Wave4Ai.certified(engine), "uncertified engine admitted with requested=false");
        text = Files.readString(log, StandardCharsets.UTF_8);
        ok(schedulerLines(text) == 2, "requested=false change should log a second line, got " + schedulerLines(text) + "\n" + text);
        ok(text.lines().anyMatch(l -> l.contains("requested=false certified=false") && l.contains(" reason=")), "requested=false line missing reason:\n" + text);
        ok(text.lines().filter(l -> l.contains("Wave 4 Dual-Lane scheduler:")).allMatch(l -> l.contains("certified=false") && l.contains(" reason=")),
            "every uncertified admission line must carry certified=false and reason=:\n" + text);

        // Direct Batch without production admission (or test admission): 12 fast items still run serially on the owner thread.
        try (var batch = new ParallelAiRuntime.Batch(4)) {
            Thread owner = Thread.currentThread();
            batch.begin();
            for (int i = 0; i < 12; i++) batch.add(ParallelAiRuntime.WAVE1, new Object(), 1f);
            Set<Thread> threads = ConcurrentHashMap.newKeySet();
            AtomicInteger calls = new AtomicInteger();
            boolean done = batch.finish((actor, dt) -> { calls.incrementAndGet(); threads.add(Thread.currentThread()); });
            ok(done, "serial fallback finish returned false");
            ok(calls.get() == 12, "serial fallback ran " + calls.get() + " of 12");
            ok(threads.size() == 1 && threads.contains(owner), "unadmitted batch did not run on owner thread: " + threads);
            batch.clear();
        }
        ok(workerThreads().isEmpty(), "unadmitted batch created worker threads: " + workerThreads());
        text = Files.readString(log, StandardCharsets.UTF_8);
        ok(!text.contains("certified=true"), "uncertified flow logged certified=true:\n" + text);
        System.out.println("PASS wave4 certification fail-closed: [combat-turbo] Wave 4 Dual-Lane scheduler: requested=true certified=false workers="
            + CombatWorkerPool.configuredWorkers() + " required_ok=0/17 reason=system_loader_unavailable (dedup ok); unadmitted begin/queue/finish + direct Batch(4) ran 12 items serially on owner, 0 combat-turbo-ai worker threads");
    }
}
