package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.Wave3Tess.*;

/** RC8 opcode/operand contracts for the pathways whose outputs are replayed. */
final class TessShape {
    static final String VA="org/lwjgl/util/vector/ReadableVector2f";
    static final Set<String> OWNERS=Set.of(T,B,C,B+"$o",D,V,IMPL);
    static final String GEOM="(L"+B+";)Ljava/util/List;";
    static final Map<String,List<String>> METHODS=Map.of(
        T,List.of("o00000"+GEOM,"o00000"+DRAW),
        C,List.of("<init>()V","begin(I)V","end()V","vertex("+OBJ+")V","combine([D[Ljava/lang/Object;[F[Ljava/lang/Object;)V"),
        V,List.of("<init>(L"+VA+";)V","set(L"+VA+";)L"+V+";","getX()F","getY()F"),
        D,List.of("<init>([D)V")
    );
    static Set<String> owners(boolean rc10){
        return rc10?Set.of(T,B_RC10,C_RC10,B_RC10+"$o",D,V,IMPL):OWNERS;
    }
    static String check(ClassNode n,boolean rc10){
        if(!rc10)return check(n);
        // Compare the exact historical opcode/control-flow contract after applying only
        // the audited class and vertex-field renames. Runtime output is not normalized.
        var canonical=new ClassNode();
        var names=Map.of(B_RC10,B,B_RC10+"$o",B+"$o",C_RC10,C);
        n.accept(new org.objectweb.asm.commons.ClassRemapper(canonical,new org.objectweb.asm.commons.Remapper(){
            @Override public String map(String internal){return names.containsValue(internal)?"io/combatturbo/unexpectedRc8/"+internal:names.getOrDefault(internal,internal);}
            @Override public String mapMethodName(String owner,String name,String desc){
                if(!T.equals(owner)||!(geomDesc(true).equals(desc)||("(L"+B_RC10+";FFF)V").equals(desc)))return name;
                if(drawName(false).equals(name))return "unexpectedRc8Method";
                return drawName(true).equals(name)?drawName(false):name;
            }
            @Override public String mapFieldName(String owner,String name,String desc){
                if(!D.equals(owner)||!"[D".equals(desc))return name;
                if(arrayField(false).equals(name))return "unexpectedRc8Field";
                return arrayField(true).equals(name)?arrayField(false):name;
            }
        }));
        return check(canonical);
    }
    static String check(ClassNode n){
        switch(n.name){
            case B:
                if(!field(n,"origSegments","Ljava/util/List;"))return "origSegments field";
                var m=method(n,"clone()L"+B+";");
                if(m==null||(m.access&(ACC_PUBLIC|ACC_STATIC))!=ACC_PUBLIC||m.tryCatchBlocks.size()!=1||
                    !"java/lang/CloneNotSupportedException".equals(m.tryCatchBlocks.get(0).type))
                    return "bounds clone handler";
                var a=ops(m);
                if(a.size()<8||a.get(a.size()-1).getOpcode()!=ARETURN||
                    a.get(a.size()-2).getOpcode()!=ACONST_NULL||a.get(a.size()-4).getOpcode()!=ARETURN||
                    a.stream().filter(i->i.getOpcode()==ARETURN).count()!=2||
                    !(a.get(1) instanceof MethodInsnNode c)||c.getOpcode()!=INVOKESPECIAL||!c.owner.equals("java/lang/Object")||
                    !c.name.equals("clone")||!c.desc.equals("()Ljava/lang/Object;"))return "bounds clone return";
                break;
            case B+"$o": if(!field(n,"p1","L"+V+";")||!field(n,"p2","L"+V+";"))return "segment vector fields";break;
            case D: if(!field(n,"super","[D"))return "GLU data array field";break;
            case V:
                if(!field(n,"x","F")||!field(n,"y","F")||!n.interfaces.contains(VA))return "vector components";
                break;
            case C:
                if(!"org/lwjgl/util/glu/GLUtessellatorCallbackAdapter".equals(n.superName)||method(n,"error(I)V")!=null)
                    return "callback adapter/error method";
                break;
            case T:
                var cl=method(n,"<clinit>()V");
                if(cl==null||ops(cl).stream().filter(i->i.getOpcode()==RETURN).count()!=1)return "tesselator class initializer";
                break;
            case IMPL:
                var ep=method(n,"gluTessEndPolygon()V");
                var reg=method(n,"gluTessCallback(IL"+CB+";)V");
                if(reg==null||ep==null||
                    ep.tryCatchBlocks.stream().noneMatch(x->"java/lang/Exception".equals(x.type))||
                    ops(ep).stream().noneMatch(i->i instanceof MethodInsnNode c&&c.owner.equals(IMPL)&&c.name.equals("callErrorOrErrorData")&&c.desc.equals("(I)V")))
                    return "GLU callback/error contract";
                var er=method(n,"callErrorOrErrorData(I)V");
                if(er==null||ops(er).stream().noneMatch(i->i instanceof MethodInsnNode c&&c.owner.equals(CB)&&c.name.equals("error")&&c.desc.equals("(I)V")))
                    return "GLU error dispatch";
                if(ops(reg).stream().noneMatch(i->i instanceof LookupSwitchInsnNode l&&l.keys.contains(100103)||
                                                i instanceof TableSwitchInsnNode t&&t.min<=100103&&t.max>=100103))
                    return "GLU error registration";
                break;
            default: return "unknown owner";
        }
        for(String key:METHODS.getOrDefault(n.name,List.of())){
            var m=method(n,key);
            if(m==null||!signature(m).equals(TessShapePatterns.expected(n.name,key)))return key+" opcode/operand contract";
        }
        return null;
    }
    static boolean field(ClassNode n,String fn,String d){
        return n.fields.stream().anyMatch(f->f.name.equals(fn)&&f.desc.equals(d)&&(f.access&(ACC_PUBLIC|ACC_STATIC))==ACC_PUBLIC);
    }
    static MethodNode method(ClassNode n,String key){
        return n.methods.stream().filter(m->key.equals(m.name+m.desc)).findFirst().orElse(null);
    }
    static List<AbstractInsnNode> ops(MethodNode m){
        return Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
    }
    static int dest(List<AbstractInsnNode> a,LabelNode node){
        AbstractInsnNode i=node;while(i!=null&&i.getOpcode()<0)i=i.getNext();
        return i==null?a.size():a.indexOf(i);
    }
    static String signature(MethodNode m){
        var a=ops(m);var s=new ArrayList<String>();
        s.add("access "+m.access);
        for(var h:m.tryCatchBlocks)s.add("catch "+h.type+" "+dest(a,h.start)+":"+dest(a,h.end)+":"+dest(a,h.handler));
        for(var i:a){
            String args="";
            if(i instanceof FieldInsnNode f)args=f.owner+" "+f.name+" "+f.desc;
            else if(i instanceof MethodInsnNode c)args=c.owner+" "+c.name+" "+c.desc+(c.itf?" interface":"");
            else if(i instanceof VarInsnNode v)args=""+v.var;
            else if(i instanceof TypeInsnNode t)args=t.desc;
            else if(i instanceof JumpInsnNode j)args=""+dest(a,j.label);
            else if(i instanceof IntInsnNode p)args=""+p.operand;
            else if(i instanceof MultiANewArrayInsnNode x)args=x.desc+" "+x.dims;
            else if(i instanceof LdcInsnNode l)args=l.cst.getClass().getSimpleName()+" "+l.cst;
            else if(i instanceof IincInsnNode k)args=k.var+" "+k.incr;
            else if(!(i instanceof InsnNode))args="<unexpected>";
            s.add(Printer.OPCODES[i.getOpcode()]+(args.isEmpty()?"":" "+args));
        }
        return String.join("\n",s);
    }
}
