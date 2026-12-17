#!/usr/bin/env bash
# Compila L.A.N.A (el programa de la placa ESP32-32E) y lo empaqueta en LANA-programa.zip
# para cargarlo con la app iachibi. Se ejecuta en GitHub (ver .github/workflows/iachibi.yml).
set -u
URL="https://espressif.github.io/arduino-esp32/package_esp32_index.json"
SRC=iachibi/firmware/LANA
OUT=iachibi-out
BUILD=build/lana
mkdir -p "$OUT" "$BUILD"

arduino-cli core update-index --additional-urls "$URL"
VER=$(arduino-cli core search esp32 --all --additional-urls "$URL" | grep 'esp32:esp32' | grep -oE '\b3\.[0-9]+\.[0-9]+\b' | sort -V | tail -1)
[ -z "$VER" ] && VER="3.3.0"
echo "Core esp32 $VER"
ok=0
for intento in 1 2 3 4; do
  if arduino-cli core install "esp32:esp32@$VER" --additional-urls "$URL"; then ok=1; break; fi
  echo "Fallo la descarga del core (intento $intento): se reintenta en 20 s"; sleep 20
done
[ "$ok" = 1 ] || exit 1

# version: 8 cifras del codigo
rm -f "$SRC/version.h"
FWV=$(cat "$SRC"/*.ino "$SRC"/*.h | sha1sum | cut -c1-8)
printf '// Generado al compilar\n#pragma once\n#define LANA_VERSION "%s"\n' "$FWV" > "$SRC/version.h"
echo "Version de L.A.N.A: $FWV"

if ! arduino-cli compile --fqbn "esp32:esp32:esp32:PartitionScheme=huge_app" --build-path "$BUILD/obj" --output-dir "$BUILD" \
     --additional-urls "$URL" --warnings default "$SRC" > "$BUILD/compilacion.log" 2>&1; then
  cat "$BUILD/compilacion.log"
  grep -E "error:|undefined reference" "$BUILD/compilacion.log" | head -n 9 | while IFS= read -r l; do echo "::error title=L.A.N.A::${l#"$PWD/"}"; done
  exit 1
fi
tail -n 4 "$BUILD/compilacion.log"

APP0=$(ls "$HOME"/.arduino15/packages/esp32/hardware/esp32/*/tools/partitions/boot_app0.bin | head -1)
PKG="$BUILD/zip"
rm -rf "$PKG" && mkdir -p "$PKG/codigo"
cp "$BUILD/LANA.ino.bootloader.bin" "$PKG/bootloader.bin"
cp "$BUILD/LANA.ino.partitions.bin" "$PKG/particiones.bin"
cp "$APP0" "$PKG/boot_app0.bin"
cp "$BUILD/LANA.ino.bin" "$PKG/LANA.bin"
cp "$SRC"/*.ino "$SRC"/*.h "$PKG/codigo/"

sha() { sha256sum "$1" | cut -d' ' -f1; }
{
  echo "# Programa para la app iachibi: la app lee este fichero y graba cada archivo en su direccion."
  echo "formato=1"
  echo "nombre=L.A.N.A"
  echo "version=$FWV"
  echo "placa=ESP32-32E de 2,8\" (E32R28T)"
  echo "chip=ESP32"
  echo "flash=4MB"
  echo "core=esp32 $VER"
  n=0
  for f in bootloader.bin:0x1000 particiones.bin:0x8000 boot_app0.bin:0xe000 LANA.bin:0x10000; do
    n=$((n + 1))
    name="${f%%:*}"; addr="${f##*:}"
    echo "archivo.$n=$name"
    echo "direccion.$n=$addr"
    echo "sha256.$n=$(sha "$PKG/$name")"
  done
} > "$PKG/programa.txt"
cat > "$PKG/LEEME.txt" <<EOF
L.A.N.A $FWV - programa para la ESP32-32E de 2,8" (ELEGOO / LCDWIKI E32R28T)

Como cargarlo:
  1. Instala la app iachibi en el movil.
  2. Conecta la placa al movil con un cable USB-C (OTG).
  3. En la app: ABRIR ZIP DEL PROGRAMA, elige este archivo y pulsa INSTALAR EN LA PLACA.

Contenido: programa.txt (que se graba y donde, con su huella SHA-256), los .bin, y el codigo en codigo/.
EOF
cat "$PKG/programa.txt"
(cd "$PKG" && zip -q -r -X "../LANA-programa.zip" programa.txt LEEME.txt bootloader.bin particiones.bin boot_app0.bin LANA.bin codigo)
cp "$BUILD/LANA-programa.zip" "$OUT/LANA-programa.zip"
printf '%s' "$FWV" > "$OUT/version.txt"
ls -la "$OUT"
