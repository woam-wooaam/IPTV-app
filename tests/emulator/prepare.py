"""Makes a realistic playlist from the public catalogue, and a server for it. Usage: prepare.py catalogue.txt.gz folder"""
import gzip, json, random, sys, time
rows = []
with gzip.open(sys.argv[1], "rt", encoding="utf-8") as f:
    for l in f:
        p = l.rstrip("\n").split("\t")
        if len(p) > 6 and p[2] != "0": rows.append((int(p[6]), p[0], p[1], int(p[2]), p[4]))
rows.sort(reverse=True)
random.seed(4)
films, series, seen = [], [], set()
for links, kind, title, year, lang in rows:
    if (kind, title) in seen or len(title) < 4: continue
    seen.add((kind, title))
    (films if kind == "f" else series).append((title.title(), year, lang))
films = films[:700] + [f for f in films if f[2] == "fr"][:250] + [f for f in films if f[1] >= 2025][:80]
out, n = ["#EXTM3U"], 0
base = "http://10.0.2.2:8000/"
def add(name, group, path, logo=""):
    out.append('#EXTINF:-1 group-title="%s"%s,%s' % (group, ' tvg-logo="%s"' % logo if logo else "", name))
    out.append(base + path)
for i in range(12): add("FR - Chaine %d" % i, "FR | GENERAL", "live/u/p/%d.ts" % i, base + "logo.png")
for title, year, lang in films:
    n += 1
    add("FR - %s (%d)" % (title, year), "FR | FILMS", "movie/u/p/%d.mp4" % n, base + "poster.png" if n % 5 == 0 else "")
    if n % 4 == 1:
        add("FR - %s (%d) [4K]" % (title, year), "FR | FILMS 4K", "movie/u/p/%d.mp4" % (100000 + n))
        add("%s (%d) VOSTFR" % (title, year), "FILMS VOSTFR", "movie/u/p/%d.mp4" % (200000 + n))
for k, (title, year, lang) in enumerate(series[:150]):
    for e in range(1, 4): add("FR - %s S01E%02d" % (title, e), "FR | SERIES", "series/u/p/%d.mp4" % (300000 + k * 10 + e))
folder = sys.argv[2]
open(folder + "/list.m3u", "w", encoding="utf-8").write("\n".join(out) + "\n")
first = films[0]
json.dump([{"url": base + "movie/u/p/1.mp4", "name": "FR - %s (%d)" % first[:2], "logo": "", "show": "", "agent": "", "referrer": "", "type": 1, "list": "1", "country": "FR", "position": 200000, "duration": 600000}], open(folder + "/history.json", "w"))
lists = json.dumps([{"id": "1", "name": "Essai", "url": base + "list.m3u", "updated": int(time.time() * 1000), "user": "", "password": ""}]).replace("&", "&amp;").replace('"', "&quot;")
open(folder + "/app.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n<string name=\"playlists\">%s</string>\n<string name=\"active\">1</string>\n</map>\n" % lists)
print(len(films), "films")
