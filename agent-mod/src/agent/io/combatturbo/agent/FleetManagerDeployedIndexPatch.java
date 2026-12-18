package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

// RC8 iterator loops, with descriptors fixed to stable type names and obfuscated
// member/method names discovered from the code, never from the constant pool layout.
public final class FleetManagerDeployedIndexPatch extends ShapePatch implements SystemBridgePatch {
    static final String TARGET="com/fs/starfarer/combat/CombatFleetManager";
    static final String SHIP="com/fs/starfarer/combat/entities/Ship", 
        SET="java/util/Set", LHS="java/util/LinkedHashSet", IT="java/util/Iterator",
        IDX="io/combatturbo/agent/DeployedMemberIndexSet", OBJECT="Ljava/lang/Object;", SD="L"+SET+";";
    private final boolean workerSafe;
    public FleetManagerDeployedIndexPatch(){this(false);}
    public FleetManagerDeployedIndexPatch(boolean workerSafe) { super(TARGET,"fleet-manager-deployed-index","Cache deployed members by ship and wing identity"); this.workerSafe=workerSafe; }
    record Init(MethodNode method, TypeInsnNode allocation, MethodInsnNode ctor) {}
    record Sites(MethodNode ship, MethodNode wing, String member, String shipKey, String wingKey,
                 String field, String wingType, List<Init> inits) {}
    private static InsnNode op(int n){ return new InsnNode(n); }
    private static MethodInsnNode virtual(String owner,String name,String desc){
        return new MethodInsnNode(INVOKEVIRTUAL,owner,name,desc,false);
    }
    @Override void check(ClassNode n,boolean patched){ sites(n,patched); }
    private Sites sites(ClassNode n,boolean patched){
        if(patched){
            // A post-check validates the full rewritten stream against a fresh replay below.
            need(n.methods.stream().flatMap(m->ops(m).stream()).anyMatch(i->call(i,INVOKESTATIC,IDX,"newSet",workerSafe?"(Ljava/lang/Object;)"+SD:"()"+SD)),"missing indexed constructor");
            return null;
        }
        var getter=n.methods.stream().filter(m->m.name.equals("getDeployedFleetMember")
            &&m.desc.startsWith("(L"+SHIP+";)L"+TARGET+"$")).toList();
        need(getter.size()==1,"ship overload");
        var g=ops(getter.get(0)); String rd=getter.get(0).desc.substring(getter.get(0).desc.indexOf(')')+1);
        String o=rd.substring(1,rd.length()-1), dd="(L"+SHIP+";"+SD+")"+rd;
        need(g.size()==6&&v(g.get(0),ALOAD,0)&&v(g.get(1),ALOAD,1)&&v(g.get(2),ALOAD,0)
            &&f(g.get(3),GETFIELD,TARGET,null,SD)&&g.get(4) instanceof MethodInsnNode c
            &&call(c,INVOKEVIRTUAL,TARGET,c.name,dd)&&g.get(5).getOpcode()==ARETURN,"ship delegation");
        String field=((FieldInsnNode)g.get(3)).name;
        var s=method(n,((MethodInsnNode)g.get(4)).name,dd);

        var a=ops(s);
        need(a.size()==33&&a.get(19) instanceof MethodInsnNode,"ship lookup structure");
        var wc=(MethodInsnNode)a.get(19);
        need(wc.desc.startsWith("()L")&&wc.desc.endsWith(";")&&wc.desc.indexOf(';')==wc.desc.length()-1,"wing descriptor");
        String wing=wc.desc.substring(3,wc.desc.length()-1);
        var w=method(n,"getDeployedFleetMember","(L"+wing+";)"+rd);
        need((s.access&(ACC_PRIVATE|ACC_STATIC))==ACC_PRIVATE&&(w.access&ACC_STATIC)==0
            &&s.tryCatchBlocks.isEmpty()&&w.tryCatchBlocks.isEmpty(),"lookup access and exception shape");
        var b=ops(w);
        need(b.size()==20,"wing lookup size");
        need(v(a.get(0),ALOAD,1)&&jumps(a.get(1),IFNONNULL,a.get(4))&&endsNull(a,2)
            &&v(a.get(4),ALOAD,2)&&v(b.get(0),ALOAD,0)&&f(b.get(1),GETFIELD,TARGET,field,SD),"lookup inputs");
        int sm=loop(a,5,o,28), wm=loop(b,2,o,15);
        need(v(a.get(12),ALOAD,sm)&&f(a.get(13),GETFIELD,o,null,"L"+SHIP+";")&&v(a.get(14),ALOAD,1)
            &&jumps(a.get(15),IF_ACMPNE,a.get(18))&&returns(a,16,sm)
            &&v(a.get(18),ALOAD,1)&&call(a.get(19),INVOKEVIRTUAL,SHIP,"getWing","()L"+wing+";")
            &&jumps(a.get(20),IFNULL,a.get(28))&&v(a.get(21),ALOAD,1)
            &&call(a.get(22),INVOKEVIRTUAL,SHIP,"getWing","()L"+wing+";"),"ship and wing identity branches");
        need(v(a.get(23),ALOAD,sm)&&f(a.get(24),GETFIELD,o,null,"L"+wing+";") &&
            jumps(a.get(25),IF_ACMPNE,a.get(28))&&returns(a,26,sm),"wing identity branch");
        String sk=((FieldInsnNode)a.get(13)).name,wk=((FieldInsnNode)a.get(24)).name;
        need(v(b.get(9),ALOAD,1)&&v(b.get(10),ALOAD,wm)&&f(b.get(11),GETFIELD,o,wk,"L"+wing+";")
            &&jumps(b.get(12),IF_ACMPNE,b.get(15))&&returns(b,13,wm),"direct wing identity branch");
        need(n.fields.stream().filter(x->x.name.equals(field)&&x.desc.equals(SD)&&(x.access&ACC_STATIC)==0).count()==1,"set field");
        List<Init> inits=new ArrayList<>();
        for(var m:n.methods){
            var code=ops(m);
            for(int k=0;k<code.size();k++)if(f(code.get(k),PUTFIELD,TARGET,field,SD)){
                need(m.name.equals("<init>")&&k>=4&&v(code.get(k-4),ALOAD,0)&&type(code.get(k-3),NEW,LHS)
                    &&code.get(k-2).getOpcode()==DUP&&call(code.get(k-1),INVOKESPECIAL,LHS,"<init>","()V"),"set initialization");
                inits.add(new Init(m,(TypeInsnNode)code.get(k-3),(MethodInsnNode)code.get(k-1)));
            }
        }
        need(!inits.isEmpty(),"no set initializations");
        return new Sites(s,w,o,sk,wk,field,wing,inits);
    }
    private static boolean returns(List<AbstractInsnNode>a,int k,int v){ return v(a.get(k),ALOAD,v)&&a.get(k+1).getOpcode()==ARETURN; }
    private static boolean endsNull(List<AbstractInsnNode>a,int k){return a.get(k).getOpcode()==ACONST_NULL&&a.get(k+1).getOpcode()==ARETURN;}
    private static int loop(List<AbstractInsnNode>a,int k,String member,int test){
        need(call(a.get(k),INVOKEINTERFACE,SET,"iterator","()Ljava/util/Iterator;"),"iterator");
        int it=slot(a.get(k+1),ASTORE);
        need(jumps(a.get(k+2),GOTO,a.get(test))&&v(a.get(k+3),ALOAD,it)
            &&call(a.get(k+4),INVOKEINTERFACE,IT,"next","()"+OBJECT)&&type(a.get(k+5),CHECKCAST,member)
            &&v(a.get(test),ALOAD,it)&&call(a.get(test+1),INVOKEINTERFACE,IT,"hasNext","()Z")
            &&jumps(a.get(test+2),IFNE,a.get(k+3))&&endsNull(a,test+3),"identity iterator loop");
        return slot(a.get(k+6),ASTORE);
    }
    @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan){
        try {
            need(loader!=null,"missing loader for Ship.getWing dependency");
            var x=sites(input,false);
            var ship=AiThreatEvalFastloopPatch.dependency(loader,SHIP);
            var getter=method(ship,"getWing","()L"+x.wingType+";");
            var a=ops(getter);
            need((getter.access&(ACC_STATIC|ACC_SYNCHRONIZED|ACC_NATIVE|ACC_ABSTRACT))==0&&getter.tryCatchBlocks.isEmpty()
                &&a.size()==3&&v(a.get(0),ALOAD,0)&&f(a.get(1),GETFIELD,SHIP,null,"L"+x.wingType+";")
                &&a.get(2).getOpcode()==ARETURN,"Ship.getWing must be a pure field getter");
            var field=(FieldInsnNode)a.get(1);
            need(ship.fields.stream().filter(k->k.name.equals(field.name)&&k.desc.equals(field.desc)
                &&(k.access&(ACC_STATIC|ACC_VOLATILE))==0).count()==1,"Ship.getWing field not plain instance state");
            return plan;
        }catch(Exception e){return MatchPlan.miss(id+": "+e.getMessage());}
    }

    @Override public void apply(ClassNode n,MatchPlan plan){
        var x=sites(n,false);
        for(var i:x.inits){
            var code=i.method.instructions;
            code.remove(real(i.allocation.getNext()));
            code.remove(i.allocation);
            if(workerSafe)code.insertBefore(i.ctor,ld(0));
            code.set(i.ctor,new MethodInsnNode(INVOKESTATIC,IDX,"newSet",workerSafe?"(Ljava/lang/Object;)"+SD:"()"+SD,false));
        }
        // Lock readers and actual field-touching owner methods (including writers and iterator traversal).
        if(workerSafe)for(var method:n.methods)if(needsMonitor(x,method))method.access|=ACC_SYNCHRONIZED;
        prefix(x,x.ship,true);
        prefix(x,x.wing,false);
    }
    private void prefix(Sites x,MethodNode m,boolean ship){
        int index=m.maxLocals, iterator=index+1, member=index+2, shipHit=index+3, wingHit=index+4;
        var original=ship?ops(m):List.<AbstractInsnNode>of();
        var slow=new LabelNode();var ready=new LabelNode();var scan=new LabelNode();var done=new LabelNode();
        var p=new InsnList();
        if(ship) {
            // Only the exact RC8 Ship is known to have a side-effect-free getWing().
            p.add(seq(ld(1),new JumpInsnNode(IFNULL,slow),ld(1),virtual("java/lang/Object","getClass","()Ljava/lang/Class;"),
                new LdcInsnNode(org.objectweb.asm.Type.getObjectType(SHIP)),new JumpInsnNode(IF_ACMPNE,slow),ld(2)));
        }else p.add(seq(ld(0),fld(GETFIELD,TARGET,x.field,SD)));
        p.add(seq(new VarInsnNode(ASTORE,index),ld(index),new TypeInsnNode(INSTANCEOF,IDX),new JumpInsnNode(IFEQ,slow),
            ld(index),new TypeInsnNode(CHECKCAST,IDX),new VarInsnNode(ASTORE,index),
            ld(index),virtual(IDX,"needsRebuild","()Z"),new JumpInsnNode(IFEQ,ready),
            ld(index),virtual(IDX,"beginRebuild","()V"),ld(index),virtual(IDX,"iterator","()Ljava/util/Iterator;"),new VarInsnNode(ASTORE,iterator),
            scan,ld(iterator),iface(IT,"hasNext","()Z"),new JumpInsnNode(IFEQ,done),
            ld(iterator),iface(IT,"next","()"+OBJECT),new VarInsnNode(ASTORE,member),
            ld(member),new TypeInsnNode(INSTANCEOF,x.member),new JumpInsnNode(IFEQ,slow),
            ld(member),new TypeInsnNode(CHECKCAST,x.member),new VarInsnNode(ASTORE,member),
            ld(index),ld(member),ld(member),fld(GETFIELD,x.member,x.shipKey,"L"+SHIP+";"),
            ld(member),fld(GETFIELD,x.member,x.wingKey,"L"+x.wingType+";"),
            virtual(IDX,"indexEntry","("+OBJECT+OBJECT+OBJECT+")V"),new JumpInsnNode(GOTO,scan),
            done,ld(index),virtual(IDX,"finishRebuild","()V"),ready));
        if(ship){
            var returnShip=new LabelNode();var returnWing=new LabelNode();var noWing=new LabelNode();
            p.add(seq(ld(index),ld(1),virtual(IDX,"lookupShip","("+OBJECT+")"+OBJECT),new VarInsnNode(ASTORE,shipHit),
                ld(1),virtual(SHIP,"getWing","()L"+x.wingType+";"),new VarInsnNode(ASTORE,wingHit),ld(wingHit),new JumpInsnNode(IFNULL,returnShip),
                ld(index),ld(wingHit),virtual(IDX,"lookupWing","("+OBJECT+")"+OBJECT),new VarInsnNode(ASTORE,wingHit),
                ld(shipHit),new JumpInsnNode(IFNULL,returnWing),ld(wingHit),new JumpInsnNode(IFNULL,returnShip),
                ld(shipHit),ld(wingHit),new JumpInsnNode(IF_ACMPNE,slow),
                returnShip,ld(shipHit),new JumpInsnNode(GOTO,noWing),returnWing,ld(wingHit),noWing));
        }else p.add(seq(ld(index),ld(1),virtual(IDX,"lookupWing","("+OBJECT+")"+OBJECT)));
        p.add(seq(new TypeInsnNode(CHECKCAST,x.member),op(ARETURN),slow));
        if(ship) appendOrdinaryFallback(x,m,p,original,index+5,index+6);
        m.instructions.insert(p);
    }
    private void appendOrdinaryFallback(Sites x,MethodNode m,InsnList prefix,List<AbstractInsnNode> a,int mode,int cached){
        var start=new LabelNode();var ordinary=new LabelNode();
        // Custom collections may run callbacks during iteration, and custom Ship
        // methods can have side effects. Both retain the exact original getter path.
        prefix.add(seq(op(ICONST_0),new VarInsnNode(ISTORE,mode),op(ACONST_NULL),new VarInsnNode(ASTORE,cached),
            ld(1),new JumpInsnNode(IFNULL,start),ld(2),new JumpInsnNode(IFNULL,start),
            ld(1),virtual("java/lang/Object","getClass","()Ljava/lang/Class;"),
            new LdcInsnNode(org.objectweb.asm.Type.getObjectType(SHIP)),new JumpInsnNode(IF_ACMPNE,start)));
        for(String set:List.of(LHS,"java/util/HashSet",IDX)){
            prefix.add(seq(ld(2),virtual("java/lang/Object","getClass","()Ljava/lang/Class;"),
                new LdcInsnNode(org.objectweb.asm.Type.getObjectType(set)),new JumpInsnNode(IF_ACMPEQ,ordinary)));
        }
        prefix.add(seq(new JumpInsnNode(GOTO,start),ordinary,op(ICONST_1),new VarInsnNode(ISTORE,mode),start));
        var originalGetter=new LabelNode();var cachedValue=new LabelNode();var compare=new LabelNode();
        var loopTest=((JumpInsnNode)a.get(20)).label;
        m.instructions.insertBefore(a.get(18),seq(new VarInsnNode(ILOAD,mode),new JumpInsnNode(IFEQ,originalGetter),
            new VarInsnNode(ILOAD,mode),op(ICONST_2),new JumpInsnNode(IF_ICMPEQ,cachedValue),
            ld(1),virtual(SHIP,"getWing","()L"+x.wingType+";"),new VarInsnNode(ASTORE,cached),
            op(ICONST_2),new VarInsnNode(ISTORE,mode),cachedValue,ld(cached),new JumpInsnNode(IFNULL,loopTest),
            ld(cached),new JumpInsnNode(GOTO,compare),originalGetter));
        m.instructions.insertBefore(a.get(23),compare);
    }
    static boolean needsMonitor(Sites x,MethodNode m){
        return m==x.ship||m==x.wing||(!m.name.startsWith("<")&&(m.access&ACC_STATIC)==0&&
            ops(m).stream().anyMatch(i->f(i,GETFIELD,TARGET,x.field,SD)));
    }
    @Override int expectedMethodAccess(ClassNode owner,MethodNode m){
        if(!workerSafe)return m.access;
        var x=sites(owner,false);
        return needsMonitor(x,m) ? m.access|ACC_SYNCHRONIZED : m.access;
    }
    @Override public boolean postVerify(ClassNode before,ClassNode after){
        if(!super.postVerify(before,after))return false;
        try{
            var expected=new ClassNode();
            before.accept(expected);
            var sites=sites(expected,false);
            apply(expected,MatchPlan.hit(id(),"verify"));
            Set<MethodNode> changed=new HashSet<>(List.of(sites.ship,sites.wing));
            for(var i:sites.inits)changed.add(i.method);
            for(int k=0;k<expected.methods.size();k++){
                var method=expected.methods.get(k);
                if(changed.contains(method)&&(method.access!=after.methods.get(k).access||!code(method).equals(code(after.methods.get(k)))))return false;
            }
            return true;
        }catch(Drift|IndexOutOfBoundsException e){ return false; }
    }
    private static List<String> code(MethodNode m) {
        // Constructor code contains constants and switches, unlike the two lookup methods.
        var a=ops(m);var out=new ArrayList<String>();
        for(var i:a){
            String s=""+i.getOpcode();
            if(i instanceof VarInsnNode x)s+=":"+x.var;
            else if(i instanceof FieldInsnNode x)s+=":"+x.owner+":"+x.name+":"+x.desc;
            else if(i instanceof MethodInsnNode x)s+=":"+x.owner+":"+x.name+":"+x.desc+":"+x.itf;
            else if(i instanceof TypeInsnNode x)s+=":"+x.desc;
            else if(i instanceof JumpInsnNode x)s+=":"+a.indexOf(real(x.label));
            else if(i instanceof LdcInsnNode x)s+=":"+x.cst;
            else if(i instanceof IntInsnNode x)s+=":"+x.operand;
            out.add(s);
        }
        return out;
    }
}





