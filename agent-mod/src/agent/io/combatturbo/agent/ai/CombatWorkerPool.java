package io.combatturbo.agent.ai;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/** Single producer, fixed daemon team. Batch publication and final rendezvous are
 * monitor release/acquire; no task objects or barriers are created per batch. */
public final class CombatWorkerPool implements AutoCloseable {
    private static final ThreadLocal<Boolean> WORKER=new ThreadLocal<>(), TASK=new ThreadLocal<>();
    public static boolean isWorkerThread(){return WORKER.get()==Boolean.TRUE;}
    public static boolean inParallelTask(){return TASK.get()==Boolean.TRUE;}
    private final Object lock = new Object();
    private final Thread[] team;
    private final AtomicInteger cursor = new AtomicInteger();
    private volatile boolean stopping, broken;
    private boolean running;
    private int epoch, limit, outstanding, grain;
    private IntConsumer body;
    private volatile Throwable failure;
    public static int configuredWorkers() {
        int n = Math.min(6,Math.max(2,Runtime.getRuntime().availableProcessors()-2));
        return Math.min(32,Math.max(1,Integer.getInteger("combatturbo.ai.workers",n)));
    }
    public CombatWorkerPool(int workers) {
        if(workers<1||workers>32)throw new IllegalArgumentException("workers");
        team=new Thread[workers];
        try {
            for(int i=0;i<workers;i++){
                team[i]=new Thread(null,this::worker,"combat-turbo-ai-"+i,0,false);
                team[i].setDaemon(true);team[i].setContextClassLoader(null);team[i].start();
            }
        }catch(RuntimeException|Error ex){close();throw ex;}
    }
    private void worker() {
        WORKER.set(Boolean.TRUE);
        try {
        int last=0;
        for(;;){
            synchronized(lock){
                while(!stopping&&epoch==last)try{lock.wait();}catch(InterruptedException ignored){}
                if(stopping)return;last=epoch;
            }
            help();
            synchronized(lock){if(--outstanding==0)lock.notifyAll();}
        }
        } finally {
            io.combatturbo.agent.FastGridState.releaseThreadCaches();
            SharedStateRuntime.releaseThreadCaches();
            WORKER.remove();TASK.remove();
        }
    }
    private void help(){
        Boolean prior=TASK.get();TASK.set(Boolean.TRUE);
        try{
            for(int i;failure==null&&(i=cursor.getAndAdd(grain))<limit;){
                int end=Math.min(limit,i+grain);
                for(;i<end;i++)body.accept(i);
            }
        }catch(Throwable ex){failure=ex;}
        finally{if(prior==null)TASK.remove();else TASK.set(prior);}
    }
    public boolean run(int count, IntConsumer task){
        if(count<0||count>Integer.MAX_VALUE-4096||task==null)throw new IllegalArgumentException();
        synchronized(lock){
            if(stopping||broken||running)return false;
            if(count==0)return true;
            running=true;limit=count;grain=Math.max(1,Math.min(16,count/(team.length*8)));
            cursor.set(0);body=task;outstanding=team.length;++epoch;lock.notifyAll();
        }
        help();
        boolean interrupted=false;
        synchronized(lock){
            while(outstanding!=0)try{lock.wait();}catch(InterruptedException ex){interrupted=true;}
            if(failure!=null){broken=true;ParallelAiRuntime.logFailure(failure);failure=null;}
            body=null;running=false;lock.notifyAll();
        }
        if(interrupted)Thread.currentThread().interrupt();
        return !broken;
    }
    public boolean tripped(){return broken;}
    @Override public void close(){
        boolean interrupted=false;
        synchronized(lock){
            while(running)try{lock.wait();}catch(InterruptedException ex){interrupted=true;}
            stopping=true;lock.notifyAll();
        }
        for(Thread t:team)if(t!=null&&t!=Thread.currentThread()){
            for(;;)try{t.join();break;}catch(InterruptedException ex){interrupted=true;}
        }
        if(interrupted)Thread.currentThread().interrupt();
    }
}