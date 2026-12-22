#!/usr/bin/env bash
# Instala X-RTbox en el emulador, abre sus pantallas (extra "prueba") y saca capturas y los errores.
set -u
APK=xrt-out/X-RTbox.apk
OUT=xrt-out/capturas
mkdir -p "$OUT"
A() { timeout 90 adb "$@"; }
timeout 300 adb wait-for-device
A install -r -g "$APK" || { echo "No se instala"; exit 1; }
A logcat -c
foto() {   # foto <nombre> <prueba>
  if ! A get-state >/dev/null 2>&1; then echo "el emulador no responde: espero"; timeout 180 adb wait-for-device || true; sleep 20; fi
  A shell am start -S -W -n com.xrtbox.app/.MainActivity --es prueba "$2"
  sleep 6
  A exec-out screencap -p > "$OUT/$1.png"
  echo "captura $1: $(stat -c %s "$OUT/$1.png") bytes"
  A logcat -d -b crash >> "$OUT/errores.txt" 2>/dev/null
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
A logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt" "$OUT/errores.txt"; then
  grep -h -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" "$OUT/errores.txt" | head -80
  echo "::error::La app se ha cerrado sola"
  exit 1
fi
exit 0
