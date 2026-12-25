package io.combatturbo.agent;

import java.util.*;

/** Cell occupancy in insertion order. The owner reuses scratch; simultaneous
 * readers never share mutable query data. Mutation requires external exclusion. */
public final class FastGridState {
    static final boolean DIAG=Boolean.getBoolean("combatturbo.grid.diag");
    /** Default-ON dense per-grid entity IDs + column occupancy bitset for scanIdentity (-Dcombatturbo.grid.denseId=false to disable). */
    private static volatile boolean denseIdEnabled=Boolean.parseBoolean(System.getProperty("combatturbo.grid.denseId","true"));
    static void setDenseIdForTest(boolean on){denseIdEnabled=on;}
    static boolean isDenseIdEnabled(){return denseIdEnabled;}
    /** Diagnostics only: monotonically increasing counts at prepare entry for operator-defined windows. */
    public static long[] diagnosticCounters(){return DIAG?GridDiag.snapshot():null;}
    private boolean identityOnly=true;
    private final boolean useDense;
    private final int wordsPerCol;
    private static final ClassValue<Boolean> IDENTITY_TYPE=new ClassValue<>(){
        protected Boolean computeValue(Class<?> type){
            try{return type.getMethod("equals",Object.class).getDeclaringClass()==Object.class && type.getMethod("hashCode").getDeclaringClass()==Object.class;}
            catch(ReflectiveOperationException|SecurityException|LinkageError unavailable){return false;}
        }
    };
    private final int width, height;
    private int[] head, tail, colCount;
    private long[] colBits;
    private int[] next,gen,occId;
    private long[] occIdNext;
    private Object[] idKeys,idObjs;
    private int[] idVals,idRefCount,freeIdStack;
    private int idTableMask,idTableSize,freeIdTop,nextObjId=1;
    private Object lastAddObj;
    private int lastAddId;
    private long removes;
    private Object[] obj;
    private int occSize = 1, freeHead;
    private static volatile Thread phaseOwner;
    private static final ThreadLocal<Scratch> QUERY = ThreadLocal.withInitial(Scratch::new);
    // Recent high-water history, per producer and dimensions only. A wave of small
    // grids takes eight unrefreshed constructions before lowering a capacity tier.
    private static final class SizeHints {
        final long[] dims=new long[16];final int[] caps=new int[16],ages=new int[16],idCaps=new int[16],idAges=new int[16];int hand;
        int get(long key){for(int i=0;i<16;i++)if(caps[i]!=0&&dims[i]==key){
            int n=caps[i];if(++ages[i]>=8){caps[i]=Math.max(64,n/2);ages[i]=0;}return n;}return 64;}
        void note(long key,int required){
            int cap=Math.min(16384,Math.max(64,required));int i=0;while(i<16&&(caps[i]==0||dims[i]!=key))i++;
            if(i==16){i=hand++&15;dims[i]=key;caps[i]=cap;ages[i]=0;}
            else if(cap>=caps[i]){caps[i]=cap;ages[i]=0;}
        }
        int getIdCap(long key){for(int i=0;i<16;i++)if(caps[i]!=0&&dims[i]==key){
            int n=idCaps[i];if(n==0)return 32;if(++idAges[i]>=8){idCaps[i]=Math.max(32,n/2);idAges[i]=0;}return n;}return 32;}
        void noteIds(long key,int required){
            int cap=Math.min(16384,Math.max(32,required));int i=0;while(i<16&&(caps[i]==0||dims[i]!=key))i++;
            if(i==16){i=hand++&15;dims[i]=key;caps[i]=64;ages[i]=0;idCaps[i]=cap;idAges[i]=0;}
            else if(cap>=idCaps[i]){idCaps[i]=cap;idAges[i]=0;}
        }
    }
    private static final ThreadLocal<SizeHints> HINTS=ThreadLocal.withInitial(SizeHints::new);
    private long dims(){return ((long)width<<32)|(height&0xffffffffL);}

    /** Release/acquire publication covers grids constructed by any thread. */
    private static Object phaseToken;
    public static synchronized Object publishReadOnlyAiPhaseToken() {
        Thread prior=phaseOwner;
        if(prior!=null){
            if(prior.isAlive())throw new IllegalStateException("AI grid phase already active");
            phaseToken=null;phaseOwner=null;
        }
        phaseToken=new Object();phaseOwner=Thread.currentThread();return phaseToken;
    }
    public static synchronized void publishReadOnlyAiPhase(){publishReadOnlyAiPhaseToken();}
    public static synchronized void endReadOnlyAiPhase(Object token){
        if(token==null||token!=phaseToken||phaseOwner!=Thread.currentThread())throw new IllegalStateException("Not current AI grid phase");
        phaseToken=null;phaseOwner=null;
    }
    public static synchronized void endReadOnlyAiPhase() {
        if(phaseOwner!=null&&phaseOwner!=Thread.currentThread())throw new IllegalStateException("AI grid phase owned by another thread");
        phaseToken=null;phaseOwner=null;
    }
    public static boolean readOnlyAiPhase(){Thread owner=phaseOwner;return owner!=null&&owner.isAlive();}
    private void requireMutable() {
        if (readOnlyAiPhase()) throw new IllegalStateException("AI grid mutated during read-only phase");
    }

    public FastGridState(int width, int height) {
        if (width < 0 || height < 0) throw new NegativeArraySizeException();
        if ((long) width * height > Integer.MAX_VALUE) throw new OutOfMemoryError("cell count");
        this.width=width; this.height=height;
        this.useDense=denseIdEnabled;
        this.wordsPerCol=(height+63)>>>6;
    }
    /** Shared result for a valid rectangle with no occupied cells. */
    public static final Object[][] EMPTY_RECT = new Object[0][];
    public int width() { return width; }
    public int height() { return height; }

