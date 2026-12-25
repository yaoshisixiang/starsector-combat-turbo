package io.combatturbo.agent.render;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Zero-allocation conservative viewport culling runtime for ContrailEngine trails.
 * Strictly isolated from game, LWJGL, GraphicsLib, and ASM constant-pool references.
 */
public final class ContrailCullRuntime {
    private static final int MAX_INSET_DEPTH = 4;

    private static volatile Supplier<Object> viewportSupplierForTests;

    private static final AtomicLong TESTED_TRAILS = new AtomicLong();
    private static final AtomicLong CULLED_TRAILS = new AtomicLong();
    private static final AtomicLong RENDERED_TRAILS = new AtomicLong();
    private static final AtomicLong FALLBACK_TRAILS = new AtomicLong();

    private static volatile boolean combatEngineLookupDone;
    private static volatile Method combatEngineGetInstance;
    private static volatile Method combatEngineGetViewport;

    private static final ClassValue<TrailAccess> TRAIL_CACHE = new ClassValue<>() {
        @Override
        protected TrailAccess computeValue(Class<?> type) {
            return new TrailAccess(type);
        }
    };

    private static final ClassValue<PointAccess> POINT_CACHE = new ClassValue<>() {
        @Override
        protected PointAccess computeValue(Class<?> type) {
            return new PointAccess(type);
        }
    };

    private static final ClassValue<Vec2Access> VEC2_CACHE = new ClassValue<>() {
        @Override
        protected Vec2Access computeValue(Class<?> type) {
            return new Vec2Access(type);
        }
    };

    private static final ClassValue<ViewportAccess> VIEWPORT_CACHE = new ClassValue<>() {
        @Override
        protected ViewportAccess computeValue(Class<?> type) {
            return new ViewportAccess(type);
        }
    };

    private ContrailCullRuntime() {
    }

    public static boolean shouldRenderTrail(Object contrailEngine, Object trail, String fieldSpec) {
        TESTED_TRAILS.incrementAndGet();
        if (trail == null || fieldSpec == null || fieldSpec.isEmpty()) {
            return fallback();
        }
        try {
            Object viewport = resolveViewport();
            if (viewport == null) {
                return fallback();
            }

            TrailAccess ta = TRAIL_CACHE.get(trail.getClass());
            if (!ta.ensureSpec(fieldSpec)) {
                return fallback();
            }

            Object rawPoints = ta.pointsField.get(trail);
            if (!(rawPoints instanceof List<?> points)) {
                return fallback();
            }
            int size = points.size();
            if (size <= 1) {
                return render();
            }

            float minX = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY;
            float maxY = Float.NEGATIVE_INFINITY;
            float lastNx = 0.0f;
            float lastNy = 0.0f;
            float lastAbsW = 0.0f;
            boolean hasValid = false;

            PointAccess pa = null;
            Vec2Access va = null;
            Class<?> lastPtClass = null;
            Class<?> lastVecClass = null;

            for (int i = 0; i < size; i++) {
                Object pt = points.get(i);
                if (pt == null) {
                    return fallback();
                }
                Class<?> ptClass = pt.getClass();
                if (ptClass != lastPtClass) {
                    pa = POINT_CACHE.get(ptClass);
                    if (!pa.ensureSpec(ta.posName, ta.normalName, ta.widthName)) {
                        return fallback();
                    }
                    lastPtClass = ptClass;
                }
                Object pos = pa.posField.get(pt);
                Object norm = pa.normalField.get(pt);
                if (pos == null || norm == null) {
                    return fallback();
                }
                Class<?> posClass = pos.getClass();
                if (posClass != lastVecClass) {
                    va = VEC2_CACHE.get(posClass);
                    if (!va.valid) {
                        return fallback();
                    }
                    lastVecClass = posClass;
                }
                Vec2Access nva = (norm.getClass() == lastVecClass) ? va : VEC2_CACHE.get(norm.getClass());
                if (!nva.valid) {
                    return fallback();
                }

                float px = va.xField.getFloat(pos);
                float py = va.yField.getFloat(pos);
                float nx = nva.xField.getFloat(norm);
                float ny = nva.yField.getFloat(norm);
                float w = pa.widthField.getFloat(pt);

                if (!Float.isFinite(px) || !Float.isFinite(py)
                        || !Float.isFinite(nx) || !Float.isFinite(ny)
                        || !Float.isFinite(w)) {
                    return fallback();
                }

                float absW = Math.abs(w);
                float padX = Math.max(Math.abs(nx), 1.0f) * absW * 0.5f;
                float padY = Math.max(Math.abs(ny), 1.0f) * absW * 0.5f;
                if (!Float.isFinite(padX) || !Float.isFinite(padY)) {
                    return fallback();
                }

                float loX = px - padX;
                float hiX = px + padX;
                float loY = py - padY;
                float hiY = py + padY;
                if (loX < minX) minX = loX;
                if (hiX > maxX) maxX = hiX;
                if (loY < minY) minY = loY;
                if (hiY > maxY) maxY = hiY;

                lastNx = nx;
                lastNy = ny;
                lastAbsW = absW;
                hasValid = true;
            }

            if (!hasValid) {
                return fallback();
            }

            Object tailAnchor = ta.tailAnchorField.get(trail);
            if (tailAnchor != null) {
                Vec2Access ava = (tailAnchor.getClass() == lastVecClass)
                        ? va
                        : VEC2_CACHE.get(tailAnchor.getClass());
                if (!ava.valid) {
                    return fallback();
                }
                float ax = ava.xField.getFloat(tailAnchor);
                float ay = ava.yField.getFloat(tailAnchor);
                if (!Float.isFinite(ax) || !Float.isFinite(ay)) {
                    return fallback();
                }
                float tailPadX = Math.max(Math.abs(lastNx), 1.0f) * lastAbsW * 0.25f;
                float tailPadY = Math.max(Math.abs(lastNy), 1.0f) * lastAbsW * 0.25f;
                if (!Float.isFinite(tailPadX) || !Float.isFinite(tailPadY)) {
                    return fallback();
                }
                float loX = ax - tailPadX;
                float hiX = ax + tailPadX;
                float loY = ay - tailPadY;
                float hiY = ay + tailPadY;
                if (loX < minX) minX = loX;
                if (hiX > maxX) maxX = hiX;
                if (loY < minY) minY = loY;
                if (hiY > maxY) maxY = hiY;
            }

            if (!Float.isFinite(minX) || !Float.isFinite(maxX)
                    || !Float.isFinite(minY) || !Float.isFinite(maxY)) {
                return fallback();
            }

            boolean intersects = intersectsViewportTree(
                    viewport, minX, minY, maxX, maxY, 0, null, null, null, null, null);
            if (intersects) {
                return render();
            }
            CULLED_TRAILS.incrementAndGet();
            return false;
        } catch (Throwable t) {
            return fallback();
        }
    }

