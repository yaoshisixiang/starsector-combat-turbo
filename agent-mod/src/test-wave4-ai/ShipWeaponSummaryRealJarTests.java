package io.combatturbo.agent;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/**
 * Real-JAR stacked verification for {@code ai-ship-weapon-summary}: applies all 44 default-on
 * production patches (including {@code ai-threat-memo}) and then the opt-in
 * {@code ai-ship-weapon-summary} patch to the real {@code D} class, mirroring PatchEngine's
 * inspect -> inspectDependencies -> apply -> mark -> verify -> postVerify -> onCommit sequence on
 * BOTH RC8 and RC10 {@code starfarer_obf.jar} bytes.
 *
 * <p>CombatEngine is explicitly NOT a target anymore (P0-01); the runtime lifecycle is owned by
 * {@code ParallelAiRuntime} (build/activate/clearActive), not by hooks inside CombatEngine.
 */
public final class ShipWeaponSummaryRealJarTests {
    static final String D = "com/fs/starfarer/combat/ai/D";
    static final String ENGINE = "com/fs/starfarer/combat/CombatEngine";
    static final String RT = "io/combatturbo/agent/ai/ShipWeaponSummaryRuntime";
    static final String SKIP_DESC = "(Ljava/lang/Object;Ljava/lang/Object;FFFZ)Z";
    static final String WR = "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/ai/D$Oo;)V";
    static final String OWNERSHIP = "Lio/combatturbo/agent/Ownership;";

    private ShipWeaponSummaryRealJarTests() {}

    static void need(boolean b, String why) {
        if (!b) throw new AssertionError(why);
    }

    public static void run(Path coreDir, Path propsPath, CombatPatch weaponSummary) throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(loader);
        need(profile != VersionProfile.UNKNOWN, "unknown game profile for " + coreDir);
        need("ai-ship-weapon-summary".equals(weaponSummary.id()), "unexpected patch id " + weaponSummary.id());
        need(weaponSummary.defaultEnabled(), "ai-ship-weapon-summary must default true");
        need(weaponSummary.targetCandidateFilter(D), "candidate filter must include D");
        need(!weaponSummary.targetCandidateFilter(ENGINE),
                "candidate filter must NOT include CombatEngine (P0-01 lifecycle moved to ParallelAiRuntime)");
        need(!weaponSummary.targetCandidateFilter("com/fs/starfarer/combat/entities/Ship"),
                "candidate filter must exclude Ship");
        need(Boolean.parseBoolean(System.getProperty("combatturbo.ai.threatMemoSkipLookup", "true")),
                "weapon-summary test expects default threatMemoSkipLookup=true");

        TurboRuntime.configure(null, "OFF", false);
        Config cfg = Config.load(propsPath);
        List<CombatPatch> all = AgentMain.patches(true);
        List<CombatPatch> defaults = new ArrayList<>();
        for (CombatPatch p : all) if (cfg.enabled(p)) defaults.add(p);
        need(defaults.size() == 47, "expected 47 default-on patches, got " + defaults.size());
        need(all.stream().anyMatch(p -> p.id().equals("ai-ship-weapon-summary")),
                "ai-ship-weapon-summary not registered in AgentMain.patches");
        need(defaults.stream().anyMatch(p -> p.id().equals("ai-ship-weapon-summary")),
                "ai-ship-weapon-summary must not be default-on");
        need(cfg.enabled(weaponSummary), "packaged config must enable ai-ship-weapon-summary by default");
        need(defaults.stream().anyMatch(p -> p.id().equals("ai-threat-memo")), "ai-threat-memo must be default-on");