    /**
     * Copy per-cell occupants, preserving insertion order and duplicates.
     * Returns null outside the frozen AI phase or for malformed bounds.
     * The batch owner keeps the grid frozen until its workers finish.
     */
    public Object[][] copyRectCells(int lx0, int ly0, int nx, int ny) {
        if (!readOnlyAiPhase()) return null; // Acquire the owner's structural writes.
        if (lx0 < 0 || ly0 < 0 || nx < 0 || ny < 0 ||
                (long) lx0 + nx > width || (long) ly0 + ny > height) return null;
        if (nx == 0 || ny == 0 || head == null) return EMPTY_RECT;
        Object[][] cells = null;
        for (int x = 0; x < nx; x++) {
            int cx = lx0 + x;
            if (colCount[cx] == 0) continue;
            int base = cx * height + ly0;
            for (int y = 0; y < ny; y++) {
                int first = head[base + y];
                if (first == 0) continue;
                if (cells == null) cells = new Object[nx * ny][];
                int n = 0;
                for (int p = first; p != 0; p = next[p]) n++;
                Object[] copy = new Object[n];
                int i = 0;
                for (int p = first; p != 0; p = next[p]) copy[i++] = obj[p];
                cells[x * ny + y] = copy;
            }
        }
        return cells == null ? EMPTY_RECT : cells;
    }

