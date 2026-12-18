package io.combatturbo.agent;

import com.sun.management.ThreadMXBean;
import io.combatturbo.agent.campaign.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipFile;

public final class PatternCacheTests {
    private static volatile String sink;
    public static void main(String[] args) throws Exception { run(Path.of(args[0])); }
    public static void run(Path core) throws Exception {
        var patch = new PatternCachePatch();
        var clazz = VersionProfile.detect(ClassLoader.getSystemClassLoader()).isRc10()
            ? PatternCachePatch.TARGET_RC10 : PatternCachePatch.TARGET;
        byte[] original;
        try (var z = new ZipFile(core.resolve("fs.common_obf.jar").toFile());
             var in = z.getInputStream(z.getEntry(clazz+".class"))) { original = in.readAllBytes(); }
        var engine = CampaignPatchHarness.engine(List.of(patch), true);
        var sys = ClassLoader.getSystemClassLoader();
        byte[] transformed = engine.transform(sys, clazz, null, null, original);
        if (transformed == null || TurboRuntime.entry(patch.id()).state() != TurboRuntime.State.APPLIED)
            throw new AssertionError("real target: "+TurboRuntime.entry(patch.id()));
        if (engine.transform(sys, clazz, null, null, transformed) != null ||
            !TurboRuntime.entry(patch.id()).reason().contains("ownership")) throw new AssertionError("ownership");
        if (engine.transform(new ClassLoader(sys){}, clazz, null, null, original) != null)
            throw new AssertionError("non-system loader");
        var rand = new Random(142025);
        var fragments = new String[]{"", "abc", "<highlight>", "</highlight>", "<highlighT>", "<highlight",
            "\n\r\t$\\", "字形", "🚲", "\uD800", "\0", "\uFFFF"};
        for (int i=0;i<12000;i++) {
            var b=new StringBuilder();
            for (int j=rand.nextInt(20);j>0;j--) b.append(fragments[rand.nextInt(fragments.length)]);
            var s=b.toString();
            String vo=s.replaceAll("<highlight>",""), co=PatternCacheRuntime.stripOpen(s);
            String vc=s.replaceAll("</highlight>",""), cc=PatternCacheRuntime.stripClose(s);
            if (!vo.equals(co)||!vc.equals(cc)||(vo==s)!=(co==s)||(vc==s)!=(cc==s)
                ||!vanilla(s).equals(cached(s))) throw new AssertionError("differential "+i);
        }
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        measure(bean,false,50000); measure(bean,true,50000);
        long before=measure(bean,false,120000), after=measure(bean,true,120000);
        if (after>=before) throw new AssertionError("no allocation gain: "+before+" -> "+after);
        System.out.println("PASS Pattern real 3-level ASM/ownership/loader + 12000 differential cases; 120000 pairs allocation "+before+" -> "+after+" B");
    }
    private static String vanilla(String s){return s.replaceAll("<highlight>","").replaceAll("</highlight>","");}
    private static String cached(String s){return PatternCacheRuntime.stripClose(PatternCacheRuntime.stripOpen(s));}
    private static long measure(ThreadMXBean b,boolean patched,int n){
        String[] samples={"A <highlight>belt</highlight> warning.", "No tags in this sentence.", "字<highlight>形</highlight>\n"};
        long t=Thread.currentThread().getId(), a=b.getThreadAllocatedBytes(t);
        for(int i=0;i<n;i++) sink=patched?cached(samples[i%3]):vanilla(samples[i%3]);
        return b.getThreadAllocatedBytes(t)-a;
    }
}