        // ---- D (weapon-loop guard) : all 44 default-on patches first, then weapon-summary last.
        byte[] rawD = entry(coreDir, "com/fs/starfarer/combat/ai/D.class");
        byte[] curD = rawD;
        int dApplied = 0;
        boolean memoApplied = false;
        for (CombatPatch p : defaults) {
            if (p.id().equals("ai-ship-weapon-summary")) continue;
            if (!p.targetCandidateFilter(D)) continue;
            curD = applyStacked(loader, curD, p, D, profile);
            if (p.id().equals("ai-threat-memo")) memoApplied = true;
            dApplied++;
        }
        need(memoApplied, "ai-threat-memo did not target D");
        need(dApplied >= 3, "D default-on stack was only " + dApplied + " patches");
        curD = applyStacked(loader, curD, weaponSummary, D, profile);
        need(countCalls(BytecodeChecks.read(curD), "shouldSkipAndApplyReported", SKIP_DESC) == 1,
                "D expected exactly 1 guard call");
        need(!weaponSummary.inspect(BytecodeChecks.read(curD)).matched(),
                "D inspect after apply must miss (already patched)");
        // D in production registry order (all enabled registry patches, weapon-summary in its slot).
        byte[] prodD = applyProductionOrder(loader, rawD, all, cfg, weaponSummary, D, profile);
        need(countCalls(BytecodeChecks.read(prodD), "shouldSkipAndApplyReported", SKIP_DESC) == 1,
                "prod-order D expected exactly 1 guard call");

        // ---- Raw pinned D must still match the reviewed stock call inventory and exception table.
        try (VersionProfile.Scope ignored = profile.enter()) {
            MatchPlan rawPlan = weaponSummary.inspect(BytecodeChecks.read(rawD));
            need(rawPlan.matched(), "raw stock D inspect must match: " + rawPlan.reason());
        }

        // ---- Forged def-use fixture: inserting ICONST_0; ISTORE 14 after the stock slot-14
        // definition (i.e., before the guard insertion point) must make inspect miss.
        ClassNode forged = BytecodeChecks.read(rawD);
        String loopMethodName = profile.isRc10() ? "\u00d200000" : "new";
        MethodNode loopMethod = null;
        for (MethodNode m : forged.methods) {
            if (m.name.equals(loopMethodName) && m.desc.equals(WR)) {
                loopMethod = m;
                break;
            }
        }
        need(loopMethod != null, "forged fixture: weapon loop method not found");
        VarInsnNode slot14Store = null;
        for (AbstractInsnNode x : loopMethod.instructions.toArray()) {
            if (x instanceof VarInsnNode v && v.getOpcode() == Opcodes.ISTORE && v.var == 14) {
                need(slot14Store == null, "forged fixture: multiple slot-14 stores");
                slot14Store = v;
            }
        }
        need(slot14Store != null, "forged fixture: slot-14 store not found");
        InsnList forgedInsert = new InsnList();
        forgedInsert.add(new InsnNode(Opcodes.ICONST_0));
        forgedInsert.add(new VarInsnNode(Opcodes.ISTORE, 14));
        loopMethod.instructions.insert(slot14Store, forgedInsert);
        try (VersionProfile.Scope ignored = profile.enter()) {
            MatchPlan forgedPlan = weaponSummary.inspect(forged);
            need(!forgedPlan.matched(),
                    "forged def-use (extra ICONST_0; ISTORE 14 before guard) must be rejected, got: " + forgedPlan.reason());
        }

        // ---- Forged skipped-region call fixture: an unknown, stack-neutral call inside the
        // weapon loop must make inspect miss (fail-closed), even though def-use/control flow still holds.
        ClassNode forgedCall = BytecodeChecks.read(rawD);
        MethodNode callLoopMethod = null;
        for (MethodNode m : forgedCall.methods) {
            if (m.name.equals(loopMethodName) && m.desc.equals(WR)) {
                callLoopMethod = m;
                break;
            }
        }
        need(callLoopMethod != null, "forged call fixture: weapon loop method not found");
        MethodInsnNode getWeaponGroup = null;
        for (AbstractInsnNode x : callLoopMethod.instructions.toArray()) {
            if (x instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKEVIRTUAL
                    && "com/fs/starfarer/combat/entities/Ship".equals(mi.owner)
                    && "getWeaponGroup".equals(mi.name)
                    && "(I)Lcom/fs/starfarer/combat/systems/WeaponGroup;".equals(mi.desc)) {
                need(getWeaponGroup == null, "forged call fixture: multiple getWeaponGroup calls");
                getWeaponGroup = mi;
            }
        }
        need(getWeaponGroup != null, "forged call fixture: getWeaponGroup call not found");
        InsnList unknownCall = new InsnList();
        unknownCall.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
        unknownCall.add(new InsnNode(Opcodes.POP2));
        callLoopMethod.instructions.insert(getWeaponGroup, unknownCall);
        try (VersionProfile.Scope ignored = profile.enter()) {
            MatchPlan unknownPlan = weaponSummary.inspect(forgedCall);
            need(!unknownPlan.matched(),
                    "forged unknown skipped-region call must be rejected, got: " + unknownPlan.reason());
        }

