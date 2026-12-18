package io.combatturbo.agent.render;

import java.util.Random;
import java.awt.Color;

/** Independent reverse-application oracle for all three verified flame body shapes. */
public final class FlameMathTest {
    public static void main(String[] args) {
        var rng=new Random(0x14a);
        var strip=new FlameHooks.Strip();
        for(int sample=0;sample<4000;sample++) {
            float a=sample%2==0?90f*(sample%4):rng.nextFloat()*720f-360f;
            float b=sample%3==0?0:rng.nextFloat()*40f-20f;
            float tx=rng.nextFloat()*200f-100f;
            float sx=sample%7==0?0:rng.nextFloat()*2f-1f;
            float sy=sample%11==0?0:rng.nextFloat()*2f-1f;
            float len=rng.nextFloat()*400f-200f, halfWidth=rng.nextFloat()*100f-50f;
            float taper=sample%5==0?0:rng.nextFloat();
            float tex=rng.nextFloat()*2f-1f, margin=rng.nextFloat();
            int n=sample%3==0?4:6;
            strip.reset(); strip.rotate(a);
            if(n==6) {
                // Alternate the two strip shapes: class(F) has one rotation; o00000(F) has two.
                if((sample&1)==0) strip.rotate(b);
                strip.translate(tx,0); strip.scale(sx,sy);
            }
            for(int i=0;i<n;i++) {
                float x=i<2?0:i<4&&n==6?len*taper:len;
                float y=(i%2==0?-halfWidth:halfWidth);
                strip.u=tex+(i/2)*.125f; strip.v=(i%2==0?margin:1f-margin);
                int alpha=i>=4?0:rng.nextInt();
                var rgb=new Color(rng.nextInt());
                strip.rgba=FlameHooks.pack(rgb,alpha);
                strip.vertex(x,y);
                double px=x, py=y;
                if(n==6) {
                    px=px*sx+tx; py*=sy;
                    if((sample&1)==0) {
                        double rad=Math.toRadians(b), old=px;
                        px=old*Math.cos(rad)-py*Math.sin(rad);
                        py=old*Math.sin(rad)+py*Math.cos(rad);
                    }
                }
                double rad=Math.toRadians(a), old=px;
                px=old*Math.cos(rad)-py*Math.sin(rad); py=old*Math.sin(rad)+py*Math.cos(rad);
                assertNear(px,strip.xyuv[i*4]); assertNear(py,strip.xyuv[i*4+1]);
                exact(strip.u,strip.xyuv[i*4+2]); exact(strip.v,strip.xyuv[i*4+3]);
                if(strip.colors[i]!=((rgb.getRGB()<<8)|(alpha&255))) throw new AssertionError("color");
            }
            if(!strip.valid||strip.n!=n) throw new AssertionError("strip length");
        }
        strip.reset(); strip.vertex(Float.POSITIVE_INFINITY,0);
        if(strip.valid) throw new AssertionError("non-finite coordinate admitted");
        System.out.println("FlameMathTest: 4000 RC8 affine/UV/color strip cases passed");
    }
    private static void assertNear(double expected,float got) {
        if(Math.abs(expected-got)>0.00012) throw new AssertionError(expected+" vs "+got);
    }
    private static void exact(float a,float b) {
        if(Float.floatToRawIntBits(a)!=Float.floatToRawIntBits(b)) throw new AssertionError("UV changed");
    }
}