    public static void setViewportSupplierForTests(Supplier<Object> supplier) {
        viewportSupplierForTests = supplier;
    }

    public static void onCombatEnd() {
        combatEngineLookupDone = false;
        combatEngineGetInstance = null;
        combatEngineGetViewport = null;
    }

    public static void resetForTests() {
        viewportSupplierForTests = null;
        combatEngineLookupDone = false;
        combatEngineGetInstance = null;
        combatEngineGetViewport = null;
        TESTED_TRAILS.set(0L);
        CULLED_TRAILS.set(0L);
        RENDERED_TRAILS.set(0L);
        FALLBACK_TRAILS.set(0L);
    }

    public static long testedTrails() {
        return TESTED_TRAILS.get();
    }

    public static long culledTrails() {
        return CULLED_TRAILS.get();
    }

    public static long renderedTrails() {
        return RENDERED_TRAILS.get();
    }

    public static long fallbackTrails() {
        return FALLBACK_TRAILS.get();
    }

    private static boolean render() {
        RENDERED_TRAILS.incrementAndGet();
        return true;
    }

    private static boolean fallback() {
        FALLBACK_TRAILS.incrementAndGet();
        return true;
    }

    private static boolean intersectsViewportTree(
            Object vp,
            float minX,
            float minY,
            float maxX,
            float maxY,
            int depth,
            Object s0,
            Object s1,
            Object s2,
            Object s3,
            Object s4) throws Throwable {
        if (depth > MAX_INSET_DEPTH) {
            return true;
        }
        if (vp == s0 || vp == s1 || vp == s2 || vp == s3 || vp == s4) {
            return true;
        }
        ViewportAccess vpa = VIEWPORT_CACHE.get(vp.getClass());
        if (!vpa.valid) {
            return true;
        }
        if (vpa.isEverythingNearViewport != null) {
            Object near = vpa.isEverythingNearViewport.invoke(vp);
            if (Boolean.TRUE.equals(near)) {
                return true;
            }
        }
        float llx = ((Number) vpa.getLLX.invoke(vp)).floatValue();
        float lly = ((Number) vpa.getLLY.invoke(vp)).floatValue();
        float vw = ((Number) vpa.getVisibleWidth.invoke(vp)).floatValue();
        float vh = ((Number) vpa.getVisibleHeight.invoke(vp)).floatValue();
        if (!Float.isFinite(llx) || !Float.isFinite(lly)
                || !Float.isFinite(vw) || !Float.isFinite(vh)
                || vw < 0.0f || vh < 0.0f) {
            return true;
        }
        float vpMaxX = llx + vw;
        float vpMaxY = lly + vh;
        if (!(maxX < llx || minX > vpMaxX || maxY < lly || minY > vpMaxY)) {
            return true;
        }
        if (vpa.getInset != null) {
            Object inset = vpa.getInset.invoke(vp);
            if (inset != null) {
                Object n0 = (depth == 0) ? vp : s0;
                Object n1 = (depth == 1) ? vp : s1;
                Object n2 = (depth == 2) ? vp : s2;
                Object n3 = (depth == 3) ? vp : s3;
                Object n4 = (depth == 4) ? vp : s4;
                return intersectsViewportTree(inset, minX, minY, maxX, maxY, depth + 1, n0, n1, n2, n3, n4);
            }
        }
        return false;
    }