    private void initCells(){
        SizeHints sh=HINTS.get();long dk=dims();int hint=sh.get(dk);
        int[] h=new int[width*height], t=new int[h.length], columns=new int[width], links=new int[hint];
        Object[] values=new Object[hint];
        if(useDense){
            long[] bits=new long[width*wordsPerCol];
            int[] ids=identityOnly?new int[hint]:null;
            long[] idNext=identityOnly?new long[hint]:null;
            if(identityOnly){
                int idCap=sh.getIdCap(dk),tblCap=idCap<<1;
                idKeys=new Object[tblCap];idVals=new int[tblCap];idTableMask=tblCap-1;idTableSize=0;
                idRefCount=new int[idCap];idObjs=new Object[idCap];
                freeIdStack=new int[16];freeIdTop=0;nextObjId=1;
                lastAddObj=null;lastAddId=0;
            }
            colBits=bits;occId=ids;occIdNext=idNext;
        }
        head=h; tail=t; colCount=columns; next=links; obj=values;
    }
    private void dropDenseIndex(){
        occId=null;occIdNext=null;idKeys=null;idVals=null;idRefCount=null;idObjs=null;freeIdStack=null;
        lastAddObj=null;lastAddId=0;idTableMask=0;idTableSize=0;freeIdTop=0;nextObjId=1;
    }
    private static int mixIdHash(Object o){int h=System.identityHashCode(o);return h^(h>>>16);}
    private void rehashIdTable(int newCap){
        Object[] oldK=idKeys,newK=new Object[newCap];
        int[] oldV=idVals,newV=new int[newCap];
        int m=newCap-1;
        for(int i=0;i<oldK.length;i++){
            Object k=oldK[i];
            if(k==null)continue;
            int s=mixIdHash(k)&m;
            while(newK[s]!=null)s=(s+1)&m;
            newK[s]=k;newV[s]=oldV[i];
        }
        idKeys=newK;idVals=newV;idTableMask=m;
    }
    private int acquireId(Object o){
        if(o==null){idRefCount[0]++;return 0;}
        if(o==lastAddObj){idRefCount[lastAddId]++;return lastAddId;}
        Object[] ks=idKeys;int[] vs=idVals;int m=idTableMask;
        int s=mixIdHash(o)&m;
        Object k;
        while((k=ks[s])!=null){
            if(k==o){int id=vs[s];idRefCount[id]++;lastAddObj=o;lastAddId=id;return id;}
            s=(s+1)&m;
        }
        int id=freeIdTop>0?freeIdStack[--freeIdTop]:nextObjId++;
        if(id>=32&&(id&(id-1))==0&&id<=8192)HINTS.get().noteIds(dims(),id<<1);
        if(id>=idRefCount.length){
            int newIdCap=grow(idRefCount.length);
            idRefCount=Arrays.copyOf(idRefCount,newIdCap);
            idObjs=Arrays.copyOf(idObjs,newIdCap);
        }
        idRefCount[id]=1;idObjs[id]=o;
        ks[s]=o;vs[s]=id;idTableSize++;
        if(idTableSize*2>=ks.length)rehashIdTable(grow(ks.length));
        lastAddObj=o;lastAddId=id;
        return id;
    }
    private void releaseId(Object o,int id){
        if(id==0){idRefCount[0]--;return;}
        if(--idRefCount[id]>0)return;
        idObjs[id]=null;
        if(lastAddObj==o){lastAddObj=null;lastAddId=0;}
        if(freeIdTop==freeIdStack.length)freeIdStack=Arrays.copyOf(freeIdStack,grow(freeIdStack.length));
        freeIdStack[freeIdTop++]=id;
        Object[] ks=idKeys;int[] vs=idVals;int m=idTableMask;
        int s=mixIdHash(o)&m;
        while(ks[s]!=o){if(ks[s]==null)return;s=(s+1)&m;}
        idTableSize--;
        int hole=s;
        for(int cur=(hole+1)&m;;cur=(cur+1)&m){
            Object k=ks[cur];
            if(k==null){ks[hole]=null;vs[hole]=0;return;}
            int nat=mixIdHash(k)&m;
            if(((cur-nat)&m)>=((cur-hole)&m)){
                ks[hole]=k;vs[hole]=vs[cur];hole=cur;
            }
        }
    }
    private boolean outside(int x,int y){return x<0 || y<0 || x>=width || y>=height;}
    private static int grow(int n){if(n>=Integer.MAX_VALUE/2)throw new OutOfMemoryError("grid capacity");return n*2;}
    public void addCell(int x,int y,Object o){
        requireMutable();
        if(outside(x,y))return;
        if(head==null)initCells();
        if(identityOnly&&o!=null&&!IDENTITY_TYPE.get(o.getClass())){ensureGenerations();identityOnly=false;dropDenseIndex();}
        int c=x*height+y, p=freeHead;
        if(p!=0) freeHead=next[p];
        else {
            if(occSize==next.length){
                int cap=grow(occSize);
                int[] links=Arrays.copyOf(next,cap), generations=gen==null?null:Arrays.copyOf(gen,cap);
                int[] ids=occId==null?null:Arrays.copyOf(occId,cap);
                long[] idNext=occIdNext==null?null:Arrays.copyOf(occIdNext,cap);
                Object[] values=Arrays.copyOf(obj,cap);
                next=links;gen=generations;occId=ids;occIdNext=idNext;obj=values; // publish neither half on allocation failure
            }
            p=occSize++;
            if(occSize>=65 && ((p&(p-1))==0) && occSize<=16385)HINTS.get().note(dims(),p*2);
        }
        obj[p]=o;next[p]=0;
        if(occId!=null){int oid=acquireId(o);occId[p]=oid;occIdNext[p]=((long)oid)<<32;}
        if(tail[c]==0){head[c]=p;if(colBits!=null)colBits[x*wordsPerCol+(y>>>6)]|=1L<<y;}
        else{int t=tail[c];next[t]=p;if(occIdNext!=null)occIdNext[t]=(((long)occId[t])<<32)|(p&0xffffffffL);}
        tail[c]=p;colCount[x]++;
    }
    private void ensureGenerations(){if(gen==null)gen=new int[next.length];}
    public void removeCell(int x,int y,Object o){
        requireMutable();
        if(head==null || outside(x,y))return;
        ensureGenerations();int c=x*height+y,prev=0,restarts=0;
        for(int p=head[c];p!=0;){
            if(obj[p]!=o){
                if(o==null){prev=p;p=next[p];continue;}
                long r0=removes;int g0=gen[p];
                boolean match=o.equals(obj[p]);
                if(removes!=r0||gen[p]!=g0){
                    if(!match){
                        // Never traverse next[p] after arbitrary user code retired that occurrence.
                        if(++restarts>64)return;
                        prev=0;p=head[c];continue;
                    }
                    if(gen[p]!=g0)return; // Removed, possibly already reused in a different cell.
                    prev=0;int live=head[c];
                    while(live!=0&&live!=p){prev=live;live=next[live];}
                    if(live==0)return;
                }else if(!match){prev=p;p=next[p];continue;}
            }
            int np=next[p];
            if(prev==0)head[c]=np;else{next[prev]=np;if(occIdNext!=null)occIdNext[prev]=(((long)occId[prev])<<32)|(np&0xffffffffL);}
            if(tail[c]==p)tail[c]=prev;
            if(head[c]==0 && colBits!=null)colBits[x*wordsPerCol+(y>>>6)]&=~(1L<<y);
            if(occId!=null){int rid=occId[p];occId[p]=0;occIdNext[p]=0L;releaseId(obj[p],rid);}
            gen[p]++;removes++;obj[p]=null;next[p]=freeHead;freeHead=p;colCount[x]--;return;
        }
    }
    private static final Iterator<Object> EMPTY_ITERATOR=new Iterator<>(){
        public boolean hasNext(){return false;}
        public Object next(){throw new NoSuchElementException();}
    };
    private static final class SingleIterator implements Iterator<Object>{
        private Object item; private boolean ready=true;
        SingleIterator(Object item){this.item=item;}
        public boolean hasNext(){return ready;}
        public Object next(){if(!ready)throw new NoSuchElementException();ready=false;Object o=item;item=null;return o;}
    }
    private static final class PairIterator implements Iterator<Object>{
        private Object v0,v1; private int pos;
        PairIterator(Object v0,Object v1){this.v0=v0;this.v1=v1;}
        public boolean hasNext(){return pos<2;}
        public Object next(){
            Object result; switch(pos){
                case 0 -> { result=v0; v0=null; }
                case 1 -> { result=v1; v1=null; }
                default -> throw new NoSuchElementException();
            } pos++; return result;
        }
    }
    private static final class TripleIterator implements Iterator<Object>{
        private Object v0,v1,v2; private int pos;
        TripleIterator(Object v0,Object v1,Object v2){this.v0=v0;this.v1=v1;this.v2=v2;}
        public boolean hasNext(){return pos<3;}
        public Object next(){
            Object result; switch(pos){
                case 0 -> { result=v0; v0=null; }
                case 1 -> { result=v1; v1=null; }
                case 2 -> { result=v2; v2=null; }
                default -> throw new NoSuchElementException();
            } pos++; return result;
        }
    }
    private static final class QuadIterator implements Iterator<Object>{
        private Object v0,v1,v2,v3; private int pos;
        QuadIterator(Object v0,Object v1,Object v2,Object v3){this.v0=v0;this.v1=v1;this.v2=v2;this.v3=v3;}
        public boolean hasNext(){return pos<4;}
        public Object next(){
            Object result; switch(pos){
                case 0 -> { result=v0; v0=null; }
                case 1 -> { result=v1; v1=null; }
                case 2 -> { result=v2; v2=null; }
                case 3 -> { result=v3; v3=null; }
                default -> throw new NoSuchElementException();
            } pos++; return result;
        }
    }
    private static final int CAP_LIMIT=32768, SLOTS=4;
    private static int bucket(int n){return (32-Integer.numberOfLeadingZeros(Math.max(8,n)-1))-3;}
    private static final class FreeArrays {
        final Object[][] entries=new Object[13*SLOTS][];
        Object[] take(int n){
            if(n>CAP_LIMIT)return null;
            int start=bucket(n)*SLOTS,limit=Math.min(start+2*SLOTS,entries.length);
            for(int i=start;i<limit;i++){
                Object[] a=entries[i];if(a!=null && a.length>=n && a.length<=2*n){entries[i]=null;return a;}
            }return null;
        }
        void offer(Object[] a){
            int k=bucket(a.length)*SLOTS,small=k;
            for(int i=k;i<k+SLOTS;i++){
                Object[] prev=entries[i];if(prev==null){entries[i]=a;return;}
                if(prev.length<entries[small].length)small=i;
            }
            if(a.length>entries[small].length)entries[small]=a;
        }
    }
    private static final ThreadLocal<FreeArrays> FREE=ThreadLocal.withInitial(FreeArrays::new);
    public static void releaseThreadCaches(){QUERY.remove();FREE.remove();HINTS.remove();}
    private static final class NullPage {static final Object[] ZEROS=new Object[4096];}
    private static void clearRefs(Object[] a,int n){
        if(n<16){Arrays.fill(a,0,n,null);return;}
        Object[] zeros=NullPage.ZEROS;
        for(int off=0;off<n;){int count=Math.min(n-off,zeros.length);System.arraycopy(zeros,0,a,off,count);off+=count;}
    }
    private static void giveBack(Object[] a,int dirty){
        clearRefs(a,dirty);
        if(a.length<=CAP_LIMIT)FREE.get().offer(a);
    }
    private static final class ArrayIterator implements Iterator<Object>{
        private Object[] values;private final int last;private int pos;
        ArrayIterator(Object[] a,int n){values=a;last=n-1;}
        public boolean hasNext(){return pos<=last;}
        public Object next(){int i=pos;if(i<last){pos=i+1;return values[i];}return finish(i);}
        private Object finish(int i){if(i!=last)throw new NoSuchElementException();Object[] a=values;Object x=a[i];pos=i+1;values=null;giveBack(a,i+1);return x;}
    }
    private static final class Scratch {
        // keys is the ordered reference table (kept for diagnostics). touched maps a
        // stamped hash slot to an ordinal, so no second sparse array retains entities.
        Object[] keys;
        private Object[] scratchOut;
        int[] stamp,hash,touched;
        int epoch,mask,used; boolean busy;
        private void table(int cap){
            int[] st=new int[cap],ts=new int[cap];int m=cap-1;
            for(int i=0;i<used;i++){int s=hash[i]&m;while(st[s]==epoch)s=(s+1)&m;st[s]=epoch;ts[s]=i;}
            mask=m;stamp=st;touched=ts;
        }
        private void beginSpill(){
            if(++epoch<=0){if(stamp!=null)Arrays.fill(stamp,0);if(keys!=null)Arrays.fill(keys,null);epoch=1;}
            if(stamp==null)table(16);
            beginOutput();
            if(hash==null)hash=new int[16];
        }
        private void beginOutput(){if(scratchOut==null)keys=scratchOut=new Object[16];}
        private void addHashed(Object o){
            int h=o==null?0:o.hashCode();h^=h>>>16;
            int[] st=stamp,ix=touched,hs=hash;int e=epoch,m=mask,s=h&m;Object[] out=scratchOut;
            while(st[s]==e){int j=ix[s];if(hs[j]==h&&equal(o,out[j]))return;s=(s+1)&m;}
            int u=used;
            if(u==out.length){keys=scratchOut=out=Arrays.copyOf(out,grow(u));if(DIAG)GridDiag.allocation(8,out.length);}
            if(u==hs.length)hash=hs=Arrays.copyOf(hs,grow(u));
            out[u]=o;hs[u]=h;ix[s]=u;st[s]=e;used=u+1;
            if(used==st.length/2)table(grow(st.length));
        }
        private static final int RETAIN_OUT_CAP=8192, RETAIN_ID_CAP=16384, SHRINK_STREAK=64;
        // Open addressing maps slots to ordinals. Only scratchOut holds entities; stale
        // ordinals are inaccessible without an epoch match, including for a null key.
        private int[] idStamp,idTouched,idHash;
        private int idEpoch,idMask,shrinkStreak;
        private int[] denseSeen;
        private int denseEpoch;
        private Object[] growOut(){
            keys=scratchOut=Arrays.copyOf(scratchOut,grow(used));
            if(DIAG)GridDiag.allocation(8,scratchOut.length);
            return scratchOut;
        }
        private int[] ensureDenseSeen(int need){
            int[] seen=denseSeen;
            if(seen==null || seen.length<need){
                int cap=64;
                while(cap<need)cap=grow(cap);
                seen=new int[cap];
                denseSeen=seen;denseEpoch=0;
            }
            return seen;
        }
        private static int idHash(Object key){int h=System.identityHashCode(key);return h^(h>>>16);}
        private void rebuildIdentityTable(int cap,int count){
            int[] st=new int[cap],tx=new int[cap],hs=idHash;
            int m=cap-1,e=idEpoch;
            for(int i=0;i<count;i++){int p=hs[i]&m;while(st[p]==e)p=(p+1)&m;st[p]=e;tx[p]=i;}
            if(DIAG)GridDiag.identityAllocation(idStamp==null?5:6,cap,0);
            idStamp=st;idTouched=tx;idMask=m;
        }
        private void promoteIdentityPrefix12(){
            if(++idEpoch<=0){if(idStamp!=null)Arrays.fill(idStamp,0);idEpoch=1;}
            if(idStamp==null)rebuildIdentityTable(32,0);
            if(idHash==null){idHash=new int[Math.max(16,scratchOut.length)];if(DIAG)GridDiag.hashAllocation(5,idHash.length);}
            int[] st=idStamp,tx=idTouched,hs=idHash;
            int m=idMask,e=idEpoch;Object[] out=scratchOut;
            for(int j=0;j<12;j++){
                int h=idHash(out[j]),p=h&m;while(st[p]==e)p=(p+1)&m;
                hs[j]=h;tx[p]=j;st[p]=e;
            } // used is already 12.
        }
        private void insertIdentity(Object o){
            int h=idHash(o),e=idEpoch,m=idMask,p=h&m;
            int[] st=idStamp,tx=idTouched,hs=idHash;Object[] out=scratchOut;
            while(st[p]==e){int i=tx[p];if(hs[i]==h&&out[i]==o)return;p=(p+1)&m;}
            int u=used;
            if(u==out.length){keys=scratchOut=out=Arrays.copyOf(out,grow(u));if(DIAG)GridDiag.allocation(8,out.length);}
            if(u==hs.length){idHash=hs=Arrays.copyOf(hs,out.length);if(DIAG)GridDiag.hashAllocation(6,hs.length);}
            out[u]=o;hs[u]=h;tx[p]=u;st[p]=e;used=u+1;
            if(used==st.length/2)rebuildIdentityTable(grow(st.length),used);
        }
        private void done(){
            int peak=used;
            if(DIAG){GridDiag.inc(4);GridDiag.used(1,peak);}
            if(peak!=0)clearRefs(scratchOut,peak);used=0;
            if((scratchOut==null||scratchOut.length<=RETAIN_OUT_CAP) &&
               (idStamp==null||idStamp.length<=RETAIN_ID_CAP) &&
               (denseSeen==null||denseSeen.length<=RETAIN_ID_CAP) &&
               (stamp==null||stamp.length<=RETAIN_ID_CAP)){shrinkStreak=0;return;}
            if(peak>RETAIN_OUT_CAP/2){shrinkStreak=0;return;}
            if(++shrinkStreak<SHRINK_STREAK)return;
            shrinkStreak=0;
            if(scratchOut!=null&&scratchOut.length>RETAIN_OUT_CAP){
                keys=scratchOut=new Object[RETAIN_OUT_CAP];if(DIAG)GridDiag.allocation(9,RETAIN_OUT_CAP);
            }
            if(idHash!=null&&idHash.length>RETAIN_OUT_CAP){
                idHash=new int[RETAIN_OUT_CAP];if(DIAG)GridDiag.hashAllocation(7,RETAIN_OUT_CAP);
            }
            if(idStamp!=null&&idStamp.length>RETAIN_ID_CAP){
                int[] st=new int[RETAIN_ID_CAP],tx=new int[RETAIN_ID_CAP];
                idStamp=st;idTouched=tx;idEpoch=0;idMask=RETAIN_ID_CAP-1;
                if(DIAG)GridDiag.identityAllocation(7,RETAIN_ID_CAP,0);
            }
            if(denseSeen!=null&&denseSeen.length>RETAIN_ID_CAP){
                denseSeen=new int[RETAIN_ID_CAP];denseEpoch=0;
            }
            if(hash!=null&&hash.length>RETAIN_OUT_CAP){hash=new int[RETAIN_OUT_CAP];if(DIAG)GridDiag.inc(10);}
            if(stamp!=null&&stamp.length>RETAIN_ID_CAP){
                int[] st=new int[RETAIN_ID_CAP],tx=new int[RETAIN_ID_CAP];
                stamp=st;touched=tx;epoch=0;mask=RETAIN_ID_CAP-1;if(DIAG)GridDiag.inc(11);
            }
        }
        private Iterator<Object> detach(){Object[] a=FREE.get().take(used);
            if(a==null)a=Arrays.copyOf(scratchOut,used);else System.arraycopy(scratchOut,0,a,0,used);
            return new ArrayIterator(a,used);
        }
    }
    private static Iterator<Object> fromLocal(LinkedHashSet<Object> set){
        int n=set.size();Object[] a=FREE.get().take(n);if(a==null)a=new Object[n];
        try{
            set.toArray(a);
            return new ArrayIterator(a,n);
        }catch(RuntimeException|Error ex){giveBack(a,n);throw ex;}
    }
    private static boolean equal(Object o,Object k){return o==k || (o!=null && o.equals(k));}
    public Iterator<Object> query(int sx,int ex,int sy,int ey){
        boolean published = readOnlyAiPhase(); // Acquire the owner's structural writes.
        if(DIAG)GridDiag.query(published);
        if(head==null)return EMPTY_ITERATOR;
        sx=Math.max(0,sx);ex=Math.min(width-1,ex);
        sy=Math.max(0,sy);ey=Math.min(height-1,ey);
        if(sx>ex || sy>ey)return EMPTY_ITERATOR;
        if(sx==ex && sy==ey){
            int p=head[sx*height+sy];if(p==0){if(DIAG)GridDiag.inc(2);return EMPTY_ITERATOR;}
            if(next[p]==0){if(DIAG)GridDiag.inc(2);return new SingleIterator(obj[p]);}
        }
        if(!DIAG && identityOnly && useDense)return scanIdentityDenseFast(sx,ex,sy,ey);
        Scratch scratch=QUERY.get();
        if(DIAG&&scratch.busy)GridDiag.inc(3);
        if(identityOnly){
            if(DIAG)GridDiag.inc(1);
            // An outer user callback may invoke a different identity grid on this thread.
            if(scratch.busy)scratch=new Scratch();
            scratch.busy=true;try{return useDense?scanIdentityDense(sx,ex,sy,ey,scratch):scanIdentity(sx,ex,sy,ey,scratch);}finally{try{scratch.done();}finally{scratch.busy=false;}}
        }
        if(scratch.busy)return published?scan(sx,ex,sy,ey,null,true):scanMutable(sx,ex,sy,ey,null);
        scratch.busy=true;
        try{return published?scan(sx,ex,sy,ey,scratch,true):scanMutable(sx,ex,sy,ey,scratch);}finally{scratch.busy=false;}
    }

