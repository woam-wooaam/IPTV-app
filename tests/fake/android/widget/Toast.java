package android.widget;
public class Toast {
    public static final int LENGTH_LONG = 1;
    final String s; Toast(String s) { this.s = s; }
    public static Toast makeText(android.content.Context c, CharSequence s, int l) { return new Toast(s.toString()); }
    public void show() { fr.moniptv.App.toasts.add(s.replace('\n', ' ')); }
}
