package io.combatturbo.agent.ai;
/** Strict Java float operations. NO_HIT has two NaN coordinates:
 * stock can never select such a point as a strict improvement over Float.MAX_VALUE. */
public final class LosGeometryFast {
    private LosGeometryFast(){}
    public static final long NO_HIT=0x7fc000007fc00000L;
    private static volatile int witnesses;
    private static volatile boolean reportedFallback,reportedPoint,reportedSegment;
    static void witnesses(int mask){witnesses=mask;}
    public static boolean certified(){return witnesses==15;}
    public static boolean fastReady(){
        if(certified())return true;
        if(!reportedFallback)synchronized(LosGeometryFast.class){if(!reportedFallback){
            info("first fallback before four actual bytecode witnesses; current mask="+witnesses);reportedFallback=true;}}
        return false;
    }
    public static void pointExecuted(){
        if(!reportedPoint)synchronized(LosGeometryFast.class){if(!reportedPoint){info("first actual scalar point executed");reportedPoint=true;}}
    }
    public static void segmentExecuted(){
        if(!reportedSegment)synchronized(LosGeometryFast.class){if(!reportedSegment){info("first actual scalar segment executed");reportedSegment=true;}}
    }
    private static void info(String s){io.combatturbo.agent.TurboRuntime.log(java.util.logging.Level.INFO,"Route1A "+s);}

    public static long pack(float x,float y){return ((long)Float.floatToRawIntBits(x)<<32)|(Float.floatToRawIntBits(y)&0xffffffffL);}
    public static float x(long p){return Float.intBitsToFloat((int)(p>>>32));}
    public static float y(long p){return Float.intBitsToFloat((int)p);}
    public static float distance(float x,float y){return (float)Math.sqrt(x*x+y*y);}
    public static float point(float ax,float ay,float bx,float by,float cx,float cy){
        float dx=bx-ax,dy=by-ay,dot=(cx-ax)*dx+(cy-ay)*dy;
        // Vanilla squares the rounded result of Vector.length(); do not cancel the sqrt.
        float len=distance(dx,dy),t=dot/(len*len);
        return distance((ax+t*dx)-cx,(ay+t*dy)-cy);
    }
    /** Detached/raw snapshot building block for Phase 4. No Bounds object or setter
     * crosses this API. Do not substitute it for a rotation of a published live Bounds. */
    public static long rawSegmentHit(float ax,float ay,float bx,float by,float x1,float y1,float x2,float y2,
                                     float cos,float sin,float tx,float ty){
        return hit(ax,ay,bx,by,x1*cos-y1*sin+tx,x1*sin+y1*cos+ty,
                              x2*cos-y2*sin+tx,x2*sin+y2*cos+ty);
    }
    public static long hit(float ax,float ay,float bx,float by,float cx,float cy,float dx,float dy){
        float den=(dy-cy)*(bx-ax)-(dx-cx)*(by-ay);
        float ua=(dx-cx)*(ay-cy)-(dy-cy)*(ax-cx);
        float ub=(bx-ax)*(ay-cy)-(by-ay)*(ax-cx);
        if(den==0f){
            if(ua!=0f||ub!=0f)return NO_HIT;
            float loX=ax<bx?ax:bx,hiX=ax<bx?bx:ax,loY=ay<by?ay:by,hiY=ay<by?by:ay;
            if(cx>=loX&&cx<=hiX&&cy>=loY&&cy<=hiY)return pack(cx,cy);
            if(dx>=loX&&dx<=hiX&&dy>=loY&&dy<=hiY)return pack(dx,dy);
            return NO_HIT;
        }
        ua/=den;ub/=den;
        return ua>=0f&&ua<=1f&&ub>=0f&&ub<=1f?pack(ax+ua*(bx-ax),ay+ua*(by-ay)):NO_HIT;
    }
}
