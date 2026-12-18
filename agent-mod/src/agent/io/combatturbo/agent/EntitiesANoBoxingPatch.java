package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

// The readable ASM templates below encode opcodes, resolved control flow and exact
// operands. Obfuscated fields are bound by first-use aliases, not literal names.
public final class EntitiesANoBoxingPatch extends ShapePatch {
    static final String TARGET="com/fs/starfarer/combat/entities/A";
    static final String TARGET_RC10="com/fs/starfarer/combat/entities/oOOO";
    static String target(boolean rc10){return rc10?TARGET_RC10:TARGET;}
    static String descriptor(String owner){return "(FF)L"+owner+"$Oo;";}
    static final String UTILS="com/fs/starfarer/prototype/Utils";
    static final String DESC="(FF)L"+TARGET+"$Oo;";
    static final String FIT="(Ljava/util/List;Ljava/util/List;)[F";
    private static final String COLD="io$ct$originalPairFit";
    private static final String ACC="io/combatturbo/agent/FloatPairAccum";
    static final String ID=Config.ENTITIES_NO_BOXING;

    public EntitiesANoBoxingPatch(){super(TARGET,TARGET_RC10,ID,"Use primitive pairs for rolling entity regression");}

    private static MethodNode method(ClassNode n,String desc,int access) {
        var found=n.methods.stream().filter(m->m.name.equals("o00000")&&m.desc.equals(desc)).toList();
        need(found.size()==1,"method "+desc);
        var m=found.get(0);
        need(m.access==access&&m.tryCatchBlocks.isEmpty(),"method access/handlers "+desc);
        return m;
    }
    @Override void check(ClassNode n,boolean patched) {
        var m=method(n,descriptor(n.name),ACC_PUBLIC);
        if(!patched)need(expectedShape(n.name).equals(shape(m))&&n.methods.stream().noneMatch(x->x.name.equals(COLD)),"A selection/statistics/pair shape");
        else {
            var a=ops(m);
            need(count(a,i->i instanceof MethodInsnNode x&&x.owner.equals(ACC)&&x.name.equals("add")&&x.desc.equals("(FF)V"))==1,"primitive append");
            need(count(a,i->i instanceof MethodInsnNode x&&x.owner.equals(ACC)&&x.name.equals("fit")&&x.desc.equals("()[F"))==1,"primitive fit");
            need(count(a,i->i instanceof MethodInsnNode x&&x.owner.equals("java/lang/Float")&&x.name.equals("valueOf"))==0,"no hot-path boxing");
        }
    }
    @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan) {
        if(!plan.matched())return plan;
        var profile=VersionProfile.detect(loader);
        if(profile==VersionProfile.UNKNOWN||!input.name.equals(target(profile.isRc10())))
            return MatchPlan.miss(ID+": defining loader/profile mismatch");
        if(loader==null)return MatchPlan.miss(ID+": no defining loader for Utils");
        try(var in=loader.getResourceAsStream(UTILS+".class")){
            need(in!=null,"Utils resource missing");
            need(Class.forName(ACC.replace('/','.'),false,loader)==FloatPairAccum.class,"agent helper visibility");
            var dep=BytecodeChecks.read(in.readAllBytes());
            need(UTILS.equals(dep.name)&&UTILS_SHAPE.equals(shape(method(dep,FIT,ACC_PUBLIC|ACC_STATIC))),"Utils float regression shape");
            // Preserve the original active-use initialization of Utils (including its lookup table).
            var init=dep.methods.stream().filter(m->m.name.equals("<clinit>")&&m.desc.equals("()V")).findFirst().orElseThrow();
            var anchor=ops(init);
            int i=one(anchor,x->x instanceof LdcInsnNode c&&Float.valueOf(57.295784f).equals(c.cst),"Utils init anchor");
            need(anchor.get(i+1) instanceof FieldInsnNode x&&f(x,PUTSTATIC,UTILS,null,"F"),"Utils init store");
            String field=((FieldInsnNode)anchor.get(i+1)).name;
            need(dep.fields.stream().filter(x->x.name.equals(field)&&x.desc.equals("F")
                &&(x.access&(ACC_PUBLIC|ACC_STATIC|ACC_FINAL))==(ACC_PUBLIC|ACC_STATIC)).count()==1,"Utils public init field");
            return new MatchPlan(true,field,FIT,plan.reason());
        } catch(Exception e){return MatchPlan.miss(ID+": Utils dependency: "+e.getMessage());}
    }
    private static MethodInsnNode call(int op,String name,String desc){return new MethodInsnNode(op,ACC,name,desc,false);}
    private static void replace(MethodNode m,List<AbstractInsnNode> a,int first,int last,InsnList replacement){
        m.instructions.insertBefore(a.get(first),replacement);
        for(int i=first;i<=last;i++)m.instructions.remove(a.get(i));
    }
    @Override public void apply(ClassNode n,MatchPlan plan){rewrite(n,plan.method());}
    private static void rewrite(ClassNode n,String initField) {
        String desc=descriptor(n.name);
        var m=method(n,desc,ACC_PUBLIC);
        var a=ops(m);
        var cold=new MethodNode(ACC_PRIVATE|ACC_SYNTHETIC,COLD,desc,null,null);
        m.accept(cold);
        n.methods.add(cold);
        // One freshly sized primitive buffer, never retained and naturally reentrant.
        replace(m,a,52,59,seq(new TypeInsnNode(NEW,ACC),new InsnNode(DUP),ld(4),
            iface("java/util/List","size","()I"),call(INVOKESPECIAL,"<init>","(I)V"),new VarInsnNode(ASTORE,6)));
        replace(m,a,107,117,seq(ld(6),new VarInsnNode(FLOAD,8),ld(10),
            fld(GETFIELD,((FieldInsnNode)a.get(114)).owner,((FieldInsnNode)a.get(114)).name,"F"),
            call(INVOKEVIRTUAL,"add","(FF)V")));
        // Exceptional results return through the entire original A method. This
        // preserves the original arithmetic/boxing graph for NaN propagation.
        var done=new LabelNode();
        replace(m,a,136,138,seq(fld(GETSTATIC,UTILS,initField,"F"),new InsnNode(POP),ld(6),call(INVOKEVIRTUAL,"fit","()[F"),new InsnNode(DUP),
            new JumpInsnNode(IFNONNULL,done),new InsnNode(POP),
            ld(0),new VarInsnNode(FLOAD,1),new VarInsnNode(FLOAD,2),
            new MethodInsnNode(INVOKESPECIAL,n.name,COLD,desc,false),new InsnNode(ARETURN),done));
    }
    @Override public boolean postVerify(ClassNode before,ClassNode after){
        String desc=descriptor(after.name);
        var cold=after.methods.stream().filter(m->m.name.equals(COLD)&&m.desc.equals(desc)).toList();
        if(cold.size()!=1||cold.get(0).access!=(ACC_PRIVATE|ACC_SYNTHETIC)||!expectedShape(after.name).equals(shape(cold.get(0))))return false;
        after.methods.remove(cold.get(0));
        if(!super.postVerify(before,after))return false;
        var init=ops(method(after,desc,ACC_PUBLIC)).stream().filter(i->f(i,GETSTATIC,UTILS,null,"F")).toList();
        if(init.size()!=1)return false;
        rewrite(before,((FieldInsnNode)init.get(0)).name);
        var b=method(before,desc,ACC_PUBLIC);var a=method(after,desc,ACC_PUBLIC);
        // Also verify real field operands didn't change, not just alpha-renamed aliases.
        if(!shape(b).equals(shape(a)))return false;
        var x=ops(b);var y=ops(a);
        for(int i=0;i<x.size();i++)if(x.get(i) instanceof FieldInsnNode f
            &&(!(y.get(i) instanceof FieldInsnNode g)||!f.name.equals(g.name)))return false;
        return true;
    }
 static String shape(MethodNode m) {
  var a=new ArrayList<AbstractInsnNode>(); for(var i:m.instructions) if(i.getOpcode()>=0)a.add(i);
  var fields=new LinkedHashMap<String,Integer>();
  var rows=new ArrayList<String>();
  for(var i:a) {
   String s=Printer.OPCODES[i.getOpcode()];
   if(i instanceof VarInsnNode n)s+=" "+n.var;
   else if(i instanceof IincInsnNode n)s+=" "+n.var+" "+n.incr;
   else if(i instanceof IntInsnNode n)s+=" "+n.operand;
   else if(i instanceof FieldInsnNode n) {
    String key=n.owner+"."+n.name+":"+n.desc;
    int alias=fields.computeIfAbsent(key,k->fields.size());
    s+=" "+n.owner+" #"+alias+" "+n.desc;
   }
   else if(i instanceof MethodInsnNode n)s+=" "+n.owner+"."+n.name+n.desc+(n.itf?" interface":"");
   else if(i instanceof TypeInsnNode n)s+=" "+n.desc;
   else if(i instanceof LdcInsnNode n)s+=" "+(n.cst instanceof Float f?Float.toHexString(f):n.cst);
   else if(i instanceof JumpInsnNode n) {AbstractInsnNode t=n.label; while(t!=null&&t.getOpcode()<0)t=t.getNext();s+=" "+a.indexOf(t);}
   else if(!(i instanceof InsnNode))throw new IllegalArgumentException("Unhandled opcode");
   rows.add(s);
  } return String.join("\n",rows);
 }

    private static String expectedShape(String owner){return TARGET.equals(owner)?A_SHAPE:A_SHAPE.replace(TARGET,owner);}

    private static final String A_SHAPE = """
NEW com/fs/starfarer/combat/entities/A$Oo
DUP
INVOKESPECIAL com/fs/starfarer/combat/entities/A$Oo.<init>()V
ASTORE 3
NEW java/util/ArrayList
DUP
INVOKESPECIAL java/util/ArrayList.<init>()V
ASTORE 4
FCONST_0
FSTORE 5
ALOAD 0
GETFIELD com/fs/starfarer/combat/entities/A #0 Ljava/util/List;
INVOKEINTERFACE java/util/List.size()I interface
ICONST_1
ISUB
ISTORE 6
GOTO 38
ALOAD 0
GETFIELD com/fs/starfarer/combat/entities/A #0 Ljava/util/List;
ILOAD 6
INVOKEINTERFACE java/util/List.get(I)Ljava/lang/Object; interface
CHECKCAST com/fs/starfarer/combat/entities/A$o
ASTORE 7
ALOAD 4
ALOAD 7
INVOKEINTERFACE java/util/List.add(Ljava/lang/Object;)Z interface
POP
FLOAD 5
ALOAD 7
GETFIELD com/fs/starfarer/combat/entities/A$o #1 F
FADD
FSTORE 5
FLOAD 5
FLOAD 2
FCMPL
IFLE 37
GOTO 40
IINC 6 -1
ILOAD 6
IFGE 17
ALOAD 3
LDC -0x1.fffffep125
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #2 F
ALOAD 3
LDC 0x1.fffffep125
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #3 F
ALOAD 3
FCONST_0
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #4 F
ALOAD 3
FCONST_0
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #5 F
NEW java/util/ArrayList
DUP
INVOKESPECIAL java/util/ArrayList.<init>()V
ASTORE 6
NEW java/util/ArrayList
DUP
INVOKESPECIAL java/util/ArrayList.<init>()V
ASTORE 7
FLOAD 1
FSTORE 8
ALOAD 4
INVOKEINTERFACE java/util/List.size()I interface
ICONST_1
ISUB
ISTORE 9
GOTO 124
ALOAD 4
ILOAD 9
INVOKEINTERFACE java/util/List.get(I)Ljava/lang/Object; interface
CHECKCAST com/fs/starfarer/combat/entities/A$o
ASTORE 10
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
ALOAD 3
GETFIELD com/fs/starfarer/combat/entities/A$Oo #2 F
FCMPL
IFLE 83
ALOAD 3
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #2 F
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
ALOAD 3
GETFIELD com/fs/starfarer/combat/entities/A$Oo #3 F
FCMPG
IFGE 93
ALOAD 3
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #3 F
ALOAD 3
DUP
GETFIELD com/fs/starfarer/combat/entities/A$Oo #4 F
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
FADD
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #4 F
ALOAD 3
DUP
GETFIELD com/fs/starfarer/combat/entities/A$Oo #5 F
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
FADD
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #5 F
ALOAD 6
FLOAD 8
INVOKESTATIC java/lang/Float.valueOf(F)Ljava/lang/Float;
INVOKEINTERFACE java/util/List.add(Ljava/lang/Object;)Z interface
POP
ALOAD 7
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #6 F
INVOKESTATIC java/lang/Float.valueOf(F)Ljava/lang/Float;
INVOKEINTERFACE java/util/List.add(Ljava/lang/Object;)Z interface
POP
FLOAD 8
ALOAD 10
GETFIELD com/fs/starfarer/combat/entities/A$o #1 F
FADD
FSTORE 8
IINC 9 -1
ILOAD 9
IFGE 68
FLOAD 5
FCONST_0
FCMPL
IFLE 136
ALOAD 3
DUP
GETFIELD com/fs/starfarer/combat/entities/A$Oo #4 F
FLOAD 5
FDIV
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #4 F
ALOAD 6
ALOAD 7
INVOKESTATIC com/fs/starfarer/prototype/Utils.o00000(Ljava/util/List;Ljava/util/List;)[F
ASTORE 9
ALOAD 3
ALOAD 9
ICONST_0
FALOAD
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #7 F
ALOAD 3
ALOAD 9
ICONST_1
FALOAD
PUTFIELD com/fs/starfarer/combat/entities/A$Oo #8 F
ALOAD 3
ARETURN
""".stripTrailing();
    private static final String UTILS_SHAPE = """
FCONST_0
FSTORE 2
FCONST_0
FSTORE 3
ALOAD 0
INVOKEINTERFACE java/util/List.isEmpty()Z interface
IFEQ 21
ALOAD 1
INVOKEINTERFACE java/util/List.isEmpty()Z interface
IFEQ 21
ICONST_2
NEWARRAY 6
DUP
ICONST_0
FCONST_0
FASTORE
DUP
ICONST_1
FCONST_0
FASTORE
ARETURN
ALOAD 0
INVOKEINTERFACE java/util/List.isEmpty()Z interface
IFNE 32
ALOAD 1
INVOKEINTERFACE java/util/List.isEmpty()Z interface
IFNE 32
ALOAD 0
INVOKEINTERFACE java/util/List.size()I interface
ALOAD 1
INVOKEINTERFACE java/util/List.size()I interface
IF_ICMPEQ 37
NEW java/lang/RuntimeException
DUP
LDC Invalid parameters to computeBestFitLine()
INVOKESPECIAL java/lang/RuntimeException.<init>(Ljava/lang/String;)V
ATHROW
ALOAD 0
INVOKEINTERFACE java/util/List.iterator()Ljava/util/Iterator; interface
ASTORE 5
GOTO 50
ALOAD 5
INVOKEINTERFACE java/util/Iterator.next()Ljava/lang/Object; interface
CHECKCAST java/lang/Float
ASTORE 4
FLOAD 2
ALOAD 4
INVOKEVIRTUAL java/lang/Float.floatValue()F
FADD
FSTORE 2
ALOAD 5
INVOKEINTERFACE java/util/Iterator.hasNext()Z interface
IFNE 41
FLOAD 2
ALOAD 0
INVOKEINTERFACE java/util/List.size()I interface
I2F
FDIV
FSTORE 2
ALOAD 1
INVOKEINTERFACE java/util/List.iterator()Ljava/util/Iterator; interface
ASTORE 5
GOTO 72
ALOAD 5
INVOKEINTERFACE java/util/Iterator.next()Ljava/lang/Object; interface
CHECKCAST java/lang/Float
ASTORE 4
FLOAD 3
ALOAD 4
INVOKEVIRTUAL java/lang/Float.floatValue()F
FADD
FSTORE 3
ALOAD 5
INVOKEINTERFACE java/util/Iterator.hasNext()Z interface
IFNE 63
FLOAD 3
ALOAD 1
INVOKEINTERFACE java/util/List.size()I interface
I2F
FDIV
FSTORE 3
FCONST_0
FSTORE 4
FCONST_0
FSTORE 5
ICONST_0
ISTORE 6
GOTO 121
ALOAD 0
ILOAD 6
INVOKEINTERFACE java/util/List.get(I)Ljava/lang/Object; interface
CHECKCAST java/lang/Float
INVOKEVIRTUAL java/lang/Float.floatValue()F
FSTORE 7
ALOAD 1
ILOAD 6
INVOKEINTERFACE java/util/List.get(I)Ljava/lang/Object; interface
CHECKCAST java/lang/Float
INVOKEVIRTUAL java/lang/Float.floatValue()F
FSTORE 8
FLOAD 4
FLOAD 7
FLOAD 2
FSUB
FLOAD 8
FLOAD 3
FSUB
FMUL
FADD
FSTORE 4
FLOAD 5
FLOAD 7
FLOAD 2
FSUB
FLOAD 7
FLOAD 2
FSUB
FMUL
FADD
FSTORE 5
IINC 6 1
ILOAD 6
ALOAD 0
INVOKEINTERFACE java/util/List.size()I interface
IF_ICMPLT 88
FCONST_0
FSTORE 6
FLOAD 5
FCONST_0
FCMPL
IFLE 135
FLOAD 4
FLOAD 5
FDIV
FSTORE 6
FLOAD 3
FLOAD 6
FLOAD 2
FMUL
FSUB
FSTORE 7
ICONST_2
NEWARRAY 6
DUP
ICONST_0
FLOAD 6
FASTORE
DUP
ICONST_1
FLOAD 7
FASTORE
ARETURN
""".stripTrailing();
}