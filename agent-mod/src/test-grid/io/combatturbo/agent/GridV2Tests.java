package io.combatturbo.agent;

import java.util.*;
import java.util.concurrent.*;

public final class GridV2Tests {
    record Key(int id) { public int hashCode(){return id%3;} }
    static Object field(Object o,String name)throws Exception{
        if(o instanceof FastGridState && name.equals("ownerScratch")){
            var f=FastGridState.class.getDeclaredField("QUERY");f.setAccessible(true);return ((ThreadLocal<?>)f.get(null)).get();
        }
        if(o instanceof FastGridState && Set.of("stamp","keys","hash","scratchOut","touched","epoch").contains(name))
            o=field(o,"ownerScratch");
        var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);
    }
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void snapshot(Iterator<?> it,LinkedHashSet<?> ref,boolean checkType)throws Exception{
        int n=ref.size();String[] names={"","SingleIterator","PairIterator","TripleIterator","QuadIterator"};
        if(n>0 && checkType)check(it.getClass().getSimpleName().equals(n<=4?names[n]:"ArrayIterator"),"iterator class "+n);
        for(Object x:ref){
            check(it.hasNext() && it.next()==x,"snapshot/order "+n);
        }
        check(!it.hasNext(),"end");
        try{it.next();throw new AssertionError("over-read");}catch(NoSuchElementException ok){}
        try{it.remove();throw new AssertionError("remove");}catch(UnsupportedOperationException ok){}
        if(n>0 && n<=4)for(var f:it.getClass().getDeclaredFields())if(!f.getType().isPrimitive()){
            f.setAccessible(true);check(f.get(it)==null,"small iterator retained "+f);
        }
    }
    static void run()throws Exception{
        FastGridState.releaseThreadCaches(); // measure an actually cold producer
        var cold=new FastGridState(80,60);
        var empty=cold.query(-1,99,-1,99);cold.removeCell(0,0,null);cold.addCell(-1,0,null);
        check(cold.query(0,1,0,1)==empty,"empty singleton");
        for(String f:List.of("head","tail","colCount","next","obj","stamp","keys","hash","scratchOut","touched"))
            check(field(cold,f)==null,"cold "+f);
        Object marker=new Object();for(int i=0;i<10000;i++){
            cold.addCell(79,59,marker);cold.removeCell(79,59,marker);
        }
        check((int)field(cold,"occSize")==2 && (int)field(cold,"freeHead")==1 && ((int[])field(cold,"colCount"))[79]==0,"one-based reuse");
        var worker=Executors.newSingleThreadExecutor();
        try{
            for(int n:new int[]{0,1,2,3,4,5,16,100}){
                FastGridState.releaseThreadCaches(); // each cold probe starts with a new producer cache
                var g=new FastGridState(12,4);var cells=new TreeMap<Integer,List<Object>>();
                for(int i=n-1;i>=0;i--){
                    int x=(i%3)*4,y=i%4;Object o=i==0?null:new Key(i);
                    Object eq=i==0?null:new Key(i);
                    for(int cell:new int[]{x*4+y,x*4+y,11*4+y}){
                        Object value=cell/4==11?eq:o;
                        g.addCell(cell/4,cell%4,value);cells.computeIfAbsent(cell,k->new ArrayList<>()).add(value);
                    }
                }
                g.addCell(1,2,marker);g.removeCell(1,2,marker);
                check(((int[])field(g,"colCount"))[1]==0,"empty column");
                var ref=new LinkedHashSet<>();cells.values().forEach(ref::addAll);
                check(ref.size()==n,"fixture count");
                snapshot(worker.submit(()->g.query(0,11,0,3)).get(),ref,true);
                check(field(g,"keys")==null,"foreign readers touched owner scratch");
                snapshot(g.query(0,11,0,3),ref,true);
                check((int)field(g,"epoch")==(n>=5?1:0),"spill threshold");
                if(n<=4)for(String f:List.of("keys","hash","scratchOut","stamp","touched"))
                    check(field(g,f)==null,"early owner allocation");
            }
            FastGridState.releaseThreadCaches();
            var g=new FastGridState(2,1);
            class NeverHash {
                boolean armed;int nested;
                public int hashCode(){throw new AssertionError("hashed small query");}
                public boolean equals(Object b){
                    if(armed){armed=false;try{var it=g.query(1,1,0,0);check(it.getClass().getSimpleName().equals("PairIterator"),"recursive local pair");nested++;}finally{armed=true;}}
                    return this==b;
                }
            }
            var a=new NeverHash();var b=new NeverHash();var c=new NeverHash();var d=new NeverHash();
            g.addCell(0,0,a);g.addCell(0,0,b);g.addCell(0,0,c);g.addCell(0,0,d);g.addCell(0,0,d);
            g.addCell(1,0,a);g.addCell(1,0,b);d.armed=true;
            var it=g.query(0,1,0,0);check(it.next()==a&&it.next()==b&&it.next()==c&&it.next()==d&&!it.hasNext()&&d.nested>0,"nested equals");
            check(worker.submit(()->g.query(0,1,0,0)).get().getClass().getSimpleName().equals("QuadIterator"),"foreign no hash");
            check((int)field(g,"epoch")==0,"small epoch");
        }finally{worker.shutdownNow();}
        System.out.println("PASS grid v2: lazy arrays, 10000 free-list cycles, owner/foreign snapshots at 0,1,2,3,4,5,16,100; equal/null/collision duplicates, recursive equals, no small hashing, released iterator references");
    }
    public static void main(String[] args)throws Exception{run();}
}