    private Iterator<Object> scanIdentityDenseFast(int sx,int ex,int sy,int ey){
        int[] heads=head,cols=colCount;
        long[] idNext=occIdNext,bits=colBits;
        Object[] denseObjs=idObjs,out=null;
        int wpc=wordsPerCol,h=height,need=nextObjId;
        int w0=sy>>>6,w1=ey>>>6;
        long firstMask=-1L<<sy,lastMask=-1L>>>(63-(ey&63));
        int id0=-1,id1=-1,id2=-1,id3=-1,n=0,u=0,ep=0;
        int[] seen=null;
        Scratch s=null;
        try{
            if(w0==w1){
                long mask=firstMask&lastMask;
                int yBase=w0<<6;
                for(int x=sx;x<=ex;x++){
                    if(cols[x]==0)continue;
                    long word=bits[x*wpc+w0]&mask;
                    if(word==0L)continue;
                    int colBase=x*h;
                    do{
                        int bit=Long.numberOfTrailingZeros(word);
                        word&=word-1L;
                        int prevId=-1;
                        for(int p=heads[colBase+yBase+bit];p!=0;){
                            long packed=idNext[p];
                            int id=(int)(packed>>>32);
                            p=(int)packed;
                            if(id==prevId)continue;
                            prevId=id;
                            if(n<4){
                                if(n>0&&(id==id0||(n>1&&(id==id1||(n>2&&id==id2)))))continue;
                                switch(n++){case 0->id0=id;case 1->id1=id;case 2->id2=id;case 3->id3=id;}
                            }else if(n==4){
                                if(id==id0||id==id1||id==id2||id==id3)continue;
                                s=QUERY.get();if(s.busy)s=new Scratch();s.busy=true;
                                seen=s.denseSeen;
                                if(seen==null||seen.length<need)seen=s.ensureDenseSeen(need);
                                ep=++s.denseEpoch;
                                if(ep<=0){Arrays.fill(seen,0);ep=s.denseEpoch=1;}
                                seen[id0]=ep;seen[id1]=ep;seen[id2]=ep;seen[id3]=ep;seen[id]=ep;
                                s.beginOutput();out=s.scratchOut;
                                out[0]=denseObjs[id0];out[1]=denseObjs[id1];out[2]=denseObjs[id2];out[3]=denseObjs[id3];out[4]=denseObjs[id];
                                u=5;n=5;
                            }else{
                                if(seen[id]==ep)continue;
                                seen[id]=ep;
                                if(u==out.length){s.used=u;out=s.growOut();}
                                out[u++]=denseObjs[id];
                            }
                        }
                    }while(word!=0L);
                }
            }else{
                for(int x=sx;x<=ex;x++){
                    if(cols[x]==0)continue;
                    int colBase=x*h,bitBase=x*wpc;
                    for(int w=w0;w<=w1;w++){
                        long word=bits[bitBase+w];
                        if(w==w0)word&=firstMask;
                        if(w==w1)word&=lastMask;
                        while(word!=0L){
                            int bit=Long.numberOfTrailingZeros(word);
                            word&=word-1L;
                            int y=(w<<6)+bit,prevId=-1;
                            for(int p=heads[colBase+y];p!=0;){
                                long packed=idNext[p];
                                int id=(int)(packed>>>32);
                                p=(int)packed;
                                if(id==prevId)continue;
                                prevId=id;
                                if(n<4){
                                    if(n>0&&(id==id0||(n>1&&(id==id1||(n>2&&id==id2)))))continue;
                                    switch(n++){case 0->id0=id;case 1->id1=id;case 2->id2=id;case 3->id3=id;}
                                }else if(n==4){
                                    if(id==id0||id==id1||id==id2||id==id3)continue;
                                    s=QUERY.get();if(s.busy)s=new Scratch();s.busy=true;
                                    seen=s.denseSeen;
                                    if(seen==null||seen.length<need)seen=s.ensureDenseSeen(need);
                                    ep=++s.denseEpoch;
                                    if(ep<=0){Arrays.fill(seen,0);ep=s.denseEpoch=1;}
                                    seen[id0]=ep;seen[id1]=ep;seen[id2]=ep;seen[id3]=ep;seen[id]=ep;
                                    s.beginOutput();out=s.scratchOut;
                                    out[0]=denseObjs[id0];out[1]=denseObjs[id1];out[2]=denseObjs[id2];out[3]=denseObjs[id3];out[4]=denseObjs[id];
                                    u=5;n=5;
                                }else{
                                    if(seen[id]==ep)continue;
                                    seen[id]=ep;
                                    if(u==out.length){s.used=u;out=s.growOut();}
                                    out[u++]=denseObjs[id];
                                }
                            }
                        }
                    }
                }
            }
            return switch(n){
                case 0->EMPTY_ITERATOR;
                case 1->new SingleIterator(denseObjs[id0]);
                case 2->new PairIterator(denseObjs[id0],denseObjs[id1]);
                case 3->new TripleIterator(denseObjs[id0],denseObjs[id1],denseObjs[id2]);
                case 4->new QuadIterator(denseObjs[id0],denseObjs[id1],denseObjs[id2],denseObjs[id3]);
                default->{s.used=u;yield s.detach();}
            };
        }finally{
            if(s!=null){s.used=u;try{s.done();}finally{s.busy=false;}}
        }
    }

