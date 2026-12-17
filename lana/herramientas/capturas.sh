#!/usr/bin/env bash
# Instala L.A.N.A en el emulador, abre sus pantallas y saca capturas (y los errores, si los hay).
set -u
FALLOS=0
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
# sin ninguna IA: lo sencillo lo contesta el movil; lo complicado pide unirse a Groq (sin cerrarse)
escribe() { adb shell input tap 300 2200 || true; adb shell input text "$1" || true; adb shell input keyevent 66 || true; }
adb shell am start -S -W -n com.lana.asistente/.MainActivity
sleep 4
escribe "que%shora%ses"
sleep 3
adb exec-out screencap -p > "$OUT/5-sin-ia.png"
adb shell input keyevent 4 || true
sleep 1
escribe "explicame%spor%sque%sel%scielo%ses%sazul"
sleep 5
adb exec-out screencap -p > "$OUT/5b-pide-groq.png"
adb logcat -d -s LANA-voz:I | grep "responde:" | tee "$OUT/cerebro.txt"
grep -q "responde: dice" "$OUT/cerebro.txt" || { echo "::error::El cerebro sin IA no ha contestado"; FALLOS=1; }
grep -q "responde: complicado" "$OUT/cerebro.txt" || { echo "::error::Lo complicado no ha ido a la IA"; FALLOS=1; }
adb shell input keyevent 4 || true

# --- modo conversacion: la burbuja 暴 (moneda de 1 euro), se arrastra y recuerda su sitio
posicion() { adb logcat -d -s LANA-voz:I | grep "burbuja en" | tail -1 | sed 's/.*burbuja en \([0-9]*\) \([0-9]*\).*/\1 \2/'; }
foto 6-charla charla
P1=$(posicion); echo "burbuja al abrir: $P1"
if [ -n "$P1" ]; then
  set -- $P1
  adb shell input swipe "$1" "$2" 260 820 900
  sleep 2
  adb exec-out screencap -p > "$OUT/7-burbuja-movida.png"
  P2=$(posicion); echo "burbuja movida: $P2"
  foto 8-burbuja-recordada charla
  P3=$(posicion); echo "burbuja al reabrir: $P3"
  echo "abrir: $P1 | movida: $P2 | reabrir: $P3" > "$OUT/burbuja.txt"
  set -- $P2 $P3
  if [ "$P1" = "$P2" ] || [ $(( ($1-$3)*($1-$3) + ($2-$4)*($2-$4) )) -gt 400 ]; then
    echo "::error::La burbuja no se ha movido o no recuerda su sitio ($P1 -> $P2 -> $P3)"; FALLOS=1
  fi
else
  echo "::error::No encuentro la burbuja"; FALLOS=1
fi
adb logcat -d -s LANA-voz:I | grep "diametro" | tail -1 >> "$OUT/burbuja.txt"

# --- protocolo de voz con voces reales de fichero: registro (dueno), dueno y otra persona
V=lana-out/voces/reales
if [ -f "$V/nicolas-reg1.wav" ]; then
  adb shell pm grant com.lana.asistente android.permission.RECORD_AUDIO || true
  D=/sdcard/Android/data/com.lana.asistente/files/voces
  adb shell mkdir -p "$D"
  for i in 1 2 3 4 5 6; do adb push "$V/nicolas-reg$i.wav" "$D/dueno-reg$i.wav" > /dev/null; done
  adb push "$V/nicolas-pru1.wav" "$D/dueno-pru.wav" > /dev/null
  adb push "$V/george-pru1.wav" "$D/intruso-pru.wav" > /dev/null
  adb shell ls -la "$D"
  adb shell am start -S -W -n com.lana.asistente/.MainActivity --es prueba_voz registro
  sleep 9
  adb exec-out screencap -p > "$OUT/9-registro.png"
  for k in $(seq 1 30); do adb logcat -d -s LANA-voz:I | grep -q "perfil creado" && break; sleep 2; done
  sleep 2
  adb exec-out screencap -p > "$OUT/10-registro-hecho.png"
  adb shell am start -S -W -n com.lana.asistente/.MainActivity --es prueba_voz dueno
  for k in $(seq 1 15); do adb logcat -d -s LANA-voz:I | grep -q "comprueba:" && break; sleep 1; done
  sleep 2
  adb exec-out screencap -p > "$OUT/11-dueno.png"
  N=$(adb logcat -d -s LANA-voz:I | grep -c "comprueba:")
  adb shell am start -S -W -n com.lana.asistente/.MainActivity --es prueba_voz intruso
  for k in $(seq 1 15); do [ "$(adb logcat -d -s LANA-voz:I | grep -c "comprueba:")" -gt "$N" ] && break; sleep 1; done
  sleep 2
  adb exec-out screencap -p > "$OUT/12-intruso.png"
  adb logcat -d -s LANA-voz:* LANA-oido:* > "$OUT/voz.txt"
  cat "$OUT/voz.txt" | grep -v "^-" | tail -40
  grep -q "perfil creado" "$OUT/voz.txt" || { echo "::error::El registro de voz no ha terminado"; FALLOS=1; }
  grep "comprueba:" "$OUT/voz.txt" | head -1 | grep -q "ACEPTA" || { echo "::error::No ha reconocido al dueno"; FALLOS=1; }
  grep "comprueba:" "$OUT/voz.txt" | sed -n 2p | grep -q "rechaza" || { echo "::error::Ha aceptado a otra persona"; FALLOS=1; }
  grep -q "oido neuronal listo" "$OUT/voz.txt" || echo "::warning::El oido neuronal no ha cargado en el emulador"
