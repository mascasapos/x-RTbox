#!/usr/bin/env bash
# Compila Chivi (mascota virtual para la ESP32-32E) y lo empaqueta como programa.zip
# dentro de la app X-RTbox (assets/chivi.zip): ALMACEN -> ESP32-32E -> CARGAR CHIVI.
# Se ejecuta en GitHub despues de compilar-firmware.sh (el core esp32 ya esta instalado).
set -u
URL="https://espressif.github.io/arduino-esp32/package_esp32_index.json"
SRC=chivi/firmware/Chivi
BUILD=build/chivi
ASSETS=android/app/src/main/assets
mkdir -p "$BUILD" "$ASSETS"

if ! arduino-cli core list | grep -q '^esp32:esp32'; then
  arduino-cli core update-index --additional-urls "$URL"
  arduino-cli core install esp32:esp32 --additional-urls "$URL" || exit 1
fi
VER=$(arduino-cli core list | awk '/^esp32:esp32/ {print $2}')

FWV=$(cat "$SRC"/Chivi.ino "$SRC"/juego.h "$SRC"/graficos.h "$SRC"/interfaz.h | sha1sum | cut -c1-8)
printf '// Generado al compilar (herramientas/compilar.sh)\n#pragma once\n#define CHIVI_VERSION "%s"\n' "$FWV" > "$SRC/version.h"
echo "Chivi $FWV (core esp32 $VER)"

if ! arduino-cli compile --fqbn "esp32:esp32:esp32:PartitionScheme=huge_app" --build-path "$BUILD/obj" --output-dir "$BUILD" \
     --additional-urls "$URL" --warnings default "$SRC" > "$BUILD/compilacion.log" 2>&1; then
  cat "$BUILD/compilacion.log"
  grep -E "error:|undefined reference" "$BUILD/compilacion.log" | head -n 9 | while IFS= read -r l; do echo "::error title=Chivi::${l#"$PWD/"}"; done
  exit 1
fi
grep -E "warning:" "$BUILD/compilacion.log" | grep -v "/packages/" | head -n 9 | while IFS= read -r l; do echo "::warning title=Chivi::${l#"$PWD/"}"; done
tail -n 4 "$BUILD/compilacion.log"

APP0=$(ls "$HOME"/.arduino15/packages/esp32/hardware/esp32/*/tools/partitions/boot_app0.bin | head -1)
PKG="$BUILD/zip"
rm -rf "$PKG" && mkdir -p "$PKG"
cp "$BUILD/Chivi.ino.bootloader.bin" "$PKG/bootloader.bin"
cp "$BUILD/Chivi.ino.partitions.bin" "$PKG/particiones.bin"
cp "$APP0" "$PKG/boot_app0.bin"
cp "$BUILD/Chivi.ino.bin" "$PKG/Chivi.bin"
sha() { sha256sum "$1" | cut -d' ' -f1; }
{
  echo "# Chivi: la app X-RTbox lee este fichero y graba cada archivo en su direccion."
  echo "formato=1"
  echo "nombre=Chivi"
  echo "version=$FWV"
  echo "placa=ESP32-32E de 2,8\" (E32R28T)"
  echo "chip=ESP32"
  echo "flash=4MB"
  echo "core=esp32 $VER"
  n=0
  for f in bootloader.bin:0x1000 particiones.bin:0x8000 boot_app0.bin:0xe000 Chivi.bin:0x10000; do
    n=$((n + 1))
    name="${f%%:*}"; addr="${f##*:}"
    echo "archivo.$n=$name"
    echo "direccion.$n=$addr"
    echo "sha256.$n=$(sha "$PKG/$name")"
  done
} > "$PKG/programa.txt"
cat "$PKG/programa.txt"
(cd "$PKG" && zip -q -r -X "../chivi.zip" programa.txt bootloader.bin particiones.bin boot_app0.bin Chivi.bin)
cp "$BUILD/chivi.zip" "$ASSETS/chivi.zip"
ls -la "$ASSETS/chivi.zip"
