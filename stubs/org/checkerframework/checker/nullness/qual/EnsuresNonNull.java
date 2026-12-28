package org.checkerframework.checker.nullness.qual;
import java.lang.annotation.*;
@Retention(RetentionPolicy.SOURCE)
public @interface EnsuresNonNull { String[] value(); }
