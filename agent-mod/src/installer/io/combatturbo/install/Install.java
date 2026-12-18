package io.combatturbo.install;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
/** ASCII-token splice over a reversible byte-to-character mapping. No batch execution. */
public final class Install {
    static final String FLAG="-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final Pattern JAVA=Pattern.compile("(?i)(?:^|[\\s@\\\\/\"])(?:javaw?(?:\\.exe)?\"?|%java(?:_exe)?%\"?)(?=\\s)");
    static final String REL="mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final Pattern SHELL_JAVA=Pattern.compile("(?i)(?:^|\\s)\"?\\$(?:JAVA|\\{JAVA\\}|JAVACMD|\\{JAVACMD\\})\"?(?=\\s)");
    static String shellFlag(Path jar){
        String path=jar.toAbsolutePath().toString().replace(java.io.File.separatorChar,'/');
        if(path.indexOf('\n')>=0||path.indexOf('\r')>=0)throw new IllegalArgumentException("newline in launcher path");
        // Native POSIX shells parse this as exactly one argument; convert UTF-8 bytes
        // to the same reversible ISO mapping used for the original launch script.
        String token="'-javaagent:"+path.replace("'","'\\''")+"'";
        return new String(token.getBytes(StandardCharsets.UTF_8),StandardCharsets.ISO_8859_1);
    }
    // Complete arguments, including quoted spaces and an escaped POSIX apostrophe.
    static final Pattern WORD=Pattern.compile("(?:\"[^\"]*\"|'[^']*'|\\\\[^\\r\\n]|[^\\s\"'])++");
    static final Pattern REM=Pattern.compile("@?rem(?:\\s|$)");
    static final String MAIN="com.fs.starfarer.StarfarerLauncher";
    static boolean ownedJar(String token){
        if(token.length()>1&&(token.charAt(0)=='"'||token.charAt(0)=='\'')
            &&token.charAt(token.length()-1)==token.charAt(0))token=token.substring(1,token.length()-1);
        final String prefix="-javaagent:";
        if(!token.startsWith(prefix))return false;
        String path=token.substring(prefix.length()).split("=",2)[0];
        return path.substring(Math.max(path.lastIndexOf('/'),path.lastIndexOf('\\'))+1)
            .equalsIgnoreCase("combat-turbo-agent.jar");
    }
    static boolean isCanonical(String word,String flag){
        if(word.equals(flag))return true;
        char quote=flag.charAt(0);
        if(quote=='\''||quote=='"')return word.startsWith(flag.substring(0,flag.length()-1)+"=")&&word.charAt(word.length()-1)==quote;
        return word.startsWith(flag+"=");
    }
    static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    record Change(Path path,byte[] orig,byte[] next,String status){}
    public static void main(String[] a)throws Exception{
        if(a.length<1||a.length>2||!Set.of("--dry-run","--install","--uninstall","--status").contains(a[0]))throw new IllegalArgumentException("Usage: --dry-run|--install|--uninstall|--status [GAME_ROOT]");
        String mode=a[0];Path jar=Path.of(Install.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path root=(a.length==2?Path.of(a[1]):jar.getParent().getParent().getParent().getParent()).toRealPath();
        if(mode.equals("--install")&&!Files.isRegularFile(root.resolve("mods/starsector-combat-turbo/agent/combat-turbo-agent.jar")))throw new IllegalArgumentException("copy mod folder into GAME_ROOT/mods first");
        List<Change> plan=new ArrayList<>();
        Path core=root.resolve("starsector-core");
        for(Path dir:List.of(root,core)){
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS))continue;
        try(var paths=Files.list(dir)){for(Path p:paths.sorted().toList()){
            String n=p.getFileName().toString().toLowerCase(Locale.ROOT);
            boolean bat=n.endsWith(".bat"), sh=n.equals("starsector.sh")||n.equals("starsector.command");
            boolean params=dir.equals(root)&&(n.equals("vmparams")||n.equals("fr.vmparams"));
            if(!params&&!sh&&!(bat&&(n.equals("starsector.bat")||n.equals("starsector_minimal.bat")||
                 dir.equals(root)&&n.matches("(?:miko|mikohime)(?:[-_].*)?\\.bat"))))continue;
            String flag=params?FLAG:bat?"\"-javaagent:%~dp0"+(dir.equals(core)?"../":"")+REL+"\"":shellFlag(root.resolve(REL));
            if(!Files.isRegularFile(p,NOFOLLOW_LINKS))throw new IllegalArgumentException("not regular launcher: "+p);
            byte[] input=Files.readAllBytes(p);String s=new String(input,StandardCharsets.ISO_8859_1);
            if(s.indexOf(0)>=0)throw new IllegalArgumentException("unsupported binary/UTF-16 launcher: "+p);
            // Match each batch logical command separately (including caret-continued argument lines).
            Matcher groups=Pattern.compile("(?:[^\\r\\n]*" +(sh?"\\\\":"\\^") + "(?:\\r\\n|\\n|\\r))*[^\\r\\n]+").matcher(s);
            StringBuilder b=new StringBuilder();int pos=0,known=0,owned=0;
            while(groups.find()){
                String line=groups.group(),trim=line.stripLeading().toLowerCase(Locale.ROOT);
                if(trim.startsWith("::")||REM.matcher(trim).lookingAt()||trim.startsWith("#"))continue;
                Matcher java=JAVA.matcher(line), shell=SHELL_JAVA.matcher(line);
                int argsStart=java.find()?java.end():sh&&shell.find()?shell.end():0;
                if((bat||sh)&&(argsStart==0||trim.matches("(?s)@?(echo|set)(?:\\s|$).*")||!line.contains(MAIN)))continue;
                Matcher words=WORD.matcher(line).region(argsStart,line.length());
                int at=-1,start=-1,end=-1;boolean operand=false,launcher=false;
                while(words.find()){
                    String word=words.group();
                    if(word.equals("^")||word.equals("\\"))continue;
                    if(operand){operand=false;continue;}
                    if(word.equals(MAIN)){launcher=true;break;}
                    if(word.equals("-classpath")||word.equals("-cp")||word.equals("--class-path")){
                        if(at>=0)throw new IllegalArgumentException("multiple classpath options: "+p);
                        at=words.start();operand=true;continue;
                    }
                    if(Set.of("--module-path","-p","--upgrade-module-path","--add-modules","--limit-modules",
                        "--add-reads","--add-exports","--add-opens","--patch-module","--enable-native-access").contains(word)){
                        operand=true;continue;
                    }
                    if(flag.equals(word)||FLAG.equals(word)||ownedJar(word)){
                        if(start>=0)throw new IllegalArgumentException("duplicate owned tokens: "+p);
                        start=words.start();end=words.end();continue;
                    }
                    if(!word.startsWith("-")&&!word.startsWith("\"-")&&!word.startsWith("'-")&&!word.startsWith("@"))break;
                }
                if(at<0||operand||((bat||sh)&&!launcher))continue;
                known++;boolean yes=start>=0,canonical=yes&&isCanonical(line.substring(start,end),flag);if(canonical)owned++;
                String edit=line;
                // Leave users' explicit options intact when migrating a stale token.
                String replacement=flag;
                if(yes&&!canonical&&(mode.equals("--install")||mode.equals("--dry-run"))){
                    String old=line.substring(start,end);
                    char quote=old.charAt(0);
                    boolean quoted=quote=='\''||quote=='"';
                    int sep=old.indexOf('=');
                    if(sep>=0){
                        String options=old.substring(sep,old.length()-(quoted?1:0));
                        if(flag.startsWith("'"))replacement=flag.substring(0,flag.length()-1)+options.replace("'","'\\''")+"'";
                        else if(flag.startsWith("\"")&&!options.contains("\""))replacement=flag.substring(0,flag.length()-1)+options+"\"";
                        else if(params&&!options.matches("(?s).*\\s.*")&&!options.contains("\""))replacement=flag+options;
                        else throw new IllegalArgumentException("cannot safely preserve existing agent options: "+p);
                    }
                }
                if(mode.equals("--uninstall")&&yes)edit=line.substring(0,start)+line.substring(end+(end<line.length()&&line.charAt(end)==' '?1:0));
                else if((mode.equals("--install")||mode.equals("--dry-run"))&&!canonical)edit=yes?line.substring(0,start)+replacement+line.substring(end):line.substring(0,at)+flag+" "+line.substring(at);
                b.append(s,pos,groups.start()).append(edit);pos=groups.end();
            }
            if(known==0){System.out.println("SKIP unrecognized launcher: "+p.getFileName());continue;}
            b.append(s.substring(pos));byte[] next=b.toString().getBytes(StandardCharsets.ISO_8859_1);
            plan.add(new Change(p,input,next,owned+"/"+known+" launch line(s) currently installed"));
        }}}
        if(plan.isEmpty())throw new IllegalArgumentException("no recognizable launcher under "+root);
        for(Change c:plan){
            boolean diff=!Arrays.equals(c.orig,c.next);System.out.println(root.relativize(c.path)+" "+c.status+(diff?" -> "+(mode.equals("--dry-run")?"would change":"change"):" (unchanged)"));
            if(!diff||mode.equals("--dry-run")||mode.equals("--status"))continue;
            if(!Arrays.equals(Files.readAllBytes(c.path),c.orig))throw new IllegalStateException("launcher changed during planning: "+c.path);
            Path backup=c.path.resolveSibling(c.path.getFileName()+".bak-combatturbo-"+DATE.format(LocalDateTime.now())+"-"+UUID.randomUUID().toString().substring(0,8));
            Files.copy(c.path,backup,StandardCopyOption.COPY_ATTRIBUTES);
            Path tmp=Files.createTempFile(c.path.getParent(),".combatturbo-",".tmp");
            try{
                Files.copy(c.path,tmp,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.COPY_ATTRIBUTES);
                Files.write(tmp,c.next);Files.move(tmp,c.path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
        }
    }
}
