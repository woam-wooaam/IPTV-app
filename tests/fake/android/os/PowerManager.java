package android.os;
public class PowerManager {
    public static final int PARTIAL_WAKE_LOCK = 1;
    public static volatile boolean awake;
    public WakeLock newWakeLock(int m, String s) { return new WakeLock(); }
    public class WakeLock { public void setReferenceCounted(boolean b) { } public void acquire() { awake = true; } public void release() { awake = false; } public boolean isHeld() { return awake; } }
}
