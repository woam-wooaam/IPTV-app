package fr.moniptv.core;

/** Decides whether a recording is this very line of the playlist, or another version of the same work. */
public final class Owned {
    public static final int NO = 0, MAYBE = 1, YES = 2;

    private Owned() {}

    /** All about the recording; source, country and version are empty for recordings made before they were kept, or received from a phone. */
    public static int match(Channel c, String line, String title, String source, String country, String version) {
        String mine = c.version == null ? "" : c.version, place = c.country();
        if (!source.isEmpty()) {
            if (source.equals(line)) return YES;
            // Another line, or the provider changed the address of this one.
            return country.equals(place) && version.equals(mine) ? YES : NO;
        }
        if (!mine.isEmpty() && title.startsWith(c.name + " [") && title.endsWith("]")) return title.equals(c.name + " [" + mine + "]") ? YES : NO;
        String tag = Countries.ofTitle(title);
        if (!tag.isEmpty() && !place.isEmpty() && !tag.equals(place)) return NO;
        if (mine.isEmpty()) return YES;
        if (title.equals(c.name)) return c.twin ? MAYBE : YES;
        return NO;
    }
}
