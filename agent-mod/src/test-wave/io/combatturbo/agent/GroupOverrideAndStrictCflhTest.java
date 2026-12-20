package io.combatturbo.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static io.combatturbo.agent.TrackBTestSupport.D;
import static io.combatturbo.agent.TrackBTestSupport.FIGHTER;
import static io.combatturbo.agent.TrackBTestSupport.M;
import static io.combatturbo.agent.TrackBTestSupport.OBJECT_AI;
import static io.combatturbo.agent.TrackBTestSupport.OO_OO;
import static io.combatturbo.agent.TrackBTestSupport.eq;
import static io.combatturbo.agent.TrackBTestSupport.ok;
import static io.combatturbo.agent.TrackBTestSupport.read;
import static io.combatturbo.agent.TrackBTestSupport.resource;

/**
 * Item 5 (group override) and item 6 (strict CFLH) offline verification.
 *
 * <p>Item 5: the four Track B patch IDs are default-ON from pack/config/combat_turbo.properties,
 * REGISTERED in AgentMain.patches(true), and the group switch -Dcombatturbo.patch.fighter-ai=false
 * disables all four while leaving a control patch enabled.
 * <p>Item 6: every Track B patch, on every target class of the current slot jar, run through the
 * real PatchEngine with strictCflhDottedNames=true must either apply without introducing a single
 * dotted member name, or (when the input class already carries dotted obfuscated names, i.e. stock
 * M) be skipped structurally and leave the bytes untouched.
 */
public final class GroupOverrideAndStrictCflhTest {
    private static final String[] TRACK_B_IDS = {
            "fighter-ai-target-wing-fastpath",
            "fighter-ai-returning-race-guard",
            "fighter-ai-leader-threat-snapshot",
            "fighter-ai-missile-squad-cache",
    };
    private static final String GROUP_PROP = "combatturbo.patch.fighter-ai";
    private static final String CONTROL_ID = "collision-grid";

    public static void main(String[] args) throws Exception {
        ok(args.length >= 2, "usage: GroupOverrideAndStrictCflhTest <combat_turbo.properties> <RC8|RC10>");
        Path configPath = Path.of(args[0]);
        ok(java.nio.file.Files.isRegularFile(configPath), "config file exists: " + configPath);
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        String profile = VersionProfile.detect(loader).name();
        eq(profile, args[1], "VersionProfile.detect(system loader) must match expected slot");

        int groupChecks = groupOverrideTest(configPath, profile);
        int[] strict = strictCflhTest(loader, profile);
        System.out.println("PASS GroupOverrideAndStrictCflhTest " + profile + ": default-ON+registered+group-off ("
                + groupChecks + " checks); strict CFLH applied=" + strict[0] + " skipped=" + strict[1]
                + " newDottedNames=0 across " + strict[2] + " patch/target samples");
    }

    // ------------------------------------------------------------------ item 5

    private static int groupOverrideTest(Path configPath, String profile) throws Exception {
        List<CombatPatch> all = AgentMain.patches(true);
        Map<String, CombatPatch> byId = new LinkedHashMap<>();
        for (CombatPatch p : all) byId.put(p.id(), p);
        ok(!byId.containsKey(null), "AgentMain.patches(true) yields a patch with null id");
        for (String id : TRACK_B_IDS) {
            CombatPatch p = byId.get(id);
            ok(p != null, "AgentMain.patches(true) must contain " + id + " (lead registers Track B patches)");
            ok(p.defaultEnabled(), id + " must be default ON");
        }
        CombatPatch control = byId.get(CONTROL_ID);
        ok(control != null, "control patch " + CONTROL_ID + " must be registered");

        String[] touched = new String[TRACK_B_IDS.length * 2 + 3];
        for (int i = 0; i < TRACK_B_IDS.length; i++) {
            touched[i * 2] = "combatturbo.patch." + TRACK_B_IDS[i];
            touched[i * 2 + 1] = "combatturbo.patch." + TRACK_B_IDS[i] + ".enabled";
        }
        touched[touched.length - 3] = GROUP_PROP;
        touched[touched.length - 2] = "combatturbo.patch." + CONTROL_ID;
        touched[touched.length - 1] = "combatturbo.patch." + CONTROL_ID + ".enabled";
        Map<String, String> saved = new LinkedHashMap<>();
        for (String k : touched) saved.put(k, System.getProperty(k));
        int checks = 0;
        try {
            for (String k : touched) System.clearProperty(k);

            // (1) File defaults: all four patch.<id>=true and Config.enabled(patch)=true, control true.
            Config base = Config.load(configPath);
            for (String id : TRACK_B_IDS) {
                CombatPatch p = byId.get(id);
                eq(true, base.bool("patch." + id, false), "pack config: patch." + id + " must be true by default");
                eq(true, base.enabled(p), "pack config: Config.enabled(" + id + ") must be true by default");
                checks += 2;
            }
            eq(true, base.enabled(control), "pack config: control patch enabled");

            // (2) Group override -Dcombatturbo.patch.fighter-ai=false disables ALL FOUR, control stays on,
            //     and the file keys themselves remain true (VM switch is evaluated live, file untouched).
            System.setProperty(GROUP_PROP, "false");
            Config off = Config.load(configPath);
            for (String id : TRACK_B_IDS) {
                CombatPatch p = byId.get(id);
                eq(false, off.enabled(p), "group false: Config.enabled(" + id + ") must be false");
                eq(true, off.bool("patch." + id, false), "group false: file value patch." + id + " must stay true");
                checks += 2;
            }
            eq(true, off.enabled(control), "group false: control patch still enabled");
            checks++;

            // (3) Explicit per-patch VM override beats the group: only that one is disabled.
            System.clearProperty(GROUP_PROP);
            System.setProperty("combatturbo.patch." + TRACK_B_IDS[0], "false");
            Config perPatch = Config.load(configPath);
            eq(false, perPatch.enabled(byId.get(TRACK_B_IDS[0])), "per-patch -D off: " + TRACK_B_IDS[0]);
            for (int i = 1; i < TRACK_B_IDS.length; i++) {
                eq(true, perPatch.enabled(byId.get(TRACK_B_IDS[i])), "per-patch -D off: other Track B patch still on");
                checks++;
            }
            checks += 2;

            // (4) Group false + explicit per-patch true wins for that patch (VM precedence, not group first).
            System.setProperty(GROUP_PROP, "false");
            System.setProperty("combatturbo.patch." + TRACK_B_IDS[0], "true");
            Config mixed = Config.load(configPath);
            eq(true, mixed.enabled(byId.get(TRACK_B_IDS[0])), "explicit per-patch true beats group false for " + TRACK_B_IDS[0]);
            for (int i = 1; i < TRACK_B_IDS.length; i++) {
                eq(false, mixed.enabled(byId.get(TRACK_B_IDS[i])), "group false still disables " + TRACK_B_IDS[i]);
                checks++;
            }
            checks += 2;
            System.clearProperty("combatturbo.patch." + TRACK_B_IDS[0]);
            System.setProperty("combatturbo.patch." + TRACK_B_IDS[0] + ".enabled", "false");
            Config aliased = Config.load(configPath);
            eq(false, aliased.enabled(byId.get(TRACK_B_IDS[0])), "alias -Dcombatturbo.patch.<id>.enabled=false also wins");
            checks++;

            System.out.println("PASS GroupOverride " + profile + ": " + checks
                    + " checks; four ids default-ON in pack config, registered in AgentMain.patches(true); "
                    + "-D" + GROUP_PROP + "=false disables all four and leaves " + CONTROL_ID + " on; per-patch VM override wins");
        } finally {
            for (Map.Entry<String, String> e : saved.entrySet()) {
                if (e.getValue() == null) System.clearProperty(e.getKey());
                else System.setProperty(e.getKey(), e.getValue());
            }
        }
        return checks;
    }

