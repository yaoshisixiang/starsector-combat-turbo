package io.combatturbo.agent;
import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;
/** Transaction-local type metadata. No Class.forName, loadClass, reflection or class initialization. */
final class Hierarchy {
    private record Info(String parent,List<String> interfaces,boolean itf){}
    private final Map<String,Info> cache=new HashMap<>();
    private final ClassLoader loader;
    Hierarchy(ClassLoader loader,ClassNode me){
        this.loader=loader;cache.put(me.name,new Info(me.superName,me.interfaces,(me.access&Opcodes.ACC_INTERFACE)!=0));
    }
    private Info info(String n){
        Info found=cache.get(n);if(found!=null)return found;
        try(InputStream in=loader==null?ClassLoader.getPlatformClassLoader().getResourceAsStream(n+".class"):loader.getResourceAsStream(n+".class")){
            if(in==null)throw new IllegalArgumentException("missing class header: "+n);
            ClassReader cr=new ClassReader(in);
            if(!n.equals(cr.getClassName()))throw new IllegalArgumentException("wrong header: "+n);
            var x=new Info(cr.getSuperName(),List.of(cr.getInterfaces()),(cr.getAccess()&Opcodes.ACC_INTERFACE)!=0);
            cache.put(n,x);return x;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    private static boolean array(String n){return n.startsWith("[");}
    private static String component(String arr){return arr.substring(1);}
    private static boolean primitive(String desc){return desc.length()==1;}
    private static String ref(String d){return d.startsWith("L")?d.substring(1,d.length()-1):d;}
    private static String descriptor(String n){return array(n)?n:"L"+n+";";}
    boolean isInterface(String n){return !array(n)&&info(n).itf();}
    String parent(String n){return array(n)?"java/lang/Object":info(n).parent();}
    boolean assign(String target,String source){
        if(target.equals(source)||target.equals("java/lang/Object"))return true;
        if(array(source)){
            if(!array(target))return target.equals("java/lang/Cloneable")||target.equals("java/io/Serializable");
            String a=component(target),b=component(source);
            return primitive(a)||primitive(b)?a.equals(b):assign(ref(a),ref(b));
        }
        if(array(target))return false;
        ArrayDeque<String> q=new ArrayDeque<>();Set<String> seen=new HashSet<>();q.add(source);
        while(!q.isEmpty()){
            String n=q.remove();if(n.equals(target))return true;if(!seen.add(n))continue;
            Info m=info(n);if(m.parent()!=null)q.add(m.parent());q.addAll(m.interfaces());
        }return false;
    }
    String common(String a,String b){
        if(assign(a,b))return a;if(assign(b,a))return b;
        if(array(a)&&array(b)){
            String x=component(a),y=component(b);
            if(!primitive(x)&&!primitive(y))return "["+descriptor(common(ref(x),ref(y)));
        }
        if(array(a)||array(b)||isInterface(a)||isInterface(b))return "java/lang/Object";
        for(String n=parent(a);n!=null;n=parent(n))if(assign(n,b))return n;
        throw new IllegalStateException("no common type: "+a+", "+b);
    }
}
