#!/bin/bash
# Converts recordings made by RecorderTest with each library, after run.sh: remux.sh <run.sh work folder> <RecorderTest folder>
cd "$(dirname "$0")"; W=$1; R=$2; L=$(realpath ../../app/src/main/lib); JDK=$(dirname $(dirname $(readlink -f $(which javac))))
packets() { ffprobe -v error -allowed_extensions ALL -count_packets -show_entries stream=codec_type,nb_read_packets -of csv=p=0 $1 2>/dev/null || ffprobe -v error -count_packets -show_entries stream=codec_type,nb_read_packets -of csv=p=0 $1; }
one() { # abi cc runner
  $2 -I$JDK/include -I$JDK/include/linux -o $W/rx-$1 remux_harness.c -ldl
  for t in r0/index.m3u8 r1/index.m3u8 r3/index.m3u8 r4/index.m3u8 r6/video-001.ts; do o=$W/$1-$(dirname $t).mp4
    r=$( ([ -z "$3" ] && export LD_LIBRARY_PATH=$W/$1; $3 ${3:+-E LD_LIBRARY_PATH=$W/$1} $W/rx-$1 $L/$1/libffmpeg.so $R/$t $o 2>/dev/null) | tail -1)
    [ $1 = x86_64 ] && echo "$t : $r -> $(ffprobe -v error -show_entries stream=codec_name,width,height,channels,sample_rate,duration -of csv=p=0 $o 2>&1 | tr '\n' ' ') erreurs $(ffmpeg -v error -i $o -f null - 2>&1 | wc -l), images et sons : source $(packets $R/$t | sort -u | tr '\n' ' ') MP4 $(packets $o | sort -u | tr '\n' ' ')" || echo "$1 $t : $r $(cmp $o $W/x86_64-$(dirname $t).mp4 && echo identique)"; done; }
one x86_64 gcc ""; one arm64-v8a aarch64-linux-gnu-gcc "qemu-aarch64 -L /usr/aarch64-linux-gnu"; one armeabi-v7a arm-linux-gnueabi-gcc "qemu-arm -L /usr/arm-linux-gnueabi"; one x86 i686-linux-gnu-gcc "qemu-i386 -L /usr/i686-linux-gnu"
