"""Which devices, and how much of the trial, from the message of the commit: "[appareils tv] [parcours dossier,menage]", or "[complet]".
Without anything: the three devices, short run. Writes the matrix for GitHub Actions."""
import json, os, re
ALL = [
    {"court": "tv", "nom": "tv-android11", "genre": "tv", "image": "system-images;android-30;android-tv;x86", "appareil": "tv_1080p"},
    {"court": "tel14", "nom": "telephone-android14", "genre": "phone", "image": "system-images;android-34;google_apis;x86_64", "appareil": "pixel_5"},
    {"court": "tel7", "nom": "telephone-android7", "genre": "phone", "image": "system-images;android-24;google_apis;x86_64", "appareil": "Nexus 5"},
]
m = os.environ.get("MESSAGE", "")
def words(name):
    f = re.search(r"\[%s ([a-z0-9, ]+)\]" % name, m)
    return re.findall(r"[a-z0-9]+", f.group(1)) if f else []
devices = words("appareils")
unknown = set(devices) - {d["court"] for d in ALL}
if unknown: raise SystemExit("Appareil inconnu : %s" % unknown)
parts = "complet" if "[complet]" in m else " ".join(words("parcours")) or "court"
out = "matrice=" + json.dumps({"include": [dict(d, parcours=parts) for d in ALL if not devices or d["court"] in devices]})
print(out)
if "GITHUB_OUTPUT" in os.environ: open(os.environ["GITHUB_OUTPUT"], "a").write(out + "\n")
