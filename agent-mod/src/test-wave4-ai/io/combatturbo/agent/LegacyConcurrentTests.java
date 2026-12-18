package io.combatturbo.agent;

import java.util.*;
import java.util.concurrent.*;

public final class LegacyConcurrentTests {
    public static void main(String... args) throws Exception {
        var grid = new FastGridState(12,12);
        var executor = Executors.newFixedThreadPool(8);
        var expected = new ArrayList<Integer>();
        for (int x=0;x<12;x++) for (int y=0;y<12;y++) {
            int z=x*12+y;
            grid.addCell(x,y,z);
            grid.addCell(x,y,z);
            expected.add(z);
        }
        FastGridState.publishReadOnlyAiPhase();
        try {
            try {
                grid.addCell(0,0,-1);
                throw new AssertionError("mutation during published phase");
            } catch(IllegalStateException expectedException) { }
            var latch=new CountDownLatch(8);
            List<Future<Object[]>> jobs=new ArrayList<>();
            for(int i=0;i<8;i++) jobs.add(executor.submit(() -> {
                var scratch=AttackVectorScratch.acquire(Integer.class);
                if (scratch==null) throw new AssertionError("scratch missing");
                latch.countDown();
                if (!latch.await(10,TimeUnit.SECONDS)) throw new AssertionError("worker rendezvous");
                try {
                    if (AttackVectorScratch.acquire(Integer.class)!=null) throw new AssertionError("scratch reentry");
                    for(int run=0;run<2_000;run++){
                        var actual=new ArrayList<>();
                        grid.query(0,11,0,11).forEachRemaining(actual::add);
                        if (!expected.equals(actual)) throw new AssertionError("grid order/membership");
                    }
                    return scratch;
                } finally {
                    AttackVectorScratch.release(scratch);
                    var again=AttackVectorScratch.acquire(Integer.class);
                    if (again!=scratch) throw new AssertionError("scratch not reused");
                    AttackVectorScratch.release(again);
                }
            }));
            var identity=Collections.newSetFromMap(new IdentityHashMap<Object[],Boolean>());
            for (var job:jobs) if (!identity.add(job.get(30,TimeUnit.SECONDS))) throw new AssertionError("shared vector scratch");
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(30,TimeUnit.SECONDS);
            FastGridState.endReadOnlyAiPhase();
        }
        grid.removeCell(0,0,0);
        grid.removeCell(0,0,0);
        if (grid.query(0,0,0,0).hasNext()) throw new AssertionError("phase did not end");
        System.out.println("PASS LegacyConcurrentTests: 8 workers, 16,000 ordered spill queries, TLS isolation/reentry/reuse, phase mutation guard");
    }
}