    private Iterator<Object> scanIdentityDense(int sx,int ex,int sy,int ey,Scratch s){
        int[] heads=head,cols=colCount;
        long[] idNext=occIdNext,bits=colBits;
        Object[] denseObjs=idObjs,out=null;
        int[] seen=s.denseSeen;
        int need=nextObjId;
        if(seen==null||seen.length<need)seen=s.ensureDenseSeen(need);
        int ep=++s.denseEpoch;
        if(ep<=0){Arrays.fill(seen,0);ep=s.denseEpoch=1;}
        int wpc=wordsPerCol,h=height;
        int w0=sy>>>6,w1=ey>>>6;
        long firstMask=-1L<<sy;
        long lastMask=-1L>>>(63-(ey&63));
        Object a=null,b=null,c=null,d=null;int n=0,u=0;
        for(int x=sx;x<=ex;x++){
            if(cols[x]==0)continue;
            int colBase=x*h,bitBase=x*wpc;
            for(int w=w0;w<=w1;w++){
                long word=bits[bitBase+w];
                if(w==w0)word&=firstMask;
                if(w==w1)word&=lastMask;
                while(word!=0L){
                    int bit=Long.numberOfTrailingZeros(word);
                    word&=word-1L;
                    int y=(w<<6)+bit;
                    int prevId=-1;
                    for(int p=heads[colBase+y];p!=0;){
                        long packed=idNext[p];
                        int id=(int)(packed>>>32);
                        p=(int)packed;
                        if(id==prevId||seen[id]==ep)continue;
                        prevId=id;
                        seen[id]=ep;
                        Object o=denseObjs[id];
                        if(n<4){
                            switch(n++){case 0->a=o;case 1->b=o;case 2->c=o;case 3->d=o;}
                        }else{
                            if(n==4){
                                s.beginOutput();out=s.scratchOut;
                                out[0]=a;out[1]=b;out[2]=c;out[3]=d;
                                u=4;n=5;
                            }
                            if(u==out.length){s.used=u;out=s.growOut();}
                            out[u++]=o;
                        }
                    }
                }
            }
        }
        if(n>4)s.used=u;
        if(DIAG)GridDiag.used(0,n<=4?n:u);
        return switch(n){case 0->EMPTY_ITERATOR;case 1->new SingleIterator(a);
            case 2->new PairIterator(a,b);case 3->new TripleIterator(a,b,c);case 4->new QuadIterator(a,b,c,d);default->s.detach();};
    }

