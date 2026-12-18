package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Changes only the j precondition of RC8's combat-initiation loop. */
public final class FleetBroadphasePatch implements CombatPatch {
    private static final String OWNER = "com/fs/starfarer/campaign/BaseLocation";
    private static final String FLEET = "com/fs/starfarer/campaign/fleet/CampaignFleet";
    private static final String HOOK = "io/combatturbo/agent/campaign/FleetBroadphase";
    private static final String PLAN = "L" + HOOK + ";";
    private static final String DESC = "(FLcom/fs/starfarer/util/A/new;)V";
    private static final String BUILD = "(Ljava/util/List;)" + PLAN;
    private static final String NEXT = "(" + PLAN + "II)I";
    // Hash-pin bodies whose exact behavior allows omission of far, no-target, no-battle
    // iterations, especially canBeEngaged and the vanilla memory/location accessors.
    private static final Map<String,String> RC8 = Map.of(
        OWNER,"63ec74432468ce2725a6734047dd1f6be5b29fe8231c2836156e772a8ae4ff47",
        FLEET,"0d16b1e23a321d0647c9fd4a7a010170894a09298c17385775c21f91b333a5a9",
        "com/fs/starfarer/campaign/BaseCampaignEntity","ede78d287efcf5e7266f15ebf15f1c7ffe864b5da1a11984755e46702d532ed1",
        "com/fs/starfarer/campaign/rules/Memory","bcfd3404067ce0a14e4ba3eb162b0c685be6b92e94e3b83bb880b9604f0cfb18",
        "com/fs/starfarer/campaign/CampaignEngine","33f6b6b1f9fbaf5fd3056801ff9311a359915e8d6514e85daecd2d275a1ec23c",
        "com/fs/starfarer/prototype/Utils","95658716ae8ee194c9700a2ffdf84f9af400dbc40614a47c2885ae4d755cf579",
        "com/fs/starfarer/settings/StarfarerSettings","774cbd023c56f9469e7cac87d302c4850d7ac0e32808d3a702270418275f93a6");

    public String id() { return "campaign-fleet-broadphase"; }
    public String description() { return "Ordered RC8 same-location fleet spatial broadphase"; }
    public boolean defaultEnabled() { return false; }
    public boolean targetCandidateFilter(String name) { return OWNER.equals(name); }

    private record Shape(MethodNode method, AbstractInsnNode init, AbstractInsnNode guard,
                         AbstractInsnNode xorBody, AbstractInsnNode targetBody, AbstractInsnNode nearBody) {}
    private static AbstractInsnNode real(AbstractInsnNode n) {
        while (n != null && n.getOpcode() < 0) n = n.getNext();
        return n;
    }
    private static boolean v(AbstractInsnNode n,int op,int var) {
        return n instanceof VarInsnNode x && n.getOpcode() == op && x.var == var;
    }
    private static boolean c(AbstractInsnNode n,String owner,String name,String desc) {
        return n instanceof MethodInsnNode x && x.owner.equals(owner) && x.name.equals(name) && x.desc.equals(desc);
    }

    private static boolean loadLeft(AbstractInsnNode n) {
        if (n != null && n.getOpcode()==ACONST_NULL && real(n.getNext()) instanceof VarInsnNode i && i.getOpcode()==ASTORE) n=real(i.getNext());
        return v(n,ALOAD,9);
    }
    private static Shape shape(ClassNode node) {
        if (!OWNER.equals(node.name)) return null;
        var methods = StructuralMatcher.methods(node,DESC).stream().filter(m -> m.name.equals("advance")).toList();
        if (methods.size() != 1) return null;
        var m = methods.get(0);
        AbstractInsnNode init = null, guard = null, xor = null, target = null, near = null;
        boolean active = false;
        for (var n:m.instructions) {
            if (n instanceof LdcInsnNode l && "Checking combat initiation".equals(l.cst)) active = true;
            if (n instanceof LdcInsnNode l && "Checking station interaction".equals(l.cst)) active = false;
            if (!active) continue;
            if (v(n, ASTORE, 7)) {
                if (init != null) return null; init = n;
            }
            if (v(n, ILOAD, 10) && v(real(n.getNext()),ALOAD,7)) {
                var size = real(real(n.getNext()).getNext());
                if (c(size,"java/util/List","size","()I") &&
                    real(size.getNext()) instanceof JumpInsnNode j && j.getOpcode() == IF_ICMPLT &&
                    v(real(j.label),ALOAD,7)) {
                    if (guard != null) return null; guard = n;
                }
            }
            // RC8 pc 1212 fcmpg; 1213 ifge -> iinc j; 1216 fallthrough enters encounter logic.
            if (n.getOpcode()==FCMPG && real(n.getNext()) instanceof JumpInsnNode j && j.getOpcode()==IFGE &&
                real(j.label) instanceof IincInsnNode inc && inc.var==10 && inc.incr==1 &&
                loadLeft(real(j.getNext()))) {
                var left=real(j.getNext());
                if(left.getOpcode()==ACONST_NULL)left=real(real(left.getNext()).getNext());
                if(c(real(left.getNext()),FLEET,"getFaction","()Lcom/fs/starfarer/campaign/Faction;")){
                    if(near!=null)return null;
                    near=real(j.getNext());
                }
            }
            if (n.getOpcode() == IXOR && real(n.getNext()) instanceof JumpInsnNode j &&
                j.getOpcode() == IFEQ && xor == null && loadLeft(real(j.getNext()))) xor = real(j.getNext());
            if (c(n,FLEET,"getInteractionTarget","()Lcom/fs/starfarer/api/campaign/SectorEntityToken;") &&
                real(n.getNext()) instanceof VarInsnNode x && x.var == 11 &&
                real(x.getNext()) instanceof JumpInsnNode j && j.getOpcode() == IF_ACMPEQ &&
                loadLeft(real(j.label))) {
                if (target != null) return null; target = real(j.label);
            }
        }
        return init==null || guard==null || xor==null || target==null || near==null ? null : new Shape(m,init,guard,xor,target,near);
    }

