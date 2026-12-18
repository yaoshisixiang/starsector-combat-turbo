package io.combatturbo.agent;
import java.util.*;
import org.objectweb.asm.tree.*;
public final class StructuralMatcher {
    private StructuralMatcher(){}
    public static List<MethodNode> methods(ClassNode n, String desc){
        return n.methods.stream().filter(m->m.desc.equals(desc)).toList();
    }
    public static long calls(MethodNode m,int opcode,String owner,String name,String desc){
        long hits=0; for(var x:m.instructions) if(x instanceof MethodInsnNode i && i.getOpcode()==opcode && i.owner.equals(owner) && i.name.equals(name) && i.desc.equals(desc)) hits++; return hits;
    }
    public static long fields(MethodNode m,int opcode,String owner,String name,String desc){
        long hits=0; for(var x:m.instructions) if(x instanceof FieldInsnNode i && i.getOpcode()==opcode && i.owner.equals(owner) && i.name.equals(name) && i.desc.equals(desc)) hits++; return hits;
    }
    /** Counts overlapping opcode windows; labels, frames and line numbers do not count. */
    public static long windows(MethodNode m,int... ops){
        if(ops.length==0) throw new IllegalArgumentException("empty window");
        int[] code=Arrays.stream(m.instructions.toArray()).mapToInt(AbstractInsnNode::getOpcode).filter(i->i>=0).toArray();
        long hits=0; outer: for(int i=0;i+ops.length<=code.length;i++){for(int j=0;j<ops.length;j++)if(code[i+j]!=ops[j])continue outer;hits++;} return hits;
    }
}
