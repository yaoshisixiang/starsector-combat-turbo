package io.combatturbo.agent.ai;

/** Per-thread wave marker for the read-only AI window. Owner-serial and SAFE work never sets it. */
public final class WaveContext {
    public static final int NONE=0, WAVE1=1, WAVE2=2;
    private static final ThreadLocal<Integer> CURRENT=new ThreadLocal<>();
    private WaveContext(){}
    public static void enter(int wave){CURRENT.set(wave);}
    public static void clear(){CURRENT.remove();}
    public static int current(){Integer wave=CURRENT.get();return wave==null?NONE:wave;}
    public static boolean isWave1(){return current()==WAVE1;}
    public static boolean isWave2(){return current()==WAVE2;}
}
