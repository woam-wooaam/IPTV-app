package androidx.annotation;
import java.lang.annotation.*;
@Retention(RetentionPolicy.SOURCE)
public @interface RequiresPermission { String value() default ""; String[] allOf() default {}; String[] anyOf() default {}; }
