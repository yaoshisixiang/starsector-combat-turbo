package io.combatturbo.agent;
/** Immutable evidence shared between the inspection tree and the fresh edit tree. */
public record MatchPlan(boolean matched,String method,String desc,String reason,Grid grid) {
    public record Grid(String width,String height,String cells,String map,String add,String remove,int sx,int ex,int sy,int ey){}
    public MatchPlan(boolean ok,String m,String d,String r){this(ok,m,d,r,null);}
    public static MatchPlan miss(String why){return new MatchPlan(false,"","",why);}
    public static MatchPlan hit(String m,String d){return new MatchPlan(true,m,d,"unique contract");}
}