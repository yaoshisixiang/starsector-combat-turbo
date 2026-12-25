package io.combatturbo.agent.ai;

import static io.combatturbo.agent.ai.DualLaneGate.*;
import java.lang.reflect.*;
import java.util.*;

/** Passive owner-thread census. Never invokes a game or mod method, hashes an entity,
 * asks a weapon for range, mutates a production map, or supplies a dispatch decision. */
final class ShadowDiag {
    static final String API="com.fs.starfarer.api.", BASE=C+"entities.BaseEntity", WING=C+"ai.M";
    static final String[] IF={"WeaponOPCostModifier","FighterOPCostModifier","WeaponRangeModifier","WeaponBaseRangeModifier"}, K={"W","F","R","B"};
    static final Set<String> STOCK=Set.of(API+"impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",API+"impl.hullmods.EnergyBoltCoherer$EnergyBoltCohererRangeModifier",API+"impl.hullmods.HighScatterAmp$HighScatterAmpRangeMod");
    // Named static evidence is a diagnostic category, NEVER a runtime allowlist.
    static final Set<String> HAZARD=Set.of("data.scripts.shipsystems.aEP_LidarArray","data.scripts.shipsystems.aEP_MainGunAttitude","data.scripts.weapons.aEP_BBRadarEffect$BB_radar","data.scripts.weapons.HMI_VariableRangeEffect$hmi_VariableRangeListener","data.scripts.shipsystems.aEP_SwitchPowerMode","data.scripts.weapons.aEP_cap_sta_main");
    static final Set<String> AUDITED=Set.of("data.hullmods.DiableAvionicsMountBI$DiableRangeModifier",
        "data.hullmods.ix.PanopticInterfaceTactical$TacticalInterfaceRangeMod",
        "data.hullmods.tw.DawnstarReactorLacerator$LaceratorBonuses",
        "data.hullmods.tw.ModernizedRangefinder$CompositeRangeModifier",
        "data.hullmods.tw.SeekerLens$StonefishSeekerBonuses",
        "data.scripts.hullmods.aEP_ShieldControlled$DamageTakenMult",
        "data.scripts.shipsystems.aEP_LidarArray",
        "data.scripts.shipsystems.aEP_MainGunAttitude",
        "data.scripts.shipsystems.aEP_SwitchPowerMode",
        "data.scripts.weapons.aEP_BBRadarEffect$BB_radar",
        "data.scripts.weapons.aEP_cap_sta_main",
        "data.hullmods.HMI_MB_EnergyBoltCoherer$HMI_MB_EnergyBoltCohererRangeModifier",
        "data.scripts.weapons.HMI_VariableRangeEffect$hmi_VariableRangeListener",
        "data.hullmods.ssp_bias$ssp_bias_EffectMod",
        "data.hullmods.ssp_T_beam$ssp_T_beam_listener",
        "shipmastery.mastery.impl.combat.EnergyProjectileRange$EnergyProjectileRangeScript",
        "starcraftsector.scripts.hullmods.scsEnergyFocusingSystem$scsEnergyFocusingSystemRangeModifier",
        "org.niatahl.tahlan.hullmods.FieldHarmoniser$HarmoniserListener",
        "org.niatahl.tahlan.hullmods.ParallelTargetingUnit$PTUListener",
        "org.niatahl.tahlan.weapons.deco.LostechRangeEffect$LostechMod",
        "data.hullmods.SGB_Achilles_FrontTurret$SGB_Achilles_FrontTurret_Range",
        "data.weapons.SGB_WingRailGun_Fire$SGB_WingRailGun_Fire_Range",
        "data.hullmods.dpl_PDTargetingCore$dpl_pd_targetingRangeMod",
        "data.hullmods.dpl_BeamCoherer$EnergyBoltCohererRangeModifier",
        "data.hullmods.dpl_EnergyRangefinder$RangefinderRangeModifier");
    static final String[] MODE={"stock","noWF","noRB","noSide","bridge","local","arena"};
    // Stable ordering only for disjoint waterfall attribution; independent tallies retain overlaps.
    static final String[] G={"inventoryUnknown","globalWF","globalRB","S_impure","foreignSide","foreignUnknown","enemyDrone","wingOnBasic","time","playerShuttle","source","children","identity","stationHulk","phased","phaseCloak","bounds","systemAI","attackThreatEval","fighterActor","weaponGroups","foreignShield","foreignSystem","actorUnknown","badWing","wingShape","carrierLive","leaderShape","leaderReturning","returnGuard","actorReturning","notMember","wingUnknown","batchPrepare","notQueued","queueChangedFrame","batchQueue","prewarmUnknown","prewarmFailed"};
    static final String[] T={"basic","fighter"};
    static final int M=MODE.length;
    static long bit(int i){return 1L<<i;}
    static final long UNKNOWN=bit(23);
    static String quote(String s){return "\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\"";}
    static final LinkedHashMap<String,Integer> IDX=new LinkedHashMap<>();
    static int id(String s){return IDX.computeIfAbsent(s,k->IDX.size());}
    static final int[][][] FIRST=new int[M][2][G.length],ALL=new int[M][2][G.length];
    static final String[] OUT={"total","postActor","postWing","batch","queued","net","netMinusActual","effectivePrewarmConfirmed","wave1","wave2","denomNotImpure","weaponsW1","weaponsW2","rbMountsW1","rbMountsW2","unknownWeapW1","unknownWeapW2"};
    static final int[][][] O=new int[M][2][OUT.length];
    static {for(int m=0;m<M;m++)for(int t=0;t<2;t++){
        String p=MODE[m]+"/"+T[t]+"/";for(int g=0;g<G.length;g++){FIRST[m][t][g]=id(p+"reject/"+G[g]);ALL[m][t][g]=id(p+"overlap/"+G[g]);}
        for(int i=0;i<OUT.length;i++)O[m][t][i]=id(p+OUT[i]);
    }}
    // Output compressed rows (epoch + sparse counters); the reporting tool intersects observer epoch.
    static final class Row {
        long epoch=System.currentTimeMillis();long[] grid=io.combatturbo.agent.FastGridState.diagnosticCounters();int[] v=new int[IDX.size()+128];
        void add(int k,int n){if(k>=v.length)v=Arrays.copyOf(v,k+128);v[k]+=n;}
        void add(String k,int n){add(id(k),n);}
        void tick(String s){add(s,1);}
    }
    static final ArrayList<Row> rows=new ArrayList<>();static int errors,total;static long[] sums=new long[0];
    static synchronized void save(Row r){total++;if(sums.length<r.v.length)sums=Arrays.copyOf(sums,r.v.length);
        for(int i=0;i<r.v.length;i++)sums[i]+=r.v[i];rows.add(r);if(rows.size()>=64)flush();}
    static void flush(){for(Row r:rows){StringBuilder b=new StringBuilder("DOC08_SHADOW_ROW ").append(r.epoch);
        for(int i=0;i<r.v.length;i++)if(r.v[i]!=0)b.append(' ').append(i).append(':').append(r.v[i]);System.out.println(b);
        if(r.grid!=null){b.setLength(0);b.append("DOC08_GRID_ROW ").append(r.epoch);for(long n:r.grid)b.append(' ').append(n);System.out.println(b);}
        }rows.clear();}
    static synchronized void dump(){
        System.out.println("DOC08_SHADOW {\"version\":1,\"prepared\":"+total+",\"errors\":"+errors+"}");
        StringJoiner j=new StringJoiner(",","[","]");for(String s:IDX.keySet())j.add(quote(s));System.out.println("DOC08_SHADOW_KEYS "+j);
        StringBuilder b=new StringBuilder("DOC08_SHADOW_TOTAL");for(int i=0;i<sums.length;i++)if(sums[i]!=0)b.append(' ').append(i).append(':').append(sums[i]);
        System.out.println(b);flush();
    }
    static {Runtime.getRuntime().addShutdownHook(new Thread(ShadowDiag::dump,"ct-shadow-summary"));}
    static final ClassValue<Map<String,Field>> FIELDS=new ClassValue<>(){
        protected Map<String,Field> computeValue(Class<?> c){HashMap<String,Field> m=new HashMap<>();
            for(Field f:c.getDeclaredFields())if(f.trySetAccessible())m.put(f.getName()+":"+f.getType().getName(),f);
            return m;}
    };
    static Field f(Object o,String owner,String n,String type)throws ReflectiveOperationException{
        for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())if(c.getName().equals(owner)){
            Field f=FIELDS.get(c).get(n+":"+type);if(f==null)f=FIELDS.get(c).get(n.replace('.','_')+":"+type);
            if(f!=null)return f;break;
        }throw new NoSuchFieldException(owner+"."+n);
    }
    static Object raw(Object o,String owner,String n,String type)throws ReflectiveOperationException{return f(o,owner,n,type).get(o);}
    static final ClassValue<Integer> IFMASK=new ClassValue<>(){
        protected Integer computeValue(Class<?> c){int mask=0;try{for(int i=0;i<4;i++)if(Class.forName(API+"combat.listeners."+IF[i],false,ClassLoader.getSystemClassLoader()).isAssignableFrom(c))mask|=1<<i;}
            catch(ClassNotFoundException e){throw new IllegalStateException(e);}return mask;}
    };
    static final ClassValue<Boolean> STOCK_ITEM=new ClassValue<>(){
        protected Boolean computeValue(Class<?> c){try{var a=Class.forName(API+"combat.ShipwideAIFlags",false,ClassLoader.getSystemClassLoader());
            return STOCK.contains(c.getName())&&c.getClassLoader()==a.getClassLoader()&&Objects.equals(c.getProtectionDomain().getCodeSource(),a.getProtectionDomain().getCodeSource());}
            catch(ClassNotFoundException e){return false;}}
    };
    static final ClassValue<Boolean> WEAPON=new ClassValue<>(){protected Boolean computeValue(Class<?> c){try{return Class.forName(API+"combat.WeaponAPI",false,ClassLoader.getSystemClassLoader()).isAssignableFrom(c);}catch(ClassNotFoundException x){throw new IllegalStateException(x);}}};
    static ArrayList<?> list(Object o){if(o==null||o.getClass()!=ArrayList.class)throw new IllegalArgumentException("not stock ArrayList");return (ArrayList<?>)o;}
    static boolean has(ArrayList<?> l,Object item){for(int i=0;i<l.size();i++)if(l.get(i)==item)return true;return false;}
    static boolean isFighter(Object ship)throws ReflectiveOperationException{Object size=raw(ship,SHIP,"hullSize",API+"combat.ShipAPI$HullSize");return size instanceof Enum<?> e&&e.name().equals("FIGHTER");}
    static final ClassValue<byte[]> OBSERVED=new ClassValue<>(){protected byte[] computeValue(Class<?> c){return new byte[1];}};
    static void noteScript(Class<?> c,boolean result){OBSERVED.get(c)[0]=(byte)(result?2:1);}
    static int script(Object obj,Object ship)throws ReflectiveOperationException{
        if(obj==null)return 1;Class<?> c=obj.getClass();String name=c.getName();byte seen=OBSERVED.get(c)[0];
        if(seen!=0)return seen==2?1:0;
        if(name.startsWith("com.fs.starfarer.")&&!name.equals(API+"impl.combat.MoteControlScript")&&
            (sameOrigin(c,ship.getClass())||sameOrigin(c,Class.forName(API+"combat.ShipwideAIFlags",false,ClassLoader.getSystemClassLoader()))))return 1;
        // The witness only accepts this exact namespace; do not resolve anything through an unobserved mod loader.
        return PureSystemScriptMode.ENABLED&&name.startsWith("data.shipsystems.scripts.")?-1:0;
    }
    static boolean sameOrigin(Class<?> c,Class<?> a){return c.getClassLoader()==a.getClassLoader()&&a.getProtectionDomain().getCodeSource()!=null&&a.getProtectionDomain().getCodeSource().equals(c.getProtectionDomain().getCodeSource());}
    static int system(Object sys,Object ship)throws ReflectiveOperationException{
        Object obj=get(ship,"system");int certified=1;
        if(obj!=null){if(!sameOrigin(obj.getClass(),ship.getClass())||!obj.getClass().getName().startsWith(C+"systems."))return 0;
            certified=script(typed(obj,C+"systems.F","ø00000",API+"plugins.ShipSystemStatsScript"),ship);if(certified==0)return 0;}
        if(sys==null)return certified;String n=sys.getClass().getName();
        if(!sameOrigin(sys.getClass(),ship.getClass())||!n.startsWith(C+"ai.system.")||n.equals(profile(ship,C+"ai.system.b",C+"ai.system.c"))||n.equals(profile(ship,C+"ai.system.X",C+"ai.system.o0Oo")))return 0;
        if(n.equals(profile(ship,C+"ai.system.oO0o",C+"ai.system.dosuper"))){int p=script(typed(sys,n,"øôO000",API+"impl.combat.DroneStrikeStatsAIInfoProvider"),ship);if(p!=1)return p;}
        return certified;
    }
    static final class Actor{Object s,ai,w;int t,side,mask,rb,weapon;long gates;boolean impure,queued,changed,actual,stock;
        final long[] model=new long[M];final int[] lane=new int[M];}
    static final class Frame {
        Row r=new Row();Object engine;boolean guard;int prewarm; boolean wf,rb,inventoryUnknown;
        int impure;final ArrayList<Actor> actors=new ArrayList<>();final IdentityHashMap<Object,Actor> byShip=new IdentityHashMap<>();
        final IdentityHashMap<Object,Boolean> subclassWings=new IdentityHashMap<>();final HashSet<Integer> unbridgeable=new HashSet<>();
        final HashSet<String> oneShip=new HashSet<>();final IdentityHashMap<Object,W> wings=new IdentityHashMap<>();
        void mounts(Actor a)throws ReflectiveOperationException{
            Object lm=get(a.s,"listenerManager");if(lm==null)return;
            if(!exact(lm,profile(a.s,C+"O",C+"while")))throw new IllegalArgumentException("custom manager");
            Object repo=get(lm,profile(a.s,"super","o00000"));if(repo==null)return;
            if(!exact(repo,"com.fs.util.container.repo.ObjectRepository"))throw new IllegalArgumentException("custom repo");
            Object raw=get(repo,"forFastContains");if(raw==null||raw.getClass()!=HashSet.class)throw new IllegalArgumentException("custom set");
            oneShip.clear();String kind=isFighter(a.s)?"fighter":"ship";
            for(Object item:(HashSet<?>)raw){if(item==null)continue;Class<?> c=item.getClass();int m=IFMASK.get(c);if(m==0)continue;
                String name=c.getName();for(int i=0;i<4;i++)if((m&(1<<i))!=0){String k="mount/"+K[i]+"/"+kind+"/"+name;if(oneShip.add(k))r.tick(k);}
                boolean stock=STOCK_ITEM.get(c);if((m&12)!=0){a.rb++;r.tick("rbInstances");
                    if(!stock&&(HAZARD.contains(name)||!AUDITED.contains(name))){a.impure=true;String key="impure/"+kind+"/"+name;if(oneShip.add(key))r.tick(key);}
                    if(!stock){String cat=HAZARD.contains(name)?"hazard":AUDITED.contains(name)?"audited_projection":"unknown";r.tick("rbClass/"+cat+"/"+name);}
                }
                if(!stock){a.mask|=m;wf|=(m&3)!=0;rb|=(m&12)!=0;}
            }
            for(int i=0;i<4;i++)if((a.mask&(1<<i))!=0)r.tick("ownForeign/"+K[i]+"/"+kind);
        }
        void side(Actor a)throws ReflectiveOperationException{
            if(stockFlagsAI(a.ai))return;boolean drone=field(a.s,"isDrone").getBoolean(a.s);
            if(a.ai==null&&!drone)return;
            String outer=a.ai==null?"null":a.ai.getClass().getName(),target=outer;Object d=a.ai;
            if(exact(d,SHIP+"$ShipAIWrapper")){d=raw(d,SHIP+"$ShipAIWrapper","ai",API+"combat.ShipAIPlugin");target=d==null?"null":d.getClass().getName();}
            boolean candidate=false;
            if(d!=null&&(target.equals("data.scripts.ai.aEP_DroneRepairShipAI")||target.equals("data.scripts.ai.aEP_DroneSupplyShipAI"))){
                Field ff=f(d,"data.scripts.ai.aEP_BaseShipAI","shipAIFlags",API+"combat.ShipwideAIFlags");
                candidate=Modifier.isFinal(ff.getModifiers())&&exact(ff.get(d),API+"combat.ShipwideAIFlags")&&d.getClass().getMethod("getAIFlags").getDeclaringClass().getName().equals("data.scripts.ai.aEP_BaseShipAI");
            }
            if(!candidate)unbridgeable.add(a.side);
            r.tick("side/"+a.side+"/"+(drone?"drone":"nonDrone")+"/"+(candidate?"bridgeShape":"unknown")+"/"+outer+"/"+target);
        }
        void weapons(Actor a)throws ReflectiveOperationException{
            ArrayList<?> groupList=list(get(a.s,"groups"));int usable=0;for(int i=0;i<groupList.size();i++){Object gr=groupList.get(i);if(!exact(gr,C+"systems.WeaponGroup")){usable=-1;break;}usable+=list(raw(gr,C+"systems.WeaponGroup","weapons","java.util.List")).size();}
            if(usable>=0)r.add("arenaUsableGroupWeapons",usable);else r.tick("unknownGroupWeapons");
            ArrayList<?> mods=list(raw(a.s,SHIP,"modules","java.util.List"));
            for(int i=0;i<mods.size();i++){Object m=mods.get(i);if(m!=null&&WEAPON.get(m.getClass()))a.weapon++;}
        }
        void shape(Actor a,Object player,Object shuttle,DualLaneGate.ForeignFlags ff)throws ReflectiveOperationException{
            Object s=a.s,ai=a.ai,w=a.w;long k=0;try{
            if(a.t==0&&w!=null)k|=bit(7);
            if(!vanillaTime(s))k|=bit(8);
            if(s==player||s==shuttle)k|=bit(9);
            if(ai.getClass().getProtectionDomain().getCodeSource()==null||!Objects.equals(ai.getClass().getProtectionDomain().getCodeSource(),s.getClass().getProtectionDomain().getCodeSource()))k|=bit(10);
            if(!noChildren(s))k|=bit(11);
            if(get(ai,"ship")!=s)k|=bit(12);
            if(get(s,"station")!=null||field(s,"isHulk").getBoolean(s)||field(s,"isStation").getBoolean(s))k|=bit(13);
            if(field(s,"phased").getBoolean(s))k|=bit(14);
            if(get(s,"phaseCloak")!=null)k|=bit(15);
            if(!SharedStateRuntime.canCloneBounds(get(s,"bounds")))k|=bit(16);
            Object sys=get(ai,"systemAI");
            int ok=system(sys,s);if(ok==0)k|=bit(17);else if(ok<0)k|=UNKNOWN;
            if(!exact(get(ai,"attackAI"),C+"ai.attack.AttackAIModule")||!exact(get(ai,"threatEvalAI"),C+"ai.D")||(a.t==0&&!exact(get(ai,"eval"),profile(s,C+"ai.ooOO",C+"ai.Object"))))k|=bit(18);
            if(a.t==1&&(!cleanCarrier(w)||w==null||get(ai,"wing")!=w))k|=bit(19);
            Object groups=get(s,"groups");if(groups==null||groups.getClass()!=ArrayList.class)k|=bit(20);else{
                var gs=(ArrayList<?>)groups;for(int i=0;i<gs.size();i++){Object g=gs.get(i);if(!exact(g,C+"systems.WeaponGroup")){k|=bit(20);continue;}
                    Object ps=get(g,"ais");if(ps==null||ps.getClass()!=ArrayList.class){k|=bit(20);continue;}
                    var l=(ArrayList<?>)ps;for(int j=0;j<l.size();j++){Object p=l.get(j);if(p!=null&&!exact(p,profile(s,C+"ai.private",C+"ai.O00O")))k|=bit(20);}
                }
            }
            if(ff.unknown||!ff.foreignOwners.isEmpty()){
                if(a.t==0){if(ff.unknown)k|=bit(5);if(ff.foreignOwners.contains(a.side))k|=bit(4);
                    if(ff.droneOwners.size()>1||(ff.droneOwners.size()==1&&!ff.droneOwners.contains(a.side)))k|=bit(6);}
                if(exact(get(ai,"shieldAI"),C+"ai.null"))k|=bit(21);
                if(sys!=null){String p=C+"ai.system.",n=sys.getClass().getName();
                    if(n.startsWith(p)){n=n.substring(p.length());if(n.equals("C")||(rc10(s)?n.equals("supersuper")||n.equals("U")||n.equals("A")||n.startsWith("A$"):n.equals("T")||n.equals("ooOo")||n.startsWith("oOOOOO")))k|=bit(22);}
                    else k|=bit(22); // systemAI actor veto already protects this case; do not mimic unsafe substring.
                }
            }
            }finally{a.gates=k;}
        }
        void prepare(Object engine,Object[] entities,Object[] ais,Object[] ws,int count,Object player,Object shuttle,boolean ret,DualLaneGate.ForeignFlags ff,IdentityHashMap<Object,Integer> actual){
            this.engine=engine;guard=ret;r.add("input",count);r.add("actualPrepareEligible",actual.size());r.add("unknownSideFlag",ff.unknown?1:0);
            for(int i=0;i<count;i++){
                Object s=entities[i];if(!exact(s,SHIP)){if(s!=null&&subclassShip(s)){r.tick("nonstockShip");Object w=tryWing(s);if(w!=null)subclassWings.put(w,true);
                    // No assumptions about subclass overrides. If already present, propagate the true live veto;
                    // never call a foreign getOwner, getListeners or getAIFlags to refine it.
                    inventoryUnknown=true;}continue;}
                Actor a=new Actor();a.s=s;a.ai=ais[i];a.w=ws[i];a.t=exact(a.ai,BASIC)?0:exact(a.ai,FIGHTER)?1:-1;
                a.actual=actual.containsKey(s);actors.add(a);byShip.put(s,a);
                try{mounts(a);}catch(ReflectiveOperationException|RuntimeException|LinkageError x){inventoryUnknown=true;r.tick("inventoryUnknown/"+x.getClass().getSimpleName());}
                if(a.impure)impure++;
                try{a.side=field(s,"owner").getInt(s);side(a);}catch(ReflectiveOperationException|RuntimeException|LinkageError x){unbridgeable.add(a.side);r.tick("sideReadUnknown");}
                try{weapons(a);r.add("arenaWeapons",a.weapon);r.add("arenaWeaponRBpairs",a.weapon*a.rb);}catch(ReflectiveOperationException|RuntimeException|LinkageError x){a.weapon=-1;r.tick("arenaWeaponsUnknown");}
                if(a.t>=0)try{shape(a,player,shuttle,ff);}catch(ReflectiveOperationException|RuntimeException|LinkageError x){a.gates|=UNKNOWN;r.tick("actorUnknown/"+x.getClass().getSimpleName());}
            }
            r.add("impureShips",impure);r.add("hasImpure",impure>0?1:0);r.add("arenaRB",rb?1:0);r.add("arenaWF",wf?1:0);r.add("stockShips",actors.size());
            for(Actor a:actors)if(a.t>=0){
                if((a.gates&(((1L<<21)-1)^((1L<<9)-1)))!=0)r.tick("actorFamilyIgnoringListeners/"+T[a.t]);
                if(a.mask!=0)r.tick("ownListener/"+T[a.t]);
                if((a.mask&12)!=0)r.tick("ownRB/"+T[a.t]);
            }
            for(int m=0;m<M;m++)plan(m);
        }
        final class W{
            Object leader;ArrayList<?> members,returning;boolean shape=true,carrier,liveUnknown,retUnknown;IdentityHashMap<Object,Boolean> ret=new IdentityHashMap<>();boolean structuralUnknown;
            W(Object w){
                try{
                    if(!exact(w,WING)){shape=false;return;}leader=leader(w);members=wingMembers(w);Object rawRet=get(w,"ÓO0000");
                    if(rawRet==null||rawRet.getClass()!=ArrayList.class){shape=false;return;}
                    returning=(ArrayList<?>)rawRet;
                    if(members==null||leader!=null&&!exact(leader,SHIP)){shape=false;return;}
                    for(int i=0;i<members.size();i++){Object s=members.get(i);if(!exact(s,SHIP)){shape=false;continue;}
                        Actor a=byShip.get(s);if(a!=null){if(a.t!=1||a.w!=w||get(a.ai,"wing")!=w)shape=false;}
                        else {Object ai=get(s,"ai");if(get(s,"wing")!=w||ai!=null&&(!exact(ai,FIGHTER)||get(ai,"ship")!=s||get(ai,"wing")!=w))shape=false;}}
                    for(int i=0;i<returning.size();i++){Object o=returning.get(i);if(o==null){shape=false;continue;}
                        if(!exact(o,SHIP)){try{o=get(o,"fighter");}catch(NoSuchFieldException x){retUnknown=true;continue;}}
                        if(o==null||!exact(o,SHIP))shape=false;else ret.put(o,true);}
                    Object bay=get(w,profile(w,"class","Õ00000"));
                    if(bay!=null){String bn=profile(w,C+"entities.ship.A.C",C+"entities.ship.oOOO.C");
                        if(exact(bay,bn)){Object carrierShip=raw(bay,bn,profile(w,"Oôôo00","ö0õo00"),SHIP);carrier=alive(carrierShip);}}
                    else carrier=get(w,profile(w,"o00000","super"))==null&&returning.isEmpty()&&alive(leader);
                }catch(ReflectiveOperationException|RuntimeException|LinkageError x){structuralUnknown=true;r.tick("wingReadUnknown/"+x.getClass().getSimpleName()+"/"+String.valueOf(x.getMessage()).replace('"','_'));}
            }
            boolean alive(Object s)throws ReflectiveOperationException{
                if(!exact(s,SHIP))return false;
                if(s.getClass().getMethod("equals",Object.class).getDeclaringClass()!=Object.class){liveUnknown=true;return false;}
                if(!f(s,SHIP,"ATTACK_HULKS","boolean").getBoolean(null)&&field(s,"isHulk").getBoolean(s))return false;
                if(!(f(s,BASE,"hitpoints","float").getFloat(s)>0f))return false;
                boolean removed=f(s,BASE,"wasRemoved","boolean").getBoolean(s);
                return ((!removed||member(s,profile(s,"ØO0000","super.super")))&&!member(s,profile(s,"while.Object","ôÔ0000")))||member(s,profile(s,"null.String","ôÕ0000"));
            }
            boolean member(Object s,String n)throws ReflectiveOperationException{
                Object l=raw(engine,C+"CombatEngine",n,"java.util.List");
                if(l==null||l.getClass()!=ArrayList.class){liveUnknown=true;return false;}return has((ArrayList<?>)l,s);
            }
        }
        void plan(int m){
            IdentityHashMap<Object,Boolean> bad=new IdentityHashMap<>(subclassWings);
            for(Actor a:actors){
                if(a.t<0){if(a.w!=null)bad.put(a.w,true);continue;}
                long k=a.gates;
                if(inventoryUnknown)k|=bit(0);if(m==0&&wf)k|=bit(1);if(m<=1&&rb)k|=bit(2);
                if(m==5&&a.impure||m==6&&impure!=0)k|=bit(3);
                if(m>=3&&(m!=4||!unbridgeable.contains(a.side)))k&=~bit(4);
                if(k!=0&&a.w!=null)bad.put(a.w,true);
                a.model[m]=k;int[] o=O[m][a.t];r.add(o[0],1);if(!a.impure)r.add(o[10],1);if(k==0)r.add(o[1],1);
            }
            int batch=0;
            for(Actor a:actors){if(a.t<0)continue;long k=a.model[m];
                if(a.t==1){
                    if(a.w==null||bad.containsKey(a.w))k|=bit(24);
                    if(a.w!=null){W v=wings.computeIfAbsent(a.w,W::new);Actor lead=byShip.get(v.leader);
                        if(!v.shape)k|=bit(25);if(!v.carrier&&!v.liveUnknown&&!v.structuralUnknown)k|=bit(26);
                        if(lead==null||lead.t!=1||lead.w!=a.w||(lead.model[m]&((1L<<24)-1))!=0)k|=bit(27);
                        if(v.ret.containsKey(v.leader))k|=bit(28);
                        if(!guard&&v.returning!=null&&!v.returning.isEmpty())k|=bit(29);
                        if(a.s!=v.leader&&v.ret.containsKey(a.s))k|=bit(30);
                        if(a.s!=v.leader&&(v.members==null||!has(v.members,a.s)))k|=bit(31);
                        if(v.retUnknown||v.liveUnknown||v.structuralUnknown)k|=bit(32);
                        if(k==0)a.lane[m]=a.s==v.leader?1:2;
                    }
                }else if(k==0)a.lane[m]=1;
                a.model[m]=k;if(k==0){r.add(O[m][a.t][2],1);batch++;}
            }
            if(batch<ParallelAiRuntime.MIN_FAST)for(Actor a:actors)if(a.t>=0&&a.model[m]==0)a.model[m]|=bit(33);
        }
        void queue(Object s,Object ai){Actor a=byShip.get(s);if(a==null||a.t<0)return;
            if(a.queued)r.tick("duplicateQueue");a.queued=true;if(a.ai!=ai)a.changed=true;}
        void end(boolean aborted){
            long clock=System.nanoTime();if(aborted)r.tick("aborted");
            for(int m=0;m<M;m++){int n=0;boolean changed=false;
                for(Actor a:actors){if(a.t<0||a.model[m]!=0)continue;int[] o=O[m][a.t];r.add(o[3],1);
                    if(a.queued){r.add(o[4],1);if(a.changed)changed=true;else n++;}}
                for(Actor a:actors){if(a.t<0)continue;long k=a.model[m];int[] o=O[m][a.t];
                    if(k==0){if(!a.queued)k|=bit(34);if(changed||aborted)k|=bit(35);if(n<ParallelAiRuntime.MIN_FAST)k|=bit(36);}
                    if(k==0){r.add(o[5],1);if(!a.actual)r.add(o[6],1);int lane=a.lane[m];r.add(o[7+lane],1);
                        if(a.weapon<0)r.add(o[14+lane],1);else r.add(o[10+lane],a.weapon);r.add(o[12+lane],a.rb);
                        if(prewarm>0)r.add(o[7],1);else k|=bit(prewarm<0?38:37);
                    }
                    if(k!=0)r.add(FIRST[m][a.t][Long.numberOfTrailingZeros(k)],1);
                    while(k!=0){int g=Long.numberOfTrailingZeros(k);r.add(ALL[m][a.t][g],1);k&=k-1;}
                }
            }
            r.add("endMicros",(int)Math.min(Integer.MAX_VALUE,(System.nanoTime()-clock)/1000L));save(r);
        }
    }
    static Frame begin(Object engine,Object[] es,Object[] ais,Object[] ws,int n,Object player,Object shuttle,boolean guard,DualLaneGate.ForeignFlags ff,IdentityHashMap<Object,Integer> lanes){
        try{long clock=System.nanoTime();Frame f=new Frame();f.prepare(engine,es,ais,ws,n,player,shuttle,guard,ff,lanes);f.r.add("prepareMicros",(int)Math.min(Integer.MAX_VALUE,(System.nanoTime()-clock)/1000L));return f;}
        catch(RuntimeException|LinkageError e){errors++;return null;}
    }
    static void end(Frame f,boolean abort){if(f!=null)try{f.end(abort);}catch(RuntimeException|LinkageError ex){errors++;}}
}

