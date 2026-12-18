package io.combatturbo.agent.campaign;
import java.nio.file.*;import java.util.*;import java.util.zip.*;import java.lang.reflect.*;
public final class MarketTests{
 static String S=MarketFastpathPatch.S;
 static byte[] bytes(Path api,String n)throws Exception{try(var z=new ZipFile(api.toFile());var in=z.getInputStream(z.getEntry(n+".class"))){return in.readAllBytes();}}
 static Class<?> load(Path api,byte[] main)throws Exception{
  ClassLoader l=new ClassLoader(MarketTests.class.getClassLoader()){
   protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
    String n=name.replace('.','/');if(!n.equals(S)&&!n.startsWith(S+"$"))return super.loadClass(name,resolve);
    Class<?> c=findLoadedClass(name);if(c==null)try{byte[] raw=n.equals(S)?main:bytes(api,n);c=defineClass(name,raw,0,raw.length);}catch(Exception e){throw new ClassNotFoundException(name,e);}
    if(resolve)resolveClass(c);return c;
   }};return l.loadClass(S.replace('/','.'));}
 static int[] result(Class<?> c,float base,float v,int count)throws Exception{
  var s=c.getConstructor(float.class).newInstance(base);for(String name:List.of("getPercentMods","getFlatMods","getMultMods"))c.getMethod(name).invoke(s);
  for(int i=0;i<count;i++){for(String op:List.of("modifyPercent","modifyFlat","modifyMult"))c.getMethod(op,String.class,float.class).invoke(s,"k"+i,i==0?v:1.3f-i);}
  // Direct edits after the prior call, forcing dirty using vanilla's own API; never trust a size-only cache.
  c.getMethod("unmodifyFlat",String.class).invoke(s,"eMod");c.getMethod("modifyFlat",String.class,float.class).invoke(s,"eMod",3.5f);c.getMethod("unmodifyFlat",String.class).invoke(s,"eMod"); var getter=c.getMethod("getModifiedValue");getter.invoke(s);
  if(count>0){var map=(Map<?,?>)c.getMethod("getFlatMods").invoke(s);for(var mod:map.values())mod.getClass().getField("value").setFloat(mod,-v);}
  c.getMethod("setBaseValue",float.class).invoke(s,223.5f);c.getMethod("setBaseValue",float.class).invoke(s,base);
  int[] o=new int[4];int i=0;for(String g:List.of("getModifiedValue","getFlatMod","getPercentMod","getMult"))o[i++]=Float.floatToRawIntBits((Float)c.getMethod(g).invoke(s));return o;
 }
 public static void run(Path core,Map<String,byte[]> edit)throws Exception{var api=core.resolve("starfarer.api.jar");var raw=bytes(api,S);
 var p=new MarketFastpathPatch();var node=new org.objectweb.asm.tree.ClassNode();new org.objectweb.asm.ClassReader(raw).accept(node,0);
 if(p.inspectDependencies(new ClassLoader(){},node,p.inspect(node)).matched())throw new AssertionError("custom loader accepted");
 var old=load(api,raw);var neo=load(api,edit.get(S));
 float[] vals={0,-0f,1,-2.5f,Float.MIN_VALUE,Float.MAX_VALUE,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.intBitsToFloat(0x7fc00000)};
 int combos=0;for(float base:vals)for(float v:vals)for(int count:new int[]{0,1,2,5}){if(!Arrays.equals(result(old,base,v,count),result(neo,base,v,count)))throw new AssertionError("stat "+base+" "+v+" "+count);combos++;}
 var list=new ArrayList<>(List.of(1,2));var iter=MarketSnapshots.iterator(list);list.clear();if(!iter.next().equals(1)||!iter.next().equals(2))throw new AssertionError("snapshot alias");
 class Probe extends ArrayList<Object>{int seen;public Object[] toArray(){seen++;return super.toArray();}public boolean isEmpty(){throw new AssertionError("overridable shortcut");}}
 var probe=new Probe();if(MarketSnapshots.iterator(probe).hasNext()||probe.seen!=1)throw new AssertionError("overridable collection");
 System.out.println("PASS market snapshots and "+combos+" original/patched real MutableStat cases (raw bits, empty/single/multi, live map edits)");}
}