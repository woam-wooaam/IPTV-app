package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import fr.moniptv.core.Catalog;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Countries;
import fr.moniptv.core.Details;
import fr.moniptv.core.Films;
import fr.moniptv.core.French;
import fr.moniptv.core.History;
import fr.moniptv.core.Shows;
import fr.moniptv.core.Text;
import fr.moniptv.core.Titles;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** Page of a film or a series: summary, cast, trailer, and the episodes. */
public final class DetailActivity extends Activity {
    /** Set by the caller just before starting. */
    static Channel item, chosen;

    private Channel content;
    /** The copy of the film that the buttons are about. The film itself when there is only one, or for a series. */
    private Channel copy;
    private Titles name;
    /** Number in Wikidata, or 0. */
    private int work;
    private Details details = new Details();
    private boolean loading = true;
    private String problem = "";
    private int season = -1;
    /** Chosen among Shows.versions(), or empty for all of them. Null until the page is made. */
    private String version;
    private int request;
    /** Rows on screen: a season can hold hundreds of episodes, and each row costs time on a TV box. */
    private static final int STEP = 60;
    private int rows = STEP;
    private LinearLayout episodeList;
    private TextView recordButton, favoriteButton, ownButton, ownText;
    private final Runnable jobs = this::updateButtons;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        content = item;
        if (content == null) { finish(); return; }
        copy = content.copies == null ? content : usualCopy();
        name = Titles.parse(content.name);
        if (name.title.isEmpty()) name.title = "?";
        work = content.work;
        String corrected = prefs().getString("title:" + content.url, "");
        // Corrected before the copies were gathered.
        if (content.copies != null) for (Channel c : content.copies) if (corrected.isEmpty()) corrected = prefs().getString("title:" + c.url, "");
        String[] fixed = corrected.split("\n", 2);
        if (!fixed[0].isEmpty()) {
            name.title = fixed[0];
            name.year = fixed.length > 1 ? number(fixed[1]) : 0;
            work = 0; // the catalogue had recognised something else
        }
        build();
        load(false);
    }

    @Override protected void onStart() {
        super.onStart();
        RecordService.LISTENERS.add(jobs);
    }

    /** Back from the player: the place has moved. */
    @Override protected void onRestart() {
        super.onRestart();
        if (content != null) build();
    }

    @Override protected void onStop() {
        RecordService.LISTENERS.remove(jobs);
        super.onStop();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (content != null) build();
    }

    private static SharedPreferences prefs() { return App.me.library.prefs(); }
    static String key() { return prefs().getString("tmdb", ""); }
    private boolean series() { return content.episodes != null; }
    private int dp(float v) { return Ui.dp(this, v); }
    private static int number(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; } }

    private void load(boolean fresh) {
        loading = true;
        problem = "";
        int n = ++request;
        String title = name.title, key = key(), url = series() ? content.episodes.get(0).url : copy.url;
        int year = name.year, number = work;
        boolean tv = series();
        File cache = new File(getFilesDir(), "details");
        App.IO.execute(() -> {
            Details d = new Details();
            String p = "";
            try { d = Details.find(title, year, tv, url, number, key, cache, fresh); } catch (IOException | RuntimeException e) { p = Library.explain(e); } catch (OutOfMemoryError e) { p = "Mémoire insuffisante pour chercher les informations."; }
            Details found = d;
            String why = p;
            App.UI.post(() -> {
                if (n != request || isDestroyed()) return;
                loading = false;
                details = found;
                problem = why;
                if (!found.poster.isEmpty()) Images.poster(content.url, found.poster);
                build();
            });
        });
    }

    // ---- Page ----

    private void build() {
        boolean tv = Ui.isTv(this), wide = tv || getResources().getConfiguration().screenWidthDp >= 700;
        View focused = getCurrentFocus();
        Object focus = focused == null ? null : focused.getTag();
        int side = dp(tv ? 40 : wide ? 28 : 16);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.BG);
        if (!details.backdrop.isEmpty()) {
            ImageView back = new ImageView(this);
            back.setScaleType(ImageView.ScaleType.CENTER_CROP);
            back.setAlpha(0.45f);
            frame.addView(back, new FrameLayout.LayoutParams(-1, dp(wide ? 340 : 240), Gravity.TOP));
            Images.load(back, new View(this), details.backdrop);
            View fade = new View(this);
            fade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[] {Ui.BG, Ui.BG & 0x00FFFFFF}));
            frame.addView(fade, new FrameLayout.LayoutParams(-1, dp(wide ? 340 : 240), Gravity.TOP));
        }

        LinearLayout page = Ui.box(this, true);
        page.setPadding(side, dp(tv ? 40 : 24), side, dp(32));
        LinearLayout head = Ui.box(this, false);
        FrameLayout picture = new FrameLayout(this);
        picture.setBackground(Ui.shape(Ui.LOGO, dp(10), 0, 0));
        picture.setClipToOutline(true);
        TextView letter = Ui.text(this, name.title.substring(0, name.title.offsetByCodePoints(0, 1)), 40, Ui.MUTED, true);
        letter.setGravity(Gravity.CENTER);
        picture.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        if (details.poster.isEmpty()) Images.load(poster, letter, content, Images.PAGE); else Images.load(poster, letter, details.poster, content.logo);
        int pw = dp(wide ? 190 : 116);
        head.addView(picture, Ui.lp(pw, pw * 3 / 2, 0));

        LinearLayout text = Ui.box(this, true);
        text.addView(Ui.text(this, details.title.isEmpty() ? name.title : details.title, wide ? 28 : 22, Ui.TEXT, true));
        String line = details.line();
        if (line.isEmpty() && name.year > 0) line = String.valueOf(name.year);
        if (!line.isEmpty()) text.addView(Ui.text(this, line, 14, Ui.MUTED, false), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(6), 0, 0));
        ownText = Ui.text(this, "", 14, Ui.DONE, true); // filled by updateButtons()
        text.addView(ownText, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(8), 0, 0));
        head.addView(text, Ui.margin(Ui.lp(0, -2, 1), dp(wide ? 28 : 16), 0, 0, 0));
        page.addView(head, Ui.lp(-1, -2, 0));

        LinearLayout below = wide ? text : page;
        if (content.copies != null) versions(below);
        below.addView(buttons(wide), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(16), 0, 0));
        if (loading) {
            ProgressBar w = new ProgressBar(this);
            below.addView(w, Ui.margin(Ui.lp(dp(36), dp(36), 0), 0, dp(20), 0, 0));
        } else {
            if (!details.summary.isEmpty()) {
                section(below, "Résumé");
                TextView s = Ui.text(this, details.summary, 16, Ui.TEXT, false);
                s.setLineSpacing(dp(4), 1);
                below.addView(s, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(6), 0, 0));
            } else {
                String why = !problem.isEmpty() ? problem : details.isEmpty() ? (series() ? "Série non reconnue. Corrige son titre pour relancer la recherche." : "Film non reconnu. Corrige son titre pour relancer la recherche.") : "Aucun résumé disponible.";
                below.addView(Ui.text(this, why, 15, Ui.MUTED, false), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(18), 0, 0));
            }
            person(below, series() ? "Création" : "Réalisation", details.people);
            person(below, "Avec", details.cast);
        }
        if (!details.notice.isEmpty()) below.addView(Ui.text(this, details.notice, 14, Ui.ACCENT, false), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(12), 0, 0));
        if (series()) episodes(page);
        if (!loading) footer(page);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(page, new ViewGroup.LayoutParams(-1, -2));
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
        View again = focus == null ? null : frame.findViewWithTag(focus);
        if (again == null) again = frame.findViewWithTag("play");
        if (again != null) again.requestFocus();
        updateButtons();
    }

    private void section(LinearLayout l, String s) { l.addView(Ui.text(this, s, 17, Ui.TEXT, true), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(22), 0, 0)); }

    private void person(LinearLayout l, String label, String names) {
        if (names.isEmpty()) return;
        l.addView(Ui.text(this, label + " : " + names, 14, Ui.MUTED, false), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(12), 0, 0));
    }

    private View buttons(boolean wide) {
        Channel first = series() ? next() : copy;
        History.Entry place = App.me.library.history.get(first.url);
        boolean begun = place != null && place.position > 0;
        String play = (begun ? "Reprendre" : "Lire") + (series() && first.season + first.episode > 0 ? " " + label(first) : "") + (begun ? " à " + Text.clock(place.position) : "");
        TextView a = Ui.button(this, play, R.drawable.ic_play, v -> play(first));
        a.setBackground(Ui.states(this, Ui.ACCENT, 12));
        a.setTextColor(Ui.ON_ACCENT);
        a.setCompoundDrawables(Ui.icon(this, R.drawable.ic_play, Ui.ON_ACCENT, 22), null, null, null);
        // The highlighted state is dark, so the text has to follow.
        a.setOnFocusChangeListener((v, on) -> {
            a.setTextColor(on ? Ui.TEXT : Ui.ON_ACCENT);
            a.setCompoundDrawables(Ui.icon(this, R.drawable.ic_play, on ? Ui.TEXT : Ui.ON_ACCENT, 22), null, null, null);
        });
        a.setTag("play");
        TextView start = Ui.button(this, "Depuis le début", R.drawable.ic_replay, v -> play(first, true));
        start.setTag("start");
        start.setVisibility(begun ? View.VISIBLE : View.GONE);
        TextView b = Ui.button(this, "Bande-annonce", R.drawable.ic_movie, v -> trailer());
        b.setTag("trailer");
        TextView outside = Ui.button(this, "Lecteur externe", R.drawable.ic_tv, v -> outside(first));
        outside.setTag("outside");
        ownButton = Ui.button(this, "Lire l'enregistrement", R.drawable.ic_done, v -> {
            Recording r = mine();
            if (r != null) MainActivity.play(this, r);
        });
        ownButton.setTag("own");
        recordButton = Ui.button(this, "", R.drawable.ic_record, v -> record());
        recordButton.setTag("record");
        recordButton.setVisibility(series() ? View.GONE : View.VISIBLE);
        favoriteButton = Ui.button(this, "", R.drawable.ic_star_border, v -> { App.me.library.toggleFavorite(content); updateButtons(); });
        favoriteButton.setTag("favorite");
        LinearLayout row = Ui.box(this, false);
        for (View v : new View[] {a, start, ownButton, b, recordButton, favoriteButton, outside}) row.addView(v, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(8), 0));
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(row);
        return s;
    }

    private void updateButtons() {
        if (favoriteButton == null) return;
        boolean on = App.me.library.isFavorite(content);
        favoriteButton.setText(on ? "Favori" : "Ajouter aux favoris");
        favoriteButton.setCompoundDrawables(Ui.icon(this, on ? R.drawable.ic_star : R.drawable.ic_star_border, on ? Ui.ACCENT : Ui.MUTED, 22), null, null, null);
        boolean running = RecordService.byUrl(copy.url) != null;
        recordButton.setText(!running ? MainActivity.recordLabel(copy) : RecordService.byUrl(copy.url).canPause() ? "Pause ou arrêt du téléchargement" : "Arrêter l'enregistrement");
        recordButton.setCompoundDrawables(Ui.icon(this, running ? R.drawable.ic_stop : R.drawable.ic_record, Ui.REC, 22), null, null, null);
        Recording r = mine();
        boolean other = r != null && copy != content && Recorded.of(copy) == null;
        int n = series() ? Recorded.episodes(content) : 0;
        ownButton.setVisibility(r == null ? View.GONE : View.VISIBLE);
        ownButton.setCompoundDrawables(Ui.icon(this, R.drawable.ic_done, Ui.DONE, 22), null, null, null);
        ownText.setVisibility(r == null && n == 0 ? View.GONE : View.VISIBLE);
        ownText.setText(r != null ? (Recorded.whole(r) ? "✓ " : "") + (other ? "Une autre version est ici : " + Recorded.label(content, r).toLowerCase(java.util.Locale.FRENCH) : Recorded.label(copy, r)) + " · " + Text.size(r.bytes) + " · " + new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.FRENCH).format(new java.util.Date(r.started))
                : "✓ " + n + (n > 1 ? " épisodes déjà enregistrés" : " épisode déjà enregistré"));
        if (series() && episodeList != null) showSeason();
    }

    /** The recording of this copy, else of another one. */
    private Recording mine() {
        Recording r = Recorded.of(copy);
        return r != null || copy == content ? r : Recorded.of(content);
    }

    private void record() {
        RecordService.Job j = RecordService.byUrl(copy.url);
        if (j != null) MainActivity.stopOrPause(this, j); else MainActivity.record(this, copy);
    }

    private void footer(LinearLayout page) {
        LinearLayout row = Ui.box(this, false);
        TextView fix = Ui.button(this, "Corriger le titre", R.drawable.ic_search, v -> correct());
        fix.setTag("fix");
        row.addView(fix, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(8), 0));
        TextView spoken = Ui.button(this, French.LABELS[copy.french], R.drawable.ic_subtitles, v -> language());
        spoken.setTag("spoken");
        row.addView(spoken, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(8), 0));
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(row);
        page.addView(s, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(28), 0, 0));
        String credit = details.source.isEmpty() ? "" : "Informations : " + details.source + ".";
        if (details.source.contains("TMDB")) credit += "\nThis product uses the TMDB API but is not endorsed or certified by TMDB.";
        if (!credit.isEmpty()) page.addView(Ui.text(this, credit, 12, Ui.MUTED, false), Ui.margin(Ui.lp(-1, -2, 0), 0, dp(12), 0, 0));
    }

    // ---- Language ----

    private void language() {
        new Ui.Menu(this, "Langue : " + French.LABELS[copy.french])
                .add("Vérifier dans la vidéo", () -> listen(series() ? next() : copy))
                .add("C'est en français", () -> said(Catalog.SAID_YES))
                .add("Ce n'est pas en français", () -> said(Catalog.SAID_NO))
                .add("Laisser l'application décider", () -> said(Catalog.NOTHING)).show();
    }

    private void said(int what) {
        Sorter.say(copy, what);
        App.UI.postDelayed(() -> { if (!isDestroyed()) build(); }, 700);
    }

    /** Opens the video just long enough to read what its sound tracks are. */
    private void listen(Channel c) {
        Toast.makeText(this, "Lecture des pistes son…", Toast.LENGTH_SHORT).show();
        App.IO.execute(() -> {
            List<String> found = new ArrayList<>();
            String why = null;
            android.media.MediaExtractor x = new android.media.MediaExtractor();
            try {
                java.util.Map<String, String> h = new java.util.HashMap<>();
                h.put("User-Agent", c.userAgent != null ? c.userAgent : fr.moniptv.core.Http.USER_AGENT);
                if (c.referrer != null) h.put("Referer", c.referrer);
                String secret = c.auth == null ? null : c.auth.headerFor(new java.net.URL(c.url));
                if (secret != null) h.put("Authorization", secret);
                x.setDataSource(c.url, h);
                for (int i = 0; i < x.getTrackCount(); i++) {
                    android.media.MediaFormat f = x.getTrackFormat(i);
                    if (f.getString("mime").startsWith("audio/")) found.add(f.containsKey("language") ? f.getString("language") : null);
                }
            } catch (IOException | RuntimeException e) { why = "Vidéo injoignable, ou format que cet appareil ne lit pas ainsi."; } finally { x.release(); }
            StringBuilder names = new StringBuilder();
            for (String l : found) names.append(names.length() > 0 ? ", " : "").append(l == null || l.isEmpty() || l.equals("und") ? "non précisée" : new java.util.Locale(l).getDisplayLanguage(java.util.Locale.FRENCH));
            String text = why != null ? why : found.isEmpty() ? "Aucune piste son trouvée." : "Son : " + names;
            Sorter.heard(c, found);
            App.UI.post(() -> {
                Toast.makeText(App.me, text, Toast.LENGTH_LONG).show();
                App.UI.postDelayed(() -> { if (!isDestroyed()) build(); }, 700);
            });
        });
    }

    // ---- Episodes ----

    static String label(Channel c) {
        if (c.season == 0 && c.episode == 0) return "";
        return "S" + (c.season < 10 ? "0" : "") + c.season + (c.episode == 0 ? "" : "E" + (c.episode < 10 ? "0" : "") + c.episode);
    }

    private String last() {
        History.Entry e = App.me.library.history.ofShow(content.url);
        return e != null ? e.url : prefs().getString("last:" + content.url, "");
    }

    /** The episode opened last, or the first one. */
    private Channel next() {
        String last = last();
        List<Channel> l = visible();
        for (Channel c : l) if (c.url.equals(last)) return c;
        // Last seen in another version: same episode in this one.
        for (Channel o : content.episodes) if (o.url.equals(last) && o.episode > 0) for (Channel c : l) if (c.season == o.season && c.episode == o.episode) return c;
        for (Channel c : l) if (c.season > 0) return c;
        return l.get(0);
    }

    /** The episodes of the chosen version, each once. */
    private List<Channel> visible() {
        if (version == null) version = usual();
        if (!version.isEmpty()) for (Channel c : content.episodes) if (version.equals(c.version)) return Shows.like(content.episodes, c);
        return content.episodes;
    }

    /** The version chosen before for this series; else the one seen last, the country of the filter, then the language of the device. */
    private String usual() {
        List<String> all = Shows.versions(content);
        if (all.isEmpty()) return "";
        String kept = prefs().getString("version:" + content.url, null), last = last();
        if (kept != null && (kept.isEmpty() || all.contains(kept))) return kept;
        for (Channel c : content.episodes) if (c.url.equals(last) && c.version != null) return c.version;
        for (String place : new String[] {prefs().getString("country", ""), java.util.Locale.getDefault().getCountry()})
            for (Channel c : content.episodes) if (c.version != null && !place.isEmpty() && c.country().equals(place)) return c.version;
        return "";
    }

    /** The copy that was opened or chosen before; else the one on this device, the country of the filter, then French. */
    private Channel usualCopy() {
        Channel opened = chosen;
        chosen = null;
        if (opened != null) for (Channel c : content.copies) if (c.url.equals(opened.url)) return c;
        String kept = prefs().getString("version:" + content.url, null);
        if (kept != null) for (Channel c : content.copies) if (kept.equals(c.version)) return c;
        History.Entry e = App.me.library.history.of(content);
        if (e != null) for (Channel c : content.copies) if (c.url.equals(e.url)) return c;
        for (Channel c : content.copies) if (Recorded.of(c) != null) return c;
        return Films.best(content, null);
    }

    private void versions(LinearLayout page) {
        List<String> all = Shows.versions(content);
        if (all.isEmpty()) return;
        if (series()) {
            visible(); // settles the choice
            all.add("");
        } else version = copy.version;
        section(page, "Version");
        LinearLayout row = Ui.box(this, false);
        for (String v : all) {
            String flag = "";
            for (Channel c : series() ? content.episodes : content.copies) if (v.equals(c.version) && !c.country().isEmpty()) { flag = Countries.flag(c.country()) + "  "; break; }
            TextView t = Ui.button(this, v.isEmpty() ? "Toutes" : flag + v, 0, x -> {
                version = v;
                if (!series()) for (Channel c : content.copies) if (v.equals(c.version)) copy = c;
                rows = STEP;
                prefs().edit().putString("version:" + content.url, v).apply();
                build();
            });
            t.setTag("version" + v);
            t.setTextColor(v.equals(version) ? Ui.ACCENT : Ui.TEXT);
            row.addView(t, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(8), 0));
        }
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(row);
        page.addView(s, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(10), 0, 0));
    }

    private void episodes(LinearLayout page) {
        versions(page);
        TreeSet<Integer> all = new TreeSet<>();
        for (Channel c : visible()) all.add(c.season);
        if (!all.contains(season)) season = next().season;
        section(page, "Épisodes");
        if (all.size() > 1) {
            LinearLayout row = Ui.box(this, false);
            List<TextView> chips = new ArrayList<>();
            for (int n : all) {
                TextView t = Ui.button(this, n == 0 ? "Autres" : "Saison " + n, 0, null);
                t.setTag("season" + n);
                t.setTextColor(n == season ? Ui.ACCENT : Ui.TEXT);
                t.setOnClickListener(v -> {
                    season = n;
                    rows = STEP;
                    for (TextView o : chips) o.setTextColor(o == t ? Ui.ACCENT : Ui.TEXT);
                    showSeason();
                });
                chips.add(t);
                row.addView(t, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(8), 0));
            }
            HorizontalScrollView s = new HorizontalScrollView(this);
            s.setHorizontalScrollBarEnabled(false);
            s.addView(row);
            page.addView(s, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(10), 0, 0));
        }
        TextView down = Ui.button(this, "Télécharger la saison…", R.drawable.ic_down, v -> downloadSeason());
        down.setTag("downloadSeason");
        page.addView(down, Ui.margin(Ui.lp(-2, -2, 0), 0, dp(10), 0, 0));
        episodeList = Ui.box(this, true); // filled by updateButtons()
        page.addView(episodeList, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(10), 0, 0));
    }

    private void downloadSeason() {
        List<String> all = Shows.versions(content);
        if (all.isEmpty() || !version.isEmpty()) { chooseEpisodes(visible(), version); return; }
        // All versions are on screen: nobody wants each episode in every language.
        Ui.Menu m = new Ui.Menu(this, "Télécharger en quelle version ?");
        for (String v : all) for (Channel c : content.episodes) if (v.equals(c.version)) {
            m.add((c.country().isEmpty() ? "" : Countries.flag(c.country()) + "  ") + v, () -> chooseEpisodes(Shows.like(content.episodes, c), v));
            break;
        }
        m.show();
    }

    private void chooseEpisodes(List<Channel> from, String kind) {
        List<Channel> l = new ArrayList<>();
        for (Channel c : from) if (c.season == season) l.add(c);
        if (l.isEmpty()) { Toast.makeText(this, "Aucun épisode de cette saison dans cette version.", Toast.LENGTH_LONG).show(); return; }
        String[] names = new String[l.size()];
        boolean[] on = new boolean[l.size()];
        for (int i = 0; i < names.length; i++) {
            Channel c = l.get(i);
            Recording r = Recorded.of(c);
            boolean busy = RecordService.byUrl(c.url) != null, waits = RecordService.queued(c.url) != null;
            String extra = Titles.parse(c.name).episodeTitle, code = label(c);
            names[i] = (code.isEmpty() ? c.name : code + (extra.isEmpty() ? "" : " · " + extra)) + (busy ? " (en cours)" : waits ? " (en attente)" : r != null ? " (" + Recorded.label(c, r) + ")" : "");
            on[i] = !busy && !waits && (r == null || !Recorded.whole(r));
        }
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this).setTitle((season > 0 ? "Saison " + season : "Épisodes") + (kind.isEmpty() ? "" : " · " + kind))
                .setMultiChoiceItems(names, on, (x, i, yes) -> on[i] = yes).setNegativeButton("Annuler", null).setNeutralButton("Tout / rien", null).setPositiveButton("Télécharger", (x, w) -> {
                    List<Channel> chosen = new ArrayList<>();
                    for (int i = 0; i < on.length; i++) if (on[i]) chosen.add(l.get(i));
                    if (chosen.isEmpty()) Toast.makeText(this, "Coche au moins un épisode.", Toast.LENGTH_LONG).show(); else MainActivity.download(chosen);
                }).show();
        // Set here so that the dialog stays open.
        d.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean any = false;
            for (boolean b : on) any |= b;
            for (int i = 0; i < on.length; i++) {
                on[i] = !any;
                d.getListView().setItemChecked(i, on[i]);
            }
        });
    }

    private void showSeason() {
        View f = getCurrentFocus();
        Object tag = f == null ? null : f.getTag();
        episodeList.removeAllViews();
        String last = last();
        List<Channel> all = new ArrayList<>();
        int at = 0;
        for (Channel c : visible()) if (c.season == season) {
            if (c.url.equals(last)) at = all.size();
            all.add(c);
        }
        rows = Math.max(rows, at + 10); // the current episode is always listed
        for (Channel c : all.subList(0, Math.min(rows, all.size()))) {
            String extra = Titles.parse(c.name).episodeTitle, code = label(c);
            boolean running = RecordService.byUrl(c.url) != null;
            Recording had = running ? null : Recorded.of(c);
            // Named only when the list does not hold a single version: a replacement in another quality says so too.
            String kind = c.version == null || c.version.equals(version) ? "" : "  ·  " + (c.country().isEmpty() ? "" : Countries.flag(c.country()) + " ") + c.version;
            String own = had == null ? "" : "  ·  " + (Recorded.whole(had) ? "✓ " : "") + Recorded.label(c, had);
            TextView t = Ui.button(this, code.isEmpty() ? c.name + kind + own : code + kind + own + (extra.isEmpty() ? "" : "  ·  " + extra), running ? R.drawable.ic_record : R.drawable.ic_play, v -> play(c));
            if (running) t.setCompoundDrawables(Ui.icon(this, R.drawable.ic_record, Ui.REC, 22), null, null, null);
            boolean waits = RecordService.queued(c.url) != null;
            if (waits) t.setCompoundDrawables(Ui.icon(this, R.drawable.ic_history, Ui.ACCENT, 22), null, null, null);
            else if (had != null) t.setCompoundDrawables(Ui.icon(this, Recorded.whole(had) ? R.drawable.ic_done : R.drawable.ic_pause, Ui.DONE, 22), null, null, null);
            if (c.url.equals(last)) t.setTextColor(Ui.ACCENT);
            t.setTag("episode" + c.url);
            t.setOnLongClickListener(v -> { menu(c); return true; });
            episodeList.addView(t, Ui.margin(Ui.lp(-1, -2, 0), 0, 0, 0, dp(6)));
        }
        if (all.size() > rows) {
            TextView more = Ui.button(this, "Afficher la suite (" + (all.size() - rows) + " épisodes)", R.drawable.ic_down, v -> {
                int first = rows;
                rows += STEP;
                showSeason();
                View next = episodeList.getChildAt(first);
                if (next != null) next.requestFocus();
            });
            episodeList.addView(more, Ui.lp(-1, -2, 0));
        }
        View again = tag == null ? null : episodeList.findViewWithTag(tag);
        if (again != null) again.requestFocus();
    }

    private void menu(Channel c) {
        RecordService.Job j = RecordService.byUrl(c.url);
        Ui.Menu m = new Ui.Menu(this, c.version == null ? c.name : c.name + " · " + c.version).add("Lire", () -> play(c));
        MainActivity.own(this, m, c);
        m.add("Lire avec un lecteur externe", () -> outside(c));
        if (j != null) MainActivity.stopping(m, j); else m.add(MainActivity.recordLabel(c), () -> MainActivity.record(this, c));
        m.show();
    }

    private void play(Channel c) { play(c, false); }

    private void outside(Channel c) {
        Channel next = null;
        if (series()) {
            prefs().edit().putString("last:" + content.url, c.url).apply();
            List<Channel> q = Shows.like(content.episodes, c);
            int i = q.indexOf(c) + 1;
            if (i < q.size()) next = q.get(i);
        }
        Players.elsewhere(this, c, next, false, null);
    }

    /** Comes after onRestart(): the page is made again to show the new place. */
    @Override protected void onActivityResult(int code, int result, Intent data) { if (Players.result(code, data) && content != null) build(); }

    private void play(Channel c, boolean restart) {
        List<Channel> q = series() ? Shows.like(content.episodes, c) : Collections.singletonList(c); // the next one in the same language
        if (series()) prefs().edit().putString("last:" + content.url, c.url).apply();
        Players.open(this, q, q.indexOf(c), restart);
    }

    // ---- Trailer ----

    private void trailer() {
        List<Intent> tries = new ArrayList<>();
        String t = details.title.isEmpty() ? name.title : details.title;
        int y = details.year > 0 ? details.year : name.year;
        String search = t + (y > 0 ? " " + y : "") + (series() ? " série" : "") + " bande annonce VF";
        if (!details.trailer.isEmpty()) {
            tries.add(new Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:" + details.trailer)));
            tries.add(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + details.trailer)));
        } else {
            for (String app : new String[] {"com.google.android.youtube", "com.google.android.youtube.tv"}) tries.add(new Intent(Intent.ACTION_SEARCH).setPackage(app).putExtra("query", search));
            tries.add(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results").buildUpon().appendQueryParameter("search_query", search).build()));
        }
        for (Intent i : tries) {
            try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (ActivityNotFoundException | SecurityException e) { /* next one */ }
        }
        Toast.makeText(this, "Ni YouTube ni navigateur sur cet appareil.", Toast.LENGTH_LONG).show();
    }

    // ---- Corrections and key ----

    private void correct() {
        LinearLayout l = Ui.box(this, true);
        l.setPadding(dp(20), dp(12), dp(20), 0);
        EditText t = Ui.field(this, "Titre"), y = Ui.field(this, "Année (facultatif)");
        t.setText(name.title);
        y.setInputType(InputType.TYPE_CLASS_NUMBER);
        if (name.year > 0) y.setText(String.valueOf(name.year));
        l.addView(t, Ui.lp(-1, -2, 0));
        l.addView(y, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(10), 0, 0));
        new AlertDialog.Builder(this).setTitle("Corriger le titre").setView(l).setNegativeButton("Annuler", null).setPositiveButton("Rechercher", (d, w) -> {
            String s = t.getText().toString().trim();
            if (s.isEmpty()) return;
            name.title = s;
            name.year = number(y.getText().toString());
            work = 0;
            prefs().edit().putString("title:" + content.url, s + "\n" + name.year).apply();
            details = new Details();
            loading = true;
            build();
            load(true);
        }).show();
    }

    static void askKey(Activity a, Runnable done) {
        LinearLayout l = Ui.box(a, true);
        int p = Ui.dp(a, 20);
        l.setPadding(p, p / 2, p, 0);
        l.addView(Ui.text(a, "TMDB fournit résumés en français, affiches et bandes-annonces. Crée un compte gratuit sur themoviedb.org, puis Paramètres > API, et colle ici ta clé. "
                + "Laisse vide pour t'en passer.", 14, Ui.MUTED, false));
        EditText e = Ui.field(a, "Clé TMDB");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(key());
        l.addView(e, Ui.margin(Ui.lp(-1, -2, 0), 0, p / 2, 0, 0));
        new AlertDialog.Builder(a).setTitle("Fiches films et séries").setView(l).setNegativeButton("Annuler", null).setPositiveButton("Enregistrer", (d, w) -> {
            String k = e.getText().toString().trim();
            if (k.isEmpty()) { prefs().edit().remove("tmdb").apply(); done.run(); return; }
            Toast.makeText(a, "Vérification de la clé…", Toast.LENGTH_SHORT).show();
            App.IO.execute(() -> {
                String r = null;
                try { Details.checkKey(k); } catch (IOException | RuntimeException x) { r = Library.explain(x); }
                String bad = r;
                App.UI.post(() -> {
                    Toast.makeText(App.me, bad == null ? "Clé TMDB enregistrée" : "Clé non enregistrée : " + bad, Toast.LENGTH_LONG).show();
                    if (bad != null) return;
                    prefs().edit().putString("tmdb", k).apply();
                    if (!a.isDestroyed()) done.run();
                });
            });
        }).show();
    }
}
