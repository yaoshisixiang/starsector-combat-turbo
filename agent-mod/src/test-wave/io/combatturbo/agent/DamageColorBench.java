package io.combatturbo.agent;

import java.awt.Color;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

/** Synthetic allocation benchmark: the ring models colors escaping into live particles. */
public final class DamageColorBench {
    private static final int N=1<<21;
    private static final int[] DAMAGE=new int[16384], TRAIL=new int[16384];
    private static final Color[] escape=new Color[4096];
    private static volatile long sink;
    static {
        var random=new Random(782);
        for(int i=0;i<DAMAGE.length;i++){
            float a=random.nextFloat()*255f;
            DAMAGE[i]=(int)a<<24 | 255<<16 | (int)(a*.65f)<<8 | (int)(a*.25f);
            TRAIL[i]=(random.nextInt(32)<<24) | (i%7==0?0x7cb1e2:0xdbafff);
        }
    }
    private static void run(int mode, int[] input, int n){
        for(int i=0;i<n;i++){
            int k=input[i & (input.length-1)];
            int r=(k>>>16)&255,g=(k>>>8)&255,b=k&255,a=k>>>24;
            escape[i & (escape.length-1)]=switch(mode){
                case 1 -> DamageColorCache.cachedColor(r,g,b,a);
                case 2 -> DamageColorCache.cachedRgba(r,g,b,a);
                default -> new Color(r,g,b,a);
            };
        }
        long sum=0;
        for(Color c:escape)sum+=c.getRGB();
        sink=sum;
    }
    public static void main(String[] args){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().getId();
        for(int t=1;t<=2;t++){
            int[] input=t==1?DAMAGE:TRAIL;
            for(int j=0;j<6;j++){run(0,input,N/4);run(t,input,N/4);}
            double[][] timing=new double[2][7],alloc=new double[2][7];
            for(int j=0;j<7;j++) for(int i=0;i<2;i++){
                int kind=(i+j)%2;
                long before=bean.getThreadAllocatedBytes(tid), start=System.nanoTime();
                run(kind==0?0:t,input,N);
                timing[kind][j]=(System.nanoTime()-start)/(double)N;
                alloc[kind][j]=(bean.getThreadAllocatedBytes(tid)-before)/(double)N;
            }
            for(int i=0;i<2;i++){
                Arrays.sort(timing[i]);Arrays.sort(alloc[i]);
                System.out.printf(java.util.Locale.ROOT,"%s %s: median %.2f ns/op, %.3f B/op (7 x %,d)%n",
                    t==1?"damage":"contrail",i==0?"new Color":"cache",timing[i][3],alloc[i][3],N);
            }
        }
    }
}