package com.lana.pc;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.TextLayout;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.util.function.Consumer;

/**
 * La burbuja de L.A.N.A: el kanji 暴 en un circulo del tamano de una moneda de 1 euro (23,25 mm),
 * que se arrastra con el raton y se queda donde la sueltas. Clic = hablar.
 * Escuchar: anillo que sigue tu voz. Pensar: arcos que giran. Hablar: latido. No reconocerte: sacudida.
 */
public class BurbujaPC extends JComponent {

    public static final float MM_EURO = 23.25f;

    public enum Modo {ESPERA, ESCUCHA, PIENSA, HABLA}

    /** Cuando la burbuja es una ventana encima de las demas: se mueve la ventana. */
    public interface Ventana {
        void empieza();

        void mueve(int dx, int dy);

        void suelta();
    }

    public interface Movida {
        void movida(float fx, float fy);
    }

    private final float radio, lado;
    private Modo modo = Modo.ESPERA;
    private volatile float nivel;
    private float nivelSuave;
    private long sacudida = -1, destello = -1;
    private final long t0 = System.currentTimeMillis();
    private Runnable alClic;
    private Consumer<MouseEvent> alMenu;
    private Ventana ventana;
    private Movida alMover;
    private float fx = 0.5f, fy = 0.74f;
    private boolean pulsada;
    private final Font kanji;
    /** Para las capturas: el instante fijo de la animacion. */
    public static volatile float tiempoFijo = -1;

