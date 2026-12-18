package io.combatturbo.agent;

import java.lang.management.ManagementFactory;
import java.util.*;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import org.lwjgl.util.vector.Vector2f;

/** One 50k trace distributed across three result shapes. An escaping iterator is
 * consumed by the caller, not optimized away. Comparison is against the bytecode
 * translation, not a game frame. Times are medians of seven alternating rounds. */
final class GridBench {
    static final com.sun.management.ThreadMXBean MX=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static volatile Iterator<?> escaped;
    static volatile int hits;
    record Sample(long ns,long bytes){}
    static Sample measure(CollisionGridAPI g,Vector2f[] q,int kind){
        int sum=0;long start=MX.getCurrentThreadAllocatedBytes(),t=System.nanoTime();float extent=kind==2?28:0;
        for(int i=kind;i<q.length;i+=3){
            var cur=g.getCheckIterator(q[i],extent,extent);escaped=cur;
            while(cur.hasNext()){sum=31*sum+System.identityHashCode(cur.next());}
        }
        long elapsed=System.nanoTime()-t,n=MX.getCurrentThreadAllocatedBytes()-start;hits=sum;
        return new Sample(elapsed,n);
    }
    static void run(GridTests.Factory factory){
        if(!MX.isThreadAllocatedMemoryEnabled())MX.setThreadAllocatedMemoryEnabled(true);
        var r=GridTests.REF.make(0,220,0,220,10);var g=factory.make(0,220,0,220,10);
        var pts=new Vector2f[200];for(int i=0;i<pts.length;i++){
            pts[i]=new Vector2f(i%20*10+5,i/20*10+5);Object e=new Object();r.addObject(e,pts[i],0,0);g.addObject(e,pts[i],0,0);
        }
        var q=new Vector2f[50000];var rng=new Random(4590);var empty=new Vector2f(205,205);
        for(int i=0;i<q.length;i++){
            int k=i%3;q[i]=k==0?empty:pts[rng.nextInt(200)];float w=k==2?28:0;
            var a=r.getCheckIterator(q[i],w,w);var b=g.getCheckIterator(q[i],w,w);int n=0;
            while(a.hasNext()){GridTests.check(b.hasNext()&&a.next()==b.next(),"bench identity/order");n++;}
            GridTests.check(!b.hasNext()&&(k==0?n==0:k==1?n==1:n>1),"bench query shape");
        }
        long totalR=0,totalG=0,nsR=0,nsG=0;
        for(int k=0;k<3;k++){
            for(int j=0;j<4;j++){measure(r,q,k);measure(g,q,k);}
            long[] rt=new long[7],gt=rt.clone(),rb=rt.clone(),gb=rt.clone();
            for(int j=0;j<7;j++){
                Sample a,b;if(j%2==0){a=measure(r,q,k);int check=hits;b=measure(g,q,k);GridTests.check(check==hits,"bench checksum");}
                else{b=measure(g,q,k);int check=hits;a=measure(r,q,k);GridTests.check(check==hits,"bench checksum");}
                rt[j]=a.ns;gt[j]=b.ns;rb[j]=a.bytes;gb[j]=b.bytes;
            }
            for(var arr:List.of(rt,gt,rb,gb))Arrays.sort(arr);
            GridTests.check(rb[3]>gb[3],"expected lower allocation");totalR+=rb[3];totalG+=gb[3];nsR+=rt[3];nsG+=gt[3];
            System.out.printf(Locale.ROOT,"BENCH %-5s q=%d ref=%dB/%.3fms G=%dB/%.3fms%n",List.of("empty","one","multi").get(k),(50002-k)/3,rb[3],rt[3]/1e6,gb[3],gt[3]/1e6);
        }
        GridTests.check(nsR>nsG,"aggregate median throughput did not improve");
        System.out.printf(Locale.ROOT,"BENCH TOTAL entities=200 q=50000 ref=%dB/%.3fms G=%dB/%.3fms allocation_saved=%.2f%% throughput=%.2fx%n",totalR,nsR/1e6,totalG,nsG/1e6,100.0*(totalR-totalG)/totalR,(double)nsR/nsG);
    }
}