"""Uses the real app on an emulator, takes pictures, and fails when it stops. Usage: run.py phone|tv folder pictures"""
import json, re, subprocess, sys, time
kind, folder, shots = sys.argv[1:4]
P = "fr.moniptv"
def adb(*a, check=True):
    r = subprocess.run(["adb"] + list(a), capture_output=True, timeout=180)
    if check and r.returncode: raise SystemExit("adb %s : %s" % (a, (r.stdout + r.stderr).decode(errors="replace")))
    return r.stdout.decode(errors="replace")
def sh(c, check=False): return adb("shell", c, check=check)
# This film comes three times in the list.
film = json.load(open(folder + "/history.json"))[0]["name"][5:]
count = 0
def shot(name):
    global count
    count += 1
    png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    open("%s/%02d-%s.png" % (shots, count, name), "wb").write(png)
    alive(name)
def crash():
    log = sh("logcat -d -b crash -v brief")
    return log if P in log else ""
def alive(where):
    c = crash()
    if c or not sh("pidof " + P).strip():
        print("ARRET de l'application :", where); print(c or sh("logcat -d -t 200")); sys.exit(1)
    front = sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity' | head -3")
    print("%-28s %s" % (where, " ".join(front.split())[:150]))
def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        x = sh("cat /sdcard/ui.xml 2>/dev/null")
        if "<node" in x: return [dict(re.findall(r'([\w-]+)="([^"]*)"', n)) for n in re.findall(r"<node [^>]*>", x)]
        time.sleep(2)
    return []
def find(text, exact=False):
    for n in nodes():
        t = n.get("text", "").replace("&apos;", "'").replace("&#39;", "'")
        if t.lower() == text.lower() or not exact and text.lower() in t.lower():
            a = list(map(int, re.findall(r"\d+", n["bounds"])))
            return ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)
    return None
def tap(text, exact=False):
    p = find(text, exact)
    print("  toucher", text, p)
    if p: sh("input tap %d %d" % p)
    return p is not None
def key(*k):
    for c in k: sh("input keyevent " + c); time.sleep(0.4)
bad = []
def need(what, ok):
    print(("ok     " if ok else "ECHEC  ") + what)
    if not ok: bad.append(what)
