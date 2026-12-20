package io.combatturbo.agent;

import java.util.*;

/** Cell occupancy in insertion order. The owner reuses scratch; simultaneous
 * readers never share mutable query data. Mutation requires external exclusion. */
public final class FastGridState {
    private final Thread owner = Thread.currentThread();
    private final int width, height;
    private int[] head, tail, colCount;
    private int[] next;
    private Object[] obj;
    private int occSize = 1, freeHead;
    private static volatile Thread phaseOwner;
    private static final ThreadLocal<Scratch> QUERY = ThreadLocal.withInitial(Scratch::new);
    private final Scratch ownerScratch = new Scratch();

    /** Release/acquire publication covers grids constructed by any thread. */
    public static synchronized void publishReadOnlyAiPhase() {
        if(phaseOwner!=null)throw new IllegalStateException("AI grid phase already active");
        phaseOwner=Thread.currentThread();
    }
    public static synchronized void endReadOnlyAiPhase() {
        if(phaseOwner!=null&&phaseOwner!=Thread.currentThread())throw new IllegalStateException("AI grid phase owned by another thread");
        phaseOwner=null;
    }
    public static boolean readOnlyAiPhase(){return phaseOwner!=null;}
    private void requireMutable() {
        if (readOnlyAiPhase()) throw new IllegalStateException("AI grid mutated during read-only phase");
    }

    public FastGridState(int width, int height) {
        if (width < 0 || height < 0) throw new NegativeArraySizeException();
        if ((long) width * height > Integer.MAX_VALUE) throw new OutOfMemoryError("cell count");
        this.width=width; this.height=height;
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
        int[] h=new int[width*height], t=new int[h.length], columns=new int[width], links=new int[64];
        Object[] values=new Object[64];
        head=h; tail=t; colCount=columns; next=links; obj=values;
    }
    private boolean outside(int x,int y){return x<0 || y<0 || x>=width || y>=height;}
    private static int grow(int n){if(n>=Integer.MAX_VALUE/2)throw new OutOfMemoryError("grid capacity");return n*2;}
    public void addCell(int x,int y,Object o){
        requireMutable();
        if(outside(x,y))return;
        if(head==null)initCells();
        int c=x*height+y, p=freeHead;
        if(p!=0) freeHead=next[p];
        else {
            if(occSize==next.length){int cap=grow(occSize); next=Arrays.copyOf(next,cap); obj=Arrays.copyOf(obj,cap);}
            p=occSize++;
        }
        obj[p]=o;next[p]=0;
        if(tail[c]==0)head[c]=p;else next[tail[c]]=p;
        tail[c]=p;colCount[x]++;
    }
    public void removeCell(int x,int y,Object o){
        requireMutable();
        if(head==null || outside(x,y))return;
        int c=x*height+y,prev=0;
        for(int p=head[c];p!=0;prev=p,p=next[p]){
            if(obj[p]!=o && (o==null || !o.equals(obj[p]))) continue;
            if(prev==0)head[c]=next[p];else next[prev]=next[p];
            if(tail[c]==p)tail[c]=prev;
            obj[p]=null;next[p]=freeHead;freeHead=p;colCount[x]--;return;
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
    private static final class ArrayIterator implements Iterator<Object>{
        private final Object[] values; private int pos;
        ArrayIterator(Object[] values){this.values=values;}
        public boolean hasNext(){return pos<values.length;}
        public Object next(){if(!hasNext())throw new NoSuchElementException();return values[pos++];}
    }
    private static final class Scratch {
        Object[] keys, scratchOut;
        int[] stamp, hash, touched;
        int epoch, mask, used;
        boolean busy;

        private void table(int n){keys=new Object[n];stamp=new int[n];hash=new int[n];mask=n-1;}
        private void insert(Object o,int h){
            int s=h&mask;
            while(stamp[s]==epoch){
                Object k=keys[s];
                if(hash[s]==h && (k==o || (o!=null && o.equals(k))))return;
                s=(s+1)&mask;
            }
            stamp[s]=epoch;hash[s]=h;keys[s]=o;touched[used]=s;scratchOut[used++]=o;
            if(used==keys.length/2){
                int[] oldHash=hash;
                table(grow(keys.length));
                for(int i=0;i<used;i++){
                    int v=oldHash[touched[i]], k2=v&mask;
                    while(stamp[k2]==epoch)k2=(k2+1)&mask;
                    hash[k2]=v;stamp[k2]=epoch;keys[k2]=scratchOut[i];touched[i]=k2;
                }
                scratchOut=Arrays.copyOf(scratchOut,keys.length/2);touched=Arrays.copyOf(touched,keys.length/2);
            }
        }
        private void beginSpill(){
            if(keys==null){table(16);scratchOut=new Object[8];touched=new int[8];}
            if(++epoch<=0){Arrays.fill(stamp,0);epoch=1;}
        }
        private void addHashed(Object o){int h=o==null?0:o.hashCode();insert(o,h^(h>>>16));}
    }
    private static boolean equal(Object o,Object k){return o==k || (o!=null && o.equals(k));}
    public Iterator<Object> query(int sx,int ex,int sy,int ey){
        boolean published = readOnlyAiPhase(); // Acquire the owner's structural writes.
        if(head==null)return EMPTY_ITERATOR;
        sx=Math.max(0,sx);ex=Math.min(width-1,ex);
        sy=Math.max(0,sy);ey=Math.min(height-1,ey);
        if(sx>ex || sy>ey)return EMPTY_ITERATOR;
        if(sx==ex && sy==ey){
            int p=head[sx*height+sy];if(p==0)return EMPTY_ITERATOR;
            if(next[p]==0)return new SingleIterator(obj[p]);
        }
        Scratch scratch = !published && Thread.currentThread()==owner ? ownerScratch : QUERY.get();
        if(scratch.busy) return scan(sx,ex,sy,ey,null);
        scratch.busy=true;
        try{return scan(sx,ex,sy,ey,scratch);}finally{scratch.busy=false;}
    }

    // Recursive queries spill to a local set, not the active scratch.
    private Iterator<Object> scan(int sx,int ex,int sy,int ey,Scratch scratch){
        boolean owned=scratch!=null;
        Object a=null,b=null,c=null,d=null;
        int n=0;
        LinkedHashSet<Object> local=null;
        try{
            for(int x=sx;x<=ex;x++){
                if(colCount[x]==0)continue;
                int base=x*height;
                for(int y=sy;y<=ey;y++)for(int p=head[base+y];p!=0;p=next[p]){
                    Object o=obj[p];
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
                default -> new ArrayIterator(owned?Arrays.copyOf(scratch.scratchOut,scratch.used):local.toArray());
            };
        }finally{
            if(n==5 && owned){
                for(int i=0;i<scratch.used;i++){scratch.keys[scratch.touched[i]]=null;scratch.scratchOut[i]=null;}
                scratch.used=0;
            }
        }
    }
}
