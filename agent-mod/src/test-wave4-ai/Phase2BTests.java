package io.combatturbo.agent;
import io.combatturbo.agent.ai.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.lang.reflect.*;
import java.lang.invoke.*;
import java.io.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
/** No game bootstrap: instantiate real targets in a disposable child namespace, with only documented environment inputs stubbed. */
public class Phase2BTests{
    static final String A="com/fs/starfarer/combat/ai/",M=A+"movement/maneuvers/",SEQ=M+"oooO",ESC=M+"EscortTargetManeuverV3",S="com/fs/starfarer/combat/entities/Ship",D=A+"D",O=D+"$Oo",W="com/fs/starfarer/loading/specs/BaseWeaponSpec",F="com/fs/starfarer/campaign/fleet/FleetMember",DY="com/fs/starfarer/util/DynamicStats",FL="com/fs/starfarer/api/combat/ShipwideAIFlags",SELF="io/combatturbo/agent/Phase2BTests";
    static final boolean rc=VersionProfile.current().isRc10();static String sym(String a,String b){return rc?b:a;}
    static final ClassLoader parent=ClassLoader.getSystemClassLoader();static void ck(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static String dot(String s){return s.replace('/','.');}
    static byte[] raw(String n)throws IOException{try(var in=parent.getResourceAsStream(n+".class")){if(in==null)throw new FileNotFoundException(n);return in.readAllBytes();}}
    static class World extends ClassLoader{Map<String,byte[]> edits=new HashMap<>();World(){super(parent);}
        protected Class<?> loadClass(String s,boolean resolve)throws ClassNotFoundException{
            if(!s.startsWith("com.fs.")&&!s.startsWith("phase2b.fixture."))return super.loadClass(s,resolve);
            synchronized(getClassLoadingLock(s)){Class<?> c=findLoadedClass(s);if(c==null)try{String n=s.replace('.','/');byte[] b=edits.get(n);if(b==null)b=raw(n);c=defineClass(s,b,0,b.length);}catch(IOException e){throw new ClassNotFoundException(s,e);}if(resolve)resolveClass(c);return c;}
        }
        Class<?> t(String n)throws Exception{return loadClass(dot(n));}
    }
    static Field field(Class<?> c,String n)throws Exception{while(c!=null){try{var f=c.getDeclaredField(n);f.setAccessible(true);return f;}catch(NoSuchFieldException ex){c=c.getSuperclass();}}throw new NoSuchFieldException(n);}
    static Object obj(Class<?> c)throws Exception{var u=Class.forName("sun.misc.Unsafe");return u.getMethod("allocateInstance",Class.class).invoke(field(u,"theUnsafe").get(null),c);}
    static void set(Object o,String n,Object v)throws Exception{field(o.getClass(),n).set(o,v);}
    static Method meth(Class<?> c,String name,Class<?>... params)throws Exception{var m=c.getDeclaredMethod(name,params);m.setAccessible(true);return m;}
    static Object go(Object o,String name,Object... args)throws Exception{for(var m:o.getClass().getMethods())if(m.getName().equals(name)&&m.getParameterCount()==args.length)return m.invoke(o,args);throw new NoSuchMethodException(name);}
    static ClassNode node(byte[] b){return BytecodeChecks.read(b);}
    static byte[] emit(ClassNode n){var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);n.accept(w);return w.toByteArray();}
    static String readField(Class<?> c,String n,String d)throws Exception{var cn=node(raw(c.getName().replace('.','/')));for(var m:cn.methods)if(m.name.equals(n)&&m.desc.equals(d))for(var i:m.instructions)if(i instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD)return f.name;throw new AssertionError(n);}
    static void flags(World w)throws Exception{var c=w.t(FL);var e=w.t(FL+"$AIFlags");var flags=c.getConstructor().newInstance();Object[] keys=e.getEnumConstants();Object k=keys[0],one=new Object(),two=new Object();
        go(flags,"setFlag",(Object)null);ck((boolean)go(flags,"hasFlag",(Object)null),"null");go(flags,"advance",.5f);ck((boolean)go(flags,"hasFlag",(Object)null),"strict half second");go(flags,"advance",.01f);ck(!(boolean)go(flags,"hasFlag",(Object)null),"expired null");
        go(flags,"setFlag",k,2f,one);go(flags,"advance",1f);go(flags,"setFlag",k,.1f,two);go(flags,"advance",1.9f);ck(go(flags,"getCustom",k)==two,"duration not overwritten");go(flags,"advance",.11f);ck(!(boolean)go(flags,"hasFlag",k),"expiry");
        for(Object key:keys)go(flags,"setFlag",key,.75f,one);for(Object key:keys)ck(go(flags,"getCustom",key)==one,"all flags");
        var raw=(Map<?,?>)field(c,"flags").get(flags);ck(raw instanceof EnumFlagSlots&&raw.size()==keys.length&&((EnumFlagSlots)raw).slots.getClass().getComponentType()==w.t(FL+"$FlagData"),"typed slots");
        SharedStateRuntime.beginWave();try{Thread writer=new Thread(()->{SharedStateRuntime.enterParallelCall();try{go(flags,"setFlag",k,1f,two);}catch(Exception x){throw new RuntimeException(x);}finally{SharedStateRuntime.exitParallelCall();}});writer.start();writer.join();
            SharedStateRuntime.enterParallelCall();try{ck(go(flags,"getCustom",k)==one&&(boolean)go(flags,"hasFlag",k),"foreign snapshot");}finally{SharedStateRuntime.exitParallelCall();}
        }finally{SharedStateRuntime.endWave();}ck(go(flags,"getCustom",k)==two,"published");for(Object key:keys)go(flags,"unsetFlag",key);ck(raw.isEmpty(),"empty");
        System.out.println("PASS Phase2B flags: "+keys.length+" enum constants + null, repeat duration, expiry, foreign snapshot and live Map");
    }
    static void tags(World w)throws Exception{var c=w.t(W);var x=c.getConstructor(String.class).newInstance("test");Set<String> a=(Set<String>)go(x,"getTags");ck(a instanceof LinkedHashSet&&!(boolean)go(x,"hasTag","fixed_range"),"absent");go(x,"addTag","a");go(x,"addTag","fixed_range");var y=go(x,"clone");ck(go(y,"getTags")==a,"stock clone alias");ck((boolean)go(y,"hasTag","fixed_range"),"clone true");
        var it=a.iterator();ck(it.next().equals("a")&&it.next().equals("fixed_range"),"encounter order");it.remove();ck(!(boolean)go(y,"hasTag","fixed_range")&&!(boolean)go(x,"hasTag","fixed_range"),"iterator");a.addAll(List.of("b","fixed_range","c"));ck((boolean)go(y,"hasTag","fixed_range"),"addAll");a.removeAll(List.of("fixed_range"));ck(!(boolean)go(x,"hasTag","fixed_range"),"removeAll");a.add("fixed_range");a.retainAll(Set.of("fixed_range","b"));ck(a.stream().toList().equals(List.of("b","fixed_range")),"retain");a.removeIf("fixed_range"::equals);ck(!(boolean)go(y,"hasTag","fixed_range"),"removeIf");a.add("fixed_range");a.clear();ck(!(boolean)go(x,"hasTag","fixed_range"),"clear");a.add("fixed_range");
        if(Runtime.version().feature()>=21){var api=Class.forName("java.util.SequencedSet");var reverse=(Set<?>)api.getMethod("reversed").invoke(a);it=(Iterator)reverse.iterator();it.next();it.remove();ck(!(boolean)go(y,"hasTag","fixed_range"),"reversed iterator.remove");api.getMethod("addFirst",Object.class).invoke(a,"fixed_range");ck((boolean)go(x,"hasTag","fixed_range"),"sequenced addFirst");}
        // The real range caller must return before touching any other weapon accessor when the tag is present.
        var ship=w.t(S);Object sh=obj(ship);var stats=w.t("com/fs/starfarer/combat/entities/ship/"+sym("o0OO","E"));
        var range=Arrays.stream(stats.getDeclaredMethods()).filter(m->m.getName().equals("computeExtraRangeMult")).findFirst().orElseThrow();var weapon=range.getParameterTypes()[1];
        Object proxy=Proxy.newProxyInstance(w,new Class[]{weapon},(p,m,args)->{if(m.getName().equals("getSpec"))return y;throw SENTINEL;});
        ck((float)range.invoke(null,sh,proxy)==1f,"actual fixed_range early return");a.remove("fixed_range");try{range.invoke(null,sh,proxy);throw new AssertionError("missing vanilla continuation");}catch(InvocationTargetException ex){ck(ex.getCause()==SENTINEL,"range normal continuation");}a.add("fixed_range");
        var rangeHandle=MethodHandles.publicLookup().unreflect(range);var h=MethodHandles.publicLookup().unreflect(c.getMethod("hasTag",String.class));var pool=Executors.newFixedThreadPool(8);var start=new CyclicBarrier(8);try{List<Callable<Void>>jobs=new ArrayList<>();for(int i=0;i<8;i++)jobs.add(()->{start.await();try{for(int z=0;z<20000;z++){ck((boolean)h.invoke((z&1)==0?x:y,"fixed_range"),"reader");ck((float)rangeHandle.invoke(sh,proxy)==1f,"range reader");}}catch(Throwable t){throw new AssertionError(t);}return null;});for(var f:pool.invokeAll(jobs))f.get();}finally{pool.shutdownNow();}
        System.out.println("PASS Phase2B tags: real ctor/addTag/hasTag/clone, same ordered set, mutation surface, 8 x 20000 cached reads");
    }
    static void escort(World w)throws Exception{var ship=w.t(S);var basic=w.t(A+"BasicShipAI");var fighter=w.t(A+"FighterAI");var man=w.t(M+sym("M","N"));var seq=w.t(SEQ);var entry=w.t(SEQ+"$o");var esc=w.t(ESC);var helper=w.t(A+sym("OO0O","N"));Object actor=obj(ship),dest=obj(ship),bi=obj(basic),fi=obj(fighter),se=obj(seq),ev=obj(esc);set(bi,"sequence",se);set(fi,"sequence",se);set(actor,"ai",bi);set(ev,sym("if.return","ôØ0000"),dest);
        Object other=Proxy.newProxyInstance(w,new Class<?>[]{man},(p,m,a)->null);var ec=entry.getDeclaredConstructor(seq,man,float.class);ec.setAccessible(true);Object a=ec.newInstance(se,ev,0f),b=ec.newInstance(se,other,0f);
        var cur=field(seq,"Ò00000");ck(Modifier.isVolatile(cur.getModifiers()),"publication");var ai=field(ship,"ai");var main=meth(helper,sym("super","o00000"),ship,ship,int.class);var choose=meth(helper,sym("Oo0000","return.super"),ship);var test=meth(helper,sym("void.super","oo0000"),ship);var is=meth(helper,sym("Ö00000","return"),ship);
        var o=w.t("com/fs/starfarer/combat/CombatFleetManager$O0");Object fleet=obj(o);set(fleet,readField(o,"getShip","()L"+S+";"),actor);var engaged=meth(helper,sym("super","o00000"),o);var flags=meth(helper,sym("super.super","ØO0000"),ship);
        cur.set(se,a);ck(Boolean.TRUE.equals(main.invoke(null,actor,dest,0))&&choose.invoke(null,actor)==dest,"positive helper");cur.set(se,b);ck(Boolean.FALSE.equals(main.invoke(null,actor,dest,0))&&choose.invoke(null,actor)==null,"negative helper");
        var stop=new AtomicBoolean();var writes=new AtomicInteger();var fail=new AtomicReference<Throwable>();var ready=new CountDownLatch(1);var th=new Thread(()->{try{while(!stop.get()){int j=writes.getAndIncrement();ai.set(actor,(j&1)==0?bi:fi);cur.set(se,j%3==0?a:j%3==1?null:b);ready.countDown();}}catch(Throwable x){fail.set(x);ready.countDown();}});th.start();try{ready.await();for(int j=0;j<30000;j++){main.invoke(null,actor,dest,0);Object r=choose.invoke(null,actor);ck(r==null||r==dest,"legal ship");test.invoke(null,actor);is.invoke(null,actor);engaged.invoke(null,fleet);flags.invoke(null,actor);}}finally{stop.set(true);th.join();}ck(fail.get()==null&&writes.get()>2,"writer");
        System.out.println("PASS Phase2B escort: 6 actual transformed helper methods x 30000, "+writes.get()+" basic/fighter + escort/null/other publications, zero exceptions");
    }
    static void dynamic(World w)throws Exception{dynamic(w,false);} static void dynamic(World w,boolean sprite)throws Exception{var dc=w.t(DY);var d=dc.getConstructor().newInstance();var mods=(Map)go(d,"getMods");var stats=(Map)go(d,"getStats");ck((float)go(d,"getValue","x")==1f&&(float)go(d,"getValue","x",.4f)==.4f&&mods.isEmpty(),"absent");
        stats.put("z",null);mods.put("z",null);for(int i=0;i<2;i++)try{if(i==0)go(d,"getValue","z");else go(d,"getValue","z",1f);throw new AssertionError("null");}catch(InvocationTargetException e){ck(e.getCause() instanceof NullPointerException,"null cause");}mods.clear();stats.clear();
        Object m=go(d,"getMod","real");go(m,"modifyFlat","bonus",2f);ck(go(d,"getMod","real")==m&&(float)go(d,"getValue","real",.5f)==2.5f,"vanilla lazy insertion");
        Object st=go(d,"getStat","real");go(st,"modifyFlat","bonus",2f);ck((float)go(d,"getValue","real")==3f,"stat value");
        var mem=w.t(F);Object f=obj(mem);var sf=field(mem,"stats");Object ms=obj(sf.getType());sf.set(f,ms);String dyn=readField(ms.getClass(),"getDynamic","()L"+DY+";");set(ms,dyn,d);String mut="com/fs/starfarer/api/combat/MutableStat";String supplies=readField(ms.getClass(),"getSuppliesToRecover","()L"+mut+";");var mk=w.t(mut).getConstructor(float.class);String key="deployment_points_mod";for(float base:new float[]{0f,.4f,2f}){set(ms,supplies,mk.newInstance(base));float got=(float)go(f,"getDeploymentPointsCost");ck(got==Math.round(base)&&!mods.containsKey(key),"full DP "+base+" -> "+got);}
        var type=field(mem,"type");type.set(f,Enum.valueOf((Class)type.getType(),"FIGHTER_WING"));var wf=field(mem,"wingSpec");Object wing=obj(wf.getType());wf.set(f,wing);set(wing,readField(wing.getClass(),"getNumFighters","()I"),3);ck((float)go(f,"getDeploymentPointsCost")==6f,"fighter wing 2*3");ck((float)go(f,"$ctTestDpTail",.4f)==(rc?1f:.4f),"real clamp tail");
        ck((float)go(d,"getModEffectiveOrDefault","act_as_combat_ship",0f)==0&&!mods.containsKey("act_as_combat_ship"),"noncombat lookup");
        var sc=w.t(S);Object sh=obj(sc);set(sh,"stats",ms);var spec=field(sc,"spec");spec.set(sh,obj(spec.getType()));for(boolean detail:new boolean[]{false,true})ck((boolean)go(sh,"isNonCombat",detail)&&(mods.containsKey("act_as_combat_ship")==sprite),"actual noncombat missing");
        go(go(d,"getMod","act_as_combat_ship"),"modifyFlat","test",2f);for(boolean detail:new boolean[]{false,true})ck(!(boolean)go(sh,"isNonCombat",detail),"actual combat override");
        System.out.println("PASS Phase2B DynamicStats: original explicit-null NPE, direct getMod lazy, no caller insert; full DP 0/.4/2 -> 0/0/2, wing 2*3=6; injected actual tail .4 -> "+(rc?"1":".4"));
    }
    static void addDpTail(ClassNode n){var source=n.methods.stream().filter(m->m.name.equals("getDeploymentPointsCost")).findFirst().orElseThrow();var tail=new MethodNode(ACC_PUBLIC,"$ctTestDpTail","(F)F",null,null);tail.instructions.add(new VarInsnNode(FLOAD,1));
        Map<LabelNode,LabelNode> labels=new HashMap<>();for(var x:source.instructions)if(x instanceof LabelNode l)labels.put(l,new LabelNode());boolean after=false;for(var x:source.instructions){if(after&&!(x instanceof FrameNode)&&!(x instanceof LineNumberNode))tail.instructions.add(x.clone(labels));if(x.getOpcode()==FMUL)after=true;}n.methods.add(tail);}
    static World world(boolean patched)throws Exception{return world(patched,false);} static World world(boolean patched,boolean sprite)throws Exception{var w=new World();var patches=Wave4Ai.patches();var conf=new Properties();if(sprite)conf.setProperty("patch.render-v2-sprite","true");for(var p:patches)conf.setProperty("patch."+p.id(),"true");var engine=new PatchEngine(new Config(conf),patches);
        for(String n:List.of(A+sym("OO0O","N"),SEQ,D,FL,DY,S,F,W)){byte[] b=raw(n);if(patched){var out=engine.transform(parent,n,null,null,b);if(out==null){ck(!Boolean.parseBoolean(System.getProperty("combatturbo.ai.fastDynamicStats","true"))&&n.equals(F),"missing real transform "+n);}else b=out;}var cn=node(b);
            if(n.equals(S)||n.equals(A+sym("OO0O","N")))cn.methods.removeIf(m->m.name.equals("<clinit>"));if(n.equals(S)){for(var m:cn.methods){if(m.name.equals("getPersonality")&&m.desc.equals("()Ljava/lang/String;")){m.instructions.clear();m.tryCatchBlocks.clear();m.localVariables=null;m.visitLdcInsn("steady");m.visitInsn(ARETURN);}
                if(m.name.equals("isNonCombat")&&m.desc.equals("(Z)Z"))for(var i:m.instructions.toArray())if(i instanceof MethodInsnNode x&&x.owner.equals("com/fs/starfarer/combat/CombatEngine")){
                    if(x.name.equals("getInstance"))m.instructions.set(x,new InsnNode(ACONST_NULL));else if(x.name.equals("getFleetManager")){m.instructions.insertBefore(x,new InsnNode(POP2));m.instructions.set(x,new InsnNode(ACONST_NULL));}}
            }}if(n.equals(F))addDpTail(cn);if(n.equals(D))environment(cn);w.edits.put(n,emit(cn));}for(String ai:List.of(A+"BasicShipAI",A+"FighterAI")){var n=node(raw(ai));for(var m:n.methods)if(m.name.equals("isEngaged")&&m.desc.equals("()Z")){m.instructions.clear();m.tryCatchBlocks.clear();m.localVariables=null;m.visitInsn(ai.endsWith("FighterAI")?ICONST_0:ICONST_1);m.visitInsn(IRETURN);}w.edits.put(ai,emit(n));}var record=node(raw(O));for(var m:record.methods)if(m.name.equals("<init>"))m.instructions.insert(sc("allocated","()V"));w.edits.put(record.name,emit(record));var spec=node(raw("com/fs/starfarer/loading/specs/HullVariantSpec"));for(var m:spec.methods)if(m.name.equals("isNonCombat")&&m.desc.equals("()Z")){m.instructions.clear();m.tryCatchBlocks.clear();m.localVariables=null;m.visitInsn(ICONST_1);m.visitInsn(IRETURN);}w.edits.put(spec.name,emit(spec));return w;}
    public static int mode,witness,depth; public static final IllegalStateException SENTINEL=new IllegalStateException("fixture game callback");
    public static void profilePush(){depth++;}public static void profilePop(){depth--;}public static void mark(int v){witness=v;}
    public static boolean controls(){if(mode==4)throw SENTINEL;return mode==0;}public static float distance(){return mode==1?20000f:15f;}public static boolean blocked(){return mode==2;}
    static MethodInsnNode sc(String name,String desc){return new MethodInsnNode(INVOKESTATIC,SELF,name,desc,false);}
    static void environment(ClassNode n){
        // Feed deterministic game-environment accessor values only. Original D arithmetic, branch targets, exception handlers,
        // record stores, switch tables and all four terminal memo stores remain executable; count the chosen terminal store.
        var comp=n.methods.stream().filter(m->m.name.equals(sym("new","Ò00000"))&&m.desc.contains("D$Oo;)V")).findFirst().orElseThrow();
        int seen=0;for(var op:comp.instructions.toArray())if(op instanceof MethodInsnNode x){
            if(x.name.equals("put")&&(x.owner.equals("java/util/Map")||x.owner.endsWith("/ThreatMemo"))){var l=new InsnList();l.add(new LdcInsnNode(++seen));l.add(sc("mark","(I)V"));comp.instructions.insertBefore(x,l);continue;}
            if(x.owner.equals("com/fs/profiler/Profiler")){if(x.desc.startsWith("(Ljava/lang/String;"))comp.instructions.insertBefore(x,new InsnNode(POP));comp.instructions.set(x,sc(x.desc.equals("()V")?"profilePop":"profilePush","()V"));continue;}
            if(!x.owner.startsWith("com/fs/")||x.owner.equals(D)||x.owner.equals(O)||x.name.equals("<init>"))continue;
            var l=new InsnList();var args=org.objectweb.asm.Type.getArgumentTypes(x.desc);for(int j=args.length-1;j>=0;j--)l.add(new InsnNode(args[j].getSize()==2?POP2:POP));if(x.getOpcode()!=INVOKESTATIC)l.add(new InsnNode(POP));var ret=org.objectweb.asm.Type.getReturnType(x.desc);String rd=ret.getDescriptor();
            if(x.name.equals("controlsLocked"))l.add(sc("controls","()Z"));
            else if(x.owner.contains("/prototype/Utils")&&x.desc.equals("(Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;)F"))l.add(sc("distance","()F"));
            else if(x.owner.equals(A+sym("OO0O","N"))&&rd.equals("Z"))l.add(sc("blocked","()Z"));
            else if(rd.equals("Lorg/lwjgl/util/vector/Vector2f;")){l.add(new TypeInsnNode(NEW,"org/lwjgl/util/vector/Vector2f"));l.add(new InsnNode(DUP));l.add(new MethodInsnNode(INVOKESPECIAL,"org/lwjgl/util/vector/Vector2f","<init>","()V",false));}
            else if(rd.equals("Ljava/util/List;"))l.add(new MethodInsnNode(INVOKESTATIC,"java/util/Collections","emptyList","()Ljava/util/List;",false));
            else if(rd.equals("F"))l.add(new LdcInsnNode(x.name.equals("getCollisionRadius")?20f:1.25f));
            else if(rd.equals("I")||rd.equals("Z"))l.add(new InsnNode(x.name.equals("ordinal")?ICONST_3:ICONST_0));
            else if(rd.startsWith("L")||rd.startsWith("["))l.add(new InsnNode(ACONST_NULL));else if(!rd.equals("V"))throw new AssertionError(rd);
            comp.instructions.insertBefore(x,l);comp.instructions.remove(x);
        }ck(seen==4,"four D stores");
        var batch=n.methods.stream().filter(m->m.name.equals(sym("o00000","super"))&&m.desc.equals("(F)V")).findFirst().orElseThrow();
        for(var op:batch.instructions.toArray())if(op instanceof MethodInsnNode x&&x.owner.startsWith("com/fs/")&&!x.owner.equals(O)){
            if(x.owner.equals(D)){if(x.desc.contains("D$Oo;")){var pre=new InsnList();pre.add(new VarInsnNode(ALOAD,8));pre.add(sc("modeForKey","(Ljava/lang/Object;)V"));batch.instructions.insertBefore(x,pre);}continue;}
            if(x.name.equals("getOwner")){batch.instructions.set(x,sc("owner","(Ljava/lang/Object;)I"));continue;}
            var l=new InsnList();var args=org.objectweb.asm.Type.getArgumentTypes(x.desc);for(int j=args.length-1;j>=0;j--)l.add(new InsnNode(args[j].getSize()==2?POP2:POP));if(x.getOpcode()!=INVOKESTATIC)l.add(new InsnNode(POP));String ret=org.objectweb.asm.Type.getReturnType(x.desc).getDescriptor();if(x.name.equals("getList"))l.add(sc("ships","()Ljava/util/List;"));else if(ret.startsWith("L"))l.add(new InsnNode(ACONST_NULL));else if(ret.equals("Z"))l.add(new InsnNode(ICONST_0));else if(ret.equals("F"))l.add(new LdcInsnNode(10f));else throw new AssertionError("unhandled batch "+x.name);batch.instructions.insertBefore(x,l);batch.instructions.remove(x);
        }
    }
    static Object[] bits(Object out,Object key)throws Exception{var fs=Arrays.stream(out.getClass().getDeclaredFields()).filter(f->!Modifier.isStatic(f.getModifiers())).sorted(Comparator.comparing(Field::getName)).toList();ck(fs.size()==8,"8 fields");Object[] r=new Object[8];int i=0;for(var f:fs){f.setAccessible(true);r[i++]=f.getType()==float.class?Integer.valueOf(Float.floatToRawIntBits(f.getFloat(out))):f.getType()==boolean.class?f.getBoolean(out):f.get(out)==key?"key":f.get(out)==null?"null":"foreign";}return r;}
    public static Object first,second,owner;public static int allocations;
    public static int owner(Object s){return s==owner?0:1;}public static void modeForKey(Object k){mode=k==first?0:1;}public static List<Object> ships(){return List.of(first,second);}
    public static void allocated(){allocations++;}
    static ThreatMemo newMemo(Class<?> dc,Class<?> sh,Class<?> rec,boolean rc,boolean excl,boolean skip){try{if(excl){var c=ExclusiveThreatMemo.class.getDeclaredConstructor(Class.class,Class.class,Class.class,boolean.class,boolean.class);c.setAccessible(true);return (ThreatMemo)c.newInstance(dc,sh,rec,rc,skip);}var c=ThreatMemo.class.getDeclaredConstructor(Class.class,Class.class,Class.class,boolean.class,boolean.class,boolean.class);c.setAccessible(true);return (ThreatMemo)c.newInstance(dc,sh,rec,rc,true,skip);}catch(Exception e){throw new AssertionError(e);}}
    record Eval(Object d,Object actor,Object key,Map raw,Method calculate,ThreatMemo memo){}
    static Eval eval(World w,boolean fast)throws Exception{var dc=w.t(D);var sh=w.t(S);Object d=obj(dc),actor=obj(sh),key=obj(sh);set(d,"o00000",actor);Map map=new HashMap();set(d,sym("public","ÓO0000"),map);set(d,sym("int","õ00000"),new HashMap<>());ThreatMemo memo=null;if(fast){memo=newMemo(dc,sh,w.t(O),rc,Boolean.getBoolean("combatturbo.test.route1a.memo"),false);set(d,"$ctThreatMemo",memo);}
        String name=Arrays.stream(dc.getDeclaredMethods()).filter(m->Arrays.equals(m.getParameterTypes(),new Class<?>[]{sh})&&m.getReturnType().getName().equals(dot(O))&&nodeMethodAlloc(dc,m)).findFirst().orElseThrow().getName();
        return new Eval(d,actor,key,map,meth(dc,name,sh),memo);}
    static boolean nodeMethodAlloc(Class<?> c,Method m){try{var n=node(raw(D));return n.methods.stream().filter(v->v.name.equals(m.getName())&&v.desc.equals("(L"+S+";)L"+O+";")).anyMatch(v->Arrays.stream(v.instructions.toArray()).anyMatch(i->i.getOpcode()==NEW));}catch(Exception e){throw new RuntimeException(e);}}
    static void threat(World off,World on)throws Exception{
        var x=eval(off,false);var y=eval(on,true);
        for(int p=0;p<4;p++){mode=p;x.raw.clear();y.memo.clear(y.raw);witness=0;Object o=x.calculate.invoke(x.d,x.key);ck(witness==p+1&&depth==0,"vanilla branch/Profiler "+p);witness=0;Object q=y.calculate.invoke(y.d,y.key);ck(witness==p+1&&depth==0&&y.raw.isEmpty(),"optimized branch/Profiler "+p);Object[] expected=bits(o,x.key);ck(Arrays.equals(expected,bits(q,y.key)),"eight-field raw equality "+p);
            q.getClass().getMethod("new",float.class).invoke(q,Float.NaN);witness=0;Object again=y.calculate.invoke(y.d,y.key);ck(again!=q&&witness==0&&Arrays.equals(expected,bits(again,y.key)),"detached value");}
        field(ThreatMemo.class,"epoch").setInt(y.memo,Integer.MAX_VALUE);y.memo.clear(y.raw);ck(field(ThreatMemo.class,"epoch").getInt(y.memo)==1,"wrap");mode=4;
        try{y.calculate.invoke(y.d,y.key);throw new AssertionError("missing callback");}catch(InvocationTargetException e){ck(e.getCause()==SENTINEL,"same exception");}ck(!field(ThreatMemo.class,"busy").getBoolean(y.memo)&&depth==0,"busy/profiler restored");mode=0;
        Object base=y.calculate.invoke(y.d,y.key);var th=Executors.newSingleThreadExecutor();try{Object wing=obj(on.t(A+"M"));go(wing,"setLeaderThreatEval",y.d);Object shared=go(wing,"getLeaderThreatEval");
            for(int j=0;j<64;j++){Object foreign=th.submit(()->y.calculate.invoke(shared,y.key)).get();
                Object local=y.calculate.invoke(y.d,y.key);
                ck(Arrays.equals(bits(base,y.key),bits(foreign,y.key))&&Arrays.equals(bits(base,y.key),bits(local,y.key))&&y.raw.isEmpty(),"alternating leader hit without map");}
            Object k2=obj(on.t(S)),k3=obj(on.t(S));Object out2=on.t(O).getConstructor().newInstance(),out3=on.t(O).getConstructor().newInstance();
            ck(y.memo.begin(y.d,k2,out2,y.raw)==1,"lease");
            th.submit(()->{ck(y.memo.begin(shared,y.key,out3,y.raw)==0&&Arrays.equals(bits(base,y.key),bits(out3,y.key)),"busy foreign hit");
                ck(y.memo.begin(shared,k3,out3,y.raw)==2,"busy foreign miss");y.memo.put(y.raw,k3,out3);y.memo.end(2,out3);
                y.memo.put(y.raw,k2,out2);y.memo.end(1,out2);return null;}).get();
            ck(y.memo.begin(y.d,k3,out3,y.raw)==2&&y.raw.isEmpty()&&field(ThreatMemo.class,"count").getInt(y.memo)==1,"wrong-thread end/put ignored");
            y.memo.end(2,out3);y.memo.end(1,out3);ck(field(ThreatMemo.class,"busy").getBoolean(y.memo),"wrong output cannot release");
            y.memo.clear(y.raw);y.memo.put(y.raw,k2,out2);y.memo.end(1,out2);
            ck(y.raw.isEmpty()&&field(ThreatMemo.class,"count").getInt(y.memo)==0&&y.memo.begin(y.d,k2,out3,y.raw)==1,"pre-clear owner result not published");
            y.memo.end(1,out3);
            Object a1=y.memo.scratch(y.d,k2,y.raw);Object a2=th.submit(()->y.memo.scratch(shared,k2,y.raw)).get();
            ck(a1!=a2,"concurrent borrow disjoint before begin");y.memo.releaseScratch(a1);
            ck(th.submit(()->y.memo.scratch(shared,k2,y.raw)).get()==a1,"released scratch migrates");y.memo.releaseScratch(a1);
            ck(field(ThreatMemo.class,"s").get(y.memo)==field(ThreatMemo.class,"s").get(new ThreatMemo(on.t(D),on.t(S),on.t(O),rc)),"per-class layout");
            mode=0;Object original=y.calculate.invoke(y.d,y.key);Object external=on.t(O).getConstructor().newInstance();y.raw.put(y.key,external);
            ck(Arrays.equals(bits(external,y.key),bits(y.calculate.invoke(y.d,y.key),y.key))&&y.raw.get(y.key)==external,"external map entry wins");
            System.out.println("PASS Phase2C 64 alternating leader/worker pairs; raw map empty; busy hit=0/miss=2; foreign lease and clear races, scratch migration/overlap and external map precedence");
        }finally{th.shutdown();}
        y.memo.clear(y.raw);Object t=y.calculate.invoke(y.d,(Object)null);ck(y.raw.containsKey(null),"null fallback");y.memo.clear(y.raw);
        var subclass=new ClassNode();subclass.visit(V17,ACC_PUBLIC,"phase2b/fixture/ShipSubclass",null,S,null);on.edits.put(subclass.name,emit(subclass));Object sub=obj(on.t(subclass.name));y.calculate.invoke(y.d,sub);ck(y.raw.containsKey(sub),"ship subclass fallback");y.memo.clear(y.raw);
        var subD=new ClassNode();subD.visit(V17,ACC_PUBLIC,"phase2b/fixture/DSubclass",null,D,null);on.edits.put(subD.name,emit(subD));Object sd=obj(on.t(subD.name));set(sd,"$ctThreatMemo",new ThreatMemo(on.t(D),on.t(S),on.t(O),rc));Map sm=new HashMap();set(sd,sym("public","ÓO0000"),sm);set(sd,"o00000",y.actor);y.calculate.invoke(sd,y.key);ck(sm.containsKey(y.key),"D subclass");
        // Reuse is borrow-scoped and every borrow resets ALL constructor defaults, including true and 1000.
        Object scratch=y.memo.scratch(y.d,y.key,y.raw);Object defaultRecord=on.t(O).getConstructor().newInstance();ck(Arrays.equals(bits(scratch,y.key),bits(defaultRecord,y.key)),"scratch default");Object detach=y.memo.detach(scratch);y.memo.releaseScratch(scratch);ck(detach!=scratch&&y.memo.scratch(y.d,y.key,y.raw)==scratch,"scratch detach/zero allocation");y.memo.releaseScratch(scratch);
        for(var t0:List.of(x,y)){World v=t0==x?off:on;owner=t0.actor;first=t0.key;second=obj(v.t(S));Map active=(Map)field(t0.d.getClass(),sym("int","õ00000")).get(t0.d);Method tick=meth(t0.d.getClass(),sym("o00000","super"),float.class);Object previous=null;
            for(int j=0;j<2;j++){if(t0.memo!=null)t0.memo.clear(t0.raw);else t0.raw.clear();allocations=0;tick.invoke(t0.d,.1f);ck(active.size()==1&&active.containsKey(first)&&!active.containsKey(second),"active positive only");Object out=active.get(first);ck(out!=previous,"no mutable external reuse");previous=out;if(j==1)ck(allocations==(t0==x?2:1),"allocations "+allocations);}}
        System.out.println("PASS Phase2B threat scratch: real evaluation loop with 1 positive + 1 zero: 2 -> 1 actual D$Oo allocations after warmup; live active map and returned identities preserved");
        ThreatMemo defMemo=ThreatMemo.createDefault(on.t(D),on.t(S),on.t(O),rc);ck(defMemo.isSkipLookup(),"default skipLookup must be true");Map defMap=new HashMap();Object ds1=defMemo.scratch(y.d,y.key,defMap);ck(defMemo.begin(y.d,y.key,ds1,defMap)==ThreatMemo.LEASE_SKIP_LOOKUP,"default begin LEASE_SKIP_LOOKUP");defMemo.put(defMap,y.key,ds1);ck(defMap.isEmpty(),"default put leaves vanillaMap empty");defMemo.end(ThreatMemo.LEASE_SKIP_LOOKUP,ds1);Object ddet=defMemo.detach(ds1);ck(ddet!=ds1,"default detach copies");defMemo.releaseScratch(ds1);ck(defMemo.scratch(y.d,y.key,defMap)==ds1,"default scratch reused");defMemo.releaseScratch(ds1);defMap.put(y.key,ddet);Object dhOut=on.t(O).getConstructor().newInstance();ck(defMemo.begin(y.d,y.key,dhOut,defMap)==ThreatMemo.LEASE_HIT,"default dirty vanillaMap hit fallback");
        System.out.println("PASS Phase2B threat: original vs optimized actual D arithmetic/4 branch exits under deterministic accessor inputs, 8 raw fields each, profiler balance, detached memo hit, MAX wrap, owner/foreign, null/Ship/D subclass, exception identity + busy reset + default skipLookup=true contract");
    }
    public static void main(String[] args)throws Exception{var all=Wave4Ai.patches();for(String prop:List.of("escortSnapshot","threatCache","fastFlags","fastDynamicStats","fastWeaponTag")){String key="combatturbo.ai."+prop;System.setProperty(key,"false");try{var conf=new Config(new Properties());long off=all.stream().filter(p->p.defaultEnabled()&&!conf.enabled(p)).count();ck(off==(prop.equals("escortSnapshot")?2:prop.equals("fastDynamicStats")?2:1),"switch isolates "+prop);}finally{System.clearProperty(key);}}World w=world(true);flags(w);tags(w);escort(w);dynamic(w);var sw=world(true,true);dynamic(sw,true);String prop="combatturbo.ai.fastDynamicStats";System.setProperty(prop,"false");try{var reference=world(true,true);ck(Arrays.equals(sw.edits.get(S),reference.edits.get(S)),"whole Ship pinned mode");}finally{System.clearProperty(prop);}System.out.println("PASS Phase2B explicit Sprite: whole incoming Ship equals CPU-off predecessor, original isNonCombat lazy insert, FleetMember still read-only; default Ship read-only exercised separately");threat(world(false),w);}
}
