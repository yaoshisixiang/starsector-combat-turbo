package io.combatturbo.agent;
import java.util.Arrays;

/** One synchronous GLU run. Never publish incomplete or GLU-error runs. */
public final class TessCapture {
    public static final TessCapture HIT=new TessCapture(null);
    private static final int MAX_VERTICES=65536;
    private final float[] xy;
    private int[] modes=new int[4],counts=new int[4];
    private double[] xyzrgb=new double[48];
    private int primitives, size;
    private boolean open,failed;
    public TessCapture(float[] xy){this.xy=xy;}
    public void onBegin(int mode){
        if(failed||open||primitives==MAX_VERTICES){failed=true;return;}
        if(primitives==modes.length){
            modes=Arrays.copyOf(modes,primitives*2);counts=Arrays.copyOf(counts,primitives*2);
        }
        modes[primitives]=mode;
        open=true;
    }
    public void onVertex(double[] v){
        if(failed||!open||v==null||v.length<6||size==6*MAX_VERTICES){failed=true;return;}
        if(size+6>xyzrgb.length)xyzrgb=Arrays.copyOf(xyzrgb,xyzrgb.length*2);
        System.arraycopy(v,0,xyzrgb,size,6);
        size+=6;counts[primitives]++;
    }
    public void onEnd(){if(failed||!open){failed=true;return;}primitives++;open=false;}
    public void onError(){failed=true;}
    public TessReplayEntry finish(float r,float g,float b){
        if(failed||open||xy==null)return null;
        return new TessReplayEntry(r,g,b,xy,Arrays.copyOf(modes,primitives),Arrays.copyOf(counts,primitives),Arrays.copyOf(xyzrgb,size));
    }
    public static boolean carriersReady(Class<?> bounds,Class<?> callback){
        try {
            return carrier(bounds,"io$ct$tessCache")&&carrier(callback,"io$ct$capture")&&
                callback.getDeclaredMethod("error",int.class).getReturnType()==void.class;
        } catch(ReflectiveOperationException|LinkageError|SecurityException bad){return false;}
    }
    private static boolean carrier(Class<?> owner,String name)throws NoSuchFieldException{
        var f=owner.getDeclaredField(name);
        return f.isSynthetic()&&f.getType()==Object.class&&f.getModifiers()==0x1081;
    }
}


