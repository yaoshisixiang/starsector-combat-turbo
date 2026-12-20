package fixture;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public final class InstallerCases {
    record Result(int exit,String out){}
    static String run(Path jar,Path root,String action)throws Exception{
        return run(jar,root,action,null);
    }
    static String run(Path jar,Path root,String action,String error)throws Exception{
        var r=any(jar,root,action);
        if(error==null?r.exit()!=0:r.exit()==0||!r.out().contains(error))throw new AssertionError("exit="+r.exit()+"\n"+r.out());return r.out();
    }
    /** v0.9.5 exit codes: 0=action satisfied, 2=recognized/partial/unsupported, 1=error. */
    static Result any(Path jar,Path root,String action)throws Exception{
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-XX:-UsePerfData","-jar",jar.toString(),action,root.toString()).redirectErrorStream(true).start();
        var s=new String(p.getInputStream().readAllBytes(),java.nio.charset.Charset.defaultCharset());int exit=p.waitFor();return new Result(exit,s);
    }
    static void ok(boolean v,String m){if(!v)throw new AssertionError(m);}
    static long backups(Path root)throws Exception{
        try(var files=Files.walk(root)){return files.filter(f->f.getFileName().toString().contains(".bak-combatturbo-")).count();}
    }
    public static void main(String...args)throws Exception{
        var dir=Files.createDirectories(Path.of(args[1]));
        var root=Files.createTempDirectory(dir,"中文 space ' launcher-");
        var jar=Path.of(args[0]);Files.createDirectories(root.resolve("starsector-core"));
        Files.createFile(Files.createDirectories(root.resolve("mods/starsector-combat-turbo/agent")).resolve("combat-turbo-agent.jar"));
        var originals=new LinkedHashMap<String,String>();
        String shell="#!/bin/sh\n# 中文\nexec \"$JAVA_HOME/bin/java\" \\\n -cp x com.fs.starfarer.StarfarerLauncher\n";
        for(String n:List.of("starsector.sh","starsector.command","starsector-core/starsector.sh"))originals.put(n,shell);
        originals.put("starsector-core/starsector.bat","@echo off\r\njava -cp x com.fs.starfarer.StarfarerLauncher\r\n");
        originals.put("Miko_Test.bat","cd starsector-core\r\njava -cp x com.fs.starfarer.StarfarerLauncher\r\n");
        for(var e:originals.entrySet())Files.writeString(root.resolve(e.getKey()),e.getValue());
        String dry=run(jar,root,"--dry-run");
        for(var e:originals.entrySet())ok(dry.contains(Path.of(e.getKey()).getFileName().toString())&&Files.readString(root.resolve(e.getKey())).equals(e.getValue()),"dry-run "+e);
        ok(backups(root)==0,"dry-run created backups");
        run(jar,root,"--install");
        var installed=new HashMap<String,String>();
        for(var n:originals.keySet()){
            var out=Files.readString(root.resolve(n));installed.put(n,out);
            String marker=n.endsWith(".bat")?"\"-javaagent:%~dp0"+(n.startsWith("starsector-core")?"../":"")+"mods/":"'-javaagent:"+root.toAbsolutePath().toString().replace(java.io.File.separatorChar,'/').replace("'","'\\''")+"/mods/";
            ok(out.contains(marker),"incorrect "+n+": "+out);
        }
        run(jar,root,"--install");String status=run(jar,root,"--status");
        ok(status.lines().filter(x->x.contains("1/1 launch line(s) currently installed")).count()==originals.size(),status);
        for(var e:installed.entrySet())ok(Files.readString(root.resolve(e.getKey())).equals(e.getValue()),"idempotence");
        ok(backups(root)==originals.size(),"second install created backups");
        run(jar,root,"--uninstall");run(jar,root,"--uninstall");
        for(var e:originals.entrySet())ok(Files.readString(root.resolve(e.getKey())).equals(e.getValue()),"restore: "+e.getKey());
        long afterUninstall=backups(root);
        ok(afterUninstall==2*originals.size(),"expected exactly "+originals.size()+" install backups + "+originals.size()+" first-uninstall backups, got "+afterUninstall);
        run(jar,root,"--uninstall");ok(backups(root)==afterUninstall,"second uninstall created backups");
        var edit=root.resolve("Miko_Test.bat");
        String comments="rem\tjava -cp bogus com.fs.starfarer.StarfarerLauncher\r\n"
            +"@REM\tjava -cp bogus com.fs.starfarer.StarfarerLauncher\r\n";
        String prefix="java -javaagent:PatchLib.jar -cp \"x space.jar\" ";
        String foreign="-javaagent:combat-turbo-agent.jar.old ";
        String main="com.fs.starfarer.StarfarerLauncher -javaagent:app/combat-turbo-agent.jar\r\n";
        String body=comments+prefix+foreign+main;
        Files.writeString(edit,body);
        run(jar,root,"--status");run(jar,root,"--install");
        String installedLine=Files.readString(edit);
        ok(installedLine.startsWith(comments)&&installedLine.contains("-javaagent:PatchLib.jar \"-javaagent:")
            &&installedLine.endsWith(foreign+main),"changed unrelated agents/application args/comments");
        // R03: the restored preimage still carries its own third-party -javaagent:PatchLib.jar / -javaagent:combat-turbo-agent.jar.old.
        // Neither is a Combat Turbo residual, so a correct uninstall restores bytes verbatim, exits 0 and prints no residual marker.
        var bodyUn=any(jar,root,"--uninstall");
        ok(bodyUn.exit()==0&&!bodyUn.out().contains("REMAINING_JAVAAGENT")&&!bodyUn.out().contains("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN")&&Files.readString(edit).equals(body),"after-classpath coexistence round trip: "+bodyUn);

        String stale="\"-javaagent:C:\\Moved Dir\\combat-turbo-agent.jar=custom.properties\" ";
        String withStale=comments+prefix+foreign+stale+main;
        Files.writeString(edit,withStale);
        // v0.9.5 strict ownership: a stale external same-name JAR has no payload/ledger/manifest provenance,
        // so install and uninstall both skip it with exit 2 and never change the launcher bytes.
        var staleStatus=any(jar,root,"--status");
        ok(staleStatus.exit()==0&&staleStatus.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"),"stale status not foreign: "+staleStatus);
        var staleUninstall=any(jar,root,"--uninstall");
        ok(staleUninstall.exit()==2&&staleUninstall.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"),"stale uninstall not foreign: "+staleUninstall);
        ok(Files.readString(edit).equals(withStale),"unledgered stale uninstall changed bytes");
        var staleInstall=any(jar,root,"--install");
        ok(staleInstall.exit()==2&&staleInstall.out().contains("SKIPPED_FOREIGN_SAME_NAME_AGENT"),"stale install not foreign: "+staleInstall);
        ok(Files.readString(edit).equals(withStale),"stale install changed bytes");
        String payloadToken="\"-javaagent:"+root.resolve("mods/starsector-combat-turbo/agent/combat-turbo-agent.jar").toAbsolutePath()+"\" ";
        String duplicate=comments+prefix+payloadToken+payloadToken+main;
        Files.writeString(edit,duplicate);
        run(jar,root,"--uninstall","duplicate owned tokens");
        ok(Files.readString(edit).equals(duplicate),"duplicate failure wrote launcher");

        var empty=Files.createTempDirectory(dir,"no-launcher-");
        var emptyInstall=any(jar,empty,"--install");
        ok(emptyInstall.exit()!=0&&emptyInstall.out().contains("copy mod folder into GAME_ROOT/mods first"),"missing mod payload: "+emptyInstall);
        var emptyStatus=any(jar,empty,"--status");
        ok(emptyStatus.out().contains("no recognizable launcher"),"empty status: "+emptyStatus);
        System.out.println("PASS installer edge cases: post-classpath agent, stale external JAR stays foreign on install/uninstall (0 byte change, exit 2), rem tabs, duplicate owned token refusal, missing mod/launcher");
        System.out.println("PASS installer jar: five script fixtures, root/core cwd, Unicode + space + apostrophe, status, double install/uninstall, exact restoration, backups exactly 2*N after two uninstalls; third-party preimage agents (PatchLib.jar, combat-turbo-agent.jar.old) restore with exit 0 and no RESTORED_PREIMAGE_WITH_EXISTING_TOKEN/REMAINING_JAVAAGENT");
    }
}
