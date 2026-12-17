package com.lana.pc;

import com.lana.asistente.Agente;
import com.lana.asistente.Archivo;
import com.lana.asistente.Huella;
import com.lana.asistente.Ordenes;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** La ventana de L.A.N.A en Windows: conversacion, voz, accesos y ajustes (como la pantalla del movil). */
public final class Ventana extends JFrame implements HerramientasPC.Puente, VozPC.Oyente {

    static final String PISTA = "HAZ CLIC EN LA BURBUJA PARA HABLAR · ARRÁSTRALA PARA MOVERLA · ESC SALE";

    public interface Hecho {
        void hecho(boolean si);
    }

    final Centro centro;
    final Ajustes aj;
    private final VozPC voz;
    private final OidoPC oido;
    private final List<String[]> pantalla;
    boolean demo;
    /** Minimizada un momento para sacar una captura de la pantalla. */
    boolean minimizadaPorCaptura;
    private boolean escuchando;
    /** Lo llama Lana: cerrar la ventana la esconde junto al reloj. */
    Runnable alCerrar = () -> System.exit(0);
    /** La burbuja flotante (para encenderla o apagarla desde AJUSTES). */
    Runnable alCambiarBurbuja = () -> {
    };

    // ---- piezas de la pantalla
    private final Columna conv = new Columna();
    private final JScrollPane scroll;
    private final JTextArea entrada = new JTextArea(1, 10);
    private final Rotulo btnEnviar, btnVoz, btnAccesos, fecha;
    private final Rotulo[] estados = new Rotulo[4];
    private Texto respuesta;

    // ---- registro de voz
    private boolean registrando, regEnPausa;
    private final ArrayDeque<Integer> regPendientes = new ArrayDeque<>();
    private Huella.Frase[] regFrases;
    private float[][] regVectores;
    private int regFallos, regRepeticiones;

    // ---- modo conversacion
    private final JPanel escenario;
    private final Rotulo escEstado, escAviso;
    private final Texto escPista;
    private final Texto escTu, escLana;
    private final JScrollPane escScroll;
    final BurbujaPC burbuja = new BurbujaPC();
    private boolean enEscena;
    private final Timer salida;
    private int brilloAntes = -1;

