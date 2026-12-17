package com.lana.pc;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.Calendar;

/** Reloj de 7 segmentos como una pantalla LCD apagadita: los segmentos encendidos en tinta y los apagados muy flojos. */
public class Reloj7 extends JComponent {

    private static final int[] SEG = {0b1111110, 0b0110000, 0b1101101, 0b1111001, 0b0110011, 0b1011011, 0b1011111, 0b1110000, 0b1111111, 0b1111011};
    private String texto = "88:88";
    private boolean puntos = true;
    private Color encendido = Tema.TINTA, apagado = Tema.FANTASMA;
    public static volatile String fijo;      // para las capturas

    public Reloj7(int w, int h) {
        setPreferredSize(new Dimension(w, h));
        setMinimumSize(new Dimension(w, h));
        setOpaque(false);
        Timer t = new Timer(500, e -> tic());
        t.start();
        tic();
    }

    public void colores(Color on, Color off) {
        encendido = on;
        apagado = off;
        repaint();
    }

    private void tic() {
        Calendar c = Calendar.getInstance();
        String t = fijo != null ? fijo : String.format(java.util.Locale.ROOT, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
        boolean p = fijo != null || c.get(Calendar.SECOND) % 2 == 0;
        if (!t.equals(texto) || p != puntos) {
            texto = t;
            puntos = p;
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        Tema.suave(g);
        float h = getHeight();
        float w = h * 0.55f, sep = h * 0.12f, dos = h * 0.28f;
        float total = 4 * w + 3 * sep + dos;
        float x = getWidth() - total, y = 0;
        for (int i = 0; i < texto.length(); i++) {
            char ch = texto.charAt(i);
            if (ch == ':') {
                float r = h * 0.07f, cx = x + dos / 2 - sep / 2;
                g.setColor(puntos ? encendido : apagado);
                g.fill(new Rectangle2D.Float(cx - r, y + h * 0.30f - r, 2 * r, 2 * r));
                g.fill(new Rectangle2D.Float(cx - r, y + h * 0.70f - r, 2 * r, 2 * r));
                x += dos;
                continue;
            }
            int m = ch >= '0' && ch <= '9' ? SEG[ch - '0'] : (ch == '-' ? 1 : 0);
            cifra(g, x, y, w, h, m);
            x += w + sep;
        }
        g.dispose();
    }

    private void cifra(Graphics2D g, float x, float y, float w, float h, int m) {
        float t = w * 0.2f, gp = t * 0.18f;
        float l = x + t / 2, r = x + w - t / 2, top = y + t / 2, mid = y + h / 2, bot = y + h - t / 2;
        float[][] s = {{0, l, r, top}, {1, r, top, mid}, {1, r, mid, bot}, {0, l, r, bot}, {1, l, mid, bot}, {1, l, top, mid}, {0, l, r, mid}};
        for (int i = 0; i < 7; i++) {
            boolean on = (m & (1 << (6 - i))) != 0;
            Path2D.Float p = new Path2D.Float();
            if (s[i][0] == 0) {
                float x0 = s[i][1], x1 = s[i][2], yc = s[i][3];
                p.moveTo(x0 + gp, yc);
                p.lineTo(x0 + gp + t / 2, yc - t / 2);
                p.lineTo(x1 - gp - t / 2, yc - t / 2);
                p.lineTo(x1 - gp, yc);
                p.lineTo(x1 - gp - t / 2, yc + t / 2);
                p.lineTo(x0 + gp + t / 2, yc + t / 2);
            } else {
                float xc = s[i][1], y0 = s[i][2], y1 = s[i][3];
                p.moveTo(xc, y0 + gp);
                p.lineTo(xc + t / 2, y0 + gp + t / 2);
                p.lineTo(xc + t / 2, y1 - gp - t / 2);
                p.lineTo(xc, y1 - gp);
                p.lineTo(xc - t / 2, y1 - gp - t / 2);
                p.lineTo(xc - t / 2, y0 + gp + t / 2);
            }
            p.closePath();
            g.setColor(on ? encendido : apagado);
            g.fill(p);
        }
    }
}
