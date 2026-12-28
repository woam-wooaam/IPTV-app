package org.checkerframework.checker.nullness.qual;
import java.lang.annotation.*;
@Retention(RetentionPolicy.SOURCE)
public @interface EnsuresNonNullIf { String[] expression(); boolean result(); }