else
  echo "::warning::Sin voces de prueba"
fi

# --- burbuja flotante encima de otra app (Contactos o el escritorio; en el emulador no hay WhatsApp).
#     Ojo: los Ajustes del sistema esconden a proposito las burbujas de otras apps, por eso no se usan aqui.
if [ -f "$V/nicolas-reg1.wav" ]; then
  adb shell appops set com.lana.asistente SYSTEM_ALERT_WINDOW allow || true
  adb shell pm grant com.lana.asistente android.permission.POST_NOTIFICATIONS || true
  flotante() { adb logcat -d -s LANA-voz:I | grep "flotante en" | tail -1 | sed 's/.*flotante en \([0-9]*\) \([0-9]*\).*/\1 \2/'; }
  cuenta() { adb logcat -d -s LANA-voz:I | grep -c "$1"; }
  N0=$(cuenta "comprueba:"); T0=$(cuenta "burbuja: prueba terminada")
  otra_app() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.APP_CONTACTS > /dev/null 2>&1 || adb shell input keyevent 3; }
  adb shell am start -S -W -n com.lana.asistente/.MainActivity --es prueba_flotante dueno
  sleep 5
  otra_app
  sleep 4
  adb shell dumpsys window windows | grep -E "mCurrentFocus|mFocusedApp" | head -2 | tee "$OUT/delante.txt"
  adb exec-out screencap -p > "$OUT/13-flotante-sobre-otra-app.png"
  adb shell dumpsys activity services com.lana.asistente | grep -iE "Flotante|isForeground|foregroundServiceType|types=" | head -8 > "$OUT/servicio.txt"
  cat "$OUT/servicio.txt"
  F=$(flotante); echo "burbuja flotante: $F"
  if [ -n "$F" ]; then
    set -- $F
    adb shell input tap "$1" "$2"
    sleep 1
    adb shell dumpsys power | grep -iE "BrightnessOverrideFromWindowManager" > "$OUT/brillo.txt" || true
    cat "$OUT/brillo.txt"
    adb logcat -d -s LANA-voz:* LANA-oido:* | tail -6
    for k in $(seq 1 15); do [ "$(cuenta "burbuja: prueba terminada")" -gt "$T0" ] && break; sleep 1; done
    sleep 1
    adb exec-out screencap -p > "$OUT/14-flotante-dueno.png"
    adb shell input swipe "$1" "$2" 220 1300 900
    sleep 2
    adb exec-out screencap -p > "$OUT/15-flotante-movida.png"
    G=$(flotante); echo "burbuja flotante movida: $G"
    echo "flotante: $F -> $G" >> "$OUT/burbuja.txt"
    [ "$F" != "$G" ] || { echo "::error::La burbuja flotante no se mueve"; FALLOS=1; }
    # otra persona, hablando desde la burbuja
    adb shell am start -W -n com.lana.asistente/.MainActivity --es prueba_flotante intruso
    sleep 3
    otra_app
    sleep 4
    H=$(flotante); set -- $H
    adb shell input tap "$1" "$2"
    for k in $(seq 1 15); do [ "$(cuenta "burbuja: prueba terminada")" -gt "$((T0+1))" ] && break; sleep 1; done
    sleep 1
    adb exec-out screencap -p > "$OUT/16-flotante-intruso.png"
    adb logcat -d -s LANA-voz:I | grep "comprueba:" | tail -n +$((N0+1)) > "$OUT/flotante-voz.txt"
    [ -s "$OUT/flotante-voz.txt" ] || echo "(sin comprobaciones)" > "$OUT/flotante-voz.txt"
    cat "$OUT/flotante-voz.txt"
    sed -n 1p "$OUT/flotante-voz.txt" | grep -q "ACEPTA" || { echo "::error::La burbuja flotante no ha reconocido al dueno"; FALLOS=1; }
    sed -n 2p "$OUT/flotante-voz.txt" | grep -q "rechaza" || { echo "::error::La burbuja flotante ha aceptado a otra persona"; FALLOS=1; }
  else
    echo "::error::No aparece la burbuja flotante"; FALLOS=1
  fi
  grep -q "burbuja flotante en marcha" <(adb logcat -d -s LANA-voz:I) || { echo "::error::El servicio de la burbuja no ha arrancado"; FALLOS=1; }
fi

