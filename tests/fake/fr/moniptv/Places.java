package fr.moniptv;
import java.util.*;
final class Places { static final class Place { java.util.List<java.io.File> folders() { return java.util.Collections.singletonList(dir); }  java.io.File dir; String label = ""; boolean locked; } static java.io.File dir; static volatile long limit; static long limit(java.io.File f) { return limit; } static List<Place> all(android.content.Context c) { Place p = new Place(); p.dir = dir; return Collections.singletonList(p); } }
