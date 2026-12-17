package com.lana.asistente;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.view.KeyEvent;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Lo que L.A.N.A puede hacer en el movil. Se ejecuta en el hilo de L.A.N.A (puede esperar al usuario). */
public class Herramientas implements Agente.Ejecutor {

    /** Lo que las herramientas piden a la pantalla. Bloquea hasta que el usuario responde. */
    public interface Puente {
        boolean pideAcceso(String acceso, String motivo);

        boolean confirma(String titulo, String detalle, String boton);

        /** Abre otra app; false si no hay ninguna para eso. */
        boolean abre(Intent i);

        /** Modo burbuja: true para flotar encima de las apps (pide lo que falte), false para quitarla. Devuelve si lo ha hecho. */
        boolean flota(boolean activar);

        /** Esconde un momento (o vuelve a mostrar) la burbuja y su bocadillo, para que no salgan en la captura. */
        void escondeBurbuja(boolean esconder);
    }

    private static final String SIN_APP = "No hay ninguna app en el móvil que pueda hacer eso.";

    private static final Locale ES = new Locale("es", "ES");
    private final Context ctx;
    private final Puente puente;
    private Agente.Memoria memoria;

    public Herramientas(Context c, Puente p) {
        ctx = c.getApplicationContext();
        puente = p;
    }

    public void memoria(Agente.Memoria m) {
        memoria = m;
    }

    private Archivo archivo;

    public void archivo(Archivo a) {
        archivo = a;
    }

    /** Quien mira las capturas (una IA con vision), o null. */
    public volatile Vista.Ojos ojos;

    private boolean asegura(String acceso, String motivo) {
        if (Accesos.tiene(ctx, acceso)) return true;
        return puente.pideAcceso(acceso, motivo) && Accesos.tiene(ctx, acceso);
    }

    private static String sinAcceso(String acceso) {
        return "Sin acceso a " + Accesos.nombre(acceso).toLowerCase(ES) + ": el usuario no lo ha concedido.";
    }

    private static String t(Map<String, Object> e, String k) {
        return Json.texto(e, k, "").trim();
    }

