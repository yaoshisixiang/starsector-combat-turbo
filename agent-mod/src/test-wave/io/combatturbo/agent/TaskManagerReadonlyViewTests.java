package io.combatturbo.agent;

import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.TaskManagerReadonlyViewPatch.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static org.objectweb.asm.Opcodes.*;

public class TaskManagerReadonlyViewTests {
    static final TaskManagerReadonlyViewPatch PATCH=new TaskManagerReadonlyViewPatch();
    static void ok(boolean test,String message){if(!test)throw new AssertionError(message);}
    static class Game extends URLClassLoader {
        final Map<String,byte[]> edits;
        Game(URL[] urls,Map<String,byte[]> edits){super(urls,TaskManagerReadonlyViewTests.class.getClassLoader());this.edits=edits;}
        @Override protected Class<?> findClass(String name)throws ClassNotFoundException{
            var b=edits.get(name.replace('.','/'));
            return b==null?super.findClass(name):defineClass(name,b,0,b.length);
        }
        @Override public java.io.InputStream getResourceAsStream(String n){
            var b=edits.get(n.substring(0,n.length()-6));
            return b==null?super.getResourceAsStream(n):new java.io.ByteArrayInputStream(b);
        }
    }
    static byte[] read(Game g,String n)throws Exception{
        try(var in=g.getResourceAsStream(n+".class")){return in.readAllBytes();}
    }
    static byte[] bytes(ClassNode n){var w=new ClassWriter(0);n.accept(w);return w.toByteArray();}
    static byte[] apply(Game g,String n,byte[] in){
        var engine=new PatchEngine(new Config(new Properties()),List.of(PATCH));
        return engine.transform(g,n,null,null,in);
    }
    static void rejected(Game g,String n,byte[] in){
        ok(apply(g,n,in)==null,"drift must emit no bytes "+n);
        ok(TurboRuntime.entry(ID).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"drift status");
    }
    static Class<?> cls(Game g,String n)throws Exception{return Class.forName(n.replace('/','.'),false,g);}
    @SuppressWarnings({"unchecked","rawtypes"}) static class Side {
        final Object caller,manager;
        final Class<?> t,e;
        final Constructor<?> task;
        final Field list;
        final List<Method> queries=new ArrayList<>();
        Side(Game g,ClassNode original,List<?> values)throws Exception{
            String C=companion(VersionProfile.detect(g).isRc10());
            Class<?> mc=cls(g,M),cc=cls(g,C);
            ok(mc.getClassLoader()==g && cc.getClassLoader()==g,"original and edited specimens must be loaded in isolated fixtures");
            t=cls(g,T);e=cls(g,E);
            var uf=Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            uf.setAccessible(true);var u=(sun.misc.Unsafe)uf.get(null);
            manager=u.allocateInstance(mc);
            list=mc.getDeclaredField(backing(original));list.setAccessible(true);list.set(manager,values);
            caller=cc.getConstructor(mc).newInstance(manager);
            task=t.getDeclaredConstructor(e,cls(g,T+"$Oo"),float.class,int.class,boolean.class);task.setAccessible(true);
            for(var q:queries(BytecodeChecks.read(read(g,C)))){ // called only on original resources
                queries.add(q.method().desc.equals("()Z")?cc.getDeclaredMethod(q.method().name):cc.getDeclaredMethod(q.method().name,e));
            }
        }
        Object type(String k){return k==null?null:Enum.valueOf((Class)e,k);}
        Object build(String kind,float value,float assigned)throws Exception{
            var out=task.newInstance(type(kind),null,value,0,false);
            // Discover the assigned count field from its getter rather than via obfuscated name.
            Field f=t.getDeclaredField(assignedField);f.setAccessible(true);f.setFloat(out,assigned);
            return out;
        }
        Object run(int ix,String arg)throws Exception{
            var m=queries.get(ix);
            try{return m.getParameterCount()==0?m.invoke(caller):m.invoke(caller,type(arg));}
            catch(InvocationTargetException x){return x.getCause().getClass();}
        }
    }
    static String assignedField;
    public static void main(String[] args)throws Exception{
        URL[] urls;
        try(var s=Files.list(Path.of(args[0]))){urls=s.filter(x->x.toString().endsWith(".jar")).map(x->{try{return x.toUri().toURL();}catch(Exception e){throw new RuntimeException(e);}}).toArray(URL[]::new);}
        try(var g=new Game(urls,Map.of())){
            String C=companion(VersionProfile.detect(g).isRc10());
            var originals=Map.of(M,read(g,M),C,read(g,C));
            var mc=BytecodeChecks.read(originals.get(M));
            var cc=BytecodeChecks.read(originals.get(C));
            var taskNode=BytecodeChecks.read(read(g,T));
            var q=queries(cc);
            var getter=(MethodInsnNode)q.stream().map(Query::predicate).flatMap(List::stream)
                .filter(x->x instanceof MethodInsnNode y&&y.desc.equals("()F")).findFirst().orElseThrow();
            assignedField=((FieldInsnNode)ops(taskNode.methods.stream().filter(x->x.name.equals(getter.name)&&x.desc.equals(getter.desc)).findFirst().orElseThrow()).get(1)).name;
            var both=new HashMap<String,byte[]>();
            for(String n:List.of(M,C)){
                byte[] b=apply(g,n,originals.get(n));ok(b!=null,"real transform "+n+" "+TurboRuntime.snapshot());both.put(n,b);
            }
            var callerOut=BytecodeChecks.read(both.get(C));
            // Check all untouched methods, including the riskier float advance,
            // at the ASM instruction level by replaying the emitter from pristine input.

            for(int i=0;i<cc.methods.size();i++){
                var orig=cc.methods.get(i);
                if(q.stream().noneMatch(x->x.method()==orig)){
                    ok(ops(orig).size()==ops(callerOut.methods.get(i)).size(),"unmodified caller instruction count");
                    if(orig.desc.equals("(F)V"))ok(ShapePatch.count(ops(callerOut.methods.get(i)),x->call(x,INVOKEVIRTUAL,M,"getAllTasks",GET))==1,"float preserves snapshot");
                }
            }
            for(int qi=0;qi<4;qi++){
                var d=BytecodeChecks.read(originals.get(C));var m=queries(d).get(qi).method();
                var a=ops(m);m.instructions.set(a.get(a.size()-5-2),new InsnNode(ICONST_0));
                var b=bytes(d);rejected(g,C,b);
                try(var deps=new Game(urls,Map.of(C,b))){rejected(deps,M,originals.get(M));}
            }
            var m=mc.methods.stream().filter(x->x.name.equals("getAllTasks")).findFirst().orElseThrow();
            m.instructions.insert(new InsnNode(NOP));var md=bytes(mc);
            rejected(g,M,md);
            try(var deps=new Game(urls,Map.of(M,md))){rejected(deps,C,originals.get(C));}
            var pg=taskNode.methods.stream().filter(x->x.name.equals(getter.name)&&x.desc.equals(getter.desc)).findFirst().orElseThrow();
            pg.instructions.insert(new InsnNode(NOP));
            try(var deps=new Game(urls,Map.of(T,bytes(taskNode)))){for(String n:List.of(M,C))rejected(deps,n,originals.get(n));}
            differential(urls,originals,both,BytecodeChecks.read(originals.get(M)));
        }
    }
    @SuppressWarnings({"unchecked","rawtypes"}) static void differential(URL[] urls,Map<String,byte[]> originals,Map<String,byte[]> edits,ClassNode mc)throws Exception{
        class RuntimeGame extends Game {
            RuntimeGame(Map<String,byte[]> b){super(urls,b);}
            // Test-only JVM compatibility. The transformer still sees original
            // jar bytes via resources; only defineClass sees legalized names.
            @Override protected Class<?> findClass(String name)throws ClassNotFoundException{
                String internal=name.replace('.','/');
                if(!internal.startsWith("com/fs/"))return super.findClass(name);
                byte[] b=edits.get(internal);
                if(b==null){
                    URL resource=findResource(internal+".class");
                    if(resource==null)throw new ClassNotFoundException(name);
                    try(var in=resource.openStream()){b=in.readAllBytes();}
                    catch(java.io.IOException ex){throw new ClassNotFoundException(name,ex);}
                }
                var remap=new org.objectweb.asm.commons.Remapper(){
                    private String legal(String n){return n.replace(".","$ioct$dot$");}
                    @Override public String mapFieldName(String o,String n,String d){return legal(n);}
                    @Override public String mapMethodName(String o,String n,String d){return legal(n);}
                };
                var w=new ClassWriter(0);
                new ClassReader(b).accept(new org.objectweb.asm.commons.ClassRemapper(w,remap),ClassReader.SKIP_DEBUG);
                b=w.toByteArray();
                return defineClass(name,b,0,b.length);
            }
            @Override public java.io.InputStream getResourceAsStream(String n) {
                var b=originals.get(n.substring(0,n.length()-6));
                return b==null?super.getResourceAsStream(n):new java.io.ByteArrayInputStream(b);
            }
        }
        String C=edits.containsKey(C_RC10)?C_RC10:TaskManagerReadonlyViewPatch.C;
        try(var g0=new RuntimeGame(Map.of());var g1=new RuntimeGame(edits);var g2=new RuntimeGame(Map.of(C,edits.get(C)))){
            var sides=new ArrayList<Side>();
            for(var g:List.of(g0,g1,g2))sides.add(new Side(g,mc,new ArrayList<>()));
            var rng=new Random(32407);
            String[] kinds={null,"STRIKE","STRIKE_FORCE","CONTROL","CAPTURE","AVOID"};
            float[] edge={Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,-0f,0f,-2f,2f};
            int checked=0;
            for(int i=0;i<512;i++){
                for(var s:sides)s.list.set(s.manager,i%2==0?new ArrayList<>():new LinkedList<>());
                for(int j=rng.nextInt(12);j>0;j--){
                    String k=kinds[rng.nextInt(kinds.length)];
                    float a=edge[rng.nextInt(edge.length)],b=edge[rng.nextInt(edge.length)];
                    boolean bad=rng.nextInt(17)==0;
                    for(var s:sides)((List)s.list.get(s.manager)).add(bad?null:s.build(k,a,b));
                }
                for(int q=0;q<4;q++){
                    String arg=kinds[rng.nextInt(kinds.length)];
                    Object base=sides.get(0).run(q,arg);
                    for(int n=1;n<3;n++)ok(base.equals(sides.get(n).run(q,arg)),"differential case "+i+"/"+q+"/"+n);
                    checked+=2;
                }
            }
            for(var s:sides){
                var own=new LinkedList<>();own.add(s.build("STRIKE",1f,0f));s.list.set(s.manager,own);
                var getter=s.manager.getClass().getMethod("getAllTasks");
                List result=(List)getter.invoke(s.manager);
                ok(result!=own&&result.size()==1,"detached copy");
                result.clear();ok(own.size()==1,"copy stays mutable");
                own.clear();ok(((List)getter.invoke(s.manager)).isEmpty(),"copy not reused");
            }
            // Fail if a non-indexed backing list itself receives an indexed read.
            class NoIndexedGet extends LinkedList<Object> {
                @Override public Object get(int i){throw new AssertionError("non-RandomAccess live read");}
            }
            for(var s:sides){
                var list=new NoIndexedGet();list.add(s.build("STRIKE",1f,0f));s.list.set(s.manager,list);
            }
            for(int q=0;q<4;q++)for(int n=1;n<3;n++)
                ok(sides.get(0).run(q,"STRIKE").equals(sides.get(n).run(q,"STRIKE")),"no direct index on linked backing");
            // Force a list shrink strictly between the bounds test and live get, not a timing lottery.
            var race=BytecodeChecks.read(edits.get(C));
            for(var m:race.methods)for(var op:m.instructions.toArray())if(op instanceof MethodInsnNode inv&&
                inv.owner.equals(LIST)&&inv.name.equals("get")&&inv.desc.equals("(I)Ljava/lang/Object;")){
                var inject=new InsnList();inject.add(new InsnNode(DUP2));inject.add(new InsnNode(POP));
                inject.add(new MethodInsnNode(INVOKEINTERFACE,LIST,"clear","()V",true));m.instructions.insertBefore(op,inject);m.maxStack+=2;
            }
            try(var shrinking=new RuntimeGame(Map.of(C,bytes(race),M,edits.get(M)))){
                var s=new Side(shrinking,mc,new ArrayList<>());
                for(int qx=0;qx<4;qx++){((List)s.list.get(s.manager)).add(s.build("STRIKE",1f,0f));
                    ok(s.run(qx,"STRIKE").equals(Boolean.FALSE),"shrink must restart original query "+qx);}
            }
            var fixed=sides.get(1);
            ok(fixed.manager.getClass().getMethod(VIEW).invoke(fixed.manager)==fixed.list.get(fixed.manager),"synthetic accessor returns backing field");
            var instrumented=BytecodeChecks.read(edits.get(M));
            var snap=instrumented.methods.stream().filter(m->m.name.equals("getAllTasks")&&m.desc.equals(GET)).findFirst().orElseThrow();
            // Throw only on attempted snapshot. With the same game task data,
            // all four query fast paths must still return true.
            snap.instructions.clear();
            snap.instructions.add(new InsnNode(ACONST_NULL));
            snap.instructions.add(new InsnNode(ATHROW));
            snap.localVariables=null;
            try(var hot=new RuntimeGame(Map.of(M,bytes(instrumented),C,edits.get(C)))){
                var h=new Side(hot,mc,new ArrayList<>());
                var strike=h.build("STRIKE",1f,0f);
                var force=h.build("STRIKE_FORCE",1f,0f);
                for(var task:List.of(strike,force))((List)h.list.get(h.manager)).add(task);
                for(int q=0;q<4;q++)ok(h.run(q,"STRIKE").equals(Boolean.TRUE),"ArrayList query bypasses snapshot "+q);
                var linked=new LinkedList<>((List)h.list.get(h.manager));
                h.list.set(h.manager,linked);
                for(int q=0;q<4;q++)ok(h.run(q,"STRIKE")==NullPointerException.class,"linked query uses snapshot "+q);
            }
            System.out.println("PASS task-view: real game classes verified / both class and all pure caller drift rejections / "+checked+" query comparisons / detached mutable copy / ArrayList and LinkedList / missing bridge fallback / 4 forced interleaved shrinks");
        }
    }
}




