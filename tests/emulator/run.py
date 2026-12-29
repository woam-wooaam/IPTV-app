"""Uses the real app on an emulator, takes pictures, and fails when it stops.
Usage: run.py phone|tv folder pictures [parts]
The short run always opens the app, finds a film, plays it and records it. Parts add to it: accueil, recherche, menage, dossier, or complet for all."""
import json, re, subprocess, sys, time
kind, folder, shots = sys.argv[1:4]
PARTS = ("accueil", "recherche", "menage", "dossier")
asked = [p for p in re.split(r"[ ,]+", sys.argv[4] if len(sys.argv) > 4 else "") if p]
parts = set(PARTS) if "complet" in asked else set(asked) - {"court"}
if parts - set(PARTS): raise SystemExit("Parcours inconnu : %s" % (parts - set(PARTS)))
P = "fr.moniptv"
began = time.time()

# ---- The device ----
def adb(*a, check=True):
    r = subprocess.run(["adb"] + list(a), capture_output=True, timeout=180)
    if check and r.returncode: raise SystemExit("adb %s : %s" % (a, (r.stdout + r.stderr).decode(errors="replace")))
    return r.stdout.decode(errors="replace")
def sh(c, check=False): return adb("shell", c, check=check)
def own(c): return sh("run-as %s sh -c '%s'" % (P, c))
api = int(sh("getprop ro.build.version.sdk"))

# ---- What is on screen ----
screen, read_at = [], 0
def touched():
    """Anything done to the app: the screen has to be read again."""
    global read_at
    read_at = 0
def nodes(again=False):
    """Reading takes seconds: one reading serves every question asked before the next action."""
    global screen, read_at
    if not again and time.time() - read_at < 1.5: return screen
    for _ in range(4):
        x = sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml 2>/dev/null")
        if "<node" in x:
            screen = [dict(re.findall(r'([\w-]+)="([^"]*)"', n)) for n in re.findall(r"<node [^>]*>", x)]
            for n in screen: n["text"] = n.get("text", "").replace("&apos;", "'").replace("&#39;", "'")
            # Another application of the emulator that stops hides ours.
            other = next((n["text"] for n in screen if re.search(r"has stopped|keeps stopping|isn't responding", n["text"])), None)
            close = next((n for n in screen if n["text"] in ("Close app", "Close", "Wait", "OK")), None)
            if other and close and "Mon IPTV" not in other:
                a = list(map(int, re.findall(r"\d+", close["bounds"])))
                print("  fermé :", other); sh("input tap %d %d" % ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)); time.sleep(1)
                continue
            read_at = time.time()
            return screen
        time.sleep(1)
    screen = []
    return screen
def texts(): return " ".join(n["text"] for n in nodes())
def match(n, text, exact): return n["text"].lower() == text.lower() or not exact and text.lower() in n["text"].lower()
def find(text, exact=False):
    for n in nodes():
        if match(n, text, exact):
            a = list(map(int, re.findall(r"\d+", n["bounds"])))
            return ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)
    return None
def wait(*wanted, seconds=20, exact=False):
    """Until one of these texts shows. False when none does in time."""
    end = time.time() + seconds
    while True:
        nodes(True)
        if any(find(t, exact) for t in wanted): return True
        if time.time() > end: print("  jamais vu :", wanted); return False
        time.sleep(0.5)
def until(what, seconds=30):
    end = time.time() + seconds
    while not what():
        if time.time() > end: return False
        time.sleep(1)
    return True
def front(name): return name in sh("dumpsys activity activities | grep -E 'ResumedActivity'")

# ---- What a person does ----
def tap(text, exact=False, seconds=8):
    """Waits for it: it may still be on its way."""
    p = find(text, exact)
    if not p and wait(text, seconds=seconds, exact=exact): p = find(text, exact)
    print("  toucher", text, p)
    if p: sh("input tap %d %d" % p); touched(); time.sleep(0.6)
    return p is not None
def key(*k):
    for c in k: sh("input keyevent " + c); time.sleep(0.25)
    touched()
