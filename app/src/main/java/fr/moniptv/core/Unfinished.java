package fr.moniptv.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/**
 * What is needed to take up a film again. The address often holds the login of the subscription:
 * this file must stay in the app's private folder, never next to the recording, which may be on a USB drive.
 */
public final class Unfinished extends Moved.Item {
    public String userAgent, referrer;
    public Auth auth;
    public long expected = -1, totalMs, maxMs;
    public int maxHeight = 1080;
    /** The last run closed its files. False after a power cut or a crash. */
    public boolean clean;
    /** Stopped by a cut, not by the user: start again without asking. */
    public boolean auto = true;
    /** Automatic starts in a row that brought nothing, and the size at the last one. */
    public int tries;
    public long at;
    /** Place in the queue. */
    public long order;

    /** Everything about the line of the playlist to download. */
    public void line(Channel c, String list) {
        url = c.url;
        userAgent = c.userAgent;
        referrer = c.referrer;
        auth = c.auth;
        from(c, list);
    }

    /** Points the notes to the new addresses of a new version of the playlist. True when some have to be saved. */
    public static boolean follow(java.util.List<Unfinished> l, java.util.List<Channel> channels, String list, boolean only) { return Moved.follow(l, channels, list, only); }

    public void save(File f) throws IOException {
        Properties p = new Properties();
        p.setProperty("url", url);
        if (userAgent != null) p.setProperty("userAgent", userAgent);
        if (referrer != null) p.setProperty("referrer", referrer);
        if (auth != null) p.setProperty("auth", auth.save());
        p.setProperty("expected", String.valueOf(expected));
        p.setProperty("totalMs", String.valueOf(totalMs));
        p.setProperty("maxMs", String.valueOf(maxMs));
        p.setProperty("maxHeight", String.valueOf(maxHeight));
        p.setProperty("clean", String.valueOf(clean));
        p.setProperty("auto", String.valueOf(auto));
        p.setProperty("tries", String.valueOf(tries));
        p.setProperty("at", String.valueOf(at));
        p.setProperty("order", String.valueOf(order));
        p.setProperty("name", name);
        p.setProperty("list", list);
        p.setProperty("country", country);
        p.setProperty("type", String.valueOf(type));
        f.getParentFile().mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            p.store(o, null);
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IOException("Écriture impossible");
    }

    /** Null when there is none, or when it is damaged. */
    public static Unfinished read(File f) {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(f)) {
            p.load(in);
            Unfinished u = new Unfinished();
            u.url = p.getProperty("url", "");
            u.userAgent = p.getProperty("userAgent");
            u.referrer = p.getProperty("referrer");
            u.auth = Auth.read(p.getProperty("auth"));
            u.expected = Long.parseLong(p.getProperty("expected", "-1"));
            u.totalMs = Long.parseLong(p.getProperty("totalMs", "0"));
            u.maxMs = Long.parseLong(p.getProperty("maxMs", "0"));
            u.maxHeight = Integer.parseInt(p.getProperty("maxHeight", "1080"));
            u.clean = p.getProperty("clean", "").equals("true");
            u.auto = p.getProperty("auto", "").equals("true");
            u.tries = Integer.parseInt(p.getProperty("tries", "0"));
            u.at = Long.parseLong(p.getProperty("at", "0"));
            u.order = Long.parseLong(p.getProperty("order", "0"));
            u.name = p.getProperty("name", "");
            u.list = p.getProperty("list", "");
            u.country = p.getProperty("country", "");
            u.type = Integer.parseInt(p.getProperty("type", "0"));
            return u.url.isEmpty() ? null : u;
        } catch (IOException | IllegalArgumentException e) { return null; }
    }
}
