package io.combatturbo.agent.ai;

import java.nio.file.*;
import java.util.*;
import io.combatturbo.agent.*;

/** Run with the five ASM jars and the game core jars on the resource classpath.
 * Core bytes are only read. Fixture games/classes are synthetic in a separate JVM. */
public final class Wave4AiTests {
    public static void main(String[] args)throws Throwable {
        if(args.length!=2)throw new IllegalArgumentException("game core directory [fixture workspace directory]");
        Path core=Path.of(args[0]),jar=Files.isDirectory(core)?core.resolve("starfarer_obf.jar"):core;
        Path work=Path.of(args[1]);
        if(!Files.isDirectory(work))throw new IllegalArgumentException("missing fixture workspace "+work);
        var patches=Wave4Ai.patches();
        if(patches.stream().noneMatch(p->p.id().equals("wave4-ai-parallel-loop"))||patches.stream().anyMatch(p->p.defaultEnabled()!=p.id().startsWith("ai-"))||patches.stream().filter(CombatPatch::defaultEnabled).count()!=10
            ||patches.stream().map(CombatPatch::id).distinct().count()!=patches.size())throw new AssertionError("Wave4 patch manifest");
        RuntimeFixtureTests.run(work);
        GridPoolTests.run();
        VanillaSharedStateTests.run();
        VanillaAdmissionTests.run();
        ListenerManagerFastBitsTests.run();
        ShipShuttlePodFastCacheTests.run();
        if(Wave4Ai.reviewedContractCount()==0)throw new AssertionError("BLOCK no reviewed frame shape");
        double ratio=VanillaAiSchedulerTests.run();
        if(!(ratio>=3.0))throw new AssertionError("BLOCK synthetic scheduler median below 3x: "+ratio);
        System.out.println("PASS offline "+VersionProfile.current()+" AI admission: production gates and worker dispatch on shape fixtures; not live gameplay or FPS");
    }
}
