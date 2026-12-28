#!/bin/bash
# Sounds as real streams send them: format changes, restarts, damaged packets. After run.sh: stress.sh <run.sh work folder>
cd "$(dirname "$0")"; W=$1; X=$W/snd; mkdir -p $X; L=$(realpath ../../app/src/main/lib); JDK=$(dirname $(dirname $(readlink -f $(which javac)))); I="-I$JDK/include -I$JDK/include/linux"
mk() { ffmpeg -v error -y -f lavfi -i "sine=440:r=$5:d=2" -af "aformat=channel_layouts=$3" -c:a $1 -strict -2 -f $2 $X/$4.$2; python3 - $X/$4.$2 $X/$4.pk <<'P'
import subprocess,sys,struct
s=subprocess.run(['ffprobe','-v','error','-show_entries','packet=pos,size','-of','csv=p=0',sys.argv[1]],capture_output=True,text=True).stdout.split()
d=open(sys.argv[1],'rb').read(); o=open(sys.argv[2],'wb')
for l in s:
    n,p=[int(x) for x in l.split(',')[:2]]; o.write(struct.pack('<I',n)+d[p:p+n])
P
}
mk eac3 eac3 5.1 e6 48000; mk eac3 eac3 stereo e2 48000; mk ac3 ac3 5.1 a6 48000; mk ac3 ac3 stereo a2 48000; mk ac3 ac3 mono a1 44100; mk mp2 mp2 stereo m2 48000; mk mp2 mp2 mono m1 32000; mk dca dts "5.1(side)" d6 48000; mk dca dts stereo d2 44100; mk truehd truehd 5.1 t6 48000; mk truehd truehd stereo t2 48000
(cd $X; cat e6.pk e2.pk e6.pk > e626.pk; cat e2.pk e6.pk > e26.pk; cat a6.pk a2.pk a1.pk a6.pk > a6216.pk; cat a2.pk a6.pk > a26.pk; cat m2.pk m1.pk m2.pk > m212.pk; cat m1.pk m2.pk > m12.pk; cat d6.pk d2.pk d6.pk > d626.pk; cat t6.pk t2.pk t6.pk > t626.pk)
one() { # abi cc runner
  $2 $I -o $W/h2-$1 harness.c -ldl; bad=0; n=0
  for t in "eac3 e626" "eac3 e26" "ac3 a6216" "ac3 a26" "mp3 m212" "mp3 m12" "dca d626" "truehd t626" "ac3 e626" "eac3 a6216"; do for o in "0 0 65536" "25 0 65536" "0 3 65536" "40 20 65536" "0 0 3000"; do set -- $1 "$2" "$3" $t $o
    r=$( ([ -z "$3" ] && export LD_LIBRARY_PATH=$W/$1; $3 ${3:+-E LD_LIBRARY_PATH=$W/$1} $W/h2-$1 $L/$1/libffmpeg.so $4 $X/$5.pk $W/o-$1.pcm $6 $7 $8) 2>/dev/null | grep "packets"); n=$((n+1)); [ -n "$r" ] || { bad=$((bad+1)); echo "  PLANTAGE $1 $t $o"; }; [ "$o" = "0 0 65536" ] && [ $1 = arm64-v8a ] && echo "  $t: $r"; done; done; echo "$1 : $n essais, $bad plantages"; }
one arm64-v8a aarch64-linux-gnu-gcc "qemu-aarch64 -L /usr/aarch64-linux-gnu"; one x86_64 gcc ""; one armeabi-v7a arm-linux-gnueabi-gcc "qemu-arm -L /usr/arm-linux-gnueabi"; one x86 i686-linux-gnu-gcc "qemu-i386 -L /usr/i686-linux-gnu"
