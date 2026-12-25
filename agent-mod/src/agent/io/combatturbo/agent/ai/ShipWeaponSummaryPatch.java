package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;

/**
 * Opt-in ASM patch ({@code patch.ai-ship-weapon-summary=true} / VM override
 * {@code -Dcombatturbo.patch.ai-ship-weapon-summary=true}, default {@code false})
 * that inserts a conservative per-enemy weapon-loop skip guard right before the
 * weapon-group loop ({@code for (int g = 0; g < 7; g++)}) in:
 * <ul>
 *   <li>RC8: {@code com/fs/starfarer/combat/ai/D.new(Ship,D$Oo)V} (loop head bci 813, exit bci 2436)</li>
 *   <li>RC10: {@code com/fs/starfarer/combat/ai/D.Ò00000(Ship,D$Oo)V} (loop head bci 878, exit bci 2617)</li>
 * </ul>
 *
 * <p>Lifecycle is owned by {@code ParallelAiRuntime}, not by CombatEngine. This patch never
 * transforms CombatEngine: freeze/prewarm work completes first; only then is the summary built
 * from the same immutable input and activated for proven windows. The summary is not a snapshot
 * taken before that freeze; outside such windows every query misses and the vanilla loop runs.
 *
 * <p>Trust boundary: the exact game classes (Ship, WeaponGroup, the version-specific weapon
 * interface, D$Oo, modifier interfaces and stock listener names) are loaded and validated in
 * {@code inspectDependencies}. Any resolution/layout failure returns {@link MatchPlan#miss(String)}
 * so the transform stage disables the patch; the hot path never throws.
 *
 * <p>Loop guard insertion is accepted only when the stock loop head/tail pattern AND the
 * provenance/def-use shape of locals 4/6/8/14 (closingSpeed, dist, rSum, front) match the
 * reviewed bytecode of the pinned RC8/RC10 jars: each local is defined exactly once before the
 * loop, by the stock computation, and no branch can bypass that definition to the loop head.
 * The whole interval skipped by the guard (loop head plus loop body) is also checked: every
 * invocation must belong to the reviewed stock call multiset, optionally plus the two list
 * accesses added by the reviewed {@code ai-threat-eval-fastloop} transform, and the method must
 * keep the reviewed four-entry exception-table shape with its single handler after the loop.
 *
 * <p>Does NOT hardcode any third-party mod class name or ship whitelist.
 */
final class ShipWeaponSummaryPatch implements CombatPatch, Opcodes {
    static final String D = "com/fs/starfarer/combat/ai/D";
    static final String O = D + "$Oo";
    static final String S = SharedStatePatches.SHIP;
    static final String WG = "com/fs/starfarer/combat/systems/WeaponGroup";
    static final String RT = "io/combatturbo/agent/ai/ShipWeaponSummaryRuntime";
    static final String SKIP_DESC = "(Ljava/lang/Object;Ljava/lang/Object;FFFZ)Z";
    static final String WR = "(L" + S + ";L" + O + ";)V";
    static final String RANGE_MOD_IFACE = "com/fs/starfarer/api/combat/listeners/WeaponRangeModifier";
    static final String BASE_RANGE_MOD_IFACE = "com/fs/starfarer/api/combat/listeners/WeaponBaseRangeModifier";
    static final String WEAPON_RC8 = "com/fs/starfarer/combat/systems/o00O";
    static final String WEAPON_RC10 = "com/fs/starfarer/combat/systems/Q";
    static final String CLOSING_OWNER_RC8 = "com/fs/starfarer/combat/ai/OO0O";
    static final String CLOSING_OWNER_RC10 = "com/fs/starfarer/combat/ai/N";
    static final String CLOSING_NAME = "\u00d200000";
    static final String LOCATION_OWNER = "com/fs/starfarer/prototype/Utils";
    static final String LOCATION_NAME_RC8 = "\u00d800000";
    static final String LOCATION_NAME_RC10 = "return";
    static final String VEC_DESC = "Lorg/lwjgl/util/vector/Vector2f;";
    static final String GET_LOCATION_DESC = "()" + VEC_DESC;
    static final String GET_RADIUS_DESC = "()F";
    static final String GET_SHIELD_DESC = "()Lcom/fs/starfarer/combat/systems/G;";
    /** Stock skipped-region call multiset of RC8 (count opcode owner|name|desc). */
    private static final String[] RC8_STOCK_CALL_SPEC = {
        "1 182 com/fs/starfarer/api/combat/DamageType|getArmorMult|()F",
        "1 182 com/fs/starfarer/api/combat/DamageType|getShieldMult|()F",
        "1 182 com/fs/starfarer/api/combat/ShipAPI$HullSize|ordinal|()I",
        "2 182 com/fs/starfarer/api/combat/StatBonus|computeEffective|(F)F",
        "2 182 com/fs/starfarer/api/combat/WeaponAPI$WeaponSize|ordinal|()I",
        "1 182 com/fs/starfarer/combat/E/F|getBaseDamage|()F",
        "1 182 com/fs/starfarer/combat/E/F|getDamage|()F",
        "2 182 com/fs/starfarer/combat/ai/M|getSourceShip|()Lcom/fs/starfarer/combat/entities/Ship;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getCollisionRadius|()F",
        "1 182 com/fs/starfarer/combat/entities/Ship|getHullSize|()Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getLocation|()Lorg/lwjgl/util/vector/Vector2f;",
        "1 182 com/fs/starfarer/combat/entities/Ship|getMaxTurnRate|()F",
        "2 182 com/fs/starfarer/combat/entities/Ship|getShield|()Lcom/fs/starfarer/combat/systems/G;",
        "2 182 com/fs/starfarer/combat/entities/Ship|getStats|()Lcom/fs/starfarer/combat/entities/ship/o0OO;",
        "1 182 com/fs/starfarer/combat/entities/Ship|getWeaponGroup|(I)Lcom/fs/starfarer/combat/systems/WeaponGroup;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getWing|()Lcom/fs/starfarer/combat/ai/M;",
        "4 182 com/fs/starfarer/combat/entities/Ship|isFighter|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isFrigate|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isPhased|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isPullBackFighters|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isUnphasing|()Z",
        "1 182 com/fs/starfarer/combat/entities/ship/trackers/oOOO|new|()F",
        "1 182 com/fs/starfarer/combat/systems/G|isFront|()Z",
        "1 182 com/fs/starfarer/combat/systems/WeaponGroup|getWeapons|()Ljava/util/List;",
        "1 182 com/fs/starfarer/loading/specs/BaseWeaponSpec|getAmmoPerSecond|()F",
        "4 182 com/fs/starfarer/loading/specs/Oo0O|getProjectileSpec|()Ljava/lang/Object;",
        "2 182 com/fs/starfarer/loading/specs/g|getEngineSpec|()Lcom/fs/starfarer/api/combat/ShipHullSpecAPI$EngineSpecAPI;",
        "1 182 com/fs/starfarer/loading/specs/nullsuper|computeMidArcAngle|(Lcom/fs/starfarer/api/combat/ShipAPI;)F",
        "2 182 com/fs/starfarer/loading/specs/nullsuper|getArc|()F",
        "1 182 com/fs/starfarer/loading/specs/nullsuper|isHardpoint|()Z",
        "2 182 com/fs/starfarer/loading/specs/o00o|getHullSpec|()Lcom/fs/starfarer/loading/specs/g;",
        "1 184 com/fs/starfarer/combat/ai/D|float|()[I",
        "3 184 com/fs/starfarer/prototype/Utils|o00000|(FFLorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;)Z",
        "1 184 com/fs/starfarer/settings/StarfarerSettings|\u00f5\u00d30000|()F",
        "1 184 java/lang/Math|abs|(F)F",
        "3 184 java/lang/Math|max|(FF)F",
        "1 184 java/lang/Math|toDegrees|(D)D",
        "2 185 com/fs/starfarer/api/combat/MutableShipStatsAPI|getMissileMaxSpeedBonus|()Lcom/fs/starfarer/api/combat/StatBonus;",
        "2 185 com/fs/starfarer/api/combat/ShipHullSpecAPI$EngineSpecAPI|getMaxSpeed|()F",
        "1 185 com/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI|getDamagePerShot|()F",
        "1 185 com/fs/starfarer/combat/systems/o00O|getAimTracker|()Lcom/fs/starfarer/combat/entities/ship/trackers/oOOO;",
        "1 185 com/fs/starfarer/combat/systems/o00O|getAmmo|()I",
        "1 185 com/fs/starfarer/combat/systems/o00O|getCooldownRemaining|()F",
        "2 185 com/fs/starfarer/combat/systems/o00O|getCurrAngle|()F",
        "2 185 com/fs/starfarer/combat/systems/o00O|getDamageType|()Lcom/fs/starfarer/api/combat/DamageType;",
        "2 185 com/fs/starfarer/combat/systems/o00O|getDamage|()Lcom/fs/starfarer/combat/E/F;",
        "1 185 com/fs/starfarer/combat/systems/o00O|getDerivedStats|()Lcom/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI;",
        "1 185 com/fs/starfarer/combat/systems/o00O|getMaxAmmo|()I",
        "1 185 com/fs/starfarer/combat/systems/o00O|getProjectileFadeRange|()F",
        "1 185 com/fs/starfarer/combat/systems/o00O|getProjectileSpeed|()F",
        "1 185 com/fs/starfarer/combat/systems/o00O|getRange|()F",
        "2 185 com/fs/starfarer/combat/systems/o00O|getSize|()Lcom/fs/starfarer/api/combat/WeaponAPI$WeaponSize;",
        "4 185 com/fs/starfarer/combat/systems/o00O|getSlot|()Lcom/fs/starfarer/loading/specs/nullsuper;",
        "7 185 com/fs/starfarer/combat/systems/o00O|getSpec|()Lcom/fs/starfarer/loading/specs/BaseWeaponSpec;",
        "6 185 com/fs/starfarer/combat/systems/o00O|getType|()Lcom/fs/starfarer/api/combat/WeaponAPI$WeaponType;",
        "18 185 com/fs/starfarer/combat/systems/o00O|hasAIHint|(Lcom/fs/starfarer/api/combat/WeaponAPI$AIHints;)Z",
        "5 185 com/fs/starfarer/combat/systems/o00O|isBeam|()Z",
        "1 185 com/fs/starfarer/combat/systems/o00O|isDisabled|()Z",
        "1 185 com/fs/starfarer/combat/systems/o00O|isFiring|()Z",
        "1 185 com/fs/starfarer/combat/systems/o00O|usesAmmo|()Z",
        "1 185 java/util/Iterator|hasNext|()Z",
        "1 185 java/util/Iterator|next|()Ljava/lang/Object;",
        "1 185 java/util/List|iterator|()Ljava/util/Iterator;",
    };

