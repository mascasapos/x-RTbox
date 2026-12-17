package com.lana.pc;

import javax.swing.SwingUtilities;
import java.awt.AWTException;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.font.TextLayout;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * L.A.N.A para Windows 10 y 11. Una sola a la vez; vive junto al reloj de Windows (bandeja del sistema),
 * con su ventana y, si quieres, su burbuja flotante encima de todo.
 *
 * Opciones: --fondo (arranca sin ventana), --captura carpeta (capturas de la compilacion),
 * --autoprueba informe.txt [carpeta de voces] (prueba en la compilacion), --icono lana.ico (crea el icono).
 */
public final class Lana {

    static Centro centro;
    static Ventana ventana;
    static FlotantePC flotante;
    static TrayIcon bandeja;
    private static boolean avisadoBandeja;

    public static void main(String[] a) throws Exception {
        String que = a.length > 0 ? a[0] : "";
        if (que.equals("--icono")) {
            icono(new File(a[1]));
            return;
        }
        if (que.equals("--autoprueba")) {
            System.exit(Autoprueba.ejecuta(a));
            return;
        }
        if (que.equals("--captura")) {
            System.setProperty("lana.datos", Files.createTempDirectory("lana-captura").toString());
        }
        if (!que.equals("--captura") && !unaSola()) return;
        Tema.aplica();
        centro = new Centro();
        if (que.equals("--captura")) centro.prueba = "captura";
        SwingUtilities.invokeAndWait(() -> arranca(que.equals("--fondo") || que.equals("--captura")));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (ventana != null) ventana.restauraBrillo();
            if (flotante != null) flotante.restauraBrillo();
            centro.cierra();
        }));
        if (que.equals("--captura")) {
            Capturas.haz(new File(a.length > 1 ? a[1] : "capturas"));
            System.exit(0);
        }
    }

    private static void arranca(boolean fondo) {
        ventana = new Ventana(centro);
        flotante = new FlotantePC(centro, ventana);
        ventana.alCambiarBurbuja = () -> {
            flotante.actualiza();
            ventana.pintaAccesos();
        };
        centro.oyenteVoz = si -> {
            ventana.hablando(si);
            Ventana.ui(() -> flotante.hablando(si));
        };
        centro.alarmas.alSonar(t -> Ventana.ui(() -> suena(t)));
        centro.herramientas.flota = activar -> {
            if (!activar) {
                centro.aj.pon("burbuja", false).guarda();
                Ventana.ui(flotante::actualiza);
                return true;
            }
            if (!AccesosPC.tiene(AccesosPC.MICROFONO) && !centro.pideAcceso(AccesosPC.MICROFONO, "Para escucharte desde la burbuja.")) return false;
            centro.aj.pon("burbuja", true).guarda();
            Ventana.ui(() -> {
                ventana.pintaAccesos();
                if (ventana.isShowing()) ventana.setExtendedState(ventana.getExtendedState() | java.awt.Frame.ICONIFIED);
                flotante.actualiza();
            });
            return true;
        };
        centro.herramientas.esconde = si -> {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    flotante.esconde(si);
                    if (si && ventana.isShowing() && (ventana.getExtendedState() & java.awt.Frame.ICONIFIED) == 0) {
                        ventana.setExtendedState(ventana.getExtendedState() | java.awt.Frame.ICONIFIED);
                        ventana.minimizadaPorCaptura = true;
                    } else if (!si && ventana.minimizadaPorCaptura) {
                        ventana.minimizadaPorCaptura = false;
                        ventana.setExtendedState(ventana.getExtendedState() & ~java.awt.Frame.ICONIFIED);
                    }
                });
            } catch (Exception e) {
                // sigue
            }
        };
        boolean hayBandeja = !"captura".equals(centro.prueba) && bandeja();
        ventana.alCerrar = () -> {
            if (!hayBandeja) {
                sal();
                return;
            }
            ventana.setVisible(false);
            if (!centro.aj.si("aviso_bandeja", false) && bandeja != null) {
                centro.aj.pon("aviso_bandeja", true).guarda();
                bandeja.displayMessage("L.A.N.A sigue aquí", "Estoy junto al reloj de Windows. Haz doble clic en mí para volver a abrirme.", TrayIcon.MessageType.INFO);
            }
        };
        if (!ventana.demo) {
            ventana.pintaPantalla();
            if (!centro.aj.si("bienvenida", false)) {
                centro.aj.pon("bienvenida", true).guarda();
                ventana.bienvenida();
            }
        }
        if (!fondo) ventana.setVisible(true);
        flotante.actualiza();
    }

    /** Una alarma o un temporizador: lo dice, lo apunta y avisa con una notificacion de Windows. */
    private static void suena(String t) {
        ventana.anotaLana(t, true);
        ventana.guardaPantalla();
        java.awt.Toolkit.getDefaultToolkit().beep();
        if (bandeja != null) bandeja.displayMessage("L.A.N.A", t, TrayIcon.MessageType.WARNING);
        if (!ventana.isShowing()) ventana.trae();
        if (centro.aj.si("voz", true)) {
            centro.voz.dice(t);
            centro.voz.dice(t);
        }
    }

    static void modo(BurbujaPC.Modo m) {
        if (flotante != null) flotante.modo(m);
    }

    public static void sal() {
        if (ventana != null) ventana.restauraBrillo();
        if (centro != null) {
            centro.guardaPantalla();
            centro.cierra();
        }
        if (bandeja != null) SystemTray.getSystemTray().remove(bandeja);
        System.exit(0);
    }

    // =====================================================================
    //  Una sola L.A.N.A: si ya hay una, le dice que se muestre y se va
    // =====================================================================
    private static FileLock cerrojo;
    private static ServerSocket servidor;

    private static boolean unaSola() {
        File d = Sistema.datos();
        File fp = new File(d, "lana.puerto");
        try {
            RandomAccessFile raf = new RandomAccessFile(new File(d, "lana.cerrojo"), "rw");
            cerrojo = raf.getChannel().tryLock();
        } catch (Exception e) {
            cerrojo = null;
        }
        if (cerrojo == null) {
            try {
                int puerto = Integer.parseInt(new String(Files.readAllBytes(fp.toPath()), StandardCharsets.US_ASCII).trim());
                try (Socket s = new Socket(InetAddress.getLoopbackAddress(), puerto); OutputStream o = s.getOutputStream()) {
                    o.write("MUESTRATE\n".getBytes(StandardCharsets.US_ASCII));
                }
            } catch (Exception e) {
                // la otra no contesta
            }
            return false;
        }
        try {
            servidor = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            Files.write(fp.toPath(), String.valueOf(servidor.getLocalPort()).getBytes(StandardCharsets.US_ASCII));
            Thread t = new Thread(() -> {
                while (true) {
                    try (Socket s = servidor.accept(); BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII))) {
                        if ("MUESTRATE".equals(r.readLine()) && ventana != null) ventana.trae();
                    } catch (Exception e) {
                        return;
                    }
                }
            }, "lana-una-sola");
            t.setDaemon(true);
            t.start();
        } catch (Exception e) {
            // sin aviso entre instancias
        }
        return true;
    }

    // =====================================================================
    //  Junto al reloj de Windows
    // =====================================================================
    private static boolean bandeja() {
        if (!SystemTray.isSupported()) return false;
        PopupMenu m = new PopupMenu();
        MenuItem abrir = new MenuItem("Abrir L.A.N.A"), hablar = new MenuItem("Hablar con L.A.N.A"), burbuja = new MenuItem("Burbuja flotante: sí/no"),
                salir = new MenuItem("Salir");
        abrir.addActionListener(e -> ventana.trae());
        hablar.addActionListener(e -> Ventana.ui(() -> {
            ventana.trae();
            ventana.microfono();
        }));
        burbuja.addActionListener(e -> Ventana.ui(() -> {
            if (centro.aj.si("burbuja", false)) {
                centro.aj.pon("burbuja", false).guarda();
                flotante.actualiza();
            } else {
                ventana.trae();
                ventana.concede(AccesosPC.BURBUJA, ok -> ventana.pintaAccesos());
            }
        }));
        salir.addActionListener(e -> sal());
        m.add(abrir);
        m.add(hablar);
        m.add(burbuja);
        m.addSeparator();
        m.add(salir);
        java.awt.Dimension tam = SystemTray.getSystemTray().getTrayIconSize();
        bandeja = new TrayIcon(moneda(Math.max(16, Math.max(tam.width, tam.height))), "L.A.N.A", m);
        bandeja.setImageAutoSize(true);
        bandeja.addActionListener(e -> ventana.trae());
        try {
            SystemTray.getSystemTray().add(bandeja);
            return true;
        } catch (AWTException e) {
            bandeja = null;
            return false;
        }
    }

    // =====================================================================
    //  Arrancar con Windows (un acceso directo en la carpeta Inicio)
    // =====================================================================
    static String programa() {
        String p = System.getProperty("jpackage.app-path");
        if (p != null) return p;
        return ProcessHandle.current().info().command().orElse("");
    }

    public static boolean arrancaConWindows() {
        String inicio = System.getenv("APPDATA");
        return Sistema.WINDOWS && inicio != null && new File(inicio, "Microsoft\\Windows\\Start Menu\\Programs\\Startup\\L.A.N.A.lnk").exists();
    }

    public static void arrancaConWindows(boolean si) {
        if (!Sistema.WINDOWS) return;
        String exe = programa();
        new Thread(() -> Sistema.powershell(si
                ? "$w = New-Object -ComObject WScript.Shell\n$s = $w.CreateShortcut([Environment]::GetFolderPath('Startup') + '\\L.A.N.A.lnk')\n"
                + "$s.TargetPath = " + Sistema.ps(exe) + "\n$s.Arguments = '--fondo'\n$s.WorkingDirectory = " + Sistema.ps(new File(exe).getParent()) + "\n$s.Save()"
                : "Remove-Item -LiteralPath ([Environment]::GetFolderPath('Startup') + '\\L.A.N.A.lnk') -ErrorAction SilentlyContinue", 30), "lana-inicio").start();
    }

    // =====================================================================
    //  Iconos: la moneda 暴
    // =====================================================================
    public static BufferedImage moneda(int lado) {
        BufferedImage im = new BufferedImage(lado, lado, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = im.createGraphics();
        Tema.suave(g);
        float m = lado * 0.03f, d = lado - 2 * m;
        g.setColor(Tema.TINTA);
        g.fill(new Ellipse2D.Float(m, m, d, d));
        if (lado >= 32) {
            g.setColor(BurbujaPC.alfa(Tema.FONDO, 110));
            g.setStroke(new java.awt.BasicStroke(Math.max(1f, lado / 64f)));
            float r = d * 0.87f;
            g.draw(new Ellipse2D.Float(lado / 2f - r / 2, lado / 2f - r / 2, r, r));
        }
        g.setColor(lado <= 20 ? new Color(0xE6E4DC) : Tema.FONDO);
        Font f = Tema.textoNegrita(d * (lado <= 20 ? 0.66f : 0.56f));
        TextLayout l = new TextLayout("暴", f, g.getFontRenderContext());
        java.awt.geom.Rectangle2D b = l.getBounds();
        l.draw(g, (float) (lado / 2f - b.getCenterX()), (float) (lado / 2f - b.getCenterY()));
        g.dispose();
        return im;
    }

    private static List<Image> iconos;

    public static synchronized List<Image> iconos() {
        if (iconos == null) {
            iconos = new ArrayList<>();
            for (int s : new int[]{16, 20, 24, 32, 40, 48, 64, 128, 256}) iconos.add(moneda(s));
        }
        return iconos;
    }

    /** Crea lana.ico (con imagenes PNG dentro) para el programa. */
    static void icono(File f) throws Exception {
        Tema.aplica();
        int[] tam = {16, 20, 24, 32, 40, 48, 64, 128, 256};
        List<byte[]> pngs = new ArrayList<>();
        for (int s : tam) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(moneda(s), "png", b);
            pngs.add(b.toByteArray());
        }
        try (OutputStream o = new FileOutputStream(f)) {
            java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(6 + 16 * tam.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            h.putShort((short) 0).putShort((short) 1).putShort((short) tam.length);
            int pos = 6 + 16 * tam.length;
            for (int i = 0; i < tam.length; i++) {
                h.put((byte) (tam[i] >= 256 ? 0 : tam[i])).put((byte) (tam[i] >= 256 ? 0 : tam[i])).put((byte) 0).put((byte) 0);
                h.putShort((short) 1).putShort((short) 32).putInt(pngs.get(i).length).putInt(pos);
                pos += pngs.get(i).length;
            }
            o.write(h.array());
            for (byte[] p : pngs) o.write(p);
        }
        javax.imageio.ImageIO.write(moneda(256), "png", new File(f.getParentFile(), "lana-256.png"));
    }
}
