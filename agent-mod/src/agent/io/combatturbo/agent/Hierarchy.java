package io.combatturbo.agent;
import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;
/** Transaction-local type metadata. No Class.forName, loadClass, reflection or class initialization. */
final class Hierarchy {
    static record Info(String parent,List<String> interfaces,boolean itf){}
    private final Map<String,Info> cache=new HashMap<>();
    private final ClassLoader loader;
    final boolean textureMerge;
    boolean verifiedSerializablePair(String a,String b){
        return textureMerge && ((a.equals("java/lang/String")&&b.equals("java/lang/Integer"))||(b.equals("java/lang/String")&&a.equals("java/lang/Integer")))
          && assign("java/io/Serializable",a)&&assign("java/io/Serializable",b);
    }
    Hierarchy(ClassLoader loader,ClassNode me){
        this.loader=loader;textureMerge="org/dark/shaders/util/TextureData".equals(me.name);cache.put(me.name,new Info(me.superName,me.interfaces,(me.access&Opcodes.ACC_INTERFACE)!=0));
    }
    private Info info(String n){
        Info found=cache.get(n);if(found!=null)return found;
        try(InputStream in=loader==null?ClassLoader.getPlatformClassLoader().getResourceAsStream(n+".class"):loader.getResourceAsStream(n+".class")){
            if(in==null)throw new IllegalArgumentException("missing class header: "+n);
            var x=parseHeader(in.readAllBytes(),n);
            cache.put(n,x);return x;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    /** Version-agnostic pure-Java ClassFile header parser; immune to future major versions (70, 75, etc.). */
    static Info parseHeader(byte[] bytes,String expectedName){
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes))){
            if(in.readInt()!=0xCAFEBABE)throw new IllegalArgumentException("invalid class magic: "+expectedName);
            in.readUnsignedShort(); // minor version
            in.readUnsignedShort(); // major version (ignored for future JDK compatibility)
            int cpCount=in.readUnsignedShort();
            String[] utf8=new String[cpCount];
            int[] classNameIdx=new int[cpCount];
            for(int i=1;i<cpCount;i++){
                int tag=in.readUnsignedByte();
                switch(tag){
                    case 1 -> utf8[i]=in.readUTF();
                    case 3,4,9,10,11,12,17,18 -> in.readInt();
                    case 5,6 -> { in.readLong(); i++; }
                    case 7 -> classNameIdx[i]=in.readUnsignedShort();
                    case 8,16,19,20 -> in.readUnsignedShort();
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); }
                    default -> throw new IllegalArgumentException("unsupported constant pool tag "+tag+" in "+expectedName);
                }
            }
            int access=in.readUnsignedShort();
            int thisIdx=in.readUnsignedShort();
            int superIdx=in.readUnsignedShort();
            String thisName=resolveClass(utf8,classNameIdx,thisIdx,expectedName);
            if(!expectedName.equals(thisName))throw new IllegalArgumentException("wrong header: "+expectedName);
            String superName=superIdx==0?null:resolveClass(utf8,classNameIdx,superIdx,expectedName);
            int ifCount=in.readUnsignedShort();
            List<String> ifaces=new ArrayList<>(ifCount);
            for(int i=0;i<ifCount;i++)ifaces.add(resolveClass(utf8,classNameIdx,in.readUnsignedShort(),expectedName));
            return new Info(superName,List.copyOf(ifaces),(access&Opcodes.ACC_INTERFACE)!=0);
        }catch(EOFException e){
            throw new IllegalArgumentException("truncated class header: "+expectedName,e);
        }catch(IOException e){
            throw new UncheckedIOException(e);
        }
    }
    private static String resolveClass(String[] utf8,int[] classNameIdx,int idx,String expectedName){
        if(idx<=0||idx>=classNameIdx.length)throw new IllegalArgumentException("invalid class index "+idx+" in "+expectedName);
        int nameIdx=classNameIdx[idx];
        if(nameIdx<=0||nameIdx>=utf8.length||utf8[nameIdx]==null)throw new IllegalArgumentException("invalid class name index "+nameIdx+" in "+expectedName);
        return utf8[nameIdx];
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
        if(verifiedSerializablePair(a,b))return "java/io/Serializable";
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