api = int(sh("getprop ro.build.version.sdk"))
def own(c): return sh("run-as %s sh -c '%s'" % (P, c))
sh("settings put global hidden_api_policy 1; svc wifi enable; settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
adb("install", "-r", "MonIPTV.apk")
sh("pm grant %s android.permission.POST_NOTIFICATIONS" % P)
own("mkdir -p shared_prefs files")
for f, to in (("app.xml", "shared_prefs/app.xml"), ("list.m3u", "files/playlist_1.m3u"), ("history.json", "files/history.json")):
    adb("push", folder + "/" + f, "/data/local/tmp/" + f)
    sh("chmod 644 /data/local/tmp/" + f)
    own("cat /data/local/tmp/%s > %s" % (f, to))
print(own("ls -l files shared_prefs"))
sh("logcat -c; logcat -b crash -c")
print(sh("am start -W -n %s/.MainActivity" % P))
time.sleep(6); shot("ouverture")
for i in range(30): # the catalogue has to be downloaded and read
    time.sleep(5)
    if find("Sorties 20") or find("Films les plus connus") or find("Comédies fran"): break
time.sleep(12); shot("accueil")
need("accueil : rayons", bool(find("Reprendre") and (find("Sorties 20") or find("Parce que") or find("Films"))))
if kind == "tv":
    key("KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_DOWN"); time.sleep(2); shot("focus")
    key("KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_RIGHT"); time.sleep(6); shot("bas-droite")
    key(*["KEYCODE_DPAD_DOWN"] * 8); time.sleep(8); shot("plus-bas")
    key(*["KEYCODE_DPAD_RIGHT"] * 15); time.sleep(3); shot("fin-du-rayon")
    key("KEYCODE_DPAD_CENTER"); time.sleep(6); shot("tout-voir")
    key("KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_CENTER"); time.sleep(10); shot("fiche")
    key("KEYCODE_BACK"); time.sleep(3); shot("retour")
    need("retour à la liste", "MainActivity" in sh("dumpsys activity activities | grep -E 'ResumedActivity'"))
    need("filtres du rayon", bool(find("Les plus connus d'abord")))
    tap("Accueil", True); time.sleep(4); key("KEYCODE_DPAD_RIGHT", *["KEYCODE_DPAD_DOWN"] * 2, *["KEYCODE_DPAD_RIGHT"] * 4, *["KEYCODE_DPAD_LEFT"] * 18); time.sleep(2); shot("retour-au-menu")
    need("gauche ramène au menu", any(n.get("focused") == "true" and n.get("text") == "Accueil" for n in nodes()))
else:
    size = re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]; w, h = map(int, size)
    for i in range(3):
        sh("input swipe %d %d %d %d 400" % (w // 2, h * 3 // 4, w // 2, h // 3)); time.sleep(7); shot("rayons")
    sh("input swipe %d %d %d %d 300" % (w * 5 // 6, h * 3 // 5, w // 8, h * 3 // 5)); time.sleep(4); shot("rayon-glisse")
    for i in range(8): sh("input swipe %d %d %d %d 150" % (w // 2, h // 3, w // 2, h * 9 // 10))
    time.sleep(2)
edit = next((n for n in nodes() if n.get("class") == "android.widget.EditText"), None)
need("champ de recherche", edit is not None)
def search(t, name):
    a = list(map(int, re.findall(r"\d+", edit["bounds"])))
    sh("input tap %d %d" % ((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)); time.sleep(1)
    key("KEYCODE_MOVE_END"); [sh("input keyevent " + " ".join(["67"] * 10)) for _ in range(4)]; sh("input text '%s'" % t.replace(" ", "%s")); time.sleep(2); key("KEYCODE_ENTER"); time.sleep(6); shot(name)
if edit:
    tap("Accueil", True); time.sleep(3)
    search("comedie francaise 2010", "recherche-genre"); search("forestgump", "recherche-faute")
    need("faute de frappe", bool(find("Forrestgump")))
    search("zzzzzzzz", "recherche-vide"); need("rien trouvé : dit", bool(find("Aucun résultat")))
    search(re.sub(r" \(.*", "", film), "recherche-titre")
if tap(film, True):
    time.sleep(12); shot("fiche-film"); need("versions proposées", bool(find("4K")))
    if tap("4K"): time.sleep(2); shot("version-4k")
    if tap("Lire", True) or tap("Reprendre"):
        time.sleep(12); shot("lecture")
        need("lecteur ouvert", "Player" in sh("dumpsys activity activities | grep -E 'ResumedActivity'"))
        key("KEYCODE_BACK"); time.sleep(3); key("KEYCODE_BACK"); time.sleep(3); shot("apres-lecture")
else: need("fiche d'un film à plusieurs versions", False)
# ---- A USB drive filled by interrupted work ----
def usb():
    """A real FAT32 drive made by Android itself. None when this image cannot."""
    sh("sm set-virtual-disk true"); time.sleep(6)
    disk = sh("sm list-disks").split()
    if not disk: return None
    sh("sm partition %s public" % disk[0]); time.sleep(10)
    v = [l.split() for l in sh("sm list-volumes public").splitlines() if "mounted" in l and "unmounted" not in l]
    return "/storage/" + v[0][-1] if v else None
drive = usb() if api >= 30 else None
print("clé :", drive, sh("sm list-disks; sm list-volumes all"))
if drive:
    sh("appops set %s MANAGE_EXTERNAL_STORAGE allow" % P)
    R = drive + "/Mon\\ IPTV/Enregistrements"
    sh("mkdir -p %s/20261201-101010-001 %s/20261202-101010-002 %s/LOST.DIR %s/Photos" % (R, R, drive, drive))
    old = "touch -t 202612010101 "
    adb("push", folder + "/video.mp4", "/data/local/tmp/video.mp4")
    sh("cp /data/local/tmp/video.mp4 %s/20261201-101010-001/video-000.mp4; cp /data/local/tmp/video.mp4 %s/20261202-101010-002/video-000.mp4; %s %s/2026120*/* %s/2026120*" % (R, R, old, R, R))
    sh("dd if=/dev/zero of=%s/LOST.DIR/00012 bs=1048576 count=30; dd if=/dev/zero of=%s/Photos/a.jpg bs=1048576 count=25" % (drive, drive))
    print(sh("ls -lR %s; df %s" % (drive, drive)))
    sh("am force-stop " + P); sh("am start -W -n %s/.MainActivity" % P); time.sleep(12)
    tap("Essai", True); time.sleep(2)
    for _ in range(3):
        if find("Contrôler la place"): break
        sh("input swipe 500 900 500 300 300"); time.sleep(1)
    tap("Contrôler la place"); time.sleep(8); shot("place-utilisee")
    texts = " ".join(n.get("text", "") for n in nodes())
    print(texts)
    need("restes trouvés sur la clé", "Restes cachés de Mon IPTV : 2" in texts and "Fragments" in texts and "Photos" in texts)
    tap("Nettoyer"); time.sleep(2); shot("restes")
    tap("Enregistrement sans fiche"); time.sleep(1); tap("Remettre dans"); time.sleep(8); shot("un-remis")
    texts = " ".join(n.get("text", "") for n in nodes())
    need("un remis, un reste", "Restes cachés de Mon IPTV : 1" in texts and "visibles : 1" in texts)
    tap("Nettoyer"); time.sleep(2); tap("Enregistrement sans fiche"); time.sleep(1); tap("Supprimer", True); time.sleep(1); tap("Supprimer", True); time.sleep(8); shot("nettoye")
    left = sh("ls %s; ls %s/Photos %s/LOST.DIR" % (R, drive, drive)); print(left)
    need("seul le reste choisi est supprimé", left.count("20261") == 1 and "a.jpg" in left and "00012" in left)
    key("KEYCODE_BACK")
# ---- A folder chosen by the person ----
if api >= 30: sh("appops set %s MANAGE_EXTERNAL_STORAGE allow" % P)
sh("am force-stop " + P); sh("am start -W -n %s/.MainActivity" % P); time.sleep(12)
if api < 30: tap("Fermer", True); time.sleep(1) # the stop above is taken for a crash there
def scroll_to(t):
    for _ in range(4):
        if find(t): return tap(t)
        sh("input swipe 500 900 500 300 300"); time.sleep(1)
    return False
top = drive or "/storage/emulated/0"
sh("mkdir -p %s/Films/Vacances; echo a > %s/Films/travail.tmp" % (top, top))
tap("Essai", True); time.sleep(2); scroll_to("Stockage des enregistrements"); time.sleep(4); shot("ou-enregistrer")
tap("Choisir un dossier"); time.sleep(4); tap("Allow", True) if api < 30 else None; time.sleep(3); shot("quel-stockage")
tap("Virtual" if drive else "Mémoire interne"); time.sleep(4); shot("dossiers")
need("dossiers montrés, sans ceux du système", bool(find("Films")) and not find("LOST.DIR") and not find("Android", True))
tap("›  Films", True); time.sleep(3); shot("dans-films")
tap("Nouveau dossier"); time.sleep(2); sh("input text 'Mes%sIPTV'"); time.sleep(1); shot("nouveau-dossier")
if not tap("Créer", True): key("KEYCODE_BACK"); time.sleep(1); tap("Créer", True)
time.sleep(4); shot("dossier-cree")
need("nouveau dossier ouvert", bool(find("Mes IPTV")))
tap("Enregistrer dans ce dossier"); time.sleep(4); shot("choisi")
F = top + "/Films/Mes\\ IPTV"
if drive:
    need("propose de déplacer l'ancien", bool(find("Déplacer aussi")))
    tap("Déplacer", True); time.sleep(12)
    need("ancien déplacé", "20261" in sh("ls " + F) and "20261" not in sh("ls " + R))
tap("Accueil", True); time.sleep(3)
edit = next((n for n in nodes() if n.get("class") == "android.widget.EditText"), None)
if edit: search(re.sub(r" \(.*", "", film), "recherche-film")
if tap(film, True): 
    time.sleep(8); tap("Enregistrer"); time.sleep(25); shot("enregistre")
made = sh("ls -l %s %s/*" % (F, F)); print(made)
need("enregistré dans le dossier choisi", any(l.startswith("d") and time.strftime("%Y") in l and not "20261201-101010" in l for l in made.splitlines()) and "video-" in made)
need("fichier de l'utilisateur intact", "travail.tmp" in sh("ls %s/Films" % top))
sh("am force-stop " + P); sh("am start -W -n %s/.MainActivity --ez recordings true" % P); time.sleep(10); tap("Fermer", True) if api < 30 else None; time.sleep(2); shot("enregistrements")
need("les enregistrements restent visibles", bool(find("Mes IPTV")))
tap("Accueil", True); time.sleep(2)
sh("am force-stop " + P); sh("am start -W -n %s/.MainActivity" % P); time.sleep(15); shot("relance")
print(sh("dumpsys meminfo %s | grep -E 'TOTAL|Java Heap|Native Heap|Graphics'" % P))
report = own("cat files/crash.txt 2>/dev/null")
print(report)
# Before Android 11 the system does not say that the stop above was asked for.
if api >= 30: need("aucune erreur enregistrée", not report.strip())
sys.exit(1 if bad else 0)
