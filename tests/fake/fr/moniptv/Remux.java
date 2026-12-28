package fr.moniptv;
final class Remux { static boolean ready(Recording r) { return true; } static java.io.File mp4(Recording r, Progress p) { return r.parts("video").get(0); } interface Progress { void on(int p); boolean cancelled(); } }
