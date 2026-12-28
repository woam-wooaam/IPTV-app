set -e
cd "$(dirname "$0")/.."; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
SDK=/usr/lib/android-sdk/platforms/android-23/android.jar; ASM=/usr/share/java/asm.jar
mkdir -p build/tools build/api build/ann
javac -nowarn -cp $ASM -d build/tools tools/*.java
java -cp build/tools:$ASM AugmentJar $SDK build/android-plus.jar tools/api-additions.txt
rm -rf build/api/*; javac -nowarn -source 8 -target 8 -bootclasspath build/android-plus.jar -d build/api $(find apistubs -name '*.java') 2>&1 | grep -v -E "^warning|^[0-9]+ warn" || true
(cd build/api && zip -qr ../android-plus.jar .)
rm -rf build/ann/*; javac -nowarn -source 8 -target 8 -bootclasspath build/android-plus.jar -d build/ann $(find stubs -name '*.java') 2>&1 | grep -v -E "^warning|^[0-9]+ warn" || true
