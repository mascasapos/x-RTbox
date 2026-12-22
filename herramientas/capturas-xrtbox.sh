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
  echo "== abro $2"
  A shell log -t PRUEBA "abro $2"
  A shell am start -S -W -n com.xrtbox.app/.MainActivity --es prueba "$2"
  sleep 6
  A exec-out screencap -p > "$OUT/$1.png"
  echo "captura $1: $(stat -c %s "$OUT/$1.png") bytes"
  A logcat -d -b crash >> "$OUT/errores.txt" 2>/dev/null
}
foto 1-inicio inicio
foto 2-menu-c6 almacen:c6
foto 3-menu-32e almacen:32e
foto 4-terminal-wroom almacen:wroom
foto 5-terminal-c6 terminal:c6
foto 6-osciloscopio-c6 osc:c6
foto 7-enlazar enlazar
foto 8-enlazar-c6 enlazar:c6
foto 9-almacen almacen
A logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt" "$OUT/errores.txt"; then
  grep -h -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" "$OUT/errores.txt" | head -80
  echo "::error::La app se ha cerrado sola"
  exit 1
fi
exit 0
