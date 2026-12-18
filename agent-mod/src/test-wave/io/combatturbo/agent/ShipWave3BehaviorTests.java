package io.combatturbo.agent;

import java.util.*;
import java.time.DayOfWeek;
import java.lang.reflect.*;
import java.nio.file.Path;
import static io.combatturbo.agent.WaveTests.*;
import static io.combatturbo.agent.WaveBehavior.*;

public final class ShipWave3BehaviorTests {
    static class TracedList<E> extends ArrayList<E>{
        int iterations, copies;RuntimeException failure;
        @Override public Iterator<E> iterator(){iterations++;if(failure!=null)throw failure;return super.iterator();}
        @Override public Object[] toArray(){copies++;return super.toArray();}
    }
    static record Outcome(int auto,int calls,List<Object> observed,int iters,int copies){}
    static Outcome exercise(Class<?> c,Class<?> g,String scenario,boolean a,boolean b)throws Throwable{
        Object ship=c.getConstructor().newInstance(), group=g.getConstructor().newInstance();
        var commands=new TracedList<TestCommand>();c.getField("commands").set(ship,commands);
        Object covered=new Object(), uncovered=new Object();
        ((List<Object>)g.getField("weapons").get(group)).add(covered);
        ((List<Object>)c.getField("groups").get(ship)).add(group);
        if(!scenario.equals("empty"))((List<Object>)c.getField("modules").get(ship)).addAll(List.of(covered,"uncovered"));
        if(scenario.equals("snapshot"))commands.addAll(List.of(new TestCommand(DayOfWeek.MONDAY),new TestCommand(DayOfWeek.MONDAY),new TestCommand(DayOfWeek.SATURDAY)));
        if(scenario.equals("late-command"))c.getField("commandHook").set(ship,(Runnable)()->commands.add(new TestCommand(DayOfWeek.SUNDAY)));
        var failure=new IllegalStateException(scenario);
        if(scenario.equals("command-throws")){commands.add(new TestCommand(DayOfWeek.MONDAY));commands.failure=failure;}
        if(scenario.equals("group-throws"))g.getField("callback").set(group,(Runnable)()->{throw failure;});
        try {c.getMethod("advance",float.class).invoke(ship,1f);ok(!scenario.endsWith("-throws"),"exception propagates");}
        catch(InvocationTargetException e){if(e.getCause()!=failure)throw e.getCause();}
        if(a&&!scenario.equals("command-throws")&&!scenario.equals("empty")) released(c,ship,"io$ct$weaponSet");
        if(b&&(scenario.equals("command-throws")||scenario.equals("snapshot")))released(c,ship,"io$ct$cmdSet");
        var observed=List.copyOf((List<Object>)c.getField("observed").get(ship));
        return new Outcome(c.getField("auto").getInt(ship),c.getField("calls").getInt(ship),observed,commands.iterations,commands.copies);
    }
    static void released(Class<?> c,Object ship,String field)throws Exception{
        var f=c.getDeclaredField(field);f.setAccessible(true);
        var set=(EpochMembershipSet)f.get(ship);ok(set!=null&&set.isEmpty()&&set.acquire()==set,field+" released");
        EpochMembershipSet.release(set);
    }
    public static void main(String...args)throws Throwable{
        var ap=new ShipAdvanceEmptyModulesGuardPatch();var bp=new ShipAdvanceCommandsFastpathPatch();
        String s=ap.owner,g=ShipAdvanceEmptyModulesGuardPatch.WG;
        var mapping=Map.of(name(FixtureShipWave3.class),s,name(FixtureGroup.class),g);
        var ship=template(FixtureShipWave3.class,mapping);var gp=template(FixtureGroup.class,mapping);
        var baseline=new Isolated(Map.of(s,ship,g,gp));var bc=baseline.get(s);var bg=baseline.get(g);
        for(boolean a:new boolean[]{false,true})for(boolean b:new boolean[]{false,true}){
            var props=new Properties();props.setProperty("patch."+ap.id(),""+a);props.setProperty("patch."+bp.id(),""+b);
            var eng=new PatchEngine(new Config(props),List.of(ap,bp));
            if(args.length>0){
                var actual=jar(Path.of(args[0]).resolve("starfarer_obf.jar"),s);
                var real=eng.transform(SYS,s,null,null,actual);
                ok((real!=null)==(a||b) && (!a||TurboRuntime.entry(ap.id()).state().toString().equals("APPLIED"))
                    && (!b||TurboRuntime.entry(bp.id()).state().toString().equals("APPLIED")),TurboRuntime.snapshot());
                System.out.println("PASS real Ship matrix "+a+"/"+b);
            }
            var transformed=eng.transform(SYS,s,null,null,ship);
            ok((transformed!=null)==(a||b)&&(!a||TurboRuntime.entry(ap.id()).state().toString().equals("APPLIED"))
                &&(!b||TurboRuntime.entry(bp.id()).state().toString().equals("APPLIED")),TurboRuntime.snapshot());
            var ld=new Isolated(Map.of(s,transformed==null?ship:transformed,g,gp));var cc=ld.get(s);var cg=ld.get(g);
            for(var scenario:List.of("empty","snapshot","late-command","command-throws","group-throws")){
                var x=exercise(bc,bg,scenario,false,false);var y=exercise(cc,cg,scenario,a,b);
                ok(x.auto==y.auto&&x.calls==y.calls&&x.observed.equals(y.observed),scenario+" semantics "+x+" vs "+y);
                if(scenario.equals("empty"))ok(y.iters==(b?0:1)&&y.copies==(b?0:1),"empty list work skipped");
                if(scenario.equals("snapshot"))ok(y.iters==1&&y.copies==1&&y.calls==2,"nonempty defensive snapshot");
                if(scenario.equals("late-command"))ok(y.copies==1&&y.calls==1,"recheck after callback");
            }
            System.out.println("PASS executable Ship fixture "+a+"/"+b+": empty/nonempty, dedup, mutation, late command and exception cleanup");
        }
    }
}