    public MatchPlan inspect(ClassNode node) {
        return shape(node) == null ? MatchPlan.miss("RC8 combat loop anchors changed") : MatchPlan.hit("advance", DESC);
    }
    public MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan) {
        if (io.combatturbo.agent.VersionProfile.current().isRc10()) return MatchPlan.miss("RC10 opt-in not ported");
        
        try {
            if (loader != ClassLoader.getSystemClassLoader() || Class.forName(FleetBroadphase.class.getName(),false,loader) != FleetBroadphase.class)
                return MatchPlan.miss("agent runtime not visible");
            for (var e : RC8.entrySet()) {
                try (InputStream s = loader.getResourceAsStream(e.getKey()+".class")) {
                    if (s==null || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.readAllBytes())).equals(e.getValue()))
                        return MatchPlan.miss("RC8 dependency drift: "+e.getKey());
                }
            }
            return plan;
        } catch (Exception | LinkageError e) { return MatchPlan.miss("RC8 dependency check: " + e.getClass().getSimpleName()); }
    }

    private static InsnList ins(AbstractInsnNode... nodes) {
        var list=new InsnList();
        for(var x:nodes) list.add(x);
        return list;
    }
    private static MethodInsnNode hook(String n,String d) { return new MethodInsnNode(INVOKESTATIC,HOOK,n,d,false); }
    private static InsnList invalidate(int slot) { return ins(new InsnNode(ACONST_NULL),new VarInsnNode(ASTORE,slot)); }

    public void apply(ClassNode node,MatchPlan plan) {
        var s=Objects.requireNonNull(shape(node));
        var m=s.method;
        int g=m.maxLocals++;
        m.instructions.insert(s.init,ins(new VarInsnNode(ALOAD,7),hook("build",BUILD),new VarInsnNode(ASTORE,g)));
        m.instructions.insertBefore(s.guard,ins(new VarInsnNode(ALOAD,g),new VarInsnNode(ILOAD,8),
            new VarInsnNode(ILOAD,10),hook("next",NEXT),new VarInsnNode(ISTORE,10)));
        // Any opaque battle/AI/listener code can move fleets, reorder the live ArrayList,
        // change the fast-advance flag, or mutate any other observed state. Before entering
        // either branch, irrevocably switch this invocation to vanilla from its live cursor.
        m.instructions.insertBefore(s.xorBody,invalidate(g));
        m.instructions.insertBefore(s.targetBody,invalidate(g));
        m.instructions.insertBefore(s.nearBody,invalidate(g));
    }
    public boolean postVerify(ClassNode node) {
        var s=shape(node);
        if(s==null)return false;
        var build=real(real(s.init.getNext()).getNext());
        if(!(real(build.getNext()) instanceof VarInsnNode store)||store.getOpcode()!=ASTORE)return false;
        for(var site:List.of(s.xorBody,s.targetBody,s.nearBody))
            if(site.getOpcode()!=ACONST_NULL||!v(real(site.getNext()),ASTORE,store.var))return false;
        return
            StructuralMatcher.calls(s.method,INVOKESTATIC,HOOK,"build",BUILD)==1 &&
            StructuralMatcher.calls(s.method,INVOKESTATIC,HOOK,"next",NEXT)==1;
    }
}


