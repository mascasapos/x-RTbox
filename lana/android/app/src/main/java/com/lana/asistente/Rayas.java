package com.lana.asistente;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Rayas en diagonal (decoracion, y lo que esta sin acceso). */
public class Rayas extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public Rayas(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        p.setColor(c.getColor(R.color.tinta2));
        p.setStrokeWidth(2.2f * d);
        p.setStrokeCap(Paint.Cap.BUTT);
    }

    public void color(int col) {
        p.setColor(col);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.save();
        c.clipRect(0, 0, w, h);
        float paso = 7 * d;
        for (float x = -h; x < w + h; x += paso) c.drawLine(x, h, x + h, 0, p);
        c.restore();
    }
}
