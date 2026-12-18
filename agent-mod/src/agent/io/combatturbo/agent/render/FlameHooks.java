package io.combatturbo.agent.render;

import java.awt.Color;

/** Captures exactly one RC8 strip. All storage is reused by the render thread. */
public final class FlameHooks {
    private FlameHooks() {}
    private static final ThreadLocal<Strip> SCRATCH=ThreadLocal.withInitial(Strip::new);
    public static void flushBeforeTransform(){RenderBatch.flush();}
    public static void textureBarrier(Object texture) {
        if(!RenderBatch.active())return;
        if(texture==null||texture.getClass().getClassLoader()!=FlameHooks.class.getClassLoader()
                ||!texture.getClass().getName().equals("com.fs.graphics.Object"))
            RenderBatch.state().admitted=false;
    }
    public static Strip prepare(Color c) {
        if(!RenderBatch.active()) return null;
        if(c==null || c.getClass()!=Color.class) {
            // Virtual Color getters can mutate GL during vanilla fallback.
            RenderBatch.flush();
            RenderBatch.state().admitted=false;
            return null;
        }
        Strip s=SCRATCH.get(); s.reset();
        return s;
    }
    public static void glRotatef(float angle,float x,float y,float z,Strip s) {
        if(x!=0 || y!=0 || z!=1) { s.valid=false; return; }
        s.rotate(angle);
    }
    public static void glTranslatef(float x,float y,float z,Strip s) {
        if(z!=0) { s.valid=false; return; }
        s.translate(x,y);
    }
    public static void glScalef(float x,float y,float z,Strip s) {
        if(z!=1) { s.valid=false; return; }
        s.scale(x,y);
    }
    public static void color(Color c,int alpha,Strip s) {
        s.rgba=pack(c,alpha);
    }
    static int pack(Color c,int alpha) {
        return (c.getRed()<<24)|(c.getGreen()<<16)|(c.getBlue()<<8)|(alpha&255);
    }
    public static void glTexCoord2f(float u,float v,Strip s) { s.u=u; s.v=v; }
    public static void glVertex2f(float x,float y,Strip s) { s.vertex(x,y); }
    public static boolean commit(Strip s) {
        if(!s.valid || (s.n!=4 && s.n!=6) || !RenderBatch.flame(s.n/2-1)) {
            RenderBatch.flush();
            return false;
        }
        for(int i=0;i<s.n-2;i+=2) {
            s.emit(i); s.emit(i+1); s.emit(i+3); s.emit(i+2);
        }
        RenderBatch.post(s.u,s.v,s.rgba);
        return true;
    }

    public static final class Strip {
        final float[] xyuv=new float[6*4];
        final int[] colors=new int[6];
        float a,b,c,d,tx,ty,u,v;
        int rgba,n;
        boolean valid;
        void reset() {
            a=d=1; b=c=tx=ty=u=v=0; rgba=n=0; valid=true;
        }
        void rotate(float deg) {
            double r=Math.toRadians(deg);
            float sin=(float)Math.sin(r), cos=(float)Math.cos(r);
            float na=a*cos+b*sin, nb=b*cos-a*sin;
            float nc=c*cos+d*sin, nd=d*cos-c*sin;
            a=na; b=nb; c=nc; d=nd;
        }
        void translate(float x,float y) { tx+=a*x+b*y; ty+=c*x+d*y; }
        void scale(float sx,float sy) { a*=sx; c*=sx; b*=sy; d*=sy; }
        void vertex(float x,float y) {
            if(n==6) { valid=false; return; }
            float px=a*x+b*y+tx, py=c*x+d*y+ty;
            valid &= Float.isFinite(px)&&Float.isFinite(py)&&Float.isFinite(u)&&Float.isFinite(v);
            int p=n*4;
            xyuv[p]=px; xyuv[p+1]=py; xyuv[p+2]=u; xyuv[p+3]=v;
            colors[n++]=rgba;
        }
        void emit(int i) {
            int p=i*4;
            RenderBatch.vertex(xyuv[p],xyuv[p+1],xyuv[p+2],xyuv[p+3],colors[i]);
        }
    }
}




