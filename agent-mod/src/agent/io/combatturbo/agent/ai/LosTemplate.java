package io.combatturbo.agent.ai;
import java.util.List;
// Never defined against the game. ASM copies only the three private static methods
// into the verified target and rebinds these symbolic descriptors to the real types.
final class LosTemplate {
    static class V {public float x,y;}
    static class S {public V p1,p2;}
    static class B {public List<S> segments;}
    static class U {static native float point(V a,V b,V c);static native V hit(V a,V b,V c,V d);}
    private static float $ctLosPoint(V a,V b,V c){
        if(a==null||b==null||c==null)return U.point(a,b,c);
        float result=LosGeometryFast.point(a.x,a.y,b.x,b.y,c.x,c.y);
        // A NaN payload is not canonicalized by vanilla. Keep the exact producer
        // on this uncommon path, including degenerate zero length.
        if(Float.isNaN(result))return U.point(a,b,c);
        LosGeometryFast.pointExecuted();return result;
    }
    private static long $ctLosNear(V a,V b,B bounds){
        long winner=LosGeometryFast.NO_HIT;float min=Float.MAX_VALUE;
        for(S s:bounds.segments){
            V c=s.p1,d=s.p2;long p;
            // Collinear vanilla copies a ReadableVector2f through virtual accessors.
            if(a==null||b==null||c==null||d==null||c.getClass()!=V.class||d.getClass()!=V.class){
                V h=U.hit(a,b,c,d);if(h==null)continue;p=LosGeometryFast.pack(h.x,h.y);
            }else {p=LosGeometryFast.hit(a.x,a.y,b.x,b.y,c.x,c.y,d.x,d.y);LosGeometryFast.segmentExecuted();}
            if(p==LosGeometryFast.NO_HIT)continue;
            float dx=a.x-LosGeometryFast.x(p),dy=a.y-LosGeometryFast.y(p),dist=dx*dx+dy*dy;
            if(dist<min){min=dist;winner=p;}
        }
        return winner;
    }
    private static float $ctLosDist(V a,long p){
        return LosGeometryFast.distance(a.x-LosGeometryFast.x(p),a.y-LosGeometryFast.y(p));
    }
}
