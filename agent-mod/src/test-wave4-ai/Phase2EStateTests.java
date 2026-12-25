package io.combatturbo.agent;
import io.combatturbo.agent.ai.*;
import java.lang.ref.*;
import java.lang.reflect.*;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.Phase2BTests.*;

/** Exercise live transformed stock flags/specs without starting the game. */
public final class Phase2EStateTests {
    static final String ROOT="com.fs.starfarer.combat.", ENGINE=ROOT+"CombatEngine";
    static final class ProbeLoader extends ClassLoader {
        final VersionProfile profile;final List<String> carriers=new ArrayList<>();
        ProbeLoader(VersionProfile p){super(null);profile=p;}
        @Override public URL getResource(String s){
            String tail=s.replace("com/fs/starfarer/combat/","");
            if(!(profile==VersionProfile.RC8&&Set.of("new/T.class","O.class","ai/OO0O.class").contains(tail)
                ||profile==VersionProfile.RC10&&Set.of("new/S.class","while.class","ai/N.class").contains(tail)))return null;
            return Phase2EStateTests.class.getResource("Phase2EStateTests.class");
        }
        protected Class<?> findClass(String n)throws ClassNotFoundException {
            String target=ROOT+"ai."+(profile.isRc10()?"L":"N");
            if(!n.equals(ENGINE)){
                carriers.add(n);
                if(!Set.of(target,"com.fs.starfarer.api.util.TimeoutTrackerMap","com.fs.starfarer.util.DynamicStats").contains(n))
                    throw new ClassNotFoundException(n);
            }
            var out=new ClassWriter(0);out.visit(V17,ACC_PUBLIC,n.replace('.','/'),null,"java/lang/Object",null);out.visitEnd();
            byte[] bytes=out.toByteArray();return defineClass(n,bytes,0,bytes.length);
        }
    }
    static void profiles()throws Exception{
        var carriers=(ClassValue<?>)field(Wave4Ai.class,"COLLECTION_CARRIERS").get(null);
        for(var profile:VersionProfile.values()){
            var l=new ProbeLoader(profile);var type=Class.forName(ENGINE,false,l);
            try(var ignored=(profile.isRc10()?VersionProfile.RC8:VersionProfile.RC10).enter()){
                ck(VersionProfile.current()!=profile,"opposing profile");
                ck(carriers.get(type)==Boolean.valueOf(profile!=VersionProfile.UNKNOWN),"engine loader decides "+profile);
                ck(profile==VersionProfile.UNKNOWN?l.carriers.isEmpty():l.carriers.size()==3&&l.carriers.get(2).equals(ROOT+"ai."+(profile.isRc10()?"L":"N")),"exact carriers "+l.carriers);
            }
        }
        System.out.println("PASS Phase2E F01 RC8 and RC10 under opposite thread profile; UNKNOWN loads zero carriers");
    }
    static void snapshot(Object flags,Map<?,?> raw,Runnable reader)throws Exception{
        SharedStateRuntime.beginWave();
        try{
            var task=new FutureTask<Void>(()->{SharedStateRuntime.enterParallelCall();try{
                SharedStateRuntime.setCurrentOwner(null,flags);
                synchronized(flags){SharedStateRuntime.beforeFlagsWrite(flags,raw);raw.clear();}
            }finally{SharedStateRuntime.clearCurrentOwner();SharedStateRuntime.exitParallelCall();}return null;});
            Thread thread=new Thread(task);thread.start();thread.join();task.get();
            SharedStateRuntime.enterParallelCall();try{reader.run();}finally{SharedStateRuntime.exitParallelCall();}
        }finally{SharedStateRuntime.endWave();}
    }
    static void expect(Object f,Object k,int present,Object value){
        ck(SharedStateRuntime.foreignHasFlag(f,k)==present&&SharedStateRuntime.foreignGetCustom(f,k)==value,"snapshot key="+k+" presence="+present);
    }
    static void flagsCheck(World w)throws Exception{
        var c=w.t(FL);Object f=c.getConstructor().newInstance();Object[] keys=w.t(FL+"$AIFlags").getEnumConstants();
        var slots=(EnumFlagSlots)field(c,"flags").get(f);Object custom=new Object();
        go(f,"setFlag",null,1f,custom);Object data=slots.get(null);
        ck(!slots.isPresent(-1)&&!slots.isPresent(keys.length)&&slots.hasNull(),"explicit presence guards");
        for(Map<Object,Object> m:List.<Map<Object,Object>>of(slots,new LinkedHashMap<>())){
            m.put(null,data);m.put(keys[0],null);m.put(keys[1],data);
            snapshot(f,m,()->{expect(f,null,1,custom);expect(f,keys[0],1,null);expect(f,keys[1],1,custom);expect(f,keys[2],0,null);});
            m.put(null,null);snapshot(f,m,()->{expect(f,null,1,null);expect(f,keys[keys.length-1],0,null);});
            snapshot(f,m,()->{expect(f,null,0,null);expect(f,keys[0],0,null);});
        }
        // Repeat through the actual patched public entry points: clear the live map after the owner write.
        slots.put(null,data);slots.put(keys[0],null);
        SharedStateRuntime.beginWave();try{
            var writer=new FutureTask<Void>(()->{SharedStateRuntime.enterParallelCall();SharedStateRuntime.setCurrentOwner(null,f);
                try{go(f,"unsetFlag",(Object)null);go(f,"unsetFlag",keys[0]);}finally{SharedStateRuntime.clearCurrentOwner();SharedStateRuntime.exitParallelCall();}return null;});
            Thread thread=new Thread(writer);thread.start();thread.join();writer.get();
            ck(slots.isEmpty(),"live flags cleared");
            SharedStateRuntime.enterParallelCall();try{
                ck((boolean)go(f,"hasFlag",(Object)null)&&go(f,"getCustom",(Object)null)==custom
                    &&(boolean)go(f,"hasFlag",keys[0])&&go(f,"getCustom",keys[0])==null,"actual stock APIs read original snapshot");
            }finally{SharedStateRuntime.exitParallelCall();}
        }finally{SharedStateRuntime.endWave();}
        var invalid=new LinkedHashMap<Object,Object>();invalid.put(keys[1],data);invalid.put("unexpected",null);
        snapshot(f,invalid,()->expect(f,keys[1],-1,SharedStateRuntime.NO_SNAPSHOT));
        var unknown=new Object();invalid.put(null,null);snapshot(unknown,invalid,()->expect(unknown,null,-1,SharedStateRuntime.NO_SNAPSHOT));
        System.out.println("PASS Phase2E M-01 owner-write/foreign-read: enum slots/generic Map null key, explicit null FlagData, null-only, empty, invalid domain");
    }
    static void structure(FastGridState g,List<Object> live,List<Object> other)throws Exception{
        var cl=g.getClass();int[] heads=(int[])field(cl,"head").get(g),tails=(int[])field(cl,"tail").get(g),links=(int[])field(cl,"next").get(g),cnt=(int[])field(cl,"colCount").get(g);
        Object[] obj=(Object[])field(cl,"obj").get(g);int size=field(cl,"occSize").getInt(g);var seen=new boolean[size];
        for(int c=0;c<2;c++){
            var expected=c==0?live:other;int last=0,count=0;
            for(int p=heads[c];p!=0;p=links[p]){ck(p>0&&p<size&&!seen[p]&&count<expected.size(),"live chain/cycle");seen[p]=true;ck(obj[p]==expected.get(count++),"identity and order");last=p;}
            ck(last==tails[c]&&count==cnt[c]&&count==expected.size(),"tail/count");
        }
        for(int p=field(cl,"freeHead").getInt(g);p!=0;p=links[p]){ck(p>0&&p<size&&!seen[p]&&obj[p]==null,"free chain/cycle");seen[p]=true;}
        for(int p=1;p<size;p++)ck(seen[p],"orphan "+p);
    }
    static void grids()throws Exception{
        for(int mode=0;mode<5;mode++){
            final int m=mode;var g=new FastGridState(2,1);Object a=new Object(),b=new Object(),c=new Object(),d=new Object();
            g.addCell(0,0,a);g.addCell(0,0,b);g.addCell(0,0,c);
            Object key=new Object(){boolean once;public boolean equals(Object v){
                if(!once&&v==b){once=true;g.removeCell(0,0,m==2||m==3?a:b);
                    if(m==4)g.addCell(1,0,d);
                    return m!=1&&m!=3;}
                return once&&v==c;
            }};
            g.removeCell(0,0,key);
            List<Object> left=switch(m){case 0,4->List.of(a,c);case 1->List.of(a);case 2->List.of(c);default->List.of(b);};
            var other=m==4?List.of(d):List.of();structure(g,left,other);
            g.addCell(0,0,d);var plus=new ArrayList<>(left);plus.add(d);structure(g,plus,other);g.removeCell(0,0,d);structure(g,left,other);
        }
        var g=new FastGridState(2,1);Object a=new Object(),scratch=new Object();g.addCell(0,0,a);int[] n={0};
        g.removeCell(0,0,new Object(){public boolean equals(Object v){n[0]++;g.addCell(1,0,scratch);g.removeCell(1,0,scratch);return false;}});
        ck(n[0]>=2&&n[0]<=100,"bounded restart");structure(g,List.of(a),List.of());
        System.out.println("PASS Phase2E M-02 reentrant equals true/false, removed predecessor/current, cross-cell slot reuse and bounded rescan; all occurrences live xor free");
    }
    static WeakReference<?> clones(Object spec)throws Exception{
        Object last=null;for(int i=0;i<160;i++)last=go(spec,"clone");return new WeakReference<>(last);
    }
    @SuppressWarnings("unchecked")
    static void owners(World w)throws Exception{
        var c=w.t(W);Object x=c.getConstructor(String.class).newInstance("gc"),y=go(x,"clone");
        var set=(TrackedTagSet<String>)go(x,"getTags");var refs=(ArrayList<WeakReference<Object>>)field(TrackedTagSet.class,"owners").get(set);
        int largest=0;
        for(int k=0;k<5;k++){
            WeakReference<?> last=clones(x);
            for(int n=0;n<100&&!last.refersTo(null);n++){System.gc();Thread.sleep(10);}
            ck(last.refersTo(null),"clone not collected");int count=999;
            for(int n=0;n<50&&count>8;n++){go(x,"clone");count=refs.size();if(count>8){System.gc();Thread.sleep(10);}}
            largest=Math.max(largest,count);ck(count<=8,"attach-only stale refs="+count);
        }
        // A structurally named owner with a final byte resolves a VarHandle but cannot be invalidated.
        var out=new ClassWriter(0);out.visit(V17,ACC_PUBLIC,W,null,"java/lang/Object",null);
        out.visitField(ACC_PUBLIC|ACC_FINAL,"$fixedRangeCache","B",null,null).visitEnd();out.visitEnd();
        World badWorld=new World();badWorld.edits.put(W,out.toByteArray());Object unwritable=obj(badWorld.t(W));
        Object bad=new Object();int size=refs.size();
        try{TrackedTagSet.bind(set,unwritable);throw new AssertionError("read-only owner accepted");}catch(IllegalStateException expected){}
        ck(refs.size()==size,"read-only handle did not append");
        try{TrackedTagSet.bind(set,bad);throw new AssertionError("invalid owner accepted");}catch(IllegalStateException expected){}
        ck(refs.size()==size,"invalid attach did not append");
        ck(!set.cold(x)&&!set.cold(y),"cache primed");refs.add(new WeakReference<>(bad));set.add("fixed_range");
        ck(field(c,"$fixedRangeCache").getByte(x)==-1&&field(c,"$fixedRangeCache").getByte(y)==-1&&refs.stream().noneMatch(r->r.get()==bad),"other owners invalidated");
        Reference.reachabilityFence(bad);System.out.println("PASS Phase2E M-03/L-02 5x160 real clones+GC, max owners after cleanup="+largest+"; invalid attach and per-owner failure isolated");
    }
    public static void main(String[] args)throws Exception{
        profiles();grids();var w=world(true);flagsCheck(w);owners(w);
    }
}
