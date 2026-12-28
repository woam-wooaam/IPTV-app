package android.net.wifi;
public class WifiManager {
    public static final int WIFI_MODE_FULL_HIGH_PERF = 3;
    public WifiLock createWifiLock(int m, String s) { return new WifiLock(); }
    public class WifiLock { boolean held; public void setReferenceCounted(boolean b) { } public void acquire() { held = true; } public void release() { held = false; } public boolean isHeld() { return held; } }
}
