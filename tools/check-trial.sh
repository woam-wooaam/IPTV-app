#!/bin/bash
# Refuses to publish an application that has not passed its trial on every device.
set -u
cd "$(dirname "$0")/.."
WANT=$(bash tools/trial-hash.sh); bad=0
for d in tv-android11 telephone-android14 telephone-android7; do
  R=""
  git fetch -q --depth 1 origin "refs/heads/captures/$d" && R=$(git show FETCH_HEAD:resultat.txt 2>/dev/null)
  if [ "$(echo "$R" | sed -n 1p)" = "$WANT" ] && [ "$(echo "$R" | sed -n 2p)" = ok ]; then echo "$d : essai réussi ($(echo "$R" | sed -n 3p))"
  else echo "$d : pas d'essai réussi pour ce contenu ($(echo "$R" | sed -n 2,3p | tr '\n' ' '))"; bad=1; fi
done
[ $bad = 0 ] || { echo "Publication refusée : pousse d'abord ce contenu sur une branche essai/…" >&2; exit 1; }