    private static Object resolveViewport() {
        Supplier<Object> supplier = viewportSupplierForTests;
        if (supplier != null) {
            return supplier.get();
        }
        try {
            if (!combatEngineLookupDone) {
                String className = String.join(".", "com", "fs", "starfarer", "combat", "CombatEngine");
                ClassLoader cl = Thread.currentThread().getContextClassLoader();
                Class<?> ce = (cl != null) ? Class.forName(className, false, cl) : Class.forName(className);
                Method getInst = ce.getMethod("getInstance");
                Method getVp = ce.getMethod("getViewport");
                combatEngineGetInstance = getInst;
                combatEngineGetViewport = getVp;
                combatEngineLookupDone = true;
            }
            Method getInst = combatEngineGetInstance;
            Method getVp = combatEngineGetViewport;
            if (getInst == null || getVp == null) {
                return null;
            }
            Object engine = getInst.invoke(null);
            if (engine == null) {
                return null;
            }
            return getVp.invoke(engine);
        } catch (Throwable t) {
            combatEngineLookupDone = true;
            return null;
        }
    }

    private static Field findFieldHierarchy(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static Method findNoArgMethod(Class<?> cls, String name) {
        try {
            Method m = cls.getMethod(name);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static final class TrailAccess {
        final Class<?> owner;
        volatile String cachedSpec;
        volatile Field pointsField;
        volatile Field tailAnchorField;
        volatile String posName;
        volatile String normalName;
        volatile String widthName;
        volatile boolean valid;

        TrailAccess(Class<?> owner) {
            this.owner = owner;
        }

        boolean ensureSpec(String spec) {
            if (spec.equals(cachedSpec)) {
                return valid;
            }
            synchronized (this) {
                if (spec.equals(cachedSpec)) {
                    return valid;
                }
                String[] parts = spec.split("\\|", -1);
                if (parts.length != 5) {
                    cachedSpec = spec;
                    valid = false;
                    return false;
                }
                Field pf = findFieldHierarchy(owner, parts[0]);
                Field tf = findFieldHierarchy(owner, parts[1]);
                pointsField = pf;
                tailAnchorField = tf;
                posName = parts[2];
                normalName = parts[3];
                widthName = parts[4];
                valid = (pf != null && tf != null);
                cachedSpec = spec;
                return valid;
            }
        }
    }

    private static final class PointAccess {
        final Class<?> owner;
        volatile String cachedPos;
        volatile String cachedNormal;
        volatile String cachedWidth;
        volatile Field posField;
        volatile Field normalField;
        volatile Field widthField;
        volatile boolean valid;

        PointAccess(Class<?> owner) {
            this.owner = owner;
        }

        boolean ensureSpec(String posName, String normalName, String widthName) {
            if (posName.equals(cachedPos) && normalName.equals(cachedNormal) && widthName.equals(cachedWidth)) {
                return valid;
            }
            synchronized (this) {
                if (posName.equals(cachedPos) && normalName.equals(cachedNormal) && widthName.equals(cachedWidth)) {
                    return valid;
                }
                Field pf = findFieldHierarchy(owner, posName);
                Field nf = findFieldHierarchy(owner, normalName);
                Field wf = findFieldHierarchy(owner, widthName);
                posField = pf;
                normalField = nf;
                widthField = wf;
                valid = (pf != null && nf != null && wf != null);
                cachedPos = posName;
                cachedNormal = normalName;
                cachedWidth = widthName;
                return valid;
            }
        }
    }

    private static final class Vec2Access {
        final Field xField;
        final Field yField;
        final boolean valid;

        Vec2Access(Class<?> owner) {
            Field xf = findFieldHierarchy(owner, "x");
            Field yf = findFieldHierarchy(owner, "y");
            this.xField = xf;
            this.yField = yf;
            this.valid = (xf != null && yf != null);
        }
    }

    private static final class ViewportAccess {
        final Method getLLX;
        final Method getLLY;
        final Method getVisibleWidth;
        final Method getVisibleHeight;
        final Method isEverythingNearViewport;
        final Method getInset;
        final boolean valid;

        ViewportAccess(Class<?> owner) {
            this.getLLX = findNoArgMethod(owner, "getLLX");
            this.getLLY = findNoArgMethod(owner, "getLLY");
            this.getVisibleWidth = findNoArgMethod(owner, "getVisibleWidth");
            this.getVisibleHeight = findNoArgMethod(owner, "getVisibleHeight");
            this.isEverythingNearViewport = findNoArgMethod(owner, "isEverythingNearViewport");
            this.getInset = findNoArgMethod(owner, "getInset");
            this.valid = (getLLX != null && getLLY != null && getVisibleWidth != null && getVisibleHeight != null);
        }
    }
}
