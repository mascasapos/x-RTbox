package com.lana.asistente;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import java.util.Calendar;

/**
 * Reloj de 7 segmentos como una pantalla LCD apagadita: los segmentos encendidos en tinta y los
 * apagados se ven muy flojos debajo.
 */
public class Reloj7 extends View {

    private static final int[] SEG = {
            0b1111110, 0b0110000, 0b1101101, 0b1111001, 0b0110011, 0b1011011, 0b1011111, 0b1110000, 0b1111111, 0b1111011};
    private final Paint encendido = new Paint(Paint.ANTI_ALIAS_FLAG), apagado = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path p = new Path();
    private String texto = "88:88";
    private boolean puntos = true;
    private final Runnable tic = new Runnable() {
        @Override
        public void run() {
            Calendar c = Calendar.getInstance();
            texto = String.format(java.util.Locale.ROOT, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
            puntos = c.get(Calendar.SECOND) % 2 == 0;
            invalidate();
            postDelayed(this, 1000 - System.currentTimeMillis() % 1000);
        }
    };

    public Reloj7(Context c, AttributeSet a) {
        super(c, a);
        encendido.setColor(c.getColor(R.color.tinta));
        apagado.setColor(c.getColor(R.color.fantasma));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(tic);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tic);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        float w = h * 0.55f;                 // ancho de una cifra
        float sep = h * 0.12f, dos = h * 0.28f;
        float total = 4 * w + 3 * sep + dos;
        float x = getWidth() - getPaddingRight() - total;
        float y = getPaddingTop();
        int k = 0;
        for (int i = 0; i < texto.length(); i++) {
            char ch = texto.charAt(i);
            if (ch == ':') {
                float r = h * 0.07f, cx = x + dos / 2 - sep / 2;
                c.drawRect(cx - r, y + h * 0.30f - r, cx + r, y + h * 0.30f + r, puntos ? encendido : apagado);
                c.drawRect(cx - r, y + h * 0.70f - r, cx + r, y + h * 0.70f + r, puntos ? encendido : apagado);
                x += dos;
                continue;
            }
            int m = ch >= '0' && ch <= '9' ? SEG[ch - '0'] : (ch == '-' ? 0b0000001 : 0);
            cifra(c, x, y, w, h, m);
            x += w + sep;
            k++;
        }
    }

    private void cifra(Canvas c, float x, float y, float w, float h, int m) {
        float t = w * 0.2f, g = t * 0.18f;
        float l = x + t / 2, r = x + w - t / 2, top = y + t / 2, mid = y + h / 2, bot = y + h - t / 2;
        // a b c d e f g
        float[][] s = {
                {0, l, r, top}, {1, r, top, mid}, {1, r, mid, bot}, {0, l, r, bot}, {1, l, mid, bot}, {1, l, top, mid}, {0, l, r, mid}};
        for (int i = 0; i < 7; i++) {
            boolean on = (m & (1 << (6 - i))) != 0;
            p.reset();
            if (s[i][0] == 0) horizontal(s[i][1], s[i][2], s[i][3], t, g);
            else vertical(s[i][1], s[i][2], s[i][3], t, g);
            c.drawPath(p, on ? encendido : apagado);
        }
    }

    private void horizontal(float x0, float x1, float yc, float t, float g) {
        p.moveTo(x0 + g, yc);
        p.lineTo(x0 + g + t / 2, yc - t / 2);
        p.lineTo(x1 - g - t / 2, yc - t / 2);
        p.lineTo(x1 - g, yc);
        p.lineTo(x1 - g - t / 2, yc + t / 2);
        p.lineTo(x0 + g + t / 2, yc + t / 2);
        p.close();
    }

    private void vertical(float xc, float y0, float y1, float t, float g) {
        p.moveTo(xc, y0 + g);
        p.lineTo(xc + t / 2, y0 + g + t / 2);
        p.lineTo(xc + t / 2, y1 - g - t / 2);
        p.lineTo(xc, y1 - g);
        p.lineTo(xc - t / 2, y1 - g - t / 2);
        p.lineTo(xc - t / 2, y0 + g + t / 2);
        p.close();
    }
}
