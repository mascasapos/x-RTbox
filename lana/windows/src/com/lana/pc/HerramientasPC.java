package com.lana.pc;

import com.lana.asistente.Agente;
import com.lana.asistente.Archivo;
import com.lana.asistente.Correo;
import com.lana.asistente.Json;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Las manos de L.A.N.A en Windows. */
public final class HerramientasPC implements Agente.Ejecutor {

    /** Lo que necesita preguntarte (lo hace la ventana). */
    public interface Puente {
        boolean pideAcceso(String acceso, String motivo);

        boolean confirma(String titulo, String detalle, String boton);
    }

    /** Herramientas del movil que en el PC no existen (la IA no las ve). */
    public static final java.util.Set<String> NO_HAY = new java.util.HashSet<>(java.util.Arrays.asList(
            "linterna", "llamar", "leer_mensajes", "responder_mensaje", "buscar_contacto", "ver_calendario", "crear_evento", "usar_pantalla"));

    private final Puente puente;
    private final Alarmas alarmas;
    Agente.Memoria memoria;
    Archivo archivo;
    /** Modo burbuja (lo pone Lana): true flotar, false quitarla; devuelve si lo ha hecho. */
    volatile java.util.function.Function<Boolean, Boolean> flota;
    /** Esconde (true) o vuelve a mostrar (false) las ventanas de L.A.N.A para la captura. */
    volatile java.util.function.Consumer<Boolean> esconde;
    /** Quien mira las capturas (una IA con vision). */
    volatile com.lana.asistente.Vista.Ojos ojos;

    public HerramientasPC(Puente p, Alarmas a) {
        puente = p;
        alarmas = a;
    }

    private static String t(Map<String, Object> e, String k) {
        return Json.texto(e, k, "").trim();
    }

    @Override
    public String ejecuta(String n, Map<String, Object> e) throws Exception {
        switch (n) {
            case "pedir_acceso": {
                String a = t(e, "acceso");
                if (AccesosPC.tiene(a)) return "Ya tenías acceso a " + a + ".";
                boolean ok = puente.pideAcceso(a, t(e, "motivo"));
                return ok && AccesosPC.tiene(a) ? "Concedido: ya tienes acceso a " + a + "." : "No lo ha concedido.";
            }
            case "recordar": return memoria == null ? "Sin memoria." : memoria.recuerda(t(e, "nota"));
            case "olvidar": return memoria == null ? "Sin memoria." : memoria.olvida(t(e, "texto"));
            case "estado_movil": return estado();
            case "poner_alarma": {
                int h = (int) Json.numero(e, "hora", 0), m = (int) Json.numero(e, "minuto", 0);
                return alarmas.alarma(h, m, t(e, "etiqueta"));
            }
            case "temporizador": return alarmas.temporizador((int) Json.numero(e, "segundos", 60), t(e, "etiqueta"));
            case "volumen": return volumen((int) Json.numero(e, "nivel", 50));
            case "musica": return musica(t(e, "accion"));
            case "abrir": return abrir(t(e, "que"));
            case "buscar_en": return buscar(t(e, "consulta"), t(e, "donde"));
            case "whatsapp_nuevo": return whatsapp(t(e, "para"), Json.texto(e, "texto", ""));
            case "leer_correo": return leeCorreo(e);
            case "enviar_correo": return mandaCorreo(e);
            case "ubicacion": return ubicacion();
            case "buscar_archivo": {
                if (archivo == null) return "No hay archivo.";
                long dias = Json.numero(e, "dias", 0), ahora = System.currentTimeMillis();
                List<Archivo.Entrada> l = archivo.busca(t(e, "consulta"), dias > 0 ? ahora - dias * 86400_000L : 0, ahora, 8);
                return l.isEmpty() ? "No hay nada sobre eso en el archivo." : Archivo.cuenta(l);
            }
            case "modo_burbuja": {
                boolean activar = Json.si(e, "activar", true);
                if (flota == null || !flota.apply(activar)) return activar ? "No me he podido poner en burbuja: hace falta el micrófono." : "Hecho.";
                if (!activar) return "Burbuja quitada.";
                String app = t(e, "abrir");
                return "Hecho: ya estoy en modo burbuja, flotando encima de tus ventanas. Haz clic en mí para hablarme y arrástrame donde quieras."
                        + (app.isEmpty() ? "" : " " + abrir(app));
            }
            case "ver_pantalla": return verPantalla(t(e, "pregunta"));
            case "usar_pantalla": return "En el PC todavía no me muevo por la pantalla: eso lo hago en el móvil.";
            case "linterna": return "En el PC no hay linterna.";
            case "llamar": return "Desde el PC no puedo hacer llamadas: eso lo hago en el móvil.";
            case "leer_mensajes":
            case "responder_mensaje": return "En el PC no veo tus mensajes de WhatsApp ni de otras apps: eso lo hago desde L.A.N.A en el móvil. Puedo abrirte WhatsApp con un mensaje escrito.";
            case "buscar_contacto": return "En el PC no tengo tu agenda de contactos.";
            case "ver_calendario":
            case "crear_evento": return "En el PC no tengo tu agenda: eso lo hago desde el móvil.";
            default: return "No sé hacer «" + n + "» en el PC.";
        }
    }

