package io.combatturbo.agent.campaign;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Private derived-state observation. No market/shop/plugin callback is called on either path. */
public final class ReachIndexState {
    private ReachIndexState(){}
    private static final String C="com.fs.starfarer.campaign.";
    private static final String MARKET=C+"econ.Market", REACH=C+"econ.reach.ReachEconomy";
    private static final String ENTITY=C+"BaseCampaignEntity", BASE=C+"BaseLocation";
    private static final AtomicLong ECONOMY_INDEX_EPOCH=new AtomicLong();
    public static void mutation(){ECONOMY_INDEX_EPOCH.incrementAndGet();}

    interface Access {
        Object primary(Object market) throws ReflectiveOperationException;
        String marketId(Object market) throws ReflectiveOperationException;
        Object location(Object primary) throws ReflectiveOperationException;
        String locationName(Object location) throws ReflectiveOperationException;
    }
    private static Field field(Class<?> c,String name) throws ReflectiveOperationException {
        Field f=c.getDeclaredField(name);
        if(!f.trySetAccessible())throw new IllegalAccessException(name);
        return f;
    }
    private static Class<?> owner(Class<?> type,String name) throws ClassNotFoundException {
        return Class.forName(name,false,type.getClassLoader());
    }
    // A private control-flow signal, always consumed by reuse/capture. Unsupported
    // inputs may persist across every rebuild; don't allocate or collect a trace per miss.
    private static final class Unknown extends ReflectiveOperationException {
        @Override public Throwable fillInStackTrace(){return this;}
    }
    private static final Unknown UNKNOWN=new Unknown();
    private record Reader(Field primary,Field id,Field containing,Field name){}
    private static final ClassValue<Reader> READERS=new ClassValue<>(){
        @Override protected Reader computeValue(Class<?> type){
            try {
                if(type.getName().equals(MARKET))return new Reader(field(type,"primaryEntity"),field(type,"id"),null,null);
                String name=type.getName();
                if(name.equals(C+"StarSystem")||name.equals(C+"Hyperspace")||name.equals(BASE)){
                    if(type.getMethod("equals",Object.class).getDeclaringClass()!=Object.class||
                        type.getMethod("hashCode").getDeclaringClass()!=Object.class)return new Reader(null,null,null,null);
                    Class<?> locationClass=type.getMethod("getId").getDeclaringClass();
                    if(locationClass.getName().equals(C+"StarSystem"))
                        return new Reader(null,null,null,field(locationClass,"baseName"));
                    if(locationClass.getName().equals(BASE))
                        return new Reader(null,null,null,field(locationClass,"displayName"));
                }
                Class<?> e=owner(type,ENTITY);
                if(e.isAssignableFrom(type)&&Arrays.stream(type.getMethods()).filter(m->m.getName().equals("getContainingLocation")&&m.getParameterCount()==0)
                    .allMatch(m->m.getDeclaringClass()==e))
                    return new Reader(null,null,field(e,"containingLocation"),null);
            } catch(ReflectiveOperationException|RuntimeException|LinkageError unsupported) { /* decline below */ }
            return new Reader(null,null,null,null);
        }
    };
    private static final Access EXACT=new Access(){
        Object get(Object o,Field f) throws ReflectiveOperationException {
            if(f==null)throw UNKNOWN;
            return f.get(o);
        }
        public Object primary(Object o)throws ReflectiveOperationException{return get(o,READERS.get(o.getClass()).primary);}
        public String marketId(Object o)throws ReflectiveOperationException{return (String)get(o,READERS.get(o.getClass()).id);}
        public Object location(Object o)throws ReflectiveOperationException{return get(o,READERS.get(o.getClass()).containing);}
        public String locationName(Object o)throws ReflectiveOperationException{
            String n=(String)get(o,READERS.get(o.getClass()).name);
            if(n==null)throw UNKNOWN; // vanilla getId will throw on this input
            return n;
        }
    };
    private record Fields(Field markets,Field locations,Field byId,Field byLocation,Field exposed,Field bucketExposed,Field snapshot,Field dirty,Field epoch){}
    private static final String P="io$ct$reach", EXP=P+"Exposed", BUCKET=P+"BucketExposed", STATE=P+"State", EPOCH=P+"Epoch";
    private static final ClassValue<Optional<Fields>> REACH_FIELDS=new ClassValue<>(){
        @Override protected Optional<Fields> computeValue(Class<?> type){
            if(!type.getName().equals(REACH))return Optional.empty();
            try{return Optional.of(new Fields(field(type,"markets"),field(type,"locationsWithMarkets"),field(type,"idToMarket"),
                field(type,"locationToMarket"),field(type,EXP),field(type,BUCKET),field(type,STATE),
                field(type,"locationCacheNeedsUpdate"),field(type,EPOCH)));}
            catch(ReflectiveOperationException|RuntimeException|LinkageError e){return Optional.empty();}
        }
    };
    private static boolean eligible(Fields f,Object r)throws ReflectiveOperationException {
        return !f.exposed.getBoolean(r)&&!f.bucketExposed.getBoolean(r)&&!f.dirty.getBoolean(r)&&f.locations.get(r)!=null&&f.byId.get(r)!=null&&f.byLocation.get(r)!=null;
    }
    public static boolean hasValueLookup(Object r){
        return r!=null&&REACH_FIELDS.get(r.getClass()).isPresent();
    }
    public static void idMapExposed(){
        try{System.err.println("[combat-turbo] ReachEconomy: live idToMarket exposed; RC8 clears and reuses this map. Cache disabled for this instance.");}
        catch(Throwable ignored){}
    }
    public static boolean reuse(Object r){
        if(r==null)return false;
        Fields f=REACH_FIELDS.get(r.getClass()).orElse(null);
        if(f==null)return false;
        Snapshot s=null;
        try{
            s=(Snapshot)f.snapshot.get(r);
            long epoch=ECONOMY_INDEX_EPOCH.get();
            if(s!=null&&s.owner==Thread.currentThread()&&s.valid&&eligible(f,r)&&s.epoch==epoch&&s.rebuild==f.epoch.getLong(r)&&
                s.locationSet==f.locations.get(r)&&s.idMap==f.byId.get(r)&&s.locationMap==f.byLocation.get(r)&&
                s.matches(f.markets.get(r),EXACT)&&epoch==ECONOMY_INDEX_EPOCH.get())return true;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
        // Keep reusable storage but never allow it to hit between a failed rebuild and capture.
        if(s!=null)s.valid=false;
        return false;
    }
    public static void capture(Object r){
        if(r==null)return;
        Fields f=REACH_FIELDS.get(r.getClass()).orElse(null);
        if(f==null)return;
        Snapshot s=null;
        try{
            s=(Snapshot)f.snapshot.get(r);if(s!=null)s.valid=false;
            if(!eligible(f,r))return;
            if(s==null){s=new Snapshot();f.snapshot.set(r,s);}
            if(s.owner!=Thread.currentThread())return; // never mutate another dispatch thread's scratch rows
            long epoch=ECONOMY_INDEX_EPOCH.get(), generation=f.epoch.getLong(r);
            s.fill(f.markets.get(r),EXACT,epoch,generation,f.locations.get(r),f.byId.get(r),f.byLocation.get(r));
            if(epoch!=ECONOMY_INDEX_EPOCH.get()||generation!=f.epoch.getLong(r))s.valid=false;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){if(s!=null)s.valid=false;}
    }
    static final class Row {
        Object market,primary,location;String id,name;
        void clear(){market=primary=location=null;id=name=null;}
    }
    static final class Snapshot {
        Object list,locationSet,idMap,locationMap;Locale locale;
        long epoch,rebuild;Row[] rows=new Row[0];int n,blockedSlot=-1;Class<?> blockedType;final Thread owner=Thread.currentThread();volatile boolean valid;
        static Snapshot take(Object obj,Access a,long epoch,long rebuild,Object locations,Object ids,Object buckets) throws ReflectiveOperationException {
            var s=new Snapshot();s.fill(obj,a,epoch,rebuild,locations,ids,buckets);return s;
        }
        void fill(Object obj,Access a,long epoch,long rebuild,Object locations,Object ids,Object buckets)throws ReflectiveOperationException{
            valid=false;
            list=locationSet=idMap=locationMap=locale=null;
            if(obj==null||obj.getClass()!=ArrayList.class)return;
            var live=(ArrayList<?>)obj;int size=live.size();
            if(blockedSlot>=0&&blockedSlot<size){
                Object m=live.get(blockedSlot);
                if(m!=null&&m.getClass()==blockedType)return;
            }
            blockedSlot=-1;blockedType=null;
            if(rows.length<size)rows=Arrays.copyOf(rows,Math.max(size,rows.length+rows.length/2));
            for(int i=size;i<n;i++)rows[i].clear();
            n=0;
            for(int i=0;i<size;i++){
                Object m=live.get(i);
                if(m==null)return;
                if(a==EXACT && READERS.get(m.getClass()).primary==null){
                    blockedSlot=i;blockedType=m.getClass();
                    // Release all stale references while dormant; keep Row objects for re-entry.
                    for(Row row:rows)if(row!=null)row.clear();
                    n=0;return;
                }
                Row row=rows[i];if(row==null)rows[i]=row=new Row();
                n=i+1;row.market=m;row.primary=a.primary(m);row.location=row.primary==null?null:a.location(row.primary);
                row.id=a.marketId(m);row.name=row.location==null?null:a.locationName(row.location);
            }
            this.list=obj;locationSet=locations;idMap=ids;locationMap=buckets;this.epoch=epoch;this.rebuild=rebuild;
            locale=Locale.getDefault();valid=live.size()==size;
        }
        boolean matches(Object obj,Access a)throws ReflectiveOperationException{
            if(!valid||obj!=list||!locale.equals(Locale.getDefault()))return false;
            var live=(List<?>)obj;
            if(live.size()!=n)return false;
            for(int i=0;i<n;i++){
                var row=rows[i];
                if(live.get(i)!=row.market||a.primary(row.market)!=row.primary||!Objects.equals(a.marketId(row.market),row.id))return false;
                Object l=row.primary==null?null:a.location(row.primary);
                if(l!=row.location||l!=null&&!Objects.equals(a.locationName(l),row.name))return false;
            }
            return live.size()==n;
        }
    }
}
