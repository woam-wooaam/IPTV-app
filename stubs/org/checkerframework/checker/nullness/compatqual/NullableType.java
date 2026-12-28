package org.checkerframework.checker.nullness.compatqual;
import java.lang.annotation.*;
@Target({ElementType.TYPE_USE,ElementType.TYPE_PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface NullableType {  }
