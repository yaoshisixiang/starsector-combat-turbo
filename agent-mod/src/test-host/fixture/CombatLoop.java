package fixture;
public final class CombatLoop {
    int bias=3;
    public int tick(int delta){return Math.abs(delta)+bias;}
    public String caption(){return "combat";}
}
