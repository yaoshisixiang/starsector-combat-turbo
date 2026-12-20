package io.combatturbo.install;
import java.util.*;
/** Byte-offset lexing shared by argument files and batch/shell wrappers. */
public final class LauncherTokens {
    private LauncherTokens(){}
    public record Token(int start,int end,String raw){
        public String value(){return LauncherTokens.stripOuterQuotes(raw);}
    }
    private record Word(int start,int end,String raw){}
    public static boolean bom(String s,int off){return s.length()>=off+3&&s.charAt(off)=='\u00EF'&&s.charAt(off+1)=='\u00BB'&&s.charAt(off+2)=='\u00BF';}
    public static boolean blankLine(byte[] b,int from,int to){
        if(bom(new String(b,java.nio.charset.StandardCharsets.ISO_8859_1),0))from+=3;
        for(int i=from;i<to;i++)if(b[i]!=' '&&b[i]!='\t'&&b[i]!='\r'&&b[i]!='\n')return false;
        return true;
    }
    public static String lineAt(byte[] b,int from,int to,int off){
        int s=Math.max(from,Math.min(off,to));while(s>from&&b[s-1]!='\n'&&b[s-1]!='\r')s--;
        int e=s;while(e<to&&b[e]!='\r'&&b[e]!='\n')e++;
        return new String(b,s,e-s,java.nio.charset.StandardCharsets.ISO_8859_1);
    }
    public static String stripOuterQuotes(String raw){
        int n=raw.length();
        if(n>=2&&((raw.charAt(0)=='"'&&raw.charAt(n-1)=='"')||(raw.charAt(0)=='\''&&raw.charAt(n-1)=='\''))){
            if(raw.equals("\"\"")||raw.equals("''"))return raw;
            return stripOuterQuotes(raw.substring(1,n-1));
        }
        return raw;
    }
    public static int indentOf(byte[] b,int from,int to,int off){
        int s=Math.max(from,Math.min(off,to));while(s>from&&b[s-1]!='\n'&&b[s-1]!='\r')s--;
        int e=s;while(e<to&&(b[e]==' '||b[e]=='\t'))e++;
        return s<=off&&off<=e?off-s:0;
    }
    private static int findEnd(String s,int start,int to,boolean toLineEnd,boolean backslashQuote){
        char q=0;int i=start;
        while(i<to){
            char c=s.charAt(i);
            if(q!=0){
                if(q=='\''&&c=='\''){
                    if(i+3<to&&s.charAt(i+1)=='\\'&&s.charAt(i+2)=='\''&&s.charAt(i+3)=='\''){i+=4;continue;}
                    q=0;i++;continue;
                }
                if(q=='"'){
                    if(c=='"'){
                        int bs=0;for(int k=i-1;k>=start&&s.charAt(k)=='\\';k--)bs++;
                        if((bs&1)==0)q=0;
                    }
                    i++;continue;
                }
                i++;continue;
            }
            if(c=='"'||c=='\''){q=c;i++;continue;}
            if(toLineEnd){i++;continue;}
            if(c==' '||c=='\t'||c=='\r'||c=='\n')break;
            if(backslashQuote&&c=='\\'&&i+1<to){i+=2;continue;}
            i++;
        }
        return i;
    }
    private static int findArgEnd(String s,int start,int to){
        boolean q=false;int i=start;
        while(i<to){
            char c=s.charAt(i);
            if(q){
                if(c=='"'){
                    int bs=0;for(int k=i-1;k>=start&&s.charAt(k)=='\\';k--)bs++;
                    if((bs&1)==0)q=false;
                }
                i++;continue;
            }
            if(c=='"'){q=true;i++;continue;}
            if(c==' '||c=='\t'||c=='\r'||c=='\n'||c=='\f')break;
            i++;
        }
        return i;
    }
    /** Tokens of a whole Java @argfile: quotes and #comments are line-scoped; outside quotes backslash is literal. */
    public static List<Token> argfile(String s){
        List<Token> out=new ArrayList<>();
        int n=s.length(),i=bom(s,0)?3:0;
        while(i<n){
            char c=s.charAt(i);
            if(c=='\r'||c=='\n'||c==' '||c=='\t'||c=='\f'){i++;continue;}
            if(c=='#'){while(i<n&&s.charAt(i)!='\r'&&s.charAt(i)!='\n')i++;continue;}
            int end=findArgEnd(s,i,n);
            if(end==i){i++;continue;}
            String raw=s.substring(i,end);
            out.add(new Token(i,end,raw));
            i=end;
        }
        return out;
    }
    /** Logical lines: .bat joins on a trailing ^, shell joins on a trailing unescaped backslash. Ranges include continuations and exclude line terminators. */
    public static List<int[]> logicalGroups(String work,boolean sh){
        List<int[]> out=new ArrayList<>();
        int n=work.length(),pos=0;
        while(pos<n){
            int groupStart=pos,lastLe=pos;
            while(true){
                int lineStart=pos;
                int le=lineStart;while(le<n&&work.charAt(le)!='\r'&&work.charAt(le)!='\n')le++;
                lastLe=le;
                boolean cont=false;
                if(sh){
                    int k=le-1,bs=0;while(k>=lineStart&&work.charAt(k)=='\\'){bs++;k--;}
                    cont=(bs&1)==1;
                }else{
                    int k=le-1;while(k>lineStart&&(work.charAt(k)==' '||work.charAt(k)=='\t'))k--;
                    cont=k>lineStart&&work.charAt(k)=='^';
                }
                int ne=le;
                if(ne<n&&work.charAt(ne)=='\r'&&ne+1<n&&work.charAt(ne+1)=='\n')ne+=2;else if(ne<n)ne++;
                pos=ne;
                if(!cont||pos>=n)break;
            }
            out.add(new int[]{groupStart,lastLe});
        }
        return out;
    }
    private static List<Word> lexWords(String s,int start,int end){
        List<Word> out=new ArrayList<>();
        int i=start;
        while(i<end){
            char c=s.charAt(i);
            if(c==' '||c=='\t'||c=='\r'||c=='\n'){i++;continue;}
            int e=findEnd(s,i,end,false,true);
            if(e==i)i++;
            else{out.add(new Word(i,e,s.substring(i,e)));i=e;}
        }
        return out;
    }
    public static List<Token> words(String s,int start,int end){
        List<Token> out=new ArrayList<>();
        for(Word w:lexWords(s,start,end))out.add(new Token(w.start(),w.end(),w.raw()));
        return out;
    }
}
