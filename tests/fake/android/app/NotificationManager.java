package android.app;
public class NotificationManager {
    public static final int IMPORTANCE_LOW = 2, IMPORTANCE_DEFAULT = 3;
    public void createNotificationChannel(NotificationChannel c) { }
    public void notify(int id, Notification n) { if (id == 1) fr.moniptv.App.foreground = n.text; else fr.moniptv.App.notes.add(id + " " + n.title + " | " + n.text); }
}
