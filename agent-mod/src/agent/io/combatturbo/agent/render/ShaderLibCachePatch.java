package io.combatturbo.agent.render;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Bytecode patcher for GraphicsLib ShaderLib, TextureData, and LightShader hot-path caching.
 * Any missing or mismatched method signature fails closed with MatchPlan.miss.
 */
public final class ShaderLibCachePatch implements CombatPatch, Opcodes {
    public static final String ID = "render-shaderlib-cache";

    private static final String SHADERLIB_CLASS = "org/dark/shaders/util/ShaderLib";
    private static final String TEXTURE_DATA_CLASS = "org/dark/shaders/util/TextureData";
    private static final String LIGHT_SHADER_CLASS = "org/dark/shaders/light/LightShader";
    private static final String TEXTURE_ENTRY_CLASS = "org/dark/shaders/util/TextureEntry";

    private static final String RUNTIME_OWNER = "io/combatturbo/agent/render/ShaderLibCacheRuntime";

    private static final String GET_WEAPON_TEX_NAME = "getWeaponTexture";
    private static final String GET_WEAPON_TEX_DESC =
            "(Lcom/fs/starfarer/api/combat/WeaponAPI;Lorg/dark/shaders/util/TextureData$TextureDataType;Lorg/dark/shaders/util/TextureData$ObjectType;I)Lorg/dark/shaders/util/TextureEntry;";
    private static final String OVERRIDE_WEAPON_TEX_NAME = "overrideWeaponTexture";
    private static final String OVERRIDE_WEAPON_TEX_DESC =
            "(Lcom/fs/starfarer/api/combat/WeaponAPI;Ljava/lang/String;)V";

    private static final String GET_TEX_DATA_NAME = "getTextureDataWithAutoGen";
    private static final String GET_TEX_DATA_DESC =
            "(Ljava/lang/String;Lorg/dark/shaders/util/TextureData$TextureDataType;Lorg/dark/shaders/util/TextureData$ObjectType;ILjava/lang/Object;Z)Lorg/dark/shaders/util/TextureEntry;";
    private static final String UNLOAD_PRELOAD_NAME = "unloadAndPreloadTextures";
    private static final String UNLOAD_PRELOAD_DESC = "(Ljava/util/Collection;)V";
    private static final Set<String> OPTIONAL_INVALIDATION_NAMES = Set.of(
            "readTextureDataCSV",
            "readTextureDataCSVNoOverwrite",
            "readTextureDataCSVInner",
            "autoGenMissingNormalMaps"
            // mapSpriteToMNSWithAutoGen excluded: called inside getTextureDataWithAutoGen
    );

    private static final String DRAW_LIGHTS_NAME = "drawLights";
    private static final String DRAW_NORMAL_MAPS_NAME = "drawNormalMaps";
    private static final String DRAW_SURFACE_MAPS_NAME = "drawSurfaceMaps";
    private static final String VIEWPORT_VOID_DESC = "(Lcom/fs/starfarer/api/combat/ViewportAPI;)V";

    private static final String SHIP_DRAW_ORDER_NAME = "SHIP_DRAW_ORDER";
    private static final String SHIP_DRAW_ORDER_DESC = "Ljava/util/Comparator;";
    private static final String COLLECTIONS_OWNER = "java/util/Collections";
    private static final String SORT_DESC = "(Ljava/util/List;Ljava/util/Comparator;)V";

    private static final String LOOKUP_WPN_DESC =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)Ljava/lang/Object;";
    private static final String STORE_WPN_DESC =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V";
    private static final String LOOKUP_TD_DESC =
            "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;ILjava/lang/Object;Z)Ljava/lang/Object;";
    private static final String STORE_TD_DESC =
            "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;ILjava/lang/Object;Z)V";
    private static final String PREPARE_VISIBLE_DESC =
            "(Ljava/util/List;Ljava/util/Comparator;Ljava/lang/Object;I)Ljava/util/List;";

    @Override
    public String description() {
        return "Zero-allocation GraphicsLib weapon/texture lookup cache and same-frame visible ship reuse";
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean defaultEnabled() {
        return false;
    }

    @Override
    public boolean targetCandidateFilter(String internalName) {
        return SHADERLIB_CLASS.equals(internalName)
                || TEXTURE_DATA_CLASS.equals(internalName)
                || LIGHT_SHADER_CLASS.equals(internalName);
    }

    @Override
    public MatchPlan inspect(ClassNode classNode) {
        if (classNode == null) {
            return MatchPlan.miss("null-class");
        }
        return switch (classNode . name) {
            case SHADERLIB_CLASS -> inspectShaderLib(classNode);
            case TEXTURE_DATA_CLASS -> inspectTextureData(classNode);
            case LIGHT_SHADER_CLASS -> inspectLightShader(classNode);
            default -> MatchPlan.miss("unexpected-class");
        };
    }

    @Override
    public void apply(ClassNode classNode, MatchPlan plan) {
        if (classNode == null) {
            return;
        }
        switch (classNode . name) {
            case SHADERLIB_CLASS -> applyShaderLib(classNode);
            case TEXTURE_DATA_CLASS -> applyTextureData(classNode);
            case LIGHT_SHADER_CLASS -> applyLightShader(classNode);
            default -> {
            }
        }
    }

    @Override
    public boolean postVerify(ClassNode classNode) {
        if (classNode == null) {
            return false;
        }
        return switch (classNode . name) {
            case SHADERLIB_CLASS -> verifyShaderLib(classNode);
            case TEXTURE_DATA_CLASS -> verifyTextureData(classNode);
            case LIGHT_SHADER_CLASS -> verifyLightShader(classNode);
            default -> false;
        };
    }

    // ---- ShaderLib ----

    private static MatchPlan inspectShaderLib(ClassNode cn) {
        MethodNode getWpn = findMethod(cn, GET_WEAPON_TEX_NAME, GET_WEAPON_TEX_DESC);
        MethodNode ovd = findMethod(cn, OVERRIDE_WEAPON_TEX_NAME, OVERRIDE_WEAPON_TEX_DESC);
        if (getWpn == null || ovd == null) {
            return MatchPlan.miss("shaderlib-method-missing");
        }
        if ((getWpn.access & ACC_STATIC) == 0 || (ovd.access & ACC_STATIC) == 0) {
            return MatchPlan.miss("shaderlib-method-not-static");
        }
        if (countRuntimeCalls(getWpn, "lookupWeaponTexture", LOOKUP_WPN_DESC) > 0) {
            return MatchPlan.miss("shaderlib-already-patched");
        }
        if (collectOpcodes(getWpn, ARETURN).isEmpty()) {
            return MatchPlan.miss("shaderlib-no-areturn");
        }
        return MatchPlan.hit(GET_WEAPON_TEX_NAME, GET_WEAPON_TEX_DESC);
    }

    private static void applyShaderLib(ClassNode cn) {
        MethodNode getWpn = findMethod(cn, GET_WEAPON_TEX_NAME, GET_WEAPON_TEX_DESC);
        MethodNode ovd = findMethod(cn, OVERRIDE_WEAPON_TEX_NAME, OVERRIDE_WEAPON_TEX_DESC);
        if (getWpn == null || ovd == null) {
            return;
        }
        if (countRuntimeCalls(getWpn, "lookupWeaponTexture", LOOKUP_WPN_DESC) > 0) {
            return;
        }

        List<AbstractInsnNode> returns = collectOpcodes(getWpn, ARETURN);
        for (AbstractInsnNode ret : returns) {
            InsnList store = new InsnList();
            store.add(new InsnNode(DUP));
            store.add(new VarInsnNode(ALOAD, 0));
            store.add(new VarInsnNode(ALOAD, 1));
            store.add(new VarInsnNode(ALOAD, 2));
            store.add(new VarInsnNode(ILOAD, 3));
            store.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "storeWeaponTexture", STORE_WPN_DESC, false));
            getWpn.instructions.insertBefore(ret, store);
        }

        LabelNode missLabel = new LabelNode();
        InsnList lookup = new InsnList();
        lookup.add(new VarInsnNode(ALOAD, 0));
        lookup.add(new VarInsnNode(ALOAD, 1));
        lookup.add(new VarInsnNode(ALOAD, 2));
        lookup.add(new VarInsnNode(ILOAD, 3));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "lookupWeaponTexture", LOOKUP_WPN_DESC, false));
        lookup.add(new InsnNode(DUP));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "isCacheMiss", "(Ljava/lang/Object;)Z", false));
        lookup.add(new JumpInsnNode(IFNE, missLabel));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "unwrap", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        lookup.add(new TypeInsnNode(CHECKCAST, TEXTURE_ENTRY_CLASS));
        lookup.add(new InsnNode(ARETURN));
        lookup.add(missLabel);
        lookup.add(new InsnNode(POP));
        getWpn.instructions.insert(lookup);

        insertInvalidateAtEntry(ovd);
    }

    private static boolean verifyShaderLib(ClassNode cn) {
        MethodNode getWpn = findMethod(cn, GET_WEAPON_TEX_NAME, GET_WEAPON_TEX_DESC);
        MethodNode ovd = findMethod(cn, OVERRIDE_WEAPON_TEX_NAME, OVERRIDE_WEAPON_TEX_DESC);
        if (getWpn == null || ovd == null) {
            return false;
        }
        return countRuntimeCalls(getWpn, "lookupWeaponTexture", LOOKUP_WPN_DESC) == 1
                && countRuntimeCalls(getWpn, "unwrap", "(Ljava/lang/Object;)Ljava/lang/Object;") == 1
                && countRuntimeCalls(getWpn, "storeWeaponTexture", STORE_WPN_DESC) >= 1
                && countRuntimeCalls(ovd, "invalidateAll", "()V") == 1;
    }

    // ---- TextureData ----

    private static MatchPlan inspectTextureData(ClassNode cn) {
        MethodNode getTd = findMethod(cn, GET_TEX_DATA_NAME, GET_TEX_DATA_DESC);
        MethodNode unload = findMethod(cn, UNLOAD_PRELOAD_NAME, UNLOAD_PRELOAD_DESC);
        if (getTd == null || unload == null) {
            return MatchPlan.miss("texturedata-method-missing");
        }
        if ((getTd.access & ACC_STATIC) == 0 || (unload.access & ACC_STATIC) == 0) {
            return MatchPlan.miss("texturedata-method-not-static");
        }
        if (countRuntimeCalls(getTd, "lookupTextureData", LOOKUP_TD_DESC) > 0) {
            return MatchPlan.miss("texturedata-already-patched");
        }
        if (collectOpcodes(getTd, ARETURN).isEmpty()) {
            return MatchPlan.miss("texturedata-no-areturn");
        }
        return MatchPlan.hit(GET_TEX_DATA_NAME, GET_TEX_DATA_DESC);
    }

    private static void applyTextureData(ClassNode cn) {
        MethodNode getTd = findMethod(cn, GET_TEX_DATA_NAME, GET_TEX_DATA_DESC);
        MethodNode unload = findMethod(cn, UNLOAD_PRELOAD_NAME, UNLOAD_PRELOAD_DESC);
        if (getTd == null || unload == null) {
            return;
        }
        if (countRuntimeCalls(getTd, "lookupTextureData", LOOKUP_TD_DESC) > 0) {
            return;
        }

        List<AbstractInsnNode> returns = collectOpcodes(getTd, ARETURN);
        for (AbstractInsnNode ret : returns) {
            InsnList store = new InsnList();
            store.add(new InsnNode(DUP));
            store.add(new VarInsnNode(ALOAD, 0));
            store.add(new VarInsnNode(ALOAD, 1));
            store.add(new VarInsnNode(ALOAD, 2));
            store.add(new VarInsnNode(ILOAD, 3));
            store.add(new VarInsnNode(ALOAD, 4));
            store.add(new VarInsnNode(ILOAD, 5));
            store.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "storeTextureData", STORE_TD_DESC, false));
            getTd.instructions.insertBefore(ret, store);
        }

        LabelNode missLabel = new LabelNode();
        InsnList lookup = new InsnList();
        lookup.add(new VarInsnNode(ALOAD, 0));
        lookup.add(new VarInsnNode(ALOAD, 1));
        lookup.add(new VarInsnNode(ALOAD, 2));
        lookup.add(new VarInsnNode(ILOAD, 3));
        lookup.add(new VarInsnNode(ALOAD, 4));
        lookup.add(new VarInsnNode(ILOAD, 5));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "lookupTextureData", LOOKUP_TD_DESC, false));
        lookup.add(new InsnNode(DUP));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "isCacheMiss", "(Ljava/lang/Object;)Z", false));
        lookup.add(new JumpInsnNode(IFNE, missLabel));
        lookup.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "unwrap", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        lookup.add(new TypeInsnNode(CHECKCAST, TEXTURE_ENTRY_CLASS));
        lookup.add(new InsnNode(ARETURN));
        lookup.add(missLabel);
        lookup.add(new InsnNode(POP));
        getTd.instructions.insert(lookup);

        insertInvalidateAtEntry(unload);
        for (MethodNode m : cn.methods) {
            if (OPTIONAL_INVALIDATION_NAMES.contains(m . name)
                    && m.instructions != null
                    && m.instructions.size() > 0
                    && countRuntimeCalls(m, "invalidateAll", "()V") == 0) {
                insertInvalidateAtEntry(m);
            }
        }
    }

    private static boolean verifyTextureData(ClassNode cn) {
        MethodNode getTd = findMethod(cn, GET_TEX_DATA_NAME, GET_TEX_DATA_DESC);
        MethodNode unload = findMethod(cn, UNLOAD_PRELOAD_NAME, UNLOAD_PRELOAD_DESC);
        if (getTd == null || unload == null) {
            return false;
        }
        return countRuntimeCalls(getTd, "lookupTextureData", LOOKUP_TD_DESC) == 1
                && countRuntimeCalls(getTd, "unwrap", "(Ljava/lang/Object;)Ljava/lang/Object;") == 1
                && countRuntimeCalls(getTd, "storeTextureData", STORE_TD_DESC) >= 1
                && countRuntimeCalls(unload, "invalidateAll", "()V") == 1;
    }

    // ---- LightShader ----

    private static MatchPlan inspectLightShader(ClassNode cn) {
        MethodNode drawLights = findMethod(cn, DRAW_LIGHTS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawNormals = findMethod(cn, DRAW_NORMAL_MAPS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawSurfaces = findMethod(cn, DRAW_SURFACE_MAPS_NAME, VIEWPORT_VOID_DESC);
        if (drawLights == null || drawNormals == null || drawSurfaces == null) {
            return MatchPlan.miss("lightshader-method-missing");
        }
        if ((drawLights.access & ACC_STATIC) != 0
                || (drawNormals.access & ACC_STATIC) != 0
                || (drawSurfaces.access & ACC_STATIC) != 0) {
            return MatchPlan.miss("lightshader-method-static");
        }
        if (countRuntimeCalls(drawLights, "beginLightPass", "(Ljava/lang/Object;Ljava/lang/Object;)V") > 0) {
            return MatchPlan.miss("lightshader-already-patched");
        }
        if (findSortAnchor(drawNormals) == null) {
            return MatchPlan.miss("lightshader-normal-sort-anchor-missing");
        }
        if (findSortAnchor(drawSurfaces) == null) {
            return MatchPlan.miss("lightshader-surface-sort-anchor-missing");
        }
        return MatchPlan.hit(DRAW_LIGHTS_NAME, VIEWPORT_VOID_DESC);
    }

    private static void applyLightShader(ClassNode cn) {
        MethodNode drawLights = findMethod(cn, DRAW_LIGHTS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawNormals = findMethod(cn, DRAW_NORMAL_MAPS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawSurfaces = findMethod(cn, DRAW_SURFACE_MAPS_NAME, VIEWPORT_VOID_DESC);
        if (drawLights == null || drawNormals == null || drawSurfaces == null) {
            return;
        }
        if (countRuntimeCalls(drawLights, "beginLightPass", "(Ljava/lang/Object;Ljava/lang/Object;)V") > 0) {
            return;
        }
        SortAnchor normalAnchor = findSortAnchor(drawNormals);
        SortAnchor surfaceAnchor = findSortAnchor(drawSurfaces);
        if (normalAnchor == null || surfaceAnchor == null) {
            return;
        }

        // beginLightPass(this, viewport) at entry, endLightPass() before every RETURN
        InsnList begin = new InsnList();
        begin.add(new VarInsnNode(ALOAD, 0));
        begin.add(new VarInsnNode(ALOAD, 1));
        begin.add(new MethodInsnNode(
                INVOKESTATIC, RUNTIME_OWNER, "beginLightPass", "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
        drawLights.instructions.insert(begin);

        for (AbstractInsnNode ret : collectOpcodes(drawLights, RETURN)) {
            drawLights.instructions.insertBefore(ret, new MethodInsnNode(
                    INVOKESTATIC, RUNTIME_OWNER, "endLightPass", "()V", false));
        }

        replaceSortAnchor(drawNormals, normalAnchor, ICONST_0);
        replaceSortAnchor(drawSurfaces, surfaceAnchor, ICONST_1);
    }

    private static boolean verifyLightShader(ClassNode cn) {
        MethodNode drawLights = findMethod(cn, DRAW_LIGHTS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawNormals = findMethod(cn, DRAW_NORMAL_MAPS_NAME, VIEWPORT_VOID_DESC);
        MethodNode drawSurfaces = findMethod(cn, DRAW_SURFACE_MAPS_NAME, VIEWPORT_VOID_DESC);
        if (drawLights == null || drawNormals == null || drawSurfaces == null) {
            return false;
        }
        return countRuntimeCalls(drawLights, "beginLightPass", "(Ljava/lang/Object;Ljava/lang/Object;)V") == 1
                && countRuntimeCalls(drawLights, "endLightPass", "()V") >= 1
                && countRuntimeCalls(drawNormals, "prepareVisibleShips", PREPARE_VISIBLE_DESC) == 1
                && countRuntimeCalls(drawSurfaces, "prepareVisibleShips", PREPARE_VISIBLE_DESC) == 1;
    }

    private static void replaceSortAnchor(MethodNode method, SortAnchor anchor, int passOpcode) {
        InsnList replacement = new InsnList();
        replacement.add(new VarInsnNode(ALOAD, 1));
        replacement.add(new InsnNode(passOpcode));
        replacement.add(new MethodInsnNode(
                INVOKESTATIC, RUNTIME_OWNER, "prepareVisibleShips", PREPARE_VISIBLE_DESC, false));
        replacement.add(new VarInsnNode(ASTORE, anchor.shipsVar));
        method.instructions.insert(anchor.sortCall, replacement);
        method.instructions.remove(anchor.sortCall);
    }

    private static SortAnchor findSortAnchor(MethodNode method) {
        SortAnchor found = null;
        for (AbstractInsnNode n0 = method.instructions.getFirst(); n0 != null; n0 = n0.getNext()) {
            if (!(n0 instanceof VarInsnNode loadShips) || loadShips.getOpcode() != ALOAD) {
                continue;
            }
            AbstractInsnNode n1 = nextReal(n0);
            AbstractInsnNode n2 = nextReal(n1);
            if (!(n1 instanceof FieldInsnNode getCmp)
                    || getCmp.getOpcode() != GETSTATIC
                    || !SHADERLIB_CLASS.equals(getCmp.owner)
                    || !SHIP_DRAW_ORDER_NAME.equals(getCmp . name)
                    || !SHIP_DRAW_ORDER_DESC.equals(getCmp.desc)) {
                continue;
            }
            if (!(n2 instanceof MethodInsnNode sortCall)
                    || sortCall.getOpcode() != INVOKESTATIC
                    || !COLLECTIONS_OWNER.equals(sortCall.owner)
                    || !"sort".equals(sortCall . name)
                    || !SORT_DESC.equals(sortCall.desc)) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = new SortAnchor(loadShips.var, sortCall);
        }
        return found;
    }

    // ---- Helpers ----

    private static void insertInvalidateAtEntry(MethodNode m) {
        m.instructions.insert(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, "invalidateAll", "()V", false));
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) {
            if (name.equals(m . name) && desc.equals(m.desc) && m.instructions != null) {
                return m;
            }
        }
        return null;
    }

    private static List<AbstractInsnNode> collectOpcodes(MethodNode m, int opcode) {
        List<AbstractInsnNode> list = new ArrayList<>();
        for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() == opcode) {
                list.add(insn);
            }
        }
        return list;
    }

    private static int countRuntimeCalls(MethodNode m, String name, String desc) {
        int count = 0;
        for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == INVOKESTATIC
                    && RUNTIME_OWNER.equals(mi.owner)
                    && name.equals(mi . name)
                    && desc.equals(mi.desc)) {
                count++;
            }
        }
        return count;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode node) {
        if (node == null) {
            return null;
        }
        AbstractInsnNode cur = node.getNext();
        while (cur instanceof LineNumberNode || cur instanceof FrameNode || cur instanceof LabelNode) {
            cur = cur.getNext();
        }
        return cur;
    }

    private static final class SortAnchor {
        final int shipsVar;
        final MethodInsnNode sortCall;

        SortAnchor(int shipsVar, MethodInsnNode sortCall) {
            this.shipsVar = shipsVar;
            this.sortCall = sortCall;
        }
    }
}
