package fixture;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public final class InstallerCases {
    static String run(Path jar,Path root,String action)throws Exception{
        return run(jar,root,action,null);
    }
    static String run(Path jar,Path root,String action,String error)throws Exception{
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-XX:-UsePerfData","-jar",jar.toString(),action,root.toString()).redirectErrorStream(true).start();
        var s=new String(p.getInputStream().readAllBytes(),java.nio.charset.Charset.defaultCharset());int exit=p.waitFor();if(error==null?exit!=0:exit==0||!s.contains(error))throw new AssertionError(s);return s;
    }
    static void ok(boolean v,String m){if(!v)throw new AssertionError(m);}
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
        run(jar,root,"--uninstall");run(jar,root,"--uninstall");
        for(var e:originals.entrySet())ok(Files.readString(root.resolve(e.getKey())).equals(e.getValue()),"restore: "+e.getKey());
        try(var files=Files.walk(root)){ok(files.filter(f->f.getFileName().toString().contains(".bak-combatturbo-")).count()==2*originals.size(),"spurious backups");}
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
        run(jar,root,"--uninstall");ok(Files.readString(edit).equals(body),"after-classpath coexistence round trip");

        String stale="\"-javaagent:C:\\Moved Dir\\combat-turbo-agent.jar=custom.properties\" ";
        Files.writeString(edit,comments+prefix+foreign+stale+main);
        run(jar,root,"--status");run(jar,root,"--uninstall");
        ok(Files.readString(edit).equals(body),"stale uninstall removed wrong token or changed comments");
        Files.writeString(edit,comments+prefix+foreign+stale+main);
        run(jar,root,"--install");
        String migrated=Files.readString(edit);
        ok(migrated.contains("mods/starsector-combat-turbo/agent/combat-turbo-agent.jar=custom.properties\"")
            &&!migrated.contains("Moved Dir"),"stale migration lost explicit options");
        run(jar,root,"--install");ok(Files.readString(edit).equals(migrated),"migration not idempotent");
        run(jar,root,"--uninstall");ok(Files.readString(edit).equals(body),"migration uninstall");
        String duplicate=comments+prefix+stale+stale+main;
        Files.writeString(edit,duplicate);
        run(jar,root,"--uninstall","duplicate owned tokens");
        ok(Files.readString(edit).equals(duplicate),"duplicate failure wrote launcher");

        var empty=Files.createTempDirectory(dir,"no-launcher-");
        run(jar,empty,"--install","copy mod folder into GAME_ROOT/mods first");
        run(jar,empty,"--status","no recognizable launcher");
        System.out.println("PASS installer edge cases: post-classpath agent, stale path/options, rem tabs, duplicate refusal, missing mod/launcher");
        System.out.println("PASS installer jar: five script fixtures, root/core cwd, Unicode + space + apostrophe, status, double install/uninstall, exact restoration");
    }
}
