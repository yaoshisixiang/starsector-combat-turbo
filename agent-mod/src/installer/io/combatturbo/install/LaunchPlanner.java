package io.combatturbo.install;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
/** Pure scan/plan logic for argument files and wrapper scripts (no file writes). */
public final class LaunchPlanner {
    private LaunchPlanner(){}
    public static final String MAIN="com.fs.starfarer.StarfarerLauncher";
    private static final Set<String> VALUE_OPTIONS=Set.of(
        "--module-path","-p","--upgrade-module-path","--add-modules","--limit-modules","--add-reads",
        "--add-exports","--add-opens","--patch-module","--enable-native-access");
    private static final Set<String> CSWITCH=Set.of("-classpath","-cp","--class-path");
    private static final Set<String> CSWITCH_EQ=Set.of("-classpath=","-cp=","--class-path=");
    private static final Set<String> BAD_MODES=Set.of("-jar","-m","--module");
    private static final Set<String> CT_PREMAIN_CLASSES=Set.of(
        "io.combatturbo.agent.AgentMain","io.combatturbo.agent.CombatTurboPremain");

    public static final class Scan {
        public boolean accepted,javaFound,classpathFound,mainFound,cpInvalid,badMode;
        public int known,owned;
        public boolean canonical;
        public LauncherTokens.Token ownedToken;
        public final List<LauncherTokens.Token> foreignTokens=new ArrayList<>();
        public int cpStart=-1,cpIndent,cpLineStart;
        public String cpNewline="\n";
        public String indent="";
        public boolean addLine;
        public boolean argfile;
    }
    public record Edit(int start,int end,String replacement){}

