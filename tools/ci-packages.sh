#!/bin/bash
# Installs the build tools on GitHub's machines. A mirror that hangs is given up after two minutes and asked again.
set -u
P="openjdk-21-jdk-headless aapt apksigner zipalign zip android-sdk-platform-23 dalvik-exchange libasm-java android-framework-res libandroid-json-java $*"
O="-o Acquire::Retries=3 -o Acquire::http::Timeout=15 -o Acquire::https::Timeout=15 -o DPkg::Lock::Timeout=60"
for try in 1 2 3; do
  sudo timeout -k 5 90 apt-get $O update -q && sudo DEBIAN_FRONTEND=noninteractive timeout -k 5 150 apt-get $O install -yq --no-install-recommends $P && exit 0
  echo "Installation des outils : nouvel essai ($try)"; sudo dpkg --configure -a || true; sleep 3
done
exit 1
