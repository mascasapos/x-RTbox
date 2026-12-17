# L.A.N.A para Windows 10 y 11

La misma L.A.N.A del móvil, en el PC: la pantalla LCD apagadita (fondo claro, tinta oscura), el registro de voz
(«Lana, inicia registro de voz»: después solo te hace caso a ti), el modo conversación con la burbuja 暴 del tamaño
de una moneda de 1 euro, la burbuja flotante encima de todas las ventanas, el cerebro sin IA con archivo de todo lo
hablado, y Groq (gratis) para lo complicado, con Nemotron de NVIDIA de reserva y Claude opcional.

**Descarga:** https://github.com/mascasapos/x-rtbox/releases/download/lana-windows/LANA-Windows.zip
(descomprime y abre `LANA\LANA.exe`) o el instalador `LANA-Windows.msi` de la misma versión.
Instrucciones para el usuario: [LEEME.txt](LEEME.txt).

## Cómo está hecha

- Java 17+ con Swing, empaquetada con `jpackage` (lleva su propio Java dentro: no hay que instalar nada).
- El núcleo es el mismo código que en Android (`lana/android/.../com/lana/asistente`): `Agente`, `Claude`, `Nube`
  (Groq y NVIDIA), `Local` (cerebro sin IA), `Archivo`, `Huella` y `VozNeuronal` (huella de voz), `Ordenes`, `Correo`.
  `Agente.Ajustes` dice en qué aparato está (`aparato`, `casa`, `sinHerramientas`, `accesos`).
- Lo propio de Windows está en `src/com/lana/pc`:

| Clase | Qué hace |
|---|---|
| `Lana` | Arranque, una sola a la vez, icono junto al reloj, arrancar con Windows, iconos |
| `Centro` | Como el `Nucleo` del móvil: cerebros, responder (primero sin IA), huella de voz |
| `Ventana`, `Paneles`, `Dialogo` | La pantalla, el modo conversación, tarjetas de acceso, ajustes y claves |
| `FlotantePC`, `BurbujaPC` | La burbuja (23,25 mm) flotante con su bocadillo |
| `VozPC` | Habla con las voces de Windows (SAPI) en un PowerShell abierto, frase a frase |
| `OidoPC` | Graba del micrófono a 16 kHz con la misma detección de voz que el móvil |
| `Dictado` | Voz a texto sin internet: NVIDIA Canary 180M Flash con sherpa-onnx (se descarga al concederla) |
| `HerramientasPC`, `Alarmas` | Volumen (Core Audio), música, abrir apps del menú Inicio, WhatsApp, correo, alarmas |
| `Caja` | Claves y huella cifradas con AES; la llave, protegida por DPAPI (tu cuenta de Windows) |
| `Autoprueba`, `Capturas` | Prueba en un Windows de verdad y capturas (en la compilación) |

- Compilación y prueba: [`.github/workflows/lana-windows.yml`](../../.github/workflows/lana-windows.yml)
  (Windows Server 2022: voces de Windows para el registro de voz, DPAPI, sherpa-onnx, Canary, capturas).
- Probar en Linux: compila con `javac` las mismas fuentes y usa `-Dsherpa_onnx.native.path=<lib de Linux>`
  y `-Dlana.app=<carpeta con voz-campplus.onnx>`; `--captura carpeta` y `--autoprueba informe.txt voces datos`.
