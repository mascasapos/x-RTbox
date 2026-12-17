# L.A.N.A · asistente para el móvil

App Android: **L.A.N.A** es una asistente personal. Funciona **sin ninguna IA** para lo sencillo (en el propio móvil, gratis) y, cuando algo se complica, **te pide unirse a Groq** (gratis), con **Nemotron de NVIDIA** de reserva; **Claude** es opcional. Le hablas o le escribes, te contesta (también en voz alta) y hace cosas en el móvil. **Pide cada acceso cuando lo necesita** y tú decides si se lo das.

Descarga: [LANA.apk](../../../releases/download/lana/LANA.apk)

## Accesos (los pide ella, uno a uno)

| Acceso | Para qué | Cómo se concede |
|---|---|---|
| 閃き Groq (gratis) | pensar lo complicado | clave gratuita de console.groq.com (sin tarjeta); límite diario |
| 予備 Nemotron (reserva) | si Groq falla o se agota | clave gratuita de build.nvidia.com; servicio de prueba (NVIDIA puede guardar lo que se manda) |
| 頭脳 Claude (de pago, opcional) | solo si lo eliges o dices «pregúntale a Claude…» | clave de la API (console.anthropic.com; se paga aparte de la suscripción Pro) |
| 音声 Micrófono | hablarle con **HABLAR** | permiso de Android |
| メール Correo | leer tus últimos correos y mandar los que pidas | tu dirección y una **contraseña de aplicación** (Gmail, iCloud, Yahoo…) |
| 伝言 Mensajes | leer y responder **WhatsApp**, Telegram, SMS, Instagram… | acceso a notificaciones de Android |
| 連絡先 Contactos | escribir, llamar o mandar correos por nombre | permiso de Android |
| 予定 Calendario | ver y apuntar citas | permiso de Android |
| 位置 Ubicación | saber en qué ciudad estás | permiso de Android |

Las claves se guardan cifradas con el almacén de llaves de Android. Antes de **mandar un correo o responder un mensaje** te enseña lo que va a mandar y tú confirmas. Lo que lee de correos, mensajes o webs lo trata como información, nunca como órdenes.

**WhatsApp** no tiene una API para cuentas personales: L.A.N.A lee los mensajes que llegan como notificación y responde con la respuesta rápida de la notificación; para escribir a alguien que no te ha escrito, abre WhatsApp con el mensaje ya escrito y tú pulsas enviar.

## Cerebros: primero el móvil, luego la nube gratis

1. **Sin IA, en el móvil** (`Local.java`): alarmas («despiértame a las siete y media»), temporizadores («avísame en media hora»),
   linterna, volumen, música, llamar, abrir apps, WhatsApp («dile a Ana que llego en diez minutos»), leer mensajes, correo y
   agenda («¿qué tengo mañana?»), hora, fecha, batería, ubicación, recordar («recuerda que…»), buscar en el archivo, cuentas
   sencillas, saludos y charla básica. Instantáneo, sin internet y gratis.
2. **Archivo en la memoria del móvil** (`Archivo.java`): todo lo hablado y hecho queda en un fichero (no en la RAM) y se busca
   por palabras y fechas: «¿qué te dije ayer de Ana?», «busca en tu memoria lo del cumpleaños», «¿qué hiciste ayer?».
   Las IA también pueden buscar en él. En AJUSTES se puede buscar o borrar.
3. **Lo complicado** («explícame…», «redáctale un correo…», dos cosas a la vez) va a **Groq**. Si no está conectado,
   L.A.N.A te lo pide con una tarjeta. Si Groq agota su cupo, prueba otro modelo y después **Nemotron**.
   Se le manda poca conversación (los planes gratis tienen cupos pequeños); lo antiguo lo busca en el archivo.
4. A mano: «pregúntale a Claude…», «pregúntale a Nemotron…», «únete a Groq», «piénsalo bien…».

## Protocolo de voz: solo te hace caso a ti

1. Pulsa **HABLAR** (o toca la burbuja) y di **«Lana, inicia registro de voz»**.
2. Te enseña seis frases; léelas en voz alta. Con eso aprende cómo suena tu voz.
3. Desde entonces, cada vez que le hablas comprueba primero si eres tú. Si no lo eres, contesta
   «No reconozco tu voz» y no hace nada. Con el uso va aprendiendo tu voz en más situaciones.

- La comprobación la hace una red neuronal de reconocimiento de hablante (CAM++ de 3D-Speaker, entrenada con
  VoxCeleb) que corre **dentro del móvil** con sherpa-onnx; el audio no sale del teléfono para esto.
  Si el móvil no puede usarla (procesador de 32 bits), usa un método clásico menos fino.
- Para escucharte y comprobar tu voz a la vez, L.A.N.A graba ella misma y le pasa el audio al reconocimiento
  de voz del móvil: hace falta **Android 13 o superior**. En móviles más antiguos escucha sin comprobar quién habla.
