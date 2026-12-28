package fr.moniptv;

import com.sun.net.httpserver.*;
import fr.moniptv.core.*;
import java.io.*;
import java.lang.reflect.Field;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The real RecordService and its queue, on the stand-ins for Android of tests/fake. */
public class QueueTest {
    static final byte[] film = new byte[600_000];
    static final AtomicInteger now = new AtomicInteger();
    static volatile int most;
    static volatile boolean down;
    static final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    static String base;

    static void serve(HttpExchange x) throws IOException {
        String p = x.getRequestURI().getPath();
        if (down) { x.close(); return; }
        if (p.contains("absent")) { x.sendResponseHeaders(404, -1); x.close(); return; }
        synchronized (now) { most = Math.max(most, now.incrementAndGet()); }
        asked.add(p.substring(1));
        boolean counted = true;
        try {
            String r = x.getRequestHeaders().getFirst("Range");
            int from = r == null ? 0 : Integer.parseInt(r.substring(6, r.indexOf('-')));
            x.sendResponseHeaders(r == null ? 200 : 206, film.length - from);
            OutputStream o = x.getResponseBody();
            for (int i = from; i < film.length; i += 10_000) { if (down) return; if (i + 10_000 >= film.length) { now.decrementAndGet(); counted = false; } o.write(film, i, Math.min(10_000, film.length - i)); o.flush(); Thread.sleep(8); }
        } catch (IOException | InterruptedException e) { /* the app hung up */ } finally { if (counted) now.decrementAndGet(); x.close(); }
    }

    static Channel ch(String n) {
        Channel c = new Channel();
        c.name = "Serie " + n;
        c.type = Channel.SERIES;
        c.url = base + n + ".mp4";
        return c;
    }

    static List<Channel> season(String... n) { List<Channel> l = new ArrayList<>(); for (String s : n) l.add(ch(s)); return l; }

    interface Test { boolean ok() throws Exception; }

    static void wait(String what, Test t) throws Exception {
        for (int i = 0; i < 1500; i++) { if (t.ok()) { System.out.println("ok     " + what); return; } Thread.sleep(10); }
        System.out.println("ECHEC  " + what + "\n" + state() + "\nservice actif " + RecordService.running() + ", notification " + App.foreground + ", veille bloquée " + android.os.PowerManager.awake + ", connexions " + most + "\nmessages " + App.toasts + "\nnotifications " + App.notes);
        System.exit(1);
    }

    static String state() {
        StringBuilder b = new StringBuilder();
        List<Recording> l = Recording.all(App.me);
        for (Recording r : l) b.append(r.title.substring(6)).append('=').append(r.state).append(r.state.equals(Recording.DONE) && !whole(r) ? "!" : "").append(' ');
        return b.toString().trim();
    }

    static boolean whole(Recording r) {
        try { return Arrays.equals(film, Files.readAllBytes(r.parts("video").get(0).toPath())); } catch (IOException | RuntimeException e) { return false; }
    }

    static Recording get(String n) { for (Recording r : Recording.all(App.me)) if (r.title.equals("Serie " + n)) return r; return null; }
    static boolean is(String n, String s) { Recording r = get(n); return r != null && r.state.equals(s) && (!s.equals(Recording.DONE) || whole(r)); }
    static int count(String s) { int n = 0; for (Recording r : Recording.all(App.me)) if (r.state.equals(s)) n++; return n; }
    static boolean quiet() { return !RecordService.running() && App.foreground == null && !android.os.PowerManager.awake; }

    /** The memory of the app is gone, as after its process was killed. */
    @SuppressWarnings("unchecked")
    static void forgetAll() throws Exception {
        for (String n : new String[] {"JOBS", "PAUSED"}) { Field f = RecordService.class.getDeclaredField(n); f.setAccessible(true); ((Map<?, ?>) f.get(null)).clear(); }
        Field q = RecordService.class.getDeclaredField("QUEUE"); q.setAccessible(true);
        DownloadQueue<DownloadQueue.Item> d = (DownloadQueue<DownloadQueue.Item>) q.get(null);
        for (DownloadQueue.Item i : d.list()) d.remove(i.id());
        d.hold(false);
        for (String n : new String[] {"loaded", "anyNetwork", "waitWifi"}) { Field f = RecordService.class.getDeclaredField(n); f.setAccessible(true); f.setBoolean(null, false); }
    }

