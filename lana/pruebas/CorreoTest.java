import com.lana.asistente.Correo;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pruebas del correo de L.A.N.A con servidores IMAP y SMTP simulados. */
public class CorreoTest {
    static int ok = 0;

    static void check(boolean c, String m) {
        if (!c) throw new RuntimeException("FALLA: " + m);
    }

    static void bien(String m) {
        ok++;
        System.out.println("  OK  " + m);
    }

    // ---------------- correos de prueba (como llegan de verdad) ----------------
    static final Map<Long, String> buzon = new LinkedHashMap<>();
    static final Set<Long> leidos = new HashSet<>();

    static void llenaBuzon() {
        buzon.put(101L, "From: Ana =?UTF-8?Q?Garc=C3=ADa?= <ana@x.es>\r\nSubject: Cena del viernes\r\nDate: Mon, 14 Dec 2026 10:00:00 +0100\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n"
                + "Hola, =C2=BFquedamos el viernes a las 21:00? Llevo el vino.=\r\n Un abrazo\r\n");
        buzon.put(102L, "From: =?UTF-8?B?QmFuY28gRXNwYcOxYQ==?= <avisos@banco.es>\r\nSubject: =?UTF-8?B?VHUgcmVjaWJv?= =?UTF-8?B?IGRlIGRpY2llbWJyZQ==?=\r\n"
                + "Date: Tue, 15 Dec 2026 08:00:00 +0100\r\nMIME-Version: 1.0\r\nContent-Type: multipart/alternative; boundary=\"XYZ\"\r\n\r\n"
                + "--XYZ\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + Base64.getMimeEncoder().encodeToString("Tu recibo de diciembre: 42,50 €.".getBytes(StandardCharsets.UTF_8)) + "\r\n"
                + "--XYZ\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n<p>Tu recibo <b>HTML</b></p>\r\n--XYZ--\r\n");
        buzon.put(103L, "From: tienda@ejemplo.com\r\nSubject: Ofertas\r\nDate: Wed, 16 Dec 2026 09:00:00 +0100\r\n"
                + "Content-Type: text/html; charset=ISO-8859-1\r\n\r\n<html><head><style>p{color:red}</style></head><body><p>Rebajas en <b>se\u00f1ales</b> &amp; m&aacute;s</p><br>Hasta el &#49;5</body></html>\r\n");
        buzon.put(104L, "From: Pepe <pepe@x.es>\r\nSubject: Fotos\r\nDate: Wed, 16 Dec 2026 12:00:00 +0100\r\nContent-Type: multipart/mixed; boundary=b1\r\n\r\n"
                + "--b1\r\nContent-Type: multipart/alternative; boundary=b2\r\n\r\n--b2\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nTe paso las fotos de la boda.\r\n--b2--\r\n"
                + "--b1\r\nContent-Type: image/jpeg; name=a.jpg\r\nContent-Disposition: attachment; filename=a.jpg\r\nContent-Transfer-Encoding: base64\r\n\r\n/9j/4AAQSkZJRg==\r\n--b1--\r\n");
        leidos.clear();
        leidos.add(101L);
        leidos.add(103L);
    }

    static final List<String> imapOrdenes = new CopyOnWriteArrayList<>();
    static final List<String> smtpOrdenes = new CopyOnWriteArrayList<>();
    static volatile String smtpDatos = "";

