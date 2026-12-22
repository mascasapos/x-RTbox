#!/usr/bin/env bash
# Instala X-RTbox en el emulador, abre sus pantallas (extra "prueba") y saca capturas y los errores.
set -u
APK=xrt-out/X-RTbox.apk
OUT=xrt-out/capturas
mkdir -p "$OUT"
adb wait-for-device
adb install -r -g "$APK" || { echo "No se instala"; exit 1; }
adb logcat -c
foto() {   # foto <nombre> <prueba>
  adb shell am start -S -W -n com.xrtbox.app/.MainActivity --es prueba "$2"
  sleep 5
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "captura $1: $(stat -c %s "$OUT/$1.png") bytes"
}
foto 1-inicio inicio
foto 2-enlazar enlazar
foto 3-enlazar-c6 enlazar:c6
foto 4-almacen almacen
foto 5-terminal-wroom almacen:wroom
foto 6-menu-c6 almacen:c6
foto 7-menu-32e almacen:32e
foto 8-terminal-c6 terminal:c6
foto 9-osciloscopio-c6 osc:c6
adb logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  echo "::error::La app se ha cerrado sola"
  exit 1
fi
exit 0
