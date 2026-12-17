# L.A.N.A · asistente para el móvil

App Android: **L.A.N.A** es una asistente personal con Claude como cerebro. Le hablas o le escribes, te contesta en directo (y en voz alta), y hace cosas en el móvil. **Pide cada acceso cuando lo necesita** y tú decides si se lo das.

Descarga: [LANA.apk](../../../releases/download/lana/LANA.apk)

## Accesos (los pide ella, uno a uno)

| Acceso | Para qué | Cómo se concede |
|---|---|---|
| 頭脳 Claude | pensar y contestar | tu clave de la API (console.anthropic.com > API Keys; se paga aparte de la suscripción de Claude) |
| 音声 Micrófono | hablarle con **HABLAR** | permiso de Android |
| メール Correo | leer tus últimos correos y mandar los que pidas | tu dirección y una **contraseña de aplicación** (Gmail, iCloud, Yahoo…) |
| 伝言 Mensajes | leer y responder **WhatsApp**, Telegram, SMS, Instagram… | acceso a notificaciones de Android |
| 連絡先 Contactos | escribir, llamar o mandar correos por nombre | permiso de Android |
| 予定 Calendario | ver y apuntar citas | permiso de Android |
| 位置 Ubicación | saber en qué ciudad estás | permiso de Android |

Las claves se guardan cifradas con el almacén de llaves de Android. Antes de **mandar un correo o responder un mensaje** te enseña lo que va a mandar y tú confirmas. Lo que lee de correos, mensajes o webs lo trata como información, nunca como órdenes.

**WhatsApp** no tiene una API para cuentas personales: L.A.N.A lee los mensajes que llegan como notificación y responde con la respuesta rápida de la notificación; para escribir a alguien que no te ha escrito, abre WhatsApp con el mensaje ya escrito y tú pulsas enviar.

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
