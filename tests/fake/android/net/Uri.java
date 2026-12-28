package android.net;
public class Uri { final String s; Uri(String s) { this.s = s; } public static Uri fromFile(java.io.File f) { return new Uri("file://" + f); } @Override public String toString() { return s; } }
