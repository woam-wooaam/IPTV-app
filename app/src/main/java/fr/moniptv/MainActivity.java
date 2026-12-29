package fr.moniptv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import fr.moniptv.core.Access;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Countries;
import fr.moniptv.core.French;
import fr.moniptv.core.Films;
import fr.moniptv.core.Genres;
import fr.moniptv.core.History;
import fr.moniptv.core.Search;
import fr.moniptv.core.Shelves;
import fr.moniptv.core.Shows;
import fr.moniptv.core.Shrink;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int LIVE = 0, MOVIES = 1, SERIES = 2, FAVORITES = 3, RECORDINGS = 4, RESUME = 5, HOME = 6;
    private static final String[] SECTIONS = {"Direct", "Films", "Séries", "Favoris", "Enregistrements", "Reprendre", "Accueil"};
    private static final int[] ICONS = {R.drawable.ic_tv, R.drawable.ic_movie, R.drawable.ic_playlist, R.drawable.ic_star, R.drawable.ic_record, R.drawable.ic_history, R.drawable.ic_home};
    private static final int[] ORDER = {HOME, LIVE, MOVIES, SERIES, RESUME, FAVORITES, RECORDINGS};
    private static final String NONE = "-";
    private static final int PICK_FILE = 1, ASK_NOTIFICATIONS = 2, ASK_STORAGE = 3, ASK_FOLDERS = 4;

    private Library lib;
    private int section;
    /** Empty: everything. NONE: entries without a country or category. */
    private String country = "", group = "", query = "";
    private List<Channel> shown = new ArrayList<>();
    /** What shown was made from; the same request is not worked out twice. */
    private String shownFor = "";
    private volatile int filterNumber;
    private boolean toTop;
    private List<Recording> recordings = new ArrayList<>();

    private final TextView[] tabs = new TextView[SECTIONS.length];
    private TextView genreButton, yearButton, languageButton, sortButton;
    private View more;
    /** Filters of films and series. Empty for everything. genre: number of Genres.NAMES; years: "2024" or "2010-" for ten years; language: see LANGUAGES. */
    private String genre = "", years = "", language = "", sort = "";
    private TextView countryButton, groupButton, playlistButton, counter, messageText, messageButton;
    private LinearLayout filters, message;
    private LinearLayout recordingBar;
    private ProgressBar progress;
    private GridView grid;
    private EditText search;
    private int rowColumns, posterColumns;
    private Runnable messageAction;
    private Recording toExport;
    private boolean visible;

    private final Runnable applyQuery = this::refresh;
    private final Runnable jobsChanged = this::onJobsChanged;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (section == RECORDINGS) for (Recording r : recordings) if (RecordService.isActive(r.dir) || CompressService.busy(r.dir)) { adapter.notifyDataSetChanged(); break; }
            App.UI.postDelayed(this, 1000);
        }
    };

    private void onJobsChanged() {
        if (section == RECORDINGS) loadRecordings(); else adapter.notifyDataSetChanged();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        lib = App.me.library;
        country = lib.prefs().getString("country", "");
        section = Math.max(0, Math.min(SECTIONS.length - 1, lib.prefs().getInt("section", HOME)));
        if (!lib.prefs().getBoolean("home", false)) { // shown once after the update that brought it, then the last section comes back as before
            section = HOME;
            lib.prefs().edit().putBoolean("home", true).apply();
        }
        group = lib.prefs().getString("group", "");
        genre = lib.prefs().getString("genre", "");
        years = lib.prefs().getString("years", "");
        language = lib.prefs().getString("language", "");
        sort = lib.prefs().getString("sort", "");
        if (b != null) {
            section = b.getInt("section");
            group = b.getString("group", "");
            query = b.getString("query", "");
        }
        if (getIntent().getBooleanExtra("recordings", false)) section = RECORDINGS;
        build();
        if (b == null) Updater.check(this, false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra("recordings", false)) open(RECORDINGS);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("section", section);
        b.putString("group", group);
        b.putString("query", query);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        if (choosing) {
            choosing = false;
            if (!Places.canAsk()) chooseFolder(); // back from the settings of Android
        }
        lib.listener = this::refresh;
        RecordService.LISTENERS.add(jobsChanged);
        refresh();
        Recorded.refresh();
        App.IO.execute(RecordService::resumeAll);
        App.UI.postDelayed(tick, 1000);
    }

    @Override protected void onStop() {
        visible = false;
        App.UI.removeCallbacks(tick);
        App.UI.removeCallbacks(applyQuery);
        lib.listener = null;
        RecordService.LISTENERS.remove(jobsChanged);
        super.onStop();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
        refresh();
    }

    // ---- Layout ----

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        boolean tv = Ui.isTv(this), wide = tv || getResources().getConfiguration().screenWidthDp >= 800;
        int side = tv ? dp(28) : dp(wide ? 20 : 12), gap = dp(8);
        for (int i = 0; i < tabs.length; i++) {
            int n = i;
            tabs[i] = Ui.button(this, SECTIONS[i], ICONS[i], v -> open(n));
            tabs[i].setId(View.generateViewId());
        }
        playlistButton = Ui.button(this, "", R.drawable.ic_settings, v -> playlists());
        countryButton = Ui.button(this, "", 0, v -> chooseCountry());
        groupButton = Ui.button(this, "", 0, v -> chooseGroup());
        for (TextView b : new TextView[] {countryButton, groupButton}) {
            b.setCompoundDrawablePadding(dp(4));
            b.setCompoundDrawables(null, null, Ui.icon(this, R.drawable.ic_down, Ui.MUTED, 22), null);
        }
        search = Ui.field(this, "Titre, genre, année…");
        search.setCompoundDrawablePadding(dp(8));
        search.setCompoundDrawables(Ui.icon(this, R.drawable.ic_search, Ui.MUTED, 22), null, null, null);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); // titles are not in the dictionary of the keyboard
        search.setText(query);
        search.addTextChangedListener(new Ui.Typed() {
            @Override void on(String s) {
                query = s.trim();
                App.UI.removeCallbacks(applyQuery);
                App.UI.postDelayed(applyQuery, 250);
            }
        });
        search.setOnEditorActionListener((v, id, e) -> {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
            grid.requestFocus();
            return true;
        });
        counter = Ui.line(this, "", 13, Ui.MUTED, false);

        grid = new GridView(this);
        int width = getResources().getConfiguration().screenWidthDp;
        rowColumns = wide ? Math.max(2, (width - 240) / 270) : 1;
        posterColumns = Math.max(3, (wide ? width - 240 : width) / 130);
        grid.setNumColumns(posters() ? posterColumns : rowColumns);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(gap);
        grid.setSelector(android.R.color.transparent);
        grid.setClipToPadding(false);
        grid.setPadding(0, dp(4), 0, dp(24));
        grid.setFastScrollEnabled(!tv);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((g, v, i, id) -> activate(i));
        grid.setOnItemLongClickListener((g, v, i, id) -> { menu(i); return true; });

        messageText = Ui.text(this, "", 16, Ui.MUTED, false);
        messageText.setGravity(Gravity.CENTER);
        messageButton = Ui.button(this, "", 0, v -> { if (messageAction != null) messageAction.run(); });
        messageButton.setTextColor(Ui.ACCENT);
        progress = new ProgressBar(this);
        message = Ui.box(this, true);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(24), 0, dp(24), 0);
        message.addView(progress, Ui.lp(-2, -2, 0));
        message.addView(messageText, Ui.margin(Ui.lp(-2, -2, 0), 0, dp(12), 0, dp(16)));
        message.addView(messageButton, Ui.lp(-2, -2, 0));
        FrameLayout content = new FrameLayout(this);
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        content.addView(home(tv, wide), new FrameLayout.LayoutParams(-1, -1));
        content.addView(message, new FrameLayout.LayoutParams(-1, -1));

        filters = Ui.box(this, false);
        filters.addView(countryButton, Ui.lp(0, -2, 1));
        filters.addView(groupButton, Ui.margin(Ui.lp(0, -2, 1), gap, 0, 0, 0));

        genreButton = Ui.button(this, "", 0, v -> chooseGenre());
        yearButton = Ui.button(this, "", 0, v -> chooseYear());
        languageButton = Ui.button(this, "", 0, v -> chooseLanguage());
        sortButton = Ui.button(this, "", 0, v -> chooseSort());
        LinearLayout line = Ui.box(this, false);
        for (TextView b : new TextView[] {genreButton, yearButton, languageButton, sortButton}) {
            b.setCompoundDrawablePadding(dp(6));
            line.addView(b, Ui.margin(Ui.lp(-2, -2, 0), 0, 0, gap, 0));
        }
        HorizontalScrollView lines = new HorizontalScrollView(this);
        lines.setHorizontalScrollBarEnabled(false);
        lines.addView(line);
        more = lines;

        recordingBar = Ui.box(this, true);
        LinearLayout pair = Ui.box(this, false);
        pair.addView(Ui.button(this, "Récupérer par Wi-Fi", R.drawable.ic_wifi, v -> wifi()), Ui.lp(0, -2, 1));
        pair.addView(Ui.button(this, "Stockage", R.drawable.ic_storage, v -> storage()), Ui.margin(Ui.lp(0, -2, 1), gap, 0, 0, 0));
        recordingBar.addView(pair, Ui.lp(-1, -2, 0));
        queueButton = Ui.button(this, "", R.drawable.ic_pause, v -> { if (RecordService.held()) RecordService.resumeQueue(); else RecordService.pauseAll(); });
        queueButton.setOnLongClickListener(v -> { queueMenu(); return true; });
        recordingBar.addView(queueButton, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
        updateQueue();
        if (!tv) recordingBar.addView(Ui.button(this, "Envoyer sur ma TV", R.drawable.ic_tv, v -> chooseForTv()), Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
        recordingBar.setVisibility(View.GONE);

        LinearLayout root = Ui.box(this, !wide);
        root.setBackgroundColor(Ui.BG);
        if (wide) {
            LinearLayout rail = Ui.box(this, true);
            rail.setPadding(side, dp(tv ? 24 : 16), dp(12), dp(16));
            rail.addView(brand(), Ui.margin(Ui.lp(-1, -2, 0), dp(6), 0, 0, dp(16)));
            for (int n : ORDER) rail.addView(tabs[n], Ui.margin(Ui.lp(-1, -2, 0), 0, 0, 0, dp(6)));
            rail.addView(new View(this), Ui.lp(1, 0, 1));
            rail.addView(playlistButton, Ui.lp(-1, -2, 0));
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setBackgroundColor(Ui.PANEL);
            scroll.addView(rail, new ViewGroup.LayoutParams(-1, -1));
            root.addView(scroll, Ui.lp(dp(tv ? 244 : 230), -1, 0));
            LinearLayout main = Ui.box(this, true);
            main.setPadding(dp(16), dp(tv ? 24 : 16), side, 0);
            LinearLayout bar = Ui.box(this, false);
            bar.addView(filters, Ui.lp(0, -2, 2));
            bar.addView(recordingBar, Ui.lp(0, -2, 2));
            bar.addView(search, Ui.margin(Ui.lp(0, -2, 1), gap, 0, 0, 0));
            main.addView(bar, Ui.lp(-1, -2, 0));
            main.addView(more, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
            main.addView(counter, Ui.margin(Ui.lp(-1, -2, 0), dp(4), dp(10), 0, dp(6)));
            main.addView(content, Ui.lp(-1, 0, 1));
            root.addView(main, Ui.lp(0, -1, 1));
        } else {
            root.setPadding(side, dp(8), side, 0);
            LinearLayout top = Ui.box(this, false);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(brand(), Ui.margin(Ui.lp(0, -2, 1), dp(4), 0, dp(12), 0));
            playlistButton.setMaxWidth(dp(190));
            top.addView(playlistButton, Ui.lp(-2, -2, 0));
            root.addView(top, Ui.lp(-1, -2, 0));
            LinearLayout row = Ui.box(this, false);
            for (int n : ORDER) row.addView(tabs[n], Ui.margin(Ui.lp(-2, -2, 0), 0, 0, dp(6), 0));
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(row);
            root.addView(hs, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(10), 0, 0));
            root.addView(filters, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
            root.addView(more, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
            root.addView(recordingBar, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
            root.addView(search, Ui.margin(Ui.lp(-1, -2, 0), 0, gap, 0, 0));
            root.addView(counter, Ui.margin(Ui.lp(-1, -2, 0), dp(4), dp(8), 0, dp(4)));
            root.addView(content, Ui.lp(-1, 0, 1));
        }
        setContentView(root);
        // For remote controls; does nothing on a touch screen.
        tabs[section].requestFocus();
    }

    private View brand() {
        TextView t = Ui.line(this, "Mon IPTV", 21, Ui.TEXT, true);
        t.setCompoundDrawablePadding(dp(8));
        t.setCompoundDrawables(Ui.icon(this, R.drawable.ic_tv, Ui.ACCENT, 26), null, null, null);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    // ---- State to screen ----

    private void open(int s) {
        if (section != s) {
            group = "";
            // The old items must not be drawn as if they belonged to the new section.
            shown = new ArrayList<>();
            shownFor = "";
            section = s;
            adapter.notifyDataSetChanged();
        }
        toTop = true;
        refresh();
    }

    /** Films and series are shown as posters, everything else as rows. */
    private boolean posters() { return section == MOVIES || section == SERIES || section == RESUME || section == HOME; }
    /** The rows of the home screen; a search there shows its results as a grid. */
    private boolean shelves() { return section == HOME && query.isEmpty(); }

    /** A copy of the current choices, usable on another thread. */
    private final class Filter {
        final int section;
        final String country, group, genre = MainActivity.this.genre, years = MainActivity.this.years, language = MainActivity.this.language;
        final List<Channel> channels = lib.channels, shows = lib.shows, films = lib.films;
        final boolean filed = lib.filed;

        Filter(int section, String country, String group) {
            this.section = section;
            this.country = country;
            this.group = group;
        }

        /** Everything in the section before the filters. Series appear once, not once per episode. */
        List<Channel> items() {
            if (section == SERIES) return shows;
            if (section == RESUME) return resume();
            if (section == MOVIES) return films;
            List<Channel> l = new ArrayList<>();
            if (section == LIVE) { for (Channel c : channels) if (c.type == Channel.LIVE) l.add(c); return l; }
            if (section == HOME) { // everything, for the search
                l.addAll(films);
                l.addAll(shows);
                for (Channel c : channels) if (c.type == Channel.LIVE) l.add(c);
                return l;
            }
            Set<String> chosen = lib.favorites();
            for (Channel c : channels) if (c.type != Channel.MOVIE && chosen.contains(c.url)) l.add(c);
            for (Channel c : films) if (lib.isFavorite(c)) l.add(c);
            for (Channel c : shows) if (chosen.contains(c.url)) l.add(c);
            return l;
        }

        /** The playlist's own entries when they are still there, otherwise what the history kept. */
        private List<Channel> resume() {
            Map<String, Channel> known = new HashMap<>();
            List<History.Entry> l = lib.history.list();
            for (History.Entry e : l) known.put(e.url, null);
            for (Channel c : channels) if (c.type != Channel.LIVE && known.containsKey(c.url)) known.put(c.url, c);
            List<Channel> out = new ArrayList<>();
            for (History.Entry e : l) {
                if (e.url.startsWith("file:")) {
                    String path = Uri.parse(e.url).getPath();
                    if (path == null || !new File(path).exists()) continue; // recording deleted, or USB drive unplugged
                }
                Channel c = known.get(e.url);
                out.add(c != null ? c : e.channel());
            }
            return out;
        }

        /** The filters are remembered: they must not hide favourites that were chosen by hand. */
        boolean own() { return section == RESUME || section == FAVORITES || section == HOME; }
        boolean inCountry(Channel c) { return own() || country.isEmpty() || (country.equals(NONE) ? c.countries.length == 0 : c.inCountry(country)); }
        private boolean sorted() { return section == MOVIES || section == SERIES; }
        boolean inGenre(Channel c) { return !sorted() || genre.isEmpty() || (genre.equals(NONE) ? c.genres == 0 : (c.genres & 1 << Integer.parseInt(genre)) != 0); }
        boolean inYears(Channel c) { return !sorted() || years.isEmpty() || (years.equals(NONE) ? c.year == 0 : years.endsWith("-") ? c.year / 10 == Integer.parseInt(years.substring(0, 4)) / 10 : c.year == Integer.parseInt(years)); }
        boolean inLanguage(Channel c) {
            if (!sorted() || language.isEmpty()) return true;
            return language.equals("fr") ? c.french >= French.LIKELY : language.equals("made") ? c.made : language.equals("sure") ? c.french == French.YES : language.equals("sub") ? c.french == French.SUBTITLED : language.equals("other") ? c.french == French.OTHER : c.french == French.UNKNOWN;
        }
        boolean inGroup(Channel c) { return own() || group.isEmpty() || (group.equals(NONE) ? c.groups.length == 0 : c.inGroup(group)); }
    }

    private void refresh() {
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == section;
            tabs[i].setTextColor(on ? Ui.ACCENT : Ui.TEXT);
            tabs[i].setCompoundDrawables(Ui.icon(this, ICONS[i], on ? Ui.ACCENT : Ui.MUTED, 22), null, null, null);
        }
        int columns = posters() ? posterColumns : rowColumns;
        if (grid.getNumColumns() != columns) grid.setNumColumns(columns);
        Library.Playlist p = lib.active();
        playlistButton.setText(p == null ? "Ajouter une liste" : p.name);
        lib.prefs().edit().putInt("section", section).putString("group", group).apply(); // for the next start
        filters.setVisibility(section == RECORDINGS || section == RESUME || section == FAVORITES || section == HOME ? View.GONE : View.VISIBLE);
        recordingBar.setVisibility(section == RECORDINGS ? View.VISIBLE : View.GONE);
        more.setVisibility(section == MOVIES || section == SERIES ? View.VISIBLE : View.GONE);
        label(genreButton, genre, "Tous les genres", genre.equals(NONE) ? "Genre inconnu" : genre.isEmpty() ? "" : Genres.NAMES[Integer.parseInt(genre)]);
        label(yearButton, years, "Toutes les années", yearLabel(years));
        label(languageButton, language, "Toutes les langues", languageLabel(language));
        label(sortButton, sort, "Ordre de la liste", sortLabel(sort));
        countryButton.setText(country.isEmpty() ? "Tous les pays" : country.equals(NONE) ? "Sans pays" : Countries.flag(country) + "  " + Countries.label(country));
        countryButton.setTextColor(country.isEmpty() ? Ui.TEXT : Ui.ACCENT);
        groupButton.setText(group.isEmpty() ? "Toutes catégories" : group.equals(NONE) ? "Sans catégorie" : group);
        groupButton.setTextColor(group.isEmpty() ? Ui.TEXT : Ui.ACCENT);
        if (section == RECORDINGS) {
            adapter.notifyDataSetChanged();
            loadRecordings();
            return;
        }

        String wanted = lib.version + "\n" + lib.history.version() + "\n" + section + "\n" + country + "\n" + group + "\n" + query + "\n" + genre + "\n" + years + "\n" + language + "\n" + sort + "\n" + lib.filed + "\n" + (shelves() ? today() : 0);
        if (wanted.equals(shownFor)) {
            adapter.notifyDataSetChanged();
            if (shelves()) showShelves(rows);
            describe();
            return;
        }
        int number = ++filterNumber;
        Filter f = new Filter(section, country, group);
        if (shelves()) {
            shelves(f, number, wanted);
            if (lib.loading || lib.active() == null || lib.error != null) describe();
            return;
        }
        Search q = new Search(query);
        String order = section == MOVIES || section == SERIES ? sort : "";
        App.FILTER.execute(() -> {
            if (number != filterNumber) return; // a newer request is waiting
            List<Channel> l = new ArrayList<>();
            for (Channel c : f.items()) if (f.inCountry(c) && f.inGroup(c) && f.inGenre(c) && f.inYears(c) && f.inLanguage(c)) l.add(c);
            if (!q.isEmpty()) l = q.in(l);
            order(l, order);
            boolean gone = l.isEmpty() && !f.group.isEmpty() && !f.channels.isEmpty() && !(f.section == SERIES && f.shows.isEmpty());
            if (gone) for (Channel c : f.items()) if (f.inGroup(c)) { gone = false; break; }
            boolean forgotten = gone;
            List<Channel> found = l;
            App.UI.post(() -> {
                if (number != filterNumber || section == RECORDINGS) return;
                shown = found;
                shownFor = wanted;
                if (forgotten) { // remembered from another list, or renamed by the provider
                    group = "";
                    refresh();
                    return;
                }
                adapter.notifyDataSetChanged();
                if (toTop) { toTop = false; grid.setSelection(0); }
                describe();
            });
        });
        if (section != RESUME && (lib.loading || lib.active() == null || lib.error != null)) describe();
    }

    /** Counter and message under the filters. */
    private void describe() {
        Library.Playlist p = lib.active();
        counter.setText(lib.channels.isEmpty() ? "" : shelves() ? Sorter.status() : String.format(Locale.FRENCH, shown.size() > 1 ? "%,d contenus" : "%,d contenu", shown.size()));
        if (section == RESUME) {
            counter.setText(shown.isEmpty() ? "" : shown.size() > 1 ? shown.size() + " contenus commencés" : "1 contenu commencé");
            if (shown.isEmpty()) say(query.isEmpty() ? "Rien à reprendre. Un film, un épisode ou un enregistrement arrêté avant la fin apparaîtra ici." : "Aucun résultat.", null, null, false);
            else say(null, null, null, false);
        } else if (lib.loading) say("Chargement de la liste…", null, null, true);
        else if (p == null) say("Ajoute une liste de chaînes (lien M3U ou fichier) pour commencer.", "Ajouter une liste", this::addPlaylist, false);
        else if (lib.error != null && lib.loginProblem) say(lib.error, "Saisir l'identifiant", () -> editLink(p), false);
        else if (lib.error != null) say(lib.error, "Réessayer", () -> lib.load(true), false);
        else if (shelves()) {
            if (!rows.isEmpty()) say(null, null, null, false);
            else if (lib.gathering || !lib.filed || !shownFor.endsWith("\n" + today())) say("Préparation de l'accueil…", null, null, true);
            else say("Rien à présenter ici : cette liste ne contient pas assez de films ou de séries.", "Voir le direct", () -> open(LIVE), false);
        } else if (!shown.isEmpty()) say(null, null, null, false);
        else if ((section == SERIES || section == FAVORITES) && lib.gathering || section == FAVORITES && !lib.filed) say("Classement…", null, null, true);
        else if (section == FAVORITES) {
            int n = lib.favorites().size();
            say(!query.isEmpty() ? "Aucun favori avec ce nom." : n == 0 ? "Aucun favori. Appuie longtemps sur une chaîne pour l'ajouter, ou utilise l'étoile sur la page d'un film ou d'une série."
                    : (n > 1 ? "Tes " + n + " favoris ne sont pas" : "Ton favori n'est pas") + " dans cette liste. Change de liste avec le bouton « " + p.name + " ».", null, null, false);
        }
        else if (section == HOME) say("Aucun résultat pour « " + query + " ».", "Effacer la recherche", () -> search.setText(""), false);
        else if (!query.isEmpty()) say("Aucun résultat dans « " + SECTIONS[section] + " »" + (own() ? "." : " avec ces filtres."), "Chercher partout", () -> open(HOME), false);
        else if (!country.isEmpty() || !group.isEmpty() || (section == MOVIES || section == SERIES) && !(genre + years + language).isEmpty()) say("Aucun contenu avec ces filtres.", "Effacer les filtres", this::clearFilters, false);
        else say("Cette liste ne contient rien dans « " + SECTIONS[section] + " ».", null, null, false);
    }

    private boolean own() { return section == FAVORITES || section == LIVE && country.isEmpty() && group.isEmpty(); }

    private void say(String text, String button, Runnable action, boolean busy) {
        message.setVisibility(text == null ? View.GONE : View.VISIBLE);
        grid.setVisibility(text == null && !shelves() ? View.VISIBLE : View.INVISIBLE);
        home.setVisibility(text == null && shelves() ? View.VISIBLE : View.INVISIBLE);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        messageText.setText(text);
        messageButton.setVisibility(button == null ? View.GONE : View.VISIBLE);
        messageButton.setText(button);
        messageAction = action;
    }

    private void clearFilters() {
        group = "";
        for (String k : new String[] {"genre", "years", "language"}) lib.prefs().edit().remove(k).apply();
        genre = years = language = "";
        query = "";
        setCountry("");
        build();
        refresh();
    }

    private void setCountry(String c) {
        country = c;
        lib.prefs().edit().putString("country", c).apply();
    }

    private TextView queueButton;

    private void updateQueue() {
        int n = RecordService.waiting();
        boolean held = RecordService.held();
        queueButton.setVisibility(n > 0 || RecordService.films() > 1 ? View.VISIBLE : View.GONE);
        queueButton.setText((held ? "Reprendre la file d'attente" : "Mettre tous les téléchargements en pause") + (n > 0 ? " (" + n + " en attente)" : ""));
        queueButton.setCompoundDrawables(Ui.icon(this, held ? R.drawable.ic_play : R.drawable.ic_pause, held ? Ui.ACCENT : Ui.MUTED, 22), null, null, null);
    }

    private void queueMenu() {
        new Ui.Menu(this, "File d'attente").add(RecordService.held() ? "Reprendre" : "Tout mettre en pause", () -> queueButton.performClick())
                .add("Vider la file d'attente", () -> Ui.confirm(this, "Vider la file ?", "Les téléchargements en attente seront retirés. Ce qui est déjà téléchargé reste.", "Vider", RecordService::clearQueue)).show();
    }

    private void loadRecordings() {
        updateQueue();
        App.IO.execute(() -> {
            List<Recording> l = Recording.all(this);
            CompressService.clean(l);
            StorageCheck.tidy();
            File target = Recording.target(this);
            long free = target.getUsableSpace();
            String in = "";
            for (Places.Place p : Places.all(this)) if (p.dir.equals(target)) in = p.chosen() ? Places.name(p, target) : p.label;
            String where = in;
            App.UI.post(() -> {
                if (section != RECORDINGS || isDestroyed()) return;
                String q = Text.fold(query);
                List<Recording> f = new ArrayList<>();
                for (Recording r : l) if (q.isEmpty() || Text.fold(r.title).contains(q)) f.add(r);
                recordings = f;
                adapter.notifyDataSetChanged();
                counter.setText(where + " · " + Text.size(free) + " libres" + (Recording.wanted().isEmpty() || target.getPath().equals(Recording.wanted()) ? "" : " (dossier choisi indisponible)"));
                if (f.isEmpty()) say("Aucun enregistrement. Appuie longtemps sur une chaîne, ou utilise le bouton rouge pendant la lecture.", null, null, false);
                else say(null, null, null, false);
            });
        });
    }

    // ---- Filters ----

    private static void count(Map<String, Integer> m, String k) {
        Integer n = m.get(k);
        m.put(k, n == null ? 1 : n + 1);
    }

    private void chooseCountry() {
        Filter f = new Filter(section, country, group);
        App.FILTER.execute(() -> {
        Map<String, Integer> n = new HashMap<>();
        int all = 0;
        for (Channel c : f.items()) {
            all++;
            if (c.countries.length == 0) count(n, NONE);
            for (String k : c.countries) count(n, k);
        }
        int total = all;
        App.UI.post(() -> { if (!isFinishing() && !isDestroyed()) offerCountries(n, total); });
        });
    }

    private void offerCountries(Map<String, Integer> n, int all) {
        choose("Pays", "Tous les pays", "Sans pays", n, all, country, k -> Countries.flag(k) + "  " + Countries.label(k), Countries::label, k -> {
            setCountry(k);
            group = "";
            toTop = true;
            refresh();
        });
    }

    private void chooseGroup() {
        Filter f = new Filter(section, country, group);
        App.FILTER.execute(() -> {
        Map<String, Integer> n = new HashMap<>();
        int all = 0;
        for (Channel c : f.items()) if (f.inCountry(c)) {
            all++;
            if (c.groups.length == 0) count(n, NONE);
            for (String k : c.groups) count(n, k);
        }
        int total = all;
        App.UI.post(() -> { if (!isFinishing() && !isDestroyed()) offerGroups(n, total); });
        });
    }

    private void offerGroups(Map<String, Integer> n, int all) {
        choose("Catégorie", "Toutes catégories", "Sans catégorie", n, all, group, k -> k, k -> k, k -> {
            group = k;
            toTop = true;
            refresh();
        });
    }

    // ---- Genre, year, language, order ----

    private static void label(TextView b, String value, String everything, String text) {
        b.setText(value.isEmpty() ? everything : text);
        b.setTextColor(value.isEmpty() ? Ui.TEXT : Ui.ACCENT);
    }

    private static String yearLabel(String y) { return y.equals(NONE) ? "Année inconnue" : y.endsWith("-") ? "Années " + y.substring(0, 4) : y; }
    private static final String[][] LANGUAGES = {{"fr", "En français (sûr ou probable)"}, {"made", "Productions françaises"}, {"sure", "En français (sûr)"}, {"sub", "VOSTFR"}, {"other", "Autres langues"}, {NONE, "Langue inconnue"}};
    private static final String[][] SORTS = {{"", "Ordre de la liste"}, {"new", "Année, récents d'abord"}, {"old", "Année, anciens d'abord"}, {"fame", "Les plus connus d'abord"}, {"name", "Nom, de A à Z"}};
    private static String languageLabel(String l) { for (String[] p : LANGUAGES) if (p[0].equals(l)) return p[1]; return ""; }
    private static String sortLabel(String l) { for (String[] p : SORTS) if (p[0].equals(l)) return p[1]; return ""; }

    /** Contents without a year go last. The order of the list stays between equals. */
    private static void order(List<Channel> l, String how) {
        if (how.equals("new")) Collections.sort(l, (a, b) -> b.year - a.year);
        else if (how.equals("old")) Collections.sort(l, (a, b) -> (a.year == 0 ? 9999 : a.year) - (b.year == 0 ? 9999 : b.year));
        else if (how.equals("fame")) Collections.sort(l, (a, b) -> b.fame - a.fame);
        else if (how.equals("name")) Collections.sort(l, (a, b) -> a.searchKey().compareTo(b.searchKey()));
    }

    private void set(String name, String value) {
        lib.prefs().edit().putString(name, value).apply();
        toTop = true;
        refresh();
    }

    private interface Keys { void of(Filter f, Channel c, Map<String, Integer> n); }

    /** Counts what each choice would show with the other filters. */
    private void counts(Keys keys, Ui.Pick<Map<String, Integer>> then) {
        Filter f = new Filter(section, country, group);
        App.FILTER.execute(() -> {
            Map<String, Integer> n = new HashMap<>();
            for (Channel c : f.items()) if (f.inCountry(c) && f.inGroup(c)) keys.of(f, c, n);
            App.UI.post(() -> { if (!isFinishing() && !isDestroyed()) then.on(n); });
        });
    }

    private static void row(List<Ui.Row> rows, Map<String, Integer> n, String key, String label) { if (n.containsKey(key)) rows.add(new Ui.Row(key, label, String.valueOf(n.get(key)))); }
    private static String all(Map<String, Integer> n) { return String.valueOf(n.containsKey("") ? n.get("") : 0); }

    private void chooseGenre() {
        counts((f, c, n) -> {
            if (!f.inYears(c) || !f.inLanguage(c)) return;
            count(n, "");
            if (c.genres == 0) count(n, NONE);
            for (int i = 0; i < Genres.NAMES.length; i++) if ((c.genres & 1 << i) != 0) count(n, String.valueOf(i));
        }, n -> {
            List<Ui.Row> rows = new ArrayList<>();
            rows.add(new Ui.Row("", "Tous les genres", all(n)));
            List<String> names = new ArrayList<>(java.util.Arrays.asList(Genres.NAMES));
            Collator french = Collator.getInstance(Locale.FRENCH);
            Collections.sort(names, french);
            for (String g : names) { int i = java.util.Arrays.asList(Genres.NAMES).indexOf(g); row(rows, n, String.valueOf(i), g); }
            row(rows, n, NONE, "Genre inconnu");
            Ui.pick(this, "Genre", rows, genre, k -> { genre = k; set("genre", k); });
        });
    }

    private void chooseYear() {
        counts((f, c, n) -> {
            if (!f.inGenre(c) || !f.inLanguage(c)) return;
            count(n, "");
            if (c.year == 0) { count(n, NONE); return; }
            count(n, String.valueOf(c.year));
            count(n, c.year / 10 * 10 + "-");
        }, n -> {
            List<Ui.Row> rows = new ArrayList<>();
            rows.add(new Ui.Row("", "Toutes les années", all(n)));
            int now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
            for (int y = now + 1; y > now - 10; y--) row(rows, n, String.valueOf(y), String.valueOf(y));
            for (int y = now / 10 * 10; y >= 1900; y -= 10) row(rows, n, y + "-", "Années " + y);
            row(rows, n, NONE, "Année inconnue");
            Ui.pick(this, "Année de sortie", rows, years, k -> { years = k; set("years", k); });
        });
    }

    private void chooseLanguage() {
        counts((f, c, n) -> {
            if (!f.inGenre(c) || !f.inYears(c)) return;
            count(n, "");
            if (c.french >= French.LIKELY) count(n, "fr");
            if (c.made) count(n, "made");
            count(n, c.french == French.YES ? "sure" : c.french == French.SUBTITLED ? "sub" : c.french == French.OTHER ? "other" : c.french == French.UNKNOWN ? NONE : "likely");
        }, n -> {
            List<Ui.Row> rows = new ArrayList<>();
            rows.add(new Ui.Row("", "Toutes les langues", all(n)));
            for (String[] p : LANGUAGES) row(rows, n, p[0], p[1]);
            Ui.pick(this, "Langue", rows, language, k -> { language = k; set("language", k); });
        });
    }

    private void chooseSort() {
        Ui.Menu m = new Ui.Menu(this, "Trier");
        for (String[] p : SORTS) m.add((p[0].equals(sort) ? "✓  " : "") + p[1], () -> { sort = p[0]; set("sort", p[0]); });
        m.show();
    }

    private void sorting() {
        int films = 0, year = 0, kind = 0, spoken = 0;
        List<Channel> l = new ArrayList<>(lib.shows);
        l.addAll(lib.films);
        for (Channel c : l) {
            films++;
            if (c.year > 0) year++;
            if (c.genres != 0) kind++;
            if (c.french != French.UNKNOWN) spoken++;
        }
        String now = Sorter.status();
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Classement des films et séries").setMessage(String.format(Locale.FRENCH, "%,d films et séries\nAnnée connue : %,d\nGenre connu : %,d\nLangue connue ou devinée : %,d\n\n%s\n\nInformations : ton fournisseur et Wikidata. Le catalogue est lu sur cet appareil, ta liste n'est envoyée nulle part. Quand une affiche ou un résumé manque, la page du film affiché est demandée à Wikipédia.",
                films, year, kind, spoken, now.isEmpty() ? "Terminé." : now)).setNegativeButton("Fermer", null).setPositiveButton("Relancer", (d, w) -> { lib.classify(true); toast("Classement relancé"); });
        b.show();
    }

    private interface Label { String of(String key); }

    private void choose(String title, String everything, String nothing, Map<String, Integer> n, int all, String current, Label label, Label sort, Ui.Pick<String> done) {
        List<String> keys = new ArrayList<>(n.keySet());
        boolean none = keys.remove(NONE);
        Collator order = Collator.getInstance(Locale.FRENCH);
        Collections.sort(keys, (a, b) -> order.compare(sort.of(a), sort.of(b)));
        List<Ui.Row> rows = new ArrayList<>();
        rows.add(new Ui.Row("", everything, String.valueOf(all)));
        for (String k : keys) rows.add(new Ui.Row(k, label.of(k), String.valueOf(n.get(k))));
        if (none) rows.add(new Ui.Row(NONE, nothing, String.valueOf(n.get(NONE))));
        Ui.pick(this, title, rows, current, done);
    }

    // ---- Items ----

    private static final class Holder { Channel item; ImageView logo, star; TextView letter, name, sub, badge; ProgressBar bar; }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return section == RECORDINGS ? recordings.size() : shown.size(); }
        @Override public Object getItem(int i) { return null; }
        @Override public long getItemId(int i) { return i; }

        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return posters() ? 1 : 0; }

        @Override public View getView(int i, View v, ViewGroup g) {
            Holder h;
            if (v == null) {
                h = new Holder();
                v = posters() ? poster(h) : tile(h);
                v.setTag(h);
            } else h = (Holder) v.getTag();
            String title, sub;
            boolean red = false;
            int mark = 0;
            if (section == RECORDINGS) {
                Recording r = recordings.get(i);
                title = r.title;
                Images.load(h.logo, h.letter, r);
                RecordService.Job j = RecordService.job(r.dir);
                String shrinking = CompressService.about(r.dir);
                if (shrinking != null) {
                    mark = R.drawable.ic_storage;
                    sub = shrinking + " · " + Text.size(r.bytes);
                } else if (j != null) {
                    red = true;
                    mark = R.drawable.ic_record;
                    sub = j.about();
                } else if (r.queued()) {
                    mark = R.drawable.ic_history;
                    int p = RecordService.position(r.dir.getName());
                    sub = (!r.error.isEmpty() ? r.error : RecordService.held() ? "File en pause" : p <= 1 ? "En attente, le prochain" : "En attente, n° " + p) + (r.bytes > 0 ? (r.percent >= 0 ? " · " + r.percent + " %" : "") + " · " + Text.size(r.bytes) : "");
                } else if (r.paused()) {
                    mark = R.drawable.ic_pause;
                    sub = (r.error.isEmpty() ? "En pause" : "Interrompu, à reprendre") + (r.percent >= 0 ? " · " + r.percent + " %" : "") + " · " + Text.size(r.bytes);
                } else {
                    sub = new SimpleDateFormat("d MMM yyyy HH:mm", Locale.FRENCH).format(new Date(r.started));
                    if (r.durationMs > 0) sub += " · " + Text.clock(r.durationMs);
                    sub += " · " + (r.state.equals(Recording.FAILED) ? r.error : Text.size(r.bytes)) + (r.compressed ? " · compressé" : "");
                    if (r.small > 0) sub = "Version compressée à vérifier : " + Text.size(r.small) + " au lieu de " + Text.size(r.bytes);
                }
            } else {
                Channel c = shown.get(i);
                Images.load(h.logo, h.letter, c, posters() ? Images.POSTER : Images.ROW);
                bind(h, c, section == RESUME);
                return v;
            }
            finish(h, title, sub, mark, red);
            return v;
        }
    };

    /** Everything but the picture. */
    private void bind(Holder h, Channel c, boolean resume) {
        h.item = c;
        if (h.badge != null) h.logo.setScaleType(c.type == Channel.LIVE && !c.url.startsWith("file:") ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        boolean red = false;
        int mark = 0;
        StringBuilder b = new StringBuilder();
        for (String k : c.countries) b.append(b.length() > 0 ? ", " : "").append(Countries.flag(k)).append(' ').append(Countries.label(k));
        if (c.episodes != null) b.append(b.length() > 0 ? " · " : "").append(c.episodes.size()).append(c.episodes.size() > 1 ? " épisodes" : " épisode");
        if (c.copies != null) b.append(b.length() > 0 ? " · " : "").append(c.copies.size()).append(" versions");
        for (String k : c.groups) b.append(b.length() > 0 ? " · " : "").append(k);
        String sub = b.toString();
        if (c.type != Channel.LIVE && c.show == null) {
            String about = (c.year > 0 ? String.valueOf(c.year) : "") + (c.year > 0 && c.genres != 0 ? " · " : "") + Genres.text(c.genres, 2);
            if (!about.isEmpty()) sub = about + (sub.isEmpty() ? "" : " · " + sub);
        }
        Recording had = Recorded.of(c);
        int episodes = c.episodes == null ? 0 : Recorded.episodes(c);
        String mine = had != null ? (Recorded.whole(had) ? "✓ " : "") + Recorded.label(c, had) : episodes > 0 ? "✓ " + episodes + (episodes > 1 ? " enregistrés" : " enregistré") : "";
        if (h.badge != null) {
            h.badge.setText(had != null && !Recorded.whole(had) && had.percent >= 0 ? had.percent + " %" : mine);
            h.badge.setVisibility(mine.isEmpty() ? View.GONE : View.VISIBLE);
        } else if (!mine.isEmpty()) sub = mine + (sub.isEmpty() ? "" : " · " + sub);
        History.Entry e = c.type == Channel.LIVE && !resume ? null : lib.history.of(c);
        if (resume && e != null) {
            sub = e.duration == 0 ? "Épisode suivant" : "Reste " + Text.clock(e.duration - e.position);
        }
        if (h.bar != null) {
            h.bar.setVisibility(e != null && e.duration > 0 ? View.VISIBLE : View.GONE);
            if (e != null) h.bar.setProgress(e.percent());
        }
        if (RecordService.of(c) != null) { mark = R.drawable.ic_record; red = true; }
        else if (RecordService.waits(c)) mark = R.drawable.ic_history;
        else if (lib.isFavorite(c)) mark = R.drawable.ic_star;
        finish(h, h.badge == null ? c.name : bare(c), sub, mark, red);
    }

    private static final java.util.regex.Pattern PLACE = java.util.regex.Pattern.compile("^\\s*[|\\[(]?\\s*[A-Z]{2,3}\\s*(?:[|\\])]|\\s[-:]\\s)\\s*[-:|]?\\s*(?=\\S)");

    /** Without the country in front, already written below: a poster is narrow. */
    private static String bare(Channel c) { return c.type == Channel.LIVE || c.countries.length == 0 ? c.name : PLACE.matcher(c.name).replaceFirst(""); }

    private void finish(Holder h, String title, String sub, int mark, boolean red) {
        h.name.setText(title);
        h.sub.setText(sub);
        h.sub.setTextColor(red && section == RECORDINGS ? Ui.REC : Ui.MUTED);
        h.letter.setText(title.trim().isEmpty() ? "?" : title.trim().substring(0, title.trim().offsetByCodePoints(0, 1)).toUpperCase(Locale.FRENCH));
        h.star.setVisibility(mark == 0 ? View.GONE : View.VISIBLE);
        if (mark != 0) h.star.setImageDrawable(Ui.icon(this, mark, red ? Ui.REC : Ui.ACCENT, 20));
    }

    // ---- Home ----

    private static final class Shelf {
        final String title;
        final List<Channel> items;
        final boolean resume;
        final Runnable all;
        LinearLayout line;
        HorizontalScrollView scroll;
        /** Null until the shelf comes near the screen. */
        List<Holder> tiles;
        int pictures;

        Shelf(String title, List<Channel> items, boolean resume, Runnable all) { this.title = title; this.items = items; this.resume = resume; this.all = all; }
    }

    private ScrollView home;
    private LinearLayout homeBox;
    private int tileWidth, tileHeight, stride;
    private List<Shelf> rows = new ArrayList<>();
    /** What homeBox was made from. */
    private List<Shelf> drawn = new ArrayList<>();

    private static int today() { return (int) ((System.currentTimeMillis() + java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())) / (24L * 3600 * 1000)); }

    private View home(boolean tv, boolean wide) {
        tileWidth = dp(tv ? 134 : wide ? 140 : 118);
        View sample = poster(new Holder());
        sample.measure(View.MeasureSpec.makeMeasureSpec(tileWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        tileHeight = sample.getMeasuredHeight();
        stride = tileHeight + dp(46);
        homeBox = Ui.box(this, true);
        homeBox.setPadding(0, 0, 0, dp(24));
        home = new ScrollView(this);
        home.addView(homeBox, new ViewGroup.LayoutParams(-1, -2));
        home.setOnScrollChangeListener((v, x, y, ox, oy) -> near());
        home.setVisibility(View.INVISIBLE);
        drawn = new ArrayList<>();
        return home;
    }

    private void shelves(Filter f, int number, String wanted) {
        Filter resumed = new Filter(RESUME, "", ""), chosen = new Filter(FAVORITES, "", "");
        List<String> seen = lib.history.seen();
        int year = Calendar.getInstance().get(Calendar.YEAR), day = today();
        App.FILTER.execute(() -> {
            if (number != filterNumber) return;
            List<Shelf> l = new ArrayList<>();
            List<Channel> begun = resumed.items(), liked = chosen.items();
            if (!begun.isEmpty()) l.add(new Shelf("Reprendre", first(begun), true, begun.size() > 20 ? () -> open(RESUME) : null));
            if (!liked.isEmpty()) l.add(new Shelf("Favoris", first(liked), false, liked.size() > 20 ? () -> open(FAVORITES) : null));
            if (f.filed) for (Shelves.Shelf x : Shelves.make(f.films, f.shows, watched(f, begun, seen), year, day)) l.add(new Shelf(x.title, x.items, false, x.type < 0 ? null : () -> all(x)));
            App.UI.post(() -> {
                if (number != filterNumber || section != HOME) return;
                rows = l;
                shown = new ArrayList<>();
                shownFor = wanted;
                adapter.notifyDataSetChanged();
                showShelves(l);
                describe();
            });
        });
    }

    private static List<Channel> first(List<Channel> l) { return l.size() > 20 ? new ArrayList<>(l.subList(0, 20)) : l; }

    /** Films and series of this list that were watched, the last one first. */
    private static List<Channel> watched(Filter f, List<Channel> begun, List<String> seen) {
        Set<String> keys = new java.util.LinkedHashSet<>(seen);
        for (Channel c : begun) if (c.show != null) keys.add(c.show); else if (c.film != null) keys.add(c.film);
        Map<String, Channel> known = new HashMap<>();
        for (Channel c : f.films) if (keys.contains(c.film)) known.put(c.film, c);
        for (Channel c : f.shows) if (keys.contains(c.url)) known.put(c.url, c);
        List<Channel> l = new ArrayList<>();
        for (String k : keys) if (known.containsKey(k)) l.add(known.get(k));
        return l;
    }

    /** Opens the section with the filters of this shelf. */
    private void all(Shelves.Shelf x) {
        genre = x.genre < 0 ? "" : String.valueOf(x.genre);
        years = x.years;
        language = x.made ? "made" : x.french ? "fr" : "";
        sort = x.fame ? "fame" : "";
        lib.prefs().edit().putString("genre", genre).putString("years", years).putString("language", language).putString("sort", sort).apply();
        setCountry("");
        open(x.type == Channel.SERIES ? SERIES : MOVIES);
        tabs[section].requestFocus();
    }

    private static boolean same(List<Shelf> a, List<Shelf> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).title.equals(b.get(i).title) || !a.get(i).items.equals(b.get(i).items)) return false;
        return true;
    }

    /** Only what changed is made again: the place on screen and the focus stay. */
    private void showShelves(List<Shelf> l) {
        if (same(l, drawn)) {
            for (Shelf s : drawn) if (s.tiles != null) for (int i = 0; i < s.tiles.size(); i++) bind(s.tiles.get(i), s.items.get(i), s.resume);
            near();
            return;
        }
        View focus = home.hasFocus() ? home.findFocus() : null;
        String url = focus != null && focus.getTag() instanceof Holder ? ((Holder) focus.getTag()).item.url : null;
        homeBox.removeAllViews();
        drawn = l;
        for (Shelf s : l) {
            s.tiles = null;
            s.pictures = 0;
            TextView t = Ui.line(this, s.title, 18, Ui.TEXT, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(4), 0, 0, 0);
            homeBox.addView(t, Ui.lp(-1, dp(36), 0));
            s.line = Ui.box(this, false);
            s.scroll = new HorizontalScrollView(this);
            s.scroll.setHorizontalScrollBarEnabled(false);
            s.scroll.addView(s.line, new ViewGroup.LayoutParams(-2, -1));
            s.scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> pictures(s));
            homeBox.addView(s.scroll, Ui.margin(Ui.lp(-1, tileHeight, 0), 0, 0, 0, dp(10)));
        }
        near();
        if (focus == null) return;
        // The poster that was chosen may have moved to another place.
        View again = null;
        for (Shelf s : l) if (again == null && s.tiles != null) for (int i = 0; i < s.tiles.size(); i++) if (s.items.get(i).url.equals(url)) { again = s.line.getChildAt(i); break; }
        if (again == null && !l.isEmpty() && l.get(0).tiles != null) again = l.get(0).line.getChildAt(0);
        if (again != null) again.requestFocus(); else tabs[section].requestFocus();
    }

    /** Makes the shelves that come near the screen, and gives back the pictures of those that are far. */
    private void near() {
        int h = home.getHeight() > 0 ? home.getHeight() : getResources().getDisplayMetrics().heightPixels, y = home.getScrollY();
        for (int n = 0; n < drawn.size(); n++) {
            Shelf s = drawn.get(n);
            int top = n * stride;
            if (top < y + h * 2 && top + stride > y - h) {
                if (s.tiles == null) fill(s, n);
                pictures(s);
            } else if (s.pictures > 0 && (top > y + h * 4 || top + stride < y - h * 3)) {
                for (Holder t : s.tiles) Images.drop(t.logo, t.letter);
                s.pictures = 0;
            }
        }
    }

    private void fill(Shelf s, int n) {
        s.tiles = new ArrayList<>();
        // On a TV the title of the shelf has to come along with its posters.
        View.OnFocusChangeListener follow = (v, on) -> { if (on) home.smoothScrollTo(0, n * stride); };
        for (Channel c : s.items) {
            Holder t = new Holder();
            View v = poster(t);
            v.setTag(t);
            v.setClickable(true);
            v.setFocusable(true);
            v.setOnClickListener(x -> activate(c, s.items, s.resume));
            v.setOnLongClickListener(x -> { menu(c, s.items, s.resume); return true; });
            v.setOnFocusChangeListener(follow);
            bind(t, c, s.resume);
            s.tiles.add(t);
            s.line.addView(v, Ui.margin(Ui.lp(tileWidth, -1, 0), 0, 0, dp(8), 0));
        }
        if (s.all != null) {
            TextView all = Ui.button(this, "Tout voir", R.drawable.ic_next, x -> s.all.run());
            all.setOnFocusChangeListener(follow);
            s.line.addView(all, Ui.lp(-2, -1, 0));
        }
        // Otherwise a remote control would jump from the end of a shelf into the hidden part of another one.
        View last = s.line.getChildAt(s.line.getChildCount() - 1);
        last.setId(View.generateViewId());
        last.setNextFocusRightId(last.getId());
        s.line.getChildAt(0).setNextFocusLeftId(tabs[HOME].getId());
    }

    /** Only for the posters that can be seen, and the next few. */
    private void pictures(Shelf s) {
        if (s.tiles == null) return;
        int w = s.scroll.getWidth() > 0 ? s.scroll.getWidth() : getResources().getDisplayMetrics().widthPixels;
        for (int to = Math.min(s.tiles.size(), (s.scroll.getScrollX() + w) / (tileWidth + dp(8)) + 3); s.pictures < to; s.pictures++) {
            Holder t = s.tiles.get(s.pictures);
            Images.load(t.logo, t.letter, s.items.get(s.pictures), Images.POSTER);
        }
    }

    private View poster(Holder h) {
        LinearLayout l = Ui.box(this, true);
        l.setPadding(dp(6), dp(6), dp(6), dp(8));
        l.setBackground(Ui.states(this, Ui.CARD, 12));
        FrameLayout f = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int height) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 3 / 2, MeasureSpec.EXACTLY));
            }
        };
        f.setBackground(Ui.shape(Ui.LOGO, dp(8), 0, 0));
        f.setClipToOutline(true);
        h.letter = Ui.text(this, "", 32, Ui.MUTED, true);
        h.letter.setGravity(Gravity.CENTER);
        f.addView(h.letter, new FrameLayout.LayoutParams(-1, -1));
        h.logo = new ImageView(this);
        h.logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(h.logo, new FrameLayout.LayoutParams(-1, -1));
        h.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        h.bar.setMax(100);
        h.bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        h.bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xCC000000));
        h.bar.setVisibility(View.GONE);
        f.addView(h.bar, new FrameLayout.LayoutParams(-1, dp(10), Gravity.BOTTOM));
        h.star = new ImageView(this);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.RIGHT);
        sp.setMargins(0, dp(5), dp(5), 0);
        f.addView(h.star, sp);
        h.badge = Ui.line(this, "", 11, Ui.DONE, true);
        h.badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        h.badge.setBackground(Ui.shape(0xE610151F, dp(6), 0, 0));
        h.badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        bp.setMargins(dp(5), dp(5), dp(30), 0);
        f.addView(h.badge, bp);
        l.addView(f, Ui.lp(-1, -2, 0));
        h.name = Ui.text(this, "", 14, Ui.TEXT, true);
        h.name.setLines(2);
        h.name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        h.sub = Ui.line(this, "", 12, Ui.MUTED, false);
        l.addView(h.name, Ui.margin(Ui.lp(-1, -2, 0), dp(2), dp(6), dp(2), 0));
        l.addView(h.sub, Ui.margin(Ui.lp(-1, -2, 0), dp(2), dp(1), dp(2), 0));
        return l;
    }

    private View tile(Holder h) {
        LinearLayout l = Ui.box(this, false);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(10), dp(10), dp(12), dp(10));
        l.setBackground(Ui.states(this, Ui.CARD, 14));
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Ui.shape(Ui.LOGO, dp(8), 0, 0));
        h.letter = Ui.text(this, "", 20, Ui.MUTED, true);
        h.letter.setGravity(Gravity.CENTER);
        f.addView(h.letter, new FrameLayout.LayoutParams(-1, -1));
        h.logo = new ImageView(this);
        h.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        h.logo.setPadding(dp(5), dp(5), dp(5), dp(5));
        f.addView(h.logo, new FrameLayout.LayoutParams(-1, -1));
        l.addView(f, Ui.lp(dp(68), dp(48), 0));
        LinearLayout t = Ui.box(this, true);
        h.name = Ui.line(this, "", 16, Ui.TEXT, true);
        h.sub = Ui.line(this, "", 13, Ui.MUTED, false);
        t.addView(h.name);
        t.addView(h.sub, Ui.margin(Ui.lp(-1, -2, 0), 0, dp(2), 0, 0));
        l.addView(t, Ui.margin(Ui.lp(0, -2, 1), dp(12), 0, dp(8), 0));
        h.star = new ImageView(this);
        l.addView(h.star, Ui.lp(dp(20), dp(20), 0));
        return l;
    }

    private void activate(int i) {
        if (section == RECORDINGS) {
            if (i < recordings.size()) { if (recordings.get(i).paused()) menu(i); else play(recordings.get(i)); }
        } else if (i < shown.size()) activate(shown.get(i), shown, section == RESUME);
    }

    private void activate(Channel c, List<Channel> list, boolean resume) {
        if (resume) resume(c, false); else if (c.type == Channel.LIVE) playNow(c, list); else page(c);
    }

    /** Series keep their list of episodes, so that the next one can follow. */
    private void resume(Channel c, boolean restart) {
        List<Channel> q = Collections.singletonList(c);
        if (c.show != null) for (Channel s : lib.shows) if (s.url.equals(c.show) && s.episodes.contains(c)) { q = Shows.like(s.episodes, c); break; }
        Players.open(this, q, q.indexOf(c), restart);
    }

    /** Live channels of the same list follow, to zap. */
    private void playNow(Channel c, List<Channel> list) {
        List<Channel> l = new ArrayList<>();
        if (c.type == Channel.LIVE) { for (Channel o : list) if (o.type == Channel.LIVE) l.add(o); } else l.add(c.copies == null ? c : Films.best(c, kept(c)));
        Players.open(this, l, Math.max(0, l.indexOf(c)), false);
    }

    /** The version chosen before on the page of this film or series, or null. */
    private String kept(Channel c) { return lib.prefs().getString("version:" + c.url, null); }

    private void page(Channel c) {
        // A single episode kept as favourite opens the page of its series.
        if (c.type == Channel.SERIES && c.episodes == null) {
            for (Channel s : lib.shows) if (s.episodes.contains(c)) { c = s; break; }
        }
        // A film left before the end is one of its copies: the page shows them all, this one chosen.
        DetailActivity.item = lib.entry(c);
        DetailActivity.chosen = c;
        startActivity(new Intent(this, DetailActivity.class));
    }

    private void play(Recording r) { play(this, r); }

    static void play(Activity a, Recording r) {
        Channel c = channel(r);
        if (c != null) Players.open(a, Collections.singletonList(c), 0, false);
    }

    /** Null, with a message, when there is nothing to play yet. */
    private static Channel channel(Recording r) {
        Uri u = r.playUri();
        if (u == null) { Toast.makeText(App.me, RecordService.isActive(r.dir) ? "L'enregistrement démarre, réessaie dans quelques secondes." : "Rien n'a été enregistré. " + r.error, Toast.LENGTH_LONG).show(); return null; }
        Channel c = new Channel();
        c.name = r.title;
        c.url = u.toString();
        c.logo = r.logo;
        return c;
    }

    private void menu(int i) {
        if (section == RECORDINGS) {
            if (i >= recordings.size()) return;
            Recording r = recordings.get(i);
            RecordService.Job j = RecordService.job(r.dir);
            if (CompressService.busy(r.dir)) { // nothing may move or delete the file meanwhile
                new Ui.Menu(this, r.title).add("Lire", () -> play(r)).add("Annuler la compression", () -> CompressService.cancel(r.dir)).show();
                return;
            }
            boolean paused = j == null && r.paused();
            Ui.Menu m = new Ui.Menu(this, r.title);
            boolean queued = paused && r.queued();
            if (queued) queued(m, r.dir.getName());
            else if (paused) m.add("Reprendre le téléchargement", () -> RecordService.resume(r.dir.getName()));
            if (!paused || r.bytes > 0) m.add(paused ? "Lire le début déjà téléchargé" : "Lire", () -> play(r));
            if (!paused || r.bytes > 0) m.add("Lire avec un lecteur externe", () -> {
                Channel c = channel(r);
                if (c != null) Players.elsewhere(this, c);
            });
            if (j != null) stopping(m, j);
            else {
                if (queued) { /* taking it out of the queue is above */ }
                else if (paused) m.add("Garder tel quel, sans la suite", () -> App.IO.execute(() -> {
                    if (RecordService.isActive(r.dir)) return;
                    r.state = Recording.DONE;
                    r.error = "";
                    try { r.save(); } catch (IOException e) { return; }
                    RecordService.forget(r.dir.getName());
                    Recorded.refresh();
                    App.UI.post(this::loadRecordings);
                }));
                else m.add("Envoyer sur ma TV", () -> TvLink.send(this, Collections.singletonList(r))).add("Partager", () -> share(r)).add("Envoyer par Wi-Fi vers un téléphone ou un PC", this::wifi).add("Copier dans la galerie vidéo", () -> export(r))
                    .add("Déplacer vers un autre stockage", () -> move(r));
                if (!paused && r.small > 0) compressed(m, r);
                else if (!paused && !r.compressed && r.bytes > 0) m.add("Compresser (expérimental)", () -> compress(r));
                m.add("Supprimer", () -> Ui.confirm(this, "Supprimer ?", "« " + r.title + " » sera effacé définitivement.", "Supprimer", () -> App.IO.execute(() -> {
                    if (RecordService.isActive(r.dir)) { say("Téléchargement en cours : mets-le d'abord en pause."); return; }
                    if (!r.delete()) say("Suppression impossible : la clé est peut-être en lecture seule ou abîmée.");
                    App.UI.post(this::loadRecordings);
                })));
            }
            m.show();
            return;
        }
        if (i >= shown.size()) return;
        menu(shown.get(i), shown, section == RESUME);
    }

    private void menu(Channel c, List<Channel> list, boolean resume) {
        if (resume) {
            Ui.Menu m = new Ui.Menu(this, c.name).add("Reprendre", () -> resume(c, false)).add("Lire depuis le début", () -> resume(c, true)).add("Lire avec un lecteur externe", () -> Players.elsewhere(this, c));
            if (!c.url.startsWith("file:")) m.add("Ouvrir la fiche", () -> page(c));
            m.add("Retirer de cette liste", () -> {
                lib.history.remove(c);
                App.IO.execute(lib.history::save);
                refresh();
            }).show();
            return;
        }
        Ui.Menu m = new Ui.Menu(this, c.name);
        if (c.type != Channel.LIVE) m.add("Ouvrir la fiche", () -> page(c));
        if (c.copies != null) m.add("Lire", () -> playNow(c, list));
        if (c.episodes != null || c.copies != null) {
            own(this, m, c);
            m.add(lib.isFavorite(c) ? "Retirer des favoris" : "Ajouter aux favoris", () -> { lib.toggleFavorite(c); refresh(); });
            m.show();
            return;
        }
        RecordService.Job j = RecordService.byUrl(c.url);
        m.add("Lire", () -> playNow(c, list));
        own(this, m, c);
        m.add("Lire avec un lecteur externe", () -> Players.elsewhere(this, c));
        if (j != null) stopping(m, j);
        else m.add(recordLabel(c), () -> record(this, c));
        m.add(lib.isFavorite(c) ? "Retirer des favoris" : "Ajouter aux favoris", () -> { lib.toggleFavorite(c); refresh(); });
        m.show();
    }

    static String recordLabel(Channel c) { return RecordService.queued(c.url) != null ? "Dans la file d'attente" : RecordService.isPaused(c.url) ? "Reprendre le téléchargement" : had(c) ? "Enregistrer à nouveau" : "Enregistrer"; }

    private static boolean had(Channel c) {
        Recording r = Recorded.of(c);
        return r != null && Recorded.whole(r);
    }

    /** For a film or an episode that is already here, whole or not. */
    static void own(Activity a, Ui.Menu m, Channel c) {
        Recording r = Recorded.of(c);
        if (r != null) m.add("Lire l'enregistrement", () -> play(a, r));
    }

    private static void queued(Ui.Menu m, String id) {
        if (RecordService.held()) m.add("Reprendre la file d'attente", RecordService::resumeQueue);
        if (RecordService.position(id) > 1) m.add("Passer en premier", () -> RecordService.downloadNext(id));
        m.add("Retirer de la file d'attente", () -> RecordService.unqueue(id));
    }

    /** Adds the ways to stop. A live stream has no pause: what is broadcast meanwhile would be lost. */
    static Ui.Menu stopping(Ui.Menu m, RecordService.Job j) {
        if (!j.canPause()) return m.add("Arrêter l'enregistrement", () -> RecordService.stop(j));
        boolean more = RecordService.waiting() > 0 || RecordService.films() > 1;
        m.add(more ? "Mettre celui-ci en pause" : "Mettre en pause", () -> RecordService.pause(j));
        if (more) m.add("Mettre tous les téléchargements en pause", RecordService::pauseAll);
        return m.add("Arrêter et garder le début", () -> RecordService.stop(j));
    }

    /** For the buttons that switch a recording on and off. */
    static void stopOrPause(Activity a, RecordService.Job j) {
        if (j.canPause()) stopping(new Ui.Menu(a, j.info.title), j).show(); else RecordService.stop(j);
    }

    /** Also used by the player. */
    static void record(Activity a, Channel c) {
        String waiting = RecordService.queued(c.url);
        if (waiting != null) {
            Ui.Menu m = new Ui.Menu(a, "Dans la file d'attente");
            queued(m, waiting);
            m.show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
                && !App.me.library.prefs().getBoolean("askedNotifications", false)) {
            App.me.library.prefs().edit().putBoolean("askedNotifications", true).apply();
            a.requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, ASK_NOTIFICATIONS);
        }
        if (c.type != Channel.LIVE) { download(Collections.singletonList(c)); return; }
        Ui.chooseLength(a, c.name, min -> begin(a, c, min));
    }

    /** Films and episodes: each waits for its turn. */
    static void download(List<Channel> l) { App.IO.execute(() -> RecordService.download(l, Recording.target(App.me))); }

    /** A drive may need seconds to wake up: the main thread must not wait for it. */
    private static void begin(Activity a, Channel c, int minutes) {
        App.IO.execute(() -> {
            File base = Recording.target(App.me);
            App.UI.post(() -> Toast.makeText(App.me, RecordService.start(App.me, c, minutes, base), Toast.LENGTH_LONG).show());
        });
    }

    @Override public void onBackPressed() {
        if (section == HOME && !query.isEmpty()) search.setText(""); else super.onBackPressed();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        View f = getCurrentFocus();
        if (code == KeyEvent.KEYCODE_MENU && f != null && f.getTag() instanceof Holder && home.hasFocus()) { f.performLongClick(); return true; }
        int i = grid.getSelectedItemPosition();
        if (grid.hasFocus() && i >= 0) {
            if (code == KeyEvent.KEYCODE_MENU) { menu(i); return true; }
            if (code == KeyEvent.KEYCODE_MEDIA_RECORD && section != RECORDINGS && section != RESUME && i < shown.size() && shown.get(i).episodes == null && shown.get(i).copies == null) { record(this, shown.get(i)); return true; }
        }
        return super.onKeyDown(code, e);
    }

    // ---- Export ----

    private void export(Recording r) {
        if (r.playUri() == null) { toast("Rien à copier."); return; }
        if (Build.VERSION.SDK_INT < 29 && !filesAllowed()) {
            toExport = r;
            requestPermissions(FILES, ASK_STORAGE);
            return;
        }
        Ui.busy(this, "Copie dans la galerie", p -> {
            Remux.mp4(r, p);
            return "Copié dans " + Exporter.copy(getApplicationContext(), r);
        }, s -> { toast(s); refresh(); });
    }

    // ---- Compression ----

    private void compress(Recording r) {
        toast("Analyse de la vidéo…");
        App.SLOW.execute(() -> {
            Compressor.Source s = null;
            String why = null;
            try {
                File index = new File(r.dir, "index.m3u8");
                List<File> parts = r.parts("video");
                if (parts.isEmpty()) throw new IOException("Enregistrement introuvable");
                s = Compressor.look(index.exists() ? index : parts.get(0), r.bytes);
            } catch (IOException | RuntimeException e) { why = Library.explain(e); }
            Compressor.Source found = s;
            String problem = why;
            App.UI.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (problem != null) { toast(problem); return; }
                if (found.options.isEmpty()) {
                    toast((found.hevc ? "Déjà dans un format compressé (H.265)" : "Déjà compact") + " : le gain serait trop faible.");
                    return;
                }
                Ui.Menu m = new Ui.Menu(this, "Compresser : " + Text.size(r.bytes) + " maintenant");
                for (Shrink.Option o : found.options) m.add(o.label + " : environ " + Text.size(o.bytes), () -> Ui.confirm(this, "Compresser ?",
                        "Peut durer aussi longtemps que le film. Laisse l'appareil branché ; tu peux quitter l'application.\n\nL'original reste. À la fin, tu regardes le résultat, puis tu choisis lequel garder."
                                + (found.hevc ? "\n\nCette vidéo est déjà en H.265 : la perte de qualité se verra davantage." : "") + "\n\nFonction expérimentale : essaie d'abord avec une vidéo courte.",
                        "Compresser", () -> CompressService.start(this, r, o)));
                m.show();
            });
        });
    }

    private void compressed(Ui.Menu m, Recording r) {
        m.add("Regarder la version compressée", () -> {
            Channel c = new Channel();
            c.name = r.title + " (compressé)";
            c.url = Uri.fromFile(new File(r.dir, Recording.SMALL)).toString();
            c.logo = r.logo;
            Players.open(this, Collections.singletonList(c), 0, true);
        });
        m.add("Garder la version compressée", () -> Ui.confirm(this, "Remplacer l'original ?", "L'original (" + Text.size(r.bytes) + ") sera effacé définitivement. Il restera la version compressée (" + Text.size(r.small) + "). As-tu vérifié l'image et le son ?", "Remplacer", () -> App.IO.execute(() -> {
            Uri u = r.playUri();
            if (u != null && u.toString().equals(PlayerActivity.playing)) { say("Vidéo en cours de lecture : arrête-la d'abord."); return; }
            try { r.adopt(); } catch (IOException e) { say(Library.explain(e)); }
            App.UI.post(RecordService::changed);
        })));
        m.add("Garder l'original", () -> App.IO.execute(() -> {
            new File(r.dir, Recording.SMALL).delete();
            App.UI.post(RecordService::changed);
        }));
    }

    private void share(Recording r) {
        if (r.playUri() == null) { toast("Rien à partager."); return; }
        Ui.busy(this, "Préparation du partage", p -> ShareProvider.uri(r, Remux.mp4(r, p)).toString(), s -> {
            refresh();
            Uri u = Uri.parse(s);
            Intent i = new Intent(Intent.ACTION_SEND).setType(Exporter.mime(s)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri(r.title, u)); // gives the read permission to the app that is chosen
            if (getPackageManager().queryIntentActivities(i, 0).isEmpty() && Ui.isTv(this)) {
                toast("Aucune application de partage sur cette TV : passe par le Wi-Fi.");
                wifi();
                return;
            }
            try { startActivity(Intent.createChooser(i, "Partager « " + r.title + " »").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } catch (ActivityNotFoundException e) { wifi(); }
        });
    }

    /** Several recordings at once. */
    private void chooseForTv() {
        List<Recording> l = new ArrayList<>();
        for (Recording r : recordings) if (!RecordService.isActive(r.dir) && !r.paused() && r.playUri() != null) l.add(r);
        if (l.isEmpty()) { toast("Aucun enregistrement terminé à envoyer."); return; }
        String[] names = new String[l.size()];
        boolean[] on = new boolean[l.size()];
        for (int i = 0; i < names.length; i++) names[i] = l.get(i).title + " (" + Text.size(l.get(i).bytes) + ")";
        new AlertDialog.Builder(this).setTitle("Envoyer sur ma TV").setMultiChoiceItems(names, on, (d, i, yes) -> on[i] = yes).setNegativeButton("Annuler", null).setPositiveButton("Envoyer", (d, w) -> {
            List<Recording> chosen = new ArrayList<>();
            for (int i = 0; i < on.length; i++) if (on[i]) chosen.add(l.get(i));
            if (chosen.isEmpty()) toast("Coche au moins un enregistrement."); else TvLink.send(this, chosen);
        }).show();
    }

    private void wifi() { startActivity(new Intent(this, WifiShareActivity.class)); }

    private void move(Recording r) {
        places("Déplacer vers", place -> {
            if (r.dir.getParentFile().equals(place.dir)) { toast("Déjà à cet endroit."); return; }
            if (RecordService.isActive(r.dir)) { toast("Enregistrement encore en cours."); return; }
            Ui.busy(this, "Déplacement", p -> { r.move(place.dir, p); return "Déplacé vers « " + place.label + " »"; }, s -> { toast(s); refresh(); });
        });
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] ok) {
        if (code == ASK_FOLDERS) {
            if (filesAllowed()) chooseFolder(); else toast("Choix d'un dossier impossible sans cette autorisation.");
            return;
        }
        if (code != ASK_STORAGE || toExport == null) return;
        Recording r = toExport;
        toExport = null;
        if (filesAllowed()) export(r); else toast("Copie impossible sans cette autorisation.");
    }

    private void toast(String s) { Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show(); }

    // ---- Playlists and settings ----

    private void playlists() {
        if (lib.active() == null) { addPlaylist(); return; }
        Ui.Menu m = new Ui.Menu(this, "Mes listes");
        for (Library.Playlist p : lib.playlists()) m.add((p == lib.active() ? "✓  " : "") + p.name, () -> playlist(p));
        m.add("+  Ajouter une liste", this::addPlaylist);
        m.add("Actualiser les vignettes", () -> {
            toast("Recherche des vignettes…");
            App.IO.execute(() -> {
                Images.clear();
                App.UI.post(() -> { refresh(); lib.findLogos(true); });
            });
        });
        m.add("Cache des images", this::imageCache);
        m.add("Classement des films et séries", this::sorting);
        m.add("Affiches manquantes sur Wikipédia : " + (Images.wikipedia() ? "oui" : "non"), () -> {
            boolean now = !Images.wikipedia();
            lib.prefs().edit().putBoolean("wikiPosters", now).apply();
            toast(now ? "Les affiches manquantes seront cherchées sur Wikipédia" : "Wikipédia ne sera plus consultée pour les affiches");
            refresh();
        });
        m.add("Résumés plus complets (clé TMDB, facultatif)", () -> DetailActivity.askKey(this, () -> { }));
        m.add("Stockage des enregistrements", this::storage);
        m.add("Contrôler la place utilisée", this::check);
        m.add("Réception depuis un téléphone", () -> TvLink.settings(this));
        m.add("Débit et qualité", () -> Quality.choose(this));
        m.add("Lecteur vidéo", () -> Players.choose(this));
        m.add("Diagnostic", this::diagnosis);
        m.add("Rechercher une mise à jour (version " + Updater.installed(this).versionName + ")", () -> Updater.check(this, true));
        m.show();
    }

    private void imageCache() {
        App.IO.execute(() -> {
            long used = Images.used();
            App.UI.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                Ui.Menu m = new Ui.Menu(this, "Cache des images : " + Text.size(used));
                for (long mb : new long[] {100, 300, 1000}) m.add((mb == Images.limit() ? "✓  " : "") + "Limite " + Text.size(mb * 1_000_000), () -> App.IO.execute(() -> {
                    Images.setLimit(mb);
                    say("Limite enregistrée. Cache : " + Text.size(Images.used()));
                }));
                m.add("Vider maintenant", () -> App.IO.execute(() -> {
                    Images.clear();
                    say("Cache vidé");
                    App.UI.post(this::refresh);
                }));
                m.show();
            });
        });
    }

    private void say(String s) { App.UI.post(() -> toast(s)); }

    private void playlist(Library.Playlist p) {
        Ui.Menu m = new Ui.Menu(this, p.name);
        if (p != lib.active()) m.add("Utiliser cette liste", () -> { group = ""; lib.select(p); });
        else if (!p.url.isEmpty()) m.add("Mettre à jour maintenant", () -> lib.load(true));
        if (!p.url.isEmpty()) m.add("Modifier le lien ou l'identifiant", () -> editLink(p));
        m.add("Retirer", () -> Ui.confirm(this, "Retirer cette liste ?", "« " + p.name + " » sera retirée de l'application. Tes enregistrements restent.", "Retirer", () -> { group = ""; lib.remove(p); }));
        m.show();
    }

    private void addPlaylist() {
        new Ui.Menu(this, "Ajouter une liste")
                .add("Lien M3U ou serveur (avec ou sans identifiant)", () -> editLink(null))
                .add("Ouvrir un fichier M3U", this::addFile)
                .add("Free-TV : chaînes gratuites, par pays", () -> added("Free-TV", "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8", "", ""))
                .add("iptv-org : catalogue public mondial, par catégorie", () -> added("iptv-org", "https://iptv-org.github.io/iptv/index.m3u", "", ""))
                .show();
    }

    private void added(String name, String url, String user, String password) {
        group = "";
        for (Library.Playlist p : lib.playlists()) if (p.url.equals(url) && p.user.equals(user)) {
            if (p.password.equals(password)) lib.select(p); else lib.edit(p, p.name, url, user, password);
            return;
        }
        lib.add(name, url, user, password, null);
    }

    /** old null: adds a list. */
    private void editLink(Library.Playlist old) {
        LinearLayout l = Ui.box(this, true);
        l.setPadding(dp(20), dp(12), dp(20), dp(8));
        EditText url = Ui.field(this, "Lien M3U ou adresse du serveur"), user = Ui.field(this, "Identifiant (si demandé)"),
                password = Ui.field(this, "Mot de passe (si demandé)"), name = Ui.field(this, "Nom de la liste (facultatif)");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        int hidden = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, clear = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        password.setInputType(hidden);
        CheckBox show = new CheckBox(this);
        show.setText("Afficher le mot de passe");
        show.setTextColor(Ui.MUTED);
        show.setOnCheckedChangeListener((b, on) -> {
            password.setInputType(on ? clear : hidden);
            password.setSelection(password.length());
        });
        for (EditText e : new EditText[] {user, password, url}) e.setTypeface(android.graphics.Typeface.DEFAULT);
        if (old != null) {
            url.setText(old.url);
            user.setText(old.user);
            password.setText(old.password);
            name.setText(old.name);
        }
        for (View v : new View[] {url, user, password, show, name}) l.addView(v, Ui.margin(Ui.lp(-1, -2, 0), 0, 0, 0, dp(10)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(l);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(old == null ? "Ajouter une liste" : "Modifier la liste").setView(scroll)
                .setPositiveButton(old == null ? "Ajouter" : "Enregistrer", null).setNegativeButton("Annuler", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String u, n = name.getText().toString().trim(), id = user.getText().toString().trim(), pw = password.getText().toString().trim();
            try { u = Access.normalize(url.getText().toString()); } catch (IOException e) { url.setError("Adresse invalide"); url.requestFocus(); return; }
            if (id.isEmpty() && !pw.isEmpty()) { user.setError("Identifiant manquant"); user.requestFocus(); return; }
            if (n.isEmpty()) n = Uri.parse(u).getHost();
            if (n == null) n = "Ma liste";
            d.dismiss();
            if (old == null) { added(n, u, id, pw); return; }
            group = "";
            lib.edit(old, n, u, id, pw);
        });
        (old != null && lib.loginProblem ? user : url).requestFocus();
    }

    private void addFile() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FILE);
        } catch (ActivityNotFoundException e) {
            toast("Cet appareil n'a pas de sélecteur de fichiers. Utilise un lien M3U.");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (Players.result(code, data)) refresh();
        if (code != PICK_FILE || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        String name = u.getLastPathSegment();
        if (name == null) name = "Fichier";
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf(':')) + 1);
        try {
            InputStream in = getContentResolver().openInputStream(u);
            if (in == null) throw new IOException("fichier vide");
            group = "";
            lib.add(name, "", "", "", in);
        } catch (IOException | RuntimeException e) { toast("Lecture du fichier impossible."); }
    }

    private void storage() {
        places("Où enregistrer ?", (m, l) -> {
            for (Places.Place p : l) if (p.chosen()) m.add(p.label + " : dossier habituel de Mon IPTV", () -> use(p, p.usual, false));
            m.add("Choisir un dossier…", this::chooseFolder);
            m.add("Contrôler la place utilisée", this::check);
        }, p -> use(p, p.dir, p.chosen()));
    }

    private void use(Places.Place p, File dir, boolean chosen) {
        Places.use(dir, chosen);
        toast("Prochains enregistrements : " + (chosen ? Places.name(p, dir) : p.label));
        refresh();
    }

    /** Before Android 10 writing does not work without reading. */
    private static final String[] FILES = {Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE};

    private boolean filesAllowed() {
        for (String p : FILES) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /** Set while Android's settings are open for the permission. */
    private boolean choosing;

    private void chooseFolder() {
        if (Places.canAsk()) { unlock(() -> choosing = true); return; }
        if (Build.VERSION.SDK_INT < 30 && !filesAllowed()) {
            requestPermissions(FILES, ASK_FOLDERS);
            return;
        }
        App.IO.execute(() -> {
            List<Places.Place> l = new ArrayList<>();
            for (Places.Place p : Places.all(getApplicationContext())) if (p.top != null) l.add(p);
            App.UI.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                Ui.Menu m = new Ui.Menu(this, "Dossier : sur quel stockage ?");
                for (Places.Place p : l) m.add(p.label + " (" + Text.size(p.top.getUsableSpace()) + " libres)", () -> FolderPicker.show(this, p, f -> choose(p, f)));
                m.show();
            });
        });
    }

    private void choose(Places.Place p, File f) {
        App.IO.execute(() -> {
            boolean ok = Places.writable(f);
            // What is on the same drive already may follow.
            List<Recording> there = new ArrayList<>();
            if (ok) for (Recording r : Recording.all(getApplicationContext())) if (p.folders().contains(r.dir.getParentFile()) && !r.dir.getParentFile().equals(f) && movable(r)) there.add(r);
            App.UI.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!ok) { toast("Android ne laisse pas écrire dans ce dossier." + (Build.VERSION.SDK_INT < 30 && p.removable ? " Sur cette version, seul le dossier habituel de Mon IPTV est permis sur une clé." : " Le support est peut-être protégé ou abîmé.")); return; }
                use(p, f, !f.equals(p.usual));
                if (there.isEmpty()) return;
                Ui.confirm(this, "Déplacer aussi les anciens ?", there.size() + (there.size() > 1 ? " enregistrements sont" : " enregistrement est") + " déjà sur ce stockage, dans un autre dossier. Tu peux aussi les laisser : ils restent dans « Enregistrements ».", "Déplacer", () -> Ui.busy(this, "Déplacement", w -> {
                    int n = 0;
                    for (Recording r : there) {
                        if (w.cancelled()) break;
                        w.say(++n + " sur " + there.size() + " : " + r.title);
                        if (movable(r)) r.move(f, w);
                    }
                    return "Déplacement terminé";
                }, s -> { toast(s); refresh(); }));
            });
        });
    }

    private static boolean movable(Recording r) {
        Uri u = r.playUri();
        return !RecordService.isActive(r.dir) && !r.paused() && !CompressService.busy(r.dir) && (u == null || !u.toString().equals(PlayerActivity.playing));
    }

    /** Lets the person choose a drive that can be used now, and explains what to do for the others. */
    private void places(String title, Ui.Pick<Places.Place> done) { places(title, null, done); }

    private void check() { StorageCheck.show(this, this::refresh, this::unlock); }

    private interface More { void add(Ui.Menu m, List<Places.Place> l); }

    private void places(String title, More more, Ui.Pick<Places.Place> done) {
        App.IO.execute(() -> {
            List<Places.Place> l = Places.all(getApplicationContext());
            File now = Recording.target(getApplicationContext());
            App.UI.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                Ui.Menu m = new Ui.Menu(this, title);
                for (Places.Place p : l) m.add((p.dir.equals(now) ? "✓  " : "") + (p.chosen() ? Places.name(p, p.dir) : p.label) + (p.locked ? " (autorisation nécessaire)" : " (" + Text.size(p.dir.getUsableSpace()) + " libres)"), () -> { if (p.locked) unlock(); else done.on(p); });
                if (l.size() == 1) m.add("Aucun support amovible trouvé : que faire ?", () -> new AlertDialog.Builder(this).setTitle("Clé USB, disque ou carte SD")
                        .setMessage("Branche le support, attends quelques secondes, puis rouvre ce menu.\n\nFormate-le en exFAT si tes enregistrements dépassent 4 Go. S'il n'apparaît pas, vérifie dans les réglages de stockage de l'appareil qu'il est reconnu comme stockage amovible.")
                        .setPositiveButton("Fermer", null).show());
                if (more != null) more.add(m, l);
                m.show();
            });
        });
    }

    private void unlock() { unlock(() -> { }); }

    /** opened: called when the settings of Android are about to open. */
    private void unlock(Runnable opened) {
        if (!Places.canAsk()) { toast("Android refuse l'écriture sur ce support. Vérifie qu'il n'est pas protégé, ou formate-le en exFAT."); return; }
        Ui.confirm(this, "Accès aux fichiers", "Android demande « l'accès à tous les fichiers » pour lire et écrire à cet endroit. Mon IPTV s'en sert pour ses enregistrements, pour te montrer les dossiers et pour le contrôle de la place. Active l'autorisation, puis reviens ici.", "Ouvrir les réglages", () -> {
            for (Intent i : new Intent[] {new Intent("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", Uri.parse("package:" + getPackageName())), new Intent("android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION"),
                    new Intent("android.settings.APPLICATION_DETAILS_SETTINGS", Uri.parse("package:" + getPackageName()))}) {
                try { startActivity(i); opened.run(); return; } catch (ActivityNotFoundException | SecurityException e) { /* next one */ }
            }
            toast("Réglage introuvable sur cet appareil.");
        });
    }

    // ---- Previous crash ----

    private static boolean showing;

    /** On whichever screen comes back first. The report stays until it has been closed by hand. */
    static void showCrash(Activity a) {
        File f = App.me.crashFile();
        if (showing || !f.exists()) return;
        String s;
        try (InputStream in = new FileInputStream(f)) { s = new String(fr.moniptv.core.Http.readAll(in, 200_000), "UTF-8"); } catch (IOException e) { return; }
        showing = true;
        report(a, "L'application s'est fermée toute seule", s, f::delete);
    }

    /** Small text, so that one photo of the screen holds everything. */
    private static void report(Activity a, String title, String s, Runnable closed) {
        String log = s.length() > 6000 ? s.substring(0, 6000) : s;
        TextView t = Ui.text(a, log, 12, Ui.TEXT, false);
        t.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), 0);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(t);
        new AlertDialog.Builder(a).setTitle(title).setView(scroll).setCancelable(false)
                .setPositiveButton("Partager", (d, w) -> {
                    closed.run();
                    try { a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, log), "Partager l'erreur")); } catch (ActivityNotFoundException ignored) { }
                }).setNegativeButton("Fermer", (d, w) -> closed.run()).setOnDismissListener(d -> showing = false).show();
    }

    private void diagnosis() {
        toast("Lecture du journal…");
        App.IO.execute(() -> {
            String s = App.diagnosis();
            App.UI.post(() -> { if (!isFinishing() && !isDestroyed()) report(this, "Diagnostic", s, () -> { }); });
        });
    }
}
