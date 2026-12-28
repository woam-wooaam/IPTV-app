#!/bin/bash
# Decodes AC3, E-AC3, DTS, TrueHD and MP2 with each compiled library and compares the result with ffmpeg.
cd "$(dirname "$0")"; W=${1:-/tmp/nativetest}; mkdir -p $W; JDK=$(dirname $(dirname $(readlink -f $(which javac))))
SRC="-f lavfi -i sine=440:r=48000:d=5 -f lavfi -i sine=880:r=48000:d=5"
enc() { ffmpeg -v error -y $SRC -filter_complex "$1" -strict -2 -c:a $2 $3 -f $4 $W/$5.$4; ffmpeg -v error -y -i $W/$5.$4 -c copy -f framecrc - >/dev/null
  python3 - $W/$5.$4 $W/$5.pk <<'P'
import subprocess,sys,struct
s=subprocess.run(['ffprobe','-v','error','-show_entries','packet=pos,size','-of','csv=p=0',sys.argv[1]],capture_output=True,text=True).stdout.split()
d=open(sys.argv[1],'rb').read(); o=open(sys.argv[2],'wb')
for l in s:
    n,p=[int(x) for x in l.split(',')[:2]]; o.write(struct.pack('<I',n)+d[p:p+n])
P
}
S51="[0][1]join=inputs=2:channel_layout=5.1:map=0.0-FL|1.0-FR|0.0-FC|1.0-LFE|0.0-BL|1.0-BR"; SDTS="[0][1]join=inputs=2:channel_layout=5.1(side):map=0.0-FL|1.0-FR|0.0-FC|1.0-LFE|0.0-SL|1.0-SR"; S2="[0][1]join=inputs=2:channel_layout=stereo:map=0.0-FL|1.0-FR"
enc "$S51" ac3 "-b:a 448k" ac3 ac3; enc "$S51" eac3 "-b:a 384k" eac3 eac3; enc "$SDTS" dca "-b:a 1509k" dts dca; enc "$S2" truehd "" truehd truehd; enc "$S2" mp2 "-b:a 192k" mp2 mp3
one() { # abi cc runner
  $2 -shared -fPIC -o $W/shim-$1.so shim.c; $2 -I$JDK/include -I$JDK/include/linux -o $W/harness-$1 harness.c -ldl
  mkdir -p $W/$1; for l in c m log; do $2 -shared -fPIC -Wl,-soname,lib$l.so -Wl,--no-as-needed -o $W/$1/lib$l.so shim.c -lm; done
  for c in ac3 eac3 dca truehd mp3; do ( [ -z "$3" ] && export LD_LIBRARY_PATH=$W/$1; $3 ${3:+-E LD_LIBRARY_PATH=$W/$1} $W/harness-$1 ../../app/src/main/lib/$1/libffmpeg.so $c $W/$c.pk $W/$1/$c.pcm | sed "s/^/$1 /"; cmp -s $W/$1/$c.pcm $W/x86_64/$c.pcm && echo "   identique a x86_64" ); done; }
[ -n "$ONLY_REMUX" ] || { one x86_64 gcc ""; one arm64-v8a aarch64-linux-gnu-gcc "qemu-aarch64 -L /usr/aarch64-linux-gnu"; one armeabi-v7a arm-linux-gnueabi-gcc "qemu-arm -L /usr/arm-linux-gnueabi"; one x86 i686-linux-gnu-gcc "qemu-i386 -L /usr/i686-linux-gnu"; }
for c in ac3 eac3 dca truehd mp3; do n=$([ $c = truehd -o $c = mp3 ] && echo 2 || echo 6); echo "$c -> $(ffmpeg -hide_banner -f s16le -ar 48000 -ac $n -i $W/arm64-v8a/$c.pcm -af volumedetect -f null - 2>&1 | grep -oE '(mean|max)_volume.*' | tr '\n' ' ') duree $(( $(stat -c %s $W/arm64-v8a/$c.pcm) / 2 / n / 48 )) ms"; done