    // No object hash/equality calls: a mutable grid with this monotonically
    // true predicate has no callback across which a captured array could move.
    private Iterator<Object> scanIdentity(int sx,int ex,int sy,int ey,Scratch s){
        int[] heads=head,links=next,cols=colCount;Object[] values=obj;
        Object a=null,b=null,c=null,d=null,prev1=null,prev2=null;int n=0;
        for(int x=sx;x<=ex;x++){
            if(cols[x]==0)continue;
            for(int y=sy;y<=ey;y++)for(int p=heads[x*height+y];p!=0;p=links[p]){
                Object o=values[p];if((o==prev1&&n>0)||(o==prev2&&n>1))continue;prev2=prev1;prev1=o;
                if(n<5){
                    if(n>0&&o==a||n>1&&o==b||n>2&&o==c||n>3&&o==d)continue;
                    switch(n++){case 0:a=o;continue;case 1:b=o;continue;case 2:c=o;continue;case 3:d=o;continue;}
                    s.beginOutput();Object[] out=s.scratchOut;out[0]=a;out[1]=b;out[2]=c;out[3]=d;out[4]=o;s.used=5;continue;
                }
                if(n<=12){
                    boolean dup=false;for(int j=0;j<s.used;j++)if(s.scratchOut[j]==o){dup=true;break;}
                    if(dup)continue;
                    if(n<12){s.scratchOut[s.used++]=o;n++;continue;}
                    // Linear prefix never calls user code. Promote in original order.
                    s.promoteIdentityPrefix12();n=13;
                }
                s.insertIdentity(o);
            }
        }
        if(DIAG)GridDiag.used(0,n<=4?n:s.used);
        return switch(n){case 0->EMPTY_ITERATOR;case 1->new SingleIterator(a);
            case 2->new PairIterator(a,b);case 3->new TripleIterator(a,b,c);case 4->new QuadIterator(a,b,c,d);default->s.detach();};
    }