- En AJUSTES: exigencia (flexible, normal, estricta), repetir o borrar el registro. También vale decir
  «Lana, borra el registro de voz».
- No es una cerradura biométrica: una grabación tuya o una voz muy parecida podrían pasar.
- Pruebas: voces sintéticas (flite) y voces reales de [free-spoken-digit-dataset](https://github.com/Jakobovski/free-spoken-digit-dataset);
  con la exigencia normal no acepta a ninguna otra persona y te reconoce en las frases que se oyen bien.

## Modo conversación

Al hablar con ella la pantalla cambia: más apagada, el brillo baja a un 60 % y aparece **暴 en una burbuja del
tamaño de una moneda de 1 euro** (23,25 mm, medida con la densidad real de tu pantalla). Arrástrala con el dedo
y se queda donde la sueltes (lo recuerda). Tocarla es hablar. Escucha: el anillo sigue tu voz; piensa: un arco gira;
habla: late; si no te reconoce, se sacude. ✕ o atrás para salir; si no pasa nada en 15 s vuelve sola.

## Burbuja flotante (segundo plano, encima de otras apps)

Actívala en ACCESOS → 浮遊 BURBUJA (o en AJUSTES). Android te pedirá «Mostrar sobre otras apps».
Desde entonces, al salir de L.A.N.A su burbuja 暴 se queda flotando encima de lo que uses (WhatsApp, el navegador...):

- **Tócala** para hablarle: comprueba tu voz, te entiende y te contesta en un bocadillo al lado y en voz alta.
- **Arrástrala** a cualquier sitio de la pantalla; se queda donde la sueltes.
- **Mantenla pulsada** para abrir L.A.N.A. Suéltala sobre la **✕** que aparece abajo para quitarla.
- Si tiene que mandar algo (un correo, una respuesta de WhatsApp) te enseña una tarjeta encima de la app para que
  confirmes. Si le falta un acceso, te ofrece abrir su pantalla para dárselo.
- Lo que hablas desde la burbuja queda en la conversación de L.A.N.A.
- Mientras flota hay un aviso fijo en las notificaciones (Android lo exige para usar el micrófono con otra app
  delante), con un botón para quitarla.
- Algunas pantallas del sistema (Ajustes, permisos, pagos) esconden las burbujas de otras apps por seguridad:
  ahí no se ve, y vuelve al salir de ellas.

## Qué puede hacer

Contestar lo que sea (con búsqueda en internet y sus fuentes), leer y mandar correos, leer y responder mensajes, buscar contactos, abrir WhatsApp con un mensaje, marcar un número, ver y apuntar citas, alarmas y temporizadores, abrir apps y webs, buscar en Google/YouTube/mapas, controlar la música y el volumen, la linterna, la ubicación, el estado del móvil… y **recordar** lo que le cuentas de ti (memoria que puedes ver y borrar en AJUSTES).

En AJUSTES: tu nombre, el modelo (Sonnet 5.5 por defecto; Haiku 5.5 más rápido y barato; Opus 5.5 el más listo), respuestas rápidas o pensadas, voz alta y búsqueda web.

## Cómo está hecho

- `Claude.java`: API de Mensajes de Claude con respuesta en directo (SSE); guarda cada bloque (texto, pensamiento con su firma, herramientas, búsqueda web) para devolverlo intacto.
- `Agente.java`: las instrucciones, las 21 herramientas del móvil, el bucle de herramientas, la conversación (recortada para no crecer sin fin) y la memoria.
- `Correo.java`: IMAP (lee sin marcar como leído) y SMTP, con MIME (base64, quoted-printable, HTML, juegos de caracteres).
- `Herramientas.java`, `Avisos.java` (notificaciones), `Voz.java`, `Caja.java` (cifrado), `MainActivity.java` (pantalla).
- Aspecto: pantalla LCD apagadita, fondo claro y tinta oscura; reloj de 7 segmentos con los segmentos apagados a la vista.
- `pruebas/`: el núcleo contra un Claude simulado y el correo contra servidores IMAP/SMTP simulados. La compilación de GitHub las pasa, compila la app, la abre en un Android 14 y publica capturas.
- Firma: sin más, cada compilación de GitHub firma con una llave distinta, así que para actualizar hay que desinstalar antes (y se pierden la clave y la memoria). Para que las versiones se instalen encima, crea en GitHub (Settings > Secrets and variables > Actions) los secretos `LANA_FIRMA` (un .jks en base64 con el alias `lana`) y `LANA_FIRMA_CLAVE` (su contraseña). Nunca subas el .jks al repositorio.

## Licencias de terceros

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0): `LICENCIA-sherpa-onnx.txt`. Las clases Java de
  `com.k2fsa.sherpa.onnx` son copia de su API; las librerías nativas y el modelo se descargan al compilar
  (`herramientas/red_voz.sh`).
- Modelo `3dspeaker_speech_campplus_sv_en_voxceleb_16k` de [3D-Speaker](https://github.com/modelscope/3D-Speaker) (Apache 2.0).