    static ServerSocket imap() throws IOException {
        ServerSocket ss = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        new Thread(() -> {
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                    OutputStream out = s.getOutputStream();
                    w(out, "* OK [CAPABILITY IMAP4rev1] listo\r\n");
                    String l;
                    while ((l = in.readLine()) != null) {
                        imapOrdenes.add(l);
                        String tag = l.substring(0, l.indexOf(' ')), cmd = l.substring(l.indexOf(' ') + 1);
                        if (cmd.startsWith("LOGIN")) {
                            if (cmd.equals("LOGIN \"yo@gmail.com\" \"abcdefghijklmnop\"")) w(out, tag + " OK LOGIN completed\r\n");
                            else w(out, tag + " NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)\r\n");
                        } else if (cmd.startsWith("EXAMINE")) {
                            w(out, "* " + buzon.size() + " EXISTS\r\n" + tag + " OK [READ-ONLY] EXAMINE completed\r\n");
                        } else if (cmd.startsWith("UID SEARCH")) {
                            StringBuilder b = new StringBuilder("* SEARCH");
                            for (Long u : buzon.keySet()) if (cmd.endsWith("ALL") || !leidos.contains(u)) b.append(' ').append(u);
                            w(out, b + "\r\n" + tag + " OK SEARCH completed\r\n");
                        } else if (cmd.startsWith("UID FETCH")) {
                            String[] p = cmd.split(" ");
                            boolean cabeceras = cmd.contains("HEADER.FIELDS");
                            int seq = 1;
                            for (String u : p[2].split(",")) {
                                long uid = Long.parseLong(u);
                                String m = buzon.get(uid);
                                byte[] dat;
                                if (cabeceras) {
                                    StringBuilder h = new StringBuilder();
                                    for (String hl : m.substring(0, m.indexOf("\r\n\r\n")).split("\r\n"))
                                        if (hl.startsWith("From:") || hl.startsWith("Subject:") || hl.startsWith("Date:")) h.append(hl).append("\r\n");
                                    dat = (h + "\r\n").getBytes(StandardCharsets.ISO_8859_1);
                                    w(out, "* " + (seq++) + " FETCH (UID " + uid + " FLAGS (" + (leidos.contains(uid) ? "\\Seen" : "") + ") BODY[HEADER.FIELDS (FROM SUBJECT DATE)] {" + dat.length + "}\r\n");
                                } else {
                                    dat = m.getBytes(StandardCharsets.ISO_8859_1);
                                    w(out, "* " + (seq++) + " FETCH (UID " + uid + " BODY[]<0> {" + dat.length + "}\r\n");
                                }
                                out.write(dat);
                                w(out, ")\r\n");
                            }
                            w(out, tag + " OK FETCH completed\r\n");
                        } else if (cmd.startsWith("LOGOUT")) {
                            w(out, "* BYE\r\n" + tag + " OK LOGOUT\r\n");
                            break;
                        } else w(out, tag + " BAD que\r\n");
                    }
                } catch (IOException e) {
                    // siguiente
                }
            }
        }) {{ setDaemon(true); }}.start();
        return ss;
    }

    static ServerSocket smtp() throws IOException {
        ServerSocket ss = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        new Thread(() -> {
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    OutputStream out = s.getOutputStream();
                    w(out, "220 smtp.prueba listo\r\n");
                    String l;
                    while ((l = in.readLine()) != null) {
                        smtpOrdenes.add(l);
                        if (l.startsWith("EHLO")) w(out, "250-smtp.prueba\r\n250-AUTH PLAIN LOGIN\r\n250 8BITMIME\r\n");
                        else if (l.startsWith("STARTTLS")) w(out, "220 adelante\r\n");
                        else if (l.startsWith("AUTH PLAIN")) {
                            String dec = new String(Base64.getDecoder().decode(l.substring(11)), StandardCharsets.UTF_8);
                            w(out, dec.equals("\0yo@gmail.com\0abcdefghijklmnop") ? "235 2.7.0 Accepted\r\n" : "535 5.7.8 Username and Password not accepted\r\n");
                        } else if (l.startsWith("MAIL FROM") || l.startsWith("RCPT TO")) w(out, "250 OK\r\n");
                        else if (l.equals("DATA")) {
                            w(out, "354 adelante\r\n");
                            StringBuilder d = new StringBuilder();
                            String x;
                            while ((x = in.readLine()) != null && !x.equals(".")) d.append(x).append("\n");
                            smtpDatos = d.toString();
                            w(out, "250 2.0.0 OK queued\r\n");
                        } else if (l.equals("QUIT")) {
                            w(out, "221 adios\r\n");
                            break;
                        }
                    }
                } catch (IOException e) {
                    // siguiente
                }
            }
        }) {{ setDaemon(true); }}.start();
        return ss;
    }

    static void w(OutputStream o, String s) throws IOException {
        o.write(s.getBytes(StandardCharsets.ISO_8859_1));
        o.flush();
    }

    public static void main(String[] a) throws Exception {
        llenaBuzon();
        ServerSocket si = imap(), ss = smtp();
        final int pi = si.getLocalPort(), ps = ss.getLocalPort();
        Correo.Conexiones sinCifrar = new Correo.Conexiones() {
            public Socket abre(String host, int port, boolean ssl) throws IOException {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), port);
                s.setSoTimeout(5000);
                return s;
            }

            public Socket cifra(Socket s, String host, int port) {
                return s;
            }
        };
        Correo co = new Correo(sinCifrar);

        // presets
        Correo.Cuenta g = Correo.cuenta("Yo@Gmail.com ", "abcd efgh ijkl mnop");
        check(g.imapHost.equals("imap.gmail.com") && g.smtpHost.equals("smtp.gmail.com") && g.smtpPort == 465 && g.clave.equals("abcdefghijklmnop") && g.email.equals("Yo@Gmail.com"), "gmail");
        Correo.Cuenta ic = Correo.cuenta("x@icloud.com", "k");
        check(ic.smtpStartTls && ic.smtpPort == 587 && ic.imapHost.equals("imap.mail.me.com"), "icloud");
        check(Correo.cuenta("x@miempresa.es", "k").imapHost.equals("imap.miempresa.es"), "otro");
        bien("servidores según el correo (Gmail, iCloud, otros); la contraseña de aplicación de Google sin espacios");

        Correo.Cuenta c = Correo.cuenta("yo@gmail.com", "abcd efgh ijkl mnop");
        c.imapPort = pi;
        c.smtpPort = ps;
        c.imapHost = c.smtpHost = "localhost";
        co.comprueba(c);
        Correo.Cuenta mala = Correo.cuenta("yo@gmail.com", "otra");
        mala.imapPort = pi;
        mala.imapHost = "localhost";
        try {
            co.comprueba(mala);
            throw new RuntimeException("tenia que fallar");
        } catch (Correo.ErrorCorreo e) {
            check(e.deClave && e.getMessage().contains("contraseña de aplicación"), e.getMessage());
            bien("comprobar la cuenta; con contraseña mala lo explica: " + e.getMessage());
        }

        imapOrdenes.clear();
        List<Correo.Mensaje> l = co.lee(c, 3, false, null);
        check(l.size() == 3 && l.get(0).uid == 104 && l.get(2).uid == 102, "orden " + l.size());
        Correo.Mensaje banco = l.get(2), pepe = l.get(0), tienda = l.get(1);
        check(banco.de.equals("Banco España <avisos@banco.es>") && banco.asunto.equals("Tu recibo de diciembre"), "cabeceras codificadas: " + banco.de + " / " + banco.asunto);
        check(banco.texto.equals("Tu recibo de diciembre: 42,50 €."), "base64 texto plano preferido: " + banco.texto);
        check(tienda.texto.equals("Rebajas en se\u00f1ales & más\n\nHasta el 15"), "html latin1: [" + tienda.texto + "]");
        check(pepe.texto.equals("Te paso las fotos de la boda.") && !pepe.leido && tienda.leido, "multipart anidado con adjunto: " + pepe.texto);
        boolean soloLectura = imapOrdenes.stream().anyMatch(x -> x.contains("EXAMINE INBOX")) && imapOrdenes.stream().noneMatch(x -> x.contains("SELECT") || (x.contains("BODY[") && !x.contains("BODY.PEEK[")));
        check(soloLectura, "solo lectura: " + imapOrdenes);
        bien("leer: 3 últimos del más nuevo al más viejo, cabeceras =?UTF-8?B/Q?, base64, quoted-printable, HTML en Latin-1, multipart anidado con adjunto; sin marcarlos como leídos");

        List<Correo.Mensaje> nl = co.lee(c, 5, true, null);
        check(nl.size() == 2 && nl.get(0).uid == 104 && nl.get(1).uid == 102, "no leidos " + nl.size());
        List<Correo.Mensaje> ana = co.lee(c, 5, false, "garcia");
        check(ana.size() == 1 && ana.get(0).de.equals("Ana García <ana@x.es>") && ana.get(0).texto.equals("Hola, ¿quedamos el viernes a las 21:00? Llevo el vino. Un abrazo"), "buscar sin acentos: " + (ana.isEmpty() ? "-" : ana.get(0).texto));
        bien("solo no leídos, y buscar «garcia» encuentra a «Ana García» (" + ana.get(0).texto + ")");

        co.envia(c, "ana@x.es", "Cena del viernes ✓", "¡Vale! Allí estaré.\nLlevo postre.");
        check(smtpOrdenes.contains("MAIL FROM:<yo@gmail.com>") && smtpOrdenes.contains("RCPT TO:<ana@x.es>"), "smtp " + smtpOrdenes);
        check(smtpDatos.contains("Subject: =?UTF-8?B?") && smtpDatos.contains("Content-Type: text/plain; charset=UTF-8"), "cabeceras");
        String b64 = smtpDatos.substring(smtpDatos.indexOf("\n\n") + 2).replace("\n", "");
        check(new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8).equals("¡Vale! Allí estaré.\r\nLlevo postre."), "cuerpo");
        String asunto = smtpDatos.substring(smtpDatos.indexOf("Subject: ") + 9, smtpDatos.indexOf("\n", smtpDatos.indexOf("Subject: ")));
        check(Correo.Mime.decodifica(asunto).equals("Cena del viernes ✓"), "asunto ida y vuelta");
        bien("enviar: AUTH PLAIN, asunto y texto en UTF-8 (base64), y el asunto se lee igual de vuelta");

        Correo.Cuenta tls = Correo.cuenta("yo@icloud.com", "abcdefghijklmnop");
        tls.email = "yo@gmail.com";
        tls.smtpHost = "localhost";
        tls.smtpPort = ps;
        smtpOrdenes.clear();
        co.envia(tls, "pepe@x.es", "Hola", "Prueba");
        check(smtpOrdenes.indexOf("STARTTLS") == 1 && smtpOrdenes.get(2).startsWith("EHLO"), "starttls " + smtpOrdenes);
        bien("enviar por el puerto 587 con STARTTLS (iCloud, Outlook)");

        try {
            co.envia(mala, "ana@x.es", "x", "y");
            throw new RuntimeException("tenia que fallar");
        } catch (IOException e) {
            // mala no tiene smtp de prueba: conexion rechazada o clave; vale cualquier error
        }
        Correo.Cuenta malaS = Correo.cuenta("yo@gmail.com", "otra");
        malaS.smtpHost = "localhost";
        malaS.smtpPort = ps;
        try {
            co.envia(malaS, "ana@x.es", "x", "y");
            throw new RuntimeException("tenia que fallar");
        } catch (Correo.ErrorCorreo e) {
            check(e.deClave && e.getMessage().contains("contraseña"), e.getMessage());
        }
        try {
            co.envia(c, "no es un correo", "x", "y");
            throw new RuntimeException("tenia que fallar");
        } catch (IOException e) {
            check(e.getMessage().contains("no parece un correo"), e.getMessage());
        }
        bien("enviar con contraseña mala o a una dirección rara: lo explica y no manda nada");

        si.close();
        ss.close();
        System.out.println("TODO CORRECTO (" + ok + " pruebas)");
        System.exit(0);
    }
}