def swipe(*a): sh("input swipe %d %d %d %d %d" % a); touched()
def scroll_to(t):
    for _ in range(4):
        if wait(t, seconds=2): return tap(t)
        swipe(500, 900, 500, 300, 300); time.sleep(0.5)
    return False
def start(extra="", stop=True):
    if stop: sh("am force-stop " + P)
    sh("am start -W -n %s/.MainActivity %s" % (P, extra)); touched()
    # Before Android 11 the stop above is taken for a crash.
    if stop and api < 30 and wait("Fermer", seconds=6, exact=True): tap("Fermer", True)
def field(): return next((n for n in nodes() if n.get("class") == "android.widget.EditText"), None)
def search(t, *shows):
    e = field()
    if not e: return False
    a = list(map(int, re.findall(r"\d+", e["bounds"])))
    sh("input tap %d %d" % ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)); time.sleep(0.6)
    sh("input keyevent KEYCODE_MOVE_END")
    for _ in range(4): sh("input keyevent " + " ".join(["67"] * 10))
    sh("input text '%s'" % t.replace(" ", "%s")); time.sleep(0.8); key("KEYCODE_ENTER")
    time.sleep(2.5) # the shelves show the same film: its poster there plays it, the one in the results opens its page
    return wait(*shows, seconds=15) if shows else True

# ---- What is kept ----
count, bad = 0, []
def shot(name):
    global count
    count += 1
    png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    open("%s/%02d-%s.png" % (shots, count, name), "wb").write(png)
    alive(name)
def alive(where):
    c = sh("logcat -d -b crash -v brief")
    if P in c or not sh("pidof " + P).strip():
        print("ARRET de l'application :", where); print(c if P in c else sh("logcat -d -t 200")); sys.exit(1)
    print("%4d s  %s" % (time.time() - began, where), flush=True)
def need(what, ok):
    print(("ok     " if ok else "ECHEC  ") + what, flush=True)
    if not ok: bad.append(what); shot("echec")

# ---- Getting ready ----
# This film comes three times in the list.
film = json.load(open(folder + "/history.json"))[0]["name"][5:]
title = re.sub(r" \(.*", "", film)
sh("settings put global hidden_api_policy 1; svc wifi enable; settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed")
adb("install", "-r", "MonIPTV.apk")
sh("pm grant %s android.permission.POST_NOTIFICATIONS" % P)
own("mkdir -p shared_prefs files")
for f, to in (("app.xml", "shared_prefs/app.xml"), ("list.m3u", "files/playlist_1.m3u"), ("history.json", "files/history.json")):
    adb("push", folder + "/" + f, "/data/local/tmp/" + f)
    sh("chmod 644 /data/local/tmp/" + f)
    own("cat /data/local/tmp/%s > %s" % (f, to))
sh("logcat -c; logcat -b crash -c")
start(stop=False)
wait("Reprendre", seconds=60)
# The catalogue has to be downloaded and read.
wait("Sorties 20", "Films les plus connus", "Comédies fran", "Parce que", seconds=150)
if "accueil" in parts: time.sleep(8) # for the posters
shot("accueil")
need("accueil : rayons", bool(find("Reprendre") and (find("Sorties 20") or find("Parce que") or find("Films les"))))

def shelves_tv():
    key("KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_DOWN"); time.sleep(1); shot("focus")
    key("KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_RIGHT"); time.sleep(3); shot("bas-droite")
    key(*["KEYCODE_DPAD_DOWN"] * 8); time.sleep(3); shot("plus-bas")
    key(*["KEYCODE_DPAD_RIGHT"] * 15); time.sleep(1); shot("fin-du-rayon")
    key("KEYCODE_DPAD_CENTER"); need("filtres du rayon", wait("Les plus connus d'abord")); shot("tout-voir")
    key("KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_CENTER"); need("fiche ouverte", until(lambda: front("DetailActivity"), 10)); time.sleep(2); shot("fiche")
    key("KEYCODE_BACK"); need("retour à la liste", until(lambda: front("MainActivity"), 10))
    tap("Accueil", True); wait("Reprendre"); time.sleep(1); key("KEYCODE_DPAD_RIGHT", *["KEYCODE_DPAD_DOWN"] * 2, *["KEYCODE_DPAD_RIGHT"] * 4, *["KEYCODE_DPAD_LEFT"] * 18); time.sleep(1)
    need("gauche ramène au menu", any(n.get("focused") == "true" and n["text"] == "Accueil" for n in nodes()))

