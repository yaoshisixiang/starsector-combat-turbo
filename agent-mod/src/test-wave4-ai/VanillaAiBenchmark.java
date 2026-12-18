package io.combatturbo.agent.ai;

import java.util.Arrays;
import java.util.Locale;
import java.util.SplittableRandom;

/** Identical CPU-only fixture for sequential and scheduled execution. Not a gameplay timing. */
final class VanillaAiBenchmark {
    static final int SHIPS=220, FIGHTERS=600, COUNT=SHIPS+FIGHTERS;
    final int[] lane=new int[COUNT], leader=new int[COUNT], friendly=new int[COUNT];
    final float[] x=new float[COUNT], y=new float[COUNT], vx=new float[COUNT], vy=new float[COUNT];
    final int[][] neighbors=new int[COUNT][128];
    final float[] decisions=new float[COUNT];
    final boolean[] ran=new boolean[COUNT];
    private static volatile long sink;

    VanillaAiBenchmark(){
        var r=new SplittableRandom(2313);
        for(int i=0;i<COUNT;i++){
            // 100 four-to-six-member wings; leaders precede their wingmen in vanilla order.
            lane[i]=i<SHIPS || (i-SHIPS)%6==0 ? 0 : 1;
            leader[i]=i<SHIPS ? -1 : SHIPS+6*((i-SHIPS)/6);
            friendly[i]=r.nextInt(2);
            x[i]=(float)r.nextDouble(4000);y[i]=(float)r.nextDouble(4000);
            vx[i]=(float)r.nextDouble(-40,40);vy[i]=(float)r.nextDouble(-40,40);
            for(int j=0;j<neighbors[i].length;j++)neighbors[i][j]=r.nextInt(COUNT);
        }
        for(int i=0;i<COUNT;i+=113)if(i<SHIPS)lane[i]=2;
    }

    void think(int i){
        if(ran[i])throw new AssertionError("duplicate action "+i);
        float score=0f, ally=0f, nearest=Float.POSITIVE_INFINITY;
        // Local target ranking, range/projection and flock-away samples. Ship sensor
        // arcs have more sampling passes than fighter arcs.
        int passes=i<SHIPS?21:9;
        for(int t=1;t<=passes;t++){
            for(int k:neighbors[i]){
                float dx=x[k]+vx[k]*t*.125f-x[i], dy=y[k]+vy[k]*t*.125f-y[i];
                float d=dx*dx+dy*dy;
                if(d>2600000 || i==k)continue;
                if(friendly[k]==friendly[i]){
                    ally+=1f/(1f+d);continue;
                }
                nearest=Math.min(nearest,d);
                score+=1f/(1f+d*.00002f)/(1f+t*.08f);
            }
        }
        float wing=leader[i]>=0&&leader[i]!=i?decisions[leader[i]]*.02f:0;
        decisions[i]=score+ally+wing+(1f/(1f+nearest));
        ran[i]=true;
    }

    @FunctionalInterface interface Frame {void execute();}
    private long sample(Frame frame, int rounds, long expected){
        long time=0;
        for(int j=0;j<rounds;j++){
            Arrays.fill(decisions,0);Arrays.fill(ran,false);
            long start=System.nanoTime();frame.execute();time+=System.nanoTime()-start;
            long checksum=0L;
            for(int i=0;i<COUNT;i++){
                if(!ran[i])throw new AssertionError("missed decision "+i);
                checksum=checksum*31+Float.floatToRawIntBits(decisions[i]);
            }
            if(expected!=0 && checksum!=expected)throw new AssertionError("parallel decision checksum mismatch");
            sink=checksum;
        }
        return time;
    }

    double compare(Frame sequential, Frame parallel){
        sample(sequential,1,0);long expected=sink;
        for(int i=0;i<8;i++){
            sample(sequential,4,expected);sample(parallel,4,expected);
        }
        long[] s=new long[7], p=new long[7];
        for(int i=0;i<s.length;i++){
            if((i&1)==0){s[i]=sample(sequential,8,expected);p[i]=sample(parallel,8,expected);}
            else{p[i]=sample(parallel,8,expected);s[i]=sample(sequential,8,expected);}
        }
        Arrays.sort(s);Arrays.sort(p);
        double ratio=(double)s[3]/p[3];
        System.out.printf(Locale.ROOT,"Vanilla AI scheduler synthetic 220+600: sequential %.3f ms/frame, scheduler %.3f ms/frame, %.2fx median, exact output %016x; meets 3x=%b%n",
                s[3]/8e6,p[3]/8e6,ratio,expected,ratio>=3.0);
        return ratio;
    }
}