    static void clean() throws Exception {
        for (Recording r : Recording.all(App.me)) r.delete();
        App.toasts.clear(); App.notes.clear(); asked.clear();
        most = 0;
    }

    static Recording recorded(String name, String... files) throws Exception {
        Recording r = new Recording();
        r.title = "Serie " + name;
        r.started = System.currentTimeMillis();
        r.dir = new File(Places.dir, name);
        r.dir.mkdirs();
        for (String f : files) Files.write(new File(r.dir, f).toPath(), new byte[5000]);
        r.bytes = 5000;
        r.save();
        return r;
    }

    static String files(String name) { String[] l = new File(Places.dir, name).list(); Arrays.sort(l); return String.join(" ", l); }

    static void compression() throws Exception {
        fr.moniptv.core.Shrink.Option o = Compressor.look(null, 0).options.get(1);
        Recording a = recorded("a", "video-001.mkv"), b = recorded("b", "video-000.mp4"), c = recorded("c", "video-001.ts", "video-002.ts", "audio-001.aac", "index.m3u8", "video.m3u8", "audio.m3u8");
        App.UI.post(() -> { CompressService.start(App.me, a, o); CompressService.start(App.me, b, o); CompressService.start(App.me, b, o); });
        wait("compression : une à la fois", () -> String.valueOf(CompressService.about(a.dir)).startsWith("Compression ·") && "En attente de compression".equals(CompressService.about(b.dir)));
        PlayerActivity.playing = "x";
        Thread.sleep(300);
        wait("compression : laisse passer une vidéo", () -> String.valueOf(CompressService.about(a.dir)).contains("attend la fin de la vidéo"));
        PlayerActivity.playing = null;
        wait("compression : fini, originaux intacts", () -> !CompressService.running() && App.foreground == null && files("a").equals("compressed.mp4 info.properties video-001.mkv") && files("b").equals("compressed.mp4 info.properties video-000.mp4") && get("a").small == 1000 && !android.os.PowerManager.awake);

        for (Recording r : new Recording[] {get("a"), get("b")}) r.adopt();
        wait("remplacé seulement à la demande", () -> files("a").equals("info.properties video-000.mp4") && files("b").equals("info.properties video-000.mp4") && get("a").bytes == 1000 && get("a").compressed && get("b").parts("video").get(0).length() == 1000 && get("a").small == 0);
        Files.write(new File(c.dir, Recording.SMALL).toPath(), new byte[700]);
        get("c").adopt();
        wait("remplacé : enregistrement en morceaux", () -> files("c").equals("info.properties video-000.mp4") && String.valueOf(get("c").playUri()).endsWith("/c/video-000.mp4"));

        Recording d = recorded("d", "video-001.mkv");
        for (String why : new String[] {"Stockage plein", "différente", "annulée"}) {
            App.toasts.clear();
            Compressor.fail = why.equals("Stockage plein") ? why : "";
            Compressor.difference = why.equals("différente") ? 90 : 5;
            App.UI.post(() -> CompressService.start(App.me, d, o));
            wait("démarré", () -> CompressService.busy(d.dir));
            if (why.equals("annulée")) { Thread.sleep(80); CompressService.cancel(d.dir); }
            wait("échec (" + why + ") : original intact, rien ne traîne", () -> !CompressService.running() && files("d").equals("info.properties video-001.mkv") && (why.equals("annulée") ? App.toasts.isEmpty() : App.toasts.toString().contains(why)));
        }
        Compressor.fail = "";
        Compressor.difference = 5;
        boolean refused = false;
        try { get("d").adopt(); } catch (IOException e) { refused = true; }
        boolean kept = refused && files("d").equals("info.properties video-001.mkv");
        wait("rien à garder : original intact", () -> kept);
        Files.write(new File(d.dir, Recording.PART).toPath(), new byte[10]);
        CompressService.clean(Recording.all(App.me));
        wait("reste d'une compression coupée : effacé", () -> files("d").equals("info.properties video-001.mkv"));
    }

