package io.combatturbo.agent.campaign;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
/** Code source only: do not attach a shared library's cost to its caller by package name. */
public final class ModAttribution {
 public record ModTag(int number,String id,String name){}
 static final ModTag VANILLA=new ModTag(0,"vanilla","Core engine"), UNKNOWN=new ModTag(1,"unknown","Unknown source"), SHARED=new ModTag(2,"shared","Shared library");
 static final int LIMIT=512;
 static final Map<Path,ModTag> paths=new ConcurrentHashMap<>();
 static final ModTag[] tags=new ModTag[LIMIT];static int next=3;
 static {tags[0]=VANILLA;tags[1]=UNKNOWN;tags[2]=SHARED;}
 static final ClassValue<ModTag> classes=new ClassValue<>(){protected ModTag computeValue(Class<?> c){try{
  var pd=c.getProtectionDomain();var s=pd==null?null:pd.getCodeSource();URL u=s==null?null:s.getLocation();
  if(u==null||!"file".equalsIgnoreCase(u.getProtocol())||!u.getHost().isEmpty())return UNKNOWN;
  Path p=Path.of(u.toURI()).toRealPath();ModTag hit=paths.get(p);if(hit!=null)return hit;
  synchronized(paths){return paths.size()>=4096?resolve(p):paths.computeIfAbsent(p,ModAttribution::resolve);}
 }catch(Throwable t){return UNKNOWN;}}};
 public static ModTag of(Class<?> c){return c==null?UNKNOWN:classes.get(c);}
 static ModTag resolve(Path p){try{
  p=p.toRealPath();String file=p.getFileName().toString().toLowerCase(Locale.ROOT);
  Path dir=Files.isDirectory(p)?p:p.getParent();
  Path d=dir;
  for(int depth=0;depth<=2&&d!=null&&d.getParent()!=null;depth++,d=d.getParent()){
   boolean canonical=d.getParent().getFileName()!=null&&d.getParent().getFileName().toString().equalsIgnoreCase("mods");
   // Unpacked development mods may live outside mods/: accept only their own
   // regular metadata file, within two directory levels of the class source.
   if(canonical||(Files.isDirectory(p)&&Files.isRegularFile(d.resolve("mod_info.json"),LinkOption.NOFOLLOW_LINKS))){
    Path info=d.resolve("mod_info.json");if(!Files.isRegularFile(info,LinkOption.NOFOLLOW_LINKS)||Files.size(info)>512*1024)return UNKNOWN;
    var fields=fields(Files.readString(info));String id=fields.get("id"),name=fields.get("name");if(id==null||name==null||id.isBlank()||name.isBlank())return UNKNOWN;
    return mod(id,name);
   }
  }
  if(dir!=null&&dir.getFileName()!=null&&dir.getFileName().toString().equalsIgnoreCase("starsector-core"))
   return Set.of("starfarer.api.jar","starfarer_obf.jar","fs.common_obf.jar").contains(file)?VANILLA:SHARED;
 }catch(Exception ignored){}return UNKNOWN;}
 // Parse quoted top-level scalar keys only. Nested metadata and comments are not attribution.
 static final Pattern TOK=Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|//[^\\r\\n]*|#[^\\r\\n]*|/\\*.*?\\*/|[{}\\[\\]:,]|[^\\s]",Pattern.DOTALL);
 static Map<String,String> fields(String json){Map<String,String> out=new HashMap<>();var t=TOK.matcher(json);int depth=0,state=0;String key="";
  while(t.find()){String v=t.group();if(v.startsWith("#")||v.startsWith("//")||v.startsWith("/*"))continue;
   if(v.equals("{")||v.equals("[")){depth++;state=0;continue;}if(v.equals("}")||v.equals("]")){depth--;state=0;continue;}if(depth!=1)continue;
   if(v.equals(",")){state=0;continue;}if(v.equals(":")){state=state==1?2:3;continue;}
   if(v.startsWith("\"")&&state==0){key=v.substring(1,v.length()-1);state=1;continue;}
   if(state==2&&v.startsWith("\"")&&(key.equals("id")||key.equals("name")))out.put(key,unquote(v));
   state=3;
  }return out;}
 static String unquote(String v){var b=new StringBuilder();for(int i=1;i<v.length()-1&&b.length()<120;i++){char c=v.charAt(i);if(c=='\\'){c=v.charAt(++i);if(c=='u'){c=(char)Integer.parseInt(v.substring(i+1,i+5),16);i+=4;}else if("nrtbf".indexOf(c)>=0)c=' ';}b.append(Character.isISOControl(c)?' ':c);}return b.toString();}
 static synchronized ModTag mod(String id,String name){for(int i=3;i<next;i++)if(tags[i].id.equals(id))return tags[i];if(next==LIMIT)return UNKNOWN;int i=next++;return tags[i]=new ModTag(i,id,name);}
 private ModAttribution(){}
}