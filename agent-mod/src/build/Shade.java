import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
/** Relocate classes AND typed references in the agent; drop module descriptors/signatures. */
public class Shade {
    static final Remapper R=new Remapper(){@Override public String map(String s){return s.startsWith("org/objectweb/asm/")?"io/combatturbo/shaded/"+s:s;}};
    static void emit(Path dest,byte[] input)throws Exception{
        ClassReader cr=new ClassReader(input);if(cr.getClassName().equals("module-info"))return;
        ClassWriter cw=new ClassWriter(0);cr.accept(new ClassRemapper(cw,R),0);
        Path file=dest.resolve(R.map(cr.getClassName())+".class");Files.createDirectories(file.getParent());
        Files.write(file,cw.toByteArray(),StandardOpenOption.CREATE_NEW);
    }
    public static void main(String[] args)throws Exception{
        Path dest=Path.of(args[0]);try(var walk=Files.walk(Path.of(args[1]))){for(var p:walk.filter(x->x.toString().endsWith(".class")).toList())emit(dest,Files.readAllBytes(p));}
        for(int i=2;i<args.length;i++)try(var j=new JarFile(args[i])){
            for(var e:j.stream().filter(x->x.getName().startsWith("org/objectweb/asm/")&&x.getName().endsWith(".class")).toList())try(var in=j.getInputStream(e)){emit(dest,in.readAllBytes());}
        }
    }
}
