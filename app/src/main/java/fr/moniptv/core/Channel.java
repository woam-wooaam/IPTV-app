package fr.moniptv.core;

/** One playable entry of a playlist. */
public final class Channel {
    public static final int LIVE = 0, MOVIE = 1, SERIES = 2;

    public String name = "";
    public String url = "";
    public String logo = "";
    /** Logo from the public database, used when the playlist has none or a dead one. */
    public String spareLogo = "";
    public String tvgId;
    /** Category names, never null. */
    public String[] groups = new String[0];
    /** ISO 3166 two-letter codes in upper case, never null. */
    public String[] countries = new String[0];
    public int type = LIVE;
    /** For an entry that stands for a whole series: its episodes in order. Null otherwise. */
    public java.util.List<Channel> episodes;
    /** For an entry that stands for a film that comes several times: its lines. Null otherwise. See Films. */
    public java.util.List<Channel> copies;
    /** For a film: address of its entry, the same whatever the line. Null until Films.group(). */
    public String film;
    /** For an episode: address of the entry of its series. Null otherwise. */
    public String show;
    /** 0 when unknown. */
    public int season, episode;
    /** For an episode of a series that comes in several versions: "France", "Monde arabe · 4K"... Null otherwise. */
    public String version;
    /** Another version of this episode has exactly the same name. */
    public boolean twin;
    public String userAgent;
    public String referrer;
    /** Password of the playlist's server, or null. */
    public Auth auth;

    /** For films and series, filled by Catalog.apply(): 0 when unknown. genres: see Genres, french: see French. */
    public short year;
    public int genres;
    public byte french;
    /** Number of Wikipedias that write about it: 0 when unknown. */
    public short fame;
    /** True for a French production. */
    public boolean made;
    /** Number in Wikidata, 0 when unknown. */
    public int work;

    private String searchKey;
    /** Kept by Shows.id(). */
    String recordId;

    public String searchKey() {
        if (searchKey == null) searchKey = Text.fold(name);
        return searchKey;
    }

    /** Main country or language, or an empty text. */
    public String country() { return countries.length == 0 ? "" : countries[0]; }

    public boolean inCountry(String code) {
        for (String c : countries) if (c.equals(code)) return true;
        return false;
    }

    public boolean inGroup(String group) {
        for (String g : groups) if (g.equals(group)) return true;
        return false;
    }
}
