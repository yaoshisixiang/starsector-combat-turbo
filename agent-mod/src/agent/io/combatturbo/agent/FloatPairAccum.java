package io.combatturbo.agent;




/** Call-local dense primitive storage for one ordered regression input. */
public final class FloatPairAccum {
    private final float[] xs, ys;
    private int count;
    public FloatPairAccum(int capacity) {
        xs=new float[capacity];
        ys=new float[capacity];
    }
    public void add(float x,float y){
        xs[count]=x;
        ys[count]=y;
        count++;
    }
    /** Same float arithmetic/grouping/iteration as Utils. Null selects original arithmetic on nonfinite results. */
    public float[] fit() {
        if(count==0)return new float[2];
        float xm=0f,ym=0f;
        for(int i=0;i<count;i++)xm+=xs[i];
        xm/=count;
        for(int i=0;i<count;i++)ym+=ys[i];
        ym/=count;
        float covariance=0f,variance=0f;
        for(int i=0;i<count;i++){
            float x=xs[i],y=ys[i];
            covariance+=(x-xm)*(y-ym);
            variance+=(x-xm)*(x-xm);
        }
        float slope=0f;
        if(variance>0f)slope=covariance/variance;
        float intercept=ym-slope*xm;
        return Float.isFinite(slope)&&Float.isFinite(intercept)?new float[]{slope,intercept}:null;
    }
}
