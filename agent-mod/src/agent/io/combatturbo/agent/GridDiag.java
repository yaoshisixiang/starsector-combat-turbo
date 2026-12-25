package io.combatturbo.agent;
import java.util.concurrent.atomic.*;
import java.util.Arrays;
/** Process counters, initialized only when the system property is enabled. No grid/entity references. */
final class GridDiag {
    static final String[] N={"queries","identityScan","singleFast","busy","scratchDone","idInit","idGrow","idShrink","outGrow","outReset","hashShrink","stampShrink","idInitRefs","idInitInts","idGrowRefs","idGrowInts","idShrinkRefs","idShrinkInts","outGrowRefs","outResetRefs","identityUsed0_4","identityUsed5_12","identityUsed13_64","identityUsed65_256","identityUsed257_512","identityUsed513_1024","identityUsed1025_2048","identityUsedOver2048","scratchUsed0_4","scratchUsed5_12","scratchUsed13_64","scratchUsed65_256","scratchUsed257_512","scratchUsed513_1024","scratchUsed1025_2048","scratchUsedOver2048","largeGrowRefs","largeGrowInts","outGrowOver512Refs"};
    static final LongAdder[][] C={row(),row()};
    static final LongAccumulator[][] MAX={{mx(),mx()},{mx(),mx()}};
    static LongAccumulator mx(){return new LongAccumulator(Long::max,0);}
    static LongAdder[] row(){LongAdder[] r=new LongAdder[N.length];for(int i=0;i<r.length;i++)r[i]=new LongAdder();return r;}
    static int phase(){return FastGridState.readOnlyAiPhase()?1:0;}
    static void inc(int k){C[phase()][k].increment();}
    static void query(boolean phase){C[phase?1:0][0].increment();}
    // Schema indexes are kept stable for the frozen Doc08 observer. Identity
    // tables now allocate two int[cap] and zero references; cached hashes are
    // counted by element, without inventing a second table-grow event.
    static void identityAllocation(int k,int cap,int extra){
        LongAdder[] c=C[phase()];c[k].increment();long n=2L*cap+extra;
        c[13+(k-5)*2].add(n);if(k==6&&cap>1024)c[37].add(n);
    }
    static void hashAllocation(int k,int cap){
        LongAdder[] c=C[phase()];c[13+(k-5)*2].add(cap);
        if(k==6&&cap>512)c[37].add(cap);
    }
    static void allocation(int k,int cap){LongAdder[] c=C[phase()];c[k].increment();
        c[k==8?18:19].add(cap);if(k==8&&cap>512)c[38].add(cap);}
    static int bucket(int n){return n<=4?0:n<=12?1:n<=64?2:n<=256?3:n<=512?4:n<=1024?5:n<=2048?6:7;}
    static void used(int kind,int n){int p=phase();C[p][20+8*kind+bucket(n)].increment();MAX[p][kind].accumulate(n);}
    static long[] snapshot(){long[] x=new long[N.length*2];for(int p=0;p<2;p++)for(int i=0;i<N.length;i++)x[N.length*p+i]=C[p][i].sum();return x;}
    static String json(){StringBuilder s=new StringBuilder("{");for(int p=0;p<2;p++){if(p!=0)s.append(',');s.append(p==0?"\"mutable\":{":"\"readonly\":{");
        for(int i=0;i<N.length;i++){if(i>0)s.append(',');s.append('"').append(N[i]).append("\":").append(C[p][i].sum());}
        s.append(",\"maxIdentityUsed\":").append(MAX[p][0].get()).append(",\"maxScratchUsed\":").append(MAX[p][1].get()).append('}');}return s.append('}').toString();}
    // Wall-clock bracketing for the standalone grid-only arm. No AI telemetry /
    // shadow / JFR dependency. Sum snapshots are not transactionally frame-synced:
    // the report also bounds each delta with the two adjacent time samples.
    static void sample(){
        long t0=System.currentTimeMillis();long[] a=snapshot();long t1=System.currentTimeMillis();
        StringBuilder b=new StringBuilder("SCHEME_D_GRID_SAMPLE ").append(t0).append(' ').append(t1);
        for(long n:a)b.append(' ').append(n);System.out.println(b);
    }
    static {Thread sampler=new Thread(()->{try{while(true){sample();Thread.sleep(100);}}catch(InterruptedException stopped){Thread.currentThread().interrupt();}},"ct-grid-diag-sampler");sampler.setDaemon(true);sampler.start();Runtime.getRuntime().addShutdownHook(new Thread(()->System.out.println("DOC08_GRID "+json()),"ct-grid-diag"));}
}