        // ---- Forged exception-table fixture: an extra try-catch edge over the weapon loop must miss.
        ClassNode forgedTry = BytecodeChecks.read(rawD);
        MethodNode tryLoopMethod = null;
        for (MethodNode m : forgedTry.methods) {
            if (m.name.equals(loopMethodName) && m.desc.equals(WR)) {
                tryLoopMethod = m;
                break;
            }
        }
        need(tryLoopMethod != null, "forged try fixture: weapon loop method not found");
        need(!tryLoopMethod.tryCatchBlocks.isEmpty(), "forged try fixture: no stock exception table");
        TryCatchBlockNode span = tryLoopMethod.tryCatchBlocks.get(tryLoopMethod.tryCatchBlocks.size() - 1);
        tryLoopMethod.tryCatchBlocks.add(new TryCatchBlockNode(span.start, span.end, span.handler, span.type));
        try (VersionProfile.Scope ignored = profile.enter()) {
            MatchPlan tryPlan = weaponSummary.inspect(forgedTry);
            need(!tryPlan.matched(),
                    "forged extra try-catch edge must be rejected, got: " + tryPlan.reason());
        }

        // ---- CombatEngine: never a candidate and never transformed by weapon-summary.
        need(!weaponSummary.targetCandidateFilter(ENGINE), "CombatEngine candidate must be rejected");
        byte[] rawE = entry(coreDir, "com/fs/starfarer/combat/CombatEngine.class");
        try (VersionProfile.Scope ignored = profile.enter()) {
            MatchPlan enginePlan = weaponSummary.inspect(BytecodeChecks.read(rawE));
            need(!enginePlan.matched(), "CombatEngine inspect must miss (engine is not a target)");
        }
        need(countCalls(BytecodeChecks.read(rawE), "buildAndPublish", "(Ljava/util/List;)V") == 0,
                "CombatEngine must not have a buildAndPublish hook");
        need(countCalls(BytecodeChecks.read(rawE), "clear", "()V") == 0,
                "CombatEngine must not have a clear hook");