    @Override
    public String ejecuta(String nombre, Map<String, Object> e) throws Exception {
        switch (nombre) {
            case "pedir_acceso": {
                String a = t(e, "acceso");
                if (Accesos.tiene(ctx, a)) return "Ya tenías acceso a " + a + ".";
                boolean ok = puente.pideAcceso(a, t(e, "motivo"));
                return ok && Accesos.tiene(ctx, a) ? "Concedido: ya tienes acceso a " + a + "." : "No lo ha concedido.";
            }
            case "recordar": return memoria == null ? "Sin memoria." : memoria.recuerda(t(e, "nota"));
            case "olvidar": return memoria == null ? "Sin memoria." : memoria.olvida(t(e, "texto"));
            case "estado_movil": return estado();
            case "buscar_contacto": {
                if (!asegura(Accesos.CONTACTOS, "Para buscar a " + t(e, "nombre") + " en tu agenda.")) return sinAcceso(Accesos.CONTACTOS);
                List<String[]> l = contactos(t(e, "nombre"), 5);
                if (l.isEmpty()) return "No hay ningún contacto que se llame así.";
                StringBuilder b = new StringBuilder();
                for (String[] c : l) b.append(c[0]).append(": ").append(c[1].isEmpty() ? "sin teléfono" : c[1]).append(c[2].isEmpty() ? "" : " · " + c[2]).append('\n');
                return b.toString().trim();
            }
            case "leer_correo": return leeCorreo(e);
            case "enviar_correo": return mandaCorreo(e);
            case "leer_mensajes": return leeMensajes(e);
            case "responder_mensaje": return responde(e);
            case "whatsapp_nuevo": return whatsapp(e);
            case "llamar": return llama(e);
            case "ver_calendario": return calendario(e);
            case "crear_evento": return creaEvento(e);
            case "poner_alarma": {
                int h = (int) Json.numero(e, "hora", 7), m = (int) Json.numero(e, "minuto", 0);
                Intent i = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                if (!t(e, "etiqueta").isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, t(e, "etiqueta"));
                if (!puente.abre(i)) return SIN_APP;
                return String.format(ES, "Alarma puesta a las %02d:%02d.", h, m);
            }
            case "temporizador": {
                int s = (int) Json.numero(e, "segundos", 60);
                Intent i = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                if (!t(e, "etiqueta").isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, t(e, "etiqueta"));
                if (!puente.abre(i)) return SIN_APP;
                return "Temporizador de " + (s >= 60 ? (s / 60) + " min " + (s % 60 > 0 ? (s % 60) + " s" : "") : s + " s").trim() + " en marcha.";
            }
            case "abrir": return abre(t(e, "que"));
            case "modo_burbuja": return burbuja(e);
            case "ver_pantalla": return verPantalla(t(e, "pregunta"), Json.si(e, "captura", false));
            case "usar_pantalla": {
                if (!asegura(Accesos.PANTALLA, "Para moverme por el móvil como me pides.")) return sinAcceso(Accesos.PANTALLA);
                Pantalla p = esperaPantalla();
                if (p == null) return "El servicio de la pantalla no está en marcha: apágalo y vuelve a encenderlo en Ajustes > Accesibilidad > L.A.N.A.";
                String accion = t(e, "accion");
                if (accion.equals("escribir") && t(e, "texto").isEmpty()) return "¿Qué escribo?";
                return p.accion(accion, t(e, "texto"));
            }
            case "buscar_en": {
                String q = Uri.encode(t(e, "consulta"));
                String d = t(e, "donde");
                Uri u = d.equals("youtube") ? Uri.parse("https://www.youtube.com/results?search_query=" + q)
                        : d.equals("mapas") ? Uri.parse("geo:0,0?q=" + q) : Uri.parse("https://www.google.com/search?q=" + q);
                return puente.abre(new Intent(Intent.ACTION_VIEW, u)) ? "Abierto." : SIN_APP;
            }
            case "musica": return musica(t(e, "accion"));
            case "volumen": {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int n = (int) Math.max(0, Math.min(100, Json.numero(e, "nivel", 50)));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * n / 100f), AudioManager.FLAG_SHOW_UI);
                return "Volumen al " + n + " %.";
            }
            case "linterna": return linterna(Json.si(e, "encender", true));
            case "ubicacion": return ubicacion();
            case "buscar_archivo": {
                if (archivo == null) return "No hay archivo.";
                long dias = Json.numero(e, "dias", 0), ahora = System.currentTimeMillis();
                List<Archivo.Entrada> l = archivo.busca(t(e, "consulta"), dias > 0 ? ahora - dias * 86400_000L : 0, ahora, 8);
                return l.isEmpty() ? "No hay nada sobre eso en el archivo." : Archivo.cuenta(l);
            }
            default: return "No sé hacer «" + nombre + "».";
        }
    }

    // ---------------- estado ----------------
    private String estado() {
        StringBuilder b = new StringBuilder();
        b.append(new SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", ES).format(new Date()));
        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            b.append(". Batería: ").append(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).append(" %");
            if (bm.isCharging()) b.append(" (cargando)");
        }
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        String red = "sin conexión";
        if (cm != null) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (nc != null) red = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi" : nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "datos móviles" : "conectado";
        }
        b.append(". Conexión: ").append(red).append('.');
        return b.toString();
    }

    // ---------------- contactos ----------------
    /** {nombre, telefonos, correos} */
    List<String[]> contactos(String nombre, int max) {
        List<String[]> r = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        String sel = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " LIKE ?";
        String[] args = {"%" + nombre + "%"};
        try (Cursor c = cr.query(ContactsContract.Contacts.CONTENT_URI, new String[]{ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY},
                sel, args, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " ASC")) {
            while (c != null && c.moveToNext() && r.size() < max) {
                String id = c.getString(0), nom = c.getString(1);
                LinkedHashSet<String> tels = new LinkedHashSet<>(), mails = new LinkedHashSet<>();
                try (Cursor p = cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID + "=?", new String[]{id}, null)) {
                    while (p != null && p.moveToNext()) tels.add(p.getString(0).replaceAll("[\\s-]", ""));
                }
                try (Cursor m = cr.query(ContactsContract.CommonDataKinds.Email.CONTENT_URI, new String[]{ContactsContract.CommonDataKinds.Email.ADDRESS},
                        ContactsContract.CommonDataKinds.Email.CONTACT_ID + "=?", new String[]{id}, null)) {
                    while (m != null && m.moveToNext()) mails.add(m.getString(0));
                }
                r.add(new String[]{nom, String.join(", ", tels), String.join(", ", mails)});
            }
        }
        return r;
    }

    /** Numero para WhatsApp/llamadas: si es un nombre, lo busca en la agenda. Devuelve {numero, nombre} o null. */
    private String[] numero(String para) throws Exception {
        String digitos = para.replaceAll("[^0-9+]", "");
        if (digitos.replace("+", "").length() >= 6 && para.replaceAll("[0-9+\\s().-]", "").isEmpty()) return new String[]{digitos, para};
        if (!asegura(Accesos.CONTACTOS, "Para encontrar el número de " + para + ".")) throw new Exception(sinAcceso(Accesos.CONTACTOS));
        for (String[] c : contactos(para, 3)) {
            if (!c[1].isEmpty()) return new String[]{c[1].split(",")[0].trim(), c[0]};
        }
        return null;
    }

    static String internacional(String n) {
        String d = n.replaceAll("[^0-9+]", "");
        if (d.startsWith("+")) return d.substring(1).replace("+", "");
        if (d.startsWith("00")) return d.substring(2);
        if (d.length() == 9 && "6789".indexOf(d.charAt(0)) >= 0) return "34" + d;   // movil o fijo de Espana
        return d;
    }

    private String whatsapp(Map<String, Object> e) throws Exception {
        String[] n = numero(t(e, "para"));
        if (n == null) return "No encuentro el número de " + t(e, "para") + " en tus contactos.";
        Uri u = Uri.parse("https://api.whatsapp.com/send?phone=" + internacional(n[0]) + "&text=" + Uri.encode(t(e, "texto")));
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        PackageManager pm = ctx.getPackageManager();
        for (String p : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try {
                pm.getPackageInfo(p, 0);
                i.setPackage(p);
                break;
            } catch (PackageManager.NameNotFoundException ex) {
                // siguiente
            }
        }
        if (!puente.abre(i)) return "No he podido abrir WhatsApp (¿está instalado?).";
        return "He abierto WhatsApp con el mensaje para " + n[1] + ". Falta que el usuario pulse enviar.";
    }

    private String llama(Map<String, Object> e) throws Exception {
        String[] n = numero(t(e, "para"));
        if (n == null) return "No encuentro el número de " + t(e, "para") + ".";
        if (!puente.abre(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n[0]))))) return SIN_APP;
        return "He marcado el número de " + n[1] + " (" + n[0] + "); falta que pulse llamar.";
    }

    // ---------------- correo ----------------
    private Correo.Cuenta cuenta() {
        Correo.Cuenta c = Correo.cuenta(Caja.saca(ctx, "correo_email"), Caja.saca(ctx, "correo_clave"));
        String ih = ctx.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString("imap", "");
        String sh = ctx.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString("smtp", "");
        if (!ih.isEmpty()) c.imapHost = ih;
        if (!sh.isEmpty()) c.smtpHost = sh;
        return c;
    }

    private String leeCorreo(Map<String, Object> e) throws Exception {
        if (!asegura(Accesos.CORREO, "Para leer tu correo.")) return sinAcceso(Accesos.CORREO);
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
        if (!asegura(Accesos.CORREO, "Para mandar el correo que me pides.")) return sinAcceso(Accesos.CORREO);
        String para = t(e, "para");
        if (!para.contains("@")) {
            if (!asegura(Accesos.CONTACTOS, "Para encontrar el correo de " + para + ".")) return sinAcceso(Accesos.CONTACTOS);
            String encontrado = null;
            for (String[] c : contactos(para, 3)) {
                if (!c[2].isEmpty()) {
                    encontrado = c[2].split(",")[0].trim();
                    break;
                }
            }
            if (encontrado == null) return "No encuentro el correo de " + para + " en tus contactos.";
            para = encontrado;
        }
        String asunto = t(e, "asunto"), texto = Json.texto(e, "texto", "");
        if (!puente.confirma("ENVIAR CORREO", "Para: " + para + "\nAsunto: " + asunto + "\n\n" + texto, "ENVIAR")) return "El usuario no ha querido mandarlo. No se ha enviado.";
        new Correo().envia(cuenta(), para, asunto, texto);
        return "Correo enviado a " + para + ".";
    }

    // ---------------- mensajes (notificaciones) ----------------
    private String leeMensajes(Map<String, Object> e) {
        if (!asegura(Accesos.MENSAJES, "Para leer los mensajes que te llegan.")) return sinAcceso(Accesos.MENSAJES);
        int n = (int) Math.max(1, Math.min(30, Json.numero(e, "cantidad", 10)));
        List<Avisos.Aviso> l = Avisos.lista(t(e, "app"), t(e, "chat"), n);
        if (l.isEmpty()) return "No me ha llegado ningún mensaje así desde que tengo el acceso (solo veo los que llegan como notificación).";
        StringBuilder b = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("d/M HH:mm", ES);
        for (Avisos.Aviso a : l) {
            b.append("[").append(a.app).append(" · ").append(f.format(new Date(a.cuando))).append("] ").append(a.chat).append(": ").append(a.texto)
                    .append(a.responder != null ? " (se puede responder)" : "").append('\n');
        }
        return b.toString().trim();
    }

    private String responde(Map<String, Object> e) throws Exception {
        if (!asegura(Accesos.MENSAJES, "Para responder a ese mensaje.")) return sinAcceso(Accesos.MENSAJES);
        Avisos.Aviso a = Avisos.paraResponder(t(e, "chat"));
        if (a == null) return "No tengo ningún mensaje reciente de «" + t(e, "chat") + "» que se pueda responder. Usa whatsapp_nuevo para escribirle.";
        String texto = Json.texto(e, "texto", "");
        if (!puente.confirma("RESPONDER EN " + a.app.toUpperCase(ES), "A: " + a.chat + "\nSu último mensaje: " + a.texto + "\n\nRespuesta: " + texto, "ENVIAR")) {
            return "El usuario no ha querido mandarlo. No se ha enviado.";
        }
        try {
            Avisos.responde(ctx, a, texto);
        } catch (android.app.PendingIntent.CanceledException ex) {
            return "La notificación ya no existe (la han abierto o borrado): no se ha podido responder. Usa whatsapp_nuevo.";
        }
        return "Respondido a " + a.chat + " en " + a.app + ".";
    }

    // ---------------- calendario ----------------
    private String calendario(Map<String, Object> e) {
        if (!asegura(Accesos.CALENDARIO, "Para ver tus próximos eventos.")) return sinAcceso(Accesos.CALENDARIO);
        int dias = (int) Math.max(1, Math.min(31, Json.numero(e, "dias", 7)));
        long ini = System.currentTimeMillis() - 3600_000L, fin = ini + dias * 86400_000L;
        Uri.Builder u = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, ini);
        ContentUris.appendId(u, fin);
        StringBuilder b = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("EEE d/M HH:mm", ES), fd = new SimpleDateFormat("EEE d/M", ES);
        int n = 0;
        try (Cursor c = ctx.getContentResolver().query(u.build(), new String[]{CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION}, null, null, CalendarContract.Instances.BEGIN + " ASC")) {
            while (c != null && c.moveToNext() && n < 30) {
                boolean todo = c.getInt(3) == 1;
                b.append(todo ? fd.format(new Date(c.getLong(1))) + " (todo el día)" : f.format(new Date(c.getLong(1))) + "-" + new SimpleDateFormat("HH:mm", ES).format(new Date(c.getLong(2))))
                        .append(": ").append(c.getString(0));
                String lugar = c.getString(4);
                if (lugar != null && !lugar.isEmpty()) b.append(" · ").append(lugar);
                b.append('\n');
                n++;
            }
        }
        return n == 0 ? "No hay nada en el calendario en los próximos " + dias + " días." : b.toString().trim();
    }

    private String creaEvento(Map<String, Object> e) throws Exception {
        if (!asegura(Accesos.CALENDARIO, "Para apuntarte esa cita.")) return sinAcceso(Accesos.CALENDARIO);
        Date ini = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", ES).parse(t(e, "inicio"));
        long min = Math.max(5, Json.numero(e, "minutos", 60));
        long cal = -1;
        try (Cursor c = ctx.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, new String[]{CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY},
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=" + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR + " AND " + CalendarContract.Calendars.VISIBLE + "=1", null, null)) {
            while (c != null && c.moveToNext()) {
                if (cal < 0 || c.getInt(1) == 1) cal = c.getLong(0);
                if (c.getInt(1) == 1) break;
            }
        }
        if (cal < 0) return "No hay ningún calendario donde se pueda escribir en este móvil.";
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Events.CALENDAR_ID, cal);
        v.put(CalendarContract.Events.TITLE, t(e, "titulo"));
        v.put(CalendarContract.Events.DTSTART, ini.getTime());
        v.put(CalendarContract.Events.DTEND, ini.getTime() + min * 60_000L);
        v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
        if (!t(e, "lugar").isEmpty()) v.put(CalendarContract.Events.EVENT_LOCATION, t(e, "lugar"));
        Uri u = ctx.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, v);
        if (u == null) return "El calendario no ha dejado apuntarlo.";
        return "Apuntado: " + t(e, "titulo") + ", " + new SimpleDateFormat("EEEE d 'de' MMMM 'a las' HH:mm", ES).format(ini) + ".";
    }

    // ---------------- abrir apps ----------------
    private String abre(String que) {
        String q = Correo.normal(que);
        if (q.isEmpty()) return "¿Qué abro?";
        if (q.startsWith("http://") || q.startsWith("https://") || q.matches("[a-z0-9.-]+\\.(com|es|org|net|io|dev|app)(/.*)?")) {
            String url = que.trim().startsWith("http") ? que.trim() : "https://" + que.trim();
            return puente.abre(new Intent(Intent.ACTION_VIEW, Uri.parse(url))) ? "Abierto " + url + "." : SIN_APP;
        }
        if (q.equals("ajustes") || q.equals("configuracion")) {
            return puente.abre(new Intent(Settings.ACTION_SETTINGS)) ? "Abiertos los ajustes." : SIN_APP;
        }
        PackageManager pm = ctx.getPackageManager();
        Intent lanz = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        ResolveInfo mejor = null;
        int puntos = 0;
        for (ResolveInfo ri : pm.queryIntentActivities(lanz, 0)) {
            String n = Correo.normal(ri.loadLabel(pm).toString());
            int p = n.equals(q) ? 3 : n.startsWith(q) ? 2 : n.contains(q) || q.contains(n) ? 1 : 0;
            if (p > puntos) {
                puntos = p;
                mejor = ri;
            }
        }
        if (mejor == null) return "No encuentro ninguna app que se llame «" + que + "».";
        Intent i = pm.getLaunchIntentForPackage(mejor.activityInfo.packageName);
        if (i == null) return "Esa app no se puede abrir.";
        if (!puente.abre(i)) return "No se ha podido abrir.";
        return "Abierta " + mejor.loadLabel(pm) + ".";
    }

    // ---------------- modo burbuja ----------------
    private String burbuja(Map<String, Object> e) {
        boolean activar = Json.si(e, "activar", true);
        if (!activar) {
            puente.flota(false);
            return "Burbuja quitada: ya no floto encima de las apps.";
        }
        if (!puente.flota(true))
            return "No me he podido poner en burbuja: hace falta que me dejes «Mostrar sobre otras apps» y el micrófono.";
        String app = t(e, "abrir"), r = "Hecho: ya estoy en modo burbuja, flotando encima de tus apps. Tócame para hablarme y arrástrame donde quieras.";
        if (!app.isEmpty()) {
            String a = abre(app);
            if (!a.startsWith("Abiert")) r += " " + a;
            else r = "Hecho: floto encima de " + a.replaceFirst("^Abiert[ao]s? ", "").replaceAll("\\.$", "") + ". Tócame para hablarme.";
        } else puente.abre(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
        return r;
    }

    // ---------------- ver la pantalla ----------------
    /** El servicio tarda un poco en conectarse justo despues de activarlo. */
    private static Pantalla esperaPantalla() {
        for (int i = 0; i < 30 && Pantalla.activa == null; i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException x) {
                break;
            }
        }
        return Pantalla.activa;
    }

    private String verPantalla(String pregunta, boolean captura) {
        if (!asegura(Accesos.PANTALLA, "Para ver lo que hay en tu pantalla.")) return sinAcceso(Accesos.PANTALLA);
        Pantalla p = esperaPantalla();
        if (p == null) return "El servicio de la pantalla no está en marcha: apágalo y vuelve a encenderlo en Ajustes > Accesibilidad > L.A.N.A.";
        String texto = p.lee();
        if (texto == null) return "Ahora mismo no puedo ver la pantalla.";
        StringBuilder b = new StringBuilder(texto);
        if (texto.contains("(es mi propia pantalla)"))
            b.append("\n(Nota: delante está la pantalla de L.A.N.A. Para que mire otra app, que la abra y me hable desde la burbuja flotante.)");
        int lineas = texto.split("\n").length;
        String q = pregunta.toLowerCase(ES);
        boolean ver = captura || lineas < 6 || q.matches(".*(foto|imagen|imágen|dibujo|color|ves|aspecto|gráfic|grafic|mapa|cara|qué se ve|que se ve|captura).*");
        if (ver && !"leer".equals(pregunta)) {
            Vista.Ojos o = ojos;
            if (o == null) b.append("\n(No he mirado la imagen: para eso necesito un cerebro que vea, como Groq.)");
            else {
                puente.escondeBurbuja(true);
                byte[] jpeg;
                try {
                    Thread.sleep(250);
                    jpeg = p.captura();
                } catch (InterruptedException x) {
                    jpeg = null;
                } finally {
                    puente.escondeBurbuja(false);
                }
                if (jpeg == null) b.append("\n(No he podido sacar la captura: hace falta Android 11 o más.)");
                else try {
                    b.append("\nLO QUE SE VE EN LA CAPTURA: ").append(o.mira(jpeg, pregunta));
                } catch (Exception x) {
                    b.append("\n(No he podido analizar la imagen: ").append(x.getMessage()).append(")");
                }
            }
        }
        return b.toString();
    }

    private String musica(String accion) {
        int k;
        switch (accion) {
            case "pausar": k = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "siguiente": k = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "anterior": k = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            default: k = KeyEvent.KEYCODE_MEDIA_PLAY;
        }
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
        return "Hecho (" + accion + ").";
    }

    private String linterna(boolean on) throws Exception {
        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        for (String id : cm.getCameraIdList()) {
            Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (Boolean.TRUE.equals(f)) {
                cm.setTorchMode(id, on);
                return on ? "Linterna encendida." : "Linterna apagada.";
            }
        }
        return "Este móvil no tiene linterna.";
    }

    @SuppressWarnings({"deprecation", "MissingPermission"})
    private String ubicacion() throws Exception {
        if (!asegura(Accesos.UBICACION, "Para saber en qué ciudad estás.")) return sinAcceso(Accesos.UBICACION);
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        Location mejor = null;
        for (String p : lm.getProviders(true)) {
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (mejor == null || l.getTime() > mejor.getTime())) mejor = l;
        }
        if ((mejor == null || System.currentTimeMillis() - mejor.getTime() > 30 * 60_000L) && Build.VERSION.SDK_INT >= 30) {
            final AtomicReference<Location> ref = new AtomicReference<>();
            final CountDownLatch fin = new CountDownLatch(1);
            String prov = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : LocationManager.GPS_PROVIDER;
            lm.getCurrentLocation(prov, null, ctx.getMainExecutor(), l -> {
                ref.set(l);
                fin.countDown();
            });
            fin.await(12, TimeUnit.SECONDS);
            if (ref.get() != null) mejor = ref.get();
        }
        if (mejor == null) return "No consigo la ubicación (¿está activada en el móvil?).";
        String sitio = String.format(Locale.US, "%.4f, %.4f", mejor.getLatitude(), mejor.getLongitude());
        if (Geocoder.isPresent()) {
            try {
                List<Address> a = new Geocoder(ctx, ES).getFromLocation(mejor.getLatitude(), mejor.getLongitude(), 1);
                if (a != null && !a.isEmpty()) {
                    Address d = a.get(0);
                    sitio = (d.getLocality() != null ? d.getLocality() + ", " : "") + (d.getAdminArea() != null ? d.getAdminArea() + ", " : "")
                            + (d.getCountryName() != null ? d.getCountryName() : "") + " (" + sitio + ")";
                }
            } catch (java.io.IOException ex) {
                // sin nombre de ciudad
            }
        }
        return "El móvil está en " + sitio + ", con unos " + Math.round(mejor.getAccuracy()) + " m de precisión.";
    }
}
