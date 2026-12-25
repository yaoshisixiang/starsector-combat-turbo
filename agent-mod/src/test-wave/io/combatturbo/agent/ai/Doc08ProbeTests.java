package io.combatturbo.agent.ai;
import io.combatturbo.agent.FastGridState;
import java.lang.reflect.*;
import java.util.*;

/** Real stock shells, two disjoint gates behind the live listener veto, and an unknown
 * proxy whose mod methods throw. No CombatEngine.advance/game/GL. */
public final class Doc08ProbeTests {
    static void ck(boolean ok,String x){if(!ok)throw new AssertionError(x);}
    static Object helper(String name,Object... args)throws Exception{
        for(Method m:RealWingPrepareFixture.class.getDeclaredMethods())if(m.getName().equals(name)&&m.getParameterCount()==args.length){m.setAccessible(true);return m.invoke(null,args);}
        throw new AssertionError(name);
    }
    static void field(Object a,String s,Object v)throws Exception{DualLaneGate.field(a,s).set(a,v);}
    static void grid(boolean on)throws Exception{
        Method getDense=FastGridState.class.getDeclaredMethod("isDenseIdEnabled");getDense.setAccessible(true);
        Method setDense=FastGridState.class.getDeclaredMethod("setDenseIdForTest",boolean.class);setDense.setAccessible(true);
        boolean saved=(boolean)getDense.invoke(null);
        setDense.invoke(null,false);
        try{
        FastGridState g=new FastGridState(2,2);Object[] v=new Object[1100];
        for(int i=0;i<v.length;i++){v[i]=new Object();g.addCell(0,0,v[i]);}g.addCell(1,1,v[0]);
        for(int k=0;k<2;k++){Object token=k==0?null:FastGridState.publishReadOnlyAiPhaseToken();
            try{var it=g.query(0,1,0,1);for(Object o:v)ck(it.next()==o,"order or identity");ck(!it.hasNext(),"duplicate");ck(g.query(1,1,1,1).next()==v[0],"single");}
            finally{if(token!=null)FastGridState.endReadOnlyAiPhase(token);}
        }
        if(on){Class<?> d=Class.forName("io.combatturbo.agent.GridDiag");var c=d.getDeclaredField("C");c.setAccessible(true);
            var cs=(java.util.concurrent.atomic.LongAdder[][])c.get(null);for(int p=0;p<=1;p++){ck(cs[p][0].sum()==2&&cs[p][1].sum()==1&&cs[p][2].sum()==1&&cs[p][4].sum()==1,"grid query/phase/single");
                ck(cs[p][5].sum()==(p==0?1:0)&&cs[p][6].sum()==(p==0?7:0)&&cs[p][7].sum()==0,"retained identity table");ck(cs[p][26].sum()==1&&cs[p][34].sum()==1&&cs[p][9].sum()==0,"hist/no reset");
                ck(cs[p][8].sum()==(p==0?7:0)&&cs[p][12].sum()==0&&cs[p][13].sum()==(p==0?80:0)&&
                   cs[p][14].sum()==0&&cs[p][15].sum()==(p==0?20320:0)&&cs[p][18].sum()==(p==0?4064:0),"stamp, ordinal and cached hash payloads");}}
        }finally{setDense.invoke(null,saved);}
    }
    static int value(ShadowDiag.Row r,String k){Integer i=ShadowDiag.IDX.get(k);return i==null||i>=r.v.length?0:r.v[i];}
    public static void main(String[] args)throws Exception{
        boolean on=Boolean.parseBoolean(args[0]);ck(ParallelAiRuntime.SHADOW==on,"property");grid(on);
        var alive=new ArrayList<Object>();Object engine=helper("engineFixture",alive);
        var ships=new ArrayList<Object>();for(int i=0;i<10;i++){Object s=helper("stockShip",alive);helper("actor",s,null,true);ships.add(s);}
        Object s=ships.get(0),lm=helper("shell",DualLaneGate.profile(s,DualLaneGate.C+"O",DualLaneGate.C+"while")),repo=helper("shell","com.fs.util.container.repo.ObjectRepository");
        int[] calls={0};Object p=Proxy.newProxyInstance(Doc08ProbeTests.class.getClassLoader(),new Class<?>[]{Class.forName("com.fs.starfarer.api.combat.listeners.WeaponRangeModifier"),Class.forName("com.fs.starfarer.api.combat.listeners.WeaponOPCostModifier")},(o,m,a)->{
            if(m.getName().equals("hashCode"))return 1;calls[0]++;throw new AssertionError("mod callback: "+m.getName());});
        var set=new HashSet<>();set.add(p);field(repo,"forFastContains",set);field(lm,DualLaneGate.profile(s,"super","o00000"),repo);field(s,"listenerManager",lm);
        field(ships.get(1),"phased",true);field(ships.get(1),"isStation",true);
        Class<?> live=Class.forName(ParallelAiRuntime.class.getName()+"$Live");var ct=live.getDeclaredConstructor();ct.setAccessible(true);Object st=ct.newInstance();
        Method prepare=live.getDeclaredMethod("prepare",Object.class,Object.class,Object.class,Object.class,Object.class);prepare.setAccessible(true);
        String savedIso=System.getProperty("combatturbo.wave4.perShipIsolation");
        System.setProperty("combatturbo.wave4.perShipIsolation","false");
        Wave4IsolationRuntime.refreshConfiguration();
        boolean result;
        try{
            result=(boolean)prepare.invoke(st,engine,new Object(),ships,null,null);
        }finally{
            if(savedIso==null)System.clearProperty("combatturbo.wave4.perShipIsolation");
            else System.setProperty("combatturbo.wave4.perShipIsolation",savedIso);
            Wave4IsolationRuntime.refreshConfiguration();
        }
        ck(!result&&((Map<?,?>)DualLaneGate.get(st,"lanes")).isEmpty(),"actual admissions changed");
        var shadow=(ShadowDiag.Frame)DualLaneGate.get(st,"shadow");ck((shadow!=null)==on,"shadow off/on");
        if(on){for(Object ship:ships)shadow.queue(ship,DualLaneGate.get(ship,"ai"));shadow.end(false);var r=shadow.r;
            ck(value(r,"impureShips")==1&&value(r,"hasImpure")==1,"unknown listener impure");
            ck(value(r,"noWF/basic/net")==0&&value(r,"noRB/basic/net")==9&&value(r,"local/basic/net")==8&&value(r,"arena/basic/net")==0,"model totals");
            ck(value(r,"local/basic/overlap/phased")==1&&value(r,"local/basic/overlap/stationHulk")==1,"independent veto");
            ck(value(r,"local/basic/denomNotImpure")==9&&value(r,"local/basic/reject/prewarmUnknown")==8,"denominator/unknown");}
        ck(calls[0]==0&&set.size()==1&&set.iterator().next()==p&&DualLaneGate.get(s,"listenerManager")==lm,"mutation or mod call");
        System.out.println("PASS Doc08 shadow/grid "+on+" real stock no dispatch; identity-order dual-phase grid; no mod callback; exact overlapping gates, queue, denominator and histograms");
    }
}