    // ---------------- ver la pantalla: una captura que mira una IA con vision ----------------
    private String verPantalla(String pregunta) {
        com.lana.asistente.Vista.Ojos o = ojos;
        if (o == null) return "Para ver la pantalla necesito un cerebro que vea imágenes, como Groq (gratis).";
        byte[] jpeg;
        try {
            if (esconde != null) esconde.accept(true);
            Thread.sleep(400);
            java.awt.Rectangle r = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
            java.awt.image.BufferedImage im = new java.awt.Robot().createScreenCapture(r);
            float k = 1600f / Math.max(im.getWidth(), im.getHeight());
            if (k < 1) {
                java.awt.image.BufferedImage p = new java.awt.image.BufferedImage(Math.round(im.getWidth() * k), Math.round(im.getHeight() * k), java.awt.image.BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D g = p.createGraphics();
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(im, 0, 0, p.getWidth(), p.getHeight(), null);
                g.dispose();
                im = p;
            }
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(im, "jpg", b);
            jpeg = b.toByteArray();
        } catch (Exception x) {
            return "No he podido sacar la captura de la pantalla.";
        } finally {
            if (esconde != null) esconde.accept(false);
        }
        try {
            return "Captura de la pantalla del PC.\nLO QUE SE VE EN LA CAPTURA: "
                    + o.mira(jpeg, "leer".equals(pregunta) ? "Léeme en orden los textos importantes que se ven." : pregunta);
        } catch (Exception x) {
            return "No he podido analizar la captura: " + x.getMessage();
        }
    }

    // ---------------- estado del PC ----------------
    static String estado() {
        String fecha = new SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Sistema.ES).format(new Date());
        String bat = "";
        String r = Sistema.powershell("$b = Get-CimInstance Win32_Battery | Select-Object -First 1\n"
                + "if ($b) { Write-Output ($b.EstimatedChargeRemaining.ToString() + '|' + $b.BatteryStatus) } else { Write-Output 'NO' }", 20);
        if (r != null && r.contains("|")) {
            String[] p = r.trim().split("\\|");
            bat = " Batería: " + p[0].trim() + " %" + ("2".equals(p[1].trim()) || "6".equals(p[1].trim()) ? " (cargando)" : "") + ".";
        } else if (r != null && r.trim().equals("NO")) bat = " Es un PC sin batería (enchufado).";
        return Character.toUpperCase(fecha.charAt(0)) + fecha.substring(1) + "." + bat;
    }

    // ---------------- volumen y musica: las teclas multimedia de Windows ----------------
    static String teclas(int codigo, int veces) {
        if (!Sistema.WINDOWS) return null;
        return Sistema.powershell("$w = New-Object -ComObject WScript.Shell\nfor ($i = 0; $i -lt " + veces + "; $i++) { $w.SendKeys([char]" + codigo + ") }", 30);
    }

