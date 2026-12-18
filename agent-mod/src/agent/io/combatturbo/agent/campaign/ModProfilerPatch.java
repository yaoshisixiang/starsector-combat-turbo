package io.combatturbo.agent.campaign;
import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
/** Instruments only the fixed engine/API dispatchers. Never transforms a callback implementation. */
public final class ModProfilerPatch implements CombatPatch {
 static final String B="com/fs/starfarer/", C=B+"campaign/", A=B+"api/", R="io/combatturbo/agent/campaign/ModProfilerRuntime";
 static final Map<String,Integer> EXPECT=Map.ofEntries(
  Map.entry(B+"BaseGameState",3),Map.entry(B+"combat/CombatState",2),
  Map.entry(C+"CampaignEngine",25),Map.entry(C+"BaseLocation",1),Map.entry(C+"econ/Economy",4),
  Map.entry(C+"econ/Market",3),Map.entry(C+"econ/reach/ReachEconomyStepper",1),
  Map.entry(A+"campaign/listeners/ListenerUtil",63),Map.entry(B+"title/Object/L$Oo",1),Map.entry(B+"combat/entities/Ship",1),Map.entry(C+"fleet/CampaignFleet",1));
 public String id(){return "mod-profiler";} public boolean defaultEnabled(){return false;}public String description(){return "Bounded frame, substep, economy and callback timing";}public boolean targetCandidateFilter(String n){return EXPECT.containsKey(n);}
 public MatchPlan inspectDependencies(ClassLoader l,ClassNode c,MatchPlan p){
        if (io.combatturbo.agent.VersionProfile.current().isRc10()) return MatchPlan.miss("RC10 opt-in not ported");
        return l==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("system loader required");}
 public MatchPlan inspect(ClassNode c){int hits=count(c,false);return hits==EXPECT.getOrDefault(c.name,-9)?MatchPlan.hit("RC8 dispatcher","sites="+hits):MatchPlan.miss("dispatcher sites "+hits);}
 public void apply(ClassNode c,MatchPlan p){if(count(c,true)!=EXPECT.get(c.name))throw new IllegalStateException("changed plan");}
 public boolean postVerify(ClassNode c){int begins=0,starts=0,fin=0,ends=0,hot=0,hotEnds=0;for(var m:c.methods){hot+=StructuralMatcher.calls(m,INVOKESTATIC,R,"hotStart","(Ljava/lang/Object;I)J"); hotEnds+=StructuralMatcher.calls(m,INVOKESTATIC,R,"hotEnd","(JLjava/lang/Object;I)V");begins+=StructuralMatcher.calls(m,INVOKESTATIC,R,"begin","(Ljava/lang/Object;I)I");ends+=StructuralMatcher.calls(m,INVOKESTATIC,R,"end","(IZ)V");starts+=StructuralMatcher.calls(m,INVOKESTATIC,R,"frameStart","(I)V");fin+=StructuralMatcher.calls(m,INVOKESTATIC,R,"frameEnd","()V");}return hotEnds==hot&&hot+begins+starts+fin==EXPECT.get(c.name)&&ends==2*begins&&starts==fin;}
 // Sentinel -2 frame start, -3 frame commit, -1 ignore. Values >=0 are phase IDs.
 static int phase(String c,MethodNode m,MethodInsnNode x){
  String o=x.owner,n=x.name,d=x.desc;boolean adv=n.equals("advance")&&d.equals("(F)V");
  if(c.equals(B+"BaseGameState")||c.equals(B+"combat/CombatState")){
    if(!m.name.equals("traverse")||!m.desc.equals("()Ljava/lang/String;"))return -1;
    if(o.equals("com/fs/graphics/util/GLListManager")&&n.equals("nextFrame")&&d.equals("()V"))return -2;
    if(o.equals("org/lwjgl/opengl/Display")&&n.equals("update")&&d.equals("(Z)V"))return -3;
    if(c.equals(B+"BaseGameState")&&o.equals(c)&&n.equals("advance")&&d.equals("(FLcom/fs/starfarer/util/A/new;)V"))return 0;
  }else if(c.equals(C+"CampaignState")&&m.name.equals("advance")&&o.equals(C+"CampaignEngine")&&n.equals("advance")&&d.equals("(FLcom/fs/starfarer/util/A/new;)V"))return 1;
  else if(c.equals(C+"CampaignEngine")||c.equals(C+"BaseLocation")){
   if(o.equals(A+"EveryFrameScript")&&adv)return c.equals(C+"BaseLocation")?13:6;
   if(o.equals(A+"campaign/CampaignEventListener")&&x.getOpcode()==INVOKEINTERFACE)return 7;
   if(o.equals(C+"econ/Economy")&&adv)return 2;
  }else if(c.equals(C+"econ/Economy")){
   if(o.equals(C+"econ/reach/ReachEconomy")&&n.equals("updateLocationMap")&&d.equals("()V"))return 3;
   if(o.equals(C+"econ/reach/ReachEconomyStepper")&&n.equals("nextFrame")&&d.equals("(F)V"))return 4;
   if(o.equals(A+"campaign/econ/MarketAPI")&&adv)return 5;
   if(o.equals(A+"campaign/econ/MarketConditionPlugin")&&adv)return 9;
  }else if(c.equals(C+"econ/Market")&&adv){
   if(o.equals(A+"campaign/econ/Industry")||o.equals(A+"campaign/econ/MarketConditionPlugin")||o.equals(A+"campaign/SubmarketPlugin"))return 9;
  }else if(c.equals(C+"econ/reach/ReachEconomyStepper")&&o.equals(C+"econ/contract/iter/MultiFrameTask")&&adv)return 10;
  else if(c.equals(A+"campaign/listeners/ListenerUtil")&&o.startsWith(A+"campaign/listeners/")&&!o.equals(A+"campaign/listeners/ListenerManagerAPI")&&x.getOpcode()==INVOKEINTERFACE)return 7;
  else if(c.equals(B+"title/Object/L$Oo")&&o.equals(A+"combat/EveryFrameCombatPlugin")&&n.equals("advance")&&d.equals("(FLjava/util/List;)V"))return 8;
  else if(c.equals(B+"combat/entities/Ship")&&o.equals(A+"combat/HullModEffect")&&n.equals("advanceInCombat")&&d.equals("(Lcom/fs/starfarer/api/combat/ShipAPI;F)V"))return 11;
  else if(c.equals(C+"fleet/CampaignFleet")&&o.equals(A+"combat/HullModEffect")&&n.equals("advanceInCampaign")&&d.equals("(Lcom/fs/starfarer/api/fleet/FleetMemberAPI;F)V"))return 12;
  return -1;
 }
 static MethodInsnNode rt(String n,String d){return new MethodInsnNode(INVOKESTATIC,R,n,d,false);}
 static int count(ClassNode c,boolean write){
  int hits=0;for(var m:c.methods){int base=m.maxLocals;for(var i:m.instructions.toArray())if(i instanceof MethodInsnNode x){
   if(!write&&x.owner.equals(R))return -99;
   int k=phase(c.name,m,x);if(k==-1)continue;hits++;if(!write)continue;
   if(k==-2){var l=new InsnList(); if(c.name.equals(B+"BaseGameState")){l.add(new VarInsnNode(ALOAD,0));l.add(new TypeInsnNode(INSTANCEOF,C+"CampaignState"));}else l.add(new InsnNode(ICONST_2));l.add(rt("frameStart","(I)V"));m.instructions.insertBefore(i,l);}
   else if(k==-3)m.instructions.insert(i,rt("frameEnd","()V"));
   else if((k==9||k==12||k==13))instrumentHot(m,x,k,base);
   else instrument(m,x,k,base);
  }
  if(c.name.equals(C+"CampaignEngine")&&m.name.equals("advance")&&m.desc.equals("(FLcom/fs/starfarer/util/A/new;)V")){hits++;if(write)instrumentStep(m);}
  if(write&&(c.name.equals(B+"BaseGameState")||c.name.equals(B+"combat/CombatState"))&&m.name.equals("traverse")){
   frameGuard(m);
  }}
  return hits;
 }
 static void frameGuard(MethodNode m){
  for(var i:m.instructions.toArray())if(i.getOpcode()==ARETURN)m.instructions.insertBefore(i,rt("abortFrame","()V"));
  var a=new LabelNode();var b=new LabelNode();var h=new LabelNode();m.instructions.insert(a);m.instructions.add(b);m.instructions.add(h);m.instructions.add(rt("abortFrame","()V"));m.instructions.add(new InsnNode(ATHROW));m.tryCatchBlocks.add(new TryCatchBlockNode(a,b,h,null));
 }
 // Preserve receiver/arguments exactly; no synthetic exception edge in the hot dispatch loop.
 static void instrumentHot(MethodNode m,MethodInsnNode x,int k,int base){
  var args=Type.getArgumentTypes(x.desc);int next=base,receiver=next++,stamp=next;next+=2;
  int[] slots=new int[args.length];for(int i=0;i<args.length;i++){slots[i]=next;next+=args[i].getSize();}
  m.maxLocals=Math.max(m.maxLocals,next);var pre=new InsnList();
  for(int i=args.length-1;i>=0;i--)pre.add(new VarInsnNode(args[i].getOpcode(ISTORE),slots[i]));
  pre.add(new InsnNode(DUP));pre.add(new VarInsnNode(ASTORE,receiver));pre.add(new InsnNode(DUP));pre.add(new IntInsnNode(BIPUSH,k));
  pre.add(rt("hotStart","(Ljava/lang/Object;I)J"));pre.add(new VarInsnNode(LSTORE,stamp));
  for(int i=0;i<args.length;i++)pre.add(new VarInsnNode(args[i].getOpcode(ILOAD),slots[i]));
  m.instructions.insertBefore(x,pre);
  var post=new InsnList();post.add(new VarInsnNode(LLOAD,stamp));post.add(new VarInsnNode(ALOAD,receiver));post.add(new IntInsnNode(BIPUSH,k));
  post.add(rt("hotEnd","(JLjava/lang/Object;I)V"));m.instructions.insert(x,post);
 }
 static void instrumentStep(MethodNode m){
 // CampaignState itself fails the existing header-only verifier on an unrelated untouched method.
 // The same substep is counted at its callee instead. Original handlers precede our exit handler.
 int token=m.maxLocals++;var a=new LabelNode();var b=new LabelNode();var h=new LabelNode();
 var entry=new InsnList();entry.add(new VarInsnNode(ALOAD,0));entry.add(new InsnNode(ICONST_1));entry.add(rt("begin","(Ljava/lang/Object;I)I"));entry.add(new VarInsnNode(ISTORE,token));entry.add(a);m.instructions.insert(entry);
 var normal=new LabelNode();for(var i:m.instructions.toArray())if(i.getOpcode()==RETURN)m.instructions.set(i,new JumpInsnNode(GOTO,normal));
 m.instructions.add(b);m.instructions.add(normal);m.instructions.add(new VarInsnNode(ILOAD,token));m.instructions.add(new InsnNode(ICONST_0));m.instructions.add(rt("end","(IZ)V"));m.instructions.add(new InsnNode(RETURN));
 m.instructions.add(h);m.instructions.add(new VarInsnNode(ILOAD,token));m.instructions.add(new InsnNode(ICONST_1));m.instructions.add(rt("end","(IZ)V"));m.instructions.add(new InsnNode(ATHROW));m.tryCatchBlocks.add(new TryCatchBlockNode(a,b,h,null));
 }
 // Save only evaluated arguments, not lower stack values. Inline rethrow remains inside all original handlers.
 static void instrument(MethodNode m,MethodInsnNode x,int k,int base){
  var args=Type.getArgumentTypes(x.desc);int[] slots=new int[args.length];int next=base;
  for(int i=0;i<args.length;i++){slots[i]=next;next+=args[i].getSize();}int token=next++;m.maxLocals=Math.max(m.maxLocals,next);
  var pre=new InsnList();for(int i=args.length-1;i>=0;i--)pre.add(new VarInsnNode(args[i].getOpcode(ISTORE),slots[i]));
  pre.add(new InsnNode(DUP));pre.add(new IntInsnNode(BIPUSH,k));pre.add(rt("begin","(Ljava/lang/Object;I)I"));pre.add(new VarInsnNode(ISTORE,token));
  for(int i=0;i<args.length;i++)pre.add(new VarInsnNode(args[i].getOpcode(ILOAD),slots[i]));
  var a=new LabelNode();var b=new LabelNode();var h=new LabelNode();var out=new LabelNode();pre.add(a);m.instructions.insertBefore(x,pre);
  var post=new InsnList();post.add(b);post.add(new VarInsnNode(ILOAD,token));post.add(new InsnNode(ICONST_0));post.add(rt("end","(IZ)V"));post.add(new JumpInsnNode(GOTO,out));post.add(h);post.add(new VarInsnNode(ILOAD,token));post.add(new InsnNode(ICONST_1));post.add(rt("end","(IZ)V"));post.add(new InsnNode(ATHROW));post.add(out);m.instructions.insert(x,post);
  m.tryCatchBlocks.add(0,new TryCatchBlockNode(a,b,h,null));
 }
}