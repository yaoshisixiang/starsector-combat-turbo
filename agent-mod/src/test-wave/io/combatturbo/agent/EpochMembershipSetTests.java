package io.combatturbo.agent;

import java.util.*;
import java.lang.reflect.Field;

public final class EpochMembershipSetTests {
    record Collision(int id) { @Override public int hashCode(){return 7;} }
    static volatile int sink;
    static void ok(boolean v,String detail){if(!v)throw new AssertionError(detail);}
    public static void main(String[] args)throws Exception{
        var shared=new EpochMembershipSet();
        var a=shared.acquire();ok(a==shared&&a.size()==0&&a.isEmpty()&&!a.iterator().hasNext(),"first borrow");
        var nested=shared.acquire();ok(nested instanceof HashSet && nested!=a,"reentrant fallback");
        try {
            ok(a.add(null)&&a.contains(null)&&!a.add(null),"null");
            var ref=new HashSet<Object>();ref.add(null);
            for(int i=0;i<151;i++)ok(a.add(new Collision(i))==ref.add(new Collision(i)),"collision add "+i);
            ok(a.equals(ref)&&ref.equals(a)&&a.hashCode()==ref.hashCode()&&!a.contains(new Collision(999)),"rehash, lookup and iteration");
            ok(a.addAll(new ArrayList<>(List.of("x","y")))&&!a.addAll(new LinkedList<>(List.of("x","y"))),"addAll changed flags");
            ok(a.addAll(new LinkedList<>(List.of("z")))&&a.contains("z"),"linked list path");
            var result=new Object[1];
            Thread t=new Thread(()->{result[0]=shared.acquire();EpochMembershipSet.release(shared);});
            t.start();t.join();
            ok(result[0] instanceof HashSet&&shared.acquire() instanceof HashSet,"foreign acquire and release");
            var signal=new IllegalStateException("equals");
            Object bad=new Object(){
                @Override public int hashCode(){return 7;}
                @Override public boolean equals(Object o){throw signal;}
            };
            try{a.add(bad);throw new AssertionError("equals must propagate");}
            catch(IllegalStateException e){ok(e==signal,"exception identity");}
            ok(a.size()==155,"failed add did not mutate");
        } finally {EpochMembershipSet.release(a);}
        ok(!nested.contains(null)&&shared.isEmpty(),"borrow isolation");
        Field keys=shared.getClass().getDeclaredField("keys");keys.setAccessible(true);
        for(Object k:(Object[])keys.get(shared))ok(k==null,"borrow released all references");
        Field e=shared.getClass().getDeclaredField("epoch");e.setAccessible(true);e.setInt(shared,Integer.MAX_VALUE);
        var b=shared.acquire();
        try{
            ok(b==a&&b.isEmpty()&&e.getInt(shared)==1,"epoch rollover");
            b.add("after");b.clear();
            ok(!b.contains("after")&&b.add("after"),"clear then reuse in same epoch");
        }finally{EpochMembershipSet.release(b);}
        System.out.println("PASS epoch: null, collisions/growth, addAll paths, exception cleanup, reentrancy, foreign thread, references and rollover");
        Object[] elems=new Object[14];Arrays.setAll(elems,i->new Object());
        var list=Arrays.asList(elems);long[][] times=new long[2][7];
        for(int i=-5;i<7;i++)for(int q=0;q<2;q++){
            int mode=(i+q)&1;long t=System.nanoTime();int sum=0;
            for(int j=0;j<120_000;j++){
                var s=mode==0?new HashSet<>():shared.acquire();
                s.addAll(list);
                sum+=s.contains(elems[j%elems.length])?s.size():0;
                if(mode==1)EpochMembershipSet.release(s);
            }
            if(i>=0)times[mode][i]=System.nanoTime()-t;
            sink=sum;ok(sum==120_000*14,"benchmark checksum");
        }
        Arrays.sort(times[0]);Arrays.sort(times[1]);
        System.out.printf(Locale.ROOT,"Epoch synthetic (14 elements, 120,000 rounds, median of 7): HashSet %.3f ms; epoch %.3f ms; %.2fx%n",times[0][3]/1e6,times[1][3]/1e6,(double)times[0][3]/times[1][3]);
    }
}