    /**
     * Ownership context proven from the filesystem/ledger, never from the JAR basename alone.
     * root/payload are absolute normalized paths; bases are candidate directories used to resolve relative
     * token paths (consumer Java cwd, or the launcher/argfile directory when cwd is unknown); dp0Dir expands
     * %~dp0 in wrapper tokens (null for argfiles); ledgerPost means this launcher's current bytes equal the
     * ledger post-image SHA.
     */
    public static final class Ownership {
        final Path root,payload,dp0Dir;
        final List<Path> bases;
        final boolean ledgerPost;
        Ownership(Path root,Path payload,Path dp0Dir,List<Path> bases,boolean ledgerPost){
            this.root=root;this.payload=payload;this.dp0Dir=dp0Dir;this.bases=bases;this.ledgerPost=ledgerPost;
        }
    }
    public static Ownership ownership(Path root,Path payload,Path dp0Dir,List<Path> bases,boolean ledgerPost){
        List<Path> norm=new ArrayList<>();
        if(bases!=null)for(Path b:bases){
            if(b==null)continue;Path n=b.toAbsolutePath().normalize();
            if(!norm.contains(n))norm.add(n);
        }
        return new Ownership(root.toAbsolutePath().normalize(),payload.toAbsolutePath().normalize(),
            dp0Dir==null?null:dp0Dir.toAbsolutePath().normalize(),norm,ledgerPost);
    }
    static String agentPath(String raw){
        String v=LauncherTokens.stripOuterQuotes(raw);
        if(!v.toLowerCase(Locale.ROOT).startsWith("-javaagent:"))return null;
        String p=v.substring("-javaagent:".length());
        int eq=p.indexOf('=');if(eq>=0)p=p.substring(0,eq);
        return LauncherTokens.stripOuterQuotes(p);
    }
    static boolean sameNameAgent(String pathRaw){
        String p=pathRaw.replace('\\','/');int s=p.lastIndexOf('/');String b=s>=0?p.substring(s+1):p;
        return b.equalsIgnoreCase("combat-turbo-agent.jar");
    }
    static boolean sameNorm(Path a,Path b){
        return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }
    static boolean manifestProvesCT(Path jar){
        try(ZipFile z=new ZipFile(jar.toFile())){
            ZipEntry e=z.getEntry("META-INF/MANIFEST.MF");
            if(e==null)return false;
            try(InputStream in=z.getInputStream(e)){
                Manifest m=new Manifest(in);
                Attributes a=m.getMainAttributes();
                String v=a.getValue("Premain-Class");
                if(v==null||v.trim().isEmpty())return false;
                return CT_PREMAIN_CLASSES.contains(v.trim());
            }
        }catch(Exception e){return false;}
    }
    static boolean legacyCandidate(Path root,Path c,Path modsReal){
        try{
            if(Files.isSymbolicLink(c)||!Files.isRegularFile(c,LinkOption.NOFOLLOW_LINKS))return false;
            Install.requireSafePath(root,c);
            Path real=c.toRealPath();
            if(!real.startsWith(modsReal))return false;
            return manifestProvesCT(real);
        }catch(Exception e){return false;}
    }
    /** Strict ownership: real payload identity, ledger post-image provenance, or a manifest-proven legacy JAR inside root/mods. */
    public static boolean owns(Ownership o,String raw){
        if(o==null||raw==null)return false;
        Path root=o.root,payload=o.payload,dp0Dir=o.dp0Dir;
        List<Path> bases=o.bases;
        boolean ledgerPost=o.ledgerPost;
        String pr=agentPath(raw);
        if(pr==null||pr.isEmpty())return false;
        // POSIX shell single-quote escaping (\' sequence: ' \ ' ') used by shellFlag must round-trip
        // so paths containing apostrophes still resolve to the real payload JAR.
        pr=pr.replace("'\\''","'");
        if(pr.indexOf('\0')>=0||pr.indexOf('\n')>=0||pr.indexOf('\r')>=0)return false;
        String exp=pr;
        if(exp.toLowerCase(Locale.ROOT).contains("%~dp0")){
            if(dp0Dir==null)return false;
            exp=exp.replaceAll("(?i)%~dp0",java.util.regex.Matcher.quoteReplacement(dp0Dir.toString()+File.separator));
        }
        if(exp.indexOf('%')>=0||exp.indexOf('$')>=0||exp.indexOf('`')>=0)return false;
        Path rawPath;
        try{rawPath=Path.of(exp);}catch(Exception e){return false;}
        // Shell wrappers store the absolute payload path as UTF-8 bytes but the launcher text is decoded
        // as ISO-8859-1 for byte-exact edits, so a non-ASCII path arrives as Latin-1 mojibake here.
        // Re-decode only when that interpretation exists on disk (never corrupt real Unicode paths).
        if(rawPath.isAbsolute()&&!Files.exists(rawPath,LinkOption.NOFOLLOW_LINKS)){
            boolean latin1=true;
            for(int i=0;i<exp.length();i++)if(exp.charAt(i)>0xFF){latin1=false;break;}
            if(latin1){
                String decoded=new String(exp.getBytes(StandardCharsets.ISO_8859_1),StandardCharsets.UTF_8);
                try{Path dp=Path.of(decoded);if(Files.exists(dp,LinkOption.NOFOLLOW_LINKS))rawPath=dp;}catch(Exception ignored){}
            }
        }
        List<Path> cands=new ArrayList<>();
        if(rawPath.isAbsolute()){
            cands.add(rawPath.normalize().toAbsolutePath());
        }else{
            if(bases.isEmpty())return false;
            for(Path b:bases)cands.add(b.resolve(rawPath).normalize().toAbsolutePath());
        }
        if(cands.isEmpty())return false;
        // (a) existing path resolves to the verified payload real path
        boolean payloadExists=Files.exists(payload,LinkOption.NOFOLLOW_LINKS);
        if(payloadExists){
            boolean all=true;
            for(Path c:cands){
                boolean same=false;
                try{if(Files.exists(c,LinkOption.NOFOLLOW_LINKS)&&Files.isSameFile(c,payload))same=true;}catch(IOException ignored){}
                if(!same){all=false;break;}
            }
            if(all)return true;
        }
        // (b) launcher is the ledger post-image and token path is the payload location
        if(ledgerPost){
            boolean all=true;
            for(Path c:cands)if(!sameNorm(c,payload)){all=false;break;}
            if(all)return true;
        }
        // (c) legacy JAR under root/mods with manifest-proven Combat Turbo identity
        Path modsReal=null;
        try{
            Path mods=root.resolve("mods");
            if(Files.isDirectory(mods,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(mods))modsReal=mods.toRealPath();
        }catch(IOException ignored){}
        if(modsReal!=null){
            boolean all=true;
            for(Path c:cands)if(!legacyCandidate(root,c,modsReal)){all=false;break;}
            if(all)return true;
        }
        return false;
    }
    public static boolean isCanonical(String raw,String flag){
        if(raw.equals(flag))return true;
        if(flag.startsWith("'")||flag.startsWith("\"")){
            String open=flag.substring(0,flag.length()-1);
            return raw.startsWith(open+"=")&&raw.endsWith(flag.substring(flag.length()-1));
        }
        return raw.startsWith(flag+"=");
    }
    public static String migrateToken(String raw,String flag,Path path){
        if(isCanonical(raw,flag))return raw;
        int sep=raw.indexOf('=');
        if(sep<0)return flag;
        boolean quoted=raw.startsWith("'")||raw.startsWith("\"");
        String options=raw.substring(sep,raw.length()-(quoted?1:0));
        char fq=flag.charAt(0);
        if(fq=='\''){
            String body=flag.substring(0,flag.length()-1);
            return body+options.replace("'","'\\''")+"'";
        }
        if(fq=='"'){
            if(options.contains("\""))throw new IllegalArgumentException("cannot safely preserve existing agent options: "+path);
            return flag.substring(0,flag.length()-1)+options+"\"";
        }
        for(int i=0;i<options.length();i++){
            char c=options.charAt(i);
            if(c=='"'||Character.isWhitespace(c))throw new IllegalArgumentException("cannot safely preserve existing agent options: "+path);
        }
        return flag+options;
    }
    private static String dominantNewline(String work){
        for(int i=0;i<work.length();i++){
            char c=work.charAt(i);
            if(c=='\r')return i+1<work.length()&&work.charAt(i+1)=='\n'?"\r\n":"\r";
            if(c=='\n')return "\n";
        }
        return "\n";
    }
    private static String lineNewline(String work,int off,String def){
        for(int i=off;i<work.length();i++){
            char c=work.charAt(i);
            if(c=='\r')return i+1<work.length()&&work.charAt(i+1)=='\n'?"\r\n":"\r";
            if(c=='\n')return "\n";
        }
        return def;
    }
    private static int lineStart(String work,int off){
        int s=off;while(s>0&&work.charAt(s-1)!='\n'&&work.charAt(s-1)!='\r')s--;
        return s;
    }
    private static void recordClasspath(Scan sc,String work,int start,int endOfToken,boolean inline,Path path){
        if(sc.classpathFound)throw new IllegalArgumentException("multiple classpath options: "+path);
        sc.classpathFound=true;sc.cpStart=start;
        int ls=lineStart(work,start);
        StringBuilder ind=new StringBuilder();boolean allWs=true;
        for(int i=ls;i<start;i++){char c=work.charAt(i);if(c==' '||c=='\t')ind.append(c);else{allWs=false;break;}}
        boolean trailingWs=true;
        for(int k=endOfToken;k<work.length();k++){
            char c=work.charAt(k);
            if(c=='\r'||c=='\n')break;
            if(c!=' '&&c!='\t'){trailingWs=false;break;}
        }
        sc.cpLineStart=ls;sc.addLine=allWs&&trailingWs;
        sc.indent=ind.toString();
        sc.cpIndent=ind.length();
        sc.cpNewline=lineNewline(work,start,dominantNewline(work));
    }
    static void scanAgentToken(Scan sc,LauncherTokens.Token t,String raw,Ownership own,Path path){
        String pr=agentPath(raw);
        if(pr==null||!sameNameAgent(pr))return;
        if(own!=null&&owns(own,raw)){
            if(sc.ownedToken!=null)throw new IllegalArgumentException("duplicate owned tokens: "+path);
            sc.ownedToken=t;
        }else{
            sc.foreignTokens.add(t);
        }
    }
    public static Scan analyzeArgfile(String work,String flag,Path path,Ownership own){
        Scan sc=new Scan();sc.argfile=true;
        List<LauncherTokens.Token> toks=LauncherTokens.argfile(work);
        boolean operand=false,operandIsCp=false;
        for(LauncherTokens.Token t:toks){
            String raw=t.raw(),v=t.value(),lv=v.toLowerCase(Locale.ROOT);
            if(operand){
                if(operandIsCp&&(v.startsWith("-")||v.startsWith("@")||v.isEmpty()))sc.cpInvalid=true;
                operand=false;operandIsCp=false;continue;
            }
            if(v.equals("^")||v.equals("\\"))continue;
            if(v.equals(MAIN)){sc.mainFound=true;break;}
            if(CSWITCH.contains(lv)){recordClasspath(sc,work,t.start(),t.end(),false,path);operand=true;operandIsCp=true;continue;}
            boolean eqCp=false;for(String p:CSWITCH_EQ)if(lv.startsWith(p)){eqCp=true;if(lv.length()==p.length())sc.cpInvalid=true;break;}
            if(eqCp){recordClasspath(sc,work,t.start(),t.end(),true,path);continue;}
            if(VALUE_OPTIONS.contains(lv)){operand=true;operandIsCp=false;continue;}
            if(BAD_MODES.contains(lv)){sc.badMode=true;sc.cpInvalid=true;break;}
            scanAgentToken(sc,t,raw,own,path);
        }
        sc.accepted=sc.classpathFound&&sc.mainFound&&!sc.cpInvalid&&!sc.badMode;
        finish(sc,flag);
        return sc;
    }
    public static boolean skipLine(String work,int gs,int ge,boolean sh){
        int le=gs;while(le<ge&&work.charAt(le)!='\r'&&work.charAt(le)!='\n')le++;
        String line=work.substring(gs,le).strip().toLowerCase(Locale.ROOT);
        if(line.startsWith("::"))return true;
        if(line.matches("@?rem(?:\\s|$).*"))return true;
        if(sh&&line.startsWith("#"))return true;
        if(line.matches("@?(?:echo|set)(?:\\s|$).*"))return true;
        if(line.startsWith("&")||line.startsWith("||")||line.startsWith("|"))return true;
        return false;
    }
    public static int javaArgsStart(String work,int gs,int ge,boolean sh){
        List<LauncherTokens.Token> toks=LauncherTokens.words(work,gs,ge);
        for(int k=0;k<toks.size();k++){
            LauncherTokens.Token t=toks.get(k);
            String v=t.value();String lv=v.toLowerCase(Locale.ROOT);
            if(lv.equals("^")||lv.equals("\\"))continue;
            String norm=lv.replace('\\','/');int s=norm.lastIndexOf('/');
            String base=s>=0?norm.substring(s+1):norm;
            if(base.equals("java")||base.equals("java.exe")||base.equals("javaw")||base.equals("javaw.exe")
               ||base.equals("$java")||base.equals("$javacmd")||base.equals("${java}")||base.equals("${javacmd}")
               ||base.equals("%java%")||base.equals("%javacmd%")){
                return t.end();
            }
        }
        return -1;
    }
    public static Scan analyzeWrapper(String work,String flag,boolean sh,Path path,Ownership own){
        Scan sc=new Scan();
        for(int[] g:LauncherTokens.logicalGroups(work,sh)){
            int gs=g[0],ge=g[1];
            if(skipLine(work,gs,ge,sh))continue;
            String text=work.substring(gs,ge);
            if(!text.contains(MAIN))continue;
            int args=javaArgsStart(work,gs,ge,sh);
            if(args<=gs)continue;
            sc.javaFound=true;
            // local scan for this logical invocation, merged into the file-level result
            Scan line=new Scan();
            boolean operand=false,operandIsCp=false;
            for(LauncherTokens.Token t:LauncherTokens.words(work,args,ge)){
                String raw=t.raw(),v=t.value(),lv=v.toLowerCase(Locale.ROOT);
                if(operand){
                    if(operandIsCp&&(v.startsWith("-")||v.startsWith("@")||v.isEmpty()))line.cpInvalid=true;
                    operand=false;operandIsCp=false;continue;
                }
                if(lv.equals("^")||lv.equals("\\"))continue;
                if(v.equals(MAIN)){line.mainFound=true;break;}
                if(CSWITCH.contains(lv)){recordClasspath(line,work,t.start(),t.end(),false,path);operand=true;operandIsCp=true;continue;}
                boolean eqCp=false;for(String p:CSWITCH_EQ)if(lv.startsWith(p)){eqCp=true;if(lv.length()==p.length())line.cpInvalid=true;break;}
                if(eqCp){recordClasspath(line,work,t.start(),t.end(),true,path);continue;}
                if(VALUE_OPTIONS.contains(lv)){operand=true;operandIsCp=false;continue;}
                if(BAD_MODES.contains(lv)){line.badMode=true;line.cpInvalid=true;break;}
                scanAgentToken(sc,t,raw,own,path);
            }
            boolean ok=line.classpathFound&&line.mainFound&&!line.cpInvalid&&!line.badMode;
            if(ok){
                sc.classpathFound=true;sc.mainFound=true;
                if(sc.cpStart<0&&line.cpStart>=0){
                    sc.cpStart=line.cpStart;sc.cpIndent=line.cpIndent;sc.indent=line.indent;
                    sc.cpLineStart=line.cpLineStart;sc.cpNewline=line.cpNewline;sc.addLine=line.addLine;
                }
            }else if(line.cpInvalid||line.badMode){
                sc.cpInvalid=true;
            }
        }
        sc.accepted=sc.classpathFound&&sc.mainFound&&!sc.cpInvalid&&!sc.badMode;
        finish(sc,flag);
        return sc;
    }
    private static void finish(Scan sc,String flag){
        sc.known=sc.accepted?1:0;
        sc.canonical=sc.accepted&&sc.ownedToken!=null&&isCanonical(sc.ownedToken.raw(),flag);
        sc.owned=sc.canonical?1:0;
    }
    public static List<Edit> installEdits(Scan sc,String flag,byte[] orig,Path path){
        List<Edit> out=new ArrayList<>();
        if(!sc.accepted||!sc.foreignTokens.isEmpty())return out;
        if(sc.ownedToken!=null){
            String raw=sc.ownedToken.raw();
            if(sc.canonical)return out;
            out.add(new Edit(sc.ownedToken.start(),sc.ownedToken.end(),migrateToken(raw,flag,path)));
            return out;
        }
        if(sc.cpStart<0)return out;
        String work=new String(orig,StandardCharsets.ISO_8859_1);
        boolean ownLine=sc.argfile&&sc.addLine&&indentOnly(work,sc.cpLineStart,sc.cpStart);
        if(ownLine){
            String nl=sc.cpNewline==null?"\n":sc.cpNewline;
            out.add(new Edit(sc.cpStart,sc.cpStart,flag+nl+sc.indent));
        }else{
            out.add(new Edit(sc.cpStart,sc.cpStart,flag+" "));
        }
        return out;
    }
    private static boolean indentOnly(String work,int ls,int off){
        for(int i=ls;i<off;i++){char c=work.charAt(i);if(c!=' '&&c!='\t')return false;}
        return true;
    }
    public static List<Edit> uninstallEdits(Scan sc,String flag,byte[] orig){
        List<Edit> out=new ArrayList<>();
        if(!sc.accepted||sc.ownedToken==null||!sc.foreignTokens.isEmpty())return out;
        String work=new String(orig,StandardCharsets.ISO_8859_1);
        LauncherTokens.Token t=sc.ownedToken;
        int ls=lineStart(work,t.start()),le=t.end();
        while(le<work.length()&&work.charAt(le)!='\r'&&work.charAt(le)!='\n')le++;
        boolean before=indentOnly(work,ls,t.start());
        boolean after=true;for(int i=t.end();i<le;i++){if(work.charAt(i)!=' '&&work.charAt(i)!='\t'){after=false;break;}}
        if(before&&after&&le<work.length()){
            int e=le;if(work.charAt(e)=='\r'&&e+1<work.length()&&work.charAt(e+1)=='\n')e+=2;else e++;
            out.add(new Edit(ls,e,""));
        }else{
            int e=t.end();if(e<work.length()&&work.charAt(e)==' ')e++;
            out.add(new Edit(t.start(),e,""));
        }
        return out;
    }
    public static byte[] apply(byte[] orig,List<Edit> edits){
        List<Edit> sorted=new ArrayList<>(edits);
        sorted.sort((a,b)->Integer.compare(b.start(),a.start()));
        byte[] cur=orig;
        for(Edit e:sorted){
            if(e.start()<0||e.end()<e.start()||e.end()>cur.length)throw new IllegalArgumentException("invalid edit range");
            byte[] rep=e.replacement().getBytes(StandardCharsets.ISO_8859_1);
            byte[] next=new byte[cur.length-(e.end()-e.start())+rep.length];
            System.arraycopy(cur,0,next,0,e.start());
            System.arraycopy(rep,0,next,e.start(),rep.length);
            System.arraycopy(cur,e.end(),next,e.start()+rep.length,cur.length-e.end());
            cur=next;
        }
        return cur;
    }
    public static String argfileInsertDetail(Scan sc,String flag){
        return sc.addLine?"insert line '"+flag+"' immediately before -classpath line":"insert '"+flag+" ' before -classpath";
    }
}