    public BurbujaPC() {
        // en Swing un pixel de usuario es 1/96 de pulgada (Windows escala el resto)
        radio = MM_EURO / 25.4f * 96f / 2f;
        lado = radio * 2 * 1.45f;
        kanji = Tema.textoNegrita(radio * 1.08f);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setToolTipText("L.A.N.A: clic para hablar, arrastra para moverla");
        Timer t = new Timer(33, e -> {
            if (isShowing()) repaint();
        });
        t.start();
        MouseAdapter m = new MouseAdapter() {
            Point p0;
            int vx0, vy0;
            boolean arrastra;

            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger() && alMenu != null) {
                    alMenu.accept(e);
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                p0 = e.getLocationOnScreen();
                vx0 = getX();
                vy0 = getY();
                arrastra = false;
                pulsada = true;
                repaint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (p0 == null) return;
                Point p = e.getLocationOnScreen();
                int dx = p.x - p0.x, dy = p.y - p0.y;
                if (!arrastra && Math.hypot(dx, dy) > 5) {
                    arrastra = true;
                    pulsada = false;
                    if (ventana != null) ventana.empieza();
                }
                if (!arrastra) return;
                if (ventana != null) ventana.mueve(dx, dy);
                else if (getParent() != null) {
                    int w = getParent().getWidth(), h = getParent().getHeight();
                    setLocation(Math.max(0, Math.min(w - getWidth(), vx0 + dx)), Math.max(0, Math.min(h - getHeight(), vy0 + dy)));
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger() && alMenu != null) {
                    alMenu.accept(e);
                    return;
                }
                if (p0 == null) return;
                p0 = null;
                pulsada = false;
                repaint();
                if (arrastra) {
                    if (ventana != null) ventana.suelta();
                    else if (getParent() != null) {
                        fx = getX() / (float) Math.max(1, getParent().getWidth() - getWidth());
                        fy = getY() / (float) Math.max(1, getParent().getHeight() - getHeight());
                        if (alMover != null) alMover.movida(fx, fy);
                    }
                } else if (alClic != null && SwingUtilities.isLeftMouseButton(e)) alClic.run();
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
    }

    public int lado() {
        return Math.round(lado);
    }

    public float diametro() {
        return radio * 2;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(lado(), lado());
    }

    public void alClic(Runnable r) {
        alClic = r;
    }

    public void alMenu(Consumer<MouseEvent> m) {
        alMenu = m;
    }

    public void ventana(Ventana v) {
        ventana = v;
    }

    public void alMover(Movida m) {
        alMover = m;
    }

    public float fx() {
        return fx;
    }

    public float fy() {
        return fy;
    }

    /** Posicion como fraccion del espacio libre del padre (0..1). */
    public void coloca(float x, float y) {
        fx = Math.max(0, Math.min(1, x));
        fy = Math.max(0, Math.min(1, y));
    }

    public Modo modo() {
        return modo;
    }

    public void modo(Modo m) {
        modo = m;
        repaint();
    }

    public void nivel(float n) {
        nivel = n;
    }

    public void sacude() {
        sacudida = System.currentTimeMillis();
    }

    public void destella() {
        destello = System.currentTimeMillis();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D c = (Graphics2D) g0.create();
        Tema.suave(c);
        long ahora = System.currentTimeMillis();
        float t = tiempoFijo >= 0 ? tiempoFijo : (ahora - t0) / 1000f;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (sacudida >= 0) {
            float s = (ahora - sacudida) / 550f;
            if (s < 1) cx += (float) Math.sin(s * 38) * 5 * (1 - s);
            else sacudida = -1;
        }
        nivelSuave += (nivel - nivelSuave) * 0.35f;
        Color tinta = Tema.TINTA;
        switch (modo) {
            case ESCUCHA: {
                float r = radio + 3 + nivelSuave * radio * 0.36f;
                c.setStroke(new BasicStroke(1.5f + 2.5f * nivelSuave));
                c.setColor(alfa(tinta, (int) (120 + 135 * nivelSuave)));
                c.draw(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
                break;
            }
            case PIENSA: {
                float r = radio + 5;
                c.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                c.setColor(alfa(tinta, 220));
                float a = (t * 300) % 360;
                c.draw(new Arc2D.Float(cx - r, cy - r, 2 * r, 2 * r, -a, -80, Arc2D.OPEN));
                c.draw(new Arc2D.Float(cx - r, cy - r, 2 * r, 2 * r, -a - 180, -80, Arc2D.OPEN));
                break;
            }
            case HABLA: {
                float latido = (float) (0.5 + 0.5 * Math.sin(t * 9.0)) * (float) Math.abs(Math.sin(t * 2.3) * 0.7 + 0.3);
                float r = radio + 3 + latido * radio * 0.28f;
                c.setStroke(new BasicStroke(2));
                c.setColor(alfa(tinta, (int) (90 + 140 * latido)));
                c.draw(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
                c.setColor(alfa(tinta, 60));
                float r2 = r + 5;
                c.draw(new Ellipse2D.Float(cx - r2, cy - r2, 2 * r2, 2 * r2));
                break;
            }
            default: {
                float resp = (float) (0.5 + 0.5 * Math.sin(t * 1.6));
                float r = radio + 3;
                c.setStroke(new BasicStroke(1));
                c.setColor(alfa(tinta, (int) (40 + 50 * resp)));
                c.draw(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
            }
        }
        if (destello >= 0) {
            float s = (ahora - destello) / 500f;
            if (s < 1) {
                float r = radio + 2 + s * radio * 0.4f;
                c.setStroke(new BasicStroke(2));
                c.setColor(alfa(tinta, (int) (255 * (1 - s))));
                c.draw(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
            } else destello = -1;
        }
        float r = radio * (pulsada ? 0.95f : 1f);
        c.setColor(new Color(0, 0, 0, 40));
        c.fill(new Ellipse2D.Float(cx + 1.2f - r, cy + 2f - r, 2 * r, 2 * r));
        c.setColor(tinta);
        c.fill(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
        c.setColor(alfa(Tema.FONDO, 110));
        c.setStroke(new BasicStroke(0.8f));
        float rc = r * 0.87f;
        c.draw(new Ellipse2D.Float(cx - rc, cy - rc, 2 * rc, 2 * rc));
        c.setColor(Tema.FONDO);
        TextLayout l = new TextLayout("暴", kanji.deriveFont(radio * 1.08f * (pulsada ? 0.95f : 1f)), c.getFontRenderContext());
        java.awt.geom.Rectangle2D b = l.getBounds();
        l.draw(c, (float) (cx - b.getCenterX()), (float) (cy - b.getCenterY()));
        c.dispose();
    }

    static Color alfa(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
    }
}
