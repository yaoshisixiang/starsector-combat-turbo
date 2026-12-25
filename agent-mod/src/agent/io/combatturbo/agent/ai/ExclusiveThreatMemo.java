package io.combatturbo.agent.ai;
import java.util.Map;

/** A foreign reader first revokes the bias forever. active/shared form a
 * two-flag volatile handshake (store then load on each side), NOT a thread-ID exclusion test.
 * Every public access is inside one exclusive section or the same monitor.
 * The evaluator itself is never inside either. */
@SuppressWarnings({"rawtypes","unchecked"})
public final class ExclusiveThreatMemo extends ThreatMemo {
    // Never wait for another shared operation (which may call user Map code)
    // merely to publish completion of an exclusive operation.
    private final Object handoff=new Object();
    private final Thread owner=Thread.currentThread();
    private volatile boolean shared,active;
    private int depth; // owner-only, supports map callback reentry
    public ExclusiveThreatMemo(Class<?> d,Class<?> k,Class<?> r,boolean newer){super(d,k,r,newer,true);}
    ExclusiveThreatMemo(Class<?> d,Class<?> k,Class<?> r,boolean newer,boolean skipLookup){super(d,k,r,newer,true,skipLookup);}
    private boolean enterExclusive(){
        if(Thread.currentThread()!=owner)return false;
        if(depth!=0){depth++;return true;}
        if(shared)return false;
        active=true;
        if(!shared){depth=1;return true;}
        publishIdle();return false;
    }
    private void publishIdle(){active=false;if(shared){synchronized(handoff){handoff.notifyAll();}}}
    private void leaveExclusive(){if(--depth==0)publishIdle();}
    private void awaitShared(){
        if(!shared)shared=true;
        if(!active)return;
        boolean interrupted=false;
        synchronized(handoff){while(active)try{handoff.wait();}catch(InterruptedException e){interrupted=true;}}
        if(interrupted)Thread.currentThread().interrupt();
    }
    @Override public Object scratch(Object d,Object k,Map m){
        if(enterExclusive()){try{return scratchCore(d,k,m);}finally{leaveExclusive();}}
        awaitShared();synchronized(this){return scratchCore(d,k,m);}
    }
    @Override public void releaseScratch(Object o){
        if(enterExclusive()){try{releaseScratchCore(o);return;}finally{leaveExclusive();}}
        awaitShared();synchronized(this){releaseScratchCore(o);}
    }
    @Override public Object detach(Object o){
        if(enterExclusive()){try{return detachCore(o);}finally{leaveExclusive();}}
        awaitShared();synchronized(this){return detachCore(o);}
    }
    @Override public int begin(Object d,Object k,Object out,Map m){
        if(enterExclusive()){try{return beginCore(d,k,out,m);}finally{leaveExclusive();}}
        awaitShared();synchronized(this){return beginCore(d,k,out,m);}
    }
    @Override public void end(int lease,Object out){
        if(enterExclusive()){try{endCore(lease,out);return;}finally{leaveExclusive();}}
        awaitShared();synchronized(this){endCore(lease,out);}
    }
    @Override public Object put(Map m,Object key,Object out){
        if(enterExclusive()){try{return putCore(m,key,out);}finally{leaveExclusive();}}
        awaitShared();synchronized(this){return putCore(m,key,out);}
    }
    @Override public void clear(Map m){
        if(enterExclusive()){try{clearCore(m);return;}finally{leaveExclusive();}}
        awaitShared();synchronized(this){clearCore(m);}
    }
}