    /** El volumen de Windows (Core Audio), para ponerlo justo al nivel pedido. */
    static final String AUDIO = String.join("\n",
            "Add-Type -TypeDefinition @'",
            "using System.Runtime.InteropServices;",
            "[Guid(\"5CDF2C82-841E-4546-9722-0CF74078229A\"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]",
            "interface IAudioEndpointVolume {",
            "  int f(); int g(); int h(); int i();",
            "  int SetMasterVolumeLevelScalar(float fLevel, System.Guid pguidEventContext);",
            "  int j();",
            "  int GetMasterVolumeLevelScalar(out float pfLevel);",
            "  int k(); int l(); int m(); int n();",
            "  int SetMute([MarshalAs(UnmanagedType.Bool)] bool bMute, System.Guid pguidEventContext);",
            "  int GetMute(out bool pbMute);",
            "}",
            "[Guid(\"D666063F-1587-4E43-81F1-B948E807363F\"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]",
            "interface IMMDevice { int Activate(ref System.Guid id, int clsCtx, int activationParams, out IAudioEndpointVolume aev); }",
            "[Guid(\"A95664D2-9614-4F35-A746-DE8DB63617E6\"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]",
            "interface IMMDeviceEnumerator { int f(); int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice endpoint); }",
            "[ComImport, Guid(\"BCDE0395-E52F-467C-8E3D-C4579291692E\")] class MMDeviceEnumeratorComObject { }",
            "public class Audio {",
            "  static IAudioEndpointVolume Vol() {",
            "    var enumerator = new MMDeviceEnumeratorComObject() as IMMDeviceEnumerator;",
            "    IMMDevice dev = null;",
            "    Marshal.ThrowExceptionForHR(enumerator.GetDefaultAudioEndpoint(0, 1, out dev));",
            "    IAudioEndpointVolume epv = null;",
            "    var epvid = typeof(IAudioEndpointVolume).GUID;",
            "    Marshal.ThrowExceptionForHR(dev.Activate(ref epvid, 23, 0, out epv));",
            "    return epv;",
            "  }",
            "  public static float Volume {",
            "    get { float v = -1; Marshal.ThrowExceptionForHR(Vol().GetMasterVolumeLevelScalar(out v)); return v; }",
            "    set { Marshal.ThrowExceptionForHR(Vol().SetMasterVolumeLevelScalar(value, System.Guid.Empty)); }",
            "  }",
            "  public static bool Mute {",
            "    get { bool m; Marshal.ThrowExceptionForHR(Vol().GetMute(out m)); return m; }",
            "    set { Marshal.ThrowExceptionForHR(Vol().SetMute(value, System.Guid.Empty)); }",
            "  }",
            "}",
            "'@");

    static String volumen(int nivel) {
        nivel = Math.max(0, Math.min(100, nivel));
        if (!Sistema.WINDOWS) return "Solo en Windows.";
        String r = Sistema.powershell(AUDIO + "\ntry { [Audio]::Volume = " + (nivel / 100.0) + "; [Audio]::Mute = " + (nivel == 0 ? "$true" : "$false")
                + "; Write-Output 'OK' } catch { Write-Output 'NO' }", 60);
        if (r == null || !r.trim().endsWith("OK")) {      // sin Core Audio: con las teclas de volumen (de 2 en 2)
            teclas(174, 50);
            if (nivel > 0) teclas(175, Math.round(nivel / 2f));
        }
        return nivel == 0 ? "Volumen a cero." : "Volumen al " + nivel + " %.";
    }

    static String musica(String accion) {
        int c;
        switch (accion) {
            case "siguiente": c = 176; break;
            case "anterior": c = 177; break;
            case "pausar":
            case "reproducir":
            default: c = 179;
        }
        teclas(c, 1);
        return "Hecho (" + accion + ").";
    }

    // ---------------- abrir apps (las del menu Inicio, tambien las de la Tienda) ----------------
    static String abrir(String que) {
        String q = que.trim();
        if (q.isEmpty()) return "¿Qué abro?";
        String ql = q.toLowerCase(Locale.ROOT);
        if (ql.startsWith("http") || ql.matches("[\\w.-]+\\.(com|es|org|net|io|dev|app)(/.*)?")) {
            Sistema.abre(ql.startsWith("http") ? q : "https://" + q);
            return "Abierto.";
        }
        if (ql.matches("(los )?ajustes|(la )?configuracion|configuración")) {
            Sistema.abre("ms-settings:");
            return "Abierta la configuración de Windows.";
        }
        if (!Sistema.WINDOWS) return "Solo en Windows.";
        String r = Sistema.powershell("$q = " + Sistema.ps(q) + "\n"
                + "$a = Get-StartApps | Where-Object { $_.Name -like ('*' + $q + '*') } | Sort-Object { $_.Name.Length } | Select-Object -First 1\n"
                + "if ($a) { Start-Process ('shell:AppsFolder\\' + $a.AppID); Write-Output ('OK|' + $a.Name) } else { Write-Output 'NO' }", 30);
        if (r != null && r.startsWith("OK|")) return "Abierto: " + r.substring(3).trim() + ".";
        return "No encuentro ninguna app que se llame «" + q + "» en el menú Inicio.";
    }