    // Separate owner path: published scans never touch generation/removal bookkeeping.
    private Iterator<Object> scanMutable(int sx,int ex,int sy,int ey,Scratch scratch){
        ensureGenerations();boolean owned=scratch!=null;
        Object a=null,b=null,c=null,d=null;
        int n=0;
        LinkedHashSet<Object> local=null;
        try{
            for(int x=sx;x<=ex;x++){
                if(colCount[x]==0)continue;
                for(int y=sy;y<=ey;y++){
                    int cell=x*height+y,prev=0,prevGen=0,p=head[cell];
                    while(p!=0){
                        int curGen=gen[p], nextP=next[p], nextGen=gen[nextP];
                        long r0=removes;
                        Object o=obj[p];
                        if(n<5){
                            boolean duplicate=n>0&&equal(o,a)
                                ||n>1&&gen[p]==curGen&&equal(o,b)
                                ||n>2&&gen[p]==curGen&&equal(o,c)
                                ||n>3&&gen[p]==curGen&&equal(o,d);
                            if(!duplicate&&gen[p]==curGen)switch(n++){
                                case 0 -> a=o;
                                case 1 -> b=o;
                                case 2 -> c=o;
                                case 3 -> d=o;
                                case 4 -> {
                                    if(owned){
                                        scratch.beginSpill();
                                        scratch.addHashed(a);scratch.addHashed(b);scratch.addHashed(c);scratch.addHashed(d);
                                    }else{
                                        local=new LinkedHashSet<>();
                                        local.add(a);local.add(b);local.add(c);local.add(d);
                                    }
                                }
                            }
                            if(n==5&&gen[p]==curGen)addMutable(scratch,local,o,p,curGen);
                        }else addMutable(scratch,local,o,p,curGen);
                        if(removes==r0||gen[p]==curGen){prev=p;prevGen=curGen;p=next[p];}
                        else if(prev==0)p=head[cell];
                        else if(gen[prev]==prevGen)p=next[prev];
                        else if(nextP!=0&&gen[nextP]==nextGen)p=nextP;
                        else p=0;
                    }
                }
            }
            return switch(n){
                case 0 -> EMPTY_ITERATOR;
                case 1 -> new SingleIterator(a);
                case 2 -> new PairIterator(a,b);
                case 3 -> new TripleIterator(a,b,c);
                case 4 -> new QuadIterator(a,b,c,d);
                default -> owned?scratch.detach():fromLocal(local);
            };
        }finally{
            if(n==5&&owned)scratch.done();
        }
    }
    private void addMutable(Scratch s,LinkedHashSet<Object> local,Object o,int p,int generation){
        if(s==null){
            boolean added=local.add(o);
            if(added&&gen[p]!=generation){
                // Remove the just-appended entry by linked node, not key lookup.
                var it=local.iterator();while(it.hasNext())if(it.next()==o){it.remove();break;}
            }
            return;
        }
        int before=s.used;
        s.addHashed(o);
        if(s.used!=before&&gen[p]!=generation){
            // Discard the appended reference AND its hash slot, even after table growth.
            s.scratchOut[before]=null;s.used=before;
            Arrays.fill(s.stamp,0);
            for(int i=0;i<before;i++){int slot=s.hash[i]&s.mask;
                while(s.stamp[slot]==s.epoch)slot=(slot+1)&s.mask;
                s.stamp[slot]=s.epoch;s.touched[slot]=i;
            }
        }
    }