    public static void main(String[] a) throws Exception {
        new Random(4).nextBytes(film);
        System.arraycopy(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'}, 0, film, 0, 8);
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        s.createContext("/", QueueTest::serve);
        s.start();
        base = "http://127.0.0.1:" + s.getAddress().getPort() + "/";
        App.me = new App();
        App.me.files = new File(a[0], "private");
        Places.dir = new File(a[0], "videos");
        Places.dir.mkdirs();
        for (String[] f : new String[][] {{"retryMs", "50"}, {"longRetryMs", "100"}, {"giveUpMs", "300"}, {"waitMs", "1500"}, {"firstWaitMs", "1500"}}) { Field x = StreamRecorder.class.getDeclaredField(f[0]); x.setAccessible(true); x.setLong(null, Long.parseLong(f[1])); }

        // One after the other, in order, and a film that does not exist does not block the rest.
        RecordService.download(season("E1", "E2", "absent", "E3"), Places.dir);
        wait("un seul à la fois, les autres attendent", () -> count(Recording.RUNNING) == 1 && count(Recording.QUEUED) == 3 && RecordService.waiting() == 3);
        wait("ordre d'affichage", () -> state().startsWith("E1=running E2=queued absent=queued E3=queued"));
        RecordService.download(season("E2", "E1"), Places.dir);
        wait("pas de doublon", () -> App.toasts.contains("Déjà en cours ou dans la file d'attente") && Recording.all(App.me).size() == 4);
        wait("saison terminée malgré un épisode absent", () -> is("E1", "done") && is("E2", "done") && is("E3", "done") && is("absent", "failed"));
        wait("service arrêté", QueueTest::quiet);
        wait("jamais deux connexions", () -> most == 1 && asked.equals(Arrays.asList("E1.mp4", "E2.mp4", "E3.mp4")));
        wait("une notification qui compte", () -> App.notes.contains("2 3 téléchargements terminés | Serie E3 · 600 Ko") || App.notes.toString().contains("2 3 téléchargements terminés"));
        clean();

        // Two at a time.
        Quality.max = 2;
        RecordService.download(season("E1", "E2", "E3"), Places.dir);
        wait("deux à la fois", () -> count(Recording.RUNNING) == 2 && count(Recording.QUEUED) == 1);
        wait("deux à la fois : fini", () -> count(Recording.DONE) == 3 && most == 2 && quiet());
        Quality.max = 1;
        clean();

        // Pause everything, close the app, open it again: still on pause; then go on.
        RecordService.download(season("E1", "E2", "E3"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        App.UI.post(RecordService::pauseAll);
        wait("tout en pause, place gardée", () -> quiet() && state().equals("E1=queued E2=queued E3=queued") && RecordService.held());
        forgetAll();
        RecordService.resumeAll();
        Thread.sleep(300);
        wait("toujours en pause après redémarrage", () -> quiet() && RecordService.waiting() == 3 && RecordService.held());
        App.UI.post(RecordService::resumeQueue);
        wait("file reprise et finie", () -> count(Recording.DONE) == 3 && quiet() && asked.equals(Arrays.asList("E1.mp4", "E1.mp4", "E2.mp4", "E3.mp4")));
        clean();

        // One on pause: the next takes its place, and the first can come back.
        RecordService.download(season("E1", "E2", "E3"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        RecordService.pause(RecordService.byUrl(base + "E1.mp4"));
        wait("le suivant prend la place", () -> is("E1", "paused") && is("E2", "running"));
        RecordService.resume(get("E1").dir.getName());
        wait("reprise juste après", () -> RecordService.waiting() == 2 && RecordService.position(get("E1").dir.getName()) == 1);
        String e3 = get("E3").dir.getName();
        App.UI.post(() -> RecordService.downloadNext(e3));
        wait("passer en premier", () -> RecordService.position(e3) == 1);
        String e1 = get("E1").dir.getName();
        App.UI.post(() -> RecordService.unqueue(e1));
        wait("retiré de la file : début gardé en pause", () -> is("E1", "paused") && get("E1").bytes > 0);
        wait("fini", () -> is("E2", "done") && is("E3", "done") && quiet());
        clean();

        // The app is killed while downloading.
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        RecordService.Job killed = RecordService.byUrl(base + "E1.mp4");
        Map<String, byte[]> disk = new HashMap<>();
        for (File d : new File[] {get("E1").dir, get("E2").dir, new File(App.me.files, "resume")}) for (File f : d.listFiles()) disk.put(f.getPath(), Files.readAllBytes(f.toPath()));
        App.UI.post(RecordService::pauseAll);
        wait("arrêt", QueueTest::quiet);
        for (Map.Entry<String, byte[]> f : disk.entrySet()) Files.write(new File(f.getKey()).toPath(), f.getValue()); // the drive as it was when killed
        forgetAll();
        App.me.library.prefs().edit().putBoolean("queueHeld", false);
        wait("après l'arrêt brutal", () -> is("E1", "paused") && is("E2", "queued"));
        RecordService.resumeAll();
        wait("repris tout seul, dans l'ordre", () -> is("E1", "running") && is("E2", "queued"));
        wait("fini", () -> is("E1", "done") && is("E2", "done") && quiet());
        clean();

        // Mobile data: what was left waits for Wi-Fi, a choice by hand does not.
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("démarré", () -> is("E1", "running"));
        App.UI.post(RecordService::pauseAll);
        wait("arrêt", QueueTest::quiet);
        forgetAll();
        App.me.library.prefs().edit().putBoolean("queueHeld", false);
        android.net.ConnectivityManager.metered = true;
        RecordService.resumeAll();
        Thread.sleep(300);
        wait("données mobiles : attend", () -> quiet() && RecordService.waiting() == 2 && RecordService.held());
        App.UI.post(RecordService::resumeQueue);
        wait("données mobiles : reprise à la main", () -> count(Recording.RUNNING) == 1);
        RecordService.resumeAll(); // the main screen comes back
        wait("données mobiles : va au bout", () -> count(Recording.DONE) == 2 && quiet());
        android.net.ConnectivityManager.metered = false;
        clean();

        // The network goes away for good, then comes back.
        RecordService.download(season("E1", "E2", "E3"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        down = true;
        android.net.ConnectivityManager.on = false;
        wait("réseau absent : service arrêté, rien de perdu", () -> quiet() && is("E1", "paused") && count(Recording.QUEUED) == 2);
        down = false;
        android.net.ConnectivityManager.on = true;
        RecordService.resumeAll();
        wait("réseau revenu : tout finit", () -> count(Recording.DONE) == 3 && quiet());
        clean();

        // The provider is out of order, the network is there: nothing is lost either.
        down = true;
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("serveur en panne : chacun attend une reprise", () -> quiet() && count(Recording.PAUSED) == 2);
        down = false;
        RecordService.resumeAll();
        wait("serveur réparé : tout finit", () -> count(Recording.DONE) == 2 && quiet());
        clean();

        // Android refuses to start from the background.
        App.refuse = true;
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("démarrage refusé : la file reste", () -> App.toasts.contains("Android a refusé de lancer l'enregistrement") && RecordService.waiting() == 2 && state().equals("E1=queued E2=queued"));
        App.refuse = false;
        RecordService.resumeAll();
        wait("puis repart", () -> count(Recording.DONE) == 2 && quiet());
        clean();

        // Stopped by hand, live channel beside the queue, emptying the queue.
        RecordService.download(season("E1", "E2", "E3"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        Channel live = ch("direct");
        live.type = Channel.LIVE;
        App.UI.post(() -> RecordService.start(App.me, live, 0, Places.dir));
        wait("un direct n'attend pas", () -> count(Recording.RUNNING) == 2);
        App.UI.post(RecordService::clearQueue);
        wait("file vidée", () -> RecordService.waiting() == 0 && get("E2") == null && get("E3") == null);
        RecordService.stop(RecordService.byUrl(base + "E1.mp4"));
        wait("arrêté : début gardé", () -> get("E1").state.equals(Recording.DONE) && get("E1").bytes > 0 && quiet());
        clean();

        // The description of a paused film is damaged: the film is not forgotten.
        RecordService.download(season("E1"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        App.UI.post(RecordService::pauseAll);
        wait("arrêt", QueueTest::quiet);
        File only = get("E1").dir;
        Files.write(new File(only, "info.properties").toPath(), new byte[0]);
        forgetAll();
        App.me.library.prefs().edit().putBoolean("queueHeld", false);
        RecordService.resumeAll();
        wait("fiche abîmée : le téléchargement finit quand même", () -> { Recording r = Recording.read(only); return r != null && r.state.equals(Recording.DONE) && whole(r) && quiet(); });
        clean();

        // A drive that refuses "sync", from the first file to the last.
        Field refuses = Class.forName("fr.moniptv.core.Disk").getDeclaredField("refuses");
        refuses.setAccessible(true);
        refuses.setBoolean(null, true);
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("stockage qui refuse la synchronisation : tout finit", () -> count(Recording.DONE) == 2 && quiet() && !RecordService.held());
        refuses.setBoolean(null, false);
        clean();

        // A drive that only takes small files, then a move to a good one and back.
        Places.limit = 250_000;
        RecordService.download(season("E1"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 300_000; });
        App.UI.post(RecordService::pauseAll);
        wait("arrêt", QueueTest::quiet);
        App.UI.post(RecordService::resumeQueue);
        wait("film découpé pour un petit support", () -> count(Recording.DONE) == 1 && quiet() && get("E1").parts("video").size() == 3 && Pieces.length(get("E1").parts("video").get(0)) == film.length && get("E1").bytes == film.length);
        Remux.Progress none = new Remux.Progress() { public void on(int p) { } public boolean cancelled() { return false; } };
        File elsewhere = new File(a[0], "autre");
        elsewhere.mkdirs();
        Recording cutUp = get("E1");
        Places.limit = 0;
        cutUp.move(elsewhere, none);
        wait("déplacé vers un bon support : un seul fichier", () -> whole(cutUp) && cutUp.parts("video").size() == 1 && Recording.all(App.me).isEmpty());
        Places.limit = 250_000;
        cutUp.move(Places.dir, none);
        wait("et retour : découpé", () -> { byte[] b = new byte[film.length]; try (Pieces.Reader in = new Pieces.Reader(cutUp.parts("video").get(0))) { in.readFully(b); } return cutUp.parts("video").size() > 1 && cutUp.parts("video").get(0).length() <= 250_000 && Arrays.equals(film, b); });
        Places.limit = 0;
        clean();

        // New addresses.
        RecordService.download(season("E1", "E2"), Places.dir);
        wait("démarré", () -> { RecordService.Job j = RecordService.byUrl(base + "E1.mp4"); return j != null && j.bytes() > 100_000; });
        App.UI.post(RecordService::pauseAll);
        wait("arrêt", QueueTest::quiet);
        List<Channel> fresh = new ArrayList<>();
        for (String n : new String[] {"E1", "E2"}) { Channel c = ch(n); c.url = base + "nouveau-" + n + ".mp4"; fresh.add(c); }
        RecordService.follow(fresh, "A", false);
        asked.clear();
        App.UI.post(RecordService::resumeQueue);
        wait("adresses changées : la file suit", () -> count(Recording.DONE) == 2 && quiet() && asked.equals(Arrays.asList("nouveau-E1.mp4", "nouveau-E2.mp4")));

        clean();
        compression();
        if (!App.errors.isEmpty()) { System.out.println("ECHEC " + App.errors); System.exit(1); }
        System.out.println("file d'attente : tests OK");
        System.exit(0);
    }
}
