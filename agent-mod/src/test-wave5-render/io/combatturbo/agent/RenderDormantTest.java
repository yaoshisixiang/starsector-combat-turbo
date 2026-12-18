package io.combatturbo.agent;

import io.combatturbo.agent.render.Wave5Render;
import java.lang.management.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

// Run in a fresh JVM with -Xlog:class+load=info; the launcher checks the class-load log.
public final class RenderDormantTest {
    public static void main(String[] a)throws Exception{
        TurboRuntime.configure(null,"OFF",false);
        var config=Config.load(Path.of(a[1]));
        var patches=Wave5Render.patches();
        for(var patch:patches) need(!config.enabled(patch),"packaged render switch enabled: "+patch.id());
        var direct=ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
            .filter(b->b.getName().equals("direct")).findFirst().orElseThrow();
        var loader=ClassLoader.getSystemClassLoader();
        var classes=new TreeMap<String,byte[]>();
        for(String jar:List.of("starfarer_obf.jar","fs.common_obf.jar"))
            try(var zip=new ZipFile(Path.of(a[0],jar).toFile())){
                for(var it=zip.entries();it.hasMoreElements();){
                    var entry=it.nextElement();
                    String name=entry.getName();
                    if(!name.endsWith(".class"))continue;
                    String key=name.substring(0,name.length()-6);
                    if(patches.stream().anyMatch(p->p.targetCandidateFilter(key)))
                        try(var in=zip.getInputStream(entry)){classes.put(key,in.readAllBytes());}
                }
            }
        for(var patch:patches)need(classes.keySet().stream().anyMatch(patch::targetCandidateFilter),"no real candidate: "+patch.id());
        // Version detection may perform JAR lookups. Prime it before measuring the render path.
        need(VersionProfile.detect(loader)==VersionProfile.valueOf(a[2]),"independent profile mismatch");
        long count=direct.getCount(),bytes=direct.getTotalCapacity();
        var full=new PatchEngine(config,AgentMain.patches(false));
        var engine=new PatchEngine(config,patches); // isolate render edits from overlapping vanilla patches
        for(var patch:patches)
            need(!full.activeIds().contains(patch.id())&&!engine.activeIds().contains(patch.id()),"active render patch: "+patch.id());

        for(var entry:classes.entrySet()){
            byte[] raw=entry.getValue(), frozen=raw.clone();
            need(engine.transform(loader,entry.getKey(),null,null,raw)==null&&Arrays.equals(raw,frozen),"disabled edit: "+entry.getKey());
        }
        need(direct.getCount()==count&&direct.getTotalCapacity()==bytes,"unexpected direct-buffer allocation");
        for(var patch:patches)need(TurboRuntime.entry(patch.id()).state()==TurboRuntime.State.DISABLED,"render state changed");
        // Every render direct allocation site lives in RenderBatch or GlBridge. The
        // fresh JVM class-load audit makes a transient allocate-then-free invisible
        // to the pool counters impossible along those production paths.
        System.out.println("PASS render dormant: 0 active patches, 0 transforms on "+classes.size()+" real carriers, direct buffer count/capacity unchanged");
    }
    private static void need(boolean v,String why){if(!v)throw new AssertionError(why);}
}