    /** Stock skipped-region call multiset of RC10 (count opcode owner|name|desc). */
    private static final String[] RC10_STOCK_CALL_SPEC = {
        "1 182 com/fs/starfarer/api/combat/DamageType|getArmorMult|()F",
        "1 182 com/fs/starfarer/api/combat/DamageType|getShieldMult|()F",
        "1 182 com/fs/starfarer/api/combat/ShipAPI$HullSize|ordinal|()I",
        "2 182 com/fs/starfarer/api/combat/StatBonus|computeEffective|(F)F",
        "2 182 com/fs/starfarer/api/combat/WeaponAPI$WeaponSize|ordinal|()I",
        "1 182 com/fs/starfarer/combat/E/F|getBaseDamage|()F",
        "1 182 com/fs/starfarer/combat/E/F|getDamage|()F",
        "2 182 com/fs/starfarer/combat/ai/M|getSourceShip|()Lcom/fs/starfarer/combat/entities/Ship;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getCollisionRadius|()F",
        "1 182 com/fs/starfarer/combat/entities/Ship|getHullSize|()Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getLocation|()Lorg/lwjgl/util/vector/Vector2f;",
        "1 182 com/fs/starfarer/combat/entities/Ship|getMaxTurnRate|()F",
        "2 182 com/fs/starfarer/combat/entities/Ship|getShield|()Lcom/fs/starfarer/combat/systems/G;",
        "2 182 com/fs/starfarer/combat/entities/Ship|getStats|()Lcom/fs/starfarer/combat/entities/ship/E;",
        "1 182 com/fs/starfarer/combat/entities/Ship|getWeaponGroup|(I)Lcom/fs/starfarer/combat/systems/WeaponGroup;",
        "3 182 com/fs/starfarer/combat/entities/Ship|getWing|()Lcom/fs/starfarer/combat/ai/M;",
        "4 182 com/fs/starfarer/combat/entities/Ship|isFighter|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isFrigate|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isPhased|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isPullBackFighters|()Z",
        "1 182 com/fs/starfarer/combat/entities/Ship|isUnphasing|()Z",
        "1 182 com/fs/starfarer/combat/entities/ship/trackers/A|new|()F",
        "1 182 com/fs/starfarer/combat/systems/G|isFront|()Z",
        "1 182 com/fs/starfarer/combat/systems/WeaponGroup|getWeapons|()Ljava/util/List;",
        "1 182 com/fs/starfarer/loading/specs/BaseWeaponSpec|getAmmoPerSecond|()F",
        "4 182 com/fs/starfarer/loading/specs/N|getProjectileSpec|()Ljava/lang/Object;",
        "2 182 com/fs/starfarer/loading/specs/O00o|getEngineSpec|()Lcom/fs/starfarer/api/combat/ShipHullSpecAPI$EngineSpecAPI;",
        "2 182 com/fs/starfarer/loading/specs/h|getHullSpec|()Lcom/fs/starfarer/loading/specs/O00o;",
        "1 182 com/fs/starfarer/loading/specs/voidsuper|computeMidArcAngle|(Lcom/fs/starfarer/api/combat/ShipAPI;)F",
        "2 182 com/fs/starfarer/loading/specs/voidsuper|getArc|()F",
        "1 182 com/fs/starfarer/loading/specs/voidsuper|isHardpoint|()Z",
        "1 184 com/fs/starfarer/combat/ai/D|\u00f800000|()[I",
        "3 184 com/fs/starfarer/prototype/Utils|o00000|(FFLorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;)Z",
        "1 184 com/fs/starfarer/settings/StarfarerSettings|\u00f6\u00d30000|()F",
        "1 184 java/lang/Math|abs|(F)F",
        "4 184 java/lang/Math|max|(FF)F",
        "1 184 java/lang/Math|min|(FF)F",
        "1 184 java/lang/Math|toDegrees|(D)D",
        "2 185 com/fs/starfarer/api/combat/MutableShipStatsAPI|getMissileMaxSpeedBonus|()Lcom/fs/starfarer/api/combat/StatBonus;",
        "2 185 com/fs/starfarer/api/combat/ShipHullSpecAPI$EngineSpecAPI|getMaxSpeed|()F",
        "1 185 com/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI|getBurstDamage|()F",
        "2 185 com/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI|getBurstFireDuration|()F",
        "1 185 com/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI|getDamagePerShot|()F",
        "1 185 com/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI|getEmpPerShot|()F",
        "1 185 com/fs/starfarer/combat/systems/Q|getAimTracker|()Lcom/fs/starfarer/combat/entities/ship/trackers/A;",
        "1 185 com/fs/starfarer/combat/systems/Q|getAmmo|()I",
        "1 185 com/fs/starfarer/combat/systems/Q|getCooldownRemaining|()F",
        "2 185 com/fs/starfarer/combat/systems/Q|getCurrAngle|()F",
        "3 185 com/fs/starfarer/combat/systems/Q|getDamageType|()Lcom/fs/starfarer/api/combat/DamageType;",
        "2 185 com/fs/starfarer/combat/systems/Q|getDamage|()Lcom/fs/starfarer/combat/E/F;",
        "6 185 com/fs/starfarer/combat/systems/Q|getDerivedStats|()Lcom/fs/starfarer/api/combat/WeaponAPI$DerivedWeaponStatsAPI;",
        "1 185 com/fs/starfarer/combat/systems/Q|getMaxAmmo|()I",
        "1 185 com/fs/starfarer/combat/systems/Q|getProjectileFadeRange|()F",
        "1 185 com/fs/starfarer/combat/systems/Q|getProjectileSpeed|()F",
        "1 185 com/fs/starfarer/combat/systems/Q|getRange|()F",
        "2 185 com/fs/starfarer/combat/systems/Q|getSize|()Lcom/fs/starfarer/api/combat/WeaponAPI$WeaponSize;",
        "4 185 com/fs/starfarer/combat/systems/Q|getSlot|()Lcom/fs/starfarer/loading/specs/voidsuper;",
        "7 185 com/fs/starfarer/combat/systems/Q|getSpec|()Lcom/fs/starfarer/loading/specs/BaseWeaponSpec;",
        "6 185 com/fs/starfarer/combat/systems/Q|getType|()Lcom/fs/starfarer/api/combat/WeaponAPI$WeaponType;",
        "18 185 com/fs/starfarer/combat/systems/Q|hasAIHint|(Lcom/fs/starfarer/api/combat/WeaponAPI$AIHints;)Z",
        "5 185 com/fs/starfarer/combat/systems/Q|isBeam|()Z",
        "1 185 com/fs/starfarer/combat/systems/Q|isDisabled|()Z",
        "1 185 com/fs/starfarer/combat/systems/Q|isFiring|()Z",
        "1 185 com/fs/starfarer/combat/systems/Q|usesAmmo|()Z",
        "1 185 java/util/Iterator|hasNext|()Z",
        "1 185 java/util/Iterator|next|()Ljava/lang/Object;",
        "1 185 java/util/List|iterator|()Ljava/util/Iterator;",
    };

