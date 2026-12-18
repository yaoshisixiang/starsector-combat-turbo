package fixture;
public final class NoAgent {public static void main(String[] a){
    new io.combatturbo.mod.TurboModPlugin().onApplicationLoad();
    System.out.println("no-agent plugin returned normally");
}}
