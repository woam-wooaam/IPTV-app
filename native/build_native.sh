#!/bin/bash
# Builds libffmpeg.so (software audio decoders and MP4 conversion) for the four Android ABIs, without the NDK.
#   build_native.sh <FFmpeg checkout, release/4.2> <bionic checkout>
# Packages: clang lld llvm make libclang-rt-18-dev libgcc-13-dev-armel-cross openjdk-21-jdk-headless
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); FF=$(cd "$1" && pwd); BIONIC=$(cd "$2" && pwd)
WORK=${WORK:-$HERE/../build/native6}; mkdir -p $WORK; WORK=$(cd $WORK && pwd)
JDK=$(dirname $(dirname $(readlink -f $(which javac))))
mkdir -p $WORK/inc/android; cp $JDK/include/jni.h $JDK/include/linux/jni_md.h $WORK/inc/
cat > $WORK/inc/android/log.h <<'H'
#pragma once
#ifdef __cplusplus
extern "C"
#endif
int __android_log_print(int prio, const char *tag, const char *fmt, ...);
enum { ANDROID_LOG_ERROR = 6 };
H
declare -A A2=([arm64-v8a]=arm64 [armeabi-v7a]=arm [x86_64]=x86_64 [x86]=x86)
abi() { # abi triple uapi configure-arch cpu cflags builtins
  local A=$1 T=$2 U=$3 ARCH=$4 CPU=$5 CF=$6 RT=$7 B=$WORK/$1; mkdir -p $B/stub $HERE/../app/src/main/lib/$A
  local C="--target=$T -fPIC -O2 -fno-omit-frame-pointer $CF -nostdlibinc -D__ANDROID_API__=24 -D_FORTIFY_SOURCE=0 -Wno-everything -isystem $BIONIC/libc/include -isystem $BIONIC/libc/kernel/uapi -isystem $BIONIC/libc/kernel/android/uapi -isystem $BIONIC/libc/kernel/uapi/asm-$U"
  # Libraries with the names Android 7 really exports: a missing function fails the build, not the app.
  python3 $HERE/stubs.py $BIONIC/libc/libc.map.txt ${A2[$A]} > $B/stub/c.c; python3 $HERE/stubs.py $BIONIC/libm/libm.map.txt ${A2[$A]} > $B/stub/m.c
  echo 'void __android_log_print(void){}' > $B/stub/log.c
  for l in c m log; do clang --target=$T -nostdlib -shared -fPIC -ffreestanding -fno-builtin -w -fuse-ld=lld -Wl,-soname,lib$l.so -o $B/stub/lib$l.so $B/stub/$l.c; done
  local L="--target=$T -nostdlib -fuse-ld=lld -L$B/stub -Wl,-z,defs"
  (cd $B; [ -f config.h ] || $FF/configure --enable-cross-compile --target-os=android --arch=$ARCH $CPU --cc="clang" --cxx=clang++ --ld=clang --ar=llvm-ar --ranlib=llvm-ranlib --nm=llvm-nm --strip=llvm-strip \
      --extra-cflags="$C" --extra-ldflags="$L" --extra-libs="-lc -lm" --pkg-config=false --disable-asm --enable-static --disable-shared --enable-pic --disable-doc --disable-programs --disable-everything \
      --disable-avdevice --disable-swscale --disable-postproc --disable-avfilter --disable-avresample --disable-network --disable-pthreads --enable-small --disable-autodetect --disable-debug --enable-swresample \
      --enable-decoder=ac3 --enable-decoder=eac3 --enable-decoder=dca --enable-decoder=truehd --enable-decoder=mlp --enable-decoder=mp3 \
      --enable-protocol=file --enable-demuxer=hls --enable-demuxer=mpegts --enable-demuxer=mov --enable-demuxer=matroska --enable-demuxer=aac --enable-demuxer=ac3 --enable-muxer=mp4 \
      --enable-parser=h264 --enable-parser=hevc --enable-parser=mpegvideo --enable-parser=mpeg4video --enable-parser=aac --enable-parser=ac3 --enable-parser=mpegaudio --enable-parser=dca \
      --enable-bsf=aac_adtstoasc --enable-bsf=extract_extradata > configure.log 2>&1 || { tail -20 configure.log ffbuild/config.log; exit 1; }
   make -j$(nproc) > make.log 2>&1 || { grep -m5 -B2 -A5 error: make.log; exit 1; }
   clang++ $C -I$WORK/inc -I. -I$FF -std=c++11 -fno-exceptions -fno-rtti -c $HERE/jni/ffmpeg_jni.cc -o jni.o
   clang $C -I$WORK/inc -I. -I$FF -c $HERE/jni/remux.c -o remux.o
   clang $C -I$WORK/inc -I. -I$FF -c $HERE/jni/compress.c -o compress.o
   clang $C -fno-omit-frame-pointer -I$WORK/inc -c $HERE/jni/guard.c -o guard.o
   clang --target=$T $CF -nostdlib -shared -fuse-ld=lld -Wl,-soname,libffmpeg.so -Wl,-Bsymbolic -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack -Wl,--hash-style=both -Wl,--exclude-libs,ALL -Wl,-s \
     -L stub -o libffmpeg.so jni.o remux.o compress.o guard.o -Wl,--start-group libavformat/libavformat.a libavcodec/libavcodec.a libswresample/libswresample.a libavutil/libavutil.a -Wl,--end-group $RT -Wl,--no-as-needed -lc -lm -llog -Wl,-z,defs)
  cp $B/libffmpeg.so $HERE/../app/src/main/lib/$A/libffmpeg.so
  echo "$A $(stat -c %s $B/libffmpeg.so) octets"
}
RTX=$(clang -print-resource-dir)/lib/linux
abi arm64-v8a aarch64-linux-android24 arm64 aarch64 --cpu=armv8-a "" ""
abi armeabi-v7a armv7a-linux-androideabi24 arm arm --cpu=armv7-a "-mfloat-abi=softfp -mfpu=vfpv3-d16 -marm" "/usr/lib/gcc-cross/arm-linux-gnueabi/13/libgcc.a"
abi x86_64 x86_64-linux-android24 x86 x86_64 --cpu=x86-64 "" "$RTX/libclang_rt.builtins-x86_64.a"
abi x86 i686-linux-android24 x86 x86 --cpu=i686 "-mstackrealign" "$RTX/libclang_rt.builtins-i386.a"
