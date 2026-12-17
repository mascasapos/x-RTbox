package com.lana.pc;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.Scrollable;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Rectangle;

/**
 * Columna de filas que ocupan todo el ancho y piden el alto que necesitan para ese ancho (los textos se parten en lineas).
 * Dentro de un JScrollPane se ajusta al ancho de la ventana.
 */
public class Columna extends JPanel implements Scrollable, Alto {

    public static final String MARGEN = "lana.margen";

    public Columna() {
        super(null);
        setLayout(new Disposicion());
        setOpaque(false);
    }

    /** Anade c con un margen por arriba. */
    public Component pon(JComponent c, int arriba) {
        c.putClientProperty(MARGEN, arriba);
        add(c);
        revalidate();
        return c;
    }

    @Override
    public int alto(int ancho) {
        Insets in = getInsets();
        int iw = ancho - in.left - in.right, h = in.top + in.bottom;
        for (Component c : getComponents()) if (c.isVisible()) h += margen(c) + alto(c, iw);
        return h;
    }

    static int margen(Component c) {
        if (c instanceof JComponent) {
            Object m = ((JComponent) c).getClientProperty(MARGEN);
            if (m instanceof Integer) return (Integer) m;
        }
        return 0;
    }

    static int alto(Component c, int w) {
        if (c instanceof Alto) return ((Alto) c).alto(w);
        return c.getPreferredSize().height;
    }

    private static final class Disposicion implements LayoutManager {
        @Override
        public void addLayoutComponent(String n, Component c) {
        }

        @Override
        public void removeLayoutComponent(Component c) {
        }

        @Override
        public Dimension preferredLayoutSize(Container p) {
            int w = p.getWidth() > 0 ? p.getWidth() : 400;
            return new Dimension(w, ((Columna) p).alto(w));
        }

        @Override
        public Dimension minimumLayoutSize(Container p) {
            return new Dimension(50, 10);
        }

        @Override
        public void layoutContainer(Container p) {
            Insets in = p.getInsets();
            int iw = p.getWidth() - in.left - in.right, y = in.top;
            for (Component c : p.getComponents()) {
                if (!c.isVisible()) continue;
                y += margen(c);
                int h = alto(c, iw);
                c.setBounds(in.left, y, iw, h);
                y += h;
            }
        }
    }

    // ---------------- Scrollable ----------------
    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
        return 24;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle r, int o, int d) {
        return Math.max(24, r.height - 40);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() > getPreferredSize().height;
    }
}
