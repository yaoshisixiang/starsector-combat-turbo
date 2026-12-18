package io.combatturbo.agent.campaign;
import org.objectweb.asm.*;import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import java.security.*;import java.net.*;import java.nio.file.*;import java.util.*;import java.lang.reflect.*;
public final class ModProfilerTests {
 static void ok(boolean b,String s){if(!b)throw new AssertionError(s);}
 static class Fixture extends ClassLoader{Fixture(){super(ModProfilerTests.class.getClassLoader());}Class<?> def(byte[] b,ProtectionDomain pd){return defineClass(null,b,0,b.length,pd);}}
 static byte[] fixture(){
  var c=new ClassNode();c.visit(V17,ACC_PUBLIC,"testct/Dispatch",null,"java/lang/Object",new String[]{"java/lang/Runnable"});
  var ctor=new MethodNode(ACC_PUBLIC,"<init>","()V",null,null);c.methods.add(ctor);ctor.instructions.add(new VarInsnNode(ALOAD,0));
  ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/lang/Object","<init>","()V",false));ctor.instructions.add(new InsnNode(RETURN));
  var noop=new MethodNode(ACC_PUBLIC,"run","()V",null,null);noop.instructions.add(new InsnNode(RETURN));c.methods.add(noop);
  var m=new MethodNode(ACC_PUBLIC|ACC_STATIC,"call","(Ljava/lang/Runnable;)V",null,null);c.methods.add(m);m.instructions.add(new VarInsnNode(ALOAD,0));var x=new MethodInsnNode(INVOKEINTERFACE,"java/lang/Runnable","run","()V",true);m.instructions.add(x);m.instructions.add(new InsnNode(RETURN));m.maxLocals=1;ModProfilerPatch.instrument(m,x,6,1);
  for(String name:List.of("hot","raw","escape")){
   var v=new MethodNode(ACC_PUBLIC|ACC_STATIC,name,"(Ljava/lang/Runnable;)V",null,null);c.methods.add(v);
   v.instructions.add(new VarInsnNode(ALOAD,0));var run=new MethodInsnNode(INVOKEINTERFACE,"java/lang/Runnable","run","()V",true);
   v.instructions.add(run);v.instructions.add(new InsnNode(RETURN));v.maxLocals=1;
   if(!name.equals("raw")){ModProfilerPatch.instrumentHot(v,run,name.equals("hot")?9:13,1);ok(v.tryCatchBlocks.isEmpty(),"hot call site has no handler");}
   if(name.equals("escape"))ModProfilerPatch.frameGuard(v);
  }
  var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);c.accept(w);return w.toByteArray();}
 static void run(Path core,Path dest)throws Throwable{
  // Predicate only: do not create or open an E: or network path.
  String denyKey="combatturbo.profiler.denyPrefix", original=System.getProperty(denyKey);
  try {
   System.clearProperty(denyKey);
   ok(ModProfilerRuntime.permitted(Path.of("E:/Games/Starsector/logs/output.log")), "E: allowed by public default");
   if(java.io.File.separatorChar==92)
    ok(!ModProfilerRuntime.permitted(Path.of("//server/share/profiler.log")),"UNC denied without drive policy");
   System.setProperty(denyKey," , e: , "+dest.resolve("private").toString().toUpperCase(Locale.ROOT)+", ");
   ok(!ModProfilerRuntime.permitted(Path.of("E:/forbidden-wave4-log")) &&
      !ModProfilerRuntime.permitted(dest.resolve("logs/../private/output.log")) &&
       ModProfilerRuntime.permitted(dest.resolve("public/output.log")), "normalized comma-separated prefix policy");
  }finally{if(original==null)System.clearProperty(denyKey);else System.setProperty(denyKey,original);}
  ok("E:".equalsIgnoreCase(System.getProperty(denyKey)), "offline suite must deny E:");
  Path real=core.getParent().resolve("mods/SpeedUp/jars/SpeedUp.jar");boolean actual=Files.isRegularFile(real);
   if(!actual&&io.combatturbo.agent.VersionProfile.current().isRc10()){
    real=dest.resolve("mods/SpeedUp/jars/SpeedUp.jar");
    Files.createDirectories(real.getParent());
    Files.writeString(real.getParent().getParent().resolve("mod_info.json"),"{\"id\":\"speedUp\",\"name\":\"SpeedUp\"}");
    Files.write(real,new byte[0]);
   }else ok(actual,"real mod JAR");var cls=new Fixture().def(fixture(),new ProtectionDomain(new CodeSource(real.toUri().toURL(),(java.security.cert.Certificate[])null),null));
  ok(ModAttribution.of(cls).id().equals("speedUp")&&ModAttribution.of(cls).name().equals("SpeedUp"),"real mod_info");ok(ModAttribution.resolve(core.resolve("starfarer.api.jar")).id().equals("vanilla"),"vanilla");
  ok(ModAttribution.resolve(core.resolve("lwjgl.jar")).id().equals("shared"),"shared");
  Path directory=dest.resolve("development/MyDir/classes/generated");Files.createDirectories(directory);
  Files.writeString(directory.getParent().getParent().resolve("mod_info.json"),"{\"id\":\"dir_fixture\",\"name\":\"Dir Fixture\"}");
  ok(ModAttribution.resolve(directory).id().equals("dir_fixture"),"directory classpath two parents");
  for(int i=0;i<160;i++)ok(ModAttribution.mod("test-"+i,"extra").number()>2,"cap beyond 128: "+i);
  Path log=dest.resolve("campaign-profiler.log");System.setProperty("combatturbo.profiler.reportPath",log.toString());System.setProperty("combatturbo.profiler.reportIntervalMs","2000");
  ModProfilerRuntime.frameStart(1);var f=ModProfilerRuntime.current();f.start=100;
  int a=ModProfilerRuntime.push(f,0,0,100), b=ModProfilerRuntime.push(f,6,6,110);
  ModProfilerRuntime.pop(f,b,false,150);ModProfilerRuntime.pop(f,a,false,200);ok(f.self[0]==60&&f.self[6]==40,"nested exact time");ModProfilerRuntime.commit(f,205);
  ModProfilerRuntime.frameStart(1);long now=System.nanoTime();f.start=now;
  var method=cls.getMethod("call",Runnable.class);var boom=new IllegalStateException("sentinel");try{
    method.invoke(null,(Runnable)()->{throw boom;});throw new AssertionError("missing exception");
  }catch(InvocationTargetException e){ok(e.getCause()==boom,"identical throwable");}ok(f.sp==0,"exception stack");
  int id=ModAttribution.of(cls).number()*ModProfilerRuntime.PH.length+7;
  int spike=ModProfilerRuntime.push(f,id,7,now);ModProfilerRuntime.pop(f,spike,false,now+20_000_000);
  ModProfilerRuntime.commit(f,now+50_100_000);ok(f.sp==0&&f.n==0&&f.mode==0,"clean next frame");
  for(int i=0;i<110;i++){ModProfilerRuntime.frameStart(1);long t=1_000_000L;f.start=t;int s=ModProfilerRuntime.push(f,id,7,t);ModProfilerRuntime.pop(f,s,false,t+20_000_000);ModProfilerRuntime.commit(f,t+51_000_000);}
  ModProfilerRuntime.flush();String data=Files.readString(log);ok(data.contains("speedUp/event max=20.000 n=111 p95=20.000 p99=20.000")&&data.contains("unknown/script 1 1")&&data.contains("Top Mod self ms"),data);
  System.setProperty("combatturbo.profiler.reportPath","E:/forbidden-wave4-log");try{ModProfilerRuntime.reportPath();throw new AssertionError("E writer");}catch(java.io.IOException expected){}finally{System.setProperty("combatturbo.profiler.reportPath",log.toString());}
  Path async=dest.resolve("campaign-profiler-async-"+UUID.randomUUID()+".log");System.setProperty("combatturbo.profiler.reportPath",async.toString());
  ModProfilerRuntime.frameStart(1);ModProfilerRuntime.frameEnd();long deadline=System.nanoTime()+7_000_000_000L;
  while(!Files.exists(async)&&System.nanoTime()<deadline)Thread.sleep(30);
  ok(Files.isRegularFile(async)&&Files.readString(async).contains("frames=1 campaign=1"),"periodic writer did not publish");
  final var main=f;
  var ref=new java.util.concurrent.atomic.AtomicReference<Throwable>();Thread worker=new Thread(()->{try{
   ok(ModProfilerRuntime.current()==null,"unrelated worker has no Frame");ModProfilerRuntime.frameStart(2);
   ok(ModProfilerRuntime.current()!=main,"isolated fallback");ModProfilerRuntime.frameEnd();
  }catch(Throwable e){ref.set(e);}});worker.start();worker.join();ok(ref.get()==null,"fallback "+ref.get());
  ModProfilerRuntime.frameStart(1);ModProfilerRuntime.begin(null,0);try{
   cls.getMethod("escape",Runnable.class).invoke(null,(Runnable)()->{throw boom;});throw new AssertionError("missing outer exception");
  }catch(InvocationTargetException e){ok(e.getCause()==boom&&f.sp==0&&f.mode==0,"same exception, outer frame hook resets depth");}
  var vanilla=new Fixture().def(fixture(),new ProtectionDomain(new CodeSource(core.resolve("starfarer.api.jar").toUri().toURL(),(java.security.cert.Certificate[])null),null));
  Runnable coreOp=(Runnable)vanilla.getConstructor().newInstance(),modOp=(Runnable)cls.getConstructor().newInstance();
  var dispatch=cls.getMethod("hot",Runnable.class);ModProfilerRuntime.frameStart(1);
  for(int i=0;i<37;i++){dispatch.invoke(null,coreOp);dispatch.invoke(null,modOp);}
  ok(f.calls[9]==37&&f.calls[ModAttribution.of(cls).number()*ModProfilerRuntime.PH.length+9]==37,"actual alternating receiver/source timing buckets");ModProfilerRuntime.frameEnd();
  bench(cls);
  System.out.println("PASS profiler periodic daemon publishes atomically without explicit flush");
  System.out.println("PASS profiler: SpeedUp mod_info attribution; transformed invocation preserves exception identity; nested self 60/40 ns, heavy spike max/p95/p99 20ms (n=111), E: denied. "+log);
 }
 static int sink;
 static void bench(Class<?> cls)throws Throwable{
  var lu=java.lang.invoke.MethodHandles.publicLookup();var sig=java.lang.invoke.MethodType.methodType(void.class,Runnable.class);
  var hot=lu.findStatic(cls,"hot",sig);var raw=lu.findStatic(cls,"raw",sig);Runnable op=()->sink++;
  ModProfilerRuntime.frameStart(1);var f=ModProfilerRuntime.current();

  for(int i=0;i<250_000;i++){raw.invokeExact(op);hot.invokeExact(op);}
  var mx=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
  long tid=Thread.currentThread().getId();
  ok(mx.isThreadAllocatedMemorySupported()&&mx.isThreadAllocatedMemoryEnabled(),"allocation counter required");
  long[] a=new long[5],b=new long[5],alloc=new long[5];long reads=f.allocReads;
  // Sampled frame gets exactly two allocation reads regardless of dispatch count.
  ModProfilerRuntime.frameEnd();f.seq=127;reads=f.allocReads;ModProfilerRuntime.frameStart(1);
  final int n=500_000;
  for(int k=0;k<5;k++){
   long t=System.nanoTime();for(int i=0;i<n;i++)raw.invokeExact(op);a[k]=System.nanoTime()-t;
   long m=mx.getThreadAllocatedBytes(tid);t=System.nanoTime();for(int i=0;i<n;i++)hot.invokeExact(op);b[k]=System.nanoTime()-t;alloc[k]=mx.getThreadAllocatedBytes(tid)-m;
  }
  int id=ModAttribution.of(op.getClass()).number()*ModProfilerRuntime.PH.length+9;
  ok(f.calls[id]==5L*n&&f.samples[id]>5L*n/100&&f.samples[id]<5L*n/40,"hot exact count and unbiased timing samples");
  long samples=f.samples[id];ok(f.allocReads==reads+1,"zero allocation polling inside callbacks");
  ModProfilerRuntime.frameEnd();ok(f.allocReads==reads+2,"two allocation polls total");
  Arrays.sort(a);Arrays.sort(b);Arrays.sort(alloc);
  ok(alloc[2]<=64,"steady hook allocated "+alloc[2]);
  System.out.printf(Locale.ROOT,"PASS profiler hot transformed dispatch n=%d timedSamples=%d warm median raw %.2f ns/call, profile %.2f ns/call, delta %.2f ns/call, %d B/%d callbacks (median), JMX reads=2/frame%n",5*n,samples,(double)a[2]/n,(double)b[2]/n,(double)(b[2]-a[2])/n,alloc[2],n);
 }

}