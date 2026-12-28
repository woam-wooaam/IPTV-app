package android.app;
public class Notification {
    public String title = "", text = "", actions = "";
    public static class Builder {
        final Notification n = new Notification();
        public Builder(android.content.Context c, String s) { }
        public Builder(android.content.Context c) { }
        public Builder setSmallIcon(int i) { return this; }
        public Builder setColor(int i) { return this; }
        public Builder setContentTitle(CharSequence s) { n.title = s.toString(); return this; }
        public Builder setContentText(CharSequence s) { n.text = s.toString(); return this; }
        public Builder setContentIntent(PendingIntent p) { return this; }
        public Builder setAutoCancel(boolean b) { return this; }
        public Builder setOnlyAlertOnce(boolean b) { return this; }
        public Builder setOngoing(boolean b) { return this; }
        public Builder setUsesChronometer(boolean b) { return this; }
        public Builder addAction(int i, CharSequence s, PendingIntent p) { n.actions += "[" + s + "]"; return this; }
        public Notification build() { return n; }
    }
}
