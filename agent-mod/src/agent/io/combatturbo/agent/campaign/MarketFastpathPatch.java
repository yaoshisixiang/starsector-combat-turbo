package io.combatturbo.agent.campaign;
import io.combatturbo.agent.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;
/** Only short-circuit code internal to the snapshot traversals. No state crosses an advance call. */
public final class MarketFastpathPatch implements CombatPatch {
 static final String M="com/fs/starfarer/campaign/econ/Market", S="com/fs/starfarer/api/combat/MutableStat", H="io/combatturbo/agent/campaign/MarketSnapshots";
 public String id(){return "campaign-market-fastpath";} public String description(){return "Private array snapshots for exact market lists and sparse MutableStat folds";} public boolean defaultEnabled(){return true;}
 public boolean targetCandidateFilter(String n){return S.equals(n)||M.equals(n);}
 static AbstractInsnNode next(AbstractInsnNode n){do{n=n.getNext();}while(n!=null&&n.getOpcode()<0);return n;}
 static AbstractInsnNode prev(AbstractInsnNode n){do{n=n.getPrevious();}while(n!=null&&n.getOpcode()<0);return n;}
 static boolean call(AbstractInsnNode i,int op,String o,String n,String d){return i instanceof MethodInsnNode m&&m.getOpcode()==op&&m.owner.equals(o)&&m.name.equals(n)&&m.desc.equals(d);}
 static MethodNode method(ClassNode c){return c.methods.stream().filter(m->m.name.equals(c.name.equals(M)?"advance":"recompute")&&m.desc.equals(c.name.equals(M)?"(F)V":"()V")).findFirst().orElseThrow();}
 public MatchPlan inspect(ClassNode c){try{edit(c,false);return MatchPlan.hit(id(),"RC8");}catch(RuntimeException e){return MatchPlan.miss("unexpected market/stat loop shape");}}
 public MatchPlan inspectDependencies(ClassLoader l,ClassNode c,MatchPlan p){return l!=ClassLoader.getSystemClassLoader()?MatchPlan.miss("system loader required"):p;}
 public void apply(ClassNode c,MatchPlan p){edit(c,true);}
 public boolean postVerify(ClassNode c){MethodNode m=method(c);return c.name.equals(M)?StructuralMatcher.calls(m,INVOKESTATIC,H,"iterator","(Ljava/util/List;)Ljava/util/Iterator;")==0&&StructuralMatcher.calls(m,INVOKEVIRTUAL,"java/util/ArrayList","toArray","()[Ljava/lang/Object;")==2&&StructuralMatcher.calls(m,INVOKESPECIAL,"java/util/ArrayList","<init>","(Ljava/util/Collection;)V")==2:StructuralMatcher.calls(m,INVOKEVIRTUAL,"java/util/LinkedHashMap","size","()I")==3&&StructuralMatcher.calls(unmodify(c),INVOKEVIRTUAL,"java/util/LinkedHashMap","isEmpty","()Z")==1;}
 static MethodNode unmodify(ClassNode c){return c.methods.stream().filter(m->m.name.equals("unmodifyFlat")&&m.desc.equals("(Ljava/lang/String;)V")).findFirst().orElseThrow();}
 static void emptyRemoval(ClassNode c,boolean apply){MethodNode m=unmodify(c);int found=0;
  for(var x:m.instructions.toArray())if(call(x,INVOKEVIRTUAL,S,"getFlatMods","()Ljava/util/HashMap;")){
   var key=next(x);var remove=next(key);var cast=next(remove);var store=next(cast);var load=next(store);var test=next(load);
   check(key instanceof VarInsnNode k&&k.getOpcode()==ALOAD&&k.var==1&&call(remove,INVOKEVIRTUAL,"java/util/HashMap","remove","(Ljava/lang/Object;)Ljava/lang/Object;")&&cast.getOpcode()==CHECKCAST&&store.getOpcode()==ASTORE&&load.getOpcode()==ALOAD&&test instanceof JumpInsnNode j&&test.getOpcode()==IFNULL&&next(j.label).getOpcode()==RETURN);found++;
   // reapplyEventMod calls unmodifyFlat("eMod") even when there were never any event modifiers.
   // Keep the real getter and its null/subclass failure path. Only java.util.LinkedHashMap
   // itself is eligible; invoking an arbitrary HashMap subclass's remove can be observable.
   if(apply){var l=new InsnList();var slow=new LabelNode();l.add(new InsnNode(DUP));l.add(new JumpInsnNode(IFNULL,slow));l.add(new InsnNode(DUP));l.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false));l.add(new LdcInsnNode(Type.getObjectType("java/util/LinkedHashMap")));l.add(new JumpInsnNode(IF_ACMPNE,slow));l.add(new InsnNode(DUP));l.add(new TypeInsnNode(CHECKCAST,"java/util/LinkedHashMap"));l.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/LinkedHashMap","isEmpty","()Z",false));l.add(new JumpInsnNode(IFEQ,slow));l.add(new InsnNode(POP));l.add(new InsnNode(RETURN));l.add(slow);m.instructions.insert(x,l);}
  }check(found==1);
 }
 // Exact RC8 loop only: ArrayList(Collection) itself obtains source.toArray() on this receiver type.
 // Traverse that same private snapshot; no wrapper or iterator can escape to a callback.
 // Unknown Lists still reach the original copy constructor/iterator, including their toArray hooks.
 static void marketLoop(MethodNode m, AbstractInsnNode alloc, AbstractInsnNode self, AbstractInsnNode src, AbstractInsnNode it,int site,boolean apply){
  final String arr="java/util/ArrayList", iter="java/util/Iterator";
  var store=next(it); var enter=next(store);
  check(store instanceof VarInsnNode v&&v.getOpcode()==ASTORE&&enter instanceof JumpInsnNode&&enter.getOpcode()==GOTO);
  int iv=((VarInsnNode)store).var;
  var first=next(enter);var read=next(first);var cast=next(read);var save=next(cast);
  var cond=next(((JumpInsnNode)enter).label);
  check(first instanceof VarInsnNode f&&f.getOpcode()==ALOAD&&f.var==iv&&call(read,INVOKEINTERFACE,iter,"next","()Ljava/lang/Object;")&&
    cast instanceof TypeInsnNode&&cast.getOpcode()==CHECKCAST&&save instanceof VarInsnNode&&save.getOpcode()==ASTORE&&cond instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==iv);
  var has=next(cond);var back=next(has);check(call(has,INVOKEINTERFACE,iter,"hasNext","()Z")&&back instanceof JumpInsnNode j&&j.getOpcode()==IFNE&&next(j.label)==first);
  // Refuse hidden effects, new control-flow or callbacks in the shared loop. Prologue probes before the original NEW are unaffected.
  String econ="com/fs/starfarer/api/campaign/econ/", type=econ+(site==0?"MarketConditionAPI":"Industry");
  check(((TypeInsnNode)cast).desc.equals(type)&&m.tryCatchBlocks.isEmpty());
  var receiver=next(save);check(receiver instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==((VarInsnNode)save).var);
  var fl=next(receiver);
  if(site==0){check(call(fl,INVOKEINTERFACE,type,"getPlugin","()L"+econ+"MarketConditionPlugin;"));fl=next(fl);}
  check(fl instanceof VarInsnNode v&&v.getOpcode()==FLOAD&&v.var==1&&call(next(fl),INVOKEINTERFACE,site==0?econ+"MarketConditionPlugin":type,"advance","(F)V")&&next(next(fl))==cond);
  // A jump into any point after NEW can bypass list capture. Outside branches may target NEW itself.
  Set<AbstractInsnNode> region=Collections.newSetFromMap(new IdentityHashMap<>());
  for(var k=next(alloc);k!=next(back);k=next(k))region.add(k);
  for(var k:m.instructions){
    if(k instanceof JumpInsnNode j&&region.contains(next(j.label)))check(k==enter||k==back);
    if(k instanceof TableSwitchInsnNode||k instanceof LookupSwitchInsnNode)throw new IllegalStateException("unexpected market switch");
  }
  if(!apply)return;
  var g=new InsnList();var slow=new LabelNode();var test=new LabelNode();var got=new LabelNode();var done=new LabelNode();
  int list=m.maxLocals++, snapshot=m.maxLocals++, index=m.maxLocals++;
  g.add(self.clone(null));g.add(src.clone(null));g.add(new VarInsnNode(ASTORE,list));
  g.add(new InsnNode(ICONST_0));g.add(new VarInsnNode(ISTORE,index));g.add(new InsnNode(ACONST_NULL));g.add(new VarInsnNode(ASTORE,snapshot));
  g.add(new VarInsnNode(ALOAD,list));g.add(new JumpInsnNode(IFNULL,slow));
  g.add(new VarInsnNode(ALOAD,list));g.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false));
  g.add(new LdcInsnNode(Type.getObjectType(arr)));g.add(new JumpInsnNode(IF_ACMPNE,slow));
  g.add(new VarInsnNode(ALOAD,list));g.add(new TypeInsnNode(CHECKCAST,arr));
  g.add(new MethodInsnNode(INVOKEVIRTUAL,arr,"isEmpty","()Z",false));g.add(new JumpInsnNode(IFNE,done));
  g.add(new VarInsnNode(ALOAD,list));g.add(new TypeInsnNode(CHECKCAST,arr));
  g.add(new MethodInsnNode(INVOKEVIRTUAL,arr,"toArray","()[Ljava/lang/Object;",false));g.add(new VarInsnNode(ASTORE,snapshot));
  g.add(new InsnNode(ACONST_NULL));g.add(new VarInsnNode(ASTORE,iv));g.add(new JumpInsnNode(GOTO,test));
  g.add(slow);m.instructions.insertBefore(alloc,g);
  m.instructions.set(self,new VarInsnNode(ALOAD,list));m.instructions.remove(src);m.instructions.insert(back,done);
  // One shared callback body, even when the optional callback profiler wraps this class later.
  var b=new InsnList();var useIter=new LabelNode();
  b.add(new VarInsnNode(ALOAD,snapshot));b.add(new JumpInsnNode(IFNULL,useIter));b.add(new VarInsnNode(ALOAD,snapshot));
  b.add(new VarInsnNode(ILOAD,index));b.add(new InsnNode(AALOAD));b.add(new IincInsnNode(index,1));b.add(new JumpInsnNode(GOTO,got));b.add(useIter);
  m.instructions.insertBefore(first,b);m.instructions.insert(read,got);
  var h=new InsnList();var iterTest=new LabelNode();h.add(test);h.add(new VarInsnNode(ALOAD,snapshot));h.add(new JumpInsnNode(IFNULL,iterTest));
  h.add(new VarInsnNode(ILOAD,index));h.add(new VarInsnNode(ALOAD,snapshot));h.add(new InsnNode(ARRAYLENGTH));
  h.add(new JumpInsnNode(IF_ICMPLT,((JumpInsnNode)back).label));h.add(new JumpInsnNode(GOTO,done));h.add(iterTest);m.instructions.insertBefore(cond,h);
 }

 static void check(boolean b){if(!b)throw new IllegalStateException();}
 static void edit(ClassNode c,boolean apply){
  if(c.name.equals(S))emptyRemoval(c,apply); MethodNode m=method(c);int cnt=0;
  for(var x:m.instructions.toArray()){
   if(c.name.equals(M)&&call(x,INVOKESPECIAL,"java/util/ArrayList","<init>","(Ljava/util/Collection;)V")){
    var it=next(x);var src=prev(x);var a=prev(src);var dup=prev(a);var alloc=prev(dup);
    check(call(it,INVOKEVIRTUAL,"java/util/ArrayList","iterator","()Ljava/util/Iterator;")&&a instanceof VarInsnNode v&&v.var==0&&v.getOpcode()==ALOAD&&dup.getOpcode()==DUP&&alloc instanceof TypeInsnNode t&&t.getOpcode()==NEW&&t.desc.equals("java/util/ArrayList"));
    check(cnt==0?call(src,INVOKEVIRTUAL,M,"getConditions","()Ljava/util/List;"):src instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD&&f.owner.equals(M)&&f.name.equals("industries")&&f.desc.equals("Ljava/util/List;"));
    marketLoop(m,alloc,a,src,it,cnt,apply);cnt++;
   }else if(c.name.equals(S)&&call(x,INVOKEVIRTUAL,"java/util/HashMap","values","()Ljava/util/Collection;")){
    // Run the original virtual getter even for subclasses; specialize only its exact JDK map.
    var getter=prev(x);var jump=prev(prev(getter));check(jump instanceof JumpInsnNode&&jump.getOpcode()==IFNULL);
    var exit=((JumpInsnNode)jump).label; var iter=next(x);var store=next(iter);var go=next(store);
    var entry=next(go);var load=next(entry);var cast=next(load);var save=next(cast);var body=next(save);
    check(call(iter,INVOKEINTERFACE,"java/util/Collection","iterator","()Ljava/util/Iterator;")&&store.getOpcode()==ASTORE&&go.getOpcode()==GOTO&&entry.getOpcode()==ALOAD&&call(load,INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;")&&cast.getOpcode()==CHECKCAST&&save.getOpcode()==ASTORE);
    String[] gs={"getPercentMods","getFlatMods","getMultMods"};check(call(getter,INVOKEVIRTUAL,S,gs[cnt],"()Ljava/util/HashMap;"));
    if(apply){
     var l=new InsnList();var slow=new LabelNode();var empty=new LabelNode();var single=new LabelNode();l.add(new InsnNode(DUP));l.add(new JumpInsnNode(IFNULL,slow));l.add(new InsnNode(DUP));l.add(new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false));l.add(new LdcInsnNode(Type.getObjectType("java/util/LinkedHashMap")));l.add(new JumpInsnNode(IF_ACMPNE,slow));l.add(new InsnNode(DUP));l.add(new TypeInsnNode(CHECKCAST,"java/util/LinkedHashMap"));l.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/LinkedHashMap","size","()I",false));l.add(new TableSwitchInsnNode(0,1,slow,empty,single));
     l.add(empty);l.add(new InsnNode(POP));l.add(new JumpInsnNode(GOTO,exit));l.add(single);
     l.add(x.clone(null));l.add(iter.clone(null));l.add(load.clone(null));l.add(cast.clone(null));l.add(save.clone(null));
     var stop=next(((JumpInsnNode)go).label);for(var k=body;k!=stop;k=next(k)){check(k!=null&&!(k instanceof JumpInsnNode));l.add(k.clone(null));}
     l.add(new JumpInsnNode(GOTO,exit));l.add(slow);m.instructions.insertBefore(x,l);
    }cnt++;
   }
  }check(cnt==(c.name.equals(M)?2:3));
 }
}