#!/bin/bash
# Quick tests, after build.sh (package libandroid-json-java). RecorderTest needs ffmpeg media and server.py, see its header.
set -euo pipefail
cd "$(dirname "$0")/.."
C=$(cat build/last)/classes; T=$(mktemp -d)
javac -encoding UTF-8 -cp "$C" -d "$T" tests/*.java tests/fr/moniptv/core/*.java
J=/usr/share/java/com.android.json.jar
for t in ParserTest fr.moniptv.core.ShrinkTest fr.moniptv.core.OwnTest "AuthTest $T/rec" "DetailsTest $T/details" "CacheTest $T/cache" "HistoryTest $T/history.json" "ShareTest $T/share.bin" "fr.moniptv.core.LinkTest $(mktemp -d)" "fr.moniptv.core.ResumeTest $(mktemp -d)"; do java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$T:$C:$J" $t | tee "$T/log"; ! grep -qi echec "$T/log"; done
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -Xmx40m -cp "$T:$C:$J" BigSeriesTest "$T/big" | tee "$T/log"; ! grep -qi echec "$T/log"
(ulimit -f 1000; java -XX:-UsePerfData -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$T:$C:$J" fr.moniptv.core.TooLargeTest "$(mktemp -d)") > "$T/log2" 2>&1 || true; grep -v "^Picked" "$T/log2"; grep -q "tests OK" "$T/log2"
# The real recording service on stand-ins for Android.
S=$(mktemp -d); javac -encoding UTF-8 -Xlint:none -implicit:class -sourcepath tests/fake:tests/service:app/src/main/java -cp "$J" -d "$S" tests/service/QueueTest.java
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$S:$J" fr.moniptv.QueueTest "$(mktemp -d)" | tee "$T/log"; ! grep -qi echec "$T/log"
javac -encoding UTF-8 -Xlint:none -implicit:class -sourcepath tests/fake:tests/service:app/src/main/java -cp "$J" -d "$S" tests/service/SorterTest.java
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$S:$J" fr.moniptv.SorterTest "$(mktemp -d)" | tee "$T/log"; ! grep -qi echec "$T/log"
