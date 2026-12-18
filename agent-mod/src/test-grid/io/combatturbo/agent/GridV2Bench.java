package io.combatturbo.agent;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Frozen 0.4.0 source (GridBaseline040) vs current state; both with normal EA.
 * Same inserts, bounds and consumption. Volatile publication makes each snapshot escape. */
public final class GridV2Bench {
    static final com.sun.management.ThreadMXBean MX=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static volatile Iterator<?> escape; static volatile Object gridEscape; static volatile int sink;
    record Sample(long ns,long bytes,int sum){}
    static Sample batch(boolean old,int mode,int count,GridBaseline040 prev,FastGridState cur){
        long alloc=MX.getCurrentThreadAllocatedBytes(), start=System.nanoTime();int sum=0;
        for(int i=0;i<count;i++){
            if(mode==2){
                gridEscape=old?new GridBaseline040(60,24):new FastGridState(60,24);
                continue;
            }
            int x=(i%5)*12;
            int sx=mode==3?x+6:mode==4?60:mode==1?0:x;
            int ex=mode==3 || mode==4?sx:mode==1?59:x+11;
            int ey=mode==3?4:mode==4?0:23;
            var it=old?prev.query(sx,ex,0,ey):cur.query(sx,ex,0,ey);
            escape=it;while(it.hasNext())sum=31*sum+System.identityHashCode(it.next());
        }
        long ns=System.nanoTime()-start, bytes=MX.getCurrentThreadAllocatedBytes()-alloc;sink=sum;
        return new Sample(ns,bytes,sum);
    }
    public static void main(String[] args){
        if(!MX.isThreadAllocatedMemoryEnabled())MX.setThreadAllocatedMemoryEnabled(true);
        var prev=new GridBaseline040(61,24);var cur=new FastGridState(61,24);
        for(int k=1;k<5;k++)for(int i=0;i<k;i++){
            Object o=new Object();int x=k*12+6;
            prev.addCell(x,i,o);prev.addCell(x,i+1,o);cur.addCell(x,i,o);cur.addCell(x,i+1,o);
        }
        for(int i=0;i<10;i++){Object o=new Object();prev.addCell(60,0,o);cur.addCell(60,0,o);}
        for(int m=0;m<5;m++){
            int rounds=m==2?1500:40000;
            for(int i=0;i<8;i++)for(int j=0;j<2;j++)batch(j==(i&1),m,rounds,prev,cur);
            long[][] times=new long[2][9], alloc=new long[2][9];
            for(int i=0;i<9;i++){
                int first=0;
                for(int k=0;k<2;k++){int j=(i+k)&1;var b=batch(j==0,m,rounds,prev,cur);
                    times[j][i]=b.ns;alloc[j][i]=b.bytes;
                    if(k==0)first=b.sum;else if(first!=b.sum)throw new AssertionError("checksum");
                }
            }
            for(var a:times)Arrays.sort(a);for(var a:alloc)Arrays.sort(a);
            if(m!=1 && m!=4 && alloc[1][4]>=alloc[0][4])throw new AssertionError("expected lower allocation");
            System.out.printf(Locale.ROOT,"V041BENCH %-20s n=%d old %.2f B/op %.1f ns/op new %.2f B/op %.1f ns/op throughput %.2fx%n",
               List.of("sparse 0..4 query","sparse 10 spill","empty grid ctor","compact 0..4 query","dense 10 one cell").get(m),rounds,
               (double)alloc[0][4]/rounds,(double)times[0][4]/rounds,(double)alloc[1][4]/rounds,(double)times[1][4]/rounds,(double)times[0][4]/times[1][4]);
        }
    }
}
