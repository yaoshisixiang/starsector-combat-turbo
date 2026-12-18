package io.combatturbo.agent.render;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Both effects can be enabled independently. Their identical Mod barriers are inserted once even
 * when both are enabled; each patch still gets its own verified ownership mark. */
public final class Wave5Render {
    private Wave5Render(){}
    public static List<CombatPatch> patches(){return List.of(new Guarded(new SpriteBatchPatch()),new Guarded(new EngineFlameBatchPatch()));}
    private static final String CUSTOM="com/fs/starfarer/combat/entities/CustomCombatEntity",
        EVERY="com/fs/starfarer/title/Object/L$Oo", BATCH="io/combatturbo/agent/render/RenderBatch",
        PLUG="com/fs/starfarer/api/combat/CombatLayeredRenderingPlugin", EFP="com/fs/starfarer/api/combat/EveryFrameCombatPlugin";
    private static boolean adapter(String n){return CUSTOM.equals(n)||EVERY.equals(n);}
    private static List<MethodNode> methods(ClassNode c){
        List<MethodNode> result=new ArrayList<>();
        for(var m:c.methods){
            if((CUSTOM.equals(c.name)&&m.name.equals("render")&&m.desc.equals("(Lcom/fs/starfarer/api/combat/CombatEngineLayers;Lcom/fs/starfarer/combat/CombatViewport;)V"))
             ||(EVERY.equals(c.name)&&m.desc.equals("(Lcom/fs/starfarer/api/combat/ViewportAPI;)V")&&(m.name.equals("new")||m.name.equals("o00000"))))result.add(m);
        }
        return result;
    }
    private static boolean shape(ClassNode c,boolean wrapped){
        List<MethodNode> ms=methods(c);
        if(ms.size()!=(EVERY.equals(c.name)?2:1))return false;
        for(var m:ms){
            List<String> calls=new ArrayList<>();int enter=0,exit=0,ret=0;
            for(var i:m.instructions){
                if(i.getOpcode()==RETURN)ret++;
                if(i instanceof MethodInsnNode x){
                    if(x.owner.equals(BATCH)){
                        if(x.name.equals("barrierBeforeOpaque")&&x.desc.equals("()V"))enter++;
                        else if(x.name.equals("barrierAfterOpaque")&&x.desc.equals("()V"))exit++;else return false;
                    }else if(x.owner.equals(PLUG)||x.owner.equals(EFP)){if(x.getOpcode()!=INVOKEINTERFACE)return false;calls.add(x.name);}
                }
            }
            List<String> expected=CUSTOM.equals(c.name)?List.of("getRenderRadius","render"):
                List.of(m.name.equals("new")?"renderInWorldCoords":"renderInUICoords");
            if(ret==0||!calls.equals(expected)||enter!=(wrapped?1:0)||exit!=(wrapped?2:0)||m.tryCatchBlocks.size()!=(wrapped?1:0))return false;
        }
        return true;
    }
    private static MethodInsnNode call(String name){return new MethodInsnNode(INVOKESTATIC,BATCH,name,"()V",false);}
    private static void wrap(MethodNode m){
        LabelNode start=new LabelNode(),end=new LabelNode(),normal=new LabelNode(),handler=new LabelNode();
        for(var i:m.instructions.toArray())if(i.getOpcode()==RETURN)m.instructions.set(i,new JumpInsnNode(GOTO,normal));
        var prologue=new InsnList();prologue.add(call("barrierBeforeOpaque"));prologue.add(start);m.instructions.insert(prologue);
        m.instructions.add(end);m.instructions.add(normal);m.instructions.add(call("barrierAfterOpaque"));m.instructions.add(new InsnNode(RETURN));
        m.instructions.add(handler);m.instructions.add(call("barrierAfterOpaque"));m.instructions.add(new InsnNode(ATHROW));
        m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
    }
    private static boolean previousRenderOwner(ClassNode c) {
        if(c.invisibleAnnotations!=null)for(var a:c.invisibleAnnotations)
            if(a.desc.equals("Lio/combatturbo/agent/Ownership;")&&a.values!=null&&a.values.size()==2&&a.values.get(1) instanceof List<?> list
                &&(list.contains("render-sprite-batch")||list.contains("render-engine-flame-batch")))return true;
        return false;
    }
    private record Guarded(CombatPatch body) implements CombatPatch {
        public String id(){return body.id();}public String description(){return body.description();}public boolean defaultEnabled(){return false;}
        public boolean targetCandidateFilter(String n){return CombatRenderPass.ENGINE.equals(n)||adapter(n)||body.targetCandidateFilter(n);}
        public MatchPlan inspect(ClassNode c){if(CombatRenderPass.ENGINE.equals(c.name))return CombatRenderPass.vanilla(c)||(previousRenderOwner(c)&&CombatRenderPass.wrapped(c))?MatchPlan.hit(id(),"RC8 authenticated particle corridors"):MatchPlan.miss("RC8 CombatEngine.render drift");if(!adapter(c.name))return body.inspect(c);
            return shape(c,false)||shape(c,true)?MatchPlan.hit(id(),"RC8 rendering callback boundary"):MatchPlan.miss("callback adapter drift");}
        public MatchPlan inspectDependencies(ClassLoader l,ClassNode c,MatchPlan p){
            if(l!=ClassLoader.getSystemClassLoader())return MatchPlan.miss("requires system loader bridge");
            return (CombatRenderPass.ENGINE.equals(c.name)||adapter(c.name))?p:body.inspectDependencies(l,c,p);
        }
        public void apply(ClassNode c,MatchPlan p){if(CombatRenderPass.ENGINE.equals(c.name)){if(!CombatRenderPass.wrapped(c))CombatRenderPass.instrument(c);return;}if(!adapter(c.name)){body.apply(c,p);return;}
            if(!shape(c,true))for(var m:methods(c))wrap(m);}
        public boolean postVerify(ClassNode c){return CombatRenderPass.ENGINE.equals(c.name)?CombatRenderPass.wrapped(c):adapter(c.name)?shape(c,true):body.postVerify(c);}
    }
}