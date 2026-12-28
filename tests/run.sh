#!/bin/bash
# Quick tests, after build.sh. RecorderTest needs ffmpeg media and server.py, see its header.
set -euo pipefail
cd "$(dirname "$0")/.."
C=$(cat build/last)/classes; T=$(mktemp -d)
javac -encoding UTF-8 -cp "$C" -d "$T" tests/*.java
for t in ParserTest "AuthTest $T/rec"; do java -Dstdout.encoding=UTF-8 -cp "$T:$C" $t | tee "$T/log"; ! grep -qi echec "$T/log"; done