    public Ventana(Centro c) {
        super("L.A.N.A");
        centro = c;
        aj = c.aj;
        voz = c.voz;
        oido = c.oido;
        pantalla = c.pantalla;
        setIconImages(Lana.iconos());
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                alCerrar.run();
            }
        });

        JPanel principal = new JPanel(new BorderLayout());
        principal.setBackground(Tema.FONDO);
        principal.setBorder(Tema.hueco(10, 14, 10, 14));

        // ---- cabecera
        JPanel arriba = new JPanel();
        arriba.setOpaque(false);
        arriba.setLayout(new BoxLayout(arriba, BoxLayout.Y_AXIS));
        JPanel cab = new JPanel(new BorderLayout());
        cab.setOpaque(false);
        JPanel izq = new JPanel();
        izq.setOpaque(false);
        izq.setLayout(new BoxLayout(izq, BoxLayout.Y_AXIS));
        izq.add(Controles.etiqueta("個人助手 · ASISTENTE", 11, Tema.TINTA2));
        izq.add(Box.createVerticalStrut(2));
        izq.add(new Rotulo("L.A.N.A", Tema.etiqueta(34, 0.18f), Tema.TINTA));
        cab.add(izq, BorderLayout.WEST);
        JPanel der = new JPanel();
        der.setOpaque(false);
        der.setLayout(new BoxLayout(der, BoxLayout.Y_AXIS));
        Reloj7 reloj = new Reloj7(150, 46);
        reloj.setAlignmentX(Component.RIGHT_ALIGNMENT);
        der.add(reloj);
        der.add(Box.createVerticalStrut(4));
        fecha = Controles.etiqueta("JUE 17 DIC", 11, Tema.TINTA2).alinea(Rotulo.DERECHA);
        fecha.setAlignmentX(Component.RIGHT_ALIGNMENT);
        der.add(fecha);
        cab.add(der, BorderLayout.EAST);
        cab.setAlignmentX(Component.LEFT_ALIGNMENT);
        arriba.add(cab);
        arriba.add(Box.createVerticalStrut(10));
        arriba.add(raya());
        arriba.add(Box.createVerticalStrut(8));
        JPanel fila = new JPanel(new GridLayout(1, 4, 6, 0));
        fila.setOpaque(false);
        String[] txt = {"待機\nESPERA", "聴取\nESCUCHA", "思考\nPIENSA", "発話\nHABLA"};
        for (int i = 0; i < 4; i++) {
            estados[i] = Controles.etiqueta(txt[i], 11, Tema.FANTASMA).alinea(Rotulo.CENTRO).borde(Tema.FANTASMA, 1).medidas(-1, 42);
            fila.add(estados[i]);
        }
        fila.setAlignmentX(Component.LEFT_ALIGNMENT);
        fila.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        arriba.add(fila);
        arriba.add(Box.createVerticalStrut(8));
        principal.add(arriba, BorderLayout.NORTH);

        // ---- conversacion
        conv.setBorder(Tema.hueco(0, 0, 10, 4));
        scroll = Controles.desplaza(conv, Tema.FONDO);
        principal.add(scroll, BorderLayout.CENTER);

        // ---- abajo: accesos, ajustes y escribir o hablar
        JPanel abajo = new JPanel();
        abajo.setOpaque(false);
        abajo.setLayout(new BoxLayout(abajo, BoxLayout.Y_AXIS));
        JPanel f1 = new JPanel(new BorderLayout(6, 0));
        f1.setOpaque(false);
        JPanel bots = new JPanel(new GridLayout(1, 2, 6, 0));
        bots.setOpaque(false);
        btnAccesos = Controles.boton("接続 ACCESOS 0/7", false, this::panelAccesos).medidas(-1, 38);
        bots.add(btnAccesos);
        bots.add(Controles.boton("設定 AJUSTES", false, this::ajustes).medidas(-1, 38));
        f1.add(bots, BorderLayout.WEST);
        f1.add(new Rayas(40, 38), BorderLayout.CENTER);
        f1.setAlignmentX(Component.LEFT_ALIGNMENT);
        f1.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        abajo.add(Box.createVerticalStrut(6));
        abajo.add(f1);
        abajo.add(Box.createVerticalStrut(6));
        JPanel f2 = new JPanel(new BorderLayout(6, 0));
        f2.setOpaque(false);
        entrada.setFont(Tema.texto(16));
        entrada.setLineWrap(true);
        entrada.setWrapStyleWord(true);
        entrada.setForeground(Tema.TINTA);
        entrada.setBackground(Tema.PAPEL);
        entrada.setCaretColor(Tema.TINTA);
        entrada.setSelectionColor(Tema.TINTA);
        entrada.setSelectedTextColor(Tema.FONDO);
        entrada.setBorder(Tema.hueco(11, 10, 11, 10));
        JScrollPane ent = new JScrollPane(entrada) {
            @Override
            public Dimension getPreferredSize() {
                int w = Math.max(100, getWidth());
                entrada.setSize(w - 4, Short.MAX_VALUE);
                int h = Math.min(entrada.getPreferredSize().height, 4 * entrada.getFontMetrics(entrada.getFont()).getHeight() + 22);
                return new Dimension(w, Math.max(48, h + 2));
            }

            @Override
            public void paint(Graphics g) {
                super.paint(g);
                if (entrada.getDocument().getLength() == 0 && !entrada.hasFocus()) {
                    Graphics g2 = g.create();
                    Tema.suave(g2);
                    g2.setColor(Tema.TINTA2);
                    g2.setFont(entrada.getFont());
                    g2.drawString("Pídeme algo…", 11, 12 + g2.getFontMetrics().getAscent());
                    g2.dispose();
                }
            }
        };
        ent.setBorder(BorderFactory.createLineBorder(Tema.LINEA, 1));
        ent.getVerticalScrollBar().setUI(new Tema.Barra());
        ent.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
        ent.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        entrada.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent e) {
                ent.repaint();
            }

            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                ent.repaint();
            }
        });
        entrada.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            void cambia() {
                SwingUtilities.invokeLater(() -> {
                    f2.revalidate();
                    abajo.revalidate();
                });
            }

            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                cambia();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                cambia();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        entrada.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && !e.isShiftDown()) {
                    e.consume();
                    if (!centro.ocupado) envia(entrada.getText());
                }
            }
        });
        f2.add(ent, BorderLayout.CENTER);
        JPanel bv = new JPanel(new GridLayout(1, 2, 6, 0));
        bv.setOpaque(false);
        btnVoz = Controles.boton("音声\nHABLAR", false, this::microfono).medidas(76, 48);
        btnVoz.setFont(Tema.etiqueta(11, 0.06f));
        btnVoz.setToolTipText("Hablar (F2)");
        btnEnviar = Controles.boton("送信\nENVIAR", true, () -> {
            if (centro.ocupado) cancela();
            else envia(entrada.getText());
        }).medidas(76, 48);
        btnEnviar.setFont(Tema.etiqueta(11, 0.06f));
        bv.add(btnVoz);
        bv.add(btnEnviar);
        JPanel bvc = new JPanel(new BorderLayout());
        bvc.setOpaque(false);
        bvc.add(bv, BorderLayout.SOUTH);
        f2.add(bvc, BorderLayout.EAST);
        f2.setAlignmentX(Component.LEFT_ALIGNMENT);
        abajo.add(f2);
        principal.add(abajo, BorderLayout.SOUTH);
        setContentPane(principal);

        // ---- modo conversacion (encima de todo)
        escenario = new JPanel(null) {
            @Override
            public void doLayout() {
                int w = getWidth(), h = getHeight();
                getComponent(1).setBounds(0, 0, w, h);
                int l = burbuja.lado();
                burbuja.setBounds(Math.round(burbuja.fx() * (w - l)), Math.round(burbuja.fy() * (h - l)), l, l);
            }
        };
        escenario.setBackground(Tema.TENUE);
        escenario.setOpaque(true);
        escenario.addMouseListener(new MouseAdapter() {
        });
        JPanel ec = new JPanel(new BorderLayout());
        ec.setOpaque(false);
        ec.setBorder(Tema.hueco(14, 18, 14, 18));
        JPanel ecArriba = new JPanel();
        ecArriba.setOpaque(false);
        ecArriba.setLayout(new BoxLayout(ecArriba, BoxLayout.Y_AXIS));
        JPanel ecCab = new JPanel(new BorderLayout(8, 0));
        ecCab.setOpaque(false);
        JPanel ecIzq = new JPanel();
        ecIzq.setOpaque(false);
        ecIzq.setLayout(new BoxLayout(ecIzq, BoxLayout.Y_AXIS));
        ecIzq.add(Controles.etiqueta("対話 · EN CONVERSACIÓN", 11, Tema.TINTA2));
        ecIzq.add(new Rotulo("L.A.N.A", Tema.etiqueta(22, 0.18f), Tema.TINTA));
        ecCab.add(ecIzq, BorderLayout.CENTER);
        JPanel ecDer = new JPanel(new BorderLayout(8, 0));
        ecDer.setOpaque(false);
        escEstado = Controles.etiqueta("待機\nESPERA", 11, Tema.TENUE).relleno(Tema.TINTA).alinea(Rotulo.CENTRO).medidas(86, 40);
        ecDer.add(escEstado, BorderLayout.CENTER);
        Rotulo salir = Controles.boton("✕", false, this::sal).medidas(40, 40);
        salir.setFont(Tema.texto(16));
        salir.setToolTipText("Salir de la conversación (Esc)");
        ecDer.add(salir, BorderLayout.EAST);
        ecCab.add(ecDer, BorderLayout.EAST);
        ecCab.setAlignmentX(Component.LEFT_ALIGNMENT);
        ecArriba.add(ecCab);
        ecArriba.add(Box.createVerticalStrut(10));
        ecArriba.add(raya());
        ec.add(ecArriba, BorderLayout.NORTH);
        Columna ecCol = new Columna();
        escAviso = Controles.etiqueta("", 11, Tema.TENUE).relleno(Tema.TINTA).margen(4, 8, 4, 8);
        escAviso.setVisible(false);
        JPanel avisoFila = new JPanel(new BorderLayout());
        avisoFila.setOpaque(false);
        avisoFila.add(escAviso, BorderLayout.WEST);
        ecCol.pon(avisoFila, 12);
        escTu = new Texto("", Tema.texto(15), Tema.TINTA2);
        ecCol.pon(escTu, 10);
        escLana = new Texto("", Tema.texto(21), Tema.TINTA);
        escLana.setBorder(Tema.hueco(0, 0, 120, 0));
        ecCol.pon(escLana, 10);
        escScroll = Controles.desplaza(ecCol, Tema.TENUE);
        escScroll.getViewport().setOpaque(false);
        escScroll.setOpaque(false);
        ec.add(escScroll, BorderLayout.CENTER);
        escPista = new Texto(PISTA, Tema.etiqueta(10.5f, 0), Tema.TINTA2);
        escPista.setFocusable(false);
        Rotulo escribir = Controles.boton("入力 ESCRIBIR", false, () -> {
            sal();
            entrada.requestFocusInWindow();
        }).medidas(-1, 36);
        JPanel ecAbajo = new JPanel(null) {
            @Override
            public Dimension getPreferredSize() {
                int w = getWidth() > 0 ? getWidth() : 400;
                return new Dimension(w, 8 + Math.max(36, escPista.alto(w - escribir.getPreferredSize().width - 10)));
            }

            @Override
            public void doLayout() {
                int w = getWidth(), h = getHeight(), bw = escribir.getPreferredSize().width;
                escribir.setBounds(w - bw, 8 + (h - 8 - 36) / 2, bw, 36);
                int ph = escPista.alto(w - bw - 10);
                escPista.setBounds(0, 8 + (h - 8 - ph) / 2, w - bw - 10, ph);
            }
        };
        ecAbajo.setOpaque(false);
        ecAbajo.add(escPista);
        ecAbajo.add(escribir);
        ec.add(ecAbajo, BorderLayout.SOUTH);
        escenario.add(burbuja);
        escenario.add(ec);
        burbuja.coloca(aj.real("burbuja_x", 0.5f), aj.real("burbuja_y", 0.74f));
        burbuja.alMover((x, y) -> aj.pon("burbuja_x", x).pon("burbuja_y", y).guarda());
        burbuja.alClic(this::microfono);
        setGlassPane(escenario);
        salida = new Timer(15000, e -> {
            if (puedeSalir()) ocultaEscena();
        });
        salida.setRepeats(false);

        // ---- teclas
        getRootPane().registerKeyboardAction(e -> microfono(), KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> microfono(), KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> {
            if (enEscena) sal();
            else if (centro.ocupado) cancela();
        }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        // ---- tamano y sitio
        setMinimumSize(new Dimension(400, 600));
        int w = aj.entero("ventana_w", 470), h = aj.entero("ventana_h", 780);
        setSize(w, h);
        int x = aj.entero("ventana_x", Integer.MIN_VALUE), y = aj.entero("ventana_y", Integer.MIN_VALUE);
        if (x != Integer.MIN_VALUE && sePuedeVer(x, y, w, h)) setLocation(x, y);
        else setLocationRelativeTo(null);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentMoved(ComponentEvent e) {
                guardaSitio();
            }

            @Override
            public void componentResized(ComponentEvent e) {
                guardaSitio();
            }
        });
        Timer dia = new Timer(30_000, e -> pintaFecha());
        dia.start();
        pintaFecha();
        pintaAccesos();
        centro.cara = this;
        centro.oyenteVoz = this;
        estado("espera");
    }

    private static JComponent raya() {
        JPanel r = new JPanel();
        r.setBackground(Tema.LINEA);
        r.setPreferredSize(new Dimension(10, 2));
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 2));
        r.setAlignmentX(Component.LEFT_ALIGNMENT);
        return r;
    }

    private static boolean sePuedeVer(int x, int y, int w, int h) {
        for (java.awt.GraphicsDevice d : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
            if (d.getDefaultConfiguration().getBounds().intersects(new java.awt.Rectangle(x + 40, y + 10, Math.max(1, w - 80), 40))) return true;
        return false;
    }

    private void guardaSitio() {
        if (demo || (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0 || !isShowing()) return;
        aj.pon("ventana_x", getX()).pon("ventana_y", getY()).pon("ventana_w", getWidth()).pon("ventana_h", getHeight());
        guardaLuego.restart();
    }

    private final Timer guardaLuego = new Timer(800, e -> guardaAjustes());

    private void guardaAjustes() {
        aj.guarda();
    }

    {
        guardaLuego.setRepeats(false);
    }

    private void pintaFecha() {
        fecha.texto(new SimpleDateFormat("EEE d MMM", Sistema.ES).format(new Date()).replace(".", "").toUpperCase(Sistema.ES));
    }

    static void ui(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    /** Trae la ventana delante (desde la bandeja o detras de otras). */
    public void trae() {
        ui(() -> {
            if (!isVisible()) setVisible(true);
            if ((getExtendedState() & Frame.ICONIFIED) != 0) setExtendedState(getExtendedState() & ~Frame.ICONIFIED);
            setAlwaysOnTop(true);
            toFront();
            requestFocus();
            setAlwaysOnTop(false);
            entrada.requestFocusInWindow();
        });
    }

    // =====================================================================
    //  Estados (ESPERA · ESCUCHA · PIENSA · HABLA)
    // =====================================================================
    void estado(String q) {
        int activo;
        String piensa = "思考\nPIENSA";
        switch (q) {
            case "escucha": activo = 1; break;
            case "piensa": activo = 2; break;
            case "comprueba": activo = 2; piensa = "声紋\nCOMPRUEBA"; break;
            case "busca": activo = 2; piensa = "検索\nBUSCA"; break;
            case "usa": activo = 2; piensa = "操作\nACTÚA"; break;
            case "habla": activo = 3; break;
            default: activo = 0;
        }
        estados[2].texto(piensa);
        for (int i = 0; i < 4; i++) {
            boolean on = i == activo;
            estados[i].relleno(on ? Tema.TINTA : null).borde(on ? null : Tema.FANTASMA, 1).tinta(on ? Tema.FONDO : Tema.FANTASMA);
        }
        String[] txt = {"待機\nESPERA", "聴取\nESCUCHA", piensa, "発話\nHABLA"};
        escEstado.texto(txt[activo]);
        BurbujaPC.Modo m = activo == 1 ? BurbujaPC.Modo.ESCUCHA : activo == 2 ? BurbujaPC.Modo.PIENSA : activo == 3 ? BurbujaPC.Modo.HABLA : BurbujaPC.Modo.ESPERA;
        burbuja.modo(m);
        Lana.modo(m);
        if (enEscena) {
            if (activo == 0) salida.restart();
            else salida.stop();
        }
    }

    // =====================================================================
    //  Conversacion en pantalla
    // =====================================================================
    private void abajo() {
        SwingUtilities.invokeLater(() -> {
            conv.revalidate();
            SwingUtilities.invokeLater(() -> {
                JScrollBar b = scroll.getVerticalScrollBar();
                b.setValue(b.getMaximum());
            });
        });
    }

    /** Fila con un texto que se parte en lineas y una etiqueta encima. */
    private static final class Fila extends JPanel implements Alto {
        final Rotulo etiqueta;
        final Texto texto;
        final int izq, der;
        final boolean aLaDerecha, caja, barra;

        Fila(String et, Texto t, int izq, int der, boolean derecha, boolean caja, boolean barra) {
            super(null);
            setOpaque(false);
            etiqueta = et == null ? null : Controles.etiqueta(et, 10, Tema.TINTA2).alinea(derecha ? Rotulo.DERECHA : Rotulo.IZQUIERDA);
            texto = t;
            this.izq = izq;
            this.der = der;
            aLaDerecha = derecha;
            this.caja = caja;
            this.barra = barra;
            if (etiqueta != null) add(etiqueta);
            add(texto);
        }

        int anchoTexto(int w) {
            int max = w - izq - der;
            return aLaDerecha ? Math.min(max, texto.anchoNatural()) : max;
        }

        @Override
        public int alto(int w) {
            int h = etiqueta == null ? 0 : etiqueta.getPreferredSize().height + 3;
            return h + texto.alto(anchoTexto(w));
        }

        @Override
        public void doLayout() {
            int w = getWidth(), y = 0;
            if (etiqueta != null) {
                int eh = etiqueta.getPreferredSize().height;
                etiqueta.setBounds(barra ? izq : 0, 0, w - (barra ? izq : 0), eh);
                y = eh + 3;
            }
            int tw = anchoTexto(w);
            texto.setBounds(aLaDerecha ? w - tw : izq, y, tw, texto.alto(tw));
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (barra) {
                g.setColor(Tema.TINTA);
                g.fillRect(0, 0, 3, getHeight());
            }
            if (caja) {
                java.awt.Rectangle r = texto.getBounds();
                g.setColor(Tema.FONDO);
                g.fillRect(r.x, r.y, r.width, r.height);
                Graphics2D2.borde(g, r, Tema.LINEA, 1.5f);
            }
        }
    }

    static final class Graphics2D2 {
        static void borde(Graphics g, java.awt.Rectangle r, Color c, float grosor) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setColor(c);
            g2.setStroke(new java.awt.BasicStroke(grosor));
            float m = grosor / 2;
            g2.draw(new java.awt.geom.Rectangle2D.Float(r.x + m, r.y + m, r.width - grosor, r.height - grosor));
            g2.dispose();
        }
    }

    void anotaYo(String t, boolean guardar) {
        Texto x = new Texto(t, Tema.texto(16), Tema.TINTA);
        x.setBorder(Tema.hueco(7, 10, 7, 10));
        conv.pon(new Fila("TÚ ◂", x, 40, 0, true, true, false), 12);
        if (guardar) pantalla.add(new String[]{"yo", t});
        abajo();
    }

    Texto anotaLana(String t, boolean guardar) {
        Texto x = new Texto(t, Tema.texto(16.5f), Tema.TINTA);
        conv.pon(new Fila("▸ L.A.N.A", x, 12, 20, false, false, true), 12);
        if (guardar) pantalla.add(new String[]{"lana", t});
        abajo();
        return x;
    }

    void anotaAccion(String t, boolean guardar) {
        Texto x = new Texto("▸▸ " + t.toUpperCase(Sistema.ES), Tema.etiqueta(11, 0), Tema.TINTA2);
        x.setBorder(Tema.hueco(0, 12, 0, 0));
        conv.pon(x, 8);
        if (guardar) pantalla.add(new String[]{"accion", t});
        abajo();
    }

    void anotaError(String t, boolean guardar) {
        Texto x = new Texto("警告 · " + t, Tema.etiqueta(13, 0.02f), Tema.FONDO);
        x.setOpaque(true);
        x.setBackground(Tema.TINTA);
        x.setBorder(Tema.hueco(6, 10, 6, 10));
        conv.pon(x, 10);
        if (guardar) pantalla.add(new String[]{"error", t});
        abajo();
    }

    void anotaFuentes(List<String[]> fuentes, boolean guardar) {
        if (fuentes == null || fuentes.isEmpty()) return;
        Columna c = new Columna();
        c.setBorder(Tema.hueco(0, 12, 0, 0));
        c.pon(Controles.etiqueta("FUENTES:", 10, Tema.TINTA2), 0);
        for (String[] f : fuentes) {
            Rotulo r = new Rotulo(f[0], Tema.texto(12.5f), Tema.TINTA).alClic(() -> Sistema.abre(f[1]));
            r.setToolTipText(f[1]);
            c.pon(r, 2);
        }
        conv.pon(c, 4);
        if (guardar) {
            StringBuilder g = new StringBuilder();
            for (String[] f : fuentes) g.append(f[0]).append('\u0001').append(f[1]).append('\u0002');
            pantalla.add(new String[]{"fuentes", g.toString()});
        }
        abajo();
    }

    void guardaPantalla() {
        if (demo) return;
        centro.guardaPantalla();
    }

    void pintaPantalla() {
        for (String[] e : new ArrayList<>(pantalla)) {
            String q = e[0], t = e[1];
            switch (q) {
                case "yo": anotaYo(t, false); break;
                case "lana": anotaLana(t, false); break;
                case "accion": anotaAccion(t, false); break;
                case "error": anotaError(t, false); break;
                case "fuentes": {
                    List<String[]> fs = new ArrayList<>();
                    for (String par : t.split("\u0002")) {
                        String[] p = par.split("\u0001");
                        if (p.length == 2) fs.add(p);
                    }
                    anotaFuentes(fs, false);
                    break;
                }
                default: break;
            }
        }
    }

    // =====================================================================
    //  Preguntar (lo escrito, lo dicho y lo que llega de la burbuja flotante)
    // =====================================================================
    void envia(String texto) {
        final String t = texto.trim();
        if (t.isEmpty() || centro.ocupado) return;
        int orden = Ordenes.de(t);
        if (orden != Ordenes.NINGUNA) {
            entrada.setText("");
            anotaYo(t, true);
            if (orden == Ordenes.REGISTRO) iniciaRegistro();
            else pideBorrarRegistro();
            return;
        }
        entrada.setText("");
        voz.calla();
        anotaYo(t, true);
        muestraEscena();
        aviso(null);
        escTu.setText("TÚ ◂ " + t);
        escLana.setText("");
        centro.ocupado = true;
        btnEnviar.texto("停止\nPARAR");
        respuesta = null;
        final boolean hablar = aj.si("voz", true) && centro.prueba == null;
        centro.hilo.execute(() -> centro.responde(t, "ventana", new Agente.Oyente() {
            @Override
            public void estado(String q) {
                ui(() -> Ventana.this.estado(q));
            }

            @Override
            public void texto(String trozo) {
                if (hablar) voz.trozo(trozo);
                ui(() -> {
                    if (respuesta == null) respuesta = anotaLana("", false);
                    respuesta.append(trozo);
                    abajo();
                    escLana.append(trozo);
                    escCol();
                });
            }

            @Override
            public void herramienta(String nombre, Map<String, Object> e) {
                ui(() -> {
                    if (respuesta != null && respuesta.getText().length() > 0) pantalla.add(new String[]{"lana", respuesta.getText()});
                    respuesta = null;
                    String d = Centro.describe(nombre, e);
                    anotaAccion(d, true);
                    aviso("▸▸ " + d.toUpperCase(Sistema.ES));
                    if (escLana.getText().length() > 0) escLana.append("\n\n");
                });
            }

            @Override
            public void fin(String texto, List<String[]> fuentes) {
                if (hablar) voz.termina();
                ui(() -> {
                    if (respuesta == null && !texto.isEmpty()) respuesta = anotaLana(texto, false);
                    if (respuesta != null) pantalla.add(new String[]{"lana", respuesta.getText()});
                    anotaFuentes(fuentes, true);
                    respuesta = null;
                    termina();
                });
            }

            @Override
            public void error(String m) {
                voz.calla();
                ui(() -> {
                    if (respuesta != null && respuesta.getText().length() > 0) pantalla.add(new String[]{"lana", respuesta.getText()});
                    respuesta = null;
                    anotaError(m, true);
                    escLana.setText(m);
                    termina();
                });
            }
        }));
    }

    private void escCol() {
        SwingUtilities.invokeLater(() -> {
            escScroll.getViewport().getView().revalidate();
            SwingUtilities.invokeLater(() -> escScroll.getVerticalScrollBar().setValue(escScroll.getVerticalScrollBar().getMaximum()));
        });
    }

    private void termina() {
        centro.ocupado = false;
        btnEnviar.texto("送信\nENVIAR");
        estado(voz.habla() ? "habla" : "espera");
        guardaPantalla();
        pintaAccesos();
    }

    private void cancela() {
        centro.agente.cancela.set(true);
        voz.calla();
    }

    // =====================================================================
    //  Voz
    // =====================================================================
    void microfono() {
        if (registrando) {
            if (oido.escuchando()) oido.para();
            else if (regEnPausa) {
                regEnPausa = false;
                siguienteFrase();
            }
            return;
        }
        if (oido.escuchando()) {
            oido.para();
            return;
        }
        if (centro.ocupado) {
            burbuja.sacude();
            return;
        }
        if (!AccesosPC.tiene(AccesosPC.MICROFONO)) {
            tarjetaAcceso(AccesosPC.MICROFONO, "Para escucharte cuando pulses HABLAR o hagas clic en mi burbuja.", si -> {
                if (si) microfono();
            });
            return;
        }
        if (centro.prueba == null && !AccesosPC.tiene(AccesosPC.DICTADO)) {
            tarjetaAcceso(AccesosPC.DICTADO, "Para entender lo que me dices.", si -> {
                if (si) microfono();
            });
            return;
        }
        voz.calla();
        muestraEscena();
        escuchaOrden();
    }

    private void escuchaOrden() {
        escuchando = true;
        estado("escucha");
        aviso(null);
        escTu.setText("TE ESCUCHO…");
        oido.escucha(20000, new OidoPC.Oyente() {
            @Override
            public void nivel(float n) {
                burbuja.nivel(n);
            }

            @Override
            public void empieza() {
                ui(() -> escTu.setText("TE ESCUCHO… (haz clic en la burbuja si has terminado)"));
            }

            @Override
            public void frase(short[] pcm, int n) {
                compruebaOrden(pcm, n);
            }

            @Override
            public void nada(String porque) {
                ui(() -> {
                    escuchando = false;
                    burbuja.nivel(0);
                    escTu.setText("");
                    estado(centro.ocupado ? "piensa" : "espera");
                    if (!porque.isEmpty()) aviso(porque.toUpperCase(Sistema.ES));
                });
            }
        });
    }

    /** En el hilo del oido: comprueba la voz y, si eres tu, la pasa a texto. */
    private void compruebaOrden(short[] pcm, int n) {
        ui(() -> {
            burbuja.nivel(0);
            if (centro.perfil() != null) estado("comprueba");
        });
        Centro.Juicio j = centro.juzga(pcm, n);
        if (j.problema != null) {
            ui(() -> {
                escuchando = false;
                escTu.setText("");
                estado("espera");
                aviso(j.problema.toUpperCase(Sistema.ES));
            });
            return;
        }
        if (j.esOtro()) {
            ui(() -> rechaza(j.veredicto));
            return;
        }
        final Huella.Perfil p = centro.perfil();
        if (j.veredicto != null) ui(() -> {
            burbuja.destella();
            aviso("声紋 · ERES TÚ · " + j.veredicto.parecido() + " %");
        });
        if (centro.prueba != null && !Dictado.listo()) {
            ui(() -> {
                escuchando = false;
                estado("espera");
                escTu.setText("");
                escLana.setText(p == null ? "Te he oído (aún sin registro de voz)." : "Voz reconocida: eres tú.");
            });
            return;
        }
        ui(() -> {
            estado("piensa");
            escTu.setText("…");
        });
        String t;
        try {
            t = centro.transcribe(pcm, 0, n);
        } catch (Throwable e) {
            Registro.anota("dictado: " + e);
            t = null;
        }
        final String texto = t;
        ui(() -> {
            escuchando = false;
            estado("espera");
            if (texto == null) {
                escTu.setText("");
                aviso("NO PUEDO PASAR LA VOZ A TEXTO");
                return;
            }
            String limpio = texto.replaceAll("^[\\s.,¡!¿?]+|[\\s.]+$", "").trim();
            if (limpio.isEmpty()) {
                escTu.setText("");
                aviso("NO TE HE ENTENDIDO");
                return;
            }
            escTu.setText("TÚ ◂ " + limpio);
            if (centro.prueba != null && !"dictado".equals(centro.prueba)) {
                escLana.setText(p == null ? "Te he oído: «" + limpio + "»." : "Voz reconocida: eres tú. Has dicho: «" + limpio + "».");
                return;
            }
            envia(limpio);
        });
    }

    private void rechaza(Huella.Veredicto ver) {
        escuchando = false;
        burbuja.nivel(0);
        estado("espera");
        burbuja.sacude();
        aviso("声紋 · VOZ NO RECONOCIDA · " + ver.parecido() + " %");
        String nombre = centro.nombre();
        String m = "No reconozco tu voz. Solo le hago caso a " + (nombre.isEmpty() ? "mi dueño" : nombre) + ".";
        escTu.setText("");
        escLana.setText(m);
        anotaAccion("voz no reconocida: ignorada (parecido " + ver.parecido() + " %)", !demo && centro.prueba == null);
        if (aj.si("voz", true) && centro.prueba == null) voz.dice(m);
    }

    @Override
    public void hablando(boolean si) {
        ui(() -> {
            if (si) estado("habla");
            else if (!centro.ocupado && !escuchando && !oido.escuchando()) estado("espera");
        });
    }

    // =====================================================================
    //  Protocolo: «Lana, inicia registro de voz»
    // =====================================================================
    void iniciaRegistro() {
        if (centro.ocupado) return;
        if (!AccesosPC.tiene(AccesosPC.MICROFONO)) {
            tarjetaAcceso(AccesosPC.MICROFONO, "Para aprender cómo suena tu voz.", si -> {
                if (si) iniciaRegistro();
            });
            return;
        }
        oido.cancela();
        voz.calla();
        escuchando = false;
        registrando = true;
        regEnPausa = false;
        regFrases = new Huella.Frase[Ordenes.FRASES.length];
        regVectores = new float[Ordenes.FRASES.length][];
        regPendientes.clear();
        for (int i = 0; i < Ordenes.FRASES.length; i++) regPendientes.add(i);
        regFallos = 0;
        regRepeticiones = 0;
        muestraEscena();
        anotaAccion("registro de voz iniciado", centro.prueba == null);
        String m = "Registro de voz iniciado. Te voy a enseñar seis frases: léelas en voz alta, con tu voz de siempre y sin prisa.";
        aviso("声紋 · REGISTRO DE VOZ");
        escTu.setText("");
        escLana.setText(m);
        pista("HAZ CLIC EN LA BURBUJA AL ACABAR CADA FRASE (O ESPERA) · ✕ CANCELA");
        estado("habla");
        centro.hiloVoz.execute(centro::cargaRed);
        if (aj.si("voz", true) && centro.prueba == null && voz.lista()) {
            voz.dice(m);
            voz.alCallar(() -> ui(this::siguienteFrase), m.length());
        } else despues(2000, this::siguienteFrase);
    }

    static void despues(int ms, Runnable r) {
        Timer t = new Timer(ms, e -> r.run());
        t.setRepeats(false);
        t.start();
    }

    private void siguienteFrase() {
        if (!registrando) return;
        final Integer i = regPendientes.peek();
        if (i == null) {
            terminaRegistro();
            return;
        }
        int hechas = 0;
        for (Huella.Frase f : regFrases) if (f != null) hechas++;
        aviso("声紋 · REGISTRO DE VOZ · " + Math.min(Ordenes.FRASES.length, hechas + 1) + "/" + Ordenes.FRASES.length);
        escTu.setText("LEE EN VOZ ALTA:");
        escLana.setText("«" + Ordenes.FRASES[i] + "»");
        estado("escucha");
        oido.escucha(12000, new OidoPC.Oyente() {
            @Override
            public void nivel(float n) {
                burbuja.nivel(n);
            }

            @Override
            public void empieza() {
            }

            @Override
            public void frase(short[] pcm, int n) {
                Huella.Frase f = Huella.analiza(pcm, n);
                String problema = Huella.problema(f, true);
                float[] v = problema == null ? centro.vector(pcm, f) : null;
                Registro.anota(String.format(java.util.Locale.ROOT, "registro frase %d: voz %.1f s, tono %.0f Hz, ruido %.0f dB%s%s", i + 1, f.segundos,
                        f.tonoHz(), f.nivel - f.ruido, v != null ? ", red" : "", problema != null ? " -> " + problema : ""));
                ui(() -> fraseRegistrada(i, f, v, problema));
            }

            @Override
            public void nada(String porque) {
                ui(() -> fraseRegistrada(i, null, null, porque.isEmpty() ? "No te he oído." : porque));
            }
        });
    }

    private void fraseRegistrada(int i, Huella.Frase f, float[] v, String problema) {
        if (!registrando) return;
        burbuja.nivel(0);
        if (f == null || problema != null) {
            regFallos++;
            if (regFallos >= 4) {
                regFallos = 0;
                regEnPausa = true;
                estado("espera");
                aviso("声紋 · REGISTRO EN PAUSA");
                escTu.setText(problema == null ? "" : problema.toUpperCase(Sistema.ES));
                escLana.setText("Cuando quieras seguir, haz clic en la burbuja y lee:\n«" + Ordenes.FRASES[i] + "»");
                return;
            }
            aviso("声紋 · REPÍTELA");
            escTu.setText(problema == null ? "NO TE HE OÍDO" : problema.toUpperCase(Sistema.ES));
            estado("espera");
            despues(1600, () -> {
                if (registrando && !regEnPausa) siguienteFrase();
            });
            return;
        }
        regFallos = 0;
        regPendientes.poll();
        regFrases[i] = f;
        regVectores[i] = v;
        burbuja.destella();
        estado("espera");
        despues(450, this::siguienteFrase);
    }

    private void terminaRegistro() {
        Huella.Perfil p = Huella.crea(new ArrayList<>(Arrays.asList(regFrases)), new ArrayList<>(Arrays.asList(regVectores)));
        int intrusa = Huella.intrusa(p);
        if (intrusa >= 0 && regRepeticiones < 2) {
            regRepeticiones++;
            regFrases[intrusa] = null;
            regPendientes.add(intrusa);
            aviso("声紋 · UNA FRASE NO ENCAJA");
            escTu.setText("ESA NO ME HA SONADO COMO LAS DEMÁS: REPÍTELA");
            despues(1500, this::siguienteFrase);
            return;
        }
        centro.guardaPerfil(p);
        registrando = false;
        Registro.anota(String.format(java.util.Locale.ROOT, "perfil creado: %d frases, red %s, tono %.0f Hz", p.registradas,
                p.usaRed() ? String.format(java.util.Locale.ROOT, "si (%.2f-%.2f)", p.redMin, p.redMedia) : "no", p.total().tonoHz()));
        String nombre = centro.nombre();
        String m = "Listo, ya conozco tu voz" + (nombre.isEmpty() ? "" : ", " + nombre) + ". A partir de ahora solo te hago caso a ti.";
        aviso("声紋 · VOZ REGISTRADA");
        escTu.setText("");
        escLana.setText(m);
        pista(PISTA);
        anotaLana(m, centro.prueba == null);
        guardaPantalla();
        estado("espera");
        if (aj.si("voz", true) && centro.prueba == null) voz.dice(m);
    }

    private void cancelaRegistro() {
        if (!registrando && !regEnPausa) return;
        registrando = false;
        regEnPausa = false;
        oido.cancela();
        burbuja.nivel(0);
        anotaAccion("registro de voz cancelado", centro.prueba == null);
        guardaPantalla();
    }

    void pideBorrarRegistro() {
        if (centro.perfil() == null) {
            anotaLana("No tengo ningún registro de tu voz guardado.", true);
            return;
        }
        tarjetaConfirma("BORRAR REGISTRO DE VOZ", "Olvidaré cómo suena tu voz y haré caso a cualquiera hasta que vuelvas a decir «Lana, inicia registro de voz».", "BORRAR", si -> {
            if (si) {
                centro.borraPerfil();
                anotaLana("Hecho: he olvidado tu voz. Cuando quieras, di «Lana, inicia registro de voz».", true);
                guardaPantalla();
            }
        });
    }

    // =====================================================================
    //  Puente para las herramientas (desde el hilo de L.A.N.A)
    // =====================================================================
    private boolean espera(Consumer<Hecho> que) {
        if (SwingUtilities.isEventDispatchThread()) return false;
        final CountDownLatch fin = new CountDownLatch(1);
        final AtomicBoolean r = new AtomicBoolean(false);
        trae();
        ui(() -> que.accept(si -> {
            r.set(si);
            fin.countDown();
        }));
        try {
            if (!fin.await(5, TimeUnit.MINUTES)) return false;
        } catch (InterruptedException e) {
            return false;
        }
        return r.get();
    }

    @Override
    public boolean pideAcceso(String acceso, String motivo) {
        return espera(h -> tarjetaAcceso(acceso, motivo, h));
    }

    @Override
    public boolean confirma(String titulo, String detalle, String boton) {
        return espera(h -> tarjetaConfirma(titulo, detalle, boton, h));
    }

    // =====================================================================
    //  Tarjetas: pedir acceso y confirmar
    // =====================================================================
    /** Una tarjeta en la conversacion: cabecera en tinta, contenido y botones. */
    final class Tarjeta extends Columna {
        final Columna cuerpo = new Columna();
        JPanel fila;

        Tarjeta(String cabecera) {
            setOpaque(true);
            setBackground(Tema.FONDO);
            setBorder(BorderFactory.createLineBorder(Tema.LINEA, 2));
            pon(Controles.etiqueta(cabecera, 12, Tema.FONDO).relleno(Tema.TINTA).margen(6, 10, 6, 10), 0);
            cuerpo.setBorder(Tema.hueco(0, 10, 0, 10));
            pon(cuerpo, 0);
        }

        void parrafo(String t, float tam, Color c) {
            cuerpo.pon(Controles.parrafo(t, tam, c), 8);
        }

        JPanel botones(String si, String no, Hecho h) {
            fila = new JPanel(new GridLayout(1, no == null ? 1 : 2, 8, 0)) {
                @Override
                public Dimension getPreferredSize() {
                    return new Dimension(100, 42 + 20);
                }
            };
            fila.setOpaque(false);
            fila.setBorder(Tema.hueco(10, 10, 10, 10));
            final boolean[] usada = {false};
            fila.add(Controles.boton(si, true, () -> {
                if (usada[0]) return;
                usada[0] = true;
                h.hecho(true);
            }));
            if (no != null) fila.add(Controles.boton(no, false, () -> {
                if (usada[0]) return;
                usada[0] = true;
                h.hecho(false);
            }));
            pon(fila, 0);
            return fila;
        }

        void cierra(String resultado) {
            if (fila != null) remove(fila);
            fila = null;
            pon(Controles.etiqueta(resultado, 12, Tema.TINTA).margen(8, 10, 10, 10), 0);
            revalidate();
            repaint();
            conv.revalidate();
        }
    }

    Tarjeta tarjeta(String cabecera) {
        if (enEscena) ocultaEscena();          // las tarjetas se ven y se pulsan en la pantalla normal
        Tarjeta t = new Tarjeta(cabecera);
        conv.pon(t, 12);
        abajo();
        return t;
    }

    void tarjetaAcceso(String acceso, String motivo, Hecho h) {
        Tarjeta t = tarjeta("アクセス · L.A.N.A PIDE ACCESO: " + AccesosPC.nombre(acceso));
        if (motivo != null && !motivo.isEmpty()) t.parrafo("«" + motivo + "»", 16, Tema.TINTA);
        t.parrafo(AccesosPC.descripcion(acceso), 13, Tema.TINTA2);
        t.botones("CONCEDER", "AHORA NO", si -> {
            if (!si) {
                t.cierra("✕ NO CONCEDIDO");
                h.hecho(false);
                return;
            }
            concede(acceso, ok -> {
                t.cierra(ok ? "✓ CONCEDIDO" : "✕ NO CONCEDIDO");
                pintaAccesos();
                if (ok) centro.creaAgente();
                h.hecho(ok);
            });
        });
        abajo();
    }

    void tarjetaConfirma(String titulo, String detalle, String boton, Hecho h) {
        Tarjeta t = tarjeta("確認 · " + titulo);
        t.parrafo(detalle, 15, Tema.TINTA);
        t.botones(boton, "NO", si -> {
            t.cierra(si ? "✓ " + boton : "✕ CANCELADO");
            h.hecho(si);
        });
        abajo();
    }

    // =====================================================================
    //  Conceder un acceso
    // =====================================================================
    void concede(String acceso, Hecho h) {
        if (AccesosPC.tiene(acceso)) {
            h.hecho(true);
            return;
        }
        switch (acceso) {
            case AccesosPC.MICROFONO: {
                if (OidoPC.hayMicrofono() || centro.prueba != null) {
                    aj.pon("microfono", true).guarda();
                    h.hecho(true);
                } else {
                    Tarjeta t = tarjeta("音声 · NO ENCUENTRO MICRÓFONO");
                    t.parrafo("Conecta un micrófono (vale el de los auriculares) y vuelve a pulsar HABLAR. Si ya hay uno, puede que Windows lo bloquee: "
                            + "en Configuración > Privacidad y seguridad > Micrófono, activa «Permitir que las aplicaciones de escritorio accedan al micrófono».", 13, Tema.TINTA);
                    t.botones("ABRIR LA CONFIGURACIÓN", "CERRAR", si -> {
                        if (si) Sistema.abre("ms-settings:privacy-microphone");
                        t.cierra(si ? "✓ ABIERTA" : "✕");
                    });
                    h.hecho(false);
                }
                return;
            }
            case AccesosPC.DICTADO:
                descargaDictado(h);
                return;
            case AccesosPC.BURBUJA: {
                if (!AccesosPC.tiene(AccesosPC.MICROFONO)) {
                    concede(AccesosPC.MICROFONO, ok -> {
                        if (ok) concede(AccesosPC.BURBUJA, h);
                        else h.hecho(false);
                    });
                    return;
                }
                aj.pon("burbuja", true).guarda();
                alCambiarBurbuja.run();
                h.hecho(true);
                return;
            }
            case AccesosPC.CLAUDE:
                Paneles.dialogoClaude(this, h);
                return;
            case AccesosPC.GROQ:
            case AccesosPC.NVIDIA:
                Paneles.dialogoNube(this, acceso, h);
                return;
            case AccesosPC.CORREO:
                Paneles.dialogoCorreo(this, h);
                return;
            default:
                h.hecho(false);
        }
    }

    /** Descarga el modelo de voz a texto, con una tarjeta que va diciendo cuanto falta. */
    private void descargaDictado(Hecho h) {
        Tarjeta t = tarjeta("聴写 · DESCARGANDO VOZ A TEXTO");
        Rotulo prog = Controles.etiqueta("EMPEZANDO…", 12, Tema.TINTA).margen(8, 0, 0, 0);
        t.cuerpo.pon(prog, 4);
        Rayas barra = new Rayas(10, 10);
        JPanel caja = new JPanel(null) {
            float f;

            {
                setOpaque(false);
                setPreferredSize(new Dimension(100, 14));
                add(barra);
                putClientProperty("f", 0f);
            }

            @Override
            public void doLayout() {
                Object o = getClientProperty("f");
                f = o instanceof Float ? (Float) o : 0;
                barra.setBounds(0, 0, Math.round(getWidth() * f), getHeight());
            }

            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Tema.LINEA);
                g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            }
        };
        t.cuerpo.pon(caja, 6);
        JPanel hueco = new JPanel();
        hueco.setOpaque(false);
        hueco.setPreferredSize(new Dimension(10, 10));
        t.pon(hueco, 0);
        conv.revalidate();
        new Thread(() -> {
            try {
                Dictado.descarga((hecho, total, que) -> ui(() -> {
                    float f = total > 0 ? hecho / (float) total : 0;
                    prog.texto(que.equals("descargando") ? String.format(Sistema.ES, "DESCARGANDO %d / %d MB", hecho >> 20, Math.max(1, total >> 20))
                            : que.equals("descomprimiendo") ? "DESCOMPRIMIENDO…" : "LISTO");
                    caja.putClientProperty("f", que.equals("descargando") ? f : 1f);
                    caja.revalidate();
                    caja.repaint();
                }));
                ui(() -> {
                    t.cierra("✓ VOZ A TEXTO LISTA (SIN INTERNET)");
                    h.hecho(true);
                });
            } catch (Exception e) {
                ui(() -> {
                    t.cierra("✕ " + (e.getMessage() == null ? e.toString() : e.getMessage()).toUpperCase(Sistema.ES));
                    h.hecho(false);
                });
            }
        }, "lana-descarga").start();
    }

    void pintaAccesos() {
        btnAccesos.texto("接続 ACCESOS " + AccesosPC.concedidos() + "/" + AccesosPC.TODOS.length);
    }

    void panelAccesos() {
        Paneles.accesos(this);
    }

    void ajustes() {
        Paneles.ajustes(this);
    }

    void quita(String id) {
        switch (id) {
            case AccesosPC.CLAUDE:
            case AccesosPC.GROQ:
            case AccesosPC.NVIDIA:
                Caja.quita(id);
                centro.creaAgente();
                break;
            case AccesosPC.CORREO:
                Caja.quita("correo_email");
                Caja.quita("correo_clave");
                break;
            case AccesosPC.BURBUJA:
                aj.pon("burbuja", false).guarda();
                alCambiarBurbuja.run();
                break;
            case AccesosPC.MICROFONO:
                aj.pon("microfono", false).guarda();
                break;
            case AccesosPC.DICTADO:
                centro.dictado.cierra();
                borra(Dictado.carpeta());
                break;
            default:
                break;
        }
        pintaAccesos();
    }

    private static void borra(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) borra(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // =====================================================================
    //  Modo conversacion: la ventana tenue, el brillo mas bajo y la burbuja 暴
    // =====================================================================
    void muestraEscena() {
        salida.stop();
        if (enEscena) return;
        enEscena = true;
        escenario.setVisible(true);
        escenario.revalidate();
        escenario.repaint();
        if (!registrando) pista(centro.perfil() == null ? "PRIMERA VEZ: DI «LANA, INICIA REGISTRO DE VOZ»" : PISTA);
        if (aj.si("brillo", true) && !demo && centro.prueba == null) new Thread(() -> {
            int b = Sistema.brillo();
            if (b > 5) {
                brilloAntes = b;
                Sistema.brillo(Math.max(5, Math.round(b * 0.6f)));
            }
        }, "lana-brillo").start();
    }

    void ocultaEscena() {
        salida.stop();
        if (!enEscena) return;
        enEscena = false;
        escenario.setVisible(false);
        restauraBrillo();
    }

    void restauraBrillo() {
        final int b = brilloAntes;
        brilloAntes = -1;
        if (b > 0) new Thread(() -> Sistema.brillo(b), "lana-brillo").start();
    }

    private void sal() {
        if (registrando) cancelaRegistro();
        if (oido.escuchando()) oido.cancela();
        escuchando = false;
        burbuja.nivel(0);
        ocultaEscena();
        estado(centro.ocupado ? "piensa" : "espera");
    }

    private boolean puedeSalir() {
        return enEscena && !registrando && !regEnPausa && !centro.ocupado && !escuchando && !oido.escuchando() && !voz.habla() && !demo;
    }

    void aviso(String t) {
        if (t == null || t.isEmpty()) {
            escAviso.setVisible(false);
        } else {
            escAviso.texto(t);
            escAviso.setVisible(true);
        }
        escAviso.getParent().revalidate();
        escCol();
    }

    void pista(String t) {
        escPista.setText(t);
        escPista.getParent().revalidate();
    }

    boolean enEscena() {
        return enEscena;
    }

    // =====================================================================
    //  Primera vez
    // =====================================================================
    void bienvenida() {
        anotaLana("Hola, soy L.A.N.A, ahora también en tu PC. Funciono sin ninguna IA, aquí y gratis: alarmas, temporizadores, volumen, música, "
                + "abrir apps y páginas, buscar en internet, WhatsApp, el correo, la hora, la batería… Y me acuerdo de todo lo que hablemos: lo guardo en tu PC "
                + "y lo busco por palabras («¿qué te dije ayer de Ana?»). Cuando algo se complique, te pediré unirme a Groq, que es gratis.", !demo);
        anotaLana("Lo primero: pulsa HABLAR (o F2) y di «Lana, inicia registro de voz», para que aprenda tu voz y solo te haga caso a ti. "
                + "Si cierras esta ventana sigo aquí, junto al reloj de Windows.", !demo);
        guardaPantalla();
    }

    // =====================================================================
    //  Demostracion (capturas de la compilacion; no guarda nada)
    // =====================================================================
    void demo(String que) {
        demo = true;
        Reloj7.fijo = "10:36";
        conv.removeAll();
        switch (que) {
            case "inicio":
                bienvenida();
                break;
            case "conversacion":
                anotaYo("Lana, pon una alarma a las 7 y media", false);
                anotaAccion("alarma 07:30", false);
                anotaLana("Alarma puesta a las 07:30.", false);
                anotaYo("¿Qué te dije ayer de Ana?", false);
                anotaLana("He encontrado esto:\nAyer a las 18:02 me dijiste: «el cumpleaños de Ana es el sábado, que no se me olvide comprarle el libro».", false);
                anotaYo("Explícame por qué el cielo es azul", false);
                anotaAccion("pide acceso: groq", false);
                tarjetaAcceso(AccesosPC.GROQ, "Esto se me complica sin ayuda. Para pensarlo necesito unirme a Groq, que es gratis.", si -> {
                });
                break;
            case "escena":
                anotaYo("¿Qué tiempo hace en Sevilla?", false);
                muestraEscena();
                estado("habla");
                aviso("▸▸ BUSCA «TIEMPO EN SEVILLA»");
                escTu.setText("TÚ ◂ ¿Qué tiempo hace en Sevilla?");
                escLana.setText("En Sevilla hace sol, 19 grados, y por la tarde puede subir a 23. Mañana sigue despejado.");
                break;
            case "registro":
                muestraEscena();
                estado("escucha");
                aviso("声紋 · REGISTRO DE VOZ · 3/6");
                escTu.setText("LEE EN VOZ ALTA:");
                escLana.setText("«" + Ordenes.FRASES[2] + "»");
                pista("HAZ CLIC EN LA BURBUJA AL ACABAR CADA FRASE (O ESPERA) · ✕ CANCELA");
                burbuja.nivel(0.55f);
                break;
            case "rechazo":
                muestraEscena();
                estado("espera");
                escTu.setText("");
                pista(PISTA);
                aviso("声紋 · VOZ NO RECONOCIDA · 31 %");
                escLana.setText("No reconozco tu voz. Solo le hago caso a mi dueño.");
                break;
            default:
                pintaPantalla();
        }
        conv.revalidate();
    }

    void limpia() {
        conv.removeAll();
        conv.revalidate();
        conv.repaint();
    }

    /** Para las pruebas: escribe y envia. */
    void escribe(String t) {
        entrada.setText(t);
        envia(t);
    }

    void limpiaEscena() {
        escTu.setText("");
        escLana.setText("");
    }

    String lanaDice() {
        return escLana.getText();
    }

    JPanel escenario() {
        return escenario;
    }
}
