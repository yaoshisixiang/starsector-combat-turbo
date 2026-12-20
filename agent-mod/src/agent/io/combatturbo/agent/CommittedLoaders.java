package io.combatturbo.agent;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Per-loader carrier ownership. Hot readers see an immutable snapshot without taking a lock. */
public final class CommittedLoaders {
    private static final Object NULL_LOADER=new Object();
    private record Entry(WeakReference<Object> loader,Set<String> carriers){}
    private volatile List<Entry> entries=List.of();

    public void add(ClassLoader loader,String carrier){update(loader,carrier,true);}
    public void remove(ClassLoader loader,String carrier){update(loader,carrier,false);}
    private synchronized void update(ClassLoader loader,String carrier,boolean add){
        Object key=loader==null?NULL_LOADER:loader;
        String name=carrier==null?"":carrier;
        var next=new ArrayList<Entry>(entries.size()+1);
        boolean found=false;
        for(var entry:entries){
            Object actual=entry.loader.get();
            if(actual==null)continue;
            if(actual!=key){next.add(entry);continue;}
            found=true;
            var carriers=new HashSet<>(entry.carriers);
            if(add)carriers.add(name);else carriers.remove(name);
            if(!carriers.isEmpty())next.add(new Entry(entry.loader,Set.copyOf(carriers)));
        }
        if(add&&!found)next.add(new Entry(new WeakReference<>(key),Set.of(name)));
        entries=List.copyOf(next);
    }
    public boolean contains(ClassLoader loader){
        Object key=loader==null?NULL_LOADER:loader;
        var snapshot=entries;
        for(int i=0;i<snapshot.size();i++)if(snapshot.get(i).loader.get()==key)return true;
        return false;
    }
    public boolean contains(ClassLoader loader,String carrier){
        Object key=loader==null?NULL_LOADER:loader;
        var snapshot=entries;
        for(int i=0;i<snapshot.size();i++){
            var entry=snapshot.get(i);
            if(entry.loader.get()==key)return entry.carriers.contains(carrier==null?"":carrier);
        }
        return false;
    }
    public boolean any(){
        var snapshot=entries;
        for(int i=0;i<snapshot.size();i++)if(snapshot.get(i).loader.get()!=null)return true;
        return false;
    }
    public synchronized void clearForTest(){entries=List.of();}
}
