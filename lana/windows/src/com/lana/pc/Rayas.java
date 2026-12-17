package com.lana.pc;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Line2D;

/** Rayas en diagonal (decoracion, y lo que esta sin acceso). */
public class Rayas extends JComponent {

    private Color color = Tema.TINTA2;

    public Rayas(int w, int h) {
        setPreferredSize(new Dimension(w, h));
        setOpaque(false);
    }

    public Rayas color(Color c) {
        color = c;
        repaint();
        return this;
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        Tema.suave(g);
        int w = getWidth(), h = getHeight();
        g.clipRect(0, 0, w, h);
        g.setColor(color);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        for (float x = -h; x < w + h; x += 7) g.draw(new Line2D.Float(x, h, x + h, 0));
        g.dispose();
    }
}
