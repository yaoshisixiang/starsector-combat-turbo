package io.combatturbo.agent.ai;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static io.combatturbo.agent.ai.ParallelAiRuntime.*;

final class VanillaAiSchedulerTests {
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void waitFor(CountDownLatch latch){
        try{check(latch.await(5,TimeUnit.SECONDS),"worker never entered callback");}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
    }
    public static void main(String[] args)throws Throwable {run();}
    static double run() throws Throwable {
        var owner=Thread.currentThread();
        try(var batch=new Batch(6)){
            batch.allowWorkersForTests(); // v0.9.5 fail-closed: direct Batch fixtures must opt in to worker dispatch
            var active=new CountDownLatch(1);
            var reached=new AtomicIntegerArray(33);
            var ordinal=new ArrayList<Integer>();
            int[] visible=new int[16];
            batch.begin();
            for(int i=0;i<11;i++){
                batch.add(WAVE2,i+11,.03125f);
                batch.add(SAFE,i+22,.03125f);
                batch.add(WAVE1,i,.03125f);
            }
            check(batch.finish((o,dt)->{
                int i=(Integer)o;
                check(dt==.03125f,"original dt changed");
                check(reached.incrementAndGet(i)==1,"duplicate invocation "+i);
                if(i<11){
                    if(Thread.currentThread()!=owner)active.countDown();else waitFor(active);
                    visible[i]=i+19;
                }else if(i<22){
                    for(int j=0;j<11;j++)check(visible[j]==j+19,"wave A output not published before B");
                }else{
                    check(Thread.currentThread()==owner,"safe invocation on worker");
                    for(int j=0;j<22;j++)check(reached.get(j)==1,"safe before workers complete");
                    ordinal.add(i);
                }
            }),"healthy wave tripped");
            for(int i=0;i<33;i++)check(reached.get(i)==1,"missing invocation "+i);
            check(ordinal.equals(List.of(22,23,24,25,26,27,28,29,30,31,32)),"safe lane reorder");
            boolean[] phaseOpen={false};
            batch.begin();
            for(int i=0;i<16;i++)batch.add(WAVE1,i,1f);
            batch.add(SAFE,16,1f);
            var safefault=new IllegalArgumentException("injected owner fault");
            try{
                batch.finish((o,dt)->{
                    if((Integer)o==16){
                        check(!phaseOpen[0]&&Thread.currentThread()==owner,"safe inside published phase");
                        throw safefault;
                    }
                    check(phaseOpen[0],"worker began without phase publication");
                },()->phaseOpen[0]=true,()->phaseOpen[0]=false);
                throw new AssertionError("owner exception was swallowed");
            }catch(IllegalArgumentException ex){check(ex==safefault,"owner exception replaced");}
            check(!batch.tripped()&&!phaseOpen[0],"owner exception corrupted reusable phase");
            checkSerial(batch,owner,"threshold");
            batch.begin();
            for(int i=0;i<120;i++)batch.add(WAVE1,i,1f);
            for(int i=120;i<140;i++)batch.add(i%2==0?SAFE:WAVE2,i,1f);
            var visits=new AtomicIntegerArray(140);
            var safe=new ArrayList<Integer>(); var faultEntered=new CountDownLatch(1);
            check(!batch.finish((o,dt)->{
                int i=(Integer)o;
                check(visits.incrementAndGet(i)==1,"failure replayed actor "+i);
                if(i<120 && Thread.currentThread()!=owner){faultEntered.countDown();throw new IllegalStateException("injected worker fault");}
                if(i<120)waitFor(faultEntered);
                if(i>=120){check(Thread.currentThread()==owner,"fault moved safe off owner");safe.add(i);}
            }),"worker failure not reported");
            check(batch.tripped(),"failure did not trip fuse");
            for(int i=120;i<140;i++)check(safe.get(i-120)==i,"safe lane after failure reordered or missed");
            batch.clear();
            checkSerial(batch,owner,"fuse persists");
        }

        var fixture=new VanillaAiBenchmark();
        try(var batch=new Batch(6)){
            batch.allowWorkersForTests();
            Advance think=(o,dt)->fixture.think((Integer)o);
            Integer[] actors=new Integer[VanillaAiBenchmark.COUNT];
            for(int i=0;i<actors.length;i++)actors[i]=i;
            var seq=(VanillaAiBenchmark.Frame)()->{
                for(int i=0;i<actors.length;i++)fixture.think(i);
            };
            var par=(VanillaAiBenchmark.Frame)()->{
                batch.begin();
                try{
                    for(int i=0;i<actors.length;i++){
                        int l=fixture.lane[i];
                        batch.add(l==0?WAVE1:l==1?WAVE2:SAFE,actors[i],1f/60f);
                    }
                    check(batch.finish(think),"bench tripped");
                }catch(Throwable e){throw new AssertionError(e);}
                finally{batch.clear();}
            };
            double ratio=fixture.compare(seq,par);
            System.out.println("PASS vanilla AI scheduler: A -> B visibility, owner-only Safe Lane order, minimum size and worker fault fuse");
            return ratio;
        }
    }
    private static void checkSerial(Batch batch,Thread owner,String why)throws Throwable{
        batch.begin();
        int n=why.equals("threshold")?7:24;
        for(int i=0;i<n;i++)batch.add(i%2==0?WAVE2:WAVE1,i,.125f);
        var next=new int[1];
        batch.finish((o,dt)->{
            check(Thread.currentThread()==owner && (Integer)o==next[0]++ && dt==.125f,
                    "serial fallback order/thread/timestep: "+why);
        });
        check(next[0]==n,"serial fallback incomplete: "+why);
        batch.clear();
    }
}


