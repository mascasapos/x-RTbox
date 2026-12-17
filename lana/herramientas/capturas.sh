#!/usr/bin/env bash
# Instala L.A.N.A en el emulador, abre sus pantallas y saca capturas (y los errores, si los hay).
set -u
APK=lana-out/LANA.apk
OUT=lana-out/capturas
mkdir -p "$OUT"
adb wait-for-device
adb shell settings put global window_animation_scale 0 || true
adb install -r "$APK" || { echo "No se instala"; exit 1; }
adb logcat -c
foto() {   # foto <nombre> [demo]
  if [ -n "${2:-}" ]; then adb shell am start -S -W -n com.lana.asistente/.MainActivity --es demo "$2"; else adb shell am start -S -W -n com.lana.asistente/.MainActivity; fi
  sleep 6
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "captura $1: $(stat -c %s "$OUT/$1.png") bytes"
}
foto 1-arranque
foto 2-conversacion conversacion
foto 3-accesos accesos
foto 4-ajustes ajustes
# escribir algo sin clave: tiene que pedir el acceso a Claude sin cerrarse
adb shell am start -S -W -n com.lana.asistente/.MainActivity
sleep 4
adb shell input tap 300 2200 || true
adb shell input text "hola%slana" || true
adb shell input keyevent 66 || true
sleep 3
adb exec-out screencap -p > "$OUT/5-sin-clave.png"
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: Process: com.lana" "$OUT/logcat.txt" > "$OUT/errores.txt"; then
  echo "::error::L.A.N.A se ha cerrado en el emulador"
  grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "Sin cierres" > "$OUT/errores.txt"
pidof_lana=$(adb shell pidof com.lana.asistente || true)
echo "L.A.N.A sigue viva: pid ${pidof_lana:-ninguno}"
