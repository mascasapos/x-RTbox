package com.lana.asistente;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Correo por IMAP (leer, sin marcar como leido) y SMTP (mandar), con la direccion y una contrasena de
 * aplicacion. Sin dependencias de Android.
 */
public class Correo {

    public static final class Cuenta {
        public String email = "", clave = "";
        public String imapHost = "";
        public int imapPort = 993;
        public String smtpHost = "";
        public int smtpPort = 465;
        public boolean smtpStartTls = false;   // 587 con STARTTLS
        public String proveedor = "";
    }

    public static final class Mensaje {
        public long uid;
        public String de = "", asunto = "", fecha = "", texto = "";
        public boolean leido;
    }

    /** Como se abren las conexiones (las pruebas lo cambian por sockets sin cifrar). */
    public interface Conexiones {
        Socket abre(String host, int port, boolean ssl) throws IOException;

        Socket cifra(Socket s, String host, int port) throws IOException;
    }

    public static final Conexiones REALES = new Conexiones() {
        @Override
        public Socket abre(String host, int port, boolean ssl) throws IOException {
            Socket s = ssl ? SSLSocketFactory.getDefault().createSocket() : new Socket();
            s.connect(new InetSocketAddress(host, port), 15000);
            s.setSoTimeout(30000);
            if (s instanceof SSLSocket) ((SSLSocket) s).startHandshake();
            return s;
        }

        @Override
        public Socket cifra(Socket s, String host, int port) throws IOException {
            SSLSocket t = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, host, port, true);
            t.setSoTimeout(30000);
            t.startHandshake();
            return t;
        }
    };

    private final Conexiones con;

    public Correo() {
        this(REALES);
    }

    public Correo(Conexiones c) {
        con = c;
    }

    /** Servidores segun el dominio de la direccion. */
    public static Cuenta cuenta(String email, String clave) {
        Cuenta c = new Cuenta();
        c.email = email.trim();
        c.clave = clave.replace(" ", "");   // las de aplicacion de Google se muestran con espacios
        String dom = c.email.contains("@") ? c.email.substring(c.email.indexOf('@') + 1).toLowerCase(Locale.ROOT) : "";
        switch (dom) {
            case "gmail.com":
            case "googlemail.com":
                c.proveedor = "gmail";
                c.imapHost = "imap.gmail.com";
                c.smtpHost = "smtp.gmail.com";
                break;
            case "outlook.com":
            case "outlook.es":
            case "hotmail.com":
            case "hotmail.es":
            case "live.com":
            case "live.es":
            case "msn.com":
                c.proveedor = "outlook";
                c.imapHost = "outlook.office365.com";
                c.smtpHost = "smtp-mail.outlook.com";
                c.smtpPort = 587;
                c.smtpStartTls = true;
                break;
            case "yahoo.com":
            case "yahoo.es":
                c.proveedor = "yahoo";
                c.imapHost = "imap.mail.yahoo.com";
                c.smtpHost = "smtp.mail.yahoo.com";
                break;
            case "icloud.com":
            case "me.com":
            case "mac.com":
                c.proveedor = "icloud";
                c.imapHost = "imap.mail.me.com";
                c.smtpHost = "smtp.mail.me.com";
                c.smtpPort = 587;
                c.smtpStartTls = true;
                break;
            case "gmx.es":
            case "gmx.com":
                c.proveedor = "gmx";
                c.imapHost = "imap.gmx.com";
                c.smtpHost = "mail.gmx.com";
                c.smtpPort = 587;
                c.smtpStartTls = true;
                break;
            default:
                c.proveedor = "otro";
                c.imapHost = "imap." + dom;
                c.smtpHost = "smtp." + dom;
        }
        return c;
    }

    public static String ayudaClave(Cuenta c) {
        switch (c.proveedor) {
            case "gmail":
                return "Gmail necesita una contraseña de aplicación (no la normal): actívala en myaccount.google.com/apppasswords, con la verificación en dos pasos encendida.";
            case "icloud":
                return "iCloud necesita una contraseña específica de app: créala en account.apple.com > Inicio de sesión y seguridad.";
            case "yahoo":
                return "Yahoo necesita una contraseña de aplicación: créala en la seguridad de tu cuenta de Yahoo.";
            case "outlook":
                return "Outlook/Hotmail puede no permitir entrar con contraseña desde otras apps; si falla, usa una contraseña de aplicación o una cuenta de Gmail.";
            default:
                return "Revisa la dirección y la contraseña (si tu correo la tiene, usa una contraseña de aplicación).";
        }
    }

    // =====================================================================
    //  IMAP
    // =====================================================================
    private static final class Imap {
        final Socket s;
        final InputStream in;
        final OutputStream out;
        int n = 0;

        Imap(Socket s) throws IOException {
            this.s = s;
            in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
        }

        /** Una respuesta sin etiqueta: el texto de sus lineas y los literales {n} que traiga. */
        static final class Linea {
            final StringBuilder texto = new StringBuilder();
            final List<byte[]> literales = new ArrayList<>();
        }

        String lineaCruda() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > 1_000_000) throw new IOException("Respuesta IMAP demasiado larga");
            }
            if (c < 0 && b.size() == 0) throw new IOException("El servidor de correo ha cerrado la conexión");
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }

        private static final Pattern LIT = Pattern.compile("\\{(\\d+)\\}$");

        /** Lee una respuesta entera (con sus literales). */
        Linea respuesta() throws IOException {
            Linea r = new Linea();
            while (true) {
                String l = lineaCruda();
                r.texto.append(l);
                Matcher m = LIT.matcher(l);
                if (!m.find()) return r;
                int len = Integer.parseInt(m.group(1));
                byte[] lit = new byte[len];
                int got = 0;
                while (got < len) {
                    int k = in.read(lit, got, len - got);
                    if (k < 0) throw new IOException("Conexión cortada leyendo el correo");
                    got += k;
                }
                r.literales.add(lit);
                r.texto.append("\u0001");   // marca donde iba el literal
            }
        }

        List<Linea> orden(String cmd) throws IOException {
            String tag = "L" + (++n);
            out.write((tag + " " + cmd + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            List<Linea> r = new ArrayList<>();
            while (true) {
                Linea l = respuesta();
                String t = l.texto.toString();
                if (t.startsWith(tag + " ")) {
                    String resto = t.substring(tag.length() + 1);
                    if (!resto.startsWith("OK")) throw new ErrorCorreo(resto, resto.contains("AUTHENTICATIONFAILED") || resto.toUpperCase(Locale.ROOT).contains("LOGIN") || resto.toUpperCase(Locale.ROOT).contains("AUTH"));
                    return r;
                }
                r.add(l);
            }
        }

        void cierra() {
            try {
                out.write(("L" + (++n) + " LOGOUT\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                // da igual
            }
            try {
                s.close();
            } catch (IOException e) {
                // da igual
            }
        }
    }

    public static final class ErrorCorreo extends IOException {
        public final boolean deClave;

        ErrorCorreo(String m, boolean deClave) {
            super(m);
            this.deClave = deClave;
        }
    }

    static String comillas(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private Imap entraImap(Cuenta c) throws IOException {
        Imap im = new Imap(con.abre(c.imapHost, c.imapPort, true));
        String saludo = im.lineaCruda();
        if (!saludo.startsWith("* OK") && !saludo.startsWith("* PREAUTH")) {
            im.cierra();
            throw new IOException("El servidor de correo no saluda bien: " + saludo);
        }
        try {
            im.orden("LOGIN " + comillas(c.email) + " " + comillas(c.clave));
        } catch (ErrorCorreo e) {
            im.cierra();
            throw new ErrorCorreo("El correo no acepta la contraseña. " + ayudaClave(c), true);
        }
        return im;
    }

    /** Comprueba que se puede entrar (al dar el acceso). */
    public void comprueba(Cuenta c) throws IOException {
        Imap im = entraImap(c);
        im.cierra();
    }

    private static final Pattern UID = Pattern.compile("UID (\\d+)");
    private static final Pattern FLAGS = Pattern.compile("FLAGS \\(([^)]*)\\)");

    /** Ultimos correos de la bandeja de entrada, del mas nuevo al mas viejo. No los marca como leidos. */
    public List<Mensaje> lee(Cuenta c, int cuantos, boolean soloNoLeidos, String buscar) throws IOException {
        cuantos = Math.max(1, Math.min(10, cuantos));
        String filtro = normal(buscar);
        Imap im = entraImap(c);
        try {
            im.orden("EXAMINE INBOX");   // solo lectura
            List<Long> uids = new ArrayList<>();
            for (Imap.Linea l : im.orden("UID SEARCH " + (soloNoLeidos ? "UNSEEN" : "ALL"))) {
                String t = l.texto.toString();
                if (!t.startsWith("* SEARCH")) continue;
                for (String x : t.substring(8).trim().split("\\s+")) {
                    if (!x.isEmpty()) {
                        try {
                            uids.add(Long.parseLong(x));
                        } catch (NumberFormatException e) {
                            // nada
                        }
                    }
                }
            }
            java.util.Collections.sort(uids);
            int mirar = filtro.isEmpty() ? cuantos : 60;
            List<Long> ultimos = uids.subList(Math.max(0, uids.size() - mirar), uids.size());
            if (ultimos.isEmpty()) return new ArrayList<>();
            StringBuilder set = new StringBuilder();
            for (Long u : ultimos) set.append(set.length() > 0 ? "," : "").append(u);
            Map<Long, Mensaje> porUid = new LinkedHashMap<>();
            for (Imap.Linea l : im.orden("UID FETCH " + set + " (UID FLAGS BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)])")) {
                String t = l.texto.toString();
                Matcher mu = UID.matcher(t);
                if (!t.contains("FETCH") || !mu.find() || l.literales.isEmpty()) continue;
                Mensaje m = new Mensaje();
                m.uid = Long.parseLong(mu.group(1));
                Matcher mf = FLAGS.matcher(t);
                m.leido = mf.find() && mf.group(1).contains("\\Seen");
                Map<String, String> h = Mime.cabeceras(l.literales.get(0));
                m.de = Mime.decodifica(h.getOrDefault("from", ""));
                m.asunto = Mime.decodifica(h.getOrDefault("subject", ""));
                m.fecha = h.getOrDefault("date", "").trim();
                porUid.put(m.uid, m);
            }
            List<Mensaje> elegidos = new ArrayList<>();
            for (int k = ultimos.size() - 1; k >= 0 && elegidos.size() < cuantos; k--) {
                Mensaje m = porUid.get(ultimos.get(k));
                if (m == null) continue;
                if (!filtro.isEmpty() && !normal(m.de + " " + m.asunto).contains(filtro)) continue;
                elegidos.add(m);
            }
            for (Mensaje m : elegidos) {
                for (Imap.Linea l : im.orden("UID FETCH " + m.uid + " (UID BODY.PEEK[]<0.40000>)")) {
                    if (l.literales.isEmpty() || !l.texto.toString().contains("FETCH")) continue;
                    m.texto = Mime.textoDe(l.literales.get(0));
                }
            }
            return elegidos;
        } finally {
            im.cierra();
        }
    }

    static String normal(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).trim();
    }

    // =====================================================================
    //  SMTP
    // =====================================================================
    private static final class Smtp {
        Socket s;
        InputStream in;
        OutputStream out;

        Smtp(Socket s) throws IOException {
            usa(s);
        }

        void usa(Socket x) throws IOException {
            s = x;
            in = new BufferedInputStream(x.getInputStream());
            out = x.getOutputStream();
        }

        String linea() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0 && c != '\n') if (c != '\r') b.write(c);
            if (c < 0 && b.size() == 0) throw new IOException("El servidor de correo ha cerrado la conexión");
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }

        /** Lee la respuesta (varias lineas "250-...") y comprueba el codigo. */
        String espera(String... codigos) throws IOException {
            StringBuilder todo = new StringBuilder();
            String l;
            do {
                l = linea();
                todo.append(l).append('\n');
            } while (l.length() >= 4 && l.charAt(3) == '-');
            for (String c : codigos) if (l.startsWith(c)) return todo.toString();
            throw new ErrorCorreo(todo.toString().trim(), l.startsWith("535") || l.startsWith("534") || l.startsWith("530"));
        }

        String orden(String cmd, String... codigos) throws IOException {
            out.write((cmd + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            return espera(codigos);
        }
    }

    public void envia(Cuenta c, String para, String asunto, String texto) throws IOException {
        if (!para.matches("[^@\\s<>]+@[^@\\s<>]+\\.[^@\\s<>]+")) throw new IOException("La dirección «" + para + "» no parece un correo.");
        Smtp sm = new Smtp(con.abre(c.smtpHost, c.smtpPort, !c.smtpStartTls));
        try {
            sm.espera("220");
            sm.orden("EHLO lana.movil", "250");
            if (c.smtpStartTls) {
                sm.orden("STARTTLS", "220");
                sm.usa(con.cifra(sm.s, c.smtpHost, c.smtpPort));
                sm.orden("EHLO lana.movil", "250");
            }
            String plano = "\0" + c.email + "\0" + c.clave;
            try {
                sm.orden("AUTH PLAIN " + Base64.getEncoder().encodeToString(plano.getBytes(StandardCharsets.UTF_8)), "235");
            } catch (ErrorCorreo e) {
                throw new ErrorCorreo("El correo no acepta la contraseña para enviar. " + ayudaClave(c), true);
            }
            sm.orden("MAIL FROM:<" + c.email + ">", "250");
            sm.orden("RCPT TO:<" + para + ">", "250", "251");
            sm.orden("DATA", "354");
            sm.out.write(mensaje(c.email, para, asunto, texto));
            sm.out.write(".\r\n".getBytes(StandardCharsets.US_ASCII));
            sm.out.flush();
            sm.espera("250");
            try {
                sm.orden("QUIT", "221");
            } catch (IOException e) {
                // ya se ha mandado
            }
        } finally {
            try {
                sm.s.close();
            } catch (IOException e) {
                // da igual
            }
        }
    }

    static byte[] mensaje(String de, String para, String asunto, String texto) {
        StringBuilder h = new StringBuilder();
        h.append("From: ").append(de).append("\r\n");
        h.append("To: ").append(para).append("\r\n");
        h.append("Subject: ").append(Mime.codifica(asunto)).append("\r\n");
        h.append("Date: ").append(new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(new Date())).append("\r\n");
        h.append("Message-ID: <").append(UUID.randomUUID()).append("@lana.movil>\r\n");
        h.append("MIME-Version: 1.0\r\n");
        h.append("Content-Type: text/plain; charset=UTF-8\r\n");
        h.append("Content-Transfer-Encoding: base64\r\n\r\n");
        String b64 = Base64.getMimeEncoder(76, "\r\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(texto.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        h.append(b64).append("\r\n");
        return h.toString().getBytes(StandardCharsets.UTF_8);
    }

    // =====================================================================
    //  MIME: lo justo para sacar el texto de un correo
    // =====================================================================
    public static final class Mime {
        private Mime() {
        }

        static int finCabeceras(byte[] d) {
            for (int i = 0; i + 1 < d.length; i++) {
                if (d[i] == '\n' && d[i + 1] == '\n') return i + 2;
                if (i + 3 < d.length && d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') return i + 4;
            }
            return d.length;
        }

        /** Cabeceras (en minusculas), con las lineas partidas unidas. */
        public static Map<String, String> cabeceras(byte[] d) {
            int fin = finCabeceras(d);
            String t = new String(d, 0, fin, StandardCharsets.ISO_8859_1);
            Map<String, String> m = new LinkedHashMap<>();
            String clave = null;
            StringBuilder val = new StringBuilder();
            for (String l : t.split("\r?\n")) {
                if (!l.isEmpty() && (l.charAt(0) == ' ' || l.charAt(0) == '\t')) {
                    val.append(' ').append(l.trim());
                    continue;
                }
                if (clave != null && !m.containsKey(clave)) m.put(clave, val.toString());
                int dp = l.indexOf(':');
                if (dp <= 0) {
                    clave = null;
                    continue;
                }
                clave = l.substring(0, dp).trim().toLowerCase(Locale.ROOT);
                val = new StringBuilder(l.substring(dp + 1).trim());
            }
            if (clave != null && !m.containsKey(clave)) m.put(clave, val.toString());
            return m;
        }

        private static final Pattern PALABRA = Pattern.compile("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=");

        /** Cabecera legible: =?UTF-8?B?...?= y texto en UTF-8 crudo. */
        public static String decodifica(String v) {
            if (v == null) return "";
            String crudo = latin1aUtf8(v);
            StringBuilder b = new StringBuilder();
            Matcher m = PALABRA.matcher(crudo);
            int ult = 0;
            boolean anteriorCodificada = false;
            while (m.find()) {
                String entre = crudo.substring(ult, m.start());
                if (!(anteriorCodificada && entre.trim().isEmpty())) b.append(entre);
                Charset cs = juego(m.group(1));
                byte[] bytes;
                if (m.group(2).equalsIgnoreCase("B")) {
                    try {
                        bytes = Base64.getMimeDecoder().decode(m.group(3));
                    } catch (IllegalArgumentException e) {
                        bytes = m.group(3).getBytes(StandardCharsets.ISO_8859_1);
                    }
                } else {
                    bytes = qp(m.group(3).replace('_', ' '), true);
                }
                b.append(new String(bytes, cs));
                ult = m.end();
                anteriorCodificada = true;
            }
            b.append(crudo.substring(ult));
            return b.toString().trim();
        }

        /** Cabeceras leidas como Latin-1: si eran UTF-8 crudo, se recuperan. */
        static String latin1aUtf8(String s) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            boolean alto = false;
            for (byte x : b) if (x < 0) alto = true;
            if (!alto) return s;
            String u = new String(b, StandardCharsets.UTF_8);
            return u.contains("\uFFFD") ? s : u;
        }

        public static String codifica(String s) {
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) > 126 || s.charAt(i) < 32) {
                    return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)) + "?=";
                }
            }
            return s;
        }

        static Charset juego(String nombre) {
            try {
                String n = nombre.trim().replace("\"", "");
                if (n.equalsIgnoreCase("utf8")) n = "UTF-8";
                return Charset.forName(n);
            } catch (RuntimeException e) {
                return StandardCharsets.UTF_8;
            }
        }

        static byte[] qp(String s, boolean cabecera) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            for (int i = 0; i < b.length; i++) {
                if (b[i] == '=') {
                    if (i + 1 < b.length && (b[i + 1] == '\n' || b[i + 1] == '\r')) {   // salto suave
                        i++;
                        if (b[i] == '\r' && i + 1 < b.length && b[i + 1] == '\n') i++;
                        continue;
                    }
                    if (i + 2 < b.length) {
                        int h = Character.digit(b[i + 1], 16), l = Character.digit(b[i + 2], 16);
                        if (h >= 0 && l >= 0) {
                            o.write(h * 16 + l);
                            i += 2;
                            continue;
                        }
                    }
                }
                o.write(b[i]);
            }
            return o.toByteArray();
        }

        static String parametro(String cabecera, String nombre) {
            if (cabecera == null) return null;
            Matcher m = Pattern.compile("(?i)(?:^|;)\\s*" + nombre + "\\s*=\\s*(\"([^\"]*)\"|[^;\\s]+)").matcher(cabecera);
            if (!m.find()) return null;
            return m.group(2) != null ? m.group(2) : m.group(1);
        }

        /** El texto de un correo (prefiere text/plain; si solo hay HTML, lo limpia). */
        public static String textoDe(byte[] crudo) {
            String[] r = parte(crudo, 0);
            String t = r == null ? "" : r[1];
            t = t.replace("\r\n", "\n").replaceAll("[ \\t]+\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
            return t;
        }

        /** {tipo, texto} de la mejor parte de texto. */
        static String[] parte(byte[] d, int nivel) {
            Map<String, String> h = cabeceras(d);
            int ini = finCabeceras(d);
            byte[] cuerpo = java.util.Arrays.copyOfRange(d, Math.min(ini, d.length), d.length);
            String ct = h.getOrDefault("content-type", "text/plain");
            String tipo = ct.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (tipo.startsWith("multipart/") && nivel < 6) {
                String limite = parametro(ct, "boundary");
                if (limite == null) return null;
                String[] plano = null, html = null;
                for (byte[] p : trocea(cuerpo, limite)) {
                    String[] r = parte(p, nivel + 1);
                    if (r == null) continue;
                    if (r[0].equals("text/plain") && plano == null) plano = r;
                    else if (r[0].equals("text/html") && html == null) html = r;
                }
                return plano != null ? plano : html;
            }
            if (!tipo.equals("text/plain") && !tipo.equals("text/html")) return null;
            if (String.valueOf(h.get("content-disposition")).toLowerCase(Locale.ROOT).startsWith("attachment")) return null;
            String cte = h.getOrDefault("content-transfer-encoding", "7bit").trim().toLowerCase(Locale.ROOT);
            byte[] dec;
            if (cte.equals("base64")) {
                try {
                    dec = Base64.getMimeDecoder().decode(new String(cuerpo, StandardCharsets.ISO_8859_1).replaceAll("[^A-Za-z0-9+/=]", ""));
                } catch (IllegalArgumentException e) {
                    dec = cuerpo;
                }
            } else if (cte.equals("quoted-printable")) {
                dec = qp(new String(cuerpo, StandardCharsets.ISO_8859_1), false);
            } else {
                dec = cuerpo;
            }
            String cs = parametro(ct, "charset");
            String texto = new String(dec, cs == null ? StandardCharsets.UTF_8 : juego(cs));
            if (tipo.equals("text/html")) texto = sinHtml(texto);
            return new String[]{tipo, texto};
        }

        static List<byte[]> trocea(byte[] cuerpo, String limite) {
            List<byte[]> partes = new ArrayList<>();
            byte[] marca = ("--" + limite).getBytes(StandardCharsets.ISO_8859_1);
            int i = indice(cuerpo, marca, 0);
            while (i >= 0) {
                int ini = i + marca.length;
                if (ini + 1 < cuerpo.length && cuerpo[ini] == '-' && cuerpo[ini + 1] == '-') break;   // final
                while (ini < cuerpo.length && cuerpo[ini] != '\n') ini++;
                ini++;
                int sig = indice(cuerpo, marca, ini);
                int fin = sig < 0 ? cuerpo.length : sig;
                if (fin > ini) partes.add(java.util.Arrays.copyOfRange(cuerpo, ini, fin));
                i = sig;
            }
            return partes;
        }

        static int indice(byte[] d, byte[] m, int desde) {
            outer:
            for (int i = Math.max(0, desde); i <= d.length - m.length; i++) {
                for (int k = 0; k < m.length; k++) if (d[i + k] != m[k]) continue outer;
                return i;
            }
            return -1;
        }

        private static final String[][] ENTIDADES = {
                {"&aacute;", "á"}, {"&eacute;", "é"}, {"&iacute;", "í"}, {"&oacute;", "ó"}, {"&uacute;", "ú"}, {"&ntilde;", "ñ"},
                {"&Aacute;", "Á"}, {"&Eacute;", "É"}, {"&Iacute;", "Í"}, {"&Oacute;", "Ó"}, {"&Uacute;", "Ú"}, {"&Ntilde;", "Ñ"},
                {"&uuml;", "ü"}, {"&Uuml;", "Ü"}, {"&iquest;", "¿"}, {"&iexcl;", "¡"}, {"&euro;", "€"}, {"&laquo;", "«"},
                {"&raquo;", "»"}, {"&ccedil;", "ç"}, {"&ordm;", "º"}, {"&ordf;", "ª"}, {"&middot;", "·"}, {"&hellip;", "…"},
                {"&mdash;", "—"}, {"&ndash;", "–"}, {"&rsquo;", "’"}, {"&lsquo;", "‘"}, {"&ldquo;", "“"}, {"&rdquo;", "”"}, {"&copy;", "©"}};

        static String sinHtml(String h) {
            String t = h.replaceAll("(?is)<(style|script|head)[^>]*>.*?</\\1>", " ");
            t = t.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</(p|div|tr|li|h[1-6])>", "\n");
            t = t.replaceAll("(?s)<[^>]+>", "");
            t = t.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'");
            for (String[] e : ENTIDADES) t = t.replace(e[0], e[1]);
            Matcher m = Pattern.compile("&#(\\d+);").matcher(t);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                int cp;
                try {
                    cp = Integer.parseInt(m.group(1));
                } catch (NumberFormatException e) {
                    cp = '?';
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp > 0 && cp < 0x110000 ? cp : '?'))));
            }
            m.appendTail(sb);
            t = sb.toString().replace("&amp;", "&");
            t = t.replaceAll("[ \\t\\x0B\\f]+", " ").replaceAll(" *\n *", "\n");
            return t.trim();
        }
    }
}
