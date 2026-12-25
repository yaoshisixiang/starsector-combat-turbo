package io.combatturbo.agent.probe;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import io.combatturbo.agent.VersionProfile;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Opt-in, read-only 4-in-1 diagnostic probe patch (registered ONLY when -Dcombatturbo.probe.nextgen=true).
 * Uses ASM instruction anchors so it composes cleanly AFTER all 44 default-on patches on both RC8 and RC10.
 */
public final class NextGenProbePatch implements CombatPatch, Opcodes {
    public static final String ID = "nextgen-probe";
    private static final String RT = "io/combatturbo/agent/probe/NextGenProbeRuntime";
    private static final String ENGINE = "com/fs/starfarer/combat/CombatEngine";
    private static final String OO0O_RC8 = "com/fs/starfarer/combat/ai/OO0O";
    private static final String N_RC10 = "com/fs/starfarer/combat/ai/N";
    private static final String AI_D = "com/fs/starfarer/combat/ai/D";
    private static final String CONTRAIL = "com/fs/starfarer/combat/entities/ContrailEngine";
    private static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    private static final String VIEWPORT = "com/fs/starfarer/combat/CombatViewport";
    private static final String REPO = "com/fs/util/container/repo/ObjectRepository";
    private static final String THREAT_MEMO = "io/combatturbo/agent/ai/ThreatMemo";

    private static final String GL_LIGHT_SHADER = "org/dark/shaders/light/LightShader";
    private static final String GL_SHADER_LIB = "org/dark/shaders/util/ShaderLib";
    private static final String GL_TEX_DATA = "org/dark/shaders/util/TextureData";

    private static final String VP_API_DESC = "(Lcom/fs/starfarer/api/combat/ViewportAPI;)V";
    private static final String GET_WPN_TEX_DESC = "(Lcom/fs/starfarer/api/combat/WeaponAPI;Lorg/dark/shaders/util/TextureData$TextureDataType;Lorg/dark/shaders/util/TextureData$ObjectType;I)Lorg/dark/shaders/util/TextureEntry;";
    private static final String GET_TEX_AUTOGEN_DESC = "(Ljava/lang/String;Lorg/dark/shaders/util/TextureData$TextureDataType;Lorg/dark/shaders/util/TextureData$ObjectType;ILjava/lang/Object;Z)Lorg/dark/shaders/util/TextureEntry;";
    private static final String SHIP_RENDER_DESC = "(Lcom/fs/starfarer/api/combat/CombatEngineLayers;Lcom/fs/starfarer/combat/CombatViewport;Z)V";
    private static final String CONTRAIL_RENDER_NAME = "\u00d200000";

    private record ScanMethod(int idx, String name8, String desc8, String name10, String desc10) {}
    private record ShaderTarget(int id, String owner, String name, String desc) {}

