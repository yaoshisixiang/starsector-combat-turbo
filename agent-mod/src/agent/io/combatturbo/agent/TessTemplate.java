package io.combatturbo.agent;
import java.util.ArrayList;
import java.util.List;

/** Remapped at transformation time. No game types are linked from the agent. */
final class TessTemplate {
    static class Bounds {public List<Seg> origSegments;public Object io$ct$tessCache;}
    static class Seg {public Vec p1,p2;}
    static class Vec {public float x,y;}
    static class Gl {
        static native void glBegin(int mode);
        static native void glVertex3d(double x,double y,double z);
        static native void glColor3d(double r,double g,double b);
        static native void glEnd();
    }
    private static boolean io$ct$ready;
    private static TessCapture io$ct$prepare(Bounds b,float r,float g,float blue){
        if(!io$ct$ready||b==null)return null;
        var s=b.origSegments;
        // Exact ArrayList avoids changing semantics for mod-owned lists with different get/iterator behavior.
        if(s==null||s.getClass()!=ArrayList.class)return null;
        int n=s.size();
        if(n==0||n>65536)return null;
        Object cached=b.io$ct$tessCache;
        if(cached instanceof TessReplayEntry e&&e.matchesRgb(r,g,blue)&&io$ct$matches(s,n,e)){
            io$ct$replay(e);
            return TessCapture.HIT;
        }
        float[] xy=new float[2*(n+1)];
        for(int j=-1;j<n;j++){
            Object item=s.get(Math.max(0,j));
            if(!(item instanceof Seg seg))return null;
            Vec v=j<0?seg.p1:seg.p2;
            if(v==null||v.getClass()!=Vec.class||!Float.isFinite(v.x)||!Float.isFinite(v.y))return null;
            xy[2*(j+1)]=v.x;xy[2*(j+1)+1]=v.y;
        }
        return new TessCapture(xy);
    }
    private static boolean io$ct$matches(List<Seg> s,int n,TessReplayEntry e){
        if(!e.matchesInputLen(n))return false;
        for(int j=-1;j<n;j++){
            Object item=s.get(Math.max(0,j));
            if(!(item instanceof Seg seg))return false;
            Vec v=j<0?seg.p1:seg.p2;
            if(v==null||v.getClass()!=Vec.class||!e.matchesPoint(2*(j+1),v.x,v.y))return false;
        }
        return true;
    }
    private static void io$ct$publish(Bounds b,float r,float g,float blue,TessCapture c){
        var e=c.finish(r,g,blue);
        var s=b.origSegments;
        if(e!=null&&s!=null&&s.getClass()==ArrayList.class&&io$ct$matches(s,s.size(),e))b.io$ct$tessCache=e;
    }
    private static void io$ct$replay(TessReplayEntry e){
        try {
            int k=0;
            for(int i=0;i<e.primitiveSize();i++){
                Gl.glBegin(e.mode(i));
                for(int j=0;j<e.count(i);j++){
                    Gl.glVertex3d(e.value(k),e.value(k+1),e.value(k+2));
                    Gl.glColor3d(e.value(k+3),e.value(k+4),e.value(k+5));
                    k+=6;
                }
                Gl.glEnd();
            }
        } catch(Exception ex){
            // GLUtessellatorImpl.gluTessEndPolygon prints and swallows callback Exceptions.
            ex.printStackTrace();
        }
    }
}


