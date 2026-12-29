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
        if t == text or not exact and text.lower() in t.lower():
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
sh("am force-stop " + P); sh("am start -W -n %s/.MainActivity" % P); time.sleep(15); shot("relance")
print(sh("dumpsys meminfo %s | grep -E 'TOTAL|Java Heap|Native Heap|Graphics'" % P))
report = own("cat files/crash.txt 2>/dev/null")
print(report)
# Before Android 11 the system does not say that the stop above was asked for.
if api >= 30: need("aucune erreur enregistrée", not report.strip())
sys.exit(1 if bad else 0)
