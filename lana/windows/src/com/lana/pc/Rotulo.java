package com.lana.pc;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;

/**
 * Una etiqueta o un boton al estilo de L.A.N.A: varias lineas, letras separadas, con borde o relleno.
 * Si tiene accion es un boton: al pulsarlo se invierte, como una tecla de LCD.
 */
public class Rotulo extends JComponent {

    public static final int IZQUIERDA = 0, CENTRO = 1, DERECHA = 2;

    private String texto;
    private Color tinta, relleno, borde;
    private float grosor = 1.5f;
    private int alineacion = IZQUIERDA, ancho = -1, alto = -1;
    private Insets margen = new Insets(0, 0, 0, 0);
    private Runnable accion;
    private boolean pulsado, encima, activo = true;
    private static final FontRenderContext FRC = new FontRenderContext(new AffineTransform(), true, true);

    public Rotulo(String t, Font f, Color tinta) {
        texto = t;
        setFont(f);
        this.tinta = tinta;
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);
    }

    public Rotulo texto(String t) {
        texto = t == null ? "" : t;
        revalidate();
        repaint();
        return this;
    }

    public String texto() {
        return texto;
    }

    public Rotulo tinta(Color c) {
        tinta = c;
        repaint();
        return this;
    }

    public Rotulo relleno(Color c) {
        relleno = c;
        repaint();
        return this;
    }

    public Rotulo borde(Color c, float g) {
        borde = c;
        grosor = g;
        repaint();
        return this;
    }

    public Rotulo alinea(int a) {
        alineacion = a;
        return this;
    }

    public Rotulo margen(int arriba, int izq, int abajo, int der) {
        margen = new Insets(arriba, izq, abajo, der);
        revalidate();
        return this;
    }

    public Rotulo medidas(int w, int h) {
        ancho = w;
        alto = h;
        revalidate();
        return this;
    }

    public Rotulo activo(boolean a) {
        activo = a;
        repaint();
        return this;
    }

    /** Lo convierte en boton. */
    public Rotulo alClic(Runnable r) {
        if (accion == null) {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFocusable(true);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (!activo || e.getButton() != MouseEvent.BUTTON1) return;
                    pulsado = true;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (!pulsado) return;
                    pulsado = false;
                    repaint();
                    if (contains(e.getPoint()) && accion != null && activo) accion.run();
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    encima = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    encima = false;
                    repaint();
                }
            });
            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if ((e.getKeyCode() == KeyEvent.VK_SPACE || e.getKeyCode() == KeyEvent.VK_ENTER) && accion != null && activo) accion.run();
                }
            });
        }
        accion = r;
        return this;
    }

    private float lineaAlto() {
        TextLayout l = new TextLayout("Áy暴", getFont(), FRC);
        return l.getAscent() + l.getDescent() + Math.max(1, l.getLeading() * 0.5f);
    }

    private static float avance(String s, Font f) {
        if (s.isEmpty()) return 0;
        return new TextLayout(s, f, FRC).getAdvance();
    }

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) return super.getPreferredSize();
        String[] ls = texto.split("\n", -1);
        float w = 0;
        for (String l : ls) w = Math.max(w, avance(l, getFont()));
        int pw = (int) Math.ceil(w) + margen.left + margen.right + 2;
        int ph = (int) Math.ceil(lineaAlto() * ls.length) + margen.top + margen.bottom;
        return new Dimension(ancho >= 0 ? ancho : pw, alto >= 0 ? alto : ph);
    }

    @Override
    public Dimension getMinimumSize() {
        return isMinimumSizeSet() ? super.getMinimumSize() : getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return isMaximumSizeSet() ? super.getMaximumSize() : getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        Tema.suave(g);
        int w = getWidth(), h = getHeight();
        boolean invertido = pulsado || (accion != null && hasFocus() && false);
        Color fondo = relleno, letra = tinta;
        if (!activo) {
            fondo = relleno != null ? Tema.FANTASMA : null;
            letra = relleno != null ? Tema.FONDO : Tema.FANTASMA;
        } else if (invertido) {
            fondo = relleno != null ? Tema.TINTA2 : Tema.TINTA;
            letra = Tema.FONDO;
        } else if (encima && accion != null && relleno == null) {
            fondo = new Color(Tema.TINTA.getRed(), Tema.TINTA.getGreen(), Tema.TINTA.getBlue(), 28);
        }
        if (fondo != null) {
            g.setColor(fondo);
            g.fillRect(0, 0, w, h);
        }
        if (borde != null && !invertido) {
            g.setColor(activo ? borde : Tema.FANTASMA);
            g.setStroke(new java.awt.BasicStroke(grosor));
            float m = grosor / 2;
            g.draw(new java.awt.geom.Rectangle2D.Float(m, m, w - grosor, h - grosor));
        }
        g.setColor(letra);
        String[] ls = texto.split("\n", -1);
        float lh = lineaAlto();
        float total = lh * ls.length;
        float y0 = margen.top + (h - margen.top - margen.bottom - total) / 2;
        for (int i = 0; i < ls.length; i++) {
            if (ls[i].isEmpty()) continue;
            TextLayout l = new TextLayout(ls[i], getFont(), g.getFontRenderContext());
            float aw = l.getAdvance();
            float x;
            switch (alineacion) {
                case CENTRO: x = margen.left + (w - margen.left - margen.right - aw) / 2; break;
                case DERECHA: x = w - margen.right - aw; break;
                default: x = margen.left;
            }
            l.draw(g, x, y0 + lh * i + l.getAscent());
        }
        g.dispose();
    }
}