    // Exact 54 methods from javap dumps (RC8 OO0O / RC10 N; Appendix A of probe4in1_bytecode_spec.md)
    private static final ScanMethod[] SCAN_METHODS = {
        new ScanMethod(10, "\u00f4O0000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;", "\u00f4O0000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(13, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;F)Lcom/fs/starfarer/combat/entities/Missile;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;F)Lcom/fs/starfarer/combat/entities/Missile;"),
        new ScanMethod(14, "super", "(Lorg/lwjgl/util/vector/Vector2f;I)Lcom/fs/starfarer/combat/entities/BattlefieldWaypoint;", "o00000", "(Lorg/lwjgl/util/vector/Vector2f;I)Lcom/fs/starfarer/combat/entities/BattlefieldWaypoint;"),
        new ScanMethod(15, "\u00d200000", "(Lorg/lwjgl/util/vector/Vector2f;I)Lcom/fs/starfarer/combat/tasks/CombatTask$Oo;", "\u00d200000", "(Lorg/lwjgl/util/vector/Vector2f;I)Lcom/fs/starfarer/combat/tasks/CombatTask$Oo;"),
        new ScanMethod(18, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/E/B;Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;FFF)F", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/E/OoOO;Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;FFF)F"),
        new ScanMethod(20, "\u00d200000", "()V", "\u00d200000", "()V"),
        new ScanMethod(21, "super", "()V", "o00000", "()V"),
        new ScanMethod(23, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/E/B;Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Z)Z", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/E/OoOO;Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Z)Z"),
        new ScanMethod(27, "super", "(Lcom/fs/starfarer/combat/entities/Ship;ZF)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;ZF)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(28, "\u00d2O0000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;", "\u00d2O0000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(30, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(32, "\u00d300000", "(Lcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;", "Object", "(Lcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(34, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(35, "\u00d300000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;", "Object", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(36, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(37, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFLcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFLcom/fs/starfarer/api/combat/ShipAPI$HullSize;F)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(38, "super", "(ILorg/lwjgl/util/vector/Vector2f;Z)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(ILorg/lwjgl/util/vector/Vector2f;ZZ)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(44, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FZ)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FZ)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(46, "\u00d200000", "(Lorg/lwjgl/util/vector/Vector2f;I[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/B;", "\u00d200000", "(Lorg/lwjgl/util/vector/Vector2f;I[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/OoOO;"),
        new ScanMethod(52, "super", "(Ljava/lang/Object;ZLorg/lwjgl/util/vector/Vector2f;[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/B;", "o00000", "(Ljava/lang/Object;ZLorg/lwjgl/util/vector/Vector2f;[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/OoOO;"),
        new ScanMethod(53, "super", "(Ljava/lang/Object;ZLorg/lwjgl/util/vector/Vector2f;)Lcom/fs/starfarer/api/combat/ShipAPI;", "o00000", "(Ljava/lang/Object;ZLorg/lwjgl/util/vector/Vector2f;)Lcom/fs/starfarer/api/combat/ShipAPI;"),
        new ScanMethod(54, "super", "(Lorg/lwjgl/util/vector/Vector2f;I[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/B;", "o00000", "(Lorg/lwjgl/util/vector/Vector2f;I[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/OoOO;"),
        new ScanMethod(56, "super", "(Lcom/fs/starfarer/combat/E/B;Lorg/lwjgl/util/vector/Vector2f;[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/B;", "o00000", "(Lcom/fs/starfarer/combat/E/OoOO;Lorg/lwjgl/util/vector/Vector2f;[Lcom/fs/starfarer/api/combat/CollisionClass;)Lcom/fs/starfarer/combat/E/OoOO;"),
        new ScanMethod(71, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;FZ)Lcom/fs/starfarer/combat/entities/Ship;", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;FZ)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(77, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FLcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FLcom/fs/starfarer/combat/entities/Ship;Z)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(78, "\u00f400000", "(Lcom/fs/starfarer/combat/entities/Ship;F)Lcom/fs/starfarer/combat/entities/Ship;", "\u00f400000", "(Lcom/fs/starfarer/combat/entities/Ship;F)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(79, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;F)Z", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;F)Z"),
        new ScanMethod(80, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;F)I", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;F)I"),
        new ScanMethod(82, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FLcom/fs/starfarer/api/combat/ShipAPI$HullSize;)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FLcom/fs/starfarer/api/combat/ShipAPI$HullSize;)I"),
        new ScanMethod(85, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/ai/OO0O$oo;ZLcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/ai/OO0O$O0;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/ai/N$oo;ZLcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/ai/N$O0;"),
        new ScanMethod(91, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lorg/lwjgl/util/vector/Vector2f;", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lorg/lwjgl/util/vector/Vector2f;"),
        new ScanMethod(93, "if", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)I", "\u00f600000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)I"),
        new ScanMethod(94, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;FZ)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;FZ)I"),
        new ScanMethod(95, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;F)I", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;F)I"),
        new ScanMethod(96, "if", "(Lcom/fs/starfarer/combat/entities/Ship;F)I", "\u00f600000", "(Lcom/fs/starfarer/combat/entities/Ship;F)I"),
        new ScanMethod(97, "super", "(Lcom/fs/starfarer/combat/entities/Ship;FZ)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;FZ)I"),
        new ScanMethod(110, "super", "(Lcom/fs/starfarer/combat/entities/Ship;ZLcom/fs/starfarer/api/combat/CombatFleetManagerAPI$AssignmentInfo;)Lcom/fs/starfarer/combat/entities/Ship;", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;ZLcom/fs/starfarer/api/combat/CombatFleetManagerAPI$AssignmentInfo;)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(112, "\u00d300000", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;", "Object", "(Lcom/fs/starfarer/combat/entities/Ship;)Lcom/fs/starfarer/combat/entities/Ship;"),
        new ScanMethod(113, "\u00d500000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)Ljava/util/List;", "\u00d500000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)Ljava/util/List;"),
        new ScanMethod(114, "\u00d600000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)I", "return", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)I"),
        new ScanMethod(115, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFLcom/fs/starfarer/api/combat/ShipAPI$HullSize;Lcom/fs/starfarer/combat/E/B;)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFLcom/fs/starfarer/api/combat/ShipAPI$HullSize;Lcom/fs/starfarer/combat/E/OoOO;)I"),
        new ScanMethod(116, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FF)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FF)I"),
        new ScanMethod(117, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFLcom/fs/starfarer/combat/ai/OO0O$o;)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFLcom/fs/starfarer/combat/ai/N$o;)I"),
        new ScanMethod(121, "super", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I"),
        new ScanMethod(123, "super", "(Lcom/fs/starfarer/combat/entities/Ship;FFFZZ)I", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;FFFZZ)I"),
        new ScanMethod(124, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I"),
        new ScanMethod(125, "\u00d500000", "(Lcom/fs/starfarer/combat/entities/Ship;F)I", "\u00d500000", "(Lcom/fs/starfarer/combat/entities/Ship;F)I"),
        new ScanMethod(126, "String", "(Lcom/fs/starfarer/combat/entities/Ship;F)F", "\u00d400000", "(Lcom/fs/starfarer/combat/entities/Ship;F)F"),
        new ScanMethod(127, "String", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I", "\u00d400000", "(Lcom/fs/starfarer/combat/entities/Ship;FFF)I"),
        new ScanMethod(129, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFLcom/fs/starfarer/combat/entities/Ship;Z)F", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFLcom/fs/starfarer/combat/entities/Ship;Z)F"),
        new ScanMethod(130, "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;FZ)F", "\u00d200000", "(Lcom/fs/starfarer/combat/entities/Ship;FZ)F"),
        new ScanMethod(134, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFZZ)F", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFFZZ)F"),
        new ScanMethod(135, "super", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFF)F", "o00000", "(Lcom/fs/starfarer/combat/entities/Ship;Lorg/lwjgl/util/vector/Vector2f;FFF)F"),
        new ScanMethod(150, "OO0000", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)Z", "for", "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/entities/Ship;)Z")
    };

    private static final ShaderTarget[] SHADER_TARGETS = {
        new ShaderTarget(0, GL_LIGHT_SHADER, "drawLights", VP_API_DESC),
        new ShaderTarget(1, GL_LIGHT_SHADER, "drawNormalMaps", VP_API_DESC),
        new ShaderTarget(2, GL_LIGHT_SHADER, "drawSurfaceMaps", VP_API_DESC),
        new ShaderTarget(3, GL_SHADER_LIB, "renderForeground", VP_API_DESC),
        new ShaderTarget(4, GL_SHADER_LIB, "getWeaponTexture", GET_WPN_TEX_DESC),
        new ShaderTarget(5, GL_TEX_DATA, "getTextureDataWithAutoGen", GET_TEX_AUTOGEN_DESC)
    };

    public static boolean isEnabled() {
        return Boolean.getBoolean("combatturbo.probe.nextgen");
    }

    @Override public String id() { return ID; }
    @Override public String description() { return "Opt-in 4-in-1 read-only diagnostic probe (default off)"; }
    @Override public boolean defaultEnabled() { return isEnabled(); }

    @Override
    public boolean targetCandidateFilter(String name) {
        if (!isEnabled()) return false;
        return switch (name) {
            case ENGINE, OO0O_RC8, N_RC10, AI_D, CONTRAIL, SHIP,
                 GL_LIGHT_SHADER, GL_SHADER_LIB, GL_TEX_DATA -> true;
            default -> false;
        };
    }

    @Override
    public MatchPlan inspect(ClassNode n) {
        VersionProfile profile = VersionProfile.current();
        return switch (n.name) {
            case ENGINE -> inspectEngine(n);
            case OO0O_RC8 -> profile == VersionProfile.RC10 ? MatchPlan.miss("RC10 uses ai/N") : inspectScanClass(n, false);
            case N_RC10 -> profile == VersionProfile.RC10 ? inspectScanClass(n, true) : MatchPlan.miss("RC8 uses ai/OO0O");
            case AI_D -> inspectD(n, profile == VersionProfile.RC10);
            case CONTRAIL -> findMethod(n, CONTRAIL_RENDER_NAME, "(F)V") != null
                ? MatchPlan.hit("probe4-contrail", CONTRAIL_RENDER_NAME + "(F)V")
                : MatchPlan.miss("missing ContrailEngine render");
            case SHIP -> inspectShip(n);
            case GL_LIGHT_SHADER, GL_SHADER_LIB, GL_TEX_DATA -> inspectShaderClass(n);
            default -> MatchPlan.miss("unexpected target " + n.name);
        };
    }

    @Override
    public void apply(ClassNode n, MatchPlan plan) {
        VersionProfile profile = VersionProfile.current();
        switch (n.name) {
            case ENGINE -> applyEngine(n);
            case OO0O_RC8 -> applyScanClass(n, false);
            case N_RC10 -> applyScanClass(n, true);
            case AI_D -> applyD(n, profile == VersionProfile.RC10);
            case CONTRAIL -> applyContrail(n);
            case SHIP -> applyShip(n);
            case GL_LIGHT_SHADER, GL_SHADER_LIB, GL_TEX_DATA -> applyShaderClass(n);
            default -> throw new IllegalStateException("unexpected target " + n.name);
        }
    }

    @Override
    public boolean postVerify(ClassNode n) {
        return switch (n.name) {
            case ENGINE -> hasCall(n, "onFrame", "()V") && hasCall(n, "onWaveFront", "(Ljava/lang/Object;Ljava/util/List;)V") && hasCall(n, "p3FrameShips", "(Ljava/util/List;)V");
            case OO0O_RC8, N_RC10 -> countCall(n, "p2Enter", "(I)J") == SCAN_METHODS.length && hasCall(n, "p2LosPair", "(Ljava/lang/Object;Ljava/lang/Object;Z)V");
            case AI_D -> hasCall(n, "p3PairEnter", "()V") && hasCall(n, "p3Weapon", "(FFF)V") && hasCall(n, "p3PairEnd", "(FF)V");
            case CONTRAIL -> hasCall(n, "p4ContrailFrame", "(Ljava/lang/Object;)V");
            case SHIP -> hasCall(n, "p4ShipCulled", "(Ljava/lang/Object;Ljava/lang/Object;)V") && hasCall(n, "p4ShipVisible", "(Ljava/lang/Object;Ljava/lang/Object;)V");
            case GL_LIGHT_SHADER -> countCall(n, "p4ShaderEnter", "(I)J") == 3;
            case GL_SHADER_LIB -> countCall(n, "p4ShaderEnter", "(I)J") == 2;
            case GL_TEX_DATA -> countCall(n, "p4ShaderEnter", "(I)J") == 1;
            default -> false;
        };
    }

    @Override
    public boolean postVerify(ClassNode orig, ClassNode out) {
        return orig.methods.size() == out.methods.size() && orig.fields.size() == out.fields.size() && postVerify(out);
    }

    // ======================== CombatEngine (P1 + P2 frame + P3 alive ships + end hook) ========================
    private static MatchPlan inspectEngine(ClassNode n) {
        MethodNode adv = findByPrefix(n, "advance", "(F");
        MethodNode inner = findByPrefix(n, "advanceInner", "(F");
        if (adv == null || inner == null) return MatchPlan.miss("missing advance/advanceInner");
        var ops = realOps(inner);
        if (findShipListStore(ops) < 0) return MatchPlan.miss("missing Ship getList store in advanceInner");
        if (findAiWaveStore(ops) < 0) return MatchPlan.miss("missing AI entity getList store in advanceInner");
        return MatchPlan.hit("probe1-2-3-engine", adv.name + "+" + inner.name);
    }

    private static void applyEngine(ClassNode n) {
        MethodNode adv = findByPrefix(n, "advance", "(F");
        insertAtEntry(adv, call("onFrame", "()V"));

        MethodNode inner = findByPrefix(n, "advanceInner", "(F");
        var ops = realOps(inner);
        int shipIdx = findShipListStore(ops);
        if (shipIdx < 0) throw new IllegalStateException("Ship list anchor disappeared");
        int shipSlot = ((VarInsnNode) ops.get(shipIdx)).var;
        InsnList p3 = new InsnList();
        p3.add(new VarInsnNode(ALOAD, shipSlot));
        p3.add(call("p3FrameShips", "(Ljava/util/List;)V"));
        inner.instructions.insert(ops.get(shipIdx), p3);

        // Re-read ops after insertion for clean anchor lookup
        ops = realOps(inner);
        int aiIdx = findAiWaveStore(ops);
        if (aiIdx < 0) throw new IllegalStateException("AI wave list anchor disappeared");
        int aiSlot = ((VarInsnNode) ops.get(aiIdx)).var;
        InsnList p1 = new InsnList();
        p1.add(new VarInsnNode(ALOAD, 0));
        p1.add(new VarInsnNode(ALOAD, aiSlot));
        p1.add(call("onWaveFront", "(Ljava/lang/Object;Ljava/util/List;)V"));
        inner.instructions.insert(ops.get(aiIdx), p1);

        for (String endName : List.of("doEndOfCombatProcessing", "destroyInstance")) {
            MethodNode em = findMethod(n, endName, "()V");
            if (em == null) continue;
            for (AbstractInsnNode ins : em.instructions.toArray()) {
                if (ins.getOpcode() == RETURN) {
                    em.instructions.insertBefore(ins, call("onCombatEnd", "()V"));
                }
            }
        }
    }

    private static int findShipListStore(List<AbstractInsnNode> ops) {
        for (int i = 0; i + 2 < ops.size(); i++) {
            if (ops.get(i) instanceof LdcInsnNode ldc
                && ldc.cst instanceof Type t
                && SHIP.equals(t.getInternalName())
                && isCall(ops.get(i + 1), REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")
                && ops.get(i + 2).getOpcode() == ASTORE) {
                return i + 2;
            }
        }
        return -1;
    }

    private static int findAiWaveStore(List<AbstractInsnNode> ops) {
        for (int i = 0; i < ops.size(); i++) {
            if (ops.get(i) instanceof LdcInsnNode ldc && "Advancing entity AI".equals(ldc.cst)) {
                int end = Math.min(ops.size() - 1, i + 14);
                for (int j = i + 1; j < end; j++) {
                    if (isCall(ops.get(j), REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")
                        && ops.get(j + 1).getOpcode() == ASTORE) {
                        return j + 1;
                    }
                }
            }
        }
        return -1;
    }

    // ======================== OO0O / N (Probe 2: 54 methods + Hulk LOS) ========================
    private static MatchPlan inspectScanClass(ClassNode n, boolean rc10) {
        int found = 0;
        for (ScanMethod sm : SCAN_METHODS) {
            String mn = rc10 ? sm.name10 : sm.name8;
            String md = rc10 ? sm.desc10 : sm.desc8;
            MethodNode m = findMethod(n, mn, md);
            if (m != null && (m.access & ACC_STATIC) != 0) found++;
        }
        if (found != SCAN_METHODS.length) {
            return MatchPlan.miss("OO0O/N matched " + found + "/" + SCAN_METHODS.length);
        }
        return MatchPlan.hit("probe2-scan", n.name + " " + found + " methods");
    }

    private static void applyScanClass(ClassNode n, boolean rc10) {
        String hulkField = rc10 ? "\u00d200000" : "new";
        for (int id = 0; id < SCAN_METHODS.length; id++) {
            ScanMethod sm = SCAN_METHODS[id];
            String mn = rc10 ? sm.name10 : sm.name8;
            String md = rc10 ? sm.desc10 : sm.desc8;
            MethodNode m = findMethod(n, mn, md);
            if (m == null) throw new IllegalStateException("missing scan method idx" + sm.idx + " " + mn + md);
            NextGenProbeRuntime.registerP2Method(id, sm.idx, mn, md);

            int slot = m.maxLocals;
            m.maxLocals += 2;
            InsnList enter = new InsnList();
            if (id == NextGenProbeRuntime.P2_LOS_ID) {
                enter.add(new VarInsnNode(ALOAD, 0));
                enter.add(new VarInsnNode(ALOAD, 1));
                enter.add(new VarInsnNode(ILOAD, 4));
                enter.add(call("p2LosPair", "(Ljava/lang/Object;Ljava/lang/Object;Z)V"));
            }
            enter.add(new LdcInsnNode(id));
            enter.add(call("p2Enter", "(I)J"));
            enter.add(new VarInsnNode(LSTORE, slot));
            insertAtEntry(m, enter);

            for (AbstractInsnNode ins : m.instructions.toArray()) {
                if (isReturnOp(ins.getOpcode())) {
                    InsnList exit = new InsnList();
                    exit.add(new LdcInsnNode(id));
                    exit.add(new VarInsnNode(LLOAD, slot));
                    exit.add(call("p2Exit", "(IJ)V"));
                    m.instructions.insertBefore(ins, exit);
                }
            }

            if (id == NextGenProbeRuntime.P2_LOS_ID) {
                var ops = realOps(m);
                for (int i = 0; i < ops.size(); i++) {
                    AbstractInsnNode cur = ops.get(i);
                    if (cur instanceof FieldInsnNode f && f.owner.equals(n.name) && f.name.equals(hulkField) && f.desc.equals("Ljava/util/List;")) {
                        if (f.getOpcode() == PUTSTATIC) {
                            m.instructions.insertBefore(f, call("p2HulkRebuild", "()V"));
                        } else if (f.getOpcode() == GETSTATIC && i + 1 < ops.size()
                            && isCall(ops.get(i + 1), "java/util/List", "iterator", "()Ljava/util/Iterator;")) {
                            InsnList obs = new InsnList();
                            obs.add(new InsnNode(DUP));
                            obs.add(call("p2HulkListObserved", "(Ljava/util/List;)V"));
                            m.instructions.insert(f, obs);
                        }
                    }
                }
            }
        }
    }

    // ======================== D (Probe 3: Weapon Range Early-Exit + ThreatMemo) ========================
    private static MatchPlan inspectD(ClassNode n, boolean rc10) {
        String compName = rc10 ? "\u00d200000" : "new";
        String wrDesc = "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/ai/D$Oo;)V";
        MethodNode comp = findMethod(n, compName, wrDesc);
        if (comp == null) return MatchPlan.miss("missing D comp " + compName);
        var ops = realOps(comp);
        int loopStart = findDLoopStart(ops);
        if (loopStart < 0) return MatchPlan.miss("missing D weapon-group loop start");
        int wpnExit = findDWeaponExit(ops, loopStart);
        if (wpnExit < 0) return MatchPlan.miss("missing D per-weapon range exit");
        int pairPut = findDPairPut(ops, wpnExit);
        if (pairPut < 0) return MatchPlan.miss("missing D loop-tail map put");
        return MatchPlan.hit("probe3-d", compName + wrDesc);
    }

    private static void applyD(ClassNode n, boolean rc10) {
        String compName = rc10 ? "\u00d200000" : "new";
        String wrapName = rc10 ? "super" : "o00000";
        String wrDesc = "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/ai/D$Oo;)V";

        MethodNode comp = findMethod(n, compName, wrDesc);
        var ops = realOps(comp);
        int loopStart = findDLoopStart(ops);
        int wpnExit = findDWeaponExit(ops, loopStart);
        int pairPut = findDPairPut(ops, wpnExit);
        if (loopStart < 0 || wpnExit < 0 || pairPut < 0) throw new IllegalStateException("D anchors disappeared");

        int distSlot = ((VarInsnNode) ops.get(wpnExit)).var;
        int rangeSlot = ((VarInsnNode) ops.get(wpnExit + 1)).var;
        int rSumSlot = ((VarInsnNode) ops.get(wpnExit + 2)).var;

        AbstractInsnNode enterAnchor = ops.get(loopStart);
        AbstractInsnNode wpnAnchor = ops.get(wpnExit);
        AbstractInsnNode putAnchor = findPutStatementStart(ops, pairPut);

        comp.instructions.insertBefore(enterAnchor, call("p3PairEnter", "()V"));

        InsnList wpn = new InsnList();
        wpn.add(new VarInsnNode(FLOAD, distSlot));
        wpn.add(new VarInsnNode(FLOAD, rangeSlot));
        wpn.add(new VarInsnNode(FLOAD, rSumSlot));
        wpn.add(call("p3Weapon", "(FFF)V"));
        comp.instructions.insertBefore(wpnAnchor, wpn);

        InsnList end = new InsnList();
        end.add(new VarInsnNode(FLOAD, distSlot));
        end.add(new VarInsnNode(FLOAD, rSumSlot));
        end.add(call("p3PairEnd", "(FF)V"));
        comp.instructions.insertBefore(putAnchor, end);

        // Optional ThreatMemo wrap metric (only if ThreatMemoPatch already transformed D)
        MethodNode wrap = findMethod(n, wrapName, wrDesc);
        if (wrap != null) {
            var wops = realOps(wrap);
            for (int i = 0; i + 1 < wops.size(); i++) {
                if (isCall(wops.get(i), THREAT_MEMO, "begin", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/util/Map;)I")
                    && wops.get(i + 1).getOpcode() == ISTORE) {
                    int leaseSlot = ((VarInsnNode) wops.get(i + 1)).var;
                    InsnList mb = new InsnList();
                    mb.add(new VarInsnNode(ILOAD, leaseSlot));
                    mb.add(call("p3MemoBegin", "(I)V"));
                    wrap.instructions.insert(wops.get(i + 1), mb);
                    break;
                }
            }
        }

        // Optional ThreatMemo scratch/detach metrics in scan method
        MethodNode scan = findMethod(n, wrapName, "(F)V");
        if (scan != null) {
            var sops = realOps(scan);
            for (int i = 0; i + 2 < sops.size(); i++) {
                if (isCall(sops.get(i), THREAT_MEMO, "scratch", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/Map;)Ljava/lang/Object;")
                    && sops.get(i + 1).getOpcode() == CHECKCAST
                    && sops.get(i + 2).getOpcode() == ASTORE) {
                    int objSlot = ((VarInsnNode) sops.get(i + 2)).var;
                    InsnList sc = new InsnList();
                    sc.add(new VarInsnNode(ALOAD, objSlot));
                    sc.add(call("p3ScratchObj", "(Ljava/lang/Object;)V"));
                    scan.instructions.insert(sops.get(i + 2), sc);
                    break;
                }
            }
            sops = realOps(scan);
            for (int i = 0; i < sops.size(); i++) {
                if (isCall(sops.get(i), THREAT_MEMO, "detach", "(Ljava/lang/Object;)Ljava/lang/Object;")) {
                    InsnList dt = new InsnList();
                    dt.add(new InsnNode(DUP));
                    dt.add(call("p3DetachObj", "(Ljava/lang/Object;)V"));
                    scan.instructions.insert(sops.get(i), dt);
                    break;
                }
            }
        }
    }

    private static int findDLoopStart(List<AbstractInsnNode> ops) {
        for (int i = 0; i + 2 < ops.size(); i++) {
            if (ops.get(i).getOpcode() == ICONST_0
                && ops.get(i + 1).getOpcode() == ISTORE
                && ops.get(i + 2) instanceof JumpInsnNode j
                && j.getOpcode() == GOTO) {
                int slot = ((VarInsnNode) ops.get(i + 1)).var;
                AbstractInsnNode target = nextReal(j.label);
                if (target instanceof VarInsnNode v && v.getOpcode() == ILOAD && v.var == slot) {
                    AbstractInsnNode n1 = nextReal(v.getNext());
                    if (n1 instanceof IntInsnNode bi && bi.getOpcode() == BIPUSH && bi.operand == 7) {
                        AbstractInsnNode n2 = nextReal(bi.getNext());
                        if (n2 != null && n2.getOpcode() == IF_ICMPLT) {
                            return i;
                        }
                    }
                }
            }
        }
        return -1;
    }

    private static int findDWeaponExit(List<AbstractInsnNode> ops, int from) {
        for (int i = from; i + 6 < ops.size(); i++) {
            if (ops.get(i).getOpcode() == FLOAD
                && ops.get(i + 1).getOpcode() == FLOAD
                && ops.get(i + 2).getOpcode() == FLOAD
                && ops.get(i + 3).getOpcode() == FADD
                && ops.get(i + 4).getOpcode() == FCMPL
                && ops.get(i + 5).getOpcode() == IFLE
                && ops.get(i + 6).getOpcode() == GOTO) {
                return i;
            }
        }
        return -1;
    }

    private static int findDPairPut(List<AbstractInsnNode> ops, int from) {
        int last = -1;
        for (int i = from; i < ops.size(); i++) {
            if (isCall(ops.get(i), THREAT_MEMO, "put", "(Ljava/util/Map;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
                || isCall(ops.get(i), "java/util/Map", "put", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")) {
                last = i;
            }
        }
        return last;
    }

    private static AbstractInsnNode findPutStatementStart(List<AbstractInsnNode> ops, int putIdx) {
        AbstractInsnNode callNode = ops.get(putIdx);
        if (isCall(callNode, THREAT_MEMO, "put", "(Ljava/util/Map;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")) {
            // ALOAD 0; GETFIELD $ctThreatMemo; ALOAD 0; GETFIELD memo; ALOAD 1; ALOAD 2; INVOKEVIRTUAL put
            if (putIdx >= 6 && ops.get(putIdx - 6).getOpcode() == ALOAD) {
                return ops.get(putIdx - 6);
            }
        } else {
            // ALOAD 0; GETFIELD memo; ALOAD 1; ALOAD 2; INVOKEINTERFACE put
            if (putIdx >= 4 && ops.get(putIdx - 4).getOpcode() == ALOAD) {
                return ops.get(putIdx - 4);
            }
        }
        throw new IllegalStateException("unexpected map.put stack sequence before index " + putIdx);
    }

    // ======================== ContrailEngine (Probe 4) ========================
    private static void applyContrail(ClassNode n) {
        MethodNode m = findMethod(n, CONTRAIL_RENDER_NAME, "(F)V");
        if (m == null) throw new IllegalStateException("missing ContrailEngine render");
        InsnList il = new InsnList();
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(call("p4ContrailFrame", "(Ljava/lang/Object;)V"));
        insertAtEntry(m, il);
    }

    // ======================== Ship#render (Probe 4) ========================
    private static MatchPlan inspectShip(ClassNode n) {
        MethodNode m = findMethod(n, "render", SHIP_RENDER_DESC);
        if (m == null) return MatchPlan.miss("missing Ship.render 3-arg");
        var ops = realOps(m);
        int idx = findShipCullAnchor(ops);
        if (idx < 0) return MatchPlan.miss("missing Ship.render cull anchor");
        return MatchPlan.hit("probe4-ship", "render" + SHIP_RENDER_DESC);
    }

    private static void applyShip(ClassNode n) {
        MethodNode m = findMethod(n, "render", SHIP_RENDER_DESC);
        var ops = realOps(m);
        int idx = findShipCullAnchor(ops);
        if (idx < 0) throw new IllegalStateException("Ship.render cull anchor disappeared");
        AbstractInsnNode ret = ops.get(idx + 2);
        AbstractInsnNode putVisible = ops.get(idx + 5);

        InsnList culled = new InsnList();
        culled.add(new VarInsnNode(ALOAD, 0));
        culled.add(new VarInsnNode(ALOAD, 1));
        culled.add(call("p4ShipCulled", "(Ljava/lang/Object;Ljava/lang/Object;)V"));
        m.instructions.insertBefore(ret, culled);

        InsnList vis = new InsnList();
        vis.add(new VarInsnNode(ALOAD, 0));
        vis.add(new VarInsnNode(ALOAD, 1));
        vis.add(call("p4ShipVisible", "(Ljava/lang/Object;Ljava/lang/Object;)V"));
        m.instructions.insert(putVisible, vis);
    }

    private static int findShipCullAnchor(List<AbstractInsnNode> ops) {
        for (int i = 0; i + 5 < ops.size(); i++) {
            if (isCall(ops.get(i), VIEWPORT, "isNearViewport", "(Lorg/lwjgl/util/vector/Vector2f;F)Z")
                && ops.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == IFNE
                && ops.get(i + 2).getOpcode() == RETURN
                && ops.get(i + 3) instanceof VarInsnNode a0 && a0.getOpcode() == ALOAD && a0.var == 0
                && ops.get(i + 4).getOpcode() == ICONST_1
                && ops.get(i + 5) instanceof FieldInsnNode pf && pf.getOpcode() == PUTFIELD && pf.owner.equals(SHIP) && pf.name.equals("visible") && pf.desc.equals("Z")
                && nextReal(j.label) == a0) {
                return i;
            }
        }
        return -1;
    }

    // ======================== GraphicsLib (Probe 4) ========================
    private static MatchPlan inspectShaderClass(ClassNode n) {
        int expected = 0, found = 0;
        for (ShaderTarget st : SHADER_TARGETS) {
            if (!st.owner.equals(n.name)) continue;
            expected++;
            if (findMethod(n, st.name, st.desc) != null) found++;
        }
        if (expected == 0 || found != expected) {
            return MatchPlan.miss("GraphicsLib signature drift " + n.name + " " + found + "/" + expected);
        }
        return MatchPlan.hit("probe4-graphicslib", n.name + " " + found + " methods");
    }

    private static void applyShaderClass(ClassNode n) {
        for (ShaderTarget st : SHADER_TARGETS) {
            if (!st.owner.equals(n.name)) continue;
            MethodNode m = findMethod(n, st.name, st.desc);
            if (m == null) throw new IllegalStateException("missing shader method " + st.owner + "." + st.name);
            int slot = m.maxLocals;
            m.maxLocals += 2;

            InsnList enter = new InsnList();
            enter.add(new LdcInsnNode(st.id));
            enter.add(call("p4ShaderEnter", "(I)J"));
            enter.add(new VarInsnNode(LSTORE, slot));
            insertAtEntry(m, enter);

            for (AbstractInsnNode ins : m.instructions.toArray()) {
                if (isReturnOp(ins.getOpcode())) {
                    InsnList exit = new InsnList();
                    exit.add(new LdcInsnNode(st.id));
                    exit.add(new VarInsnNode(LLOAD, slot));
                    exit.add(call("p4ShaderExit", "(IJ)V"));
                    m.instructions.insertBefore(ins, exit);
                }
            }
        }
    }

    // ======================== Helpers ========================
    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, RT, name, desc, false);
    }

    private static boolean isCall(AbstractInsnNode n, String owner, String name, String desc) {
        return n instanceof MethodInsnNode m && m.owner.equals(owner) && m.name.equals(name) && m.desc.equals(desc);
    }

    private static boolean isReturnOp(int op) {
        return op == RETURN || op == IRETURN || op == LRETURN || op == FRETURN || op == DRETURN || op == ARETURN;
    }

    private static List<AbstractInsnNode> realOps(MethodNode m) {
        List<AbstractInsnNode> out = new ArrayList<>();
        for (AbstractInsnNode x = m.instructions.getFirst(); x != null; x = x.getNext()) {
            if (x.getOpcode() >= 0) out.add(x);
        }
        return out;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode x) {
        while (x != null && x.getOpcode() < 0) x = x.getNext();
        return x;
    }

    private static void insertAtEntry(MethodNode m, AbstractInsnNode insn) {
        AbstractInsnNode first = nextReal(m.instructions.getFirst());
        if (first != null) m.instructions.insertBefore(first, insn);
        else m.instructions.add(insn);
    }

    private static void insertAtEntry(MethodNode m, InsnList list) {
        AbstractInsnNode first = nextReal(m.instructions.getFirst());
        if (first != null) m.instructions.insertBefore(first, list);
        else m.instructions.add(list);
    }

    private static MethodNode findMethod(ClassNode n, String name, String desc) {
        for (MethodNode m : n.methods) {
            if (m.name.equals(name) && m.desc.equals(desc)) return m;
        }
        return null;
    }

    private static MethodNode findByPrefix(ClassNode n, String name, String descPrefix) {
        for (MethodNode m : n.methods) {
            if (m.name.equals(name) && m.desc.startsWith(descPrefix)) return m;
        }
        return null;
    }

    private static boolean hasCall(ClassNode n, String name, String desc) {
        return countCall(n, name, desc) > 0;
    }

    private static int countCall(ClassNode n, String name, String desc) {
        int c = 0;
        for (MethodNode m : n.methods) {
            for (AbstractInsnNode x = m.instructions.getFirst(); x != null; x = x.getNext()) {
                if (isCall(x, RT, name, desc)) c++;
            }
        }
        return c;
    }
}
