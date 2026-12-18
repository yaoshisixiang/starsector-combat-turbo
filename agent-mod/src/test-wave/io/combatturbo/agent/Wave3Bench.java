package io.combatturbo.agent;
import java.util.*;
import java.lang.management.ManagementFactory;

/** Same data, prewarmed stable sets. Reports lookup-only vs scan, separately from rebuild. */
public final class Wave3Bench {
    static final com.sun.management.ThreadMXBean mem=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static final int N=60000;
    static final ArrayList<Object> keys=new ArrayList<>();
    static final LinkedHashSet<Member> members=new LinkedHashSet<>();
    static final EpochMembershipSet epoch=new EpochMembershipSet();
    static final DeployedMemberIndexSet index=new DeployedMemberIndexSet();
    static final Object[] queries=new Object[4096];
    record Member(Object ship,int id){}
    static volatile Object escaped;
    static volatile int sink;
    static int query(boolean indexed){
        int sum=0;
        for(int i=0;i<N;i++){
            Object key=queries[i&(queries.length-1)];
            Member hit=null;
            if(indexed){if(index.needsRebuild())throw new AssertionError();hit=(Member)index.lookupShip(key);}
            else for(Member m:members)if(m.ship==key){hit=m;break;}
            sum+=hit==null?0:hit.id;
        }
        return sum;
    }
    static int membership(boolean pooled){
        int sum=0;
        for(int i=0;i<N;i++){
            Set<Object> s=pooled?epoch.acquire():new HashSet<>();
            try{s.addAll(keys);sum+=s.size()+(s.contains(keys.get(i%keys.size()))?1:0);escaped=s;}
            finally{if(pooled)EpochMembershipSet.release(s);}
        }
        return sum;
    }
    static void report(boolean fleet){
        int expected=fleet?query(false):membership(false);
        for(int round=0;round<6;round++)for(int phase=0;phase<2;phase++){
            boolean fast=((round+phase)&1)!=0;sink=fleet?query(fast):membership(fast);
        }
        long[][] times=new long[2][9],alloc=new long[2][9];
        for(int round=0;round<9;round++)for(int phase=0;phase<2;phase++){
            int side=(round+phase)&1;boolean fast=side!=0;
            long id=Thread.currentThread().getId(), b=mem.getThreadAllocatedBytes(id),t=System.nanoTime();
            sink=fleet?query(fast):membership(fast);
            times[side][round]=System.nanoTime()-t; alloc[side][round]=mem.getThreadAllocatedBytes(id)-b;
            if(sink!=expected)throw new AssertionError("bench checksum");
        }
        for(int i=0;i<2;i++){Arrays.sort(times[i]); Arrays.sort(alloc[i]);}
        System.out.printf(Locale.ROOT,"W050BENCH %s n=%d old %.2f B/op %.2f ns/op new %.2f B/op %.2f ns/op throughput %.2fx checksum=%d%n",
            fleet?"200 deployed first-hit scan vs stable identity index":"24 keys HashSet vs acquired Epoch set", N,(double)alloc[0][4]/N,(double)times[0][4]/N,(double)alloc[1][4]/N,(double)times[1][4]/N,(double)times[0][4]/times[1][4],expected);
    }
    public static void main(String[] args){
        if(!mem.isThreadAllocatedMemorySupported())throw new AssertionError("allocation counter unavailable");
        mem.setThreadAllocatedMemoryEnabled(true);
        var rnd=new Random(0x500);var target=new Object[256];
        for(int i=0;i<256;i++){target[i]=new Object();if(i<24)keys.add(target[i]);
            if(i<200){Member m=new Member(target[i],i+1);members.add(m);index.add(m);}}
        index.beginRebuild();for(var m:members)index.indexEntry(m,m.ship,null);index.finishRebuild();
        for(int i=0;i<queries.length;i++)queries[i]=target[rnd.nextInt(target.length)];
        report(false);report(true);
    }
}
