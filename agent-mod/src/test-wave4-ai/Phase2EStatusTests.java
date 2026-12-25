package io.combatturbo.agent.ai;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Read class bytes only. No definition, bootstrap resolution or invocation of negative fixtures. */
public final class Phase2EStatusTests {
    static final String PFX="data/shipsystems/scripts/", STR="Ljava/lang/String;", OBJ="Ljava/lang/Object;";
    static final String FACTORY="java/lang/invoke/StringConcatFactory", PRE="(Ljava/lang/invoke/MethodHandles$Lookup;"+STR+"Ljava/lang/invoke/MethodType;", SITE=")Ljava/lang/invoke/CallSite;";
    static final String S="java/lang/String", B="java/lang/StringBuilder", MATH="java/lang/Math";
    static void ck(boolean v,String why){if(!v)throw new AssertionError(why);}
    static MethodNode status(ClassNode c){return c.methods.stream().filter(m->m.name.equals("getStatusData")).findFirst().orElseThrow();}
    static MethodInsnNode call(int op,String owner,String name,String desc){return new MethodInsnNode(op,owner,name,desc,false);}
    static void probe(byte[] raw,boolean expected,AbstractInsnNode ins){
        Phase2APlanTests.variant(raw,expected,c->status(c).instructions.insert(ins));
    }
    static void concatVariant(byte[] raw,boolean expected,String owner,String name,String desc,int opcode){
        Phase2APlanTests.variant(raw,expected,c->{var ins=new InsnList();ins.add(new LdcInsnNode("a"));ins.add(new LdcInsnNode("b"));
            ins.add(call(opcode,owner,name,desc));ins.add(new InsnNode(POP));status(c).instructions.insert(ins);
        });
    }
    static void realJaninoConcat(Map<String,byte[]> cache){
        for(String n:List.of("AmmoFeedStats","HighEnergyFocusStats")){
            String name=PFX+n;byte[] raw=Objects.requireNonNull(cache.get(name+".class"));
            var c=new ClassNode();new ClassReader(raw).accept(c,0);
            int count=0;for(var i:status(c).instructions)if(i instanceof MethodInsnNode m&&m.getOpcode()==INVOKEVIRTUAL
                &&!m.itf&&m.owner.equals(S)&&m.name.equals("concat")&&m.desc.equals("("+STR+")"+STR))count++;
            ck(count>0&&PureSystemScriptObserver.accepts(raw,name),"exact real Janino String.concat(String): "+n);
        }
        System.out.println("PASS Phase2E M-04 real Janino compiler: exact INVOKEVIRTUAL String.concat(String)String accepted in both stock formatting scripts");
    }
    static void mutants(byte[] raw)throws Exception{
        concatVariant(raw,false,S,"concat","("+OBJ+")"+STR,INVOKEVIRTUAL);
        concatVariant(raw,false,S,"concat","("+STR+")"+STR,INVOKESTATIC);
        concatVariant(raw,false,S,"replaceAll","("+STR+STR+")"+STR,INVOKEVIRTUAL);
        concatVariant(raw,false,"java/lang/Object","toString","()"+STR,INVOKEVIRTUAL);
        probe(raw,false,call(INVOKEVIRTUAL,"java/lang/Runtime","exec","("+STR+")Ljava/lang/Process;"));
        probe(raw,false,new FieldInsnNode(GETFIELD,PFX+"BurnDriveStats","external","I"));
        probe(raw,false,call(INVOKEVIRTUAL,B,"append","("+OBJ+")L"+B+";"));
        probe(raw,false,call(INVOKESTATIC,S,"valueOf","("+OBJ+")"+STR));
        probe(raw,false,call(INVOKESTATIC,"java/lang/System","currentTimeMillis","()J"));
        probe(raw,false,call(INVOKESTATIC,MATH,"random","()D"));
        probe(raw,false,call(INVOKEINTERFACE,"com/fs/starfarer/api/combat/MutableShipStatsAPI","getEntity","()Lcom/fs/starfarer/api/combat/CombatEntityAPI;"));
        probe(raw,false,new TypeInsnNode(NEW,"java/lang/Thread"));
        var handle=new Handle(H_INVOKESTATIC,FACTORY,"makeConcat",PRE+SITE,false);
        probe(raw,false,new InvokeDynamicInsnNode("makeConcat","("+OBJ+")"+STR,handle));
        probe(raw,false,new InvokeDynamicInsnNode("makeConcat","(I)"+STR,new Handle(H_INVOKESTATIC,"not/Standard","makeConcat",PRE+SITE,false)));
        var with=new Handle(H_INVOKESTATIC,FACTORY,"makeConcatWithConstants",PRE+STR+"[Ljava/lang/Object;"+SITE,false);
        probe(raw,false,new InvokeDynamicInsnNode("makeConcatWithConstants","(I)"+STR,with,"\u0001\u0002",org.objectweb.asm.Type.getType(STR)));
        probe(raw,false,new InvokeDynamicInsnNode("makeConcatWithConstants","(I)"+STR,with,"no arguments"));
        probe(raw,false,call(INVOKESTATIC,MATH,"round","("+OBJ+")I"));
        ClassNode c=new ClassNode();new ClassReader(raw).accept(c,0);
        for(String method:List.of("safeBody","safeStatusDataBody")){
            var verifier=PureSystemScriptObserver.class.getDeclaredMethod(method,ClassNode.class,MethodNode.class,Set.class);
            verifier.setAccessible(true);boolean ui=method.startsWith("safeStatus");
            var m=new MethodNode(ACC_PUBLIC,"fixture","()V",null,null);m.instructions.add(new InsnNode(ICONST_0));
            var orphan=new LabelNode();var jump=new JumpInsnNode(IFNE,orphan);
            m.instructions.add(jump);m.instructions.add(new InsnNode(ui?ARETURN:RETURN));
            ck(Boolean.FALSE.equals(verifier.invoke(null,c,m,Set.of())),"detached target before zero-branch pruning: "+method);
            // ASM's indexOf is not a membership test: a label in another list may have a cached nonnegative index.
            var foreign=new InsnList();foreign.add(orphan);foreign.toArray();ck(Boolean.FALSE.equals(verifier.invoke(null,c,m,Set.of())),"foreign indexed label: "+method);
        }
        System.out.println("PASS Phase2E M-04/M-05 wrong String.concat descriptor/opcode/owner/other String, Runtime.exec, instance field, append(Object), unsafe indy and detached/cached foreign labels rejected (not executed)");
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);byte[] base=null;
        for(String major:List.of("17","21"))for(String mode:List.of("inline","indyWithConstants")){
            int builders=0,indys=0;
            for(String n:List.of("BurnDriveStats","AmmoFeedStats","HighEnergyFocusStats")){
                String name=PFX+n;byte[] bytes=Files.readAllBytes(root.resolve(major+"-"+mode).resolve(name+".class"));
                ClassReader r=new ClassReader(bytes);ck(r.readUnsignedShort(6)==44+Integer.parseInt(major),"major");
                ClassNode c=new ClassNode();r.accept(c,0);ck(PureSystemScriptObserver.accepts(bytes,name),"actual "+major+"/"+mode+"/"+n);
                int b=0,i=0;for(var op:status(c).instructions){
                    if(op instanceof MethodInsnNode m&&m.getOpcode()==INVOKEVIRTUAL&&m.owner.equals(B)&&m.name.equals("append"))b++;
                    if(op instanceof InvokeDynamicInsnNode d&&d.bsm.getOwner().equals(FACTORY))i++;}
                if(!n.equals("BurnDriveStats"))ck(mode.equals("inline")?b>0&&i==0:i>0&&b==0,"required lowering "+n);
                builders+=b;indys+=i;if(base==null)base=bytes;
            }
            System.out.println("PASS Phase2E real scripts javac target="+major+" mode="+mode+" accepted=3/3 builderAppends="+builders+" concatIndys="+indys);
        }
        mutants(base);
    }
}
