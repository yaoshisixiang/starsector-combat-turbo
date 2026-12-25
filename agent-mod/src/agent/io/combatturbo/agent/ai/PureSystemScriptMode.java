package io.combatturbo.agent.ai;

/** Read once. OFF leaves the bytecode observer, registry and ASM classes cold. */
public final class PureSystemScriptMode {
    private PureSystemScriptMode(){}
    public static final boolean ENABLED=!"false".equalsIgnoreCase(System.getProperty("combatturbo.ai.pureSystemScripts","true"));
}
