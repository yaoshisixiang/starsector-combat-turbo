package io.combatturbo.agent.campaign;

import io.combatturbo.agent.*;
import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class ReachCachePatch implements CombatPatch {
    static final String C="com/fs/starfarer/campaign/", E=C+"econ/Economy", M=C+"econ/Market", R=C+"econ/reach/ReachEconomy";
    static final String H="io/combatturbo/agent/campaign/ReachIndexState", RD="L"+R+";";
    static final String P="io$ct$reach", EXP=P+"Exposed", BUCKET=P+"BucketExposed", STATE=P+"State", EPOCH=P+"Epoch";
    static final String LOOKUP=P+"Lookup", LOOKUP_DESC="(Ljava/lang/String;)Lcom/fs/starfarer/api/campaign/econ/MarketAPI;";
    static final String LOC="Lcom/fs/starfarer/api/campaign/LocationAPI;", ENT="Lcom/fs/starfarer/api/campaign/SectorEntityToken;";
    static final Map<String,String> BASE=Map.of(
        E,"02F8678A9C1343537844BA08BB7E52297AD07275910564C880B7D6022A94D3ED",
        R,"EFC65E20237C643186C89ABFF2434D0E6E96DEBD1A4E6030FF135D7A0DE6C7B5",
        M,"E56481ADC08CDF13A6B0452DF270910FB094AC15292BFA44E4BDC119A067EF14",
        C+"BaseCampaignEntity","EDE78D287EFCF5E7266F15EBF15F1C7FFE864B5DA1A11984755E46702D532ED1",
        C+"BaseLocation","63EC74432468CE2725A6734047DD1F6BE5B29FE8231C2836156E772A8AE4FF47",
        C+"StarSystem","DC0A1FE5B615DE0D70F25A50018B1BBB14FDC4F9E46723BF52F6D3C5BECB8829",
        C+"Hyperspace","4998D6210B5DDB688FB9D287DFD43A254068A2BF99AC61C3950A799610F33BB4",
        "com/fs/starfarer/api/util/ListMap","B668CC131BD4B8FF6365A9B6FE34B1F6217F254F8F6770D2BEC0E3FEF0EBA842");
    public String id(){return "campaign-reach-economy-cache";}
    public String description(){return "Reuse unchanged ReachEconomy indexes; preserve original rebuild on mutation, exposure, or unknown input";}
    public boolean defaultEnabled(){return false;}
    public boolean targetCandidateFilter(String n){return E.equals(n)||R.equals(n)||M.equals(n);}
    static MethodNode method(ClassNode c,String n,String d){return c.methods.stream().filter(m->m.name.equals(n)&&m.desc.equals(d)).findFirst().orElseThrow();}
    static List<AbstractInsnNode> ops(MethodNode m){return Arrays.stream(m.instructions.toArray()).filter(x->x.getOpcode()>=0).toList();}
    static boolean call(AbstractInsnNode a,String owner,String name,String desc){return a instanceof MethodInsnNode m&&m.owner.equals(owner)&&m.name.equals(name)&&m.desc.equals(desc);}
    static boolean field(AbstractInsnNode a,int op,String owner,String name,String desc){return a instanceof FieldInsnNode f&&f.getOpcode()==op&&f.owner.equals(owner)&&f.name.equals(name)&&f.desc.equals(desc);}
    static boolean load0(AbstractInsnNode a){return a instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==0;}
    static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Reach shape mismatch");}
    static List<AbstractInsnNode> prefix(ClassNode n) {
        var m=method(n,"advance","(F)V");
        // Preserve stack-neutral, straight-line entry probes. Reject branches, game
        // field mutations, argument stores, and any unknown instructions before DEBUG.
        var all=ops(m); int k=0;
        while(k<all.size() && all.get(k).getOpcode()!=ICONST_0){
            var op=all.get(k++);
            if(op.getOpcode()==NOP)continue;
            require(op instanceof MethodInsnNode && op.getOpcode()==INVOKESTATIC);
            var probe=(MethodInsnNode)op;
            if(probe.desc.equals("()V"))continue; // e.g. CampaignHooks.onEconomyEnter()
            require(call(probe,"java/lang/System","nanoTime","()J") && k<all.size());
            var consume=all.get(k++);
            require(consume.getOpcode()==POP2 || consume instanceof VarInsnNode v && v.getOpcode()==LSTORE && v.var>=2);
        }
        var a=all.subList(k,all.size());
        require(m.tryCatchBlocks.isEmpty()&&a.size()>=9&&a.get(0).getOpcode()==ICONST_0&&field(a.get(1),PUTSTATIC,E,"DEBUG","Z")
            &&load0(a.get(2))&&field(a.get(3),GETFIELD,E,"econ",RD)&&a.get(4).getOpcode()==ICONST_1
            &&a.get(5).getOpcode()==INVOKEVIRTUAL&&call(a.get(5),R,"setLocationCacheNeedsUpdate","(Z)V")
            &&load0(a.get(6))&&field(a.get(7),GETFIELD,E,"econ",RD)
            &&a.get(8).getOpcode()==INVOKEVIRTUAL&&call(a.get(8),R,"updateLocationMap","()V"));
        for(var i=a.get(2);i!=a.get(8);i=i.getNext())require(!(i instanceof FrameNode));
        require(a.stream().filter(i->call(i,R,"updateLocationMap","()V")).count()==1 &&
                a.stream().filter(i->call(i,R,"setLocationCacheNeedsUpdate","(Z)V")).count()==1);
        return a;
    }
    static AbstractInsnNode lookupShape(ClassNode n) {
        var m=method(n,"getMarket",LOOKUP_DESC);
        var a=ops(m);
        require(m.tryCatchBlocks.isEmpty()&&a.size()==7&&load0(a.get(0))&&field(a.get(1),GETFIELD,E,"econ",RD)
            &&call(a.get(2),R,"getIdToMarket","()Ljava/util/LinkedHashMap;")
            &&a.get(3) instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==1
            &&call(a.get(4),"java/util/LinkedHashMap","get","(Ljava/lang/Object;)Ljava/lang/Object;")
            &&a.get(5) instanceof TypeInsnNode t&&t.getOpcode()==CHECKCAST&&t.desc.equals("com/fs/starfarer/api/campaign/econ/MarketAPI")
            &&a.get(6).getOpcode()==ARETURN);
        return a.get(0);
    }
    static InsnList bump() {
        var l=new InsnList();
        l.add(new VarInsnNode(ALOAD,0));l.add(new InsnNode(DUP));
        l.add(f(GETFIELD,EPOCH,"J"));l.add(new InsnNode(LCONST_1));l.add(new InsnNode(LADD));l.add(f(PUTFIELD,EPOCH,"J"));
        return l;
    }
    static AbstractInsnNode beforeClear(ClassNode n) {
        var a=ops(method(n,"updateLocationMap","()V"));
        var hits=a.stream().filter(i->call(i,"com/fs/starfarer/api/util/ListMap","clear","()V")).toList();
        require(hits.size()==1);
        int k=a.indexOf(hits.get(0));
        require(load0(a.get(k-2))&&field(a.get(k-1),GETFIELD,R,"locationToMarket","Lcom/fs/starfarer/api/util/ListMap;"));
        return a.get(k-2);
    }
    static AbstractInsnNode ret(MethodNode m) {
        var a=ops(m).stream().filter(i->i.getOpcode()==ARETURN).toList();
        require(a.size()==1);
        return a.get(0);
    }
    static AbstractInsnNode bucketRet(MethodNode m) {
        var a=ops(m);
        var x=a.stream().filter(i->call(i,"com/fs/starfarer/api/util/ListMap","getList","(Ljava/lang/String;)Ljava/util/List;")).toList();
        require(x.size()==1);
        int k=a.indexOf(x.get(0));
        require(a.get(k+1).getOpcode()==ARETURN);
        return a.get(k+1);
    }
    public MatchPlan inspect(ClassNode n) {
        try {
            require(n.fields.stream().noneMatch(f->f.name.startsWith(P)));
            switch(n.name){
                case E -> {prefix(n); lookupShape(n);}
                case R -> {beforeClear(n); ret(method(n,"getIdToMarket","()Ljava/util/LinkedHashMap;")); bucketRet(method(n,"getMarkets","("+LOC+")Ljava/util/List;"));}
                case M -> {
                    for(var k:List.of("setId","setPrimaryEntity")) {
                        var a=ops(method(n,k,k.equals("setId")?"(Ljava/lang/String;)V":"("+ENT+")V"));
                        String d=k.equals("setId")?"Ljava/lang/String;":ENT;
                        require(load0(a.get(0))&&field(a.get(2),PUTFIELD,M,k.equals("setId")?"id":"primaryEntity",d));
                    }
                }
                default -> throw new IllegalArgumentException();
            }
            return MatchPlan.hit(n.name,"");
        } catch(RuntimeException e){return MatchPlan.miss("Reach: expected RC8 indexing shape not found");}
    }
    public MatchPlan inspectDependencies(ClassLoader loader,ClassNode n,MatchPlan p){
        if (io.combatturbo.agent.VersionProfile.current().isRc10()) return MatchPlan.miss("RC10 opt-in not ported");
        
        try {
            require(loader==ClassLoader.getSystemClassLoader()&&Class.forName(H.replace('/','.'),false,loader)==ReachIndexState.class);
            for(var e:BASE.entrySet())try(var in=loader.getResourceAsStream(e.getKey()+".class")){
                require(in!=null&&HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes())).equals(e.getValue()));
            }
            return p;
        } catch(Exception|LinkageError e){return MatchPlan.miss("Reach: unsupported RC8 resource set or bridge visibility");}
    }
    static FieldInsnNode f(int op,String name,String desc){return new FieldInsnNode(op,R,name,desc);}
    static InsnList exposure(String target){
        var l=new InsnList();
        if(EXP.equals(target)){
            var seen=new LabelNode();l.add(new VarInsnNode(ALOAD,0));l.add(f(GETFIELD,EXP,"Z"));
            l.add(new JumpInsnNode(IFNE,seen));l.add(new MethodInsnNode(INVOKESTATIC,H,"idMapExposed","()V",false));l.add(seen);
        }
        l.add(new VarInsnNode(ALOAD,0));l.add(new InsnNode(ICONST_1));l.add(f(PUTFIELD,target,"Z"));
        l.add(new VarInsnNode(ALOAD,0));l.add(new InsnNode(ACONST_NULL));l.add(f(PUTFIELD,STATE,"Ljava/lang/Object;"));
        return l;
    }
    static InsnList econRef(){
        var l=new InsnList();l.add(new VarInsnNode(ALOAD,0));l.add(new FieldInsnNode(GETFIELD,E,"econ",RD));return l;
    }
    public void apply(ClassNode n,MatchPlan p){
        switch(n.name){
            case E -> {
                var a=prefix(n);var m=method(n,"advance","(F)V");var done=new LabelNode();
                int saved=m.maxLocals++; // retain the specific Reach object checked, not another index instance
                var gate=econRef();gate.add(new InsnNode(DUP));gate.add(new VarInsnNode(ASTORE,saved));
                gate.add(new MethodInsnNode(INVOKESTATIC,H,"reuse","(Ljava/lang/Object;)Z",false));gate.add(new JumpInsnNode(IFNE,done));
                m.instructions.insertBefore(a.get(2),gate);
                var end=new InsnList();end.add(new VarInsnNode(ALOAD,saved));
                end.add(new MethodInsnNode(INVOKESTATIC,H,"capture","(Ljava/lang/Object;)V",false));end.add(done);
                m.instructions.insert(a.get(8),end);
                // The concrete Economy.getMarket returns only the value, never the live backing Map.
                // Give it a non-exposing route without requiring that Reach also transformed successfully.
                var lookup=method(n,"getMarket",LOOKUP_DESC);
                var entry=lookupShape(n);var fallback=new LabelNode();var fast=econRef();
                fast.add(new MethodInsnNode(INVOKESTATIC,H,"hasValueLookup","(Ljava/lang/Object;)Z",false));
                fast.add(new JumpInsnNode(IFEQ,fallback));fast.add(econRef());fast.add(new VarInsnNode(ALOAD,1));
                fast.add(new MethodInsnNode(INVOKEVIRTUAL,R,LOOKUP,LOOKUP_DESC,false));fast.add(new InsnNode(ARETURN));fast.add(fallback);
                lookup.instructions.insertBefore(entry,fast);
            }
            case R -> {
                int flags=ACC_PRIVATE|ACC_TRANSIENT|ACC_SYNTHETIC;
                n.fields.add(new FieldNode(flags,EXP,"Z",null,null));n.fields.add(new FieldNode(flags,STATE,"Ljava/lang/Object;",null,null));
                n.fields.add(new FieldNode(flags,EPOCH,"J",null,null));
                n.fields.add(new FieldNode(flags,BUCKET,"Z",null,null));
                var u=method(n,"updateLocationMap","()V");
                var rebuild=bump();
                // Keep both exposure latches until the ReachEconomy dies.
                // RC8 rebuild clears the existing id map; it does not revoke references.
                u.instructions.insertBefore(beforeClear(n),rebuild);
                String market="(Lcom/fs/starfarer/api/campaign/econ/MarketAPI;)V";
                method(n,"addMarket",market).instructions.insert(bump());
                method(n,"removeMarket",market).instructions.insert(bump());
                var lookup=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,LOOKUP,LOOKUP_DESC,null,null);
                var body=lookup.instructions;
                body.add(new VarInsnNode(ALOAD,0));body.add(new MethodInsnNode(INVOKEVIRTUAL,R,"updateLocationMap","()V",false));
                body.add(new VarInsnNode(ALOAD,0));body.add(f(GETFIELD,"idToMarket","Ljava/util/LinkedHashMap;"));body.add(new VarInsnNode(ALOAD,1));
                body.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/LinkedHashMap","get","(Ljava/lang/Object;)Ljava/lang/Object;",false));
                body.add(new TypeInsnNode(CHECKCAST,"com/fs/starfarer/api/campaign/econ/MarketAPI"));body.add(new InsnNode(ARETURN));
                n.methods.add(lookup);
                var i=method(n,"getIdToMarket","()Ljava/util/LinkedHashMap;");i.instructions.insertBefore(ret(i),exposure(EXP));
                var b=method(n,"getMarkets","("+LOC+")Ljava/util/List;");b.instructions.insertBefore(bucketRet(b),exposure(BUCKET));
            }
            case M -> {
                method(n,"setId","(Ljava/lang/String;)V").instructions.insert(new MethodInsnNode(INVOKESTATIC,H,"mutation","()V",false));
                method(n,"setPrimaryEntity","("+ENT+")V").instructions.insert(new MethodInsnNode(INVOKESTATIC,H,"mutation","()V",false));
            }
        }
    }
    public boolean postVerify(ClassNode n) {
        return switch(n.name) {
            case E -> {
                var a=ops(method(n,"advance","(F)V"));
                yield a.stream().filter(i->call(i,H,"reuse","(Ljava/lang/Object;)Z")||call(i,H,"capture","(Ljava/lang/Object;)V")).count()==2
                    &&a.stream().filter(i->call(i,R,"updateLocationMap","()V")||call(i,R,"setLocationCacheNeedsUpdate","(Z)V")).count()==2;
            }
            case R -> n.fields.stream().filter(f->f.name.startsWith(P)&&(f.access&(ACC_PRIVATE|ACC_TRANSIENT))==(ACC_PRIVATE|ACC_TRANSIENT)).count()==4
                && ops(method(n,"updateLocationMap","()V")).stream().noneMatch(i->field(i,PUTFIELD,R,BUCKET,"Z")||field(i,PUTFIELD,R,EXP,"Z"))
                && ops(method(n,"getIdToMarket","()Ljava/util/LinkedHashMap;")).stream().filter(i->call(i,H,"idMapExposed","()V")).count()==1;
            case M -> n.methods.stream().filter(m->m.name.equals("setId")||m.name.equals("setPrimaryEntity"))
                .filter(m->call(ops(m).get(0),H,"mutation","()V")).count()==2;
            default -> false;
        };
    }
}



