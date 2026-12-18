package io.combatturbo.agent;

import java.util.*;

/** Cell occupancy in insertion order. The owner reuses scratch; simultaneous
 * readers never share mutable query data. Mutation requires external exclusion. */
final class GridBaseline040 {
    private final Thread owner = Thread.currentThread();
    private final int width, height;
    private final int[] head, tail;
    private int[] next = new int[16];
    private Object[] obj = new Object[16];
    private int occSize, freeHead = -1;
    private Object[] keys, scratchOut;
    private int[] stamp, hash, touched;
    private int epoch, mask, used;
    private boolean busy;

    public GridBaseline040(int width, int height) {
        if (width < 0 || height < 0) throw new NegativeArraySizeException();
        if ((long) width * height > Integer.MAX_VALUE) throw new OutOfMemoryError("cell count");
        this.width=width; this.height=height;
        head=new int[width*height]; tail=new int[head.length];
        Arrays.fill(head,-1); Arrays.fill(tail,-1);
    }
    private boolean outside(int x,int y){return x<0 || y<0 || x>=width || y>=height;}
    private static int grow(int n){if(n>=Integer.MAX_VALUE/2)throw new OutOfMemoryError("grid capacity");return n*2;}
    public void addCell(int x,int y,Object o){
        if(outside(x,y))return;
        int c=x*height+y, p=freeHead;
        if(p!=-1) freeHead=next[p];
        else {
            if(occSize==next.length){int cap=grow(occSize); next=Arrays.copyOf(next,cap); obj=Arrays.copyOf(obj,cap);}
            p=occSize++;
        }
        obj[p]=o;next[p]=-1;
        if(tail[c]==-1)head[c]=p;else next[tail[c]]=p;
        tail[c]=p;
    }
    public void removeCell(int x,int y,Object o){
        if(outside(x,y))return;
        int c=x*height+y,prev=-1;
        for(int p=head[c];p!=-1;prev=p,p=next[p]){
            if(obj[p]!=o && (o==null || !o.equals(obj[p]))) continue;
            if(prev==-1)head[c]=next[p];else next[prev]=next[p];
            if(tail[c]==p)tail[c]=prev;
            obj[p]=null;next[p]=freeHead;freeHead=p;return;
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
    private static final class ArrayIterator implements Iterator<Object>{
        private final Object[] values; private int pos;
        ArrayIterator(Object[] values){this.values=values;}
        public boolean hasNext(){return pos<values.length;}
        public Object next(){if(!hasNext())throw new NoSuchElementException();return values[pos++];}
    }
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
    private Iterator<Object> localQuery(int sx,int ex,int sy,int ey){
        var seen=new LinkedHashSet<Object>();
        for(int x=sx;x<=ex;x++)for(int y=sy;y<=ey;y++)
            for(int p=head[x*height+y];p!=-1;p=next[p])seen.add(obj[p]);
        if(seen.isEmpty())return EMPTY_ITERATOR;
        if(seen.size()==1)return new SingleIterator(seen.iterator().next());
        return new ArrayIterator(seen.toArray());
    }
    public Iterator<Object> query(int sx,int ex,int sy,int ey){
        sx=Math.max(0,sx);ex=Math.min(width-1,ex);
        sy=Math.max(0,sy);ey=Math.min(height-1,ey);
        if(sx>ex || sy>ey)return EMPTY_ITERATOR;
        if(Thread.currentThread()!=owner || busy)return localQuery(sx,ex,sy,ey);
        if(sx==ex && sy==ey){
            int p=head[sx*height+sy];if(p==-1)return EMPTY_ITERATOR;
            if(next[p]==-1)return new SingleIterator(obj[p]);
        }
        busy=true;
        try{
            if(++epoch<=0){if(stamp!=null)Arrays.fill(stamp,0);epoch=1;}
            for(int x=sx;x<=ex;x++)for(int y=sy;y<=ey;y++){
                for(int p=head[x*height+y];p!=-1;p=next[p]){
                    if(keys==null){table(16);scratchOut=new Object[8];touched=new int[8];}
                    Object o=obj[p];int h=o==null?0:o.hashCode();insert(o,h^(h>>>16));
                }
            }
            if(used==0)return EMPTY_ITERATOR;
            if(used==1)return new SingleIterator(scratchOut[0]);
            return new ArrayIterator(Arrays.copyOf(scratchOut,used));
        } finally {
            for(int i=0;i<used;i++){keys[touched[i]]=null;scratchOut[i]=null;}
            used=0;busy=false;
        }
    }
}
