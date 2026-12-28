#!/bin/bash
# Stops a bad release: check-release.sh <apk> [build number of the latest release]
set -euo pipefail
cd "$(dirname "$0")/.."
APK=$1; LAST=${2:-0}
WANT=$(cat signing-cert.sha256); GOT=$(apksigner verify --print-certs "$APK" 2>/dev/null | sed -nE 's/^Signer #1 certificate SHA-256 digest: //p')
CODE=$(sed -nE 's/.*"code":([0-9]+).*/\1/p' version.json); IN=$(aapt dump badging "$APK" | sed -nE "s/^package: .*versionCode='([0-9]+)'.*/\1/p")
[ "$GOT" = "$WANT" ] || { echo "::error::Mauvaise clé de signature : les téléphones refuseraient cette mise à jour."; exit 1; }
[ "$CODE" = "$IN" ] || { echo "::error::L'APK contient le numéro $IN et version.json $CODE."; exit 1; }
[ "$CODE" -gt "$LAST" ] || { echo "::error::Augmente \"code\" dans version.json : $CODE n'est pas plus grand que $LAST, déjà publié."; exit 1; }
echo "Version $CODE prête (dernière publiée : $LAST)."
