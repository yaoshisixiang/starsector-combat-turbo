package io.combatturbo.agent;
import java.util.*;
import java.io.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
/** The 42 independently mapped gate field signatures. Strictly read class headers;
 * never load game classes or fingerprint a language pack. Checked before installing the AI loop. */
public final class GameSymbols {
    private GameSymbols(){}
    private static final String RC8="""
com/fs/starfarer/combat/entities/Ship childModules Ljava/util/List;
com/fs/starfarer/combat/entities/Ship isShipWithModules Z
com/fs/starfarer/combat/entities/Ship stationSlot Lcom/fs/starfarer/loading/specs/nullsuper;
com/fs/starfarer/combat/entities/Ship listenerManager Lcom/fs/starfarer/combat/O;
com/fs/starfarer/combat/entities/Ship isDrone Z
com/fs/starfarer/combat/entities/BaseEntity owner I
com/fs/starfarer/combat/entities/BaseEntity ai Lcom/fs/starfarer/combat/ai/AI;
com/fs/starfarer/combat/entities/Ship station Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/entities/Ship isStation Z
com/fs/starfarer/combat/entities/Ship isHulk Z
com/fs/starfarer/combat/entities/Ship phased Z
com/fs/starfarer/combat/entities/Ship phaseCloak Lcom/fs/starfarer/combat/systems/F;
com/fs/starfarer/combat/entities/Ship groups Ljava/util/List;
com/fs/starfarer/combat/entities/Ship wing Lcom/fs/starfarer/combat/ai/M;
com/fs/starfarer/combat/entities/Ship stats Lcom/fs/starfarer/combat/entities/ship/o0OO;
com/fs/starfarer/combat/entities/Ship system Lcom/fs/starfarer/combat/systems/F;
com/fs/starfarer/combat/ai/BasicShipAI ship Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/BasicShipAI shieldAI Lcom/fs/starfarer/combat/ai/F;
com/fs/starfarer/combat/ai/BasicShipAI systemAI Lcom/fs/starfarer/combat/ai/system/M;
com/fs/starfarer/combat/ai/BasicShipAI attackAI Lcom/fs/starfarer/combat/ai/attack/AttackAIModule;
com/fs/starfarer/combat/ai/BasicShipAI threatEvalAI Lcom/fs/starfarer/combat/ai/D;
com/fs/starfarer/combat/ai/BasicShipAI eval Lcom/fs/starfarer/combat/ai/ooOO;
com/fs/starfarer/combat/ai/FighterAI ship Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/FighterAI shieldAI Lcom/fs/starfarer/combat/ai/F;
com/fs/starfarer/combat/ai/FighterAI systemAI Lcom/fs/starfarer/combat/ai/system/M;
com/fs/starfarer/combat/ai/FighterAI attackAI Lcom/fs/starfarer/combat/ai/attack/AttackAIModule;
com/fs/starfarer/combat/ai/FighterAI threatEvalAI Lcom/fs/starfarer/combat/ai/D;
com/fs/starfarer/combat/ai/FighterAI wing Lcom/fs/starfarer/combat/ai/M;
com/fs/starfarer/combat/O super Lcom/fs/util/container/repo/ObjectRepository;
com/fs/starfarer/combat/systems/WeaponGroup ais Ljava/util/List;
com/fs/starfarer/combat/CombatEngine õÔ0000 Z
com/fs/starfarer/combat/ai/M o00000 Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/M class Lcom/fs/starfarer/combat/entities/ship/A/C;
com/fs/starfarer/combat/ai/M Ø00000 Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/M ÓO0000 Ljava/util/List;
com/fs/starfarer/combat/entities/ship/o0OO õo0000 Lcom/fs/starfarer/api/combat/MutableStat;
com/fs/starfarer/combat/systems/F ø00000 Lcom/fs/starfarer/api/plugins/ShipSystemStatsScript;
com/fs/starfarer/combat/ai/system/oO0o øôO000 Lcom/fs/starfarer/api/impl/combat/DroneStrikeStatsAIInfoProvider;
com/fs/starfarer/combat/entities/ship/A/C Oôôo00 Lcom/fs/starfarer/combat/entities/Ship;
com/fs/util/container/repo/ObjectRepository forFastContains Ljava/util/HashSet;
com/fs/starfarer/api/combat/MutableStat needsRecompute Z
com/fs/starfarer/api/combat/MutableStat modified F
""", RC10="""
com/fs/starfarer/combat/entities/Ship childModules Ljava/util/List;
com/fs/starfarer/combat/entities/Ship isShipWithModules Z
com/fs/starfarer/combat/entities/Ship stationSlot Lcom/fs/starfarer/loading/specs/voidsuper;
com/fs/starfarer/combat/entities/Ship listenerManager Lcom/fs/starfarer/combat/while;
com/fs/starfarer/combat/entities/Ship isDrone Z
com/fs/starfarer/combat/entities/BaseEntity owner I
com/fs/starfarer/combat/entities/BaseEntity ai Lcom/fs/starfarer/combat/ai/AI;
com/fs/starfarer/combat/entities/Ship station Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/entities/Ship isStation Z
com/fs/starfarer/combat/entities/Ship isHulk Z
com/fs/starfarer/combat/entities/Ship phased Z
com/fs/starfarer/combat/entities/Ship phaseCloak Lcom/fs/starfarer/combat/systems/F;
com/fs/starfarer/combat/entities/Ship groups Ljava/util/List;
com/fs/starfarer/combat/entities/Ship wing Lcom/fs/starfarer/combat/ai/M;
com/fs/starfarer/combat/entities/Ship stats Lcom/fs/starfarer/combat/entities/ship/E;
com/fs/starfarer/combat/entities/Ship system Lcom/fs/starfarer/combat/systems/F;
com/fs/starfarer/combat/ai/BasicShipAI ship Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/BasicShipAI shieldAI Lcom/fs/starfarer/combat/ai/F;
com/fs/starfarer/combat/ai/BasicShipAI systemAI Lcom/fs/starfarer/combat/ai/system/M;
com/fs/starfarer/combat/ai/BasicShipAI attackAI Lcom/fs/starfarer/combat/ai/attack/AttackAIModule;
com/fs/starfarer/combat/ai/BasicShipAI threatEvalAI Lcom/fs/starfarer/combat/ai/D;
com/fs/starfarer/combat/ai/BasicShipAI eval Lcom/fs/starfarer/combat/ai/Object;
com/fs/starfarer/combat/ai/FighterAI ship Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/FighterAI shieldAI Lcom/fs/starfarer/combat/ai/F;
com/fs/starfarer/combat/ai/FighterAI systemAI Lcom/fs/starfarer/combat/ai/system/M;
com/fs/starfarer/combat/ai/FighterAI attackAI Lcom/fs/starfarer/combat/ai/attack/AttackAIModule;
com/fs/starfarer/combat/ai/FighterAI threatEvalAI Lcom/fs/starfarer/combat/ai/D;
com/fs/starfarer/combat/ai/FighterAI wing Lcom/fs/starfarer/combat/ai/M;
com/fs/starfarer/combat/while o00000 Lcom/fs/util/container/repo/ObjectRepository;
com/fs/starfarer/combat/systems/WeaponGroup ais Ljava/util/List;
com/fs/starfarer/combat/CombatEngine õÔ0000 Z
com/fs/starfarer/combat/ai/M super Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/M Õ00000 Lcom/fs/starfarer/combat/entities/ship/oOOO/C;
com/fs/starfarer/combat/ai/M void Lcom/fs/starfarer/combat/entities/Ship;
com/fs/starfarer/combat/ai/M ÓO0000 Ljava/util/List;
com/fs/starfarer/combat/entities/ship/E õo0000 Lcom/fs/starfarer/api/combat/MutableStat;
com/fs/starfarer/combat/systems/F ø00000 Lcom/fs/starfarer/api/plugins/ShipSystemStatsScript;
com/fs/starfarer/combat/ai/system/dosuper øôO000 Lcom/fs/starfarer/api/impl/combat/DroneStrikeStatsAIInfoProvider;
com/fs/starfarer/combat/entities/ship/oOOO/C ö0õo00 Lcom/fs/starfarer/combat/entities/Ship;
com/fs/util/container/repo/ObjectRepository forFastContains Ljava/util/HashSet;
com/fs/starfarer/api/combat/MutableStat needsRecompute Z
com/fs/starfarer/api/combat/MutableStat modified F
""";
    public static String gateProblem(ClassLoader loader, VersionProfile profile){
        if(profile==VersionProfile.UNKNOWN||loader==null)return "unknown game profile";
        try{
            Map<String,Set<String>> expected=new HashMap<>();
            for(String row:(profile.isRc10()?RC10:RC8).split("\\R")){
                var f=row.split(" ");expected.computeIfAbsent(f[0],k->new HashSet<>()).add(f[1]+":"+f[2]);
            }
            for(var target:expected.entrySet()){
                String owner=target.getKey();
                try(var in=loader.getResourceAsStream(owner+".class")){
                    if(in==null)return "missing "+owner;
                    var c=new ClassNode();new ClassReader(in).accept(c,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                    if(!c.name.equals(owner))return "resource owner drift: "+owner;
                    for(var f:c.fields)if((f.access&Opcodes.ACC_STATIC)==0)target.getValue().remove(f.name+":"+f.desc);
                    if(!target.getValue().isEmpty())return owner+" gate field drift: "+target.getValue();
                }
            }
            return "";
        }catch(IOException|RuntimeException ex){return "unreadable AI gate headers: "+ex.getClass().getSimpleName();}
    }
}