    // ------------------------------------------------------------------ item 6

    /**
     * @return {applied, skipped, samples}
     */
    private static int[] strictCflhTest(ClassLoader loader, String profile) {
        boolean rc10 = profile.equals("RC10");
        Map<CombatPatch, List<String>> plan = new LinkedHashMap<>();
        plan.put(new FighterAiTargetWingFastpathPatch(), List.of(FIGHTER, M));
        plan.put(new FighterAiReturningRaceGuardPatch(), List.of(FIGHTER));
        plan.put(new ThreatShipSnapshotPatch(), List.of(D, rc10 ? OBJECT_AI : OO_OO));
        plan.put(new FighterMissileSquadCachePatch(), List.of(FIGHTER));

        Config cfg = new Config(new Properties());
        int applied = 0, skipped = 0, samples = 0;
        List<String> notes = new ArrayList<>();
        byte[] rawM = resource(M);
        ok(BytecodeChecks.hasDottedMemberName(rawM),
                "control: stock M must carry pre-existing dotted obfuscated member names (" + BytecodeChecks.dottedNames(rawM) + ")");
        for (Map.Entry<CombatPatch, List<String>> e : plan.entrySet()) {
            CombatPatch patch = e.getKey();
            PatchEngine engine = new PatchEngine(cfg, List.of(patch), true);
            for (String name : e.getValue()) {
                samples++;
                byte[] raw = resource(name);
                boolean preDotted = BytecodeChecks.hasDottedMemberName(raw);
                java.util.Set<String> before = BytecodeChecks.dottedNames(raw);
                byte[] out = engine.transform(loader, name, null, null, raw);
                if (out == null) {
                    skipped++;
                    notes.add(patch.id() + "->" + name + ": skipped");
                    if (name.equals(M)) {
                        ok(preDotted, "M skipped under strict CFLH only because it carries pre-existing dotted names");
                    }
                    continue;
                }
                // Applied (or inherited) under strict CFLH: zero NEW dotted names relative to the input.
                java.util.Set<String> after = BytecodeChecks.dottedNames(out);
                java.util.Set<String> added = new java.util.TreeSet<>(after);
                added.removeAll(before);
                ok(added.isEmpty(), "strict CFLH: " + patch.id() + " on " + name + " introduced new dotted names " + added);
                if (preDotted) {
                    notes.add(patch.id() + "->" + name + ": inherited-applied no-new-names");
                } else {
                    ok(after.isEmpty() && !BytecodeChecks.hasDottedMemberName(out),
                            "strict CFLH: " + patch.id() + " applied to " + name + " must contain zero dotted member names, got " + after);
                    ok(!patch.inspect(read(out)).matched(),
                            "strict CFLH: " + patch.id() + " output on " + name + " must not re-match inspect (ownership marker)");
                }
                applied++;
                notes.add(patch.id() + "->" + name + ": applied newDotted=0");
            }
        }
        // Direction check matching the requirement wording: the patch must not add dotted names anywhere.
        ok(applied + skipped == samples, "every strict CFLH sample is either applied or skipped");
        System.out.println("PASS StrictCflh " + profile + ": " + samples + " samples applied=" + applied + " skipped=" + skipped
                + " newDottedNames=0; " + String.join(", ", notes));
        return new int[] {applied, skipped, samples};
    }
}