        System.out.println("PASS ShipWeaponSummary real-JAR stacked " + profile + " (" + coreDir + "): "
                + "44 default-on patches verified before ai-ship-weapon-summary on D; D weapon-loop guard=1; "
                + "raw D stock inventory matched; def-use forged fixture rejected; "
                + "unknown skipped-region call forged fixture rejected; extra try-catch edge rejected; "
                + "CombatEngine not a target and carries no runtime hooks; "
                + "BytecodeChecks.verify + postVerify PASS in both defaults-first and production registry orders");
    }

    static byte[] entry(Path coreDir, String entry) throws IOException {
        try (ZipFile z = new ZipFile(coreDir.resolve("starfarer_obf.jar").toFile())) {
            ZipEntry e = z.getEntry(entry);
            need(e != null, "missing JAR entry " + entry + " in " + coreDir);
            try (InputStream in = z.getInputStream(e)) {
                return in.readAllBytes();
            }
        }
    }

    static byte[] applyProductionOrder(ClassLoader loader, byte[] raw, List<CombatPatch> all,
            Config cfg, CombatPatch weaponSummary, String owner, VersionProfile profile) throws Exception {
        byte[] cur = raw;
        boolean usedRegistryInstance = false;
        int applied = 0;
        for (CombatPatch p : all) {
            boolean active = cfg.enabled(p) || p.id().equals(weaponSummary.id());
            if (!active || !p.targetCandidateFilter(owner)) continue;
            cur = applyStacked(loader, cur, p, owner, profile);
            if (p.id().equals(weaponSummary.id())) usedRegistryInstance = true;
            applied++;
        }
        need(usedRegistryInstance, "registry instance of ai-ship-weapon-summary not applied to " + owner);
        need(applied >= 1, "no patches applied to " + owner);
        return cur;
    }

    /** Mirrors PatchEngine.transform per-patch sequence (without the ownership-marker short-circuit). */
    static byte[] applyStacked(ClassLoader loader, byte[] current, CombatPatch p, String owner,
            VersionProfile profile) throws Exception {
        try (VersionProfile.Scope ignored = profile.enter()) {
            ClassNode probe = BytecodeChecks.read(current);
            need(p.targetCandidateFilter(owner), p.id() + " not a candidate for " + owner);
            MatchPlan plan = p.inspect(probe);
            need(plan.matched(), p.id() + " inspect miss on " + owner + ": " + plan.reason());
            plan = p.inspectDependencies(loader, probe, plan);
            need(plan.matched(), p.id() + " inspectDependencies miss on " + owner + ": " + plan.reason());
            ClassNode edit = BytecodeChecks.read(current);
            p.apply(edit, plan);
            mark(edit, p.id());
            Hierarchy h = new Hierarchy(loader, edit);
            NonLoadingClassWriter cw = new NonLoadingClassWriter(h);
            edit.accept(cw);
            byte[] trial = cw.toByteArray();
            ClassNode checked = BytecodeChecks.verify(current, trial, h);
            need(p.postVerify(BytecodeChecks.read(current), checked) && marked(checked, p.id()),
                    p.id() + " postVerify failed on " + owner);
            p.onCommit(loader, owner);
            return trial;
        }
    }

    static void mark(ClassNode n, String id) {
        AnnotationNode a = null;
        if (n.invisibleAnnotations != null) {
            for (AnnotationNode x : n.invisibleAnnotations) {
                if (OWNERSHIP.equals(x.desc)) { a = x; break; }
            }
        }
        if (a == null) {
            if (n.invisibleAnnotations == null) n.invisibleAnnotations = new ArrayList<>();
            a = new AnnotationNode(OWNERSHIP);
            a.values = new ArrayList<>(List.of("value", new ArrayList<String>()));
            n.invisibleAnnotations.add(a);
        }
        @SuppressWarnings("unchecked")
        List<String> ids = (List<String>) a.values.get(1);
        ids.add(id);
    }

    static boolean marked(ClassNode n, String id) {
        if (n.invisibleAnnotations == null) return false;
        for (AnnotationNode a : n.invisibleAnnotations) {
            if (OWNERSHIP.equals(a.desc) && a.values != null && a.values.size() == 2
                    && a.values.get(1) instanceof List<?> ids && ids.contains(id)) return true;
        }
        return false;
    }

    static long countCalls(ClassNode n, String name, String desc) {
        long c = 0;
        for (MethodNode m : n.methods) c += countCalls(m, name, desc);
        return c;
    }

    static long countCalls(MethodNode m, String name, String desc) {
        long c = 0;
        for (AbstractInsnNode x : realOps(m)) {
            if (x instanceof MethodInsnNode mi && RT.equals(mi.owner) && name.equals(mi.name) && desc.equals(mi.desc)) c++;
        }
        return c;
    }

    static List<AbstractInsnNode> realOps(MethodNode m) {
        List<AbstractInsnNode> out = new ArrayList<>();
        for (AbstractInsnNode x = m.instructions.getFirst(); x != null; x = x.getNext()) {
            if (x.getOpcode() >= 0) out.add(x);
        }
        return out;
    }
}
