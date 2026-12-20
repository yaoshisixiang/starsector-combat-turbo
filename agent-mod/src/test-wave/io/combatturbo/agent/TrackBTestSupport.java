package io.combatturbo.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Shared offline helpers for the Track B verification tests in this package. */
final class TrackBTestSupport {
    static final String FIGHTER = "com/fs/starfarer/combat/ai/FighterAI";
    static final String M = "com/fs/starfarer/combat/ai/M";
    static final String D = "com/fs/starfarer/combat/ai/D";
    static final String OO_OO = "com/fs/starfarer/combat/ai/ooOO";
    static final String OBJECT_AI = "com/fs/starfarer/combat/ai/Object";
    static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    static final String BASE = "com/fs/starfarer/combat/entities/BaseEntity";
    static final String REPO = "com/fs/util/container/repo/ObjectRepository";

    private TrackBTestSupport() {}

    static void ok(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void eq(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
    }

    static byte[] resource(String internal) {
        try (InputStream in = ClassLoader.getSystemResourceAsStream(internal + ".class")) {
            if (in == null) throw new AssertionError("missing class resource " + internal);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ClassNode read(byte[] bytes) {
        ClassNode n = new ClassNode();
        new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES);
        return n;
    }

    static List<AbstractInsnNode> real(MethodNode m) {
        List<AbstractInsnNode> out = new ArrayList<>();
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext())
            if (i.getOpcode() >= 0) out.add(i);
        return out;
    }

    /** Real-instruction index immediately following each label (instruction count before it). */
    static Map<LabelNode, Integer> labelIndex(MethodNode m) {
        Map<LabelNode, Integer> out = new IdentityHashMap<>();
        int count = 0;
        for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i instanceof LabelNode l) out.put(l, count);
            else if (i.getOpcode() >= 0) count++;
        }
        return out;
    }

    static int countInvoke(MethodNode m, String owner, String name, String desc) {
        int c = 0;
        for (AbstractInsnNode i : real(m)) {
            if (i instanceof MethodInsnNode mi && mi.owner.equals(owner)
                    && (name == null || mi.name.equals(name))
                    && (desc == null || mi.desc.equals(desc))) c++;
        }
        return c;
    }

    static int countInvoke(MethodNode m, String owner, String name) {
        return countInvoke(m, owner, name, null);
    }

    static int countInvokeAnyOwner(MethodNode m, String name) {
        int c = 0;
        for (AbstractInsnNode i : real(m))
            if (i instanceof MethodInsnNode mi && mi.name.equals(name)) c++;
        return c;
    }

    static int countField(MethodNode m, String owner, String name) {
        int c = 0;
        for (AbstractInsnNode i : real(m))
            if (i instanceof FieldInsnNode f && (owner == null || f.owner.equals(owner))
                    && f.name.equals(name)) c++;
        return c;
    }

    static int countOpcode(MethodNode m, int opcode) {
        int c = 0;
        for (AbstractInsnNode i : real(m)) if (i.getOpcode() == opcode) c++;
        return c;
    }

    static int countTypeInsn(MethodNode m, int opcode, String desc) {
        int c = 0;
        for (AbstractInsnNode i : real(m))
            if (i.getOpcode() == opcode && i instanceof TypeInsnNode t
                    && (desc == null || t.desc.equals(desc))) c++;
        return c;
    }

    static int countInit(MethodNode m, String owner, String desc) {
        return countInvoke(m, owner, "<init>", desc);
    }

    static MethodNode uniqueMethod(ClassNode n, String name) {
        MethodNode found = null;
        for (MethodNode m : n.methods) {
            if (!m.name.equals(name)) continue;
            if (found != null) throw new AssertionError("duplicate method " + name + " in " + n.name);
            found = m;
        }
        if (found == null) throw new AssertionError("method not found: " + name + " in " + n.name);
        return found;
    }

    static MethodNode method(ClassNode n, String name, String desc) {
        for (MethodNode m : n.methods)
            if (m.name.equals(name) && (desc == null || m.desc.equals(desc))) return m;
        throw new AssertionError("method not found: " + name + desc + " in " + n.name);
    }

    static int tryCatchTotal(ClassNode n) {
        int c = 0;
        for (MethodNode m : n.methods) c += m.tryCatchBlocks == null ? 0 : m.tryCatchBlocks.size();
        return c;
    }

    /** Opcode plus operand text; jump targets are intentionally not encoded so that pure insertions remain a subsequence. */
    static String sig(AbstractInsnNode i) {
        int op = i.getOpcode();
        if (i instanceof VarInsnNode v) return op + ":" + v.var;
        if (i instanceof MethodInsnNode m) return op + ":" + m.owner + "." + m.name + m.desc + (m.itf ? "#itf" : "");
        if (i instanceof FieldInsnNode f) return op + ":" + f.owner + "." + f.name + ":" + f.desc;
        if (i instanceof JumpInsnNode) return op + ":jump";
        if (i instanceof TypeInsnNode t) return op + ":" + t.desc;
        if (i instanceof IntInsnNode n) return op + ":" + n.operand;
        if (i instanceof LdcInsnNode l) return op + ":" + l.cst;
        return String.valueOf(op);
    }

    static List<String> signatures(MethodNode m) {
        List<String> out = new ArrayList<>();
        for (AbstractInsnNode i : real(m)) out.add(sig(i));
        return out;
    }

    /** Returns the instructions of {@code after} that are not part of the longest greedy subsequence match of {@code before}. */
    static List<AbstractInsnNode> added(List<AbstractInsnNode> before, List<AbstractInsnNode> after, String what) {
        int b = 0;
        List<AbstractInsnNode> extras = new ArrayList<>();
        for (AbstractInsnNode node : after) {
            if (b < before.size() && sig(before.get(b)).equals(sig(node))) b++;
            else extras.add(node);
        }
        if (b != before.size())
            throw new AssertionError(what + ": original instructions were not preserved as an ordered subsequence ("
                    + b + "/" + before.size() + " matched); unexpected rewrite instead of insertion");
        return extras;
    }

    /** Counts real instructions matching (opcode, var) followed immediately by a jump with jumpOpcode. */
    static int countVarJump(MethodNode m, int var, int varOpcode, int jumpOpcode) {
        List<AbstractInsnNode> r = real(m);
        int c = 0;
        for (int i = 0; i + 1 < r.size(); i++) {
            if (r.get(i) instanceof VarInsnNode v && v.getOpcode() == varOpcode && v.var == var
                    && r.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == jumpOpcode) c++;
        }
        return c;
    }

    /** Counts occurrences where an invocation returns a value that is then immediately tested with a jump of the given opcode. */
    static int countInvokeThenJump(MethodNode m, String owner, String name, int jumpOpcode) {
        List<AbstractInsnNode> r = real(m);
        int c = 0;
        for (int i = 0; i + 1 < r.size(); i++) {
            if (r.get(i) instanceof MethodInsnNode mi && (owner == null || mi.owner.equals(owner))
                    && mi.name.equals(name)
                    && r.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == jumpOpcode) c++;
        }
        return c;
    }

    static ChildLoader syntheticWorld() {
        byte[] base = simpleClass(BASE, "java/lang/Object");
        byte[] ship = simpleClass(SHIP, BASE);
        Map<String, byte[]> rows = new java.util.HashMap<>();
        rows.put(BASE, base);
        rows.put(SHIP, ship);
        // Real fs.common repository classes, defined by the same child loader as the synthetic Ship /
        // BaseEntity so that ObjectRepository's stock classifier resolves this loader's Ship.class
        // (the game's own Ship class cannot load on JDK 21 because of dotted bytecode member names).
        for (String r : new String[]{
                "com/fs/util/container/repo/A",
                "com/fs/util/container/repo/Classifier",
                "com/fs/util/container/repo/FastIterationClassifier",
                "com/fs/util/container/repo/FastLookupClassifier",
                "com/fs/util/container/repo/ObjectRepository",
                "com/fs/util/container/repo/ObjectRepository$o"}) {
            try (InputStream in = ClassLoader.getSystemResourceAsStream(r + ".class")) {
                if (in != null) rows.put(r, in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new ChildLoader(rows);
    }

    static byte[] simpleClass(String internal, String superInternal) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internal, null, superInternal, null);
        MethodVisitor c = w.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        c.visitCode();
        c.visitVarInsn(Opcodes.ALOAD, 0);
        c.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        c.visitInsn(Opcodes.RETURN);
        c.visitMaxs(0, 0);
        c.visitEnd();
        w.visitEnd();
        return w.toByteArray();
    }

    /**
     * Minimal public repository-shaped class: ctor(List), int calls counter, List getList(Class).
     * Defined inside a ChildLoader so that its loader can also resolve a synthetic Ship class.
     */
    static byte[] fakeRepoBytes(String internal) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internal, null, "java/lang/Object", null);
        w.visitField(Opcodes.ACC_PUBLIC, "known", "Ljava/util/List;", null, null).visitEnd();
        w.visitField(Opcodes.ACC_PUBLIC, "calls", "I", null, null).visitEnd();
        w.visitField(Opcodes.ACC_PUBLIC, "lastClass", "Ljava/lang/Class;", null, null).visitEnd();
        MethodVisitor c = w.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/util/List;)V", null, null);
        c.visitCode();
        c.visitVarInsn(Opcodes.ALOAD, 0);
        c.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        c.visitVarInsn(Opcodes.ALOAD, 0);
        c.visitVarInsn(Opcodes.ALOAD, 1);
        c.visitFieldInsn(Opcodes.PUTFIELD, internal, "known", "Ljava/util/List;");
        c.visitInsn(Opcodes.RETURN);
        c.visitMaxs(0, 0);
        c.visitEnd();
        MethodVisitor g = w.visitMethod(Opcodes.ACC_PUBLIC, "getList", "(Ljava/lang/Class;)Ljava/util/List;", null, null);
        g.visitCode();
        g.visitVarInsn(Opcodes.ALOAD, 0);
        g.visitInsn(Opcodes.DUP);
        g.visitFieldInsn(Opcodes.GETFIELD, internal, "calls", "I");
        g.visitInsn(Opcodes.ICONST_1);
        g.visitInsn(Opcodes.IADD);
        g.visitFieldInsn(Opcodes.PUTFIELD, internal, "calls", "I");
        g.visitVarInsn(Opcodes.ALOAD, 0);
        g.visitVarInsn(Opcodes.ALOAD, 1);
        g.visitFieldInsn(Opcodes.PUTFIELD, internal, "lastClass", "Ljava/lang/Class;");
        g.visitVarInsn(Opcodes.ALOAD, 0);
        g.visitFieldInsn(Opcodes.GETFIELD, internal, "known", "Ljava/util/List;");
        g.visitInsn(Opcodes.ARETURN);
        g.visitMaxs(0, 0);
        g.visitEnd();
        w.visitEnd();
        return w.toByteArray();
    }

    /** Child-first loader for synthetic test-only classes; everything else delegates to the app loader. */
    static final class ChildLoader extends ClassLoader {
        final Map<String, byte[]> override;

        ChildLoader(Map<String, byte[]> rows) {
            super(TrackBTestSupport.class.getClassLoader());
            override = new java.util.HashMap<>(rows);
        }

        @Override
        protected Class<?> loadClass(String key, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(key)) {
                byte[] b = override.get(key.replace('.', '/'));
                if (b == null) return super.loadClass(key, resolve);
                Class<?> c = findLoadedClass(key);
                if (c == null) c = defineClass(key, b, 0, b.length);
                if (resolve) resolveClass(c);
                return c;
            }
        }

        Class<?> get(String internal) throws ClassNotFoundException {
            return loadClass(internal.replace('/', '.'));
        }
    }

    /** Test center implementing public getLocation() -> object with public getX()/getY(). */
    public static final class Center {
        final float x, y;

        public Center(float x, float y) {
            this.x = x;
            this.y = y;
        }

        public Loc getLocation() {
            return new Loc(x, y);
        }
    }

    public static final class Loc {
        final float x, y;

        Loc(float x, float y) {
            this.x = x;
            this.y = y;
        }

        public float getX() {
            return x;
        }

        public float getY() {
            return y;
        }
    }

    static void setSnapshotRepo(Object snapshot, Object repo) throws Exception {
        Field f = snapshot.getClass().getDeclaredField("repo");
        f.setAccessible(true);
        f.set(snapshot, repo);
    }

    static <T> List<List<T>> permutations(List<T> items) {
        List<List<T>> out = new ArrayList<>();
        permute(new ArrayList<>(items), 0, out);
        return out;
    }

    private static <T> void permute(List<T> items, int k, List<List<T>> out) {
        if (k == items.size()) {
            out.add(new ArrayList<>(items));
            return;
        }
        for (int i = k; i < items.size(); i++) {
            java.util.Collections.swap(items, k, i);
            permute(items, k + 1, out);
            java.util.Collections.swap(items, k, i);
        }
    }
}