    static String buscar(String consulta, String donde) {
        String c = URLEncoder.encode(consulta, StandardCharsets.UTF_8);
        String url;
        switch (donde) {
            case "youtube": url = "https://www.youtube.com/results?search_query=" + c; break;
            case "mapas": url = "https://www.google.com/maps/search/" + c; break;
            default: url = "https://www.google.com/search?q=" + c;
        }
        Sistema.abre(url);
        return "Abierto.";
    }

    /** WhatsApp Desktop (o WhatsApp Web) con el mensaje ya escrito: tu eliges el chat y pulsas enviar. */
    static String whatsapp(String para, String texto) {
        String tel = para.replaceAll("[^0-9+]", "");
        if (tel.startsWith("+")) tel = tel.substring(1);
        if (tel.length() == 9) tel = "34" + tel;
        String t = URLEncoder.encode(texto, StandardCharsets.UTF_8).replace("+", "%20");
        boolean numero = tel.length() >= 9;
        String app = "whatsapp://send?" + (numero ? "phone=" + tel + "&" : "") + "text=" + t;
        String hay = Sistema.WINDOWS ? Sistema.powershell("if (Get-StartApps | Where-Object { $_.Name -like '*WhatsApp*' }) { 'SI' } else { 'NO' }", 20) : null;
        if (hay != null && hay.trim().equals("SI")) Sistema.abre(app);
        else Sistema.abre("https://web.whatsapp.com/send?" + (numero ? "phone=" + tel + "&" : "") + "text=" + t);
        return numero ? "He abierto WhatsApp con el mensaje para " + para + ": pulsa enviar."
                : "He abierto WhatsApp con el mensaje escrito: elige el chat de " + para + " y pulsa enviar.";
    }

    // ---------------- correo (igual que en el movil) ----------------
    static Correo.Cuenta cuenta() {
        return Correo.cuenta(Caja.saca("correo_email"), Caja.saca("correo_clave"));
    }

    private String leeCorreo(Map<String, Object> e) throws Exception {
        if (!AccesosPC.tiene(AccesosPC.CORREO) && !puente.pideAcceso(AccesosPC.CORREO, "Para leer tu correo.")) return "Sin acceso al correo.";
        List<Correo.Mensaje> l = new Correo().lee(cuenta(), (int) Json.numero(e, "cantidad", 5), Json.si(e, "solo_no_leidos", false), t(e, "buscar"));
        if (l.isEmpty()) return "No hay correos" + (Json.si(e, "solo_no_leidos", false) ? " sin leer." : " que coincidan.");
        StringBuilder b = new StringBuilder();
        int k = 1;
        for (Correo.Mensaje m : l) {
            String tx = m.texto.length() > 1200 ? m.texto.substring(0, 1200) + "…" : m.texto;
            b.append(k++).append(") De: ").append(m.de).append(" · Asunto: ").append(m.asunto).append(" · Fecha: ").append(m.fecha)
                    .append(m.leido ? "" : " · SIN LEER").append("\n").append(tx).append("\n\n");
        }
        return b.toString().trim();
    }

    private String mandaCorreo(Map<String, Object> e) throws Exception {
        if (!AccesosPC.tiene(AccesosPC.CORREO) && !puente.pideAcceso(AccesosPC.CORREO, "Para mandar el correo que me pides.")) return "Sin acceso al correo.";
        String para = t(e, "para");
        if (!para.contains("@")) return "En el PC no tengo tus contactos: dime la dirección de correo de " + para + ".";
        String asunto = t(e, "asunto"), texto = Json.texto(e, "texto", "");
        if (!puente.confirma("ENVIAR CORREO", "Para: " + para + "\nAsunto: " + asunto + "\n\n" + texto, "ENVIAR")) return "El usuario no ha querido mandarlo. No se ha enviado.";
        new Correo().envia(cuenta(), para, asunto, texto);
        return "Correo enviado a " + para + ".";
    }

    /** Ciudad aproximada por la conexion a internet (el PC no tiene GPS). */
    static String ubicacion() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://ipapi.co/json/").openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "LANA");
            StringBuilder b = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) b.append(l);
            }
            Map<String, Object> m = Json.objeto(b.toString());
            String ciudad = Json.texto(m, "city", ""), region = Json.texto(m, "region", ""), pais = Json.texto(m, "country_name", "");
            if (ciudad.isEmpty()) return "No sé dónde estás.";
            return "Por tu conexión a internet, estás más o menos en " + ciudad + (region.isEmpty() ? "" : ", " + region) + (pais.isEmpty() ? "" : " (" + pais + ")") + ".";
        } catch (Exception ex) {
            return "No sé dónde estás (sin conexión).";
        }
    }
}
