package fr.moniptv;
import java.util.*;
final class Places { static final class Place { java.io.File dir; String label = ""; boolean locked; } static java.io.File dir; static List<Place> all(android.content.Context c) { Place p = new Place(); p.dir = dir; return Collections.singletonList(p); } }
