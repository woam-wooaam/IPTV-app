#!/bin/bash
# Builds MonIPTV.apk with the Android tools packaged by Ubuntu/Debian:
#   apt install openjdk-21-jdk-headless aapt apksigner zipalign zip android-sdk-platform-23 dalvik-exchange libasm-java android-framework-res
set -euo pipefail
cd "$(dirname "$0")"; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
ASM=/usr/share/java/asm.jar; FRAMEWORK=/usr/share/android-framework-res/framework-res.apk
OUT=build/$(date +%s); mkdir -p $OUT/{gen,classes,dex}
# Identity card: "code" must grow with every published version.
VERSION_CODE=$(sed -nE 's/.*"code":([0-9]+).*/\1/p' version.json); VERSION_NAME=$(sed -nE 's/.*"version":"([^"]+)".*/\1/p' version.json)
bash tools/mkplatform.sh
aapt package -f -m -J $OUT/gen -F $OUT/app.apk -M app/src/main/AndroidManifest.xml -S app/src/main/res -I $FRAMEWORK \
  --min-sdk-version 24 --target-sdk-version 34 --version-code $VERSION_CODE --version-name $VERSION_NAME -0 arsc -0 png
find exoplayer app/src/main/java $OUT/gen -name '*.java' ! -name package-info.java > $OUT/sources.txt
javac -nowarn -encoding UTF-8 -g:source,lines -source 8 -target 8 -bootclasspath build/android-plus.jar -cp build/ann -d $OUT/classes @$OUT/sources.txt > $OUT/javac.log 2>&1 \
  || { grep -vE '^(warning|Note|Picked)' $OUT/javac.log; echo "Compilation interrompue."; exit 1; }
java -cp build/tools:$ASM Delambda $OUT/classes
dalvik-exchange --dex --min-sdk-version=24 --output=$OUT/dex/classes.dex $OUT/classes
(cd $OUT/dex && zip -q ../app.apk classes.dex)
(cd app/src/main && zip -qr ../../../$OUT/app.apk lib)
zipalign -f 4 $OUT/app.apk $OUT/aligned.apk
# The key never goes into the repository. KEYSTORE points to it; without one, a throwaway key is made for tests.
KEYSTORE=${KEYSTORE:-signing.keystore}
if [ ! -f "$KEYSTORE" ]; then KEYSTORE=$OUT/test.keystore; echo "ATTENTION : clé de test, cet APK ne pourra pas mettre à jour l'appli publiée"; keytool -genkeypair -keystore "$KEYSTORE" -storepass moniptv -keypass moniptv -alias app -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=Mon IPTV" 2>/dev/null; fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:moniptv --key-pass pass:moniptv --out MonIPTV.apk $OUT/aligned.apk
apksigner verify --verbose --min-sdk-version 24 MonIPTV.apk | grep -E "Verified|v[123] scheme"
echo $OUT > build/last
