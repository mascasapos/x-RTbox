package com.lana.pc;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.geom.Ellipse2D;

/** Piezas sueltas con el aspecto de L.A.N.A. */
public final class Controles {

    public static Rotulo etiqueta(String t, float tam, Color c) {
        return new Rotulo(t, Tema.etiqueta(tam), c);
    }

    public static Rotulo boton(String t, boolean lleno, Runnable r) {
        Rotulo b = new Rotulo(t, Tema.etiqueta(13), lleno ? Tema.FONDO : Tema.TINTA).alinea(Rotulo.CENTRO).margen(8, 14, 8, 14);
        if (lleno) b.relleno(Tema.TINTA);
        else b.borde(Tema.LINEA, 1.5f);
        if (r != null) b.alClic(r);
        return b;
    }

    public static Texto parrafo(String t, float tam, Color c) {
        return new Texto(t, Tema.texto(tam), c);
    }

    private static void estilo(JTextField f, String pista) {
        f.setFont(Tema.texto(15));
        f.setForeground(Tema.TINTA);
        f.setBackground(Tema.PAPEL);
        f.setCaretColor(Tema.TINTA);
        f.setSelectionColor(Tema.TINTA);
        f.setSelectedTextColor(Tema.FONDO);
        f.setBorder(Tema.borde(Tema.LINEA, 1, 7, 9, 7, 9));
        f.putClientProperty("lana.pista", pista);
    }

    private static void pista(JTextField f, Graphics g) {
        Object p = f.getClientProperty("lana.pista");
        if (p == null || f.getDocument().getLength() > 0) return;
        Graphics2D g2 = (Graphics2D) g.create();
        Tema.suave(g2);
        g2.setColor(Tema.TINTA2);
        g2.setFont(f.getFont());
        Insets i = f.getInsets();
        g2.drawString(p.toString(), i.left + 2, i.top + g2.getFontMetrics().getAscent() + (f.getHeight() - i.top - i.bottom - g2.getFontMetrics().getHeight()) / 2);
        g2.dispose();
    }

    public static JTextField campo(String pista) {
        JTextField f = new JTextField() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                pista(this, g);
            }
        };
        estilo(f, pista);
        return f;
    }

    public static JPasswordField clave(String pista) {
        JPasswordField f = new JPasswordField() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                pista(this, g);
            }
        };
        estilo(f, pista);
        return f;
    }

    /** Casilla o boton de opcion dibujados como en una pantalla LCD. */
    private static final class Marca implements Icon {
        final boolean redonda;

        Marca(boolean r) {
            redonda = r;
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            Tema.suave(g);
            boolean si = ((AbstractButton) c).isSelected();
            g.setColor(Tema.LINEA);
            g.setStroke(new BasicStroke(1.5f));
            if (redonda) {
                g.draw(new Ellipse2D.Float(x + 1, y + 1, 14, 14));
                if (si) g.fill(new Ellipse2D.Float(x + 4.5f, y + 4.5f, 7, 7));
            } else {
                g.drawRect(x + 1, y + 1, 14, 14);
                if (si) g.fillRect(x + 4, y + 4, 9, 9);
            }
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 17;
        }

        @Override
        public int getIconHeight() {
            return 17;
        }
    }

    public static JCheckBox casilla(String t, boolean si) {
        JCheckBox c = new JCheckBox(t, si);
        c.setIcon(new Marca(false));
        c.setSelectedIcon(new Marca(false));
        c.setFont(Tema.texto(14));
        c.setForeground(Tema.TINTA);
        c.setOpaque(false);
        c.setFocusPainted(false);
        c.setIconTextGap(8);
        return c;
    }

    public static JRadioButton opcion(ButtonGroup g, String t, boolean si) {
        JRadioButton r = new JRadioButton(t, si);
        r.setIcon(new Marca(true));
        r.setSelectedIcon(new Marca(true));
        r.setFont(Tema.texto(14));
        r.setForeground(Tema.TINTA);
        r.setOpaque(false);
        r.setFocusPainted(false);
        r.setIconTextGap(8);
        g.add(r);
        return r;
    }

    public static JScrollPane desplaza(JComponent c, Color fondo) {
        JScrollPane s = new JScrollPane(c, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.setViewportBorder(null);
        s.getViewport().setBackground(fondo);
        s.setBackground(fondo);
        s.getViewport().setOpaque(true);
        s.getVerticalScrollBar().setUI(new Tema.Barra());
        s.getVerticalScrollBar().setBackground(fondo);
        s.getVerticalScrollBar().setPreferredSize(new java.awt.Dimension(9, 0));
        s.getVerticalScrollBar().setUnitIncrement(24);
        return s;
    }
}
