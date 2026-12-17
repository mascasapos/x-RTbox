# iachibi · asistente L.A.N.A en la ESP32-32E

**iachibi** es la app del móvil; **L.A.N.A** es el asistente que vive en la placa ELEGOO / LCDWIKI ESP32‑32E de 2,8" (E32R28T).

## Descargas

- App: [iachibi.apk](../../../releases/download/iachibi/iachibi.apk)
- Programa de la placa: [LANA-programa.zip](../../../releases/download/iachibi/LANA-programa.zip)

## Cargar L.A.N.A en la placa

1. Instala `iachibi.apk` en el móvil.
2. Descarga `LANA-programa.zip` (o ábrelo directamente con iachibi desde el navegador o Archivos).
3. En la app: **ABRIR ZIP DEL PROGRAMA**. La app lo lee entero y comprueba cada archivo (huella SHA‑256, direcciones, que quepa) antes de dejar instalar.
4. Conecta la placa al móvil con un cable USB‑C (OTG) y pulsa **INSTALAR EN LA PLACA**. Graba cada parte en su dirección y luego lee de la placa el MD5 de lo grabado para confirmar que está bien. Si no entra en modo programación: mantén **BOOT**, pulsa y suelta **RST**, suelta **BOOT**.

La app recuerda el último ZIP abierto. Al actualizar no se borran los ajustes de L.A.N.A (solo se graban el arranque, las particiones y el programa).

## Qué hace L.A.N.A (de momento)

- El kanji **暴** en naranja fosforito, con brillo.
- Arriba a la derecha, la **batería** de 0 a 100 % (IO34, divisor a la mitad, curva de una LiPo de 3,7 V; `--%` si no hay batería; en rojo por debajo del 15 %).
- Debajo, **5 barras** que se mueven como un analizador de espectro mientras habla (sílabas y pausas como una voz). En silencio respiran despacio.
- Arriba a la izquierda, un punto: naranja con el móvil conectado por Bluetooth.

Desde la app, por **Bluetooth**: ver la batería, la versión y cuánto lleva encendida; **HABLANDO / EN SILENCIO**, **BRILLO**, **GIRAR 180°** e **INVERTIR COLORES** (se guardan en la placa).

## Cómo está hecho

- `firmware/LANA/LANA.ino`: una sola tarea dibuja a 30 fotogramas por segundo y solo manda la zona de las barras (130 × 60); el kanji se dibuja una vez y la batería y el punto solo cuando cambian. Doble buffer por DMA, sin memoria dinámica mientras funciona y esperas con tiempo máximo. Las órdenes del Bluetooth pasan por una cola.
- Bluetooth LE: servicio `6a1f0001-3c2d-4b8e-9f6a-7d5e2b1c0a90`; el móvil escribe órdenes en `…0002` (`hab=1;bri=80;rot=0;inv=0`, `?` para pedir el estado) y la placa avisa en `…0003` (`fw=…;bat=…;mv=…;hab=…;bri=…;rot=…;inv=…;up=…;fps=…;ram=…`). Las mismas órdenes valen por el puerto serie (115200).
- `herramientas/generar_graficos.py` genera `kanji.h` y `cifras.h` (Noto Sans CJK JP Black y DejaVu Sans Bold).
- `herramientas/compilar.sh` compila con arduino-cli (ESP32, `huge_app`) y hace el ZIP: `programa.txt` (formato 1: `nombre`, `version`, `placa`, `chip`, y por cada parte `archivo.n`, `direccion.n`, `sha256.n`), los `.bin`, `LEEME.txt` y el código en `codigo/`.
- `android/`: la app (Java, sin librerías externas). El instalador USB viene del de X‑RTbox.
