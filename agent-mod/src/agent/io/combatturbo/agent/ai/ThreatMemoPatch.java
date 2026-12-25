package io.combatturbo.agent.ai;
import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;
final class ThreatMemoPatch implements CombatPatch,Opcodes{
    static final String D="com/fs/starfarer/combat/ai/D",O=D+"$Oo",S=SharedStatePatches.SHIP,T="io/combatturbo/agent/ai/ThreatMemo",TD="L"+T+";", OD="L"+O+";",SD="L"+S+";",WR="("+SD+OD+")V",FIELD="$ctThreatMemo",OBJ="Ljava/lang/Object;",PUT="("+OBJ+OBJ+")"+OBJ;
    static String memo(){return EscortSnapshotPatch.rc()?"\u00d3O0000":"public";}static String wrap(){return EscortSnapshotPatch.rc()?"super":"o00000";}static String comp(){return EscortSnapshotPatch.rc()?"\u00d200000":"new";}
    public String id(){return "ai-threat-memo";}
    public String description(){return "Owner-scoped flat threat memo and bounded scratch";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String n){return D.equals(n)&&Boolean.parseBoolean(System.getProperty("combatturbo.ai.threatCache","true"));}
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p){
        if(l!=ClassLoader.getSystemClassLoader())return MatchPlan.miss("foreign loader");boolean newer=EscortSnapshotPatch.rc();
        try(var in=l.getResourceAsStream(O+".class")){if(in==null)return MatchPlan.miss("missing D$Oo");var r=new ClassNode();new ClassReader(in).accept(r,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            var expected=new HashSet<>(List.of((newer?"null":"ô00000")+SD,(newer?"class":"Õ00000")+"Z","Ô00000F","o00000F",(newer?"Ö00000":"return")+"F",(newer?"Ó00000":"Object")+"F","Ø00000F",(newer?"new":"Ò00000")+"F"));
            for(var f:r.fields)if((f.access&ACC_STATIC)==0&&(!expected.remove(f.name+f.desc)||(f.access&ACC_FINAL)!=0))return MatchPlan.miss("D$Oo field drift");
            if(!expected.isEmpty())return MatchPlan.miss("D$Oo fields missing");
            var ctor=ops(method(r,"<init>","()V"));if(ctor.size()!=24)return MatchPlan.miss("D$Oo default initializer drift");
            for(int i=2;i<23;i+=3){if(!(ctor.get(i+2) instanceof FieldInsnNode f)||!f.owner.equals(O)||f.getOpcode()!=PUTFIELD)return MatchPlan.miss("D$Oo initializer");
                var value=ctor.get(i+1);if(f.desc.equals("Z")?value.getOpcode()!=ICONST_1:f.name.equals(newer?"Ó00000":"Object")?!(value instanceof LdcInsnNode k&&Float.valueOf(1000f).equals(k.cst)):value.getOpcode()!=FCONST_0)return MatchPlan.miss("D$Oo non-stock initial value");}
            return p;
        }catch(Exception ex){return MatchPlan.miss("D$Oo unavailable: "+ex);}
    }
    static boolean map(AbstractInsnNode x){return x instanceof FieldInsnNode f&&f.owner.equals(D)&&f.name.equals(memo())&&f.desc.equals(MAP);}
    // A stock return must pop the profiler; its finally handler must pop and rethrow the same throwable.
    static boolean profileShape(MethodNode m){var o=ops(m);int pushes=0,pops=0,returns=0,rethrows=0;
        for(int i=0;i<o.size();i++){var x=o.get(i);if(x instanceof MethodInsnNode p&&p.owner.equals("com/fs/profiler/Profiler")){
            if(p.desc.equals("(Ljava/lang/String;)V"))pushes++;else if(p.desc.equals("()V"))pops++;else return false;}
            if(x.getOpcode()==RETURN){returns++;if(i<1||!(o.get(i-1) instanceof MethodInsnNode p)||!p.owner.equals("com/fs/profiler/Profiler")||!p.desc.equals("()V"))return false;}
            if(x.getOpcode()==ATHROW){rethrows++;if(i<3||!(o.get(i-1) instanceof VarInsnNode v)||v.getOpcode()!=ALOAD||!(o.get(i-3) instanceof VarInsnNode saved)||saved.getOpcode()!=ASTORE||saved.var!=v.var||!(o.get(i-2) instanceof MethodInsnNode p)||!p.owner.equals("com/fs/profiler/Profiler")||!p.desc.equals("()V"))return false;}
        }return pushes==1&&pops==5&&returns==4&&rethrows==1;
    }
    // Stock loop uses one output local from its constructor through the common join after the final flag read.
    private static JumpInsnNode scratchExit(MethodNode batch){
        var ops=ops(batch);int alloc=-1;
        for(int i=0;i<ops.size();i++)if(ops.get(i) instanceof TypeInsnNode t&&t.getOpcode()==NEW&&t.desc.equals(O)){
            if(alloc>=0)throw new IllegalStateException("ambiguous scratch");alloc=i;}
        if(alloc<0||!(ops.get(alloc+3) instanceof VarInsnNode v)||v.getOpcode()!=ASTORE||v.var!=11)
            throw new IllegalStateException("scratch local");
        JumpInsnNode exit=null;boolean passedFlag=false;
        for(int i=alloc+4;i<ops.size();i++){
            var ins=ops.get(i);if(exit!=null&&batch.instructions.indexOf(ins)>=batch.instructions.indexOf(exit.label))break;
            if(ins instanceof JumpInsnNode j){if(exit!=null||j.getOpcode()!=IFLE)throw new IllegalStateException("scratch exit");exit=j;}
            if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD&&f.owner.equals(O)&&f.desc.equals("Z"))passedFlag=true;
            if(ins instanceof VarInsnNode w&&w.getOpcode()==ASTORE&&w.var==11||ins.getOpcode()==RETURN||ins.getOpcode()==ATHROW
                ||ins instanceof TableSwitchInsnNode||ins instanceof LookupSwitchInsnNode)throw new IllegalStateException("scratch lifetime");
        }
        if(exit==null||!passedFlag)throw new IllegalStateException("scratch consumer");return exit;
    }
    private static InsnList releaseScratch(){var a=memoRef();a.add(var(ALOAD,11));a.add(invoke(INVOKEVIRTUAL,T,"releaseScratch","("+OBJ+")V"));return a;}
    public MatchPlan inspect(ClassNode n){try{
        if(!n.name.equals(D)||VersionProfile.current()==VersionProfile.UNKNOWN||n.fields.stream().anyMatch(f->f.name.equals(FIELD)))throw new IllegalStateException("profile");
        scratchExit(method(n,wrap(),"(F)V"));var o=ops(method(n,comp(),WR));int puts=0;for(int i=0;i<o.size();i++)if(call(o.get(i),"java/util/Map","put",PUT)){if(!map(o.get(i-3))||!(o.get(i-1) instanceof VarInsnNode v)||v.var!=2)throw new IllegalStateException("put origin");puts++;}
        var w=ops(method(n,wrap(),WR));if(puts!=4||!profileShape(method(n,comp(),WR))||w.stream().filter(ThreatMemoPatch::map).count()!=2||w.stream().filter(i->i.getOpcode()==PUTFIELD).count()!=8)throw new IllegalStateException("memo inventory");
        if(n.methods.stream().flatMap(x->ops(x).stream()).filter(ThreatMemoPatch::map).count()!=8)throw new IllegalStateException("foreign memo usage");
        return MatchPlan.hit(id(),D);
    }catch(RuntimeException e){return MatchPlan.miss(id()+": "+e.getMessage());}}
    static InsnList memoRef(){var a=new InsnList();a.add(var(ALOAD,0));a.add(new FieldInsnNode(GETFIELD,D,FIELD,TD));return a;}
    static InsnList mapRef(){var a=new InsnList();a.add(var(ALOAD,0));a.add(new FieldInsnNode(GETFIELD,D,memo(),MAP));return a;}
    public void apply(ClassNode n,MatchPlan plan){
        n.fields.add(new FieldNode(ACC_PRIVATE|ACC_TRANSIENT|ACC_SYNTHETIC,FIELD,TD,null,null));
        for(var m:n.methods){var o=ops(m);
            for(int i=0;i<o.size();i++){
                var x=o.get(i);
                if(x.getOpcode()==PUTFIELD&&map(x)){var a=new InsnList();a.add(var(ALOAD,0));for(String type:List.of(D,S,O))a.add(new LdcInsnNode(Type.getObjectType(type)));a.add(new InsnNode(EscortSnapshotPatch.rc()?ICONST_1:ICONST_0));a.add(invoke(INVOKESTATIC,T,"createDefault","(Ljava/lang/Class;Ljava/lang/Class;Ljava/lang/Class;Z)"+TD));a.add(new FieldInsnNode(PUTFIELD,D,FIELD,TD));m.instructions.insert(x,a);}
                if(call(x,"java/util/Map","clear","()V")&&map(o.get(i-1))){m.instructions.insertBefore(o.get(i-2),memoRef());m.instructions.set(x,invoke(INVOKEVIRTUAL,T,"clear","("+MAP+")V"));}
                if(call(x,"java/util/Map","put",PUT)&&map(o.get(i-3))){m.instructions.insertBefore(o.get(i-4),memoRef());m.instructions.set(x,invoke(INVOKEVIRTUAL,T,"put","("+MAP+OBJ+OBJ+")"+OBJ));}
            }
        }
        var m=method(n,wrap(),WR);m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();var a=m.instructions;var start=new LabelNode();var end=new LabelNode();var already=new LabelNode();var handler=new LabelNode();a.add(memoRef());a.add(var(ALOAD,0));a.add(var(ALOAD,1));a.add(var(ALOAD,2));a.add(mapRef());a.add(invoke(INVOKEVIRTUAL,T,"begin","("+OBJ+OBJ+OBJ+MAP+")I"));a.add(var(ISTORE,3));a.add(var(ILOAD,3));a.add(new JumpInsnNode(IFEQ,already));a.add(start);a.add(var(ALOAD,0));a.add(var(ALOAD,1));a.add(var(ALOAD,2));a.add(invoke(INVOKESPECIAL,D,comp(),WR));a.add(end);a.add(memoRef());a.add(var(ILOAD,3));a.add(var(ALOAD,2));a.add(invoke(INVOKEVIRTUAL,T,"end","(I"+OBJ+")V"));a.add(already);a.add(new InsnNode(RETURN));a.add(handler);a.add(var(ASTORE,4));a.add(memoRef());a.add(var(ILOAD,3));a.add(var(ALOAD,2));a.add(invoke(INVOKEVIRTUAL,T,"end","(I"+OBJ+")V"));a.add(var(ALOAD,4));a.add(new InsnNode(ATHROW));m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
        m=method(n,wrap(),"(F)V");var branch=scratchExit(m);var oldTarget=branch.label;
        var lastUse=new LabelNode();var beginUse=new LabelNode();var failed=new LabelNode();var o=ops(m);for(int i=0;i<o.size();i++){
            if(o.get(i) instanceof TypeInsnNode t&&t.getOpcode()==NEW&&t.desc.equals(O)){
                m.instructions.insert(o.get(i+3),beginUse);var g=memoRef();g.add(var(ALOAD,0));g.add(var(ALOAD,8));g.add(mapRef());g.add(invoke(INVOKEVIRTUAL,T,"scratch","("+OBJ+OBJ+MAP+")"+OBJ));g.add(new TypeInsnNode(CHECKCAST,O));m.instructions.insertBefore(t,g);for(int j=0;j<3;j++)m.instructions.remove(o.get(i+j));
            }
            if(call(o.get(i),"java/util/Map","put",PUT)){var g=memoRef();g.add(var(ALOAD,11));g.add(invoke(INVOKEVIRTUAL,T,"detach","("+OBJ+")"+OBJ));g.add(new TypeInsnNode(CHECKCAST,O));m.instructions.insertBefore(o.get(i-1),g);m.instructions.remove(o.get(i-1));}
        }
        // Both the zero-result edge and the successful fallthrough relinquish the borrowed output.
        // Other skip/continue edges still land at oldTarget without consulting local 11.
        branch.label=lastUse;var clean=new InsnList();clean.add(lastUse);clean.add(releaseScratch());
        m.instructions.insertBefore(oldTarget,clean);m.instructions.add(failed);m.instructions.add(releaseScratch());
        m.instructions.add(new InsnNode(ATHROW));m.tryCatchBlocks.add(new TryCatchBlockNode(beginUse,lastUse,failed,null));
    }
    public boolean postVerify(ClassNode orig,ClassNode n){
        var before=method(orig,comp(),WR);var after=method(n,comp(),WR);
        var b=ops(before);var a=ops(after);int out=0;
        for(int i=0,j=0;i<b.size();i++,j++){
            if(i+4<b.size()&&call(b.get(i+4),"java/util/Map","put",PUT)&&map(b.get(i+1))){
                if(j+6>=a.size()||!call(a.get(j+6),T,"put","("+MAP+OBJ+OBJ+")"+OBJ))return false;out++;j+=2;i+=4;j+=4;continue;
            }
            if(j>=a.size()||b.get(i).getOpcode()!=a.get(j).getOpcode())return false;
            if(b.get(i) instanceof MethodInsnNode q&&!call(a.get(j),q.owner,q.name,q.desc))return false;
        }
        return out==4&&profileShape(after)&&a.size()==b.size()+8&&before.tryCatchBlocks.size()==after.tryCatchBlocks.size()&&postVerify(n);
    }
    public boolean postVerify(ClassNode n){return n.fields.stream().anyMatch(f->f.name.equals(FIELD))&&method(n,wrap(),WR).tryCatchBlocks.size()==1&&ops(method(n,wrap(),"(F)V")).stream().anyMatch(x->call(x,T,"detach","("+OBJ+")"+OBJ));}
}
