package io.combatturbo.agent;

import com.sun.management.ThreadMXBean;
import io.combatturbo.agent.TurboRuntime.State;
import java.lang.invoke.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.Wave3Tess.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

public final class TessWaveTests {
   static byte[] vectorSubclass() {
      var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);
      w.visit(V17,ACC_PUBLIC,"org/lwjgl/util/vector/TessTestVector",null,V,null);
      var m=w.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
      m.visitCode();m.visitVarInsn(ALOAD,0);m.visitMethodInsn(INVOKESPECIAL,V,"<init>","()V",false);
      m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();
      w.visitEnd();return w.toByteArray();
   }
   static byte[] glMock() {
      ClassWriter var0 = new ClassWriter(ClassWriter.COMPUTE_MAXS);
      var0.visit(V17, ACC_PUBLIC|ACC_FINAL, "org/lwjgl/opengl/GL11", null, "java/lang/Object", null);

      for (String var2 : List.of("glBegin", "glVertex3d", "glColor3d", "glEnd")) {
         String var3 = var2.equals("glBegin") ? "(I)V" : (var2.equals("glEnd") ? "()V" : "(DDD)V");
         MethodVisitor var4 = var0.visitMethod(ACC_PUBLIC|ACC_STATIC, var2, var3, null, null);
         var4.visitCode();
         if (var3.equals("(I)V")) {
            var4.visitVarInsn(ILOAD, 0);
         }

         if (var3.equals("(DDD)V")) {
            for (byte var5 = 0; var5 < 6; var5 += 2) {
               var4.visitVarInsn(DLOAD, var5);
            }
         }

         var4.visitMethodInsn(INVOKESTATIC, Mock.class.getName().replace('.', '/'), var2, var3, false);
         var4.visitInsn(RETURN);
         var4.visitMaxs(0, 0);
         var4.visitEnd();
      }

      var0.visitEnd();
      return var0.toByteArray();
   }

   static URL[] urls(Path var0) throws Exception {
      URL[] var2;
      try (Stream<Path> var1 = Files.list(var0)) {
         var2 = var1.filter(var0x -> var0x.toString().endsWith(".jar")).sorted().map(var0x -> {
            try {
               return var0x.toUri().toURL();
            } catch (Exception var2x) {
               throw new RuntimeException(var2x);
            }
         }).toArray(URL[]::new);
      }

      return var2;
   }

   static void eq(Object var0, Object var1, String var2) {
      if (!Objects.equals(var0, var1)) {
         throw new AssertionError(var2 + " expected " + var0 + " actual " + var1);
      }
   }

   static void need(boolean var0, String var1) {
      if (!var0) {
         throw new AssertionError(var1);
      }
   }

   static void run(URL[] var0) throws Exception {
      final boolean rc10;
      try(var discovery=new Loader(var0,false,null,null)){rc10=discovery.rc10;}
      String bounds=boundsOwner(rc10), callback=callbackOwner(rc10);
      // RC8 has an unrelated util/P; the stack inventory must not count it.
      try(var scope=(rc10?VersionProfile.RC10:VersionProfile.RC8).enter()){
         var patch=Wave3Tess.patches().get(0);
         need(patch.targetCandidateFilter(callback),"same-version callback candidate");
         need(!patch.targetCandidateFilter(callbackOwner(!rc10)),"opposite-version callback excluded");
         need(!patch.targetCandidateFilter(boundsOwner(!rc10)),"opposite-version bounds excluded");
      }

      try (
         Loader var1 = new Loader(var0, false, null, null);
         Loader var2 = new Loader(var0, true, null, null);
      ) {
         Fixture var3 = new Fixture(var1);
         Fixture var4 = new Fixture(var2);
         float[][] var5 = new float[][]{
            {0.0F, 0.0F, 4.0F, 0.0F, 4.0F, 4.0F, 0.0F, 4.0F},
            {0.0F, 0.0F, 4.0F, 0.0F, 4.0F, 3.0F, 2.0F, 1.0F, 0.0F, 4.0F},
            {0.0F, 0.0F, 4.0F, 4.0F, 4.0F, 0.0F, 0.0F, 4.0F},
            {-0.0F, -0.0F, 3.0F, 0.0F, 3.0F, 3.0F, -0.0F, 3.0F},
            {0.0F, 0.0F, 1.0F, 0.0F, 2.0F, 0.0F}
         };

         for (int var6 = 0; var6 < var5.length; var6++) {
            Object var7 = var3.bounds(var5[var6]);
            Object var8 = var4.bounds(var5[var6]);
            float var9 = Float.intBitsToFloat(2143363909);
            float var10 = -0.0F;
            float var11 = 0.98765F;
            List<String> var12 = var3.trace(var7, var9, var10, var11);
            if (var6 == 2) {
               need(
                  var12.stream()
                     .anyMatch(
                        var0x -> var0x.equals(
                              "color:"
                                 + Mock.bits(1.0)
                                 + ":"
                                 + Mock.bits(1.0)
                                 + ":"
                                 + Mock.bits(1.0)
                           )
                     ),
                  "GLU combine exercised"
               );
            }

            eq(var12, var4.trace(var8, var9, var10, var11), "original vs miss");
            Object var13 = var4.cached(var8);
            need(var13!=null,"published polygon "+var6);

            eq(var12, var4.trace(var8, var9, var10, var11), "original vs hit");
            need(var13 == var4.cached(var8), "cache reused");

            for (int var14 = 0; var14 < var12.size(); var14++) {
               if (((String)var12.get(var14)).startsWith("vertex")) {
                  need(((String)var12.get(var14 + 1)).startsWith("color"), "vertex before color");
               }
            }

            eq(var3.trace(var7, var9, 0.0F, var11), var4.trace(var8, var9, 0.0F, var11), "RGB sign invalidation");
            need(var13 != var4.cached(var8), "raw signed zero miss");
            var13 = var4.cached(var8);
            float var64 = Float.intBitsToFloat(2143363910);
            eq(var3.trace(var7, var64, 0.0F, var11), var4.trace(var8, var64, 0.0F, var11), "RGB NaN payload invalidation");
            need(var13 != var4.cached(var8), "raw NaN payload miss");
            var13 = var4.cached(var8);

            eq(var3.trace(var7, 1.0F, 2.0F, 3.0F), var4.trace(var8, 1.0F, 2.0F, 3.0F), "reflect same RGB baseline");
            var13 = var4.cached(var8);
            for (Fixture var16 : List.of(var3, var4)) {
               Object var17 = var16 == var3 ? var7 : var8;
               var16.x.setFloat(var16.p1.get(var16.list(var17).get(0)), -2.0F);
            }

            eq(var3.trace(var7, 1.0F, 2.0F, 3.0F), var4.trace(var8, 1.0F, 2.0F, 3.0F), "edited p1");
            need(var13 != var4.cached(var8), "p1 miss");
            var13 = var4.cached(var8);

            for (Fixture var68 : List.of(var3, var4)) {
               Object var69 = var68 == var3 ? var7 : var8;
               var68.y.setFloat(var68.p2.get(var68.list(var69).get(0)), 1.0F);
            }

            eq(var3.trace(var7, 1.0F, 2.0F, 3.0F), var4.trace(var8, 1.0F, 2.0F, 3.0F), "edited p2");
            need(var13 != var4.cached(var8), "p2 miss");
            var13 = var4.cached(var8);
            var3.add.invoke(var7, 0.0F, 0.0F, 1.0F, 5.0F);
            var4.add.invoke(var8, 0.0F, 0.0F, 1.0F, 5.0F);
            eq(var3.trace(var7, 1.0F, 2.0F, 3.0F), var4.trace(var8, 1.0F, 2.0F, 3.0F), "addSegment");
            need(var13 != var4.cached(var8), "segment count miss");
            Object var67 = var4.clone.invoke(var8);
            eq(null, var4.cached(var67), "clone carrier cleared");
            eq(var3.trace(var7, 1.0F, 2.0F, 3.0F), var4.trace(var67, 1.0F, 2.0F, 3.0F), "clone equivalent");
            var3.clear.invoke(var7);
            var4.clear.invoke(var8);
            eq(var3.fail(var7).getClass(), var4.fail(var8).getClass(), "empty behavior");
         }

         eq(var3.fail(null).getClass(), var4.fail(null).getClass(), "null bounds");
         Object var52 = var3.bounds(var5[0]);
         Object var54 = var4.bounds(var5[0]);
         var3.list(var52).set(0, null);
         var4.list(var54).set(0, null);
         eq(var3.fail(var52).getClass(), var4.fail(var54).getClass(), "null segment");
         eq(null, var4.cached(var54), "null not cached");
         Mock.interrupt = 2;
         var54 = var4.bounds(var5[0]);
         eq(AssertionError.class, var4.fail(var54).getClass(), "uncaught callback Error");
         eq(null, var4.cached(var54), "interrupted run not cached");
         Mock.interrupt = 1;
         PrintStream var57 = System.err;
         ByteArrayOutputStream var58 = new ByteArrayOutputStream();

         try (PrintStream var59 = new PrintStream(var58)) {
            System.setErr(var59);
            var4.render(var54, 1.0F, 2.0F, 3.0F);
         } finally {
            System.setErr(var57);
            Mock.interrupt = 0;
         }

         need(var58.toString().contains("mock callback interrupted"), "GLU swallowed callback exception");
         eq(null, var4.cached(var54), "GLU error run not cached");
         var52 = var3.bounds(var5[0]);
         var54 = var4.bounds(var5[0]);
         var3.segments.set(var52, new LinkedList<>(var3.list(var52)));
         var4.segments.set(var54, new LinkedList<>(var4.list(var54)));
         eq(var3.trace(var52, 1.0F, 2.0F, 3.0F), var4.trace(var54, 1.0F, 2.0F, 3.0F), "non-ArrayList fallback");
         eq(null, var4.cached(var54), "non-ArrayList not cached");
         var52=var3.bounds(var5[0]);var54=var4.bounds(var5[0]);
         var rawVec=var1.cls("org/lwjgl/util/vector/TessTestVector").getConstructor().newInstance();
         var3.x.setFloat(rawVec,2.25f);var3.y.setFloat(rawVec,0.25f);
         var3.p1.set(var3.list(var52).get(0),rawVec);
         var patchedVec=var2.cls("org/lwjgl/util/vector/TessTestVector").getConstructor().newInstance();
         var4.x.setFloat(patchedVec,2.25f);var4.y.setFloat(patchedVec,0.25f);
         var4.p1.set(var4.list(var54).get(0),patchedVec);
         eq(var3.trace(var52,1,2,3),var4.trace(var54,1,2,3),"Vec subclass fallback with nontrivial coordinates");
         eq(null,var4.cached(var54),"Vec subclass not cached");
         eq(
            Set.of("com/fs/starfarer/util/Tesselator", bounds, callback),
            var2.patched,
            "three classes verified and patched"
         );
         need(var2.skipped.isEmpty(), "no unexpected fail-open");
      }

      for (String var45 : List.of(
         "com/fs/starfarer/util/Tesselator",
         bounds,
         callback,
         bounds+"$o",
         "com/fs/starfarer/util/Object",
         "org/lwjgl/util/vector/Vector2f",
         "org/lwjgl/util/glu/tessellation/GLUtessellatorImpl"
      )) {
         try (Loader var47 = new Loader(var0, true, var45, null)) {
            Fixture var49 = new Fixture(var47);
            var49.render(var49.bounds(0.0F, 0.0F, 4.0F, 0.0F, 4.0F, 4.0F, 0.0F, 4.0F), 1.0F, 2.0F, 3.0F);
            eq(
               Set.of("com/fs/starfarer/util/Tesselator", bounds, callback),
               var47.skipped,
               "all candidates rejected when resource drifts " + var45
            );
            eq(Set.of(), var47.patched, "no partial patches");
            eq(State.SKIPPED_STRUCTURAL, TurboRuntime.entry("tesselator-bounds-cache").state(), "structural status");
         }
      }

      for (String var46 : List.of("com/fs/starfarer/util/Tesselator", bounds, callback)) {
         try (Loader var48 = new Loader(var0, true, null, var46)) {
            Fixture var50 = new Fixture(var48);
            Object var51 = var50.bounds(0.0F, 0.0F, 4.0F, 0.0F, 4.0F, 4.0F, 0.0F, 4.0F);
            var50.render(var51, 1.0F, 2.0F, 3.0F);
            need(var48.skipped.contains(var46), "incoming bytes drift rejected");
            eq(null, var50.cached(var51), "runtime linkage guard leaves vanilla path");
         }
      }

      TessCapture var43 = new TessCapture(new float[2]);
      var43.onBegin(4);
      eq(null, var43.finish(1.0F, 2.0F, 3.0F), "unbalanced capture");
      var43.onBegin(5);
      var43.onEnd();
      eq(null, var43.finish(1.0F, 2.0F, 3.0F), "nested capture rejected");
      var43 = new TessCapture(new float[2]);
      var43.onEnd();
      eq(null, var43.finish(1.0F, 2.0F, 3.0F), "stray end rejected");
      System.out
         .println(
            "TessWaveTests OK: 5 polygons, GLU combine, bitwise replay, mutations, clone, invalid/exception paths, 7 resource drifts and 3 incoming drifts"
         );
   }

   public static void main(String[] var0) throws Throwable {
      URL[] var1 = urls(Path.of(var0[0]));
      run(var1);
      if (var0.length > 1 && var0[1].equals("--bench")) {
         bench(var1);
      }
   }

   static void bench(URL[] var0) throws Throwable {
      try (
         Loader var1 = new Loader(var0, false, null, null);
         Loader var2 = new Loader(var0, true, null, null);
      ) {
         Fixture var3 = new Fixture(var1);
         Fixture var4 = new Fixture(var2);
         Mock.record = false;

         for (int var8 : new int[]{8, 32, 128}) {
            float[] var9 = new float[var8 * 2];

            for (int var10 = 0; var10 < var8; var10++) {
               double var11 = (Math.PI * 2) * (double)var10 / (double)var8;
               double var13 = var10 % 2 == 0 ? 48.0 : 27.0;
               var9[var10 * 2] = (float)(var13 * Math.cos(var11));
               var9[var10 * 2 + 1] = (float)(var13 * Math.sin(var11));
            }

            Object var31 = var3.bounds(var9);
            Object var32 = var4.bounds(var9);
            ThreadMXBean var12 = (ThreadMXBean)ManagementFactory.getThreadMXBean();

            for (int var33 = 0; var33 < 3; var33++) {
               Fixture var14 = var33 == 0 ? var3 : var4;
               Object var15 = var33 == 0 ? var31 : var32;
               MethodHandle invoke = MethodHandles.lookup().unreflect(var14.draw).asType(MethodType.methodType(void.class,Object.class,float.class,float.class,float.class));

               for (int var16 = 0; var16 < 4000; var16++) {
                  invoke.invokeExact(var15, var33 == 1 ? (float)(var16 & 1) : 1.0F, 2.0F, 3.0F);
               }

               short var34 = 15000;
               long var17 = Thread.currentThread().getId();
               long[] var19 = new long[5];
               long[] var20 = new long[5];

               for (int var21 = 0; var21 < 5; var21++) {
                  long var22 = var12.getThreadAllocatedBytes(var17);
                  long var24 = System.nanoTime();

                  for (int var26 = 0; var26 < var34; var26++) {
                     invoke.invokeExact(var15, var33 == 1 ? (float)(var26 & 1) : 1.0F, 2.0F, 3.0F);
                  }

                  var19[var21] = (System.nanoTime() - var24) / (long)var34;
                  var20[var21] = (var12.getThreadAllocatedBytes(var17) - var22) / (long)var34;
               }

               Arrays.sort(var19);
               Arrays.sort(var20);
               System.out
                  .printf(
                     Locale.ROOT,
                     "TESS BENCH sides=%d mode=%s median=%d ns/op %d B/op [min=%d max=%d ns/op]%n",
                     var8,
                     new String[]{"raw GLU", "cache miss", "cache hit"}[var33],
                     var19[2],
                     var20[2],
                     var19[0],
                     var19[4]
                  );
            }
         }
      }
   }

   static final class Fixture {
      final Class<?> bc;
      final Method draw;
      final Method add;
      final Method clear;
      final Method clone;
      final Field segments;
      final Field cache;
      final Field p1;
      final Field p2;
      final Field x;
      final Field y;

      Fixture(Loader var1) throws Exception {
         this.bc = var1.cls(boundsOwner(var1.rc10));
         this.draw = var1.cls("com/fs/starfarer/util/Tesselator").getMethod(drawName(var1.rc10), this.bc, float.class, float.class, float.class);
         this.add = this.bc.getMethod("addSegment", float.class, float.class, float.class, float.class);
         this.clear = this.bc.getMethod("clear");
         this.clone = this.bc.getMethod("clone");
         this.segments = this.bc.getField("origSegments");
         Field var2 = null;

         try {
            var2 = this.bc.getField("io$ct$tessCache");
         } catch (NoSuchFieldException var4) {
         }

         this.cache = var2;
         Class<?> var3 = var1.cls(boundsOwner(var1.rc10)+"$o");
         this.p1 = var3.getField("p1");
         this.p2 = var3.getField("p2");
         this.x = this.p1.getType().getField("x");
         this.y = this.p1.getType().getField("y");
      }

      Object bounds(float... var1) throws Exception {
         Object var2 = this.bc.getConstructor().newInstance();

         for (int var3 = 0; var3 < var1.length; var3 += 2) {
            int var4 = (var3 + 2) % var1.length;
            this.add.invoke(var2, var1[var3], var1[var3 + 1], var1[var4], var1[var4 + 1]);
         }

         return var2;
      }

      List<Object> list(Object var1) throws Exception {
         return (List<Object>)this.segments.get(var1);
      }

      Object cached(Object var1) throws Exception {
         return this.cache == null ? null : this.cache.get(var1);
      }

      void render(Object var1, float var2, float var3, float var4) throws Exception {
         this.draw.invoke(null, var1, var2, var3, var4);
      }

      List<String> trace(Object var1, float var2, float var3, float var4) throws Exception {
         Mock.events.clear();
         this.render(var1, var2, var3, var4);
         return List.copyOf(Mock.events);
      }

      Throwable fail(Object var1) throws Exception {
         try {
            this.render(var1, 1.0F, 2.0F, 3.0F);
         } catch (InvocationTargetException var3) {
            return var3.getCause();
         }

         throw new AssertionError("expected exception");
      }
   }

   static final class Loader extends URLClassLoader {
      final PatchEngine engine;
      final boolean rc10;
      final String driftResource;
      final String driftActual;
      final Set<String> patched = new TreeSet<>();
      final Set<String> skipped = new TreeSet<>();

      Loader(URL[] var1, boolean var2, String var3, String var4) {
         super(var1, TessWaveTests.class.getClassLoader());
         this.rc10=VersionProfile.detect(this).isRc10();
         this.driftResource = var3;
         this.driftActual = var4;
         this.engine = var2 ? new PatchEngine(new Config(new Properties()), Wave3Tess.patches()) : null;
      }

      @Override
      public InputStream getResourceAsStream(String name) {
         var url=findResource(name);
         if(url==null)return super.getResourceAsStream(name);
         try{
            InputStream in=url.openStream();
            if(!name.equals(driftResource+".class"))return in;
            try(in){
               var node=BytecodeChecks.read(in.readAllBytes());
               switch(node.name){
                   case B,B_RC10 -> node.fields.stream().filter(f->f.name.equals("origSegments")).findFirst().orElseThrow().access=ACC_PRIVATE;
                   case B+"$o",B_RC10+"$o" -> node.fields.stream().filter(f->f.name.equals("p1")).findFirst().orElseThrow().access=ACC_PRIVATE;
                   case D -> node.fields.stream().filter(f->f.name.equals(arrayField(rc10))).findFirst().orElseThrow().access=ACC_PRIVATE;
                   case IMPL -> TessShape.method(node,"callErrorOrErrorData(I)V").name="renamed";
                   case V -> TessShape.method(node,"getX()F").access &= ~ACC_FINAL;
                   case T -> TessShape.method(node,drawName(rc10)+geomDesc(rc10)).instructions.insert(new org.objectweb.asm.tree.InsnNode(NOP));
                   case C,C_RC10 -> TessShape.method(node,"vertex(Ljava/lang/Object;)V").instructions.insert(new org.objectweb.asm.tree.InsnNode(NOP));
                   default -> throw new AssertionError(node.name);
               }
               var writer=new ClassWriter(0);node.accept(writer);
               return new ByteArrayInputStream(writer.toByteArray());
            }
         }catch(IOException e){throw new UncheckedIOException(e);}
      }

      @Override
      protected Class<?> loadClass(String var1, boolean var2) throws ClassNotFoundException {
         if (!var1.startsWith("org.lwjgl.") && !var1.startsWith("com.fs.")) {
            return super.loadClass(var1, var2);
         } else {
            synchronized (this.getClassLoadingLock(var1)) {
               Class<?> var4 = this.findLoadedClass(var1);
               if (var4 != null) {
                  return var4;
               } else {
                  String var5 = var1.replace('.', '/');
                  if (var5.equals("org/lwjgl/util/vector/TessTestVector")) {
                     var bytes=vectorSubclass();
                     var clazz=defineClass(var1,bytes,0,bytes.length);
                     if(var2)resolveClass(clazz);
                     return clazz;
                  }
                  byte[] var6;
                  if (var5.equals("org/lwjgl/opengl/GL11")) {
                     var6 = glMock();
                  } else {
                     try (InputStream var7 = Objects.requireNonNull(this.findResource(var5 + ".class"), var1).openStream()) {
                        var6 = var7.readAllBytes();
                     } catch (IOException var13) {
                        throw new ClassNotFoundException(var1, var13);
                     }
                  }

                  if (this.engine != null && Set.of(T,boundsOwner(rc10),callbackOwner(rc10)).contains(var5)) {
                     if (var5.equals(this.driftActual)) {
                        ClassNode var15 = BytecodeChecks.read(var6);
                        var15.fields.add(new FieldNode(ACC_PRIVATE, "foreign", "I", null, null));
                        ClassWriter var8 = new ClassWriter(0);
                        var15.accept(var8);
                        var6 = var8.toByteArray();
                     }

                     byte[] var16 = this.engine.transform(this, var5, null, null, var6);
                     if (var16 != null) {
                        this.patched.add(var5);
                        var6 = var16;
                     } else {
                        this.skipped.add(var5);
                     }
                  }

                  Class<?> var17 = this.defineClass(var1, var6, 0, var6.length);
                  if (var2) {
                     this.resolveClass(var17);
                  }

                  return var17;
               }
            }
         }
      }

      Class<?> cls(String var1) throws Exception {
         return this.loadClass(var1.replace('/', '.'));
      }
   }

   public static final class Mock {
      static final List<String> events = new ArrayList<>();
      static boolean record = true;
      static int interrupt;
      static int draws;
      static volatile long checksum;

      static void event(String var0, long var1, long var3, long var5) {
         if (record) {
            events.add(var0 + ":" + var1 + ":" + var3 + ":" + var5);
         }

         if (!record) {
            checksum += var1 ^ var3 ^ var5;
         }
      }

      public static void glBegin(int var0) {
         draws++;
         event("begin", (long)var0, 0L, 0L);
      }

      public static void glVertex3d(double var0, double var2, double var4) {
         if (interrupt == 1) {
            throw new IllegalStateException("mock callback interrupted");
         } else if (interrupt == 2) {
            throw new AssertionError("mock callback interrupted");
         } else {
            event("vertex", bits(var0), bits(var2), bits(var4));
         }
      }

      public static void glColor3d(double var0, double var2, double var4) {
         event("color", bits(var0), bits(var2), bits(var4));
      }

      public static void glEnd() {
         event("end", 0L, 0L, 0L);
      }

      static long bits(double var0) {
         return Double.doubleToRawLongBits(var0);
      }
   }
}





