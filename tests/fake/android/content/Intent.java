package android.content;
public class Intent {
    public static final int FLAG_ACTIVITY_NEW_TASK = 1, FLAG_ACTIVITY_CLEAR_TOP = 2, FLAG_ACTIVITY_SINGLE_TOP = 4;
    String action; java.util.Map<String, String> extras = new java.util.HashMap<>();
    public final Class<?> target;
    public Intent(Context c, Class<?> k) { target = k; }
    public Intent setAction(String a) { action = a; return this; }
    public String getAction() { return action; }
    public Intent putExtra(String k, String v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, boolean v) { return this; }
    public Intent addFlags(int f) { return this; }
    public String getStringExtra(String k) { return extras.get(k); }
}
