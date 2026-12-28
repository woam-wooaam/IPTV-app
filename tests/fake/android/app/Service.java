package android.app;
import android.content.*;
public class Service extends Context {
    public static final int START_NOT_STICKY = 2;
    public android.os.IBinder onBind(Intent i) { return null; }
    public void onCreate() { }
    public void onDestroy() { }
    public int onStartCommand(Intent i, int f, int id) { return 0; }
    public void startForeground(int id, Notification n) { fr.moniptv.App.foreground = n.text; }
    public void stopForeground(boolean b) { fr.moniptv.App.foreground = null; }
    public void stopSelf() { fr.moniptv.App.stopped(this); }
}
