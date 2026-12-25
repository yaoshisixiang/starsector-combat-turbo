package io.combatturbo.agent;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import static io.combatturbo.agent.GridTests.*;

final class GridSchemeDTests {
    static Field f(Class<?> cls,String name)throws Exception{Field f=cls.getDeclaredField(name);f.setAccessible(true);return f;}
    static Object val(Object s,String n)throws Exception{return f(s.getClass(),n).get(s);}
    static ThreadLocal<?> threadLocal(String n)throws Exception{return (ThreadLocal<?>)f(FastGridState.class,n).get(null);}
    static Object scratch()throws Exception{return threadLocal("QUERY").get();}
    static int len(Object s,String n)throws Exception{return Array.getLength(val(s,n));}
    static void clean(Object s)throws Exception{
        check(!(boolean)val(s,"busy")&&(int)val(s,"used")==0,"scratch released");
        Object[] a=(Object[])val(s,"scratchOut");
        check(a==null||Arrays.stream(a).allMatch(Objects::isNull),"scratch refs released");
    }
    record Case(FastGridState grid,List<Object> ref){
        void verify(){same(ref.iterator(),grid.query(0,0,0,0));}
    }
    static Case grid(int n,int nullAt,boolean duplicate){
        var g=new FastGridState(1,1);var set=new LinkedHashSet<>();Object first=null;
        for(int i=0;i<n;i++){Object o=i==nullAt?null:new Object();if(i==0)first=o;
            g.addCell(0,0,o);set.add(o);
            if(duplicate&&i%17==0){g.addCell(0,0,o);g.addCell(0,0,first);set.add(o);set.add(first);}
        }
        if(nullAt>=0&&duplicate){g.addCell(0,0,null);set.add(null);}
        return new Case(g,new ArrayList<>(set));
    }
    static void nested()throws Exception{
        var inner=grid(64,17,true);var outer=new FastGridState(1,1);var other=new FastGridState(1,1);
        Object[] seq=new Object[48];Arrays.setAll(seq,i->new Object());
        class Hook {int hits;public int hashCode(){hits++;inner.verify();same(Arrays.asList(seq).iterator(),other.query(0,0,0,0));return 99;}}
        class Value {public int hashCode(){return 11;}}
        seq[17]=new Value();for(Object o:seq)other.addCell(0,0,o);
        Object[] os=seq.clone();var h=new Hook();os[25]=h;for(Object o:os)outer.addCell(0,0,o);
        for(int mode=0;mode<2;mode++){Object token=mode==1?FastGridState.publishReadOnlyAiPhaseToken():null;
            try{same(Arrays.asList(os).iterator(),outer.query(0,0,0,0));clean(scratch());}finally{if(token!=null)FastGridState.endReadOnlyAiPhase(token);}}
        check(h.hits==2,"both hash callbacks");System.out.println("PASS SchemeD 1/6: mixed nested identity/equality queries, frozen and mutable, busy released");
    }
    static void nulls()throws Exception{
        for(int p:new int[]{0,1,2,3,4,5,8,11,12,13,1025})for(boolean d:new boolean[]{false,true})
            for(int n:new int[]{p+1,Math.max(16,p+4)})grid(n,p,d).verify();
        clean(scratch());System.out.println("PASS SchemeD 2/6: 44 single/repeated null prefix, promotion and >1024 LinkedHashSet identity-order comparisons");
    }
    static void cap()throws Exception{
        FastGridState.releaseThreadCaches();var g1=grid(1025,-1,false);var g2=grid(4097,-1,true);var g3=grid(16385,-1,false);
        for(var g:List.of(g1,g2,g3))g.verify();Object s=scratch();clean(s);
        Object[] old={val(s,"scratchOut"),val(s,"idHash"),val(s,"idStamp"),val(s,"idTouched")};
        check(len(s,"scratchOut")>8192&&len(s,"idStamp")>16384,"oversize fixture");
        var small=grid(19,-1,true);for(int i=0;i<63;i++)small.verify();g2.verify(); // reset streak at 4097
        for(int i=0;i<63;i++){small.verify();int j=0;for(String n:List.of("scratchOut","idHash","idStamp","idTouched"))check(old[j++]==val(s,n),"premature resize at "+i);}
        small.verify();check(len(s,"scratchOut")==8192&&len(s,"idHash")==8192&&len(s,"idStamp")==16384&&len(s,"idTouched")==16384&&
            (int)val(s,"idMask")==16383&&(int)val(s,"idEpoch")==0,"exact 64th resize");small.verify();g3.verify();clean(s);
        Method clear=FastGridState.class.getDeclaredMethod("clearRefs",Object[].class,int.class);clear.setAccessible(true);Object guard=new Object();
        for(int n:new int[]{15,16,4096,4097,8192,16385}){Object[] a=new Object[n+1];Arrays.fill(a,guard);clear.invoke(null,a,n);
            for(int i=0;i<n;i++)check(a[i]==null,"prefix not cleared");check(a[n]==guard,"cleared past end");}
        System.out.println("PASS SchemeD 3/6: 1025/4097/16385, 63+reset+63 sticky, exact shrink at 64, six clearRefs sentinels");
    }
    static void wrap()throws Exception{
        FastGridState.releaseThreadCaches();var g=grid(28,21,true);g.verify();Object s=scratch();int[] st=(int[])val(s,"idStamp");
        Arrays.fill(st,1);f(s.getClass(),"idEpoch").setInt(s,Integer.MAX_VALUE);
        g.verify();check((int)val(s,"idEpoch")==1&&Arrays.stream(st).filter(i->i==1).count()==28&&Arrays.stream(st).filter(i->i==0).count()==36,"wrapped and cleared");
        g.verify();check((int)val(s,"idEpoch")==2,"second generation");clean(s);System.out.println("PASS SchemeD 4/6: stale stamp poison, MAX -> 1 -> 2, order and duplicates");
    }
    static void exception()throws Exception{
        var g=new FastGridState(1,1);RuntimeException sentinel=new IllegalArgumentException("expected");class Bomb{boolean armed=true;public int hashCode(){if(armed)throw sentinel;return 17;}}
        var b=new Bomb();for(int i=0;i<21;i++)g.addCell(0,0,new Object());g.addCell(0,0,b);
        Object tok=FastGridState.publishReadOnlyAiPhaseToken();
        try{try{g.query(0,0,0,0);throw new AssertionError("missing failure");}catch(RuntimeException e){check(e==sentinel,"exception identity");}
            clean(scratch());expect(IllegalStateException.class,()->FastGridState.endReadOnlyAiPhase(null));
            var task=new FutureTask<Void>(()->{expect(IllegalStateException.class,()->FastGridState.endReadOnlyAiPhase(tok));return null;});
            var t=new Thread(task);t.start();task.get(10,TimeUnit.SECONDS);t.join();check(FastGridState.readOnlyAiPhase(),"phase remains live");
        }finally{FastGridState.endReadOnlyAiPhase(tok);}
        expect(IllegalStateException.class,()->FastGridState.endReadOnlyAiPhase(tok));b.armed=false;g.query(0,0,0,0).forEachRemaining(x->{});
        check(!FastGridState.readOnlyAiPhase(),"owner finished");clean(scratch());System.out.println("PASS SchemeD 5/6: published hash failure identity, done/empty/busy, wrong/null/stale/cross-thread token");
    }
    static void concurrent()throws Exception{
        var g=grid(1025,832,true);g.verify();var bar=new CyclicBarrier(6);var pool=Executors.newFixedThreadPool(6);
        Object token=FastGridState.publishReadOnlyAiPhaseToken();
        try{List<Future<Object[]>> jobs=new ArrayList<>();for(int w=0;w<6;w++)jobs.add(pool.submit(()->{
            g.verify();Object s=scratch(),out=val(s,"scratchOut"),st=val(s,"idStamp"),free=threadLocal("FREE").get(),hint=threadLocal("HINTS").get();
            bar.await(10,TimeUnit.SECONDS);for(int i=0;i<32;i++)g.verify();clean(s);
            FastGridState.releaseThreadCaches();check(s!=scratch()&&free!=threadLocal("FREE").get()&&hint!=threadLocal("HINTS").get(),"cache release");FastGridState.releaseThreadCaches();return new Object[]{s,out,st};}));
            var all=Collections.newSetFromMap(new IdentityHashMap<>());for(var j:jobs)for(Object o:j.get(20,TimeUnit.SECONDS))check(all.add(o),"worker storage alias");
        }finally{pool.shutdownNow();FastGridState.endReadOnlyAiPhase(token);}
        System.out.println("PASS SchemeD 6/6: six concurrent workers x 32, per-thread stamp/output/owner and all caches released");
    }
    static void denseId()throws Exception{
        boolean saved=FastGridState.isDenseIdEnabled();
        FastGridState.setDenseIdForTest(true);
        FastGridState.releaseThreadCaches();
        try{
            // 1. Multi-word colBits (height=150 spans 3 long words: 0..63, 64..127, 128..149) + exact order + duplicates + null
            int W=12,H=150;
            var g=new FastGridState(W,H);
            @SuppressWarnings("unchecked")
            List<Object>[][] ref=new List[W][H];
            for(int x=0;x<W;x++)for(int y=0;y<H;y++)ref[x][y]=new ArrayList<>();
            Object[] pool=new Object[120];
            for(int i=0;i<pool.length;i++)pool[i]=(i==17)?null:new Object();
            Random rng=new Random(20261223L);
            for(int step=0;step<1200;step++){
                int x=rng.nextInt(W),y=(step%10==0)?new int[]{0,1,62,63,64,65,126,127,128,149}[rng.nextInt(10)]:rng.nextInt(H);
                Object o=pool[rng.nextInt(pool.length)];
                if(rng.nextInt(4)!=0){
                    g.addCell(x,y,o);ref[x][y].add(o);
                    if(x+1<W && y+1<H){g.addCell(x+1,y+1,o);ref[x+1][y+1].add(o);}
                }else{
                    g.removeCell(x,y,o);ref[x][y].remove(o);
                }
                if(step%150==0){
                    for(int q=0;q<15;q++){
                        int sx=rng.nextInt(W),ex=sx+rng.nextInt(W-sx);
                        int sy=rng.nextInt(H),ey=sy+rng.nextInt(H-sy);
                        var expected=new LinkedHashSet<Object>();
                        for(int cx=sx;cx<=ex;cx++)for(int cy=sy;cy<=ey;cy++)expected.addAll(ref[cx][cy]);
                        same(expected.iterator(),g.query(sx,ex,sy,ey));
                    }
                }
            }
            // 2. Remove all -> verify empty + re-add (tests backward-shift deletion & freeIdStack reuse)
            for(int x=0;x<W;x++)for(int y=0;y<H;y++)for(Object o:new ArrayList<>(ref[x][y])){g.removeCell(x,y,o);ref[x][y].remove(o);}
            check(!g.query(0,W-1,0,H-1).hasNext(),"dense empty after full removal");
            for(int i=0;i<pool.length;i++){g.addCell(i%W,(i*7)%H,pool[i]);ref[i%W][(i*7)%H].add(pool[i]);}
            var expectedAll=new LinkedHashSet<Object>();
            for(int x=0;x<W;x++)for(int y=0;y<H;y++)expectedAll.addAll(ref[x][y]);
            same(expectedAll.iterator(),g.query(0,W-1,0,H-1));
            // 3. denseEpoch wraparound Integer.MAX_VALUE -> 1 -> 2
            Object s=scratch();
            f(s.getClass(),"denseEpoch").setInt(s,Integer.MAX_VALUE);
            same(expectedAll.iterator(),g.query(0,W-1,0,H-1));
            check((int)val(s,"denseEpoch")==1,"denseEpoch wrapped to 1");
            same(expectedAll.iterator(),g.query(0,W-1,0,H-1));
            check((int)val(s,"denseEpoch")==2,"denseEpoch advanced to 2");
            // 4. Transition from identityOnly -> non-identity mid-grid
            var mixed=new FastGridState(4,70);
            Object a=new Object();mixed.addCell(1,64,a);mixed.addCell(2,65,a);
            class Val{final int k;Val(int k){this.k=k;}public int hashCode(){return k;}public boolean equals(Object o){return o instanceof Val v&&v.k==k;}}
            mixed.addCell(2,65,new Val(7));mixed.addCell(3,66,new Val(7));
            var got=new ArrayList<Object>();mixed.query(0,3,0,69).forEachRemaining(got::add);
            check(got.size()==2 && got.get(0)==a,"dense-to-equality transition");
            // 5. Concurrent readOnlyAiPhase with 6 workers
            var bar=new CyclicBarrier(6);var exec=Executors.newFixedThreadPool(6);
            Object tok=FastGridState.publishReadOnlyAiPhaseToken();
            try{
                List<Future<Void>> fs=new ArrayList<>();
                for(int w=0;w<6;w++)fs.add(exec.submit(()->{
                    bar.await(10,TimeUnit.SECONDS);
                    for(int i=0;i<32;i++)same(expectedAll.iterator(),g.query(0,W-1,0,H-1));
                    FastGridState.releaseThreadCaches();return null;
                }));
                for(var ft:fs)ft.get(20,TimeUnit.SECONDS);
            }finally{exec.shutdownNow();FastGridState.endReadOnlyAiPhase(tok);}
            clean(scratch());
            System.out.println("PASS DenseId: multi-word colBits, add/remove/reuse, epoch wrap, mixed fallback, 6-worker concurrency");
        }finally{
            FastGridState.setDenseIdForTest(saved);
            FastGridState.releaseThreadCaches();
        }
    }
    static void run()throws Exception{
        boolean saved=FastGridState.isDenseIdEnabled();
        check(saved,"denseId should default to true");
        FastGridState.releaseThreadCaches();
        try{
            FastGridState.setDenseIdForTest(false);
            nested();nulls();cap();wrap();exception();concurrent();
            denseId();
        }finally{
            FastGridState.setDenseIdForTest(saved);
            FastGridState.releaseThreadCaches();
        }
    }
}
