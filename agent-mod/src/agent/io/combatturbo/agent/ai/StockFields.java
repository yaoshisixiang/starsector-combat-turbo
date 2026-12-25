package io.combatturbo.agent.ai;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import io.combatturbo.agent.VersionProfile;

/** Descriptor-checked exact stock fields. No Map or descriptor-string construction in stock lookup.
 * Unknown classes continue to the caller's generic path; missing fields on known classes fail closed. */
final class StockFields {
    interface Slots {Field get(String name);}
    static final Slots OTHER=name->null;
    static final ClassValue<Slots> INDEX=new ClassValue<>(){
        protected Slots computeValue(Class<?> type){
            if(type.getClassLoader()!=ClassLoader.getSystemClassLoader())return OTHER;
            // Non-stock stubs or alternate distributions can expose the same binary names with different descriptors.
            // They keep the original generic resolver; a missing descriptor *inside* a stock jar never falls back.
            var origin=type.getProtectionDomain().getCodeSource();
            if(origin==null||origin.getLocation()==null)return OTHER;
            String path=origin.getLocation().getPath();
            if(!path.endsWith("/starfarer_obf.jar")&&!path.endsWith("/starfarer.api.jar")&&!path.endsWith("/fs.common_obf.jar"))return OTHER;
            return switch(type.getName()){
                case "com.fs.starfarer.combat.entities.Ship" -> new Ship(type);
                case "com.fs.starfarer.combat.ai.BasicShipAI" -> new Basic(type);
                case "com.fs.starfarer.combat.ai.FighterAI" -> new Fighter(type);
                case "com.fs.starfarer.combat.ai.M" -> new Wing(type);
                case "com.fs.starfarer.combat.systems.F" -> new SystemStats(type);
                case "com.fs.starfarer.combat.systems.WeaponGroup" -> new WeaponGroup(type);
                case "com.fs.starfarer.combat.CombatEngine" -> new Engine(type);
                case "com.fs.starfarer.combat.O","com.fs.starfarer.combat.while" -> new Listener(type);
                case "com.fs.starfarer.combat.entities.ship.o0OO","com.fs.starfarer.combat.entities.ship.E" -> new Time(type);
                case "com.fs.starfarer.api.combat.MutableStat" -> new Stat(type);
                case "com.fs.util.container.repo.ObjectRepository" -> new Repository(type);
                default -> {
                    Slots slots=OTHER;
                    if(type.getName().startsWith("com.fs.starfarer.combat.systems.")){
                        for(Class<?> c=type.getSuperclass();c!=null;c=c.getSuperclass()){
                            if(c.getName().equals("com.fs.starfarer.combat.systems.F")&&c.getClassLoader()==type.getClassLoader()
                                &&java.util.Objects.equals(c.getProtectionDomain().getCodeSource(),type.getProtectionDomain().getCodeSource())){
                                slots=new SystemStats(c);break;
                            }
                        }
                    }
                    yield slots;
                }};

        }
    };
    static Field find(Class<?> k,String owner,String name,String type){
        for(Class<?> c=k;c!=null;c=c.getSuperclass())if(c.getName().equals(owner)){
            for(Field f:c.getDeclaredFields())if(!Modifier.isStatic(f.getModifiers())&&f.getName().equals(name)
                &&f.getType().getName().equals(type)&&f.trySetAccessible())return f;
            break;
        }
        return null;
    }
    private static final class Ship implements Slots{
        final Field groups,modules,wing,stats,system,phaseCloak,travelDrive,phased,isDrone,isStation,isShipWithModules,childModules,stationSlot,station,isHulk,listenerManager,ai,owner,bounds;
        Ship(Class<?> type){
            boolean rc10=VersionProfile.detect(type.getClassLoader()).isRc10();
            groups=find(type,type.getName(),"groups","java.util.List");modules=find(type,type.getName(),"modules","java.util.List");
            wing=find(type,type.getName(),"wing","com.fs.starfarer.combat.ai.M");
            stats=find(type,type.getName(),"stats",rc10?"com.fs.starfarer.combat.entities.ship.E":"com.fs.starfarer.combat.entities.ship.o0OO");
            system=find(type,type.getName(),"system","com.fs.starfarer.combat.systems.F");
            phaseCloak=find(type,type.getName(),"phaseCloak","com.fs.starfarer.combat.systems.F");travelDrive=find(type,type.getName(),"travelDrive","com.fs.starfarer.combat.systems.F");
            phased=find(type,type.getName(),"phased","boolean");
            isDrone=find(type,type.getName(),"isDrone","boolean");
            isStation=find(type,type.getName(),"isStation","boolean");
            isShipWithModules=find(type,type.getName(),"isShipWithModules","boolean");
            childModules=find(type,type.getName(),"childModules","java.util.List");
            stationSlot=find(type,type.getName(),"stationSlot",rc10?"com.fs.starfarer.loading.specs.voidsuper":"com.fs.starfarer.loading.specs.nullsuper");
            station=find(type,type.getName(),"station","com.fs.starfarer.combat.entities.Ship");
            isHulk=find(type,type.getName(),"isHulk","boolean");
            listenerManager=find(type,type.getName(),"listenerManager",rc10?"com.fs.starfarer.combat.while":"com.fs.starfarer.combat.O");
            ai=find(type,"com.fs.starfarer.combat.entities.BaseEntity","ai","com.fs.starfarer.combat.ai.AI");
            owner=find(type,"com.fs.starfarer.combat.entities.BaseEntity","owner","int");
            bounds=find(type,"com.fs.starfarer.combat.entities.BaseEntity","bounds",rc10?"com.fs.starfarer.combat.E.String":"com.fs.starfarer.combat.E.o0OO");
        }
        public Field get(String name){return switch(name){
            case "groups" -> groups;case "modules" -> modules;
            case "wing" -> wing;
            case "stats" -> stats;
            case "system" -> system;
            case "phaseCloak" -> phaseCloak;case "travelDrive" -> travelDrive;
            case "phased" -> phased;
            case "isDrone" -> isDrone;
            case "isStation" -> isStation;
            case "isShipWithModules" -> isShipWithModules;
            case "childModules" -> childModules;
            case "stationSlot" -> stationSlot;
            case "station" -> station;
            case "isHulk" -> isHulk;
            case "listenerManager" -> listenerManager;
            case "ai" -> ai;
            case "owner" -> owner;
            case "bounds" -> bounds;
            default -> null;};}
    }
    private static final class Basic implements Slots{
        final Field ship,attackAI,threatEvalAI,shieldAI,systemAI,eval;
        Basic(Class<?> type){
            boolean rc10=VersionProfile.detect(type.getClassLoader()).isRc10();
            ship=find(type,type.getName(),"ship","com.fs.starfarer.combat.entities.Ship");
            attackAI=find(type,type.getName(),"attackAI","com.fs.starfarer.combat.ai.attack.AttackAIModule");
            threatEvalAI=find(type,type.getName(),"threatEvalAI","com.fs.starfarer.combat.ai.D");
            shieldAI=find(type,type.getName(),"shieldAI","com.fs.starfarer.combat.ai.F");
            systemAI=find(type,type.getName(),"systemAI","com.fs.starfarer.combat.ai.system.M");
            eval=find(type,type.getName(),"eval",rc10?"com.fs.starfarer.combat.ai.Object":"com.fs.starfarer.combat.ai.ooOO");
        }
        public Field get(String name){return switch(name){
            case "ship" -> ship;
            case "attackAI" -> attackAI;
            case "threatEvalAI" -> threatEvalAI;
            case "shieldAI" -> shieldAI;
            case "systemAI" -> systemAI;
            case "eval" -> eval;
            default -> null;};}
    }
    private static final class Fighter implements Slots{
        final Field ship,attackAI,threatEvalAI,shieldAI,systemAI,wing;
        Fighter(Class<?> type){
            ship=find(type,type.getName(),"ship","com.fs.starfarer.combat.entities.Ship");
            attackAI=find(type,type.getName(),"attackAI","com.fs.starfarer.combat.ai.attack.AttackAIModule");
            threatEvalAI=find(type,type.getName(),"threatEvalAI","com.fs.starfarer.combat.ai.D");
            shieldAI=find(type,type.getName(),"shieldAI","com.fs.starfarer.combat.ai.F");
            systemAI=find(type,type.getName(),"systemAI","com.fs.starfarer.combat.ai.system.M");
            wing=find(type,type.getName(),"wing","com.fs.starfarer.combat.ai.M");
        }
        public Field get(String name){return switch(name){
            case "ship" -> ship;
            case "attackAI" -> attackAI;
            case "threatEvalAI" -> threatEvalAI;
            case "shieldAI" -> shieldAI;
            case "systemAI" -> systemAI;
            case "wing" -> wing;
            default -> null;};}
    }
    private static final class Wing implements Slots{
        final Field slot0,slot1,slot2,slot3,slot4;
        Wing(Class<?> type){
            boolean rc10=VersionProfile.detect(type.getClassLoader()).isRc10();
            Field members=find(type,type.getName(),rc10?"\u00f4O0000":"new.super","java.util.List");
            slot0=!rc10&&members==null?find(type,type.getName(),"new_super","java.util.List"):members;
            slot1=find(type,type.getName(),rc10?"void":"\u00d800000","com.fs.starfarer.combat.entities.Ship");
            slot2=find(type,type.getName(),rc10?"\u00d500000":"class",rc10?"com.fs.starfarer.combat.entities.ship.oOOO.C":"com.fs.starfarer.combat.entities.ship.A.C");
            slot3=find(type,type.getName(),rc10?"super":"o00000","com.fs.starfarer.combat.entities.Ship");
            slot4=find(type,type.getName(),"\u00d3O0000","java.util.List");
        }
        public Field get(String name){return switch(name){
            case "new.super","\u00f4O0000" -> slot0;
            case "\u00d800000","void" -> slot1;
            case "class","\u00d500000" -> slot2;
            case "o00000","super" -> slot3;
            case "\u00d3O0000" -> slot4;
            default -> null;};}
    }
    private static final class SystemStats implements Slots{
        final Field slot0;
        SystemStats(Class<?> type){
            slot0=find(type,type.getName(),"\u00f800000","com.fs.starfarer.api.plugins.ShipSystemStatsScript");
        }
        public Field get(String name){return switch(name){
            case "\u00f800000" -> slot0;
            default -> null;};}
    }
    private static final class WeaponGroup implements Slots{
        final Field weapons,ais;
        WeaponGroup(Class<?> type){
            weapons=find(type,type.getName(),"weapons","java.util.List");
            ais=find(type,type.getName(),"ais","java.util.List");
        }
        public Field get(String name){return switch(name){
            case "weapons" -> weapons;
            case "ais" -> ais;
            default -> null;};}
    }
    private static final class Engine implements Slots{
        final Field slot0;
        Engine(Class<?> type){
            slot0=find(type,type.getName(),"\u00f5\u00d40000","boolean");
        }
        public Field get(String name){return switch(name){
            case "\u00f5\u00d40000" -> slot0;
            default -> null;};}
    }
    private static final class Listener implements Slots{
        final Field slot0;
        Listener(Class<?> type){
            boolean rc10=VersionProfile.detect(type.getClassLoader()).isRc10();
            slot0=find(type,type.getName(),rc10?"o00000":"super","com.fs.util.container.repo.ObjectRepository");
        }
        public Field get(String name){return switch(name){
            case "super","o00000" -> slot0;
            default -> null;};}
    }
    private static final class Time implements Slots{
        final Field slot0;
        Time(Class<?> type){
            slot0=find(type,type.getName(),"\u00f5o0000","com.fs.starfarer.api.combat.MutableStat");
        }
        public Field get(String name){return switch(name){
            case "\u00f5o0000" -> slot0;
            default -> null;};}
    }
    private static final class Stat implements Slots{
        final Field modified,needsRecompute;
        Stat(Class<?> type){
            modified=find(type,type.getName(),"modified","float");
            needsRecompute=find(type,type.getName(),"needsRecompute","boolean");
        }
        public Field get(String name){return switch(name){
            case "modified" -> modified;
            case "needsRecompute" -> needsRecompute;
            default -> null;};}
    }
    private static final class Repository implements Slots{
        final Field forFastContains;
        Repository(Class<?> type){
            forFastContains=find(type,type.getName(),"forFastContains","java.util.HashSet");
        }
        public Field get(String name){return switch(name){
            case "forFastContains" -> forFastContains;
            default -> null;};}
    }
}
