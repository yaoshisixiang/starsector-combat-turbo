package io.combatturbo.agent.campaign;
import java.util.*;
import java.nio.file.*;
import java.time.*;
import java.util.concurrent.*;
import java.lang.management.ManagementFactory;
import static java.nio.file.StandardCopyOption.*;
/** No live game objects in reports. One bounded primitive stack and sparse accumulator per dispatch thread. */
public final class ModProfilerRuntime {
 static final String[] PH={"campaign.advance","campaign.substep","economy","reach.index","economy.stepper","market","script","event","combat.plugin","market.callback","economy.task","hull.combat","hull.campaign","location.script"};
 static final int SIZE=ModAttribution.LIMIT*PH.length, DEPTH=128;
 static final long[] LIMITS={16_700_000,33_300_000,50_000_000};
 // Publish mainFrame before the volatile identity. No LOCAL lookup on the display thread.
 static volatile Thread mainThread;static Frame mainFrame;
 static final ThreadLocal<Frame> LOCAL=new ThreadLocal<>();
 static Frame current(){return Thread.currentThread()==mainThread?mainFrame:LOCAL.get();}
 static Frame startFrame(){
  Frame f=current();if(f!=null)return f;
  synchronized(lock){if(mainThread==null){mainFrame=new Frame();mainThread=Thread.currentThread();return mainFrame;}}
  f=new Frame();LOCAL.set(f);return f;
 }
 // Exact invocation counts; ~1/64 completed hot callbacks timed without pushing a span.
 // Independent PRNG avoids systematic aliasing with repeating hull/market ordering.
 static final int HOT_MASK=63;
 static boolean hot(int k){return k==9||k==12||k==13;}
 static int tag(Frame f,Object receiver,int phase){
  if(phase<=4||phase==10)return 0;
  if(receiver==null)return 1;
  Class<?> c=receiver.getClass();if(c==f.lastClass)return f.lastTag;
  int result=(phase==5&&c.getClassLoader()==ClassLoader.getSystemClassLoader()&&
    c.getName().equals("com.fs.starfarer.campaign.econ.Market"))?0:ModAttribution.of(c).number();
  f.lastClass=c;return f.lastTag=result;
 }
 static final Object lock=new Object();static Window window=new Window();
 static volatile boolean running;static volatile String lastError="";
 static final class Frame {
  int mode,sp,steps,seq,n,lastTag,rng=0x1467bed3;Class<?> lastClass;boolean alloc;long start,dropped,frameAllocStart,allocReads;
  final int[] ids=new int[DEPTH],used=new int[SIZE];final long[] ts=new long[DEPTH],child=new long[DEPTH];
  final long[] calls=new long[SIZE],self=new long[SIZE],inclusive=new long[SIZE],max=new long[SIZE],bad=new long[SIZE],samples=new long[SIZE];
  void reset(){for(int j=0;j<n;j++){int i=used[j];calls[i]=self[i]=inclusive[i]=max[i]=bad[i]=samples[i]=0;}mode=sp=steps=n=0;dropped=0;lastClass=null;}
 }
 static final class Dist {final long[] recent=new long[256];int index,n;long max;void add(long v){recent[index++&255]=v;if(n<256)n++;max=Math.max(max,v);}
  long q(double x){long[] a=Arrays.copyOf(recent,n);Arrays.sort(a);return n==0?0:a[(int)Math.ceil(x*n)-1];}}
 static final class Row{long calls,self,incl,max,errors,samples;Dist[] heavy=new Dist[3];}
 static final class Window{Row[] rows=new Row[SIZE];long[] n=new long[65],heavy=new long[3];long frames,combat,campaign,wall,sim,residual,dropped,allocBytes,sampledFrames;}
 static final class Alloc {static final com.sun.management.ThreadMXBean bean=get();static com.sun.management.ThreadMXBean get(){try{
  var b=ManagementFactory.getThreadMXBean();return b instanceof com.sun.management.ThreadMXBean t&&t.isThreadAllocatedMemorySupported()&&t.isThreadAllocatedMemoryEnabled()?t:null;
 }catch(Throwable ignored){return null;}}}
 static long allocated(Frame f){f.allocReads++;try{return Alloc.bean==null?-1:Alloc.bean.getThreadAllocatedBytes(Thread.currentThread().getId());}catch(Throwable t){return -1;}}
 public static void frameStart(int mode){try{var f=mode==0?current():startFrame();if(f==null)return;f.reset();if(mode==0)return;startReporter();f.mode=mode;f.alloc=(++f.seq&127)==0;f.frameAllocStart=f.alloc?allocated(f):-1;f.start=System.nanoTime();}catch(Throwable t){abortFrame();}}
 public static void abortFrame(){try{var f=current();if(f!=null)f.reset();}catch(Throwable ignored){}}
 public static void frameEnd(){try{commit(current(),System.nanoTime());}catch(Throwable t){abortFrame();}}
 static void commit(Frame f,long now){if(f==null||f.mode==0)return;
  if(f.sp!=0){f.reset();return;}long wall=Math.max(0,now-f.start),sim=0;
  long allocEnd=f.alloc?allocated(f):-1;
  synchronized(lock){Window w=window;w.frames++;
   if(f.alloc&&f.frameAllocStart>=0&&allocEnd>=f.frameAllocStart){w.sampledFrames++;w.allocBytes+=allocEnd-f.frameAllocStart;}if(f.mode==1){w.campaign++;w.n[Math.min(f.steps,64)]++;}else w.combat++;
   w.wall+=wall;w.dropped+=f.dropped;for(int h=0;h<3;h++)if(wall>LIMITS[h])w.heavy[h]++;
   for(int j=0;j<f.n;j++){int i=f.used[j];if(i%PH.length==1)sim+=f.inclusive[i];Row r=w.rows[i];if(r==null)w.rows[i]=r=new Row();
    r.calls+=f.calls[i];r.self+=f.self[i];r.incl+=f.inclusive[i];r.max=Math.max(r.max,f.max[i]);r.errors+=f.bad[i];r.samples+=f.samples[i];
    for(int h=0;h<3;h++)if(wall>LIMITS[h]&&(!hot(i%PH.length)||f.samples[i]>0)){if(r.heavy[h]==null)r.heavy[h]=new Dist();r.heavy[h].add(f.max[i]);}
   }if(f.mode==1){w.sim+=sim;w.residual+=Math.max(0,wall-sim);}
  }f.reset();}
 public static int begin(Object receiver,int phase){try{
  Frame f=current();if(f==null||f.mode==0)return 0;
  return push(f,tag(f,receiver,phase)*PH.length+phase,phase,System.nanoTime());
 }catch(Throwable t){return 0;}}
 static int push(Frame f,int id,int phase,long now){if(f.sp>=DEPTH){f.dropped++;return 0;}int s=f.sp;
  f.ids[s]=id;f.ts[s]=now;f.child[s]=0;if(phase==1)f.steps++;return ++f.sp;}
 public static void end(int token,boolean error){if(token==0)return;try{Frame f=current();if(f!=null)pop(f,token,error,System.nanoTime());}catch(Throwable t){abortFrame();}}
 static void pop(Frame f,int token,boolean error,long now){if(token<=0||token!=f.sp){f.reset();return;}
  int s=--f.sp,id=f.ids[s];long elapsed=Math.max(0,now-f.ts[s]);if(f.calls[id]++==0)f.used[f.n++]=id;
  f.self[id]+=Math.max(0,elapsed-f.child[s]);f.inclusive[id]+=elapsed;f.max[id]=Math.max(f.max[id],elapsed);if(error)f.bad[id]++;
  if(s>0)f.child[s-1]+=elapsed;}
 public static long hotStart(Object receiver,int phase){
  try{Frame f=current();if(f==null||f.mode==0)return 0;
   int id=tag(f,receiver,phase)*PH.length+phase;if(f.calls[id]++==0)f.used[f.n++]=id;
   int x=f.rng;x^=x<<13;x^=x>>>17;x^=x<<5;f.rng=x;
   return (x&HOT_MASK)==0?System.nanoTime():0;
  }catch(Throwable ignored){return 0;}
 }
 // No stack entry or live receiver survives the invocation. Native handlers may catch
 // an exception in-place; in that case only that callback's duration is unavailable.
 public static void hotEnd(long start,Object receiver,int phase){
  if(start==0)return;
  long elapsed=Math.max(0,System.nanoTime()-start);
  try{Frame f=current();if(f==null||f.mode==0)return;
   int id=tag(f,receiver,phase)*PH.length+phase;if(f.calls[id]==0)return;
   f.samples[id]++;f.inclusive[id]+=elapsed;f.max[id]=Math.max(f.max[id],elapsed);
  }catch(Throwable ignored){}
 }
 static void startReporter(){if(running)return;synchronized(lock){if(running)return;Thread t=new Thread(()->{
  long ms=5000;try{ms=Math.max(100,Math.min(600000,Long.getLong("combatturbo.profiler.reportIntervalMs",5000)));}catch(Exception ignored){}
  for(;;){try{Thread.sleep(ms);flush();lastError="";}catch(InterruptedException e){return;}catch(Throwable e){String msg=e.getClass().getSimpleName()+": "+e.getMessage();if(!msg.equals(lastError)){lastError=msg;System.err.println("[combat-turbo profiler] "+msg);}}}
 },"CombatTurbo-profiler-writer");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);t.setContextClassLoader(null);t.start();running=true;}}
 static Path reportPath()throws Exception{String value=System.getProperty("combatturbo.profiler.reportPath");Path path;
  if(value==null||value.isBlank()){Path src=Path.of(ModProfilerRuntime.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
   path=(Files.isDirectory(src)?src:src.getParent()).resolve("logs/combat-turbo-profiler.log");
   if(!permitted(path))path=Path.of(System.getProperty("user.home"),".combat-turbo","logs","combat-turbo-profiler.log");
  }else path=Path.of(value);
  path=path.toAbsolutePath().normalize();if(!permitted(path)||path.getParent()==null)throw new java.io.IOException("profiler report destination forbidden");
  Path existing=path;while(existing!=null&&!Files.exists(existing,LinkOption.NOFOLLOW_LINKS))existing=existing.getParent();
  if(existing==null||!permitted(existing.toRealPath()))throw new java.io.IOException("untrusted report path");
  Path projected=existing.toRealPath().resolve(existing.relativize(path)).normalize();if(!permitted(projected))throw new java.io.IOException("untrusted report destination");
  Files.createDirectories(path.getParent());Path dir=path.getParent().toRealPath();if(!permitted(dir)||!permitted(dir.resolve(path.getFileName()))||Files.isSymbolicLink(path))throw new java.io.IOException("untrusted report directory");return dir.resolve(path.getFileName());}
 static boolean permitted(Path p){String s=p.toAbsolutePath().normalize().toString().replace('\\','/').toLowerCase(Locale.ROOT);if(s.startsWith("//"))return false;
  for(String raw:System.getProperty("combatturbo.profiler.denyPrefix","").split(",")){
   String prefix=raw.trim().replace((char)92,'/').toLowerCase(Locale.ROOT);
   if(!prefix.isEmpty()&&s.startsWith(prefix))return false;
  }
  return true;}
 static synchronized void flush()throws Exception{
  synchronized(lock){if(window.frames==0)return;}Path p=reportPath();Window w;synchronized(lock){w=window;window=new Window();}
  // Replace, don't append via an existing link/hardlink. Write a bounded latest-window snapshot.
  Path tmp=Files.createTempFile(p.getParent(),".ct-profiler-",".tmp");try{Files.writeString(tmp,report(w));
   try{Files.move(tmp,p,ATOMIC_MOVE,REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(tmp,p,REPLACE_EXISTING);}
  }finally{Files.deleteIfExists(tmp);}}
 static String report(Window w){var out=new StringBuilder();var fmt=new Formatter(out,Locale.ROOT);
  fmt.format("Combat Turbo profiler %s | frames=%d campaign=%d combat=%d droppedSpans=%d%nFrame wall: GLListManager.nextFrame to Display.update inclusive; excludes subsequent FPS sleep.%nCampaign substep simulation=%.3f ms | other (render/input/swap/overhead)=%.3f ms%nN histogram (64=64+): ",Instant.now(),w.frames,w.campaign,w.combat,w.dropped,w.sim/1e6,w.residual/1e6);
  for(int i=0;i<w.n.length;i++)if(w.n[i]!=0)fmt.format("%d:%d ",i,w.n[i]);
  var list=new ArrayList<Integer>();long[] mods=new long[ModAttribution.LIMIT];for(int i=0;i<w.rows.length;i++)if(w.rows[i]!=null){list.add(i);mods[i/PH.length]+=w.rows[i].self;}
  var ids=new ArrayList<Integer>();for(int i=0;i<mods.length;i++)if(mods[i]>0)ids.add(i);ids.sort((a,b)->Long.compare(mods[b],mods[a]));fmt.format("%nTop Mod self ms%n");
  for(int i:ids)fmt.format("%s (%s) %.3f%n",ModAttribution.tags[i].id(),ModAttribution.tags[i].name(),mods[i]/1e6);
  fmt.format("Frame allocation samples=%d bytes=%d (frame boundaries only)%n",w.sampledFrames,w.allocBytes);
  list.sort((a,b)->Long.compare(w.rows[b].self,w.rows[a].self));fmt.format("Timed Mod/phase: calls errors self_ms inclusive_ms mean_ms max_ms%n");
  for(int i:list){if(hot(i%PH.length))continue;Row r=w.rows[i];fmt.format("%s/%s %d %d %.4f %.4f %.5f %.4f%n",ModAttribution.tags[i/PH.length].id(),PH[i%PH.length],r.calls,r.errors,r.self/1e6,r.incl/1e6,r.incl/1e6/r.calls,r.max/1e6);}
  fmt.format("Hot callbacks: exact attempts, timed completions (~1/64), sampled mean_ms, sampled max_ms. Not added to self totals; included in timed parent. Exceptions untimed.%n");
  for(int i:list){if(!hot(i%PH.length))continue;Row r=w.rows[i];fmt.format("%s/%s %d %d %s %s%n",ModAttribution.tags[i/PH.length].id(),PH[i%PH.length],r.calls,r.samples,r.samples==0?"N/A":String.format(Locale.ROOT,"%.5f",r.incl/1e6/r.samples),r.samples==0?"N/A":String.format(Locale.ROOT,"%.5f",r.max/1e6));}
  for(int h=0;h<3;h++){final int slot=h;fmt.format("Top heavy-frame spikes >%.1f ms (frames=%d; inclusive per-frame peak; p95/p99 recent 256 sampled peaks; ms)%n",LIMITS[h]/1e6,w.heavy[h]);
   list.stream().filter(i->w.rows[i].heavy[slot]!=null).sorted((a,b)->Long.compare(w.rows[b].heavy[slot].max,w.rows[a].heavy[slot].max)).limit(24).forEach(i->{Dist d=w.rows[i].heavy[slot];fmt.format("%s/%s max=%.3f n=%d p95=%s p99=%s%n",ModAttribution.tags[i/PH.length].id(),PH[i%PH.length],d.max/1e6,d.n,d.n<20?"N/A":String.format(Locale.ROOT,"%.3f",d.q(.95)/1e6),d.n<100?"N/A":String.format(Locale.ROOT,"%.3f",d.q(.99)/1e6));});
  }return out.toString();}
 private ModProfilerRuntime(){}
}