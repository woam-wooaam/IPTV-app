package org.checkerframework.checker.initialization.qual;
import java.lang.annotation.*;
@Target({ElementType.TYPE_USE,ElementType.TYPE_PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface UnknownInitialization { Class<?> value() default Object.class; }
