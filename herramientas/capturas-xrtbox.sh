#!/usr/bin/env bash
# Instala X-RTbox en el emulador, abre sus pantallas (extra "prueba") y saca capturas y los errores.
# La app se abre una sola vez; las demas pantallas le llegan como intents nuevos (es singleTask).
set -u
APK=xrt-out/X-RTbox.apk
OUT=xrt-out/capturas
mkdir -p "$OUT"
A() { timeout 60 adb "$@"; }
timeout 300 adb wait-for-device
A shell settings put global window_animation_scale 0 || true
A install -r "$APK" || { echo "No se instala"; exit 1; }
A logcat -c
VIVO=1
foto() {   # foto <nombre> <prueba> [-S]
  [ "$VIVO" = 1 ] || return 0
  echo "== $(date +%T) abro $2"
  A shell am start ${3:-} -W -n com.xrtbox.app/.MainActivity --es prueba "$2" || true
  sleep 4
  if ! A exec-out screencap -p > "$OUT/$1.png"; then echo "::warning::el emulador se ha caído en $2"; VIVO=0; return 0; fi
  echo "captura $1: $(stat -c %s "$OUT/$1.png") bytes"
}
foto 1-inicio inicio -S
foto 2-almacen almacen
foto 3-terminal-wroom almacen:wroom
foto 4-menu-c6 almacen:c6
foto 5-menu-32e almacen:32e
foto 6-terminal-c6 terminal:c6
foto 7-enlazar enlazar
foto 8-enlazar-c6 enlazar:c6
foto 9-osciloscopio-c6 osc:c6
[ "$VIVO" = 1 ] || exit 0
A logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  grep -h -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -80
  echo "::error::La app se ha cerrado sola"
  exit 1
fi
exit 0
