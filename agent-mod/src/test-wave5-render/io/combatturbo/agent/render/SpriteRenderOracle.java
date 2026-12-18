package io.combatturbo.agent.render;
import java.nio.*;
import java.util.Random;

public final class SpriteRenderOracle {
    private static final class Driver implements RenderBatch.Driver {
        final Object ctx=new Object();
        int draws,quads, color;
        float u,v;
        final float[] data=new float[16]; final int[] rgba=new int[4];
        public Object context(){return ctx;}
        public String admit(Object context){return null;}
        public void draw(RenderBatch.State s,ByteBuffer b){
            draws++;quads+=b.remaining()/80;color=s.lastColor;u=s.lastU;v=s.lastV;
            for(int i=0;i<4;i++){
                for(int c=0;c<4;c++)data[i*4+c]=b.getFloat();
                rgba[i]=b.get()&255;for(int c=0;c<3;c++)rgba[i]=rgba[i]<<8|(b.get()&255);
            }
        }
    }
    static void equals(double a,double b,double tol){
        if(Math.abs(a-b)>tol)throw new AssertionError(a+" != "+b);
    }
    public static void main(String[] ignored){
        Driver d=new Driver();RenderBatch.testDriver(d); RenderBatch.enterPass();
        Random rand=new Random(121804L);
        for(int i=0;i<1300;i++){
            boolean region=i%2==0;
            float x=rand.nextFloat()*100,y=rand.nextFloat()*100,w=i%7==0?0:rand.nextFloat()*160-80,h=rand.nextFloat()*180-90;
            int ox=rand.nextInt(100)-50,oy=rand.nextInt(100)-50;
            float cx=i%3==0?-1:rand.nextFloat()*100-50,cy=i%5==0?-1:rand.nextFloat()*100-50;
            float a=i%3==0?(i%4)*90:rand.nextFloat()*360;
            float tx=rand.nextFloat(),ty=rand.nextFloat(),tw=rand.nextFloat(),th=rand.nextFloat();
            float rx=rand.nextFloat(),ry=rand.nextFloat(),rw=rand.nextFloat(),rh=rand.nextFloat();
            int color=rand.nextInt();
            RenderBatch.enterScope();
            if(!RenderBatch.sprite(1,770,771,false))throw new AssertionError();
            SpriteHooks.quad(x,y,ox,oy,w,h,cx,cy,a,tx,ty,tw,th,region,rx,ry,rw,rh,color);
            RenderBatch.exitScope();
            float cX=(cx==-1||cy==-1)?w/2:cx,cY=(cx==-1||cy==-1)?h/2:cy;
            double rad=a*Math.PI/180, cos=Math.cos(rad), sin=Math.sin(rad);
            for(int j=0;j<4;j++){
                boolean right=j>=2,top=j==1||j==2;
                float s=region?rx+(right?rw:0):right?1:0,t=region?ry+(top?rh:0):top?1:0;
                double lx=(double)(w*s)-cX,ly=(double)(h*t)-cY;
                double gx=(double)(x+ox)+w/2+cos*lx-sin*ly, gy=(double)(y+oy)+h/2+sin*lx+cos*ly;
                float u=region?s*tw+(right?-.001f:.001f):tx+(right?tw:0);
                float v=region?t*th+(top?-.001f:.001f):ty+(top?th:0);
                equals(d.data[j*4],gx,0.00006);equals(d.data[j*4+1],gy,0.00006);
                equals(d.data[j*4+2],u,0);equals(d.data[j*4+3],v,0);
                if(d.rgba[j]!=color)throw new AssertionError("RGBA");
            }
            if(d.u!=d.data[14]||d.v!=d.data[15]||d.color!=color)throw new AssertionError("current state");
        }
        RenderBatch.enterScope();
        for(int i=0;i<50;i++){
            if(!RenderBatch.sprite(3,770,771,false))throw new AssertionError();
            SpriteHooks.quad(i,0,0,0,4,5,-1,-1,0,0,0,1,1,false,0,0,0,0,-1);
        }
        RenderBatch.exitScope();
        RenderBatch.exitPass();
        if(d.draws!=1301||d.quads!=1350)throw new AssertionError("merge");
        System.out.println("Sprite quad oracle PASS: 1300 randomized quads, 50 adjacent -> 1 draw");
    }
}