    // Recursive queries spill to a local set, not the active scratch.
    private Iterator<Object> scan(int sx,int ex,int sy,int ey,Scratch scratch,boolean frozen){
        boolean owned=scratch!=null;
        Object a=null,b=null,c=null,d=null;
        int n=0;
        LinkedHashSet<Object> local=null;
        // Only frozen rows can be hoisted over callbacks. Owner mutations in
        // hashCode/equals may replace the links and values arrays.
        final int[] heads=head,links=next,columns=colCount;
        final Object[] values=obj;
        try{
            for(int x=sx;x<=ex;x++){
                if((frozen?columns:colCount)[x]==0)continue;
                int base=x*height;
                for(int y=sy;y<=ey;y++)for(int p=(frozen?heads:head)[base+y];p!=0;p=(frozen?links:next)[p]){
                    Object o=(frozen?values:obj)[p];
                    if(n==5){if(owned)scratch.addHashed(o);else local.add(o);continue;}
                    if(n>0 && equal(o,a) || n>1 && equal(o,b) ||
                       n>2 && equal(o,c) || n>3 && equal(o,d))continue;
                    switch(n++){
                        case 0 -> a=o;
                        case 1 -> b=o;
                        case 2 -> c=o;
                        case 3 -> d=o;
                        case 4 -> {
                            if(owned){scratch.beginSpill();scratch.addHashed(a);scratch.addHashed(b);scratch.addHashed(c);scratch.addHashed(d);scratch.addHashed(o);}
                            else{local=new LinkedHashSet<>();local.add(a);local.add(b);local.add(c);local.add(d);local.add(o);}
                        }
                    }
                }
            }
            return switch(n){
                case 0 -> EMPTY_ITERATOR;
                case 1 -> new SingleIterator(a);
                case 2 -> new PairIterator(a,b);
                case 3 -> new TripleIterator(a,b,c);
                case 4 -> new QuadIterator(a,b,c,d);
                default -> owned?scratch.detach():fromLocal(local);
            };
        }finally{
            if(n==5&&owned)scratch.done();
        }
    }
}