def shelves_phone():
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    for i in range(3): swipe(w // 2, h * 3 // 4, w // 2, h // 3, 400); time.sleep(3); shot("rayons")
    swipe(w * 5 // 6, h * 3 // 5, w // 8, h * 3 // 5, 300); time.sleep(2); shot("rayon-glisse")
    for i in range(8): swipe(w // 2, h // 3, w // 2, h * 9 // 10, 150)
    time.sleep(1)

if "accueil" in parts: shelves_tv() if kind == "tv" else shelves_phone()

if "recherche" in parts:
    search("comedie francaise 2010"); shot("recherche-genre")
    need("faute de frappe", search("forestgump", "Forrestgump")); shot("recherche-faute")
    need("rien trouvé : dit", search("zzzzzzzz", "Aucun résultat")); shot("recherche-vide")

# ---- A film: always ----
need("recherche d'un film", search(title, film)); shot("recherche-titre")
if tap(film, True):
    need("versions proposées", wait("4K")); time.sleep(2 if parts else 0); shot("fiche-film")
    tap("4K")
    if not (find("Lire", True) and tap("Lire", True)): tap("Reprendre")
    need("lecteur ouvert", until(lambda: front("Player"), 15)); time.sleep(5); shot("lecture")
    for _ in range(4):
        if front("MainActivity"): break
        key("KEYCODE_BACK"); time.sleep(1.5)
    need("retour après lecture", front("MainActivity")); shot("apres-lecture")
else: need("fiche d'un film à plusieurs versions", False)

# ---- A USB drive filled by interrupted work ----
def usb():
    """A real FAT32 drive made by Android itself. None when this image cannot."""
    sh("sm set-virtual-disk true")
    if not until(lambda: sh("sm list-disks").strip(), 15): return None
    sh("sm partition %s public" % sh("sm list-disks").split()[0])
    def mounted(): return [l.split()[-1] for l in sh("sm list-volumes public").splitlines() if " mounted" in l]
    return "/storage/" + mounted()[0] if until(mounted, 30) else None
drive = usb() if api >= 30 and parts & {"menage", "dossier"} else None
print("clé :", drive)
if api >= 30: need("clé virtuelle", bool(drive) or not parts & {"menage", "dossier"})
R = (drive or "") + "/Mon\\ IPTV/Enregistrements"
if drive:
    time.sleep(2)
    sh("appops set %s MANAGE_EXTERNAL_STORAGE allow" % P)
    sh("mkdir -p %s/20261201-101010-001 %s/20261202-101010-002 %s/LOST.DIR %s/Photos" % (R, R, drive, drive))
    adb("push", folder + "/video.mp4", "/data/local/tmp/video.mp4")
    if "menage" in parts:
        sh("cp /data/local/tmp/video.mp4 %s/20261201-101010-001/video-000.mp4" % R)
        sh("dd if=/dev/zero of=%s/LOST.DIR/00012 bs=1048576 count=30; dd if=/dev/zero of=%s/Photos/a.jpg bs=1048576 count=25" % (drive, drive))
    else: sh("rmdir %s/20261201-101010-001" % R)
    sh("cp /data/local/tmp/video.mp4 %s/20261202-101010-002/video-000.mp4" % R)
    # With its description, unless the clean-up has to find it without.
    if "menage" not in parts: sh("printf 'title=Ancien\\nstate=done\\nstarted=1764583870000\\n' > %s/20261202-101010-002/info.properties" % R)
    sh("touch -t 202612010101 %s/2026120*/* %s/2026120*" % (R, R))

if drive and "menage" in parts:
    start(); wait("Reprendre", seconds=30)
    tap("Essai", True); scroll_to("Contrôler la place"); wait("Restes cachés", seconds=60); shot("place-utilisee")
    t = texts(); print(t)
    need("restes trouvés sur la clé", "Restes cachés de Mon IPTV : 2" in t and "Fragments" in t and "Photos" in t)
    tap("Nettoyer"); wait("Tout supprimer"); shot("restes")
    tap("Enregistrement sans fiche"); tap("Remettre dans"); wait("visibles : 1", seconds=30); shot("un-remis")
    t = texts()
    need("un remis, un reste", "Restes cachés de Mon IPTV : 1" in t and "visibles : 1" in t)
    tap("Nettoyer"); tap("Enregistrement sans fiche"); tap("Supprimer", True); wait("effacé définitivement"); tap("Supprimer", True); wait("Restes cachés", seconds=30); shot("nettoye")
    left = sh("ls %s; ls %s/Photos %s/LOST.DIR" % (R, drive, drive)); print(left)
    need("seul le reste choisi est supprimé", left.count("20261") == 1 and "a.jpg" in left and "00012" in left)
    key("KEYCODE_BACK")

# ---- A folder chosen by the person ----
F = None
if "dossier" in parts:
    start(); wait("Reprendre", seconds=30)
    top = drive or "/storage/emulated/0"
    sh("mkdir -p %s/Films/Vacances; echo a > %s/Films/travail.tmp" % (top, top))
    tap("Essai", True); scroll_to("Stockage des enregistrements"); wait("Choisir un dossier"); shot("ou-enregistrer")
    tap("Choisir un dossier")
    if api < 30: tap("Allow", True)
    wait("sur quel stockage"); shot("quel-stockage")
    tap("Virtual" if drive else "Mémoire interne"); wait("Nouveau dossier"); shot("dossiers")
    need("dossiers montrés, sans ceux du système", bool(find("Films")) and not find("LOST.DIR") and not find("Android", True))
    tap("›  Films", True); wait("Vacances"); tap("Nouveau dossier"); wait("Créer", exact=True)
    sh("input text 'Mes%sIPTV'"); touched(); time.sleep(0.5); shot("nouveau-dossier")
    if not tap("Créer", True): key("KEYCODE_BACK"); tap("Créer", True)
    need("nouveau dossier ouvert", wait("Mes IPTV") and wait("Enregistrer dans ce dossier")); shot("dossier-cree")
    tap("Enregistrer dans ce dossier")
    F = top + "/Films/Mes\\ IPTV"
    if drive:
        need("propose de déplacer l'ancien", wait("Déplacer aussi")); shot("choisi")
        tap("Déplacer", True)
        need("ancien déplacé", until(lambda: "20261" in sh("ls " + F) and "20261" not in sh("ls " + R), 40))
        time.sleep(1)
    need("fichier de l'utilisateur intact", "travail.tmp" in sh("ls %s/Films" % top))
    tap("Accueil", True)

# ---- Recording: always ----
need("film retrouvé", search(title, film))
tap(film, True); wait("4K"); tap("Enregistrer")
def made():
    """The recording of this run: the old one has a date that is known."""
    return [x for x in sh("ls -d %s/*/video-*" % F).splitlines() if "/video-" in x and "2026120" not in x.split("/")[-2] and "No such" not in x]
# Android does not let this script read the usual folder: the page of the film tells.
if F: need("enregistré dans le dossier choisi", until(made, 60)); print(made())
need("fiche : enregistré", wait("Enregistré ·", seconds=60)); shot("enregistre")
start("--ez recordings true")
need("les enregistrements restent visibles", wait(title) and (not F or wait("Mes IPTV"))); shot("enregistrements")
print(sh("dumpsys meminfo %s | grep -E 'TOTAL|Java Heap|Native Heap|Graphics'" % P))
report = own("cat files/crash.txt 2>/dev/null")
print(report)
if api >= 30: need("aucune erreur enregistrée", not report.strip())
print("durée : %d s, parcours : %s" % (time.time() - began, " ".join(sorted(parts)) or "court"))
sys.exit(1 if bad else 0)
