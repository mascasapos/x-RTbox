package com.lana.pc;

import com.lana.asistente.Agente;
import com.lana.asistente.Ordenes;

import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JWindow;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.util.List;
import java.util.Map;

/**
 * La burbuja flotante de L.A.N.A en Windows: la moneda 暴 encima de todas las ventanas (mientras usas otras apps),
 * que se arrastra y se queda donde la sueltas. Clic = hablar; lo que contesta sale en un bocadillo al lado y lo dice
 * en voz alta. Clic derecho: abrir, escribir, ocultarla o salir.
 */
public final class FlotantePC {

    private final Centro centro;
    private final Ventana ventana;
    private final JWindow w = new JWindow();
    private final BurbujaPC b = new BurbujaPC();
    private final JWindow boc = new JWindow();
    private final Texto bocTexto = new Texto("", Tema.texto(14.5f), Tema.TINTA);
    private final Rotulo bocCab = Controles.etiqueta("▸ L.A.N.A", 10, Tema.TINTA2);
    private final Timer ocultar;
    private Point inicio;
    private boolean escuchando, activa;
    private final StringBuilder respuesta = new StringBuilder();
    private int brilloAntes = -1;
    /** Para las pruebas: se ve aunque la ventana este delante. */
    public static volatile boolean siempre;

