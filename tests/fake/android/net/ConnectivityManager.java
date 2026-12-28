package android.net;
public class ConnectivityManager {
    public static volatile boolean on = true, metered;
    public NetworkInfo getActiveNetworkInfo() { return on ? new NetworkInfo() : null; }
    public boolean isActiveNetworkMetered() { return metered; }
}