    private static final String LIST_GET = "185 java/util/List|get|(I)Ljava/lang/Object;";
    private static final String LIST_SIZE = "185 java/util/List|size|()I";
    private static final Map<String, Integer> RC8_STOCK_CALLS = callCounts(RC8_STOCK_CALL_SPEC);
    private static final Map<String, Integer> RC10_STOCK_CALLS = callCounts(RC10_STOCK_CALL_SPEC);
    private static final Map<String, Integer> RC8_FAST_CALLS = withFastloopListAccess(RC8_STOCK_CALLS);
    private static final Map<String, Integer> RC10_FAST_CALLS = withFastloopListAccess(RC10_STOCK_CALLS);

    private static Map<String, Integer> callCounts(String[] spec) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String line : spec) {
            int sp = line.indexOf(' ');
            if (sp <= 0) throw new IllegalStateException("malformed call spec");
            String key = line.substring(sp + 1);
            int count = Integer.parseInt(line.substring(0, sp));
            if (out.put(key, count) != null) throw new IllegalStateException("duplicate call spec");
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Integer> withFastloopListAccess(Map<String, Integer> stock) {
        Map<String, Integer> out = new LinkedHashMap<>(stock);
        out.merge(LIST_GET, 1, Integer::sum);
        out.merge(LIST_SIZE, 1, Integer::sum);
        return Collections.unmodifiableMap(out);
    }

    static String comp(VersionProfile profile) {
        return profile.isRc10() ? "\u00d200000" : "new";
    }

    static String weaponClass(VersionProfile profile) {
        return profile.isRc10() ? WEAPON_RC10 : WEAPON_RC8;
    }

    /**
     * Located structural anchor for the weapon group loop inside D.comp.
     * Pattern-matched rather than hardcoded BCI so it remains valid after ThreatMemoPatch.
     */
    record LoopAnchor(
            AbstractInsnNode loopInitStart,   // ICONST_0 of `int var19 = 0;`
            LabelNode loopExitTarget) {}      // first instruction after `if (var19 < 7) goto loopBody`

    public String id() {
        return "ai-ship-weapon-summary";
    }

    public String description() {
        return "Conservative per-enemy weapon-loop skip guard using window-scoped ShipWeaponSummary snapshot";
    }

    public boolean defaultEnabled() {
        return true;
    }

    /** Only D is transformed; CombatEngine is never a target. */
    public boolean targetCandidateFilter(String name) {
        return D.equals(name);
    }

    public void onCommit(ClassLoader loader, String internalName) {
        if (D.equals(internalName)) {
            ShipWeaponSummaryRuntime.setEnabled(true);
        }
    }

    public MatchPlan inspectDependencies(ClassLoader loader, ClassNode n, MatchPlan plan) {
        if (loader != ClassLoader.getSystemClassLoader()) {
            return MatchPlan.miss(id() + ": foreign loader");
        }
        VersionProfile profile = VersionProfile.current();
        if (profile == VersionProfile.UNKNOWN || profile != VersionProfile.detect(loader)) {
            return MatchPlan.miss(id() + ": unknown or mismatched version profile");
        }
        try {
            Class<?> runtimeCls = Class.forName(RT.replace('/', '.'), false, loader);
            if (runtimeCls != ShipWeaponSummaryRuntime.class) {
                return MatchPlan.miss(id() + ": runtime class mismatch");
            }
            // Do not load Ship/WeaponGroup/Weapon/D$Oo here: strict offline verification
            // (-Xverify:all) rejects their pre-existing dotted obfuscated member names.
            // Register exact names and resolve them lazily on first real snapshot build.
            Class<?> rIface = loadExact(loader, RANGE_MOD_IFACE);
            Class<?> bIface = loadExact(loader, BASE_RANGE_MOD_IFACE);
            boolean ok = ShipWeaponSummaryRuntime.configureLazy(
                    loader, S, WG, weaponClass(profile), O,
                    DualLaneGate.STOCK_RANGE_LISTENERS, rIface, bIface);
            if (!ok) {
                return MatchPlan.miss(id() + ": exact dependencies or output layout unavailable");
            }
            return plan;
        } catch (ClassNotFoundException | LinkageError | RuntimeException ex) {
            return MatchPlan.miss(id() + ": dependency unavailable: " + ex);
        }
    }

    private static Class<?> loadExact(ClassLoader loader, String internalName) throws ClassNotFoundException {
        Class<?> c = Class.forName(internalName.replace('/', '.'), false, loader);
        if (c.getClassLoader() != loader) {
            throw new ClassNotFoundException("loader mismatch: " + internalName);
        }
        return c;
    }

    // ------------------------------------------------------------------ loop + def-use verification

    /**
     * Locates the exact stock weapon-group loop header and post-loop exit instruction, and verifies
     * that locals 4/6/8/14 are defined by the reviewed stock computations.
     */
    static LoopAnchor findWeaponLoop(MethodNode m) {
        return findWeaponLoop(m, VersionProfile.current());
    }

    static LoopAnchor findWeaponLoop(MethodNode m, VersionProfile profile) {
        if (profile == VersionProfile.UNKNOWN) throw new IllegalStateException("unknown profile");
        List<AbstractInsnNode> ops = ops(m);
        LoopAnchor found = null;
        int foundA0 = -1;
        int foundA3 = -1;
        AbstractInsnNode foundBack = null;
        for (int i = 0; i + 5 < ops.size(); i++) {
            AbstractInsnNode a0 = ops.get(i);
            AbstractInsnNode a1 = ops.get(i + 1);
            AbstractInsnNode a2 = ops.get(i + 2);
            AbstractInsnNode a3 = ops.get(i + 3);
            AbstractInsnNode a4 = ops.get(i + 4);
            AbstractInsnNode a5 = ops.get(i + 5);

            if (a0.getOpcode() != ICONST_0) continue;
            if (!(a1 instanceof VarInsnNode s19) || s19.getOpcode() != ISTORE || s19.var != 19) continue;
            if (!(a2 instanceof JumpInsnNode gotoCond) || gotoCond.getOpcode() != GOTO) continue;
            if (!(a3 instanceof VarInsnNode l1) || l1.getOpcode() != ALOAD || l1.var != 1) continue;
            if (!(a4 instanceof VarInsnNode l19) || l19.getOpcode() != ILOAD || l19.var != 19) continue;
            if (!call(a5, S, "getWeaponGroup", "(I)L" + WG + ";")) continue;

            // Verify loop condition at gotoCond.label: ILOAD 19; BIPUSH 7; IF_ICMPLT <loopBody>
            AbstractInsnNode cond = nextReal(gotoCond.label);
            if (!(cond instanceof VarInsnNode c0) || c0.getOpcode() != ILOAD || c0.var != 19) continue;
            AbstractInsnNode c1 = nextReal(c0.getNext());
            if (!(c1 instanceof IntInsnNode b7) || b7.getOpcode() != BIPUSH || b7.operand != 7) continue;
            AbstractInsnNode c2 = nextReal(b7.getNext());
            if (!(c2 instanceof JumpInsnNode back) || back.getOpcode() != IF_ICMPLT) continue;
            if (nextReal(back.label) != a3) continue;

            // Verify first instruction after the loop: FCONST_0; FSTORE 19 (shield dissipation block)
            AbstractInsnNode exitFirst = nextReal(c2.getNext());
            if (exitFirst == null || exitFirst.getOpcode() != FCONST_0) continue;
            AbstractInsnNode exitStore = nextReal(exitFirst.getNext());
            if (!(exitStore instanceof VarInsnNode es) || es.getOpcode() != FSTORE || es.var != 19) continue;

            if (found != null) {
                throw new IllegalStateException("ambiguous weapon group loop");
            }
            LabelNode exitLabel = existingLeadingLabel(exitFirst);
            if (exitLabel == null) {
                exitLabel = new LabelNode();
                m.instructions.insertBefore(exitFirst, exitLabel);
            }
            found = new LoopAnchor(a0, exitLabel);
            foundA0 = i;
            foundA3 = i + 3;
            foundBack = c2;
        }
        if (found == null) {
            throw new IllegalStateException("weapon group loop anchor not found");
        }
        verifyDefinitionsAndControlFlow(m, ops, profile, foundA0, foundA3, foundBack);
        IdentityHashMap<AbstractInsnNode, Integer> idx = indexMap(ops);
        verifySkippedRegion(m, ops, idx, profile, foundA0,
                targetIndex(found.loopExitTarget(), ops, idx));
        return found;
    }

    private static LabelNode existingLeadingLabel(AbstractInsnNode realNode) {
        for (AbstractInsnNode cur = realNode.getPrevious();
                cur != null && cur.getOpcode() < 0; cur = cur.getPrevious()) {
            if (cur instanceof LabelNode l) return l;
        }
        return null;
    }

    private static Set<LabelNode> leadingLabels(AbstractInsnNode realNode) {
        Set<LabelNode> out = new LinkedHashSet<>();
        for (AbstractInsnNode cur = realNode.getPrevious();
                cur != null && cur.getOpcode() < 0; cur = cur.getPrevious()) {
            if (cur instanceof LabelNode l) out.add(l);
        }
        return out;
    }

    private static IdentityHashMap<AbstractInsnNode, Integer> indexMap(List<AbstractInsnNode> ops) {
        IdentityHashMap<AbstractInsnNode, Integer> map = new IdentityHashMap<>();
        for (int i = 0; i < ops.size(); i++) map.put(ops.get(i), i);
        return map;
    }

    private static int targetIndex(LabelNode label, List<AbstractInsnNode> ops,
            IdentityHashMap<AbstractInsnNode, Integer> idx) {
        AbstractInsnNode cur = label;
        while (cur != null && cur.getOpcode() < 0) cur = cur.getNext();
        if (cur == null) return ops.size();
        Integer i = idx.get(cur);
        return i == null ? ops.size() : i;
    }

    private static void collectTargets(AbstractInsnNode n, List<LabelNode> out) {
        if (n instanceof JumpInsnNode j) {
            out.add(j.label);
        } else if (n instanceof TableSwitchInsnNode t) {
            out.add(t.dflt);
            out.addAll(t.labels);
        } else if (n instanceof LookupSwitchInsnNode l) {
            out.add(l.dflt);
            out.addAll(l.labels);
        }
    }

    private static void verifyDefinitionsAndControlFlow(
            MethodNode m, List<AbstractInsnNode> ops, VersionProfile profile, int loopInit, int loopBody,
            AbstractInsnNode back) {
        IdentityHashMap<AbstractInsnNode, Integer> idx = indexMap(ops);

        // Control flow before the loop head must not bypass the guard / definitions.
        for (int i = 0; i < ops.size(); i++) {
            List<LabelNode> targets = new ArrayList<>();
            collectTargets(ops.get(i), targets);
            for (LabelNode label : targets) {
                int t = targetIndex(label, ops, idx);
                if (t >= loopInit && t < loopBody) {
                    throw new IllegalStateException("branch targets loop init region");
                }
                if (i < loopInit && t >= loopInit) {
                    // The already-applied summary guard is the only legal branch from just before
                    // the loop init straight to the post-loop exit.
                    boolean summaryGuardExit = i == loopInit - 1 && t > loopBody
                            && loopInit >= 8 && guardShape(ops, loopInit - 8);
                    if (!summaryGuardExit) {
                        throw new IllegalStateException("branch bypasses weapon loop guard");
                    }
                }
                if (t == loopBody && ops.get(i) != back) {
                    // Only the original IF_ICMPLT right before the exit may enter the loop body.
                    throw new IllegalStateException("unexpected branch into weapon loop body");
                }
            }
        }

        int i5 = singleDefinition(ops, 5, loopInit);
        int i4 = singleDefinition(ops, 4, loopInit);
        int i6 = singleDefinition(ops, 6, loopInit);
        int i8 = singleDefinition(ops, 8, loopInit);
        int i14 = singleDefinition(ops, 14, loopInit);
        for (int slot : new int[] {4, 5, 6, 8, 14}) {
            int si = slot == 4 ? i4 : slot == 5 ? i5 : slot == 6 ? i6 : slot == 8 ? i8 : i14;
            for (int i = 0; i < si; i++) {
                List<LabelNode> targets = new ArrayList<>();
                collectTargets(ops.get(i), targets);
                for (LabelNode label : targets) {
                    int t = targetIndex(label, ops, idx);
                    if (t > si) {
                        throw new IllegalStateException("branch bypasses definition of local " + slot);
                    }
                }
            }
        }

        int selfLocal = detectSelfCache(ops, loopInit);
        verifySlot5(ops, i5, selfLocal);
        verifySlot4(ops, i4, profile, selfLocal);
        verifySlot6(ops, i6, profile);
        verifySlot8(ops, i8, selfLocal);
        verifySlot14(ops, i14, selfLocal);
    }

    /**
     * Verifies the entire interval skipped by the guard: the loop head plus loop body. Unknown
     * method calls, dynamic calls, call deletion/reordering, or exception-table changes fail closed.
     */
    private static void verifySkippedRegion(MethodNode m, List<AbstractInsnNode> ops,
            IdentityHashMap<AbstractInsnNode, Integer> idx, VersionProfile profile,
            int loopInit, int loopExit) {
        if (loopInit < 0 || loopExit <= loopInit || loopExit > ops.size()) {
            throw new IllegalStateException("invalid skipped weapon-loop interval");
        }
        Map<String, Integer> actual = new LinkedHashMap<>();
        for (int i = loopInit; i < loopExit; i++) {
            AbstractInsnNode x = ops.get(i);
            if (x instanceof MethodInsnNode mi) {
                String key = mi.getOpcode() + " " + mi.owner + "|" + mi.name + "|" + mi.desc;
                actual.merge(key, 1, Integer::sum);
            } else if (x instanceof InvokeDynamicInsnNode) {
                throw new IllegalStateException("dynamic call inside skipped weapon loop");
            }
        }
        Map<String, Integer> stock = profile.isRc10() ? RC10_STOCK_CALLS : RC8_STOCK_CALLS;
        Map<String, Integer> fast = profile.isRc10() ? RC10_FAST_CALLS : RC8_FAST_CALLS;
        if (!actual.equals(stock) && !actual.equals(fast)) {
            throw new IllegalStateException("unreviewed call inventory inside skipped weapon loop");
        }

        // Stock keeps four null-type handlers sharing one handler after the loop; exactly one
        // entry spans the skipped interval. Any added, removed, retargeted or retyped edge rejects.
        if (m.tryCatchBlocks.size() != 4) {
            throw new IllegalStateException("exception table shape changed");
        }
        int handlerIdx = -1;
        int overlapping = 0;
        for (TryCatchBlockNode t : m.tryCatchBlocks) {
            if (t.type != null) {
                throw new IllegalStateException("typed exception handler in weapon-loop method");
            }
            int s = targetIndex(t.start, ops, idx);
            int e = targetIndex(t.end, ops, idx);
            int h = targetIndex(t.handler, ops, idx);
            if (s < 0 || s >= e || e > ops.size() || h < 0 || h > ops.size()) {
                throw new IllegalStateException("malformed exception-table entry");
            }
            if (handlerIdx < 0) {
                handlerIdx = h;
            } else if (handlerIdx != h) {
                throw new IllegalStateException("multiple exception handlers");
            }
            if (s < loopExit && e > loopInit) {
                overlapping++;
                if (!(s < loopInit && e > loopExit && e == h)) {
                    throw new IllegalStateException("exception edge altered inside skipped weapon loop");
                }
            } else if (e > loopInit) {
                throw new IllegalStateException("exception edge moved outside skipped weapon loop");
            }
        }
        if (overlapping != 1 || handlerIdx <= loopExit) {
            throw new IllegalStateException("exception handler shape changed");
        }
    }

    /**
     * Production patches run before this one: {@code ai-threat-eval-fastloop} hoists every
     * {@code this.o00000} (owner ship) read except the prologue one into a new local. Accept only
     * the exact stock shape (no hoist) or the hoisted shape with a single binding and single write.
     */
    private static int detectSelfCache(List<AbstractInsnNode> ops, int loopInit) {
        int cached = -1;
        int rawPairs = 0;
        for (int j = 0; j < ops.size(); j++) {
            AbstractInsnNode n = ops.get(j);
            if (!(n instanceof FieldInsnNode f) || f.getOpcode() != GETFIELD
                    || !D.equals(f.owner) || !"o00000".equals(f.name)
                    || !("L" + S + ";").equals(f.desc)) continue;
            if (j < 1 || !isVar(ops.get(j - 1), ALOAD, 0)) continue;
            rawPairs++;
            if (j + 2 < ops.size() && ops.get(j + 1).getOpcode() == DUP
                    && ops.get(j + 2) instanceof VarInsnNode st && st.getOpcode() == ASTORE) {
                if (j >= loopInit) throw new IllegalStateException("owner-ship cache after loop");
                if (cached >= 0) throw new IllegalStateException("ambiguous owner-ship cache");
                int c = st.var;
                if (c == 4 || c == 5 || c == 6 || c == 8 || c == 14 || c == 19) {
                    throw new IllegalStateException("owner-ship cache collides with local " + c);
                }
                cached = c;
            }
        }
        if (cached >= 0) {
            if (rawPairs != 1) {
                throw new IllegalStateException("owner-ship cache with other raw reads: " + rawPairs);
            }
            int writes = 0;
            for (AbstractInsnNode n : ops) {
                if (writes(n, cached)) writes++;
            }
            if (writes != 1) {
                throw new IllegalStateException("owner-ship cache writes: " + writes);
            }
        }
        return cached;
    }

    private static int expectSelfPushEndingAt(List<AbstractInsnNode> ops, int end, int selfLocal) {
        if (selfLocal >= 0) {
            requireVar(ops, end, ALOAD, selfLocal);
            return end;
        }
        requireField(ops, end, D, "o00000", "L" + S + ";");
        requireVar(ops, end - 1, ALOAD, 0);
        return end - 1;
    }

    private static int singleDefinition(List<AbstractInsnNode> ops, int slot, int loopInit) {
        int found = -1;
        for (int i = 0; i < ops.size(); i++) {
            if (writes(ops.get(i), slot)) {
                if (found >= 0) throw new IllegalStateException("duplicate write to local " + slot);
                found = i;
            }
        }
        if (found < 0) throw new IllegalStateException("missing definition of local " + slot);
        if (found >= loopInit) throw new IllegalStateException("local " + slot + " written inside/after loop");
        return found;
    }

    private static boolean writes(AbstractInsnNode n, int slot) {
        if (n instanceof VarInsnNode v) {
            int op = v.getOpcode();
            if (op == ISTORE || op == LSTORE || op == FSTORE || op == DSTORE || op == ASTORE) {
                return v.var == slot;
            }
        }
        return n instanceof IincInsnNode inc && inc.var == slot;
    }

    private static void requireVar(List<AbstractInsnNode> ops, int i, int opcode, int var) {
        if (i < 0 || i >= ops.size()) throw new IllegalStateException("short method");
        AbstractInsnNode n = ops.get(i);
        if (!(n instanceof VarInsnNode v) || v.getOpcode() != opcode || v.var != var) {
            throw new IllegalStateException("unexpected local shape at " + i);
        }
    }

    private static void requireOp(List<AbstractInsnNode> ops, int i, int opcode) {
        if (i < 0 || i >= ops.size()) throw new IllegalStateException("short method");
        if (ops.get(i).getOpcode() != opcode) throw new IllegalStateException("unexpected opcode at " + i);
    }

    private static void requireJumpTo(List<AbstractInsnNode> ops, int i, int opcode, LabelNode target) {
        if (i < 0 || i >= ops.size()) throw new IllegalStateException("short method");
        AbstractInsnNode n = ops.get(i);
        if (!(n instanceof JumpInsnNode j) || j.getOpcode() != opcode || j.label != target) {
            throw new IllegalStateException("unexpected branch at " + i);
        }
    }

    private static void requireMethod(List<AbstractInsnNode> ops, int i, int opcode, String owner,
            String name, String desc) {
        if (i < 0 || i >= ops.size()) throw new IllegalStateException("short method");
        AbstractInsnNode n = ops.get(i);
        if (!(n instanceof MethodInsnNode mi) || mi.getOpcode() != opcode) {
            throw new IllegalStateException("unexpected method call at " + i);
        }
        if (owner != null && !owner.equals(mi.owner)) throw new IllegalStateException("owner mismatch at " + i);
        if (name != null && !name.equals(mi.name)) throw new IllegalStateException("name mismatch at " + i);
        if (desc != null && !desc.equals(mi.desc)) throw new IllegalStateException("desc mismatch at " + i);
    }

    private static void requireField(List<AbstractInsnNode> ops, int i, String owner, String name, String desc) {
        if (i < 0 || i >= ops.size()) throw new IllegalStateException("short method");
        AbstractInsnNode n = ops.get(i);
        if (!(n instanceof FieldInsnNode f) || f.getOpcode() != GETFIELD
                || !f.owner.equals(owner) || !f.name.equals(name) || !f.desc.equals(desc)) {
            throw new IllegalStateException("unexpected field read at " + i);
        }
    }

    private static void verifySlot4(List<AbstractInsnNode> ops, int i, VersionProfile profile,
            int selfLocal) {
        requireVar(ops, i, FSTORE, 4);
        String owner = profile.isRc10() ? CLOSING_OWNER_RC10 : CLOSING_OWNER_RC8;
        String desc = profile.isRc10()
                ? "(Lcom/fs/starfarer/combat/E/OoOO;Lcom/fs/starfarer/combat/E/OoOO;)F"
                : "(Lcom/fs/starfarer/combat/E/B;Lcom/fs/starfarer/combat/E/B;)F";
        requireMethod(ops, i - 1, INVOKESTATIC, owner, CLOSING_NAME, desc);
        requireVar(ops, i - 2, ALOAD, 1);
        expectSelfPushEndingAt(ops, i - 3, selfLocal);
    }

    private static void verifySlot5(List<AbstractInsnNode> ops, int i, int selfLocal) {
        requireVar(ops, i, ASTORE, 5);
        requireMethod(ops, i - 1, INVOKEVIRTUAL, S, "getLocation", GET_LOCATION_DESC);
        expectSelfPushEndingAt(ops, i - 2, selfLocal);
    }

    private static void verifySlot6(List<AbstractInsnNode> ops, int i, VersionProfile profile) {
        requireVar(ops, i, FSTORE, 6);
        String name = profile.isRc10() ? LOCATION_NAME_RC10 : LOCATION_NAME_RC8;
        requireMethod(ops, i - 1, INVOKESTATIC, LOCATION_OWNER, name, "(" + VEC_DESC + VEC_DESC + ")F");
        requireMethod(ops, i - 2, INVOKEVIRTUAL, S, "getLocation", GET_LOCATION_DESC);
        requireVar(ops, i - 3, ALOAD, 1);
        requireVar(ops, i - 4, ALOAD, 5);
    }

    private static void verifySlot8(List<AbstractInsnNode> ops, int i, int selfLocal) {
        requireVar(ops, i, FSTORE, 8);
        requireOp(ops, i - 1, FADD);
        requireMethod(ops, i - 2, INVOKEVIRTUAL, S, "getCollisionRadius", GET_RADIUS_DESC);
        requireVar(ops, i - 3, ALOAD, 1);
        requireMethod(ops, i - 4, INVOKEVIRTUAL, S, "getCollisionRadius", GET_RADIUS_DESC);
        expectSelfPushEndingAt(ops, i - 5, selfLocal);
    }

    private static void verifySlot14(List<AbstractInsnNode> ops, int i, int selfLocal) {
        requireVar(ops, i, ISTORE, 14);
        requireOp(ops, i - 1, ICONST_0);
        Set<LabelNode> falseLabels = leadingLabels(ops.get(i - 1));
        requireJumpTo(ops, i - 2, GOTO, leadingLabelOf(ops.get(i)));
        requireOp(ops, i - 3, ICONST_1);
        AbstractInsnNode eq = ops.get(i - 4);
        if (!(eq instanceof JumpInsnNode j) || j.getOpcode() != IFEQ || !falseLabels.contains(j.label)) {
            throw new IllegalStateException("unexpected front-shield branch");
        }
        requireMethod(ops, i - 5, INVOKEVIRTUAL, null, "isFront", "()Z");
        requireMethod(ops, i - 6, INVOKEVIRTUAL, S, "getShield", GET_SHIELD_DESC);
        int firstStart = expectSelfPushEndingAt(ops, i - 7, selfLocal);
        AbstractInsnNode nu = ops.get(firstStart - 1);
        if (!(nu instanceof JumpInsnNode jn) || jn.getOpcode() != IFNULL || !falseLabels.contains(jn.label)) {
            throw new IllegalStateException("unexpected front-shield null branch");
        }
        requireMethod(ops, firstStart - 2, INVOKEVIRTUAL, S, "getShield", GET_SHIELD_DESC);
        expectSelfPushEndingAt(ops, firstStart - 3, selfLocal);
    }

    private static LabelNode leadingLabelOf(AbstractInsnNode realNode) {
        LabelNode l = existingLeadingLabel(realNode);
        if (l == null) throw new IllegalStateException("missing label before local store");
        return l;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode node) {
        AbstractInsnNode cur = node;
        while (cur != null && cur.getOpcode() < 0) {
            cur = cur.getNext();
        }
        return cur;
    }

    // ------------------------------------------------------------------ inspect / apply / verify

    public MatchPlan inspect(ClassNode n) {
        try {
            VersionProfile profile = VersionProfile.current();
            if (profile == VersionProfile.UNKNOWN) throw new IllegalStateException("profile");
            if (!D.equals(n.name)) throw new IllegalStateException("unexpected target " + n.name);
            MethodNode m = method(n, comp(profile), WR);
            if (ops(m).stream().anyMatch(x -> call(x, RT, "shouldSkipAndApplyReported", SKIP_DESC))) {
                throw new IllegalStateException("already patched");
            }
            findWeaponLoop(m, profile);
            return MatchPlan.hit(id(), D);
        } catch (RuntimeException e) {
            return MatchPlan.miss(id() + ": " + e.getMessage());
        }
    }

    public void apply(ClassNode n, MatchPlan plan) {
        if (!D.equals(n.name)) throw new IllegalStateException("unexpected target " + n.name);
        VersionProfile profile = VersionProfile.current();
        if (profile == VersionProfile.UNKNOWN) throw new IllegalStateException("profile");
        MethodNode m = method(n, comp(profile), WR);
        LoopAnchor anchor = findWeaponLoop(m, profile);

        InsnList guard = new InsnList();
        guard.add(var(ALOAD, 1));   // enemy Ship
        guard.add(var(ALOAD, 2));   // out D$Oo
        guard.add(var(FLOAD, 6));   // dist
        guard.add(var(FLOAD, 8));   // rSum
        guard.add(var(FLOAD, 4));   // closingSpeed
        guard.add(var(ILOAD, 14));  // selfHasFrontShield
        guard.add(invoke(INVOKESTATIC, RT, "shouldSkipAndApplyReported", SKIP_DESC));
        guard.add(new JumpInsnNode(IFNE, anchor.loopExitTarget()));

        m.instructions.insertBefore(anchor.loopInitStart(), guard);
    }

    public boolean postVerify(ClassNode n) {
        try {
            VersionProfile profile = VersionProfile.current();
            if (profile == VersionProfile.UNKNOWN || !D.equals(n.name)) return false;
            MethodNode m = method(n, comp(profile), WR);
            LoopAnchor anchor = findWeaponLoop(m, profile);
            List<AbstractInsnNode> ops = ops(m);
            IdentityHashMap<AbstractInsnNode, Integer> idx = indexMap(ops);
            Integer kObj = idx.get(anchor.loopInitStart());
            if (kObj == null || kObj < 8) return false;
            int k = kObj;
            if (!guardShape(ops, k - 8)) return false;
            if (!(ops.get(k - 1) instanceof JumpInsnNode j) || j.getOpcode() != IFNE) return false;
            int exit = targetIndex(anchor.loopExitTarget(), ops, idx);
            if (targetIndex(j.label, ops, idx) != exit) return false;
            long calls = 0;
            for (AbstractInsnNode x : ops) {
                if (call(x, RT, "shouldSkipAndApplyReported", SKIP_DESC)) calls++;
            }
            return calls == 1;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean guardShape(List<AbstractInsnNode> ops, int start) {
        if (start < 0 || start + 8 > ops.size()) return false;
        return isVar(ops.get(start), ALOAD, 1)
                && isVar(ops.get(start + 1), ALOAD, 2)
                && isVar(ops.get(start + 2), FLOAD, 6)
                && isVar(ops.get(start + 3), FLOAD, 8)
                && isVar(ops.get(start + 4), FLOAD, 4)
                && isVar(ops.get(start + 5), ILOAD, 14)
                && call(ops.get(start + 6), RT, "shouldSkipAndApplyReported", SKIP_DESC)
                && ops.get(start + 7).getOpcode() == IFNE;
    }

    private static boolean isVar(AbstractInsnNode n, int opcode, int var) {
        return n instanceof VarInsnNode v && v.getOpcode() == opcode && v.var == var;
    }

    public boolean postVerify(ClassNode orig, ClassNode n) {
        try {
            VersionProfile profile = VersionProfile.current();
            if (profile == VersionProfile.UNKNOWN) return false;
            if (!D.equals(n.name) || !D.equals(orig.name)) return false;
            MethodNode before = method(orig, comp(profile), WR);
            MethodNode after = method(n, comp(profile), WR);
            // Loop/def-use must still hold on both sides.
            findWeaponLoop(before, profile);
            LoopAnchor anchorAfter = findWeaponLoop(after, profile);
            List<AbstractInsnNode> b = ops(before);
            List<AbstractInsnNode> a = ops(after);
            if (a.size() != b.size() + 8) return false;
            if (before.tryCatchBlocks.size() != after.tryCatchBlocks.size()) return false;
            IdentityHashMap<AbstractInsnNode, Integer> bi = indexMap(b);
            IdentityHashMap<AbstractInsnNode, Integer> ai = indexMap(a);
            // The guard must be immediately before the original loop init.
            LoopAnchor anchorBefore = findWeaponLoop(before, profile);
            Integer kObj = bi.get(anchorBefore.loopInitStart());
            if (kObj == null) return false;
            int k = kObj;
            Integer kaObj = ai.get(anchorAfter.loopInitStart());
            if (kaObj == null || kaObj != k + 8) return false;
            if (!guardShape(a, k)) return false;
            if (!(a.get(k + 7) instanceof JumpInsnNode ifne) || ifne.getOpcode() != IFNE) return false;
            int exitAfter = targetIndex(anchorAfter.loopExitTarget(), a, ai);
            if (targetIndex(ifne.label, a, ai) != exitAfter) return false;
            for (int i = 0; i < b.size(); i++) {
                int j = i >= k ? i + 8 : i;
                if (!sameOp(b.get(i), a.get(j), b, a, bi, ai, k)) return false;
            }
            return postVerify(n);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean sameOp(AbstractInsnNode x, AbstractInsnNode y,
            List<AbstractInsnNode> b, List<AbstractInsnNode> a,
            IdentityHashMap<AbstractInsnNode, Integer> bi, IdentityHashMap<AbstractInsnNode, Integer> ai, int k) {
        if (x.getOpcode() != y.getOpcode()) return false;
        if (x instanceof VarInsnNode vx && y instanceof VarInsnNode vy) return vx.var == vy.var;
        if (x instanceof IntInsnNode ix && y instanceof IntInsnNode iy) return ix.operand == iy.operand;
        if (x instanceof FieldInsnNode fx && y instanceof FieldInsnNode fy) {
            return fx.owner.equals(fy.owner) && fx.name.equals(fy.name) && fx.desc.equals(fy.desc)
                    && fx.getOpcode() == fy.getOpcode();
        }
        if (x instanceof MethodInsnNode mx && y instanceof MethodInsnNode my) {
            return mx.owner.equals(my.owner) && mx.name.equals(my.name) && mx.desc.equals(my.desc)
                    && mx.itf == my.itf && mx.getOpcode() == my.getOpcode();
        }
        if (x instanceof TypeInsnNode tx && y instanceof TypeInsnNode ty) return tx.desc.equals(ty.desc);
        if (x instanceof LdcInsnNode lx && y instanceof LdcInsnNode ly) return Objects.equals(lx.cst, ly.cst);
        if (x instanceof JumpInsnNode jx && y instanceof JumpInsnNode jy) {
            int bt = targetIndex(jx.label, b, bi);
            int at = targetIndex(jy.label, a, ai);
            return bt == normAfter(at, k);
        }
        if (x instanceof IincInsnNode ix && y instanceof IincInsnNode iy) {
            return ix.var == iy.var && ix.incr == iy.incr;
        }
        if (x instanceof TableSwitchInsnNode tx && y instanceof TableSwitchInsnNode ty) {
            if (tx.min != ty.min || tx.max != ty.max) return false;
            if (normAfter(targetIndex(ty.dflt, a, ai), k) != targetIndex(tx.dflt, b, bi)) return false;
            if (tx.labels.size() != ty.labels.size()) return false;
            for (int i = 0; i < tx.labels.size(); i++) {
                if (targetIndex(tx.labels.get(i), b, bi) != normAfter(targetIndex(ty.labels.get(i), a, ai), k)) {
                    return false;
                }
            }
            return true;
        }
        if (x instanceof LookupSwitchInsnNode lx && y instanceof LookupSwitchInsnNode ly) {
            if (!Arrays.equals(lx.keys.toArray(), ly.keys.toArray())) return false;
            if (normAfter(targetIndex(ly.dflt, a, ai), k) != targetIndex(lx.dflt, b, bi)) return false;
            if (lx.labels.size() != ly.labels.size()) return false;
            for (int i = 0; i < lx.labels.size(); i++) {
                if (targetIndex(lx.labels.get(i), b, bi) != normAfter(targetIndex(ly.labels.get(i), a, ai), k)) {
                    return false;
                }
            }
            return true;
        }
        if (x instanceof MultiANewArrayInsnNode mx && y instanceof MultiANewArrayInsnNode my) {
            return mx.desc.equals(my.desc) && mx.dims == my.dims;
        }
        if (x instanceof InvokeDynamicInsnNode dx && y instanceof InvokeDynamicInsnNode dy) {
            return dx.name.equals(dy.name) && dx.desc.equals(dy.desc)
                    && Objects.equals(dx.bsm, dy.bsm) && Arrays.equals(dx.bsmArgs, dy.bsmArgs);
        }
        // All remaining real instruction forms are operand-free.
        return x instanceof InsnNode && y instanceof InsnNode && x.getOpcode() == y.getOpcode();
    }

    private static int normAfter(int t, int k) {
        if (t >= k + 8) return t - 8;
        if (t < k) return t;
        return -1;
    }
}