    public FlotantePC(Centro c, Ventana v) {
        centro = c;
        ventana = v;
        boolean transparente = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
                .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
        int l = b.lado();
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(b);
        w.setContentPane(p);
        w.setSize(l, l);
        if (transparente) w.setBackground(new Color(0, 0, 0, 0));
        else {
            float d = b.diametro() + 4;
            w.setShape(new Ellipse2D.Float((l - d) / 2, (l - d) / 2, d, d));
        }
        w.setAlwaysOnTop(true);
        w.setFocusableWindowState(false);
        w.setType(java.awt.Window.Type.UTILITY);
        b.ventana(new BurbujaPC.Ventana() {
            @Override
            public void empieza() {
                inicio = w.getLocation();
                quitaBocadillo();
            }

            @Override
            public void mueve(int dx, int dy) {
                w.setLocation(inicio.x + dx, inicio.y + dy);
            }

            @Override
            public void suelta() {
                Point q = encaja(w.getLocation());
                w.setLocation(q);
                c.aj.pon("flota_x", q.x).pon("flota_y", q.y).guarda();
            }
        });
        b.alClic(this::toca);
        b.alMenu(this::menu);

        // bocadillo
        JPanel bp = new JPanel(new BorderLayout(0, 3));
        bp.setBackground(Tema.FONDO);
        bp.setBorder(Tema.borde(Tema.LINEA, 2, 8, 12, 10, 12));
        bp.add(bocCab, BorderLayout.NORTH);
        bp.add(bocTexto, BorderLayout.CENTER);
        boc.setContentPane(bp);
        boc.setAlwaysOnTop(true);
        boc.setFocusableWindowState(false);
        boc.setType(java.awt.Window.Type.UTILITY);
        MouseAdapter abre = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                quitaBocadillo();
                ventana.trae();
            }
        };
        bp.addMouseListener(abre);
        bocTexto.addMouseListener(abre);
        ocultar = new Timer(9000, e -> {
            if (!centro.ocupado && !escuchando && !centro.voz.habla()) {
                quitaBocadillo();
                restauraBrillo();
            } else ((Timer) e.getSource()).restart();
        });
        ocultar.setRepeats(false);

        int x = c.aj.entero("flota_x", Integer.MIN_VALUE), y = c.aj.entero("flota_y", Integer.MIN_VALUE);
        Rectangle u = util(null);
        if (x == Integer.MIN_VALUE) {
            x = u.x + u.width - l - 40;
            y = u.y + u.height - l - 60;
        }
        w.setLocation(encaja(new Point(x, y)));
        Timer vigila = new Timer(400, e -> actualiza());
        vigila.start();
    }

    /** Zona util de la pantalla donde esta p (sin la barra de tareas). */
    private static Rectangle util(Point p) {
        for (GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            GraphicsConfiguration gc = d.getDefaultConfiguration();
            Rectangle r = gc.getBounds();
            if (p == null ? d == GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice() : r.contains(p)) {
                Insets i = Toolkit.getDefaultToolkit().getScreenInsets(gc);
                return new Rectangle(r.x + i.left, r.y + i.top, r.width - i.left - i.right, r.height - i.top - i.bottom);
            }
        }
        return util(null);
    }

    private Point encaja(Point p) {
        int l = b.lado();
        Rectangle u = util(new Point(p.x + l / 2, p.y + l / 2));
        return new Point(Math.max(u.x, Math.min(u.x + u.width - l, p.x)), Math.max(u.y, Math.min(u.y + u.height - l, p.y)));
    }

    /** Se ve si esta activada y no estas mirando la ventana de L.A.N.A. */
    public void actualiza() {
        boolean quiere = centro.aj.si("burbuja", false) && AccesosPC.tiene(AccesosPC.MICROFONO)
                && (siempre || !(ventana.isShowing() && ventana.isActive()));
        if (quiere != w.isVisible()) {
            w.setVisible(quiere);
            if (quiere) w.toFront();
            else quitaBocadillo();
        }
        activa = quiere;
    }

    /** Esconde un momento la burbuja y el bocadillo (para la captura de pantalla). */
    void esconde(boolean si) {
        if (si) {
            escondida = w.isVisible();
            w.setVisible(false);
            boc.setVisible(false);
        } else if (escondida) {
            escondida = false;
            w.setVisible(true);
        }
    }

    private boolean escondida;

    public boolean visible() {
        return w.isVisible();
    }

    public void modo(BurbujaPC.Modo m) {
        if (!escuchando && !activa) return;
        b.modo(m);
    }

    private void menu(MouseEvent e) {
        JPopupMenu m = new JPopupMenu();
        JMenuItem a = new JMenuItem("Abrir L.A.N.A"), es = new JMenuItem("Escribirle…"), oc = new JMenuItem("Ocultar la burbuja"), sa = new JMenuItem("Salir de L.A.N.A");
        a.addActionListener(x -> ventana.trae());
        es.addActionListener(x -> ventana.trae());
        oc.addActionListener(x -> {
            centro.aj.pon("burbuja", false).guarda();
            actualiza();
            ventana.pintaAccesos();
        });
        sa.addActionListener(x -> Lana.sal());
        m.add(a);
        m.add(es);
        m.addSeparator();
        m.add(oc);
        m.add(sa);
        m.show(b, e.getX(), e.getY());
    }

    // =====================================================================
    //  Hablar desde la burbuja
    // =====================================================================
    private void toca() {
        if (escuchando || centro.oido.escuchando()) {
            centro.oido.para();
            return;
        }
        if (centro.ocupado) {
            b.sacude();
            return;
        }
        if (!AccesosPC.tiene(AccesosPC.MICROFONO) || (centro.prueba == null && !AccesosPC.tiene(AccesosPC.DICTADO))) {
            ventana.trae();
            ventana.microfono();          // la ventana pide lo que falte
            return;
        }
        centro.voz.calla();
        bajaBrillo();
        escuchando = true;
        b.modo(BurbujaPC.Modo.ESCUCHA);
        bocadillo(centro.perfil() == null ? "TE ESCUCHO… (aún no conozco tu voz: ábreme y di «Lana, inicia registro de voz»)" : "TE ESCUCHO…");
        centro.oido.escucha(20000, new OidoPC.Oyente() {
            @Override
            public void nivel(float n) {
                b.nivel(n);
            }

            @Override
            public void empieza() {
            }

            @Override
            public void frase(short[] pcm, int n) {
                procesa(pcm, n);
            }

            @Override
            public void nada(String porque) {
                Ventana.ui(() -> {
                    escuchando = false;
                    b.nivel(0);
                    b.modo(BurbujaPC.Modo.ESPERA);
                    if (porque.isEmpty()) quitaBocadillo();
                    else bocadillo(porque);
                    ocultar.restart();
                });
            }
        });
    }

    private void procesa(short[] pcm, int n) {
        Ventana.ui(() -> {
            b.nivel(0);
            b.modo(BurbujaPC.Modo.PIENSA);
        });
        Centro.Juicio j = centro.juzga(pcm, n);
        if (j.problema != null) {
            Ventana.ui(() -> {
                escuchando = false;
                b.modo(BurbujaPC.Modo.ESPERA);
                bocadillo(j.problema);
                ocultar.restart();
            });
            return;
        }
        if (j.esOtro()) {
            Ventana.ui(() -> {
                escuchando = false;
                b.modo(BurbujaPC.Modo.ESPERA);
                b.sacude();
                String nombre = centro.nombre();
                String m = "No reconozco tu voz. Solo le hago caso a " + (nombre.isEmpty() ? "mi dueño" : nombre) + ".";
                bocadillo(m);
                ventana.anotaAccion("voz no reconocida desde la burbuja: ignorada (parecido " + j.veredicto.parecido() + " %)", centro.prueba == null);
                if (centro.aj.si("voz", true) && centro.prueba == null) centro.voz.dice(m);
                ocultar.restart();
            });
            return;
        }
        if (j.veredicto != null) Ventana.ui(b::destella);
        if (centro.prueba != null && !Dictado.listo()) {
            Ventana.ui(() -> {
                escuchando = false;
                b.modo(BurbujaPC.Modo.ESPERA);
                bocadillo(j.veredicto == null ? "Te he oído (aún sin registro de voz)." : "Voz reconocida: eres tú (" + j.veredicto.parecido() + " %).");
                ocultar.restart();
            });
            return;
        }
        Ventana.ui(() -> bocadillo("…"));
        String t;
        try {
            t = centro.transcribe(pcm, 0, n);
        } catch (Throwable e) {
            t = null;
        }
        final String texto = t == null ? "" : t.replaceAll("^[\\s.,¡!¿?]+|[\\s.]+$", "").trim();
        Ventana.ui(() -> {
            escuchando = false;
            if (texto.isEmpty()) {
                b.modo(BurbujaPC.Modo.ESPERA);
                bocadillo("No te he entendido.");
                ocultar.restart();
                return;
            }
            pregunta(texto);
        });
    }

    /** Lo que has dicho a la burbuja: lo contesta aqui mismo (y queda tambien en la ventana). */
    void pregunta(String t) {
        if (Ordenes.de(t) != Ordenes.NINGUNA) {      // el registro de voz se hace en la ventana
            quitaBocadillo();
            ventana.trae();
            ventana.envia(t);
            return;
        }
        centro.ocupado = true;
        ventana.anotaYo(t, true);
        respuesta.setLength(0);
        bocadillo("TÚ ◂ " + t);
        final boolean hablar = centro.aj.si("voz", true) && centro.prueba == null;
        centro.hilo.execute(() -> centro.responde(t, "burbuja", new Agente.Oyente() {
            @Override
            public void estado(String q) {
                Ventana.ui(() -> {
                    b.modo(BurbujaPC.Modo.PIENSA);
                    ventana.estado(q);
                });
            }

            @Override
            public void texto(String trozo) {
                if (hablar) centro.voz.trozo(trozo);
                Ventana.ui(() -> {
                    respuesta.append(trozo);
                    bocadillo(respuesta.toString());
                });
            }

            @Override
            public void herramienta(String nombre, Map<String, Object> e) {
                Ventana.ui(() -> {
                    if (respuesta.length() > 0) ventana.anotaLana(respuesta.toString(), true);
                    respuesta.setLength(0);
                    String d = Centro.describe(nombre, e);
                    ventana.anotaAccion(d, true);
                    bocadillo("▸▸ " + d.toUpperCase(Sistema.ES));
                });
            }

            @Override
            public void fin(String texto, List<String[]> fuentes) {
                if (hablar) centro.voz.termina();
                Ventana.ui(() -> {
                    String r = respuesta.length() > 0 ? respuesta.toString() : texto;
                    if (!r.isEmpty()) {
                        ventana.anotaLana(r, true);
                        bocadillo(r);
                    }
                    ventana.anotaFuentes(fuentes, true);
                    termina();
                });
            }

            @Override
            public void error(String m) {
                centro.voz.calla();
                Ventana.ui(() -> {
                    ventana.anotaError(m, true);
                    bocadillo(m);
                    termina();
                });
            }
        }));
    }

    private void termina() {
        centro.ocupado = false;
        b.modo(centro.voz.habla() ? BurbujaPC.Modo.HABLA : BurbujaPC.Modo.ESPERA);
        ventana.estado(centro.voz.habla() ? "habla" : "espera");
        ventana.guardaPantalla();
        ocultar.restart();
    }

    public void hablando(boolean si) {
        if (!w.isVisible()) return;
        b.modo(si ? BurbujaPC.Modo.HABLA : centro.ocupado ? BurbujaPC.Modo.PIENSA : BurbujaPC.Modo.ESPERA);
        if (!si) ocultar.restart();
    }

    // ---------------- bocadillo ----------------
    void bocadillo(String texto) {
        if (!w.isVisible()) return;
        bocTexto.setText(texto.length() > 700 ? "…" + texto.substring(texto.length() - 700) : texto);
        int ancho = Math.min(340, Math.max(170, bocTexto.anchoNatural() + 4));
        int alto = bocTexto.alto(ancho) + bocCab.getPreferredSize().height + 3 + 20;
        Rectangle u = util(w.getLocation());
        alto = Math.min(alto, u.height / 2);
        int totalW = ancho + 28;
        Point p = w.getLocation();
        int l = b.lado();
        boolean derecha = p.x + l / 2 < u.x + u.width / 2;
        int x = derecha ? p.x + l + 4 : p.x - totalW - 4;
        int y = Math.max(u.y, Math.min(u.y + u.height - alto, p.y + l / 2 - alto / 2));
        boc.setBounds(x, y, totalW, alto);
        boc.getContentPane().revalidate();
        if (!boc.isVisible()) boc.setVisible(true);
        boc.repaint();
        ocultar.restart();
    }

    void quitaBocadillo() {
        boc.setVisible(false);
    }

    // ---------------- brillo (portatiles) ----------------
    private void bajaBrillo() {
        if (!centro.aj.si("brillo", true) || brilloAntes > 0 || centro.prueba != null) return;
        new Thread(() -> {
            int v = Sistema.brillo();
            if (v > 5) {
                brilloAntes = v;
                Sistema.brillo(Math.max(5, Math.round(v * 0.6f)));
            }
        }, "lana-brillo").start();
    }

    void restauraBrillo() {
        final int v = brilloAntes;
        brilloAntes = -1;
        if (v > 0) new Thread(() -> Sistema.brillo(v), "lana-brillo").start();
    }

    JWindow ventanaBurbuja() {
        return w;
    }

    JWindow ventanaBocadillo() {
        return boc;
    }
}
