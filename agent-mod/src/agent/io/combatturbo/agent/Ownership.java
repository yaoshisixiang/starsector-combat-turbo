package io.combatturbo.agent;
import java.lang.annotation.*;
@Retention(RetentionPolicy.CLASS) @Target(ElementType.TYPE) @interface Ownership {String[] value();}
