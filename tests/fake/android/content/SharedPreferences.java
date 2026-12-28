package android.content;
public class SharedPreferences {
    final java.util.Map<String, Object> m = new java.util.concurrent.ConcurrentHashMap<>();
    public String getString(String k, String d) { return m.containsKey(k) ? (String) m.get(k) : d; }
    public boolean getBoolean(String k, boolean d) { return m.containsKey(k) ? (Boolean) m.get(k) : d; }
    public int getInt(String k, int d) { return m.containsKey(k) ? (Integer) m.get(k) : d; }
    public Editor edit() { return new Editor(); }
    public class Editor {
        public Editor putString(String k, String v) { m.put(k, v); return this; }
        public Editor putBoolean(String k, boolean v) { m.put(k, v); return this; }
        public Editor putInt(String k, int v) { m.put(k, v); return this; }
        public void apply() { }
    }
}
