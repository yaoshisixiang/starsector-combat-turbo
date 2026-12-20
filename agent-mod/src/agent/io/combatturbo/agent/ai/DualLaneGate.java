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
    private static final ClassValue<VersionProfile> PROFILES=new ClassValue<>(){
        @Override protected VersionProfile computeValue(Class<?> type){
            return VersionProfile.detect(type.getClassLoader());
        }
    };
    static boolean rc10(Object o){return PROFILES.get(o.getClass()).isRc10();}
    static String profile(Object o,String rc8,String rc10){return rc10(o)?rc10:rc8;}
    private static String listener(Object o){return C+profile(o,"O","while");}
    private static final ClassValue<HashMap<String,Field>> FIELDS=new ClassValue<>(){
        @Override protected HashMap<String,Field> computeValue(Class<?> c){
            var out=new HashMap<String,Field>();for(Class<?> k=c;k!=null&&k!=Object.class;k=k.getSuperclass())
                for(Field f:k.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.trySetAccessible())out.putIfAbsent(f.getName(),f);
            return out;
        }
    };
    static Field field(Object a,String name) throws NoSuchFieldException{
        Field f=FIELDS.get(a.getClass()).get(name);if(f==null)throw new NoSuchFieldException(name);return f;
    }
    static Object get(Object a,String f)throws ReflectiveOperationException{return field(a,f).get(a);}
    static boolean exact(Object o,String name){return o!=null && o.getClass().getClassLoader()==ClassLoader.getSystemClassLoader() && name.equals(o.getClass().getName());}
    private static boolean from(Object a, Class<?> anchor){
        var src=anchor.getProtectionDomain().getCodeSource();
        return a!=null&&src!=null&&a.getClass().getClassLoader()==anchor.getClassLoader()
            &&src.equals(a.getClass().getProtectionDomain().getCodeSource());
    }
    private static final String API="com.fs.starfarer.api.", REPO="com.fs.util.container.repo.ObjectRepository";
    private static final java.util.Set<String> STOCK_RANGE_LISTENERS=java.util.Set.of(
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
        if(lm==null)return true;
        if(!exact(lm,listener(ship)))return false;
        Object repo=get(lm,profile(ship,"super","o00000"));
        if(repo==null)return true;
        if(!exact(repo,REPO))return false;
        Object rawSet=get(repo,"forFastContains");
        if(rawSet==null||rawSet.getClass()!=java.util.HashSet.class)return false;
        var set=(java.util.HashSet<?>)rawSet;
        if(set.isEmpty())return true;
        Class<?>[] ifaces=AI_LISTENER_IFACES.get(ship.getClass());
        if(ifaces==null)return false;
        Class<?> anchor=FLAG_ANCHOR.get(ship.getClass());
        for(Object item:set){
            if(item==null)continue;
            boolean aiReachable=false;
            for(Class<?> iface:ifaces){
                if(iface.isInstance(item)){aiReachable=true;break;}
            }
            if(!aiReachable)continue;
            if(!STOCK_RANGE_LISTENERS.contains(item.getClass().getName())||!from(item,anchor))return false;
        }
        return true;
    }
    // RC8 permits obfuscated fields with overlapping names and different descriptors.
    private static final ClassValue<java.util.Map<String,Field>> TYPED=new ClassValue<>(){
        protected java.util.Map<String,Field> computeValue(Class<?> c){
            var map=new HashMap<String,Field>();
            for(Class<?> k=c;k!=null&&k!=Object.class;k=k.getSuperclass())for(Field f:k.getDeclaredFields())
                if(!Modifier.isStatic(f.getModifiers())&&f.trySetAccessible())map.put(k.getName()+"#"+f.getName()+":"+f.getType().getName(),f);
            return map;
        }
    };
    static Object typed(Object o,String owner,String name,String type)throws ReflectiveOperationException{
        var f=TYPED.get(o.getClass()).get(owner+"#"+name+":"+type);if(f==null)throw new NoSuchFieldException(owner+"."+name+":"+type);
        return f.get(o);
    }
    static boolean stockScript(Object script,Object ship){
        return script==null || script.getClass().getName().startsWith("com.fs.starfarer.")
            &&!script.getClass().getName().equals(API+"impl.combat.MoteControlScript")
            &&(from(script,ship.getClass())||from(script,FLAG_ANCHOR.get(ship.getClass())));
    }
    static boolean vanillaSystemAI(Object sys, Object ship)throws ReflectiveOperationException{
        Object system=get(ship,"system");
        if(system!=null){
            if(!from(system,ship.getClass())||!system.getClass().getName().startsWith(C+"systems."))return false;
            if(!stockScript(typed(system,C+"systems.F","\u00f800000",API+"plugins.ShipSystemStatsScript"),ship))return false;
        }
        if(sys==null)return true;
        String name=sys.getClass().getName();
        if(!from(sys,ship.getClass())||!name.startsWith(C+"ai.system.")
            ||name.equals(C+"ai.system."+profile(ship,"b","c")) // MoteControl shared engine customData
            ||name.equals(C+"ai.system."+profile(ship,"X","o0Oo")))return false; // tempLAS mutates range modifiers on a ship visible to others
        return !name.equals(C+"ai.system."+profile(ship,"oO0o","dosuper"))||stockScript(typed(sys,name,"\u00f8\u00f4O000",API+"impl.combat.DroneStrikeStatsAIInfoProvider"),ship);
    }
    static boolean stockFlagsAI(Object ai){return exact(ai,BASIC)||exact(ai,FIGHTER)||exact(ai,C+"ai.system.drones.DroneAI");}
    private static String bayType(Object wing){return C+"entities.ship."+profile(wing,"A.C","oOOO.C");}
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
        if(exact(e,SHIP)&&get(e,"ai")==null&&!field(e,"isDrone").getBoolean(e))
            FLAG_LOOKUP.get(e.getClass()).invoke(e);
    }
    static final class ForeignFlags {
        final java.util.HashSet<Integer> foreignOwners=new java.util.HashSet<>(), droneOwners=new java.util.HashSet<>();
        boolean unknown, foreignRangeListener;
        void clear(){foreignOwners.clear();droneOwners.clear();unknown=false;foreignRangeListener=false;}
        void observe(Object e)throws ReflectiveOperationException{
            boolean vanilla=exact(e,SHIP);
            if(!vanilla&&!subclassShip(e))return;
            Object lm;
            if(vanilla){
                lm=get(e,"listenerManager");
            }else{
                if(!inherited(e,"getListenerManager")||!inherited(e,"getListeners")||!inherited(e,"hasListenerOfClass")){
                    foreignRangeListener=true;lm=null;
                }else{
                    lm=typed(e,SHIP,"listenerManager",listener(e));
                }
            }
            if(!foreignRangeListener&&!safeListeners(e,lm))foreignRangeListener=true;
            Object ai;boolean drone;int side;
            if(vanilla){
                ai=get(e,"ai");if(stockFlagsAI(ai))return;
                drone=field(e,"isDrone").getBoolean(e);side=field(e,"owner").getInt(e);
            }else{
                // For inherited RC8 methods do not read possibly shadowing subclass fields.
                // A custom getAI/flags body remains unsafe even if the raw ai looks stock.
                if(!inherited(e,"isDrone")||!inherited(e,"getOwner")){unknown=true;return;}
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
        }
        private static boolean inherited(Object e,String method)throws NoSuchMethodException{
            Class<?> k=e.getClass().getMethod(method).getDeclaringClass();
            return k.getClassLoader()==ClassLoader.getSystemClassLoader()&&(k.getName().equals(SHIP)||k.getName().equals(C+"entities.BaseEntity"));
        }
        boolean permits(Object ship,Object ai)throws ReflectiveOperationException{
            if(foreignRangeListener)return false;
            if(!unknown&&foreignOwners.isEmpty())return true;
            int side=field(ship,"owner").getInt(ship);
            // A ship subclass may override the receiver checks; a fighter with a verified wing
            // still doesn't enter the BasicShipAI generic selection loop.
            if(exact(ai,BASIC)){
                if(unknown||foreignOwners.contains(side)||droneOwners.size()>1
                    ||droneOwners.size()==1&&!droneOwners.contains(side))return false;
            }
            if(exact(get(ai,"shieldAI"),C+"ai.null"))return false;
            Object sys=get(ai,"systemAI");if(sys!=null){
                String n=sys.getClass().getName().substring((C+"ai.system.").length());
                if(n.equals("C")||(rc10(ship)? n.equals("supersuper")||n.equals("U")||n.equals("A")||n.startsWith("A$") : n.equals("T")||n.equals("ooOo")||n.startsWith("oOOOOO")))return false;
            }
            return true;
        }
    }
    static boolean actor(Object ship,Object ai,Object player,Object shuttle)throws ReflectiveOperationException{
        if(ship==player||ship==shuttle||!exact(ship,SHIP)||!exact(ai,BASIC)&&!exact(ai,FIGHTER))return false;
        if(ai.getClass().getProtectionDomain().getCodeSource()==null||!ai.getClass().getProtectionDomain().getCodeSource().equals(ship.getClass().getProtectionDomain().getCodeSource()))return false;
        if(!noChildren(ship)||get(ship,"ai")!=ai||get(ai,"ship")!=ship||!safeListeners(ship,get(ship,"listenerManager"))||get(ship,"station")!=null||field(ship,"isStation").getBoolean(ship)
            ||field(ship,"isHulk").getBoolean(ship)||field(ship,"phased").getBoolean(ship)||get(ship,"phaseCloak")!=null)return false;
        // Allow stock vanilla system AI classes from the same core CodeSource; route Mod ShipSystemAIScript adapters to Safe Lane.
        if(!vanillaSystemAI(get(ai,"systemAI"),ship)||!exact(get(ai,"attackAI"),C+"ai.attack.AttackAIModule")||!exact(get(ai,"threatEvalAI"),C+"ai.D"))return false;
        if(exact(ai,FIGHTER)&&(!cleanCarrier(get(ship,"wing"))||wing(ai,ship)==null))return false;
        if(exact(ai,BASIC)&&!exact(get(ai,"eval"),C+"ai."+profile(ship,"ooOO","Object")))return false;
        Object groups=get(ship,"groups");if(groups==null||groups.getClass()!=ArrayList.class)return false;
        var list=(ArrayList<?>)groups;for(int i=0;i<list.size();i++){
            Object g=list.get(i);if(!exact(g,C+"systems.WeaponGroup"))return false;
            Object ais=get(g,"ais");if(ais==null||ais.getClass()!=ArrayList.class)return false;
            var plugins=(ArrayList<?>)ais;for(int j=0;j<plugins.size();j++){Object p=plugins.get(j);if(p!=null&&!exact(p,C+"ai."+profile(ship,"private","O00O")))return false;}
        }return true;
    }
    static boolean paused(Object engine)throws ReflectiveOperationException{
        return !exact(engine,C+"CombatEngine") || field(engine,"\u00f5\u00d40000").getBoolean(engine);
    }
    static boolean vanillaTime(Object ship)throws ReflectiveOperationException{
        Object stats=get(ship,"stats");
        if(!exact(stats,C+"entities.ship."+profile(ship,"o0OO","E")))return false;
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
