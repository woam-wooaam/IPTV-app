"""Prints a C file defining every symbol that Android API 24 exports: stubs.py <map.txt> <arch: arm arm64 x86 x86_64>"""
import re, sys
arch = sys.argv[2]; arches = {'arm', 'arm64', 'x86', 'x86_64', 'riscv64'}
seen = set(); skip = False
for l in open(sys.argv[1]):
    m = re.match(r'^(\S+) \{(.*)$', l)
    if m: skip = 'PRIVATE' in m[1] or 'PLATFORM' in m[1] or 'DEPRECATED' in m[1]; continue
    m = re.match(r'^\s+([A-Za-z_]\w*);\s*(?:#(.*))?$', l)
    if not m or skip or m[1] in seen: continue
    tags = (m[2] or '').split()
    if {'apex', 'llndk', 'systemapi', 'platform-only', 'future'} & set(tags): continue
    only = arches & set(tags)
    if only and arch not in only: continue
    since = 1
    for t in tags:
        k = re.match(r'introduced(?:-(\w+))?=(\w+)', t)
        if k and k[1] in (None, arch): since = int(k[2]) if k[2].isdigit() else 99
    if since > 24: continue
    seen.add(m[1])
    print(f'{"char" if "var" in tags else "void"} {m[1]}{"[8]" if "var" in tags else "(void){}"}' + (';' if 'var' in tags else ''))
