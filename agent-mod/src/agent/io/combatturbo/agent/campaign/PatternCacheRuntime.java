package io.combatturbo.agent.campaign;

import java.util.regex.Pattern;

/** Fixed two-slot cache: immutable Patterns; fresh Matcher for every invocation. */
public final class PatternCacheRuntime {
    private PatternCacheRuntime() {}
    private static final Pattern OPEN = Pattern.compile("<highlight>");
    private static final Pattern CLOSE = Pattern.compile("</highlight>");
    public static String stripOpen(String text) { return OPEN.matcher(text).replaceAll(""); }
    public static String stripClose(String text) { return CLOSE.matcher(text).replaceAll(""); }
}
