package androidx.annotation;
import java.lang.annotation.*;
@Retention(RetentionPolicy.SOURCE)
public @interface VisibleForTesting { int otherwise() default 2; int NONE=5; int PACKAGE_PRIVATE=3; }
