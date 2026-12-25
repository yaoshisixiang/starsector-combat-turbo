package io.combatturbo.agent.ai;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import io.combatturbo.agent.CommittedLoaders;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * Immutable per-frame candidate snapshot for the stock ship threat scans in
 * {@code D} and the four-argument {@code ooOO}/{@code Object} scan.
 *
 * <p>Constants: {@link #CELL}=2000F is the coarse grid edge (a 10000F radius
 * covers at most 11x11 cells before the one-cell safety margin); coordinates
 * outside +/-{@link #INDEX_LIMIT} or non-finite are marked unplaced and stay in
 * every owner-allowed candidate query; radii above {@link #MAX_RADIUS}, NaN or
 * negative radii, and rectangles above {@link #MAX_CELLS} cells fall back to
 * the vanilla repository list. The snapshot is only active during a WAVE1
 * worker call of the publishing batch and only for the exact repository object
 * that built it.</p>
 *
 * <p>The per-owner grid is a flat CSR layout (row-major over the owner's
 * bounding box, {@code offsets[cell]} .. {@code offsets[cell+1]} indexing
 * {@code ordinals}). The query path performs no per-ship boxing. Construction
 * uses O(N) counting sorts for the normal path (per-owner grouping and cell
 * ordinals) and scans the ship arrays a constant number of times; the
 * build-time owner->slot {@code HashMap<Integer,Integer>} still boxes owner
 * keys, and the outlier-owner median branch sorts its k cell arrays in
 * O(k log k). A per-owner bounding box wider or taller than
 * {@link #MAX_OWNER_SIDE} cells is treated as an outlier owner: the median
 * cell is used as the anchor and ships outside the anchored window are moved
 * to the unplaced list, which bounds grid memory at MAX_OWNER_SIDE^2 cells per
 * owner while keeping the candidate set a superset of the vanilla scan.</p>
 */
public final class ThreatShipSnapshot {
    /** Coarse cell edge in world units. */
    public static final float CELL=2000F;
    /** Largest absolute coordinate kept in the cell index; others are unplaced. */
    public static final float INDEX_LIMIT=10000000F;
    /** Largest radius served by the snapshot; larger radii use the vanilla repo list. */
    public static final float MAX_RADIUS=100000F;
    /** Largest coarse rectangle accepted without falling back to the vanilla repo list. */
    public static final int MAX_CELLS=16384;
    /** Largest per-owner grid edge before the median-anchored outlier demotion runs. */
    public static final int MAX_OWNER_SIDE=256;
    /** Owner buckets at or below this many placed ships use a linear scan instead of the grid. */
    static final int LINEAR_SCAN_SHIPS=64;

    private static final String SHIP="com.fs.starfarer.combat.entities.Ship";
    private static final String ENGINE="com.fs.starfarer.combat.CombatEngine";
    private static final String REPO="com.fs.util.container.repo.ObjectRepository";
    private static final Object EPOCH_LOCK=new Object();
    private static volatile long EPOCH;
    private static volatile ThreatShipSnapshot CURRENT;
    /**
     * Weak identity set of loaders whose patch committed. Reads are lock-free
     * in the worker query; commits prune cleared references before publishing.
     */
    private static final CommittedLoaders ENABLED_LOADERS=new CommittedLoaders();

    // ------------------------------------------------------------------ cached handles and fields

    private static MethodHandle unreflect(Method method)throws IllegalAccessException{
        try{
            return MethodHandles.publicLookup().unreflect(method);
        }catch(IllegalAccessException denied){
            if(!method.trySetAccessible())throw denied;
            try{
                return MethodHandles.lookup().unreflect(method);
            }catch(IllegalAccessException still){
                return MethodHandles.privateLookupIn(method.getDeclaringClass(),MethodHandles.lookup()).unreflect(method);
            }
        }
    }

    /** Access to a location object: Vector2f public float x/y fields, or getX/getY as a fallback. */
    private static final class LocAccess {
        final Field fx, fy;
        final MethodHandle getX, getY;
        LocAccess(Field fx,Field fy,MethodHandle getX,MethodHandle getY){this.fx=fx;this.fy=fy;this.getX=getX;this.getY=getY;}
        float x(Object location)throws Throwable{return fx!=null?fx.getFloat(location):(float)getX.invoke(location);}
        float y(Object location)throws Throwable{return fy!=null?fy.getFloat(location):(float)getY.invoke(location);}
    }

    private static Field floatField(Class<?> type,String name){
        try{
            Field field=type.getField(name);
            if(Modifier.isStatic(field.getModifiers())||field.getType()!=float.class)return null;
            return field;
        }catch(NoSuchFieldException publicMissing){
            try{
                Field field=type.getDeclaredField(name);
                if(Modifier.isStatic(field.getModifiers())||field.getType()!=float.class)return null;
                if(!field.trySetAccessible())return null;
                return field;
            }catch(NoSuchFieldException declaredMissing){
                return null;
            }
        }
    }

    private static final ClassValue<LocAccess> LOC_ACCESS=new ClassValue<>(){
        @Override protected LocAccess computeValue(Class<?> type){
            Field fx=floatField(type,"x"), fy=floatField(type,"y");
            if(fx!=null&&fy!=null)return new LocAccess(fx,fy,null,null);
            try{
                MethodHandle gx=unreflect(type.getMethod("getX"));
                MethodHandle gy=unreflect(type.getMethod("getY"));
                return new LocAccess(null,null,gx,gy);
            }catch(Throwable failure){
                return null;
            }
        }
    };

    private static final class CenterAccess {
        final MethodHandle getLocation;
        CenterAccess(MethodHandle getLocation){this.getLocation=getLocation;}
    }

    /** Cached center.getLocation(); the returned location is inspected through LOC_ACCESS by runtime class. */
    private static final ClassValue<CenterAccess> CENTER_ACCESS=new ClassValue<>(){
        @Override protected CenterAccess computeValue(Class<?> type){
            try{
                Method method=type.getMethod("getLocation");
                if(method.getReturnType()==void.class)return null;
                return new CenterAccess(unreflect(method));
            }catch(Throwable failure){
                return null;
            }
        }
    };

    private static final class EngineAccess {
        final MethodHandle getInstance, getObjects;
        EngineAccess(MethodHandle getInstance,MethodHandle getObjects){this.getInstance=getInstance;this.getObjects=getObjects;}
    }

    /** Cache by resolved engine class, without pinning a child loader through a map value. */
    private static final ClassValue<EngineAccess> ENGINE_ACCESS=new ClassValue<>(){
        @Override protected EngineAccess computeValue(Class<?> engineClass){
            try{
                return new EngineAccess(unreflect(engineClass.getMethod("getInstance")),
                        unreflect(engineClass.getMethod("getObjects")));
            }catch(Throwable failure){
                return null;
            }
        }
    };

    /** Per-ship handles derived from the repository's own loader; null when that loader has no stock Ship. */
    private static final class ShipAccess {
        final MethodHandle getOwner, getLocation;
        final LocAccess location;
        ShipAccess(MethodHandle getOwner,MethodHandle getLocation,LocAccess location){
            this.getOwner=getOwner;this.getLocation=getLocation;this.location=location;
        }
    }

    /** Strict per-class metadata for building stock snapshots, not for vanilla fallback. */
    private static final class RepoAccess {
        final Class<?> shipClass;
        final MethodHandle getList;
        final ClassLoader loader;
        final CodeSource source;
        final ShipAccess ship;
        RepoAccess(Class<?> shipClass,MethodHandle getList,ClassLoader loader,CodeSource source,ShipAccess ship){
            this.shipClass=shipClass;this.getList=getList;this.loader=loader;this.source=source;this.ship=ship;
        }
    }

    private static final ClassValue<RepoAccess> REPO_ACCESS=new ClassValue<>(){
        @Override protected RepoAccess computeValue(Class<?> repoClass){
            try{
                ClassLoader loader=repoClass.getClassLoader();
                if(loader==null || !REPO.equals(repoClass.getName()))return null;
                Class<?> shipClass=Class.forName(SHIP,false,loader);
                if(shipClass.getClassLoader()!=loader)return null;
                MethodHandle getList=unreflect(repoClass.getMethod("getList",Class.class));
                ShipAccess ship=null;
                try{
                    Method getOwner=shipClass.getMethod("getOwner");
                    Method getLocation=shipClass.getMethod("getLocation");
                    LocAccess location=LOC_ACCESS.get(getLocation.getReturnType());
                    if(location!=null){
                        ship=new ShipAccess(unreflect(getOwner),unreflect(getLocation),location);
                    }
                }catch(Throwable missingShipMethods){
                    ship=null;
                }
                CodeSource source=repoClass.getProtectionDomain().getCodeSource();
                return new RepoAccess(shipClass,getList,loader,source,ship);
            }catch(Throwable failure){
                return null;
            }
        }
    };

    // ------------------------------------------------------------------ snapshot state

    final long epoch;
    final Object repo;
    final Class<?> repoClass, repoLoaderClass;
    final ClassLoader repoLoader;
    final CodeSource repoSource;
    final Object[] ships;
    final int[] owners;
    final float[] xs, ys;
    final int[] unplaced;
    final OwnerGrid[] grids;

    // Snapshot-owned only (never a worker ThreadLocal). Evicting a row cannot
    // invalidate any live list. Rows have no back-reference to the snapshot.
    private static final int CACHE_SLOTS=256, MAX_ROW=4096;
    private final java.util.concurrent.atomic.AtomicReferenceArray<Row> rows=
        new java.util.concurrent.atomic.AtomicReferenceArray<>(CACHE_SLOTS);
    private record Row(int x0,int x1,int y0,int y1,int owner,boolean all,Hits hits){
        boolean matches(int a,int b,int c,int d,int w,boolean own){
            return all==own&&owner==w&&x0==a&&x1==b&&y0==c&&y1==d;
        }
    }
    // A whole-side complement stores only that owner's occupied words if sparse.
    // O(n) total index space, even when every ship has its own non-stock owner.
    private static final class Hits {
        final Object[] ships;final long[] bits;final int[] wordIds;final boolean inverse;final int count,words;
        Hits(Object[] ships,long[] bits,int[] ids,boolean inverse,int count){
            this.ships=ships;this.bits=bits;wordIds=ids;this.inverse=inverse;this.count=count;words=(ships.length+63)>>>6;
        }
        long word(int w){
            long b=0;
            if(wordIds!=null){int j=Arrays.binarySearch(wordIds,w);if(j>=0)b=bits[j];}
            else if(bits.length!=0)b=bits[w];
            if(!inverse)return b;
            long mask=w==words-1&&((ships.length&63)!=0)?(1L<<(ships.length&63))-1:-1L;
            return ~b&mask;
        }
        Object get(int i){
            Objects.checkIndex(i,count);
            if(count==ships.length)return ships[i];
            for(int w=0;w<words;w++){long b=word(w);int n=Long.bitCount(b);
                if(i>=n){i-=n;continue;}while(i-->0)b&=b-1;
                return ships[(w<<6)+Long.numberOfTrailingZeros(b)];
            }throw new AssertionError();
        }
        ArrayList<Object> copy(){
            var out=new ArrayList<Object>(count);
            for(int w=0;w<words;w++)for(long b=word(w);b!=0;b&=b-1)out.add(ships[(w<<6)+Long.numberOfTrailingZeros(b)]);
            return out;
        }
        List<Object> view(){return count>MAX_ROW?copy():new CandidateList(this);}
    }
    private static final Hits EMPTY_HITS=new Hits(new Object[0],new long[0],null,false,0);
    private static final class CandidateList extends java.util.AbstractList<Object> implements java.util.RandomAccess {
        private Hits row;private ArrayList<Object> mutable;
        CandidateList(Hits row){this.row=row;}
        public int size(){return row!=null?row.count:mutable.size();}
        public Object get(int i){return row!=null?row.get(i):mutable.get(i);}
        private ArrayList<Object> writable(){if(row!=null){mutable=row.copy();row=null;}return mutable;}
        public Object set(int i,Object o){return writable().set(i,o);}
        public void add(int i,Object o){writable().add(i,o);modCount++;}
        public Object remove(int i){Object o=writable().remove(i);modCount++;return o;}
        public void clear(){if(row!=null){mutable=new ArrayList<>();row=null;}else mutable.clear();modCount++;}
        // Never recycle a caller's view. Nonstructural set() may convert it mid-iteration.
        @Override public java.util.Iterator<Object> iterator(){
            return new java.util.Iterator<>(){
                int pos,last=-1,expected=modCount,w=-1;long b;
                public boolean hasNext(){return pos<size();}
                public Object next(){
                    if(expected!=modCount)throw new java.util.ConcurrentModificationException();
                    if(!hasNext())throw new java.util.NoSuchElementException();
                    last=pos++;
                    if(row==null)return mutable.get(last);
                    while(b==0)b=row.word(++w);
                    int i=(w<<6)+Long.numberOfTrailingZeros(b);b&=b-1;return row.ships[i];
                }
                public void remove(){
                    if(expected!=modCount)throw new java.util.ConcurrentModificationException();
                    if(last<0)throw new IllegalStateException();
                    CandidateList.this.remove(last);pos=last;last=-1;expected=modCount;
                }
            };
        }
    }
    private static final class Box {
        int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,y0=Integer.MAX_VALUE,y1=Integer.MIN_VALUE;
        void union(Box b){x0=Math.min(x0,b.x0);x1=Math.max(x1,b.x1);y0=Math.min(y0,b.y0);y1=Math.max(y1,b.y1);}
        boolean covered(int a,int b,int c,int d){return a<=x0&&b>=x1&&c<=y0&&d>=y1;}
    }
    private static final class Side {
        final int owner;int count,words,last=-1;long[] mask;int[] ids;
        final Box own=new Box(),others=new Box(); Hits hits;
        Side(int o){owner=o;}
    }
    private final Box global=new Box();private final Side[] sideTable;private final Hits allShips;
    private static int slot(int owner,int mask){int h=owner*0x9e3779b9;return (h^(h>>>16))&mask;}
    private Side side(int owner){int m=sideTable.length-1,i=slot(owner,m);Side s;
        while((s=sideTable[i])!=null&&s.owner!=owner)i=(i+1)&m;return s;}
    private static int rowSlot(int x0,int x1,int y0,int y1,int w,boolean all){
        int h=x0*0x9e3779b1+x1*0x85ebca6b+y0*0xc2b2ae35+y1*0x27d4eb2f+w+(all?1:0);
        return (h^(h>>>16))&(CACHE_SLOTS-1);
    }

    /** Flat CSR grid for one owner: row-major [minCx..maxCx] x [minCy..maxCy]. */
    static final class OwnerGrid {
        final int owner;
        final int minCx, minCy, width, height;
        final int[] offsets;
        final int[] ordinals;
        OwnerGrid(int owner,int minCx,int minCy,int width,int height,int[] offsets,int[] ordinals){
            this.owner=owner;this.minCx=minCx;this.minCy=minCy;this.width=width;this.height=height;
            this.offsets=offsets;this.ordinals=ordinals;
        }
    }

    /** Mutable per-owner accumulator used only while building; never published. */
    private static final class OwnerBuild {
        final int owner;
        int minCx=Integer.MAX_VALUE, maxCx=Integer.MIN_VALUE;
        int minCy=Integer.MAX_VALUE, maxCy=Integer.MIN_VALUE;
        int count;
        OwnerBuild(int owner){this.owner=owner;}
        void accept(int cx,int cy){
            if(cx<minCx)minCx=cx;
            if(cx>maxCx)maxCx=cx;
            if(cy<minCy)minCy=cy;
            if(cy>maxCy)maxCy=cy;
            count++;
        }
    }

    private ThreatShipSnapshot(long epoch,Object repo,Class<?> repoClass,ClassLoader repoLoader,CodeSource repoSource,
            Object[] ships,int[] owners,float[] xs,float[] ys){
        this.epoch=epoch;
        this.repo=repo;
        this.repoClass=repoClass;
        this.repoLoader=repoLoader;
        this.repoSource=repoSource;
        this.repoLoaderClass=repoClass;
        this.ships=ships;
        this.owners=owners;
        this.xs=xs;
        this.ys=ys;

        int n=ships.length;
        int[] unplacedOrdinals=new int[n];
        int unplacedCount=0;
        int[] ownerSlot=new int[n];
        Arrays.fill(ownerSlot,-1);
        HashMap<Integer,Integer> slotByOwner=new HashMap<>();
        ArrayList<OwnerBuild> builds=new ArrayList<>();

        // Pass 1: classify unplaced ships, assign owner slots, accumulate owner bounding boxes.
        for(int i=0;i<n;i++){
            int owner=owners[i];
            float x=xs[i], y=ys[i];
            if(ships[i]==null || owner==Integer.MIN_VALUE || !Float.isFinite(x) || !Float.isFinite(y)
                    || Math.abs(x)>INDEX_LIMIT || Math.abs(y)>INDEX_LIMIT){
                unplacedOrdinals[unplacedCount++]=i;
                continue;
            }
            Integer slot=slotByOwner.get(owner);
            OwnerBuild build;
            if(slot==null){
                slot=builds.size();
                slotByOwner.put(owner,slot);
                build=new OwnerBuild(owner);
                builds.add(build);
            }else{
                build=builds.get(slot);
            }
            ownerSlot[i]=slot;
            build.accept(cell((double)x),cell((double)y));
        }

        // Group placed ordinals by owner with a counting sort; ordinal order is preserved inside a group.
        int ownerCount=builds.size();
        int[] groupStart=new int[ownerCount+1];
        for(int s=0;s<ownerCount;s++)groupStart[s+1]=groupStart[s]+builds.get(s).count;
        int[] grouped=new int[groupStart[ownerCount]];
        int[] groupCursor=Arrays.copyOf(groupStart,ownerCount);
        for(int i=0;i<n;i++){
            int slot=ownerSlot[i];
            if(slot>=0)grouped[groupCursor[slot]++]=i;
        }

        // Outlier guard: an owner whose bounding box exceeds MAX_OWNER_SIDE on either axis is
        // re-anchored at the median cell. Ships outside the 256x256 window around that median
        // become unplaced (always returned), so the allocated grid stays bounded.
        for(int s=0;s<ownerCount;s++){
            OwnerBuild build=builds.get(s);
            int width=build.maxCx-build.minCx+1, height=build.maxCy-build.minCy+1;
            if(width<=MAX_OWNER_SIDE && height<=MAX_OWNER_SIDE)continue;
            int from=groupStart[s], to=groupStart[s+1], k=to-from;
            int[] cxs=new int[k], cys=new int[k];
            for(int j=0;j<k;j++){
                int ordinal=grouped[from+j];
                cxs[j]=cell((double)xs[ordinal]);
                cys[j]=cell((double)ys[ordinal]);
            }
            int medianCx=median(cxs,k), medianCy=median(cys,k);
            int half=MAX_OWNER_SIDE/2;
            int coreMinCx=medianCx-half, coreMaxCx=coreMinCx+MAX_OWNER_SIDE-1;
            int coreMinCy=medianCy-half, coreMaxCy=coreMinCy+MAX_OWNER_SIDE-1;
            build.minCx=Integer.MAX_VALUE;build.maxCx=Integer.MIN_VALUE;
            build.minCy=Integer.MAX_VALUE;build.maxCy=Integer.MIN_VALUE;
            build.count=0;
            for(int j=0;j<k;j++){
                int ordinal=grouped[from+j];
                int cx=cxs[j], cy=cys[j];
                if(cx<coreMinCx || cx>coreMaxCx || cy<coreMinCy || cy>coreMaxCy){
                    unplacedOrdinals[unplacedCount++]=ordinal;
                    ownerSlot[ordinal]=-1;
                }else{
                    build.accept(cx,cy);
                }
            }
        }

        // Pass 2: prefix-sum cell counts into offsets, then place ordinals.
        ArrayList<OwnerGrid> outGrids=new ArrayList<>(ownerCount);
        for(int s=0;s<ownerCount;s++){
            OwnerBuild build=builds.get(s);
            if(build.count==0)continue;
            int width=build.maxCx-build.minCx+1, height=build.maxCy-build.minCy+1;
            int cells=width*height;
            int[] offsets=new int[cells+1];
            int from=groupStart[s], to=groupStart[s+1];
            for(int j=from;j<to;j++){
                int ordinal=grouped[j];
                if(ownerSlot[ordinal]<0)continue;
                int cx=cell((double)xs[ordinal]), cy=cell((double)ys[ordinal]);
                offsets[(cy-build.minCy)*width+(cx-build.minCx)+1]++;
            }
            for(int c=0;c<cells;c++)offsets[c+1]+=offsets[c];
            int[] ordinals=new int[offsets[cells]];
            int[] cursor=Arrays.copyOf(offsets,cells);
            for(int j=from;j<to;j++){
                int ordinal=grouped[j];
                if(ownerSlot[ordinal]<0)continue;
                int cx=cell((double)xs[ordinal]), cy=cell((double)ys[ordinal]);
                int index=(cy-build.minCy)*width+(cx-build.minCx);
                ordinals[cursor[index]++]=ordinal;
            }
            outGrids.add(new OwnerGrid(build.owner,build.minCx,build.minCy,width,height,offsets,ordinals));
        }

        this.unplaced=Arrays.copyOf(unplacedOrdinals,unplacedCount);
        this.grids=outGrids.toArray(new OwnerGrid[0]);
        var ownerMap=new HashMap<Integer,Side>();
        for(int i=0;i<n;i++){Side side=ownerMap.computeIfAbsent(owners[i],Side::new);side.count++;
            if(side.last!=(i>>>6)){side.last=i>>>6;side.words++;}}
        Side[] sides=ownerMap.values().toArray(new Side[0]);int cap=2;
        while(cap<2L*sides.length)cap=Math.multiplyExact(cap,2);
        sideTable=new Side[cap];int words=(n+63)>>>6;
        for(Side side:sides){
            int at=slot(side.owner,cap-1);while(sideTable[at]!=null)at=(at+1)&(cap-1);sideTable[at]=side;
            boolean sparse=side.words<words/2;
            side.mask=new long[sparse?side.words:words];if(sparse)side.ids=new int[side.words];
            side.last=-1;side.words=0;
            side.hits=side.count==n?EMPTY_HITS:new Hits(ships,side.mask,side.ids,true,n-side.count);
        }
        for(int i=0;i<n;i++){
            Side side=side(owners[i]);int w=i>>>6;
            if(side.ids!=null){if(side.last!=w){side.last=w;side.ids[side.words++]=w;}w=side.words-1;}
            side.mask[w]|=1L<<i;
        }
        for(OwnerGrid g:grids){Box box=side(g.owner).own;
            box.x0=g.minCx;box.x1=g.minCx+g.width-1;box.y0=g.minCy;box.y1=g.minCy+g.height-1;}
        for(Side side:sides){side.others.union(global);global.union(side.own);}
        Box suffix=new Box();for(int i=sides.length-1;i>=0;i--){sides[i].others.union(suffix);suffix.union(sides[i].own);}
        allShips=n==0?EMPTY_HITS:new Hits(ships,EMPTY_HITS.bits,null,true,n);
    }

    private static int median(int[] values,int length){
        int[] sorted=Arrays.copyOf(values,length);
        Arrays.sort(sorted);
        return sorted[(length-1)/2];
    }
    private static int cell(double coordinate){
        return (int)Math.floor(coordinate/(double)CELL);
    }

    // ------------------------------------------------------------------ lifecycle

    /** Enable the snapshot path only for the loader whose patch was committed. */
    public static void enable(ClassLoader loader){enable(loader,"*");}
    public static void enable(ClassLoader loader,String carrier){ENABLED_LOADERS.add(loader,carrier);}
    public static void disable(ClassLoader loader,String carrier){ENABLED_LOADERS.remove(loader,carrier);}
    public static boolean isEnabled(ClassLoader loader){return ENABLED_LOADERS.contains(loader);}
    public static void disableForTest(){ENABLED_LOADERS.clearForTest();}
    /** Test hook: restore the production-default state (disabled, no snapshot). */
    public static void resetForTest(){disableForTest();CURRENT=null;}

    public static void nextEpoch(){
        synchronized(EPOCH_LOCK){EPOCH++;}
    }
    public static long currentEpoch(){
        synchronized(EPOCH_LOCK){return EPOCH;}
    }
    public static boolean isActive(){return CURRENT!=null;}
    public static void unpublish(){CURRENT=null;}
    public static void publish(ClassLoader engineLoader){
        try{
            CURRENT=null;
            if(isEnabled(engineLoader))CURRENT=buildSnapshot(currentEpoch(),engineLoader);
        }catch(Throwable failure){
            CURRENT=null;
        }
    }

    private static ThreatShipSnapshot buildSnapshot(long epoch,ClassLoader engineLoader)throws Throwable{
        Class<?> engineClass=Class.forName(ENGINE,false,engineLoader);
        if(engineClass.getClassLoader()!=engineLoader)return null;
        EngineAccess engineAccess=ENGINE_ACCESS.get(engineClass);
        if(engineAccess==null)return null;
        Object engine=engineAccess.getInstance.invoke();
        if(engine==null)return null;
        Object repo=engineAccess.getObjects.invoke(engine);
        if(repo==null)return null;
        Class<?> repoClass=repo.getClass();
        if(!REPO.equals(repoClass.getName()))return null;
        RepoAccess access=REPO_ACCESS.get(repoClass);
        if(access==null || access.ship==null)return null;
        ShipAccess shipAccess=access.ship;
        Object raw=access.getList.invoke(repo,access.shipClass);
        if(!(raw instanceof List<?> list))return null;
        int n=list.size();
        Object[] ships=new Object[n];
        int[] owners=new int[n];
        float[] xs=new float[n], ys=new float[n];
        for(int i=0;i<n;i++){
            Object ship=list.get(i);
            ships[i]=ship;
            owners[i]=Integer.MIN_VALUE;
            if(ship==null || ship.getClass()!=access.shipClass)continue;
            try{
                Object location=shipAccess.getLocation.invoke(ship);
                if(location==null)continue;
                xs[i]=shipAccess.location.x(location);
                ys[i]=shipAccess.location.y(location);
                owners[i]=(int)shipAccess.getOwner.invoke(ship);
            }catch(Throwable failure){
                owners[i]=Integer.MIN_VALUE;
            }
        }
        return new ThreatShipSnapshot(epoch,repo,repoClass,access.loader,access.source,ships,owners,xs,ys);
    }

    private static boolean isStockRepo(ThreatShipSnapshot snapshot,Object repo){
        if(repo==null)return false;
        Class<?> type=repo.getClass();
        if(!REPO.equals(type.getName()))return false;
        if(snapshot.repoClass!=null){
            if(type!=snapshot.repoClass)return false;
            if(type.getClassLoader()!=snapshot.repoLoader)return false;
            return Objects.equals(type.getProtectionDomain().getCodeSource(),snapshot.repoSource);
        }
        return true;
    }

    /** A miss is null: the caller retains its original Ship.class and virtual getList invocation. */
    public static List<Object> tryQuery(Object repo,Object center,float radius,int ownOwner,boolean includeOwnOwner){
        try{
            ThreatShipSnapshot snapshot=CURRENT;
            if(!WaveContext.isWave1() || snapshot==null || repo==null || repo!=snapshot.repo
                    || !isEnabled(repo.getClass().getClassLoader()) || !isStockRepo(snapshot,repo)
                    || center==null || Float.isNaN(radius) || radius<0 || radius>MAX_RADIUS)return null;
            return candidates(snapshot,center,radius,ownOwner,includeOwnOwner,true);
        }catch(Throwable failure){return null;}
    }

    // ------------------------------------------------------------------ query path

    /** Per-thread stamp buffer: mark array plus the monotonic stamp that owns it. */
    private static final class Marks {
        int[] marks=new int[0];
        int stamp;
    }
    private static final ThreadLocal<Marks> MARKS=ThreadLocal.withInitial(Marks::new);

    /** Test hook: set the current thread's stamp counter (Integer.MAX_VALUE exercises wraparound). */
    public static void setStampForTest(int value){MARKS.get().stamp=value;}

    private static List<Object> candidates(ThreatShipSnapshot snapshot,Object center,float radius,int ownOwner,
            boolean includeOwnOwner,boolean live){
        if(snapshot==null || center==null || Float.isNaN(radius) || radius<0 || radius>MAX_RADIUS)return null;
        float x,y;
        try{
            CenterAccess centerAccess=CENTER_ACCESS.get(center.getClass());
            if(centerAccess==null)return null;
            Object location=centerAccess.getLocation.invoke(center);
            if(location==null)return null;
            LocAccess locationAccess=LOC_ACCESS.get(location.getClass());
            if(locationAccess==null)return null;
            x=locationAccess.x(location);
            y=locationAccess.y(location);
        }catch(Throwable failure){
            return null;
        }
        if(!Float.isFinite(x) || !Float.isFinite(y))return null;
        // One coarse cell of margin absorbs float boundary rounding; still a superset.
        int cx0=cell((double)x-(double)radius)-1, cx1=cell((double)x+(double)radius)+1;
        int cy0=cell((double)y-(double)radius)-1, cy1=cell((double)y+(double)radius)+1;
        long width=(long)cx1-cx0+1, height=(long)cy1-cy0+1;
        if(width<=0 || height<=0 || width*height>MAX_CELLS)return null;

        int ownerKey=includeOwnOwner?0:ownOwner;
        Side excluded=includeOwnOwner?null:snapshot.side(ownOwner);
        Box eligible=excluded==null?snapshot.global:excluded.others;
        if(eligible.covered(cx0,cx1,cy0,cy1))return (excluded==null?snapshot.allShips:excluded.hits).view();
        cx0=Math.max(cx0,eligible.x0);cx1=Math.min(cx1,eligible.x1);
        cy0=Math.max(cy0,eligible.y0);cy1=Math.min(cy1,eligible.y1);
        if(cx0>cx1||cy0>cy1){
            // All disjoint rectangles contain only eligible unplaced entries.
            if(snapshot.unplaced.length==0)return EMPTY_HITS.view();
            cx0=cy0=1;cx1=cy1=0;
        }
        int slot=0;
        if(live){
            slot=rowSlot(cx0,cx1,cy0,cy1,ownerKey,includeOwnOwner);
            Row row=snapshot.rows.get(slot);
            if(row!=null&&row.matches(cx0,cx1,cy0,cy1,ownerKey,includeOwnOwner))
                return row.hits.view();
        }

        int n=snapshot.ships.length;
        Marks marks=MARKS.get();
        int[] stamp=marks.marks;
        if(stamp.length<n){
            stamp=new int[n];
            marks.marks=stamp;
            marks.stamp=0;
        }
        int current=marks.stamp+1;
        if(current<=0){
            Arrays.fill(stamp,0);
            current=1;
        }
        marks.stamp=current;

        for(OwnerGrid grid:snapshot.grids){
            if(!includeOwnOwner && grid.owner==ownOwner)continue;
            int gx0=Math.max(cx0,grid.minCx), gx1=Math.min(cx1,grid.minCx+grid.width-1);
            int gy0=Math.max(cy0,grid.minCy), gy1=Math.min(cy1,grid.minCy+grid.height-1);
            if(gx0>gx1 || gy0>gy1)continue;
            long overlap=(long)(gx1-gx0+1)*(gy1-gy0+1);
            long gridCells=(long)grid.width*grid.height;
            if(grid.ordinals.length<=LINEAR_SCAN_SHIPS || overlap*2>=gridCells){
                // Small owner or query covering most of the grid: scan the owner's ships directly.
                for(int ordinal:grid.ordinals){
                    int sx=cell((double)snapshot.xs[ordinal]), sy=cell((double)snapshot.ys[ordinal]);
                    if(sx>=cx0 && sx<=cx1 && sy>=cy0 && sy<=cy1)stamp[ordinal]=current;
                }
            }else{
                for(int cy=gy0;cy<=gy1;cy++){
                    int row=(cy-grid.minCy)*grid.width;
                    for(int cx=gx0;cx<=gx1;cx++){
                        int index=row+(cx-grid.minCx);
                        int p=grid.offsets[index], end=grid.offsets[index+1];
                        for(;p<end;p++)stamp[grid.ordinals[p]]=current;
                    }
                }
            }
        }
        for(int ordinal:snapshot.unplaced){
            if(includeOwnOwner || snapshot.owners[ordinal]!=ownOwner)stamp[ordinal]=current;
        }
        // Both marking loops above already applied the owner filter.
        long[] bits=null;int count=0;
        for(int i=0;i<n;i++)if(stamp[i]==current){
            if(bits==null)bits=new long[(n+63)>>>6];
            bits[i>>>6]|=1L<<i;count++;
        }
        if(count==0)return EMPTY_HITS.view();
        Hits hits=new Hits(snapshot.ships,bits,null,false,count);
        if(live&&count<=MAX_ROW)snapshot.rows.set(slot,new Row(cx0,cx1,cy0,cy1,ownerKey,includeOwnOwner,hits));
        return hits.view();
    }

    /** Test hook: build a snapshot with repo=null and the current epoch. */
    public static ThreatShipSnapshot buildForTest(Object[] ships,int[] owners,float[] xs,float[] ys){
        if(ships==null || owners==null || xs==null || ys==null)throw new IllegalArgumentException("snapshot arrays");
        if(ships.length!=owners.length || ships.length!=xs.length || ships.length!=ys.length)
            throw new IllegalArgumentException("snapshot array lengths");
        return new ThreatShipSnapshot(currentEpoch(),null,null,null,null,ships.clone(),owners.clone(),xs.clone(),ys.clone());
    }
    /** Test hook: install a snapshot and enable its repository loader, if present. */
    public static void installForTest(ThreatShipSnapshot snapshot){
        if(snapshot!=null && snapshot.repo!=null)enable(snapshot.repo.getClass().getClassLoader());
        CURRENT=snapshot;
    }
    /** Test hook: clear the active snapshot. */
    public static void clearForTest(){CURRENT=null;}
    /**
     * Test hook: pure candidate query logic. Invalid inputs return an empty list;
     * center provides public getLocation() with getX()/getY(). The rectangle is
     * widened by one cell per axis as a rounding safety margin.
     */
    public static List<Object> querySnapshot(ThreatShipSnapshot snapshot,Object center,float radius,int ownOwner,
            boolean includeOwnOwner){
        try{
            List<Object> out=candidates(snapshot,center,radius,ownOwner,includeOwnOwner,false);
            return out==null?Collections.emptyList():out;
        }catch(Throwable failure){
            return Collections.emptyList();
        }
    }
}