# --- «ponte en modo burbuja» por orden: se pone a flotar y se va a segundo plano (antes decia que no podia)
adb shell appops set com.lana.asistente SYSTEM_ALERT_WINDOW allow || true
adb shell pm grant com.lana.asistente android.permission.RECORD_AUDIO || true
adb shell pm grant com.lana.asistente android.permission.POST_NOTIFICATIONS || true
servicio() { adb shell dumpsys activity services com.lana.asistente/.Flotante | grep -c "ServiceRecord"; }
adb shell am start -W -n com.lana.asistente/.MainActivity --es orden "'quita la burbuja'" > /dev/null
sleep 6
echo "servicio tras «quita la burbuja»: $(servicio)"
adb shell am start -W -n com.lana.asistente/.MainActivity --es orden "'Lana, quiero verte en modo burbuja por la pantalla'" > /dev/null
sleep 8
adb shell dumpsys window | grep -E "mCurrentFocus" | head -1 > "$OUT/burbuja-orden.txt"
S=$(servicio); echo "servicio de la burbuja: $S" >> "$OUT/burbuja-orden.txt"
adb logcat -d -s LANA-voz:I | grep "responde:" | tail -2 >> "$OUT/burbuja-orden.txt"
cat "$OUT/burbuja-orden.txt"
adb exec-out screencap -p > "$OUT/17-modo-burbuja.png"
grep -q "modo_burbuja" "$OUT/burbuja-orden.txt" || { echo "::error::«quiero verte en modo burbuja» no pone la burbuja"; FALLOS=1; }
[ "${S:-0}" -ge 1 ] || { echo "::error::El modo burbuja no arranca el servicio"; FALLOS=1; }
head -1 "$OUT/burbuja-orden.txt" | grep -q "com.lana.asistente" && { echo "::error::El modo burbuja no se va a segundo plano"; FALLOS=1; }

# --- ver la pantalla y moverse por el movil (servicio de accesibilidad «pantalla»), sobre los Ajustes del sistema
adb shell settings put secure enabled_accessibility_services com.lana.asistente/com.lana.asistente.Pantalla
adb shell settings put secure accessibility_enabled 1
for k in $(seq 1 15); do adb logcat -d -s LANA-voz:I | grep -q "servicio de accesibilidad conectado" && break; sleep 1; done
adb shell am start -W -a android.settings.SETTINGS > /dev/null
sleep 3
adb shell am start -W -n com.lana.asistente/.MainActivity --es prueba_pantalla "'leer;pulsar:Battery;leer;atras;bajar;leer;pulsar:Display;leer;captura;atras'" > /dev/null
for k in $(seq 1 30); do adb logcat -d -s LANA-voz:I | grep -q "pantalla prueba pulsar:Battery" && break; sleep 1; done
sleep 2
adb exec-out screencap -p > "$OUT/18-pantalla-pulsada.png"
for k in $(seq 1 40); do adb logcat -d -s LANA-voz:I | grep -q "pantalla prueba terminada" && break; sleep 1; done
adb logcat -d -s LANA-voz:* | grep "pantalla" | cut -c1-600 > "$OUT/pantalla.txt"
cat "$OUT/pantalla.txt"
grep "prueba leer" "$OUT/pantalla.txt" | head -1 | grep -qE "Battery|Display|Network|Bater|Pantalla" || { echo "::error::No lee la pantalla de Ajustes"; FALLOS=1; }
grep -q "prueba pulsar:Battery -> Pulsado" "$OUT/pantalla.txt" || { echo "::error::No pulsa «Battery»"; FALLOS=1; }
grep "prueba leer" "$OUT/pantalla.txt" | sed -n 2p | grep -qiE "Battery usage|Battery Saver|Adaptive|percentage|Bater" || { echo "::error::Tras pulsar no ve la pantalla nueva"; FALLOS=1; }
L1=$(grep "prueba leer" "$OUT/pantalla.txt" | sed -n 1p | cut -d'>' -f2-); L3=$(grep "prueba leer" "$OUT/pantalla.txt" | sed -n 3p | cut -d'>' -f2-)
[ "$L1" != "$L3" ] || { echo "::error::«baja la pantalla» no mueve la pantalla"; FALLOS=1; }
grep -q "prueba pulsar:Display -> Pulsado" "$OUT/pantalla.txt" || echo "::warning::No encuentra «Display» bajando"
grep "prueba leer" "$OUT/pantalla.txt" | sed -n 4p | grep -qiE "Brightness|Dark theme|Screen timeout" || echo "::warning::Tras bajar y pulsar «Display» no ve sus ajustes"
grep -qE "prueba captura -> captura de [0-9]{5,} bytes" "$OUT/pantalla.txt" || echo "::warning::Sin captura de pantalla"
grep -q "prueba atras -> Atr" "$OUT/pantalla.txt" || { echo "::error::No va atrás"; FALLOS=1; }

adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: Process: com.lana" "$OUT/logcat.txt" > "$OUT/errores.txt"; then
  echo "::error::L.A.N.A se ha cerrado en el emulador"
  grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "Sin cierres" > "$OUT/errores.txt"
pidof_lana=$(adb shell pidof com.lana.asistente || true)
echo "L.A.N.A sigue viva: pid ${pidof_lana:-ninguno}"
exit $FALLOS
