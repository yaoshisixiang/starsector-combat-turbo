package io.combatturbo.agent.ai;

import java.lang.reflect.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import io.combatturbo.agent.VersionProfile;
import java.util.ArrayList;
import java.util.HashMap;

/** Reviewed raw fields only: no speculative game getter, listener or plugin is called.
 * Actor admission is necessary but not sufficient for whole-ship AI execution. */
public final class DualLaneGate {
    static final String C="com.fs.starfarer.combat.", SHIP=C+"entities.Ship", BASIC=C+"ai.BasicShipAI", FIGHTER=C+"ai.FighterAI";
    // Version-specific Weapon interface and the reviewed non-abstract stock implementations
    // enumerated from the RC8/RC10 starfarer_obf.jar class headers (4 per version). No mod names.
    static final String WEAPON8=C+"systems.o00O", WEAPON10=C+"systems.Q";
    static final java.util.Set<String> STOCK_WEAPONS8=java.util.Set.of(
        C+"ai.oOoO", C+"entities.ship.A.if", C+"entities.ship.A.oOoO", C+"entities.ship.A.return");
    static final java.util.Set<String> STOCK_WEAPONS10=java.util.Set.of(
        C+"ai.null", C+"entities.ship.oOOO.F", C+"entities.ship.oOOO.O0oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO", C+"entities.ship.oOOO.void");
    // Full names are javac constants, never assembled inside the per-actor walk.
    private static final String LISTENER8=C+"O", LISTENER10=C+"while",
        MOTE8=C+"ai.system.b", MOTE10=C+"ai.system.c",
        TEMP8=C+"ai.system.X", TEMP10=C+"ai.system.o0Oo",
        DRONE8=C+"ai.system.oO0o", DRONE10=C+"ai.system.dosuper",
        BAY8=C+"entities.ship.A.C", BAY10=C+"entities.ship.oOOO.C",
        EVAL8=C+"ai.ooOO", EVAL10=C+"ai.Object",
        GUN8=C+"ai.private", GUN10=C+"ai.O00O",
        TIME8=C+"entities.ship.o0OO", TIME10=C+"entities.ship.E";
    private static final ClassValue<VersionProfile> PROFILES=new ClassValue<>(){
        @Override protected VersionProfile computeValue(Class<?> type){
            return VersionProfile.detect(type.getClassLoader());
        }
    };
    static boolean rc10(Object o){return PROFILES.get(o.getClass()).isRc10();}
    static String profile(Object o,String rc8,String rc10){return rc10(o)?rc10:rc8;}
    private static String listener(Object o){return profile(o,LISTENER8,LISTENER10);}
    private static final ClassValue<HashMap<String,Field>> FIELDS=new ClassValue<>(){
        @Override protected HashMap<String,Field> computeValue(Class<?> c){
            var out=new HashMap<String,Field>();for(Class<?> k=c;k!=null&&k!=Object.class;k=k.getSuperclass())
                for(Field f:k.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.trySetAccessible())out.putIfAbsent(f.getName(),f);
            return out;
        }
    };
    static Field field(Object a,String name) throws NoSuchFieldException{
        Class<?> type=a.getClass();
        var slots=StockFields.INDEX.get(type);
        if(slots!=StockFields.OTHER){
            Field f=slots.get(name);
            if(f!=null&&(f.getName().equals(name)||frWingMembers(type,name,f)))return f;
        }else{
            var fields=FIELDS.get(type);
            Field f=fields.get(name);
            if(f!=null)return f; // Never override an exact generic lookup.
            if(name.equals("new.super")&&type.getName().equals(C+"ai.M")){
                Field alias=fields.get("new_super");
                if(alias!=null&&frWingMembers(type,name,alias))return alias;
            }
        }
        throw new NoSuchFieldException(name);
    }
    private static boolean frWingMembers(Class<?> type,String name,Field f){
        return name.equals("new.super")&&type.getName().equals(C+"ai.M")&&f.getDeclaringClass()==type
            &&f.getName().equals("new_super")&&f.getType()==java.util.List.class;
    }
    static Object get(Object a,String f)throws ReflectiveOperationException{return field(a,f).get(a);}
    static boolean exact(Object o,String name){return o!=null && o.getClass().getClassLoader()==ClassLoader.getSystemClassLoader() && name.equals(o.getClass().getName());}
    private static boolean from(Object a, Class<?> anchor){
        var src=anchor.getProtectionDomain().getCodeSource();
        return a!=null&&src!=null&&a.getClass().getClassLoader()==anchor.getClassLoader()
            &&src.equals(a.getClass().getProtectionDomain().getCodeSource());
    }
    private static final ClassValue<Field> SYSTEM_S_WEAPONS=new ClassValue<>(){@Override protected Field computeValue(Class<?> type){boolean isRc10=VersionProfile.detect(type.getClassLoader()).isRc10();String fn=isRc10?"\u00f5\u00d40000":"public.Object";try{Field f=type.getDeclaredField(fn);if(f.getType()!=java.util.List.class)return null;f.setAccessible(true);return f;}catch(ReflectiveOperationException|SecurityException failure){return null;}}};private static void appendUniqueWeapon(ArrayList<Object> out,Class<?> shipType,Object w){if(!reviewedStockWeapon(shipType,w))return;for(int i=0;i<out.size();i++)if(out.get(i)==w)return;out.add(w);}private static void collectExtraWeapons(ArrayList<Object> out,Object ship,Class<?> shipType){try{Object modules=get(ship,"modules");if(modules instanceof java.util.List<?> ml){for(int i=0;i<ml.size();i++)appendUniqueWeapon(out,shipType,ml.get(i));}}catch(ReflectiveOperationException|RuntimeException ignored){}collectSystemWeapons(out,ship,shipType,"system");collectSystemWeapons(out,ship,shipType,"phaseCloak");collectSystemWeapons(out,ship,shipType,"travelDrive");}private static void collectSystemWeapons(ArrayList<Object> out,Object ship,Class<?> shipType,String slot){try{Object sys=get(ship,slot);if(sys==null||!exact(sys,C+"systems.S"))return;Field f=SYSTEM_S_WEAPONS.get(sys.getClass());if(f==null)return;Object sw=f.get(sys);if(sw instanceof java.util.List<?> wl){for(int i=0;i<wl.size();i++)appendUniqueWeapon(out,shipType,wl.get(i));}}catch(ReflectiveOperationException|RuntimeException ignored){}}private static final ClassValue<Class<?>> WEAPON_INTERFACE=new ClassValue<>(){
        @Override protected Class<?> computeValue(Class<?> shipType){
            VersionProfile version=PROFILES.get(shipType);
            if(version==VersionProfile.UNKNOWN)return null;
            ClassLoader cl=shipType.getClassLoader();
            try{
                Class<?> itf=Class.forName(version.isRc10()?WEAPON10:WEAPON8,false,cl);
                return itf.isInterface()&&itf.getClassLoader()==cl?itf:null;
            }catch(ClassNotFoundException|LinkageError failure){return null;}
        }
    };
    /** Reviewed stock weapon only: the version's Weapon interface, same loader/CodeSource as the
     * exact stock ship, and one of the enumerated concrete stock implementations. */
    static boolean reviewedStockWeapon(Class<?> shipType,Object weapon){
        if(shipType==null||weapon==null)return false;
        Class<?> itf=WEAPON_INTERFACE.get(shipType);
        if(itf==null||!itf.isInstance(weapon)||!from(weapon,shipType))return false;
        VersionProfile version=PROFILES.get(shipType);
        java.util.Set<String> reviewed=version==VersionProfile.RC10?STOCK_WEAPONS10
            :version==VersionProfile.RC8?STOCK_WEAPONS8:null;
        return reviewed!=null&&reviewed.contains(weapon.getClass().getName());
    }
    private static final String API="com.fs.starfarer.api.", REPO="com.fs.util.container.repo.ObjectRepository";
    // Shared with ShipWeaponSummaryRuntime.configure(...): exactly the 3 stock range listeners, no mod names.
    static final java.util.Set<String> STOCK_RANGE_LISTENERS=java.util.Set.of(
        API+"impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",
        API+"impl.hullmods.EnergyBoltCoherer$EnergyBoltCohererRangeModifier",
        API+"impl.hullmods.HighScatterAmp$HighScatterAmpRangeMod");
    private static final String[] RANGE_LISTENER_IFACES={
        API+"combat.listeners.WeaponRangeModifier",
        API+"combat.listeners.WeaponBaseRangeModifier",
        API+"combat.listeners.WeaponOPCostModifier",
        API+"combat.listeners.FighterOPCostModifier"
    };
    private static final ClassValue<Class<?>> FLAG_ANCHOR=new ClassValue<>(){
        protected Class<?> computeValue(Class<?> ship){try{return Class.forName(API+"combat.ShipwideAIFlags",false,ship.getClassLoader());}
            catch(ClassNotFoundException e){throw new IllegalStateException(e);}}
    };
    private static final ClassValue<Class<?>[]> AI_LISTENER_IFACES=new ClassValue<>(){
        protected Class<?>[] computeValue(Class<?> ship){
            ClassLoader cl=ship.getClassLoader();
            Class<?>[] out=new Class<?>[RANGE_LISTENER_IFACES.length];
            for(int i=0;i<RANGE_LISTENER_IFACES.length;i++){
                try{out[i]=Class.forName(RANGE_LISTENER_IFACES[i],false,cl);}
                catch(ClassNotFoundException e){return null;}
            }
            return out;
        }
    };
    static boolean safeListeners(Object ship,Object lm)throws ReflectiveOperationException{
        return safeListeners(ship,lm,null);
    }
    static final class Why{
        String reason; Object sample;
        boolean reject(String key,Object who){reason=key;sample=who;return false;}
        void clear(){reason=null;sample=null;}
    }
    static boolean safeListeners(Object ship,Object lm,Why why)throws ReflectiveOperationException{
        if(lm==null)return true;
        if(!exact(lm,listener(ship)))return why!=null&&why.reject("basic_listeners",lm);
        Object repo=get(lm,profile(ship,"super","o00000"));
        if(repo==null)return true;
        if(!exact(repo,REPO))return why!=null&&why.reject("basic_listeners",repo);
        Object rawSet=get(repo,"forFastContains");
        if(rawSet==null||rawSet.getClass()!=java.util.HashSet.class)return why!=null&&why.reject("basic_listeners",rawSet);
        var set=(java.util.HashSet<?>)rawSet;
        if(set.isEmpty())return true;
        Class<?>[] ifaces=AI_LISTENER_IFACES.get(ship.getClass());
        if(ifaces==null)return why!=null&&why.reject("basic_listeners",lm);
        Class<?> anchor=FLAG_ANCHOR.get(ship.getClass());
        for(Object item:set){
            if(item==null)continue;
            boolean aiReachable=false;
            for(Class<?> iface:ifaces){
                if(iface.isInstance(item)){aiReachable=true;break;}
            }
            if(!aiReachable)continue;
            if(!STOCK_RANGE_LISTENERS.contains(item.getClass().getName())||!from(item,anchor))return why!=null&&why.reject("basic_listeners",item);
        }
        return true;
    }
    // Per-ship listener classification (Wave 4 isolation). Any non-stock item that is
    // reachable through one of the four listened interfaces is reported here; the
    // runtime decides whether range-only ships can be frozen or must stay SAFE.
    static final int LISTEN_RANGE=1, LISTEN_OP=2, LISTEN_UNSAFE=4;
    // Bucket bits for the range listener interfaces: 1 = WeaponBaseRangeModifier (ifaces[1]),
    // 2 = WeaponRangeModifier (ifaces[0]). Any non-stock range listener records its bucket even
    // when the same item also implements an OP interface (mixed ship must still be frozen as a receiver).
    static final int BUCKET_BASE_RANGE=1, BUCKET_RANGE=2;
    static final class ListenerScan{
        final int kinds,buckets;
        ListenerScan(int kinds,int buckets){this.kinds=kinds;this.buckets=buckets;}
    }
    private static final ListenerScan NO_LISTENERS=new ListenerScan(0,0);
    private static final ListenerScan UNSAFE_LISTENERS=new ListenerScan(LISTEN_UNSAFE,LISTEN_UNSAFE);
    static ListenerScan scanListeners(Object ship,Object lm)throws ReflectiveOperationException{
        if(lm==null)return NO_LISTENERS;
        if(!exact(lm,listener(ship)))return UNSAFE_LISTENERS;
        Object repo=get(lm,profile(ship,"super","o00000"));
        if(repo==null)return UNSAFE_LISTENERS;
        if(!exact(repo,REPO))return UNSAFE_LISTENERS;
        Object rawSet=get(repo,"forFastContains");
        if(rawSet==null||rawSet.getClass()!=java.util.HashSet.class)return UNSAFE_LISTENERS;
        var set=(java.util.HashSet<?>)rawSet;
        if(set.isEmpty())return NO_LISTENERS;
        Class<?>[] ifaces=AI_LISTENER_IFACES.get(ship.getClass());
        if(ifaces==null)return UNSAFE_LISTENERS;
        Class<?> anchor=FLAG_ANCHOR.get(ship.getClass());
        int kinds=0,buckets=0;
        for(Object item:set){
            if(item==null)continue;
            boolean range=ifaces[0].isInstance(item)||ifaces[1].isInstance(item);
            boolean op=ifaces[2].isInstance(item)||ifaces[3].isInstance(item);
            if(!range&&!op)continue;
            boolean stock=STOCK_RANGE_LISTENERS.contains(item.getClass().getName())&&from(item,anchor);
            if(op)kinds|=LISTEN_OP; // none of the 3 stock range listeners implements an OP interface
            if(range&&!stock){
                kinds|=LISTEN_RANGE;
                if(ifaces[1].isInstance(item))buckets|=BUCKET_BASE_RANGE;
                if(ifaces[0].isInstance(item))buckets|=BUCKET_RANGE;
            }
        }
        return new ListenerScan(kinds,buckets);
    }
    static int listenerKinds(Object ship,Object lm)throws ReflectiveOperationException{
        return scanListeners(ship,lm).kinds;
    }
    static int listenerBuckets(Object ship,Object lm)throws ReflectiveOperationException{
        return scanListeners(ship,lm).buckets;
    }
    /** Raw read of exact WeaponGroup.weapons; used only on owner thread before the wave. */
    static ArrayList<Object> freezeWeapons(Object ship)throws ReflectiveOperationException{ArrayList<Object> out=freezeGroupWeapons(ship);collectExtraWeapons(out,ship,ship.getClass());return out;}private static ArrayList<Object> freezeGroupWeapons(Object ship)throws ReflectiveOperationException{
        if(!exact(ship,SHIP))throw new IllegalStateException("freezeWeapons: exact Ship required");
        ArrayList<Object> out=new ArrayList<>();
        Object groups=get(ship,"groups");
        if(groups==null||groups.getClass()!=ArrayList.class)
            throw new IllegalStateException("freezeWeapons: groups must be a non-null ArrayList");
        var list=(ArrayList<?>)groups;
        Class<?> shipType=ship.getClass();
        for(int i=0;i<list.size();i++){
            Object g=list.get(i);
            if(!exact(g,C+"systems.WeaponGroup"))
                throw new IllegalStateException("freezeWeapons: non-exact WeaponGroup");
            Object weapons=get(g,"weapons");
            if(!(weapons instanceof java.util.List<?> wl))
                throw new IllegalStateException("freezeWeapons: weapons must be a List");
            for(Object w:wl){
                if(!reviewedStockWeapon(shipType,w))
                    throw new IllegalStateException("freezeWeapons: invalid weapon element");
                out.add(w);
            }
        }
        return out;
    }
    // RC8 permits obfuscated fields with overlapping names and different descriptors.
    private static final class TypedFields extends HashMap<String,HashMap<String,HashMap<String,Field>>> {}
    private static final ClassValue<TypedFields> TYPED=new ClassValue<>(){
        protected TypedFields computeValue(Class<?> c){
            var index=new TypedFields();
            for(Class<?> k=c;k!=null&&k!=Object.class;k=k.getSuperclass()){
                for(Field f:k.getDeclaredFields()){
                    if(Modifier.isStatic(f.getModifiers())||!f.trySetAccessible())continue;
                    index.computeIfAbsent(k.getName(),unused->new HashMap<>())
                        .computeIfAbsent(f.getName(),unused->new HashMap<>()).put(f.getType().getName(),f);
                }
            }
            return index;
        }
    };
    static Object typed(Object o,String owner,String name,String type)throws ReflectiveOperationException{
        var slots=StockFields.INDEX.get(o.getClass());
        if(slots!=StockFields.OTHER){
            Field known=slots.get(name);
            if(known!=null&&known.getName().equals(name)&&known.getDeclaringClass().getName().equals(owner)&&known.getType().getName().equals(type))
                return known.get(o);
            throw fieldMissing(owner,name,type);
        }
        var names=TYPED.get(o.getClass()).get(owner);
        var types=names==null?null:names.get(name);
        var f=types==null?null:types.get(type);
        if(f==null)throw new NoSuchFieldException(owner+"."+name+":"+type);
        return f.get(o);
    }
    private static NoSuchFieldException fieldMissing(String owner,String name,String type){
        return new NoSuchFieldException(owner+"."+name+":"+type);
    }
    static boolean stockScript(Object script,Object ship){
        boolean result=script==null || script.getClass().getName().startsWith("com.fs.starfarer.")
            &&!script.getClass().getName().equals(API+"impl.combat.MoteControlScript")
            &&(from(script,ship.getClass())||from(script,FLAG_ANCHOR.get(ship.getClass())))
            ||PureSystemScriptMode.ENABLED&&PureSystemScriptObserver.isProvenPure(script.getClass());
        if(ParallelAiRuntime.SHADOW&&script!=null)ShadowDiag.noteScript(script.getClass(),result);
        return result;
    }
    /**
     * Independent gate for this ship's own ShipSystemStatsScript (raw system field).
     * A non-stock/inaccessible stats script rejects the actor outright; deferral of the
     * systemAI wrapper does not replace this premise.
     */
    static boolean systemStatsOk(Object ship, Why why)throws ReflectiveOperationException{
        Object system=get(ship,"system");
        if(system==null)return true;
        if(!from(system,ship.getClass())||!system.getClass().getName().startsWith(C+"systems."))
            return why!=null&&why.reject("basic_systemAI",system);
        Object script=typed(system,C+"systems.F","\u00f800000",API+"plugins.ShipSystemStatsScript");
        return stockScript(script,ship)||why!=null&&why.reject("basic_systemAI",script);
    }
    static boolean vanillaSystemAI(Object sys, Object ship)throws ReflectiveOperationException{
        return vanillaSystemAI(sys,ship,null);
    }
    /**
     * True when a stock systemAI wrapper (do$1 / oO0O$1) carries a non-stock ShipSystemAIScript.
     * Read-only: reads the raw õõO000 field without calling getAIScript()/getScript().
     */
    static boolean canDeferSystemAi(Object sys,Object ship)throws ReflectiveOperationException{
        if(sys==null||ship==null)return false;
        String name=sys.getClass().getName();
        if(!from(sys,ship.getClass()))return false;
        if(!name.equals(profile(ship,"com.fs.starfarer.loading.specs.do$1","com.fs.starfarer.loading.specs.oO0O$1")))return false;
        Object script;
        try{
            script=typed(sys,name,"\u00f5\u00f5O000",API+"combat.ShipSystemAIScript");
        }catch(ReflectiveOperationException wrongShape){return false;}
        if(script==null)return false;
        return !stockScript(script,ship);
    }
    private static boolean vanillaSystemAI(Object sys,Object ship,Why why)throws ReflectiveOperationException{
        if(sys==null)return true;
        String name=sys.getClass().getName();
        if(!from(sys,ship.getClass())||!name.startsWith(C+"ai.system.")
            ||name.equals(profile(ship,MOTE8,MOTE10)) // MoteControl shared engine customData
            ||name.equals(profile(ship,TEMP8,TEMP10)))return why!=null&&why.reject("basic_systemAI",sys); // tempLAS mutates range modifiers on a ship visible to others
        if(!name.equals(profile(ship,DRONE8,DRONE10)))return true;
        Object provider=typed(sys,name,"\u00f8\u00f4O000",API+"impl.combat.DroneStrikeStatsAIInfoProvider");return stockScript(provider,ship)||why!=null&&why.reject("basic_systemAI",provider);
    }
    static boolean stockFlagsAI(Object ai){return exact(ai,BASIC)||exact(ai,FIGHTER)||exact(ai,C+"ai.system.drones.DroneAI");}
    private static String bayType(Object wing){return profile(wing,BAY8,BAY10);}
    static boolean cleanCarrier(Object wing)throws ReflectiveOperationException{
        if(!exact(wing,C+"ai.M"))return false;
        Object carrier=get(wing,profile(wing,"o00000","super"));
        Object bay=get(wing,profile(wing,"class","\u00d500000"));
        if(bay!=null){
            String bayType=bayType(wing);
            if(!exact(bay,bayType))return false;
            if(carrier==null)carrier=typed(bay,bayType,profile(wing,"O\u00f4\u00f4o00","\u00f60\u00f5o00"),SHIP);
        }
        if(carrier==null)return true;
        if(!exact(carrier,SHIP))return false;
        Object ai=get(carrier,"ai");
        return ai==null||exact(ai,BASIC)||exact(ai,FIGHTER);
    }
    static boolean noChildren(Object ship)throws ReflectiveOperationException{
        Object children=get(ship,"childModules");
        return !field(ship,"isShipWithModules").getBoolean(ship)&&get(ship,"stationSlot")==null
            &&(children==null||children.getClass()==ArrayList.class&&((ArrayList<?>)children).isEmpty());
    }
    /** Owner builds this summary before classifying actors. Never calls Ship/AI getters.
     * An enemy drone is the only foreign flag receiver in OO0O.super's generic target scan (pc 357-373).
     * Allied escort reads, shield AI and system-specific cross-ship readers have separate gates. */
    private static final ClassValue<Method> FLAG_LOOKUP=new ClassValue<>(){
        protected Method computeValue(Class<?> ship){
            try{return ship.getMethod("getAIFlags");}
            catch(NoSuchMethodException ex){throw new IllegalStateException(ex);}
        }
    };
    static void prewarmNonAiFlags(Object e)throws ReflectiveOperationException{
        if(exact(e,SHIP))prewarmSaved(e,get(e,"ai"));
    }
    static void prewarmSaved(Object e,Object ai)throws ReflectiveOperationException{
        if(exact(e,SHIP)&&ai==null&&!field(e,"isDrone").getBoolean(e))
            FLAG_LOOKUP.get(e.getClass()).invoke(e);
    }
    /**
     * Wave-front owner prewarm with an explicit engine. A no-AI ship's vanilla getAIFlags()
     * lazily writes CombatEngine.customData ("nonAI_SAIF_"), so under per-ship isolation the
     * custom-data map must be proven non-null before prewarming; otherwise fail closed so
     * prepare() aborts the parallel wave and falls back to the serial gate. With isolation
     * OFF, keep the old behavior exactly: skip no-AI drones and prewarm other no-AI ships.
     */
    static void prewarmSaved(Object engine,Object e,Object ai)throws ReflectiveOperationException{
        if(!exact(e,SHIP)||ai!=null)
            return;
        boolean drone=field(e,"isDrone").getBoolean(e);
        if(!Wave4IsolationRuntime.enabled()){
            if(drone)return;
            FLAG_LOOKUP.get(e.getClass()).invoke(e);
            return;
        }
        Object data;
        try{data=engine.getClass().getMethod("getCustomData").invoke(engine);}
        catch(ReflectiveOperationException|RuntimeException|LinkageError unavailable){
            throw new IllegalStateException("wave4 prewarm customData unavailable",unavailable);
        }
        if(data==null)throw new IllegalStateException("wave4 prewarm customData unavailable");
        FLAG_LOOKUP.get(e.getClass()).invoke(e);
    }
    static final class ForeignFlags {
        final java.util.HashSet<Integer> foreignOwners=new java.util.HashSet<>(), droneOwners=new java.util.HashSet<>();
        boolean unknown, foreignRangeListener;
        private Class<?> rangeSource,unknownSource;
        private final HashMap<Integer,Class<?>> sides=ParallelAiRuntime.MEASURE?new HashMap<>():null,
                drones=ParallelAiRuntime.MEASURE?new HashMap<>():null;
        private final Why rangeWhy=ParallelAiRuntime.MEASURE?new Why():null;
        void unknown(Object e){
            if(Wave4IsolationRuntime.enabled()){
                // Per-ship isolation: an unreadable ship only stays SAFE itself.
                Wave4IsolationRuntime.noteListenerKinds(e,Wave4IsolationRuntime.KIND_UNSAFE);
                return;
            }
            unknown=true;if(ParallelAiRuntime.MEASURE&&unknownSource==null)unknownSource=e.getClass();
        }
        void clear(){foreignOwners.clear();droneOwners.clear();unknown=false;foreignRangeListener=false;if(ParallelAiRuntime.MEASURE){sides.clear();drones.clear();rangeSource=unknownSource=null;rangeWhy.clear();}}
        void observe(Object e)throws ReflectiveOperationException{
            observe(e,exact(e,SHIP)?get(e,"ai"):null);
        }
        void observe(Object e,Object savedAi)throws ReflectiveOperationException{
            boolean vanilla=exact(e,SHIP);
            if(!vanilla&&!subclassShip(e))return;
            if(Wave4IsolationRuntime.enabled()){
                // Wave 4 isolation: classify listeners per ship only. Never set the
                // owner-wide foreignRangeListener / foreignOwners / droneOwners bans.
                if(!vanilla){
                    // Arbitrary Ship subclasses are unknown receiver shapes: fail closed.
                    Wave4IsolationRuntime.noteListenerKinds(e,Wave4IsolationRuntime.KIND_UNSAFE);
                    if(ParallelAiRuntime.MEASURE&&rangeSource==null)rangeSource=e.getClass();
                    return;
                }
                try{
                    Object lm=get(e,"listenerManager");
                    ListenerScan scan=scanListeners(e,lm);
                    if(scan.kinds==LISTEN_UNSAFE){
                        Wave4IsolationRuntime.noteListenerKinds(e,Wave4IsolationRuntime.KIND_UNSAFE);
                    }else if(scan.kinds!=0||scan.buckets!=0){
                        Wave4IsolationRuntime.noteListenerKinds(e,scan.kinds,scan.buckets);
                    }
                    if(ParallelAiRuntime.MEASURE&&(scan.kinds!=0||scan.buckets!=0)&&rangeSource==null)rangeSource=e.getClass();
                }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
                    Wave4IsolationRuntime.noteListenerKinds(e,Wave4IsolationRuntime.KIND_UNSAFE);
                    if(ParallelAiRuntime.MEASURE&&rangeSource==null)rangeSource=e.getClass();
                }
                return;
            }
            Object lm;
            if(vanilla){
                lm=get(e,"listenerManager");
            }else{
                if(!inherited(e,"getListenerManager")||!inherited(e,"getListeners")||!inherited(e,"hasListenerOfClass")){
                    if(ParallelAiRuntime.MEASURE&&!foreignRangeListener)rangeSource=e.getClass();foreignRangeListener=true;lm=null;
                }else{
                    lm=typed(e,SHIP,"listenerManager",listener(e));
                }
            }
            if(!foreignRangeListener&&!safeListeners(e,lm,rangeWhy)){
                foreignRangeListener=true;if(ParallelAiRuntime.MEASURE){rangeSource=rangeWhy.sample==null?e.getClass():rangeWhy.sample.getClass();rangeWhy.clear();}
            }
            Object ai;boolean drone;int side;
            if(vanilla){
                ai=savedAi;if(stockFlagsAI(ai))return;
                drone=field(e,"isDrone").getBoolean(e);side=field(e,"owner").getInt(e);
            }else{
                // For inherited RC8 methods do not read possibly shadowing subclass fields.
                // A custom getAI/flags body remains unsafe even if the raw ai looks stock.
                if(!inherited(e,"isDrone")||!inherited(e,"getOwner")){unknown(e);return;}
                ai=typed(e,C+"entities.BaseEntity","ai",C+"ai.AI");
                if(inherited(e,"getAI")&&inherited(e,"getAIFlags")&&stockFlagsAI(ai))return;
                drone=(Boolean)typed(e,SHIP,"isDrone","boolean");
                side=(Integer)typed(e,C+"entities.BaseEntity","owner","int");
            }
            // Exact non-drone/no-AI ships do not execute a worker AI callback.
            // The stock fallback is canonicalized under the shared map monitor;
            // any stock flag mutation still enters the per-wave flag snapshot guard.
            if(vanilla&&ai==null&&!drone)return;
            foreignOwners.add(side);
            if(drone)droneOwners.add(side);
            if(ParallelAiRuntime.MEASURE){
                Class<?> source=vanilla&&ai!=null?ai.getClass():e.getClass();
                sides.putIfAbsent(side,source);if(drone)drones.putIfAbsent(side,source);
            }
        }
        private static boolean inherited(Object e,String method)throws NoSuchMethodException{
            Class<?> k=e.getClass().getMethod(method).getDeclaringClass();
            return k.getClassLoader()==ClassLoader.getSystemClassLoader()&&(k.getName().equals(SHIP)||k.getName().equals(C+"entities.BaseEntity"));
        }
        boolean permits(Object ship,Object ai)throws ReflectiveOperationException{return permits(ship,ai,null);}
        boolean permits(Object ship,Object ai,Why d)throws ReflectiveOperationException{
            if(!Wave4IsolationRuntime.enabled()){
            if(foreignRangeListener)return d!=null&&d.reject("basic_foreign_unknown",rangeSource);
            if(!unknown&&foreignOwners.isEmpty())return true;
            int side=field(ship,"owner").getInt(ship);
            if(exact(ai,BASIC)){
                if(unknown)return d!=null&&d.reject("basic_foreign_unknown",unknownSource);
                if(foreignOwners.contains(side))return d!=null&&d.reject("basic_foreign_side",sides.get(side));
                if(droneOwners.size()>1||droneOwners.size()==1&&!droneOwners.contains(side)){
                    if(d!=null)for(var entry:drones.entrySet())if(entry.getKey()!=side)return d.reject("basic_foreign_enemyDrone",entry.getValue());
                    return false;
                }
            }
            }
            Object shield=get(ai,"shieldAI");
            if(exact(shield,C+"ai.null"))return d!=null&&d.reject("basic_foreign_shieldAI",shield);
            Object sys=get(ai,"systemAI");if(sys!=null){
                String sysName=sys.getClass().getName();
                String sysPrefix=C+"ai.system.";
                if(sysName.startsWith(sysPrefix)){
                    String n=sysName.substring(sysPrefix.length());
                    if(n.equals("C")||(rc10(ship)? n.equals("supersuper")||n.equals("U")||n.equals("A")||n.startsWith("A$") : n.equals("T")||n.equals("ooOo")||n.startsWith("oOOOOO")))return d!=null&&d.reject("basic_foreign_systemAI",sys);
                }
            }
            return true;
        }
    }
    static boolean actor(Object ship,Object ai,Object player,Object shuttle)throws ReflectiveOperationException{return actor(ship,ai,player,shuttle,null);}
    static boolean actor(Object ship,Object ai,Object player,Object shuttle,Why d)throws ReflectiveOperationException{
        return actorSaved(ship,ai,player,shuttle,d,exact(ship,SHIP)?get(ship,"ai"):null,exact(ship,SHIP)?get(ship,"wing"):null);
    }
    static boolean actorSaved(Object ship,Object ai,Object player,Object shuttle,Why d,Object shipAi,Object shipWing)throws ReflectiveOperationException{
        if(ship==player||ship==shuttle)return d!=null&&d.reject("basic_playerOrShuttle",ship);
        if(!exact(ship,SHIP)||!exact(ai,BASIC)&&!exact(ai,FIGHTER))return d!=null&&d.reject("mod_ai",ai);
        if(ai.getClass().getProtectionDomain().getCodeSource()==null||!ai.getClass().getProtectionDomain().getCodeSource().equals(ship.getClass().getProtectionDomain().getCodeSource()))
            return d!=null&&d.reject("mod_ai",ai);
        if(!noChildren(ship))return d!=null&&d.reject("basic_children",ship);
        if(shipAi!=ai||get(ai,"ship")!=ship)return d!=null&&d.reject("basic_exception",ai);
        if(Wave4IsolationRuntime.enabled()){
            int kinds=listenerKinds(ship,get(ship,"listenerManager"));
            if(kinds!=0&&!(kinds==LISTEN_RANGE&&Wave4IsolationRuntime.willFreezeRange(ship)))
                return d!=null&&d.reject("basic_listeners",get(ship,"listenerManager"));
        }else if(!safeListeners(ship,get(ship,"listenerManager"),d))return false;
        if(get(ship,"station")!=null||field(ship,"isStation").getBoolean(ship)||field(ship,"isHulk").getBoolean(ship))return d!=null&&d.reject("basic_stationOrHulk",ship);
        if(field(ship,"phased").getBoolean(ship))return d!=null&&d.reject("basic_phased",ship);
        Object cloak=get(ship,"phaseCloak");if(cloak!=null)return d!=null&&d.reject("basic_phaseCloak",cloak);
        Object bounds=get(ship,"bounds");if(!SharedStateRuntime.canCloneBounds(bounds))return d!=null&&d.reject("basic_bounds",bounds);
        Object systemAi=get(ai,"systemAI");
        if(!systemStatsOk(ship,d))return false;
        if(!vanillaSystemAI(systemAi,ship,d)){
            if(!(exact(ai,BASIC)&&Wave4IsolationRuntime.systemAiDeferralActive()&&canDeferSystemAi(systemAi,ship)))
                return d!=null&&d.reject("basic_systemAI",systemAi);
            Wave4IsolationRuntime.markNeedsDeferredSystemAi(ship);
        }
        Object attack=get(ai,"attackAI");if(!exact(attack,C+"ai.attack.AttackAIModule"))return d!=null&&d.reject("basic_attackOrThreatOrEval",attack);
        Object threat=get(ai,"threatEvalAI");if(!exact(threat,C+"ai.D"))return d!=null&&d.reject("basic_attackOrThreatOrEval",threat);
        if(exact(ai,FIGHTER)&&(!cleanCarrier(shipWing)||shipWing==null||get(ai,"wing")!=shipWing))return d!=null&&d.reject("fighter_actor",ship);
        if(exact(ai,BASIC)){Object eval=get(ai,"eval");if(!exact(eval,profile(ship,EVAL8,EVAL10)))return d!=null&&d.reject("basic_attackOrThreatOrEval",eval);}
        Object groups=get(ship,"groups");if(groups==null||groups.getClass()!=ArrayList.class)return d!=null&&d.reject("basic_weaponGroups",groups);
        var list=(ArrayList<?>)groups;for(int i=0;i<list.size();i++){
            Object g=list.get(i);if(!exact(g,C+"systems.WeaponGroup"))return d!=null&&d.reject("basic_weaponGroups",g);
            Object ais=get(g,"ais");if(ais==null||ais.getClass()!=ArrayList.class)return d!=null&&d.reject("basic_weaponGroups",ais);
            var plugins=(ArrayList<?>)ais;for(int j=0;j<plugins.size();j++){Object p=plugins.get(j);if(p!=null&&!exact(p,profile(ship,GUN8,GUN10)))return d!=null&&d.reject("basic_weaponGroups",p);}
        }return true;
    }
    static boolean paused(Object engine)throws ReflectiveOperationException{
        return !exact(engine,C+"CombatEngine") || field(engine,"\u00f5\u00d40000").getBoolean(engine);
    }
    static boolean vanillaTime(Object ship)throws ReflectiveOperationException{
        Object stats=get(ship,"stats");
        if(!exact(stats,profile(ship,TIME8,TIME10)))return false;
        Object stat=get(stats,"\u00f5o0000");
        return exact(stat,"com.fs.starfarer.api.combat.MutableStat")
            && !field(stat,"needsRecompute").getBoolean(stat)
            && Float.floatToRawIntBits(field(stat,"modified").getFloat(stat))==Float.floatToRawIntBits(1f);
    }
    static boolean subclassShip(Object o){
        for(Class<?> type=o.getClass().getSuperclass();type!=null;type=type.getSuperclass())
            if (SHIP.equals(type.getName()))return true;
        return false;
    }
    static boolean knownList(java.util.List<?> list){
        return list.getClass()==ArrayList.class;
    }
    /** Read the stock field rather than any shadowing Ship subclass field or virtual getter. */
    static Object tryWing(Object ship){
        try{
            return typed(ship,SHIP,"wing",C+"ai.M");
        }catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){
            return null;
        }
    }
    static Object wing(Object fighterAI,Object ship)throws ReflectiveOperationException{
        Object a=get(fighterAI,"wing"), b=get(ship,"wing");
        return a==b?a:null;
    }
    static Object leader(Object wing)throws ReflectiveOperationException{return get(wing,profile(wing,"\u00d800000","void"));}
    static boolean cleanWing(Object wing)throws ReflectiveOperationException{
        return cleanWingShape(wing);
    }
    /** Exact wing shape without the old empty-returning requirement. */
    static boolean cleanWingShape(Object wing)throws ReflectiveOperationException{
        if(!exact(wing,C+"ai.M"))return false;
        Object returning=get(wing,"\u00d3O0000");
        if(returning==null||returning.getClass()!=ArrayList.class)return false;
        ArrayList<?> members=wingMembers(wing);
        if(members==null)return false;
        for(Object member:members)if(!exact(member,SHIP))return false;
        for(Object item:(ArrayList<?>)returning){
            if(item==null)return false;
            if(!exact(item,SHIP)){
                Object fighter=fighterOf(item);
                if(!exact(fighter,SHIP))return false;
            }
        }
        Object rawLeader=leader(wing);
        return rawLeader==null||exact(rawLeader,SHIP);
    }
    static ArrayList<?> wingMembers(Object wing)throws ReflectiveOperationException{
        Object members=get(wing,profile(wing,"new.super","\u00f4O0000"));
        return members!=null&&members.getClass()==ArrayList.class?(ArrayList<?>)members:null;
    }
    private static Object fighterOf(Object item){
        try{
            return get(item,"fighter");
        }catch(NoSuchFieldException missing){
            try{
                return item.getClass().getMethod("getFighter").invoke(item);
            }catch(ReflectiveOperationException|RuntimeException|LinkageError bad){
                return null;
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError bad){
            return null;
        }
    }
    /** Lane decision from the raw wing facts; anything unverified is NONE (SAFE). */
    public static int fighterLane(boolean carrierAlive,boolean shapeOk,boolean leaderMatches,boolean rawLeaderReturning,
            boolean isLeader,boolean inMembers,boolean returning){
        if(!shapeOk||!carrierAlive||!leaderMatches||rawLeaderReturning)return WaveContext.NONE;
        if(isLeader)return WaveContext.WAVE1;
        return (returning||!inMembers)?WaveContext.NONE:WaveContext.WAVE2;
    }
    private static final ClassValue<MethodHandle> IS_ALIVE=new ClassValue<>(){
        @Override protected MethodHandle computeValue(Class<?> ship){
            try{
                return MethodHandles.publicLookup()
                    .findVirtual(ship,"isAlive",MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class,Object.class));
            }catch(ReflectiveOperationException|RuntimeException ex){throw new IllegalStateException(ex);}
        }
    };
    private static final ClassValue<MethodHandle> BAY_GET_SHIP=new ClassValue<>(){
        @Override protected MethodHandle computeValue(Class<?> bay){
            try{
                return MethodHandles.publicLookup()
                    .unreflect(bay.getMethod("getShip"))
                    .asType(MethodType.methodType(Object.class,Object.class));
            }catch(ReflectiveOperationException|RuntimeException ex){throw new IllegalStateException(ex);}
        }
    };
    private static boolean shipAlive(Object ship){
        if(!exact(ship,SHIP))return false;
        try{
            return (boolean)IS_ALIVE.get(ship.getClass()).invokeExact(ship);
        }catch(Throwable failure){
            return false;
        }
    }
    /** Empty raw returning list; malformed shape fails closed. */
    static boolean returningEmpty(Object wing){
        try{
            if(!exact(wing,C+"ai.M"))return false;
            Object returning=get(wing,"\u00d3O0000");
            return returning!=null&&returning.getClass()==ArrayList.class&&((ArrayList<?>)returning).isEmpty();
        }catch(Throwable failure){
            return false;
        }
    }
    /** Pure standalone/bay carrier gate; carrierOrStandaloneOk delegates here. */
    static boolean standaloneOk(boolean shapeOk,boolean sourceOk,boolean returningEmpty,boolean leaderAlive){
        return shapeOk&&sourceOk&&returningEmpty&&leaderAlive;
    }
    static boolean carrierSourceOk(boolean bayPresent,boolean bayCarrierAlive,boolean sourceShipPresent,boolean sourceShipAlive){
        return bayPresent?bayCarrierAlive:!sourceShipPresent;
    }
    /** Parallel lane carrier gate: live bay carrier, or independent fighter with empty returning and live raw leader. */
    public static boolean carrierOrStandaloneOk(Object wing,Object rawLeader){
        try{
            if(!exact(wing,C+"ai.M"))return false;
            Object bay=get(wing,profile(wing,"class","\u00d500000"));
            if(bay!=null){
                if(!exact(bay,bayType(wing)))return false;
                Object carrier=BAY_GET_SHIP.get(bay.getClass()).invokeExact(bay);
                return standaloneOk(true,carrierSourceOk(true,shipAlive(carrier),false,false),true,true);
            }
            Object source=get(wing,profile(wing,"o00000","super"));
            boolean empty=returningEmpty(wing);
            boolean leaderAlive=rawLeader!=null&&shipAlive(rawLeader);
            return standaloneOk(true,carrierSourceOk(false,false,source!=null,false),empty,leaderAlive);
        }catch(Throwable failure){
            return false;
        }
    }
    /** Carrier alive via launch bay getShip() and Ship.isAlive(); fail-closed. */
    public static boolean carrierAlive(Object wing){
        try{
            if(!exact(wing,C+"ai.M"))return false;
            Object bay=get(wing,profile(wing,"class","\u00d500000"));
            if(!exact(bay,bayType(wing)))return false;
            Object carrier=BAY_GET_SHIP.get(bay.getClass()).invokeExact(bay);
            return shipAlive(carrier);
        }catch(Throwable failure){
            return false;
        }
    }
    /** Identity scan of the raw returning list; malformed data stays SAFE (true). */
    public static boolean isReturning(Object wing,Object ship){
        try{
            if(!exact(wing,C+"ai.M"))return true;
            Object returning=get(wing,"\u00d3O0000");
            if(returning==null||returning.getClass()!=ArrayList.class)return true;
            for(Object item:(ArrayList<?>)returning){
                if(item==null)return true;
                if(item==ship)return true;
                if(fighterOf(item)==ship)return true;
            }
        }catch(Throwable failure){
            return true;
        }
        return false;
    }
    /** Identity scan of the raw members list; malformed data returns false. */
    public static boolean inMembers(Object wing,Object ship){
        if(ship==null)return false;
        try{
            if(!exact(wing,C+"ai.M"))return false;
            Object members=get(wing,profile(wing,"new.super","\u00f4O0000"));
            if(members==null||members.getClass()!=ArrayList.class)return false;
            for(Object member:(ArrayList<?>)members)if(member==ship)return true;
        }catch(Throwable failure){
            return false;
        }
        return false;
    }
}
