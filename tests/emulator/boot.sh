#!/bin/bash
# Starts the emulator "essai" and waits until it answers; it sometimes does not start: three tries.
set -u
LOG="$1"
adb kill-server >/dev/null 2>&1
# Made beforehand: otherwise the emulator may start before the key exists, and refuses every order.
mkdir -p "$HOME/.android"; [ -f "$HOME/.android/adbkey" ] || adb keygen "$HOME/.android/adbkey"
adb start-server
for try in 1 2 3; do
  nohup emulator -avd essai -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -gpu swiftshader_indirect -memory 3072 -cores 3 >> "$LOG" 2>&1 &
  for i in $(seq 60); do
    if [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && timeout 10 adb shell pm path android >/dev/null 2>&1; then
      echo "Android $(adb shell getprop ro.build.version.release), essai $try"; exit 0
    fi
    sleep 3
  done
  echo "Démarrage $try sans réponse : $(adb devices | tail -n +2 | tr '\n' ' ')"
  pkill -9 -f qemu-system; pkill -9 -f 'emulator -avd'; sleep 3
  rm -f "${ANDROID_AVD_HOME:-$HOME/.android/avd}"/essai.avd/*.lock; adb kill-server; adb start-server
done
exit 1
