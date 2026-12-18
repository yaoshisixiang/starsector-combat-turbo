package io.combatturbo.agent;
import java.util.*;
import java.util.function.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

// Stateless (one instance can see several transforming classloaders concurrently).
abstract class ShapePatch implements CombatPatch {
    final String owner,alternate,id,description;
    ShapePatch(String owner,String id,String description){this(owner,owner,id,description);}
    ShapePatch(String owner,String alternate,String id,String description){this.owner=owner;this.alternate=alternate;this.id=id;this.description=description;}
    public final String id(){return id;} public final String description(){return description;}
    public final boolean defaultEnabled(){return true;}
    public final boolean targetCandidateFilter(String n){
        var profile=VersionProfile.current();
        return profile==VersionProfile.UNKNOWN?(owner.equals(n)||alternate.equals(n))
            :(profile.isRc10()?alternate:owner).equals(n);
    }
    abstract void check(ClassNode n,boolean patched);
    public final MatchPlan inspect(ClassNode n){
        try{need(targetCandidateFilter(n.name),"owner");check(n,false);return MatchPlan.hit(id,VersionProfile.current().name());}
        catch(Drift|IndexOutOfBoundsException e){return MatchPlan.miss(id+": "+e.getMessage());}
    }
    public final boolean postVerify(ClassNode n){try{check(n,true);return true;}catch(Drift|IndexOutOfBoundsException e){return false;}}
    int addedFields(){return this instanceof ObjectRepositoryGetListCachePatch?8:this instanceof CombatEngineFogCachePatch?2:0;}
    int expectedMethodAccess(ClassNode owner, MethodNode method){return method.access;}
    int addedHandlers(MethodNode m){return 0;}
    @Override public boolean postVerify(ClassNode before,ClassNode after){
        if(!postVerify(after))return false;
        int extra=addedFields();
        if(before.fields.size()+extra!=after.fields.size()||before.methods.size()!=after.methods.size())return false;
        for(int i=0;i<before.fields.size();i++){
            var a=before.fields.get(i);var b=after.fields.get(i);
            if(a.access!=b.access||!a.name.equals(b.name)||!a.desc.equals(b.desc)||!Objects.equals(a.signature,b.signature)||!Objects.equals(a.value,b.value))return false;
        }
        for(int i=0;i<before.methods.size();i++){
            var a=before.methods.get(i);var b=after.methods.get(i);
            if(expectedMethodAccess(before,a)!=b.access||!a.name.equals(b.name)||!a.desc.equals(b.desc)||a.tryCatchBlocks.size()+addedHandlers(a)!=b.tryCatchBlocks.size())return false;
            for(int j=0;j<a.tryCatchBlocks.size();j++)if(!Objects.equals(a.tryCatchBlocks.get(j).type,b.tryCatchBlocks.get(j+addedHandlers(a)).type))return false;
            if(this instanceof ObjectRepositoryGetListCachePatch && a.name.equals("getMap") && !mapCode(a).equals(mapCode(b)))return false;
        }return true;
    }
    // Exact opcodes, operands and resolved branch targets of the unrelated getMap method;
    // compact class-file constant-pool indexes and stack-map encodings may differ.
    static List<String> mapCode(MethodNode m){
        var a=ops(m);var out=new ArrayList<String>();
        for(var i:a){
            String s=""+i.getOpcode();
            if(i instanceof VarInsnNode x)s+=":"+x.var;
            else if(i instanceof FieldInsnNode x)s+=":"+x.owner+":"+x.name+":"+x.desc;
            else if(i instanceof MethodInsnNode x)s+=":"+x.owner+":"+x.name+":"+x.desc+":"+x.itf;
            else if(i instanceof TypeInsnNode x)s+=":"+x.desc;
            else if(i instanceof JumpInsnNode x)s+=":"+a.indexOf(real(x.label));
            else if(!(i instanceof InsnNode))throw new Drift("unexpected getMap operand");
            out.add(s);
        }return out;
    }
    static boolean v(AbstractInsnNode i,int op,int slot){return i instanceof VarInsnNode x&&i.getOpcode()==op&&x.var==slot;}
    static int slot(AbstractInsnNode i,int op){need(i instanceof VarInsnNode&&i.getOpcode()==op,"variable opcode");return ((VarInsnNode)i).var;}
    static VarInsnNode ld(int v){return new VarInsnNode(ALOAD,v);}
    static FieldInsnNode fld(int op,String owner,String name,String desc){return new FieldInsnNode(op,owner,name,desc);}
    static boolean f(AbstractInsnNode i,int op,String owner,String name,String desc){return i instanceof FieldInsnNode x&&i.getOpcode()==op&&x.owner.equals(owner)&&(name==null||x.name.equals(name))&&x.desc.equals(desc);}
    static MethodInsnNode iface(String o,String n,String d){return new MethodInsnNode(INVOKEINTERFACE,o,n,d,true);}
    static InsnList seq(AbstractInsnNode... nodes){var a=new InsnList();for(var n:nodes)a.add(n);return a;}
    static AbstractInsnNode real(AbstractInsnNode i){while(i!=null&&i.getOpcode()<0)i=i.getNext();return i;}
    static boolean jumps(AbstractInsnNode from,int op,AbstractInsnNode to){return from instanceof JumpInsnNode j&&j.getOpcode()==op&&real(j.label)==to;}
    static long count(List<AbstractInsnNode>a,Predicate<AbstractInsnNode>p){return a.stream().filter(p).count();}
}
