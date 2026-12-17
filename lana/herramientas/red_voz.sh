#!/usr/bin/env bash
# Descarga el oido neuronal de L.A.N.A: sherpa-onnx (Apache 2.0) y el modelo CAM++ de 3D-Speaker (VoxCeleb, Apache 2.0).
#  - librerias de Android (arm64-v8a y x86_64) -> app/src/main/jniLibs
#  - modelo -> app/src/main/assets/voz-campplus.onnx
#  - librerias de Linux para las pruebas -> build/red/linux
# No se suben al repositorio (.gitignore): se bajan en cada compilacion.
set -eu
RAIZ=$(cd "$(dirname "$0")/../.." && pwd)
APP=$RAIZ/lana/android/app/src/main
DEST=$RAIZ/build/red
mkdir -p "$DEST" && cd "$DEST"
BASE=https://github.com/k2-fsa/sherpa-onnx/releases/download
VER=""
for v in ${SHERPA_ONNX_VERSION:-} 1.13.8 1.13.7 1.13.6 1.13.5; do
  [ -n "$v" ] || continue
  if curl -fsSL --retry 3 -o android.tar.bz2 "$BASE/v$v/sherpa-onnx-v$v-android.tar.bz2" &&
     curl -fsSL --retry 3 -o linux.tar.bz2 "$BASE/v$v/sherpa-onnx-v$v-linux-x64-jni.tar.bz2"; then VER=$v; break; fi
  echo "sherpa-onnx v$v no esta, pruebo otra"
done
[ -n "$VER" ] || { echo "No encuentro sherpa-onnx"; exit 1; }
echo "sherpa-onnx v$VER"
rm -rf jniLibs sherpa-onnx-*-linux-x64-jni linux
tar xjf android.tar.bz2
tar xjf linux.tar.bz2
for abi in arm64-v8a x86_64; do
  mkdir -p "$APP/jniLibs/$abi"
  cp -v jniLibs/$abi/libsherpa-onnx-jni.so jniLibs/$abi/libonnxruntime.so "$APP/jniLibs/$abi/"
done
mkdir -p linux
find sherpa-onnx-v$VER-linux-x64-jni -name "*.so*" -exec cp -v {} linux/ \;
( cd linux && for f in libonnxruntime.so.*; do [ -e "$f" ] && [ ! -e libonnxruntime.so ] && ln -s "$f" libonnxruntime.so; done; true )
curl -fsSL --retry 3 -o modelo.onnx "$BASE/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
mkdir -p "$APP/assets"
cp -v modelo.onnx "$APP/assets/voz-campplus.onnx"
echo "$VER" > "$APP/assets/voz-version.txt"
ls -la "$APP/jniLibs"/* "$APP/assets" linux
