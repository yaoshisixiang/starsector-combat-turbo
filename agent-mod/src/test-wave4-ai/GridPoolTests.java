package io.combatturbo.agent.ai;

import java.util.*;
import java.util.concurrent.*;

/** Production worker-pool lifecycle, fault fuse and exact-once jobs. */
public final class GridPoolTests {
    private static void check(boolean ok,String why){ if(!ok) throw new AssertionError(why); }
    private static void workerStress() {
        var counts=new java.util.concurrent.atomic.AtomicIntegerArray(2048);
        Thread owner=Thread.currentThread();
        var names=java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        try(var pool=new CombatWorkerPool(6)){
            for(int round=1;round<=10;round++){
                var workerEntered=new CountDownLatch(1);
                check(pool.run(counts.length(),i->{
                    counts.incrementAndGet(i);
                    var self=Thread.currentThread();
                    if(self!=owner){
                        check(self.isDaemon(),"worker is not a daemon");
                        names.add(self.getName());
                        workerEntered.countDown();
                    } else if(i==0){
                        try { check(workerEntered.await(5,TimeUnit.SECONDS),"worker did not enter published batch"); }
                        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                    }
                }),"healthy batch rejected");
                for(int i=0;i<counts.length();i++) check(counts.get(i)==round,"task index not visited exactly once");
            }
            check(!names.isEmpty() && names.size()<=6
                && names.stream().allMatch(n->n.matches("combat-turbo-ai-[0-9]+")),"worker identity/count");
            check(!pool.tripped(),"healthy worker fuse tripped");
            check(!pool.run(2048,i->{ if(i==17) throw new IllegalStateException("injected fixture"); }),"fault accepted");
            check(pool.tripped(),"failed worker batch did not trip fuse");
            var later=new java.util.concurrent.atomic.AtomicInteger();
            check(!pool.run(8,i->later.incrementAndGet()) && later.get()==0,"tripped pool accepted more work");
        }
        System.out.println("Worker pool: exact-once 10 x 2048 jobs; bounded daemon workers; injected fault isolated");
    }

    public static void run() throws Exception {
        workerStress();

    }

    public static void main(String[] args) throws Exception {run();}
}
