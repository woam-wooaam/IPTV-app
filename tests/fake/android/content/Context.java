package android.content;
public class Context {
    public static final String NOTIFICATION_SERVICE = "n", POWER_SERVICE = "p", WIFI_SERVICE = "w", CONNECTIVITY_SERVICE = "c";
    public Object getSystemService(String s) { return fr.moniptv.App.service(s); }
    public Context getApplicationContext() { return this; }
    public Context startForegroundService(Intent i) { fr.moniptv.App.start(i); return null; }
    public Context startService(Intent i) { fr.moniptv.App.start(i); return null; }
}
