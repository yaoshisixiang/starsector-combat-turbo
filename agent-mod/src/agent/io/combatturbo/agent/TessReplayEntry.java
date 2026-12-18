package io.combatturbo.agent;

/** Immutable callback stream, owned by one bounds cache slot. Arrays never escape. */
public final class TessReplayEntry {
    public final int rBits,gBits,bBits;
    private final float[] inputXY;
    private final int[] primModes,primCounts;
    private final double[] vertexData;
    TessReplayEntry(float r,float g,float b,float[] xy,int[] modes,int[] counts,double[] vertices){
        rBits=bits(r);gBits=bits(g);bBits=bits(b);
        inputXY=xy.clone();primModes=modes;primCounts=counts;vertexData=vertices;
    }
    static int bits(float f){return Float.floatToRawIntBits(f);}
    public boolean matchesRgb(float r,float g,float b){return rBits==bits(r)&&gBits==bits(g)&&bBits==bits(b);}
    public boolean matchesInputLen(int n){return n==inputXY.length/2-1;}
    public boolean matchesPoint(int i,float x,float y){return bits(x)==bits(inputXY[i])&&bits(y)==bits(inputXY[i+1]);}
    public int primitiveSize(){return primModes.length;}
    public int mode(int i){return primModes[i];}
    public int count(int i){return primCounts[i];}
    public double value(int i){return vertexData[i];}
}
