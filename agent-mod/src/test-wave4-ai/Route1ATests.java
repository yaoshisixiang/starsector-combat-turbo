package io.combatturbo.agent;
import io.combatturbo.agent.ai.*;
import java.util.*;import java.lang.reflect.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;
import org.objectweb.asm.*;import org.objectweb.asm.tree.*;
import org.lwjgl.util.vector.Vector2f;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.Phase2BTests.*;
public class Route1ATests {
    static final String H=A+sym("OO0O","N"),B="com/fs/starfarer/combat/E/"+sym("o0OO","String"),V="org/lwjgl/util/vector/Vector2f",U="com/fs/util/oOOO",UT="com/fs/starfarer/prototype/Utils",SELF="io/combatturbo/agent/Route1ATests";
    static int rawbits(float f){return Float.floatToRawIntBits(f);}
    static List<?> input;static IdentityHashMap<Object,Ent> entities=new IdentityHashMap<>();
    static class Ent {Vector2f pos;float facing,radius;Object bounds,parent,slot,shield;boolean fighter,hulk=true,targetable=true;Ent(float x,float y,float f,float r,Object b){pos=new Vector2f(x,y);facing=f;radius=r;bounds=b;}}
    static int prof,minDepth,rotations;static RuntimeException bad;
    public static void push(String s){prof++;}public static void pop(){prof--;minDepth=Math.min(minDepth,prof);}
    public static Object engine(){return null;}public static List list(Class c){return input;}
    public static Vector2f getLocation(Object x){return entities.get(x).pos;}
    public static float getFacing(Object x){return entities.get(x).facing;}
    public static float getCollisionRadius(Object x){if(bad!=null)throw bad;return entities.get(x).radius;}
    public static final Object ON=new Object(),OFF=new Object(); public static Object getShield(Object x){return entities.get(x).shield;}public static boolean isOn(Object x){return x==ON;}public static Object getStationSlot(Object x){return entities.get(x).slot;}
    public static Object getParentStation(Object x){return entities.get(x).parent;}public static Object getExactBounds(Object x){return entities.get(x).bounds;}
    public static boolean isFighter(Object x){return entities.get(x).fighter;}public static boolean isHulk(Object x){return entities.get(x).hulk;} public static boolean isTargetable(Object x){return entities.get(x).targetable;}
    static MethodInsnNode cb(String n,String d){return new MethodInsnNode(INVOKESTATIC,SELF,n,d,false);}
    static void env(ClassNode cn){
        cn.methods.removeIf(m->m.name.equals("<clinit>"));
        for(var m:cn.methods)if(m.desc.endsWith("Z)Z")&&(m.name.equals(sym("super","o00000"))||m.name.equals("$ctLosFast")))
        for(var x:m.instructions.toArray())if(x instanceof MethodInsnNode c){
            if(c.owner.equals("com/fs/profiler/Profiler")){m.instructions.set(c,cb(c.desc.equals("()V")?"pop":"push",c.desc));continue;}
            if(c.name.equals("getInstance")&&c.owner.endsWith("/CombatEngine")){m.instructions.set(c,new InsnNode(ACONST_NULL));continue;}
            if(c.name.equals("getObjects")&&c.owner.endsWith("/CombatEngine")){m.instructions.remove(c);continue;}
            if(c.name.equals("getList")&&c.owner.endsWith("/ObjectRepository")){m.instructions.insertBefore(c,new InsnNode(SWAP));m.instructions.insertBefore(c,new InsnNode(POP));m.instructions.set(c,cb("list","(Ljava/lang/Class;)Ljava/util/List;"));continue;}
            if(c.name.equals("isOn")&&c.owner.contains("/combat/systems/")){m.instructions.set(c,cb("isOn","(Ljava/lang/Object;)Z"));continue;}
            if(c.owner.equals(S)||c.owner.equals("com/fs/starfarer/combat/E/"+sym("B","OoOO"))){
                var ret=org.objectweb.asm.Type.getReturnType(c.desc);String d=ret.getDescriptor(); boolean cast=ret.getSort()==org.objectweb.asm.Type.OBJECT&&!ret.getInternalName().equals(V);
                if(cast&&!c.name.equals("getShield")&&!c.name.equals("getStationSlot"))m.instructions.insert(c,new TypeInsnNode(CHECKCAST,ret.getInternalName()));
                m.instructions.set(c,cb(c.name,"(Ljava/lang/Object;)"+(cast?"Ljava/lang/Object;":d)));
            }
        }
    }
    static World worldLos(boolean fast)throws Exception{
        var w=new World();byte[] bytes=raw(H);if(fast){
            var patch=Wave4Ai.patches().stream().filter(v->v.id().equals("ai-threat-los-scalar")).findFirst().orElseThrow();
            var off=new PatchEngine(new Config(new Properties()),List.of(patch));ck(off.transform(parent,H,null,null,bytes)==null,"disabled LOS zero rewrite");
            var prop=new Properties();prop.setProperty("patch."+patch.id(),"true");var eng=new PatchEngine(new Config(prop),List.of(patch));
            var drift=node(bytes);var orig=drift.methods.stream().filter(m->m.desc.endsWith("Vector2f;Z)Z")&&m.name.equals(sym("super","o00000"))).findFirst().orElseThrow();
            orig.instructions.insert(new InsnNode(NOP));ck(eng.transform(parent,H,null,null,emit(drift))==null,"modified LOS rejected");
            bytes=eng.transform(parent,H,null,null,bytes);ck(bytes!=null,"LOS patch commit "+TurboRuntime.entry(patch.id()));
            for(String name:List.of(V,"org/lwjgl/util/vector/Vector",U,UT))eng.transform(parent,name,null,null,raw(name));
            ck(LosGeometryFast.certified(),"actual dependencies witnessed");eng.transform(parent,U,null,null,new byte[]{0});ck(!LosGeometryFast.certified(),"drift revoked");eng.transform(parent,U,null,null,raw(U));
        }var h=node(bytes);env(h);w.edits.put(H,emit(h));
        for(String name:List.of(S,UT)){var cn=node(raw(name));cn.methods.removeIf(m->m.name.equals("<clinit>"));w.edits.put(name,emit(cn));}
        return w;
    }
    static Object bounds(World w,float span)throws Exception{
        var b=w.t(B).getConstructor().newInstance();var add=b.getClass().getMethod("addSegment",float.class,float.class,float.class,float.class);
        for(int i=0;i<4;i++){float x=i==0||i==3?-span:span,y=i<2?-span:span,xx=i<2?span:-span,yy=i==0||i==3?-span:span;add.invoke(b,x,y,xx,yy);}
        return b;
    }
    record Res(boolean blocked,int balance,boolean cacheVisible,int cached){}
    static Res battle(World w,int seed,boolean fail)throws Exception{
        var r=new Random(seed);var sh=w.t(S);Object actor=obj(sh),target=obj(sh),one=obj(sh),far=obj(sh),fighter=obj(sh);
        Object firstB=bounds(w,9),secondB=bounds(w,4);int kind=seed&7;
        entities.clear();entities.put(actor,new Ent(0,0,0,5,null));entities.put(target,new Ent(100,0,seed*3,4,kind==2?null:secondB));entities.put(one,new Ent(30+r.nextFloat()*8,kind==0?110:kind==4?15:0,r.nextFloat()*360f,28,firstB));entities.put(far,new Ent(155,23,0,10,null));entities.put(fighter,new Ent(15,0,0,20,null));entities.get(fighter).fighter=true;
        if((seed&24)==8)entities.get(one).shield=ON;else if((seed&24)==16)entities.get(one).shield=OFF;
        if((seed&56)==24){entities.get(one).slot=ON;entities.get(one).parent=far;}if((seed&56)==32){entities.get(actor).parent=far;entities.get(one).parent=far;}
        if(kind==5)entities.get(one).targetable=true;if(kind==5)entities.get(one).hulk=false;if(kind==6)entities.get(one).parent=actor;
        input=kind==1?List.of():kind==7?List.of(far,one,fighter,actor):List.of(fighter,far,one);var c=w.t(H);var cache=field(c,sym("new","Ò00000"));cache.set(null,null);
        var go=Arrays.stream(c.getDeclaredMethods()).filter(m->m.getName().equals(sym("super","o00000"))&&m.getParameterCount()==5&&m.getParameterTypes()[0]==sh&&m.getParameterTypes()[2]==Vector2f.class&&m.getParameterTypes()[4]==boolean.class).findFirst().orElseThrow();
        // Hold a public SegmentAPI point reference across the real LOS call, no bounds update before reading it.
        var seg=((List)field(firstB.getClass(),"segments").get(firstB)).get(0);var point=(Vector2f)field(seg.getClass(),"p1").get(seg);float ox=point.x,oy=point.y;
        prof=minDepth=0;bad=fail?new IllegalArgumentException("same-throw"):null;boolean blocked=false;
        try{blocked=(boolean)go.invoke(null,actor,target,new Vector2f(),new Vector2f(100,0),(seed&8)!=0);if(fail)throw new AssertionError("didn't throw");}
        catch(InvocationTargetException e){if(!fail||e.getCause()!=bad)throw e;}finally{bad=null;}
        ck(minDepth==0,"no profiler underflow");return new Res(blocked,prof,ox!=point.x||oy!=point.y,((List)cache.get(null)).size());
    }
    static void geometry()throws Exception{
        var w0=worldLos(false);var w=worldLos(true);
        var util=w.t(U);String un=sym("o00000","super");var c=Vector2f.class;var point=util.getMethod(un,c,c,c);var hit=util.getMethod(un,c,c,c,c);var r=new Random(305419896);
        var h=w.t(H);var b=w.t(B);var near=meth(h,"$ctLosNear",c,c,b);var rawNear=meth(h,sym("super","o00000"),c,c,b);
        var actualP=meth(h,"$ctLosPoint",c,c,c);int hitN=0,pointN=0,rawNanDiff=0;
        for(int i=0;i<40000;i++){float[] a=new float[8];for(int j=0;j<8;j++)a[j]=r.nextFloat()*2000f-1000f;
            switch(i%11){case 0:a[2]=a[0];a[3]=a[1];break;case 1:a[4]=a[2];a[5]=a[3];break;case 2:a[7]=a[5]=a[3]=a[1];break;case 3:a[4]=Float.NaN;break;case 4:a[7]=Float.POSITIVE_INFINITY;break;case 5:a[4]=-0.0f;a[2]=a[0]=a[6]=0f;break;case 6:for(int j=0;j<8;j++)a[j]=Float.intBitsToFloat(r.nextInt());}
            var v=new Vector2f[]{new Vector2f(a[0],a[1]),new Vector2f(a[2],a[3]),new Vector2f(a[4],a[5]),new Vector2f(a[6],a[7])};
            float ref=(float)point.invoke(null,v[0],v[1],v[2]),out=LosGeometryFast.point(a[0],a[1],a[2],a[3],a[4],a[5]);ck(rawbits(ref)==rawbits(out)||Float.isNaN(ref)&&Float.isNaN(out),"point differential "+i);
            float actual=(float)actualP.invoke(null,v[0],v[1],v[2]);if(rawbits(ref)!=rawbits(actual)){ck(Float.isNaN(ref)&&Float.isNaN(actual),"injected raw point "+i);rawNanDiff++;}
            var vec=(Vector2f)hit.invoke(null,(Object[])v);long out2=LosGeometryFast.hit(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7]);
            ck(vec==null?out2==LosGeometryFast.NO_HIT:LosGeometryFast.pack(vec.x,vec.y)==out2,"intersection differential "+i);if(vec!=null)hitN++;pointN++;
        }
        for(int i=0;i<600;i++){float span=r.nextFloat()*20,angle=r.nextFloat()*720-360;var location=new Vector2f(r.nextFloat()*10,r.nextFloat()*20);
            var box=bounds(w,span);var privateCopy=bounds(w,span);box.getClass().getMethod("rotateAndTranslate",float.class,c).invoke(box,angle,location);
            var a=new Vector2f(-25,r.nextFloat()*20);var z=new Vector2f(25,r.nextFloat()*20);var v=(Vector2f)rawNear.invoke(null,a,z,box);long f=(long)near.invoke(null,a,z,box);ck(v==null?f==LosGeometryFast.NO_HIT:LosGeometryFast.pack(v.x,v.y)==f,"transformed nearest "+i);
            float cos=(float)Math.cos(Math.toRadians(angle)),sin=(float)Math.sin(Math.toRadians(angle)),min=Float.MAX_VALUE;long packed=LosGeometryFast.NO_HIT;
            var originals=(List<?>)field(b,"origSegments").get(privateCopy);var live=(List<?>)field(b,"segments").get(privateCopy);
            for(int index=0;index<originals.size();index++){
                var sg=originals.get(index);var sc=sg.getClass();var published=((Vector2f)field(sc,"p1").get(live.get(index)));float px=published.x,py=published.y;
                long hh=LosGeometryFast.rawSegmentHit(a.x,a.y,z.x,z.y,field(sc,"x1").getFloat(sg),field(sc,"y1").getFloat(sg),field(sc,"x2").getFloat(sg),field(sc,"y2").getFloat(sg),cos,sin,location.x,location.y);
                ck(rawbits(published.x)==rawbits(px)&&rawbits(published.y)==rawbits(py),"unmutated detached point");
                if(hh!=LosGeometryFast.NO_HIT){float dx=a.x-LosGeometryFast.x(hh),dy=a.y-LosGeometryFast.y(hh),dd=dx*dx+dy*dy;if(dd<min){min=dd;packed=hh;}}
            }
            ck(packed==f,"read-only origSegments vs real two-stage rotation/nearest "+i);}
        int visible=0,early=0;for(int i=0;i<128;i++){var old=battle(w0,i,false);var now=battle(w,i,false);
            ck(now.balance()==0&&old.blocked()==now.blocked()&&old.cacheVisible()==now.cacheVisible()&&old.cached()==now.cached(),"actual LOS "+i+" "+old+" "+now);
            if(old.cacheVisible())visible++;if(old.balance()!=0)early++;}
        ck(visible!=0&&early!=0,"observable public bounds + legacy profiler leak");ck(battle(w,3,true).balance()==0,"exception unwind");
        System.out.println("PASS Route1A actual utilities point="+pointN+" (finite/signed-zero raw; NaN-output payload variant count="+rawNanDiff+"), selected hits="+hitN+" raw; rotated closest=600, detached read-only raw segment comparisons=2400; real LOS=128, public-cache witnesses="+visible+", original early-pop deficits="+early+", patched imbalance=0, exception identity PASS");
    }
    static void memo()throws Exception{
        var basePatch=Wave4Ai.patches().stream().filter(x->x.id().equals("ai-threat-memo")).findFirst().orElseThrow();
        var props=new Properties();
        byte[] rawD=raw(D),baseBytes=new PatchEngine(new Config(props),List.of(basePatch)).transform(parent,D,null,null,rawD);
        ck(baseBytes!=null,"base memo transform");var w=world(true);var oracle=world(false);System.setProperty("combatturbo.test.route1a.memo","true");try{threat(oracle,w);}finally{System.clearProperty("combatturbo.test.route1a.memo");}
        var k=w.t(S);var d=w.t(D);var rec=w.t(O);var m=newMemo(d,k,rec,rc,true,false);Object owner=obj(d);var keys=new Object[1000];var map=new HashMap<>();var out=rec.getConstructor().newInstance();
        // Force an occupied home bucket. A user Map can clear during put.isEmpty()
        // between the lease check and store: vanilla still stores in the new table.
        for(ThreatMemo probe:List.of(newMemo(d,k,rec,rc,false,false),newMemo(d,k,rec,rc,true,false))){
            Object first=obj(k),other;int h0=System.identityHashCode(first);int b0=(h0^(h0>>>16))&31;
            do{other=obj(k);int hh=System.identityHashCode(other);if(((hh^(hh>>>16))&31)==b0)break;}while(true);
            var plain=new HashMap<>();ck(probe.begin(owner,first,out,plain)==1,"collision first");probe.put(plain,first,out);probe.end(1,out);
            ck(probe.begin(owner,other,out,plain)==1,"collision displaced");
            Map reentrant=new HashMap(){boolean used;public boolean isEmpty(){if(!used){used=true;probe.clear(plain);}return true;}};
            probe.put(reentrant,other,out);probe.end(1,out);ck(probe.begin(owner,other,out,plain)==0,"reentrant clear recomputes displaced slot");
            probe.clear(plain);Object third=obj(k),alt=rec.getConstructor().newInstance();ck(probe.begin(owner,other,out,plain)==1,"outer lease");
            Map replace=new HashMap(){public boolean isEmpty(){probe.end(1,out);ck(probe.begin(owner,third,alt,plain)==1,"inner lease");return true;}};
            probe.put(replace,other,out);probe.put(plain,third,alt);probe.end(1,alt);ck(probe.begin(owner,other,out,plain)==0&&probe.begin(owner,third,out,plain)==0,"replaced lease/outer store");
        }
        for(int i=0;i<keys.length;i++){keys[i]=obj(k);ck(m.begin(owner,keys[i],out,map)==1,"unique lease");m.put(map,keys[i],out);m.put(map,keys[i],out);m.end(1,out);}
        for(var key:keys)ck(m.begin(owner,key,out,map)==0,"rehash hit");
        var entrant=new CountDownLatch(1);var attempted=new CountDownLatch(1);var escaped=new AtomicBoolean();
        var pool=Executors.newSingleThreadExecutor();try{
            var task=pool.submit(()->{entrant.await();attempted.countDown();m.clear(map);escaped.set(true);return 0;});
            Map blocked=new HashMap(){@Override public boolean isEmpty(){entrant.countDown();try{if(!attempted.await(5,TimeUnit.SECONDS))throw new AssertionError();long until=System.nanoTime()+5_000_000_000L;while(!fieldUnchecked(m,"shared")){if(System.nanoTime()>until)throw new AssertionError("no transferable bias");Thread.onSpinWait();}ck(!escaped.get(),"foreign entered too early");m.detach(out);throw SENTINEL;}catch(InterruptedException ex){throw new RuntimeException(ex);}}};
            try{m.begin(owner,keys[0],out,blocked);throw new AssertionError();}catch(RuntimeException e){ck(e==SENTINEL,"callback exception identity");}
            task.get(5,TimeUnit.SECONDS);ck(escaped.get()&&!fieldUnchecked(m,"active"),"finally released + permanent shared handoff");ck(m.begin(owner,keys[42],out,map)==1,"clear published");m.end(1,out);
        }finally{pool.shutdownNow();}
        ThreatMemo defR=ThreatMemo.createDefault(d,k,rec,rc);ck(defR.isSkipLookup(),"default skipLookup must be true");Map defRM=new HashMap();ck(defR.begin(owner,keys[0],out,defRM)==ThreatMemo.LEASE_SKIP_LOOKUP,"default clean bypass");defR.put(defRM,keys[0],out);ck(defRM.isEmpty(),"default put skips vanillaMap");defRM.put(keys[0],rec.getConstructor().newInstance());ck(defR.begin(owner,keys[0],out,defRM)==ThreatMemo.LEASE_HIT,"default dirty map hit");
        System.out.println("PASS Route1A memo: 1000 keys/repeated store/resize, reentrant clear/replaced lease during store, active owner + worker race, reentrant callback while revoked, exception wake + cleared state visible + default skipLookup=true contract");
    }
    static boolean fieldUnchecked(Object o,String n){try{return field(o.getClass(),n).getBoolean(o);}catch(Exception e){throw new AssertionError(e);}}
    public static void main(String[] a)throws Exception{memo();}
}
