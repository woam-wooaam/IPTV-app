#!/bin/bash
# One text for everything that goes into the APK, except the version: a trial counts for this content and no other.
cd "$(dirname "$0")/.." && for f in app apistubs exoplayer stubs native build.sh tools/Delambda.java tools/api-additions.txt; do git rev-parse "HEAD:$f" 2>/dev/null || echo "absent $f"; done | sha256sum | cut -c1-40
