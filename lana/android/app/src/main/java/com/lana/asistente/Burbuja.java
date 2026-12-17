package com.lana.asistente;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * La burbuja de L.A.N.A: el kanji 暴 en un circulo del tamano de una moneda de 1 euro (23,25 mm),
 * que se arrastra con el dedo y se queda donde la sueltas. Tocarla = hablar.
 * Se mueve segun lo que hace: escuchar (anillo que sigue tu voz), pensar (arco que gira),
 * hablar (latido), no reconocerte (sacudida).
 */
public class Burbuja extends View {

    public static final float MM_EURO = 23.25f;

    public interface Movida {
        void movida(float fx, float fy);
    }

    public enum Modo {ESPERA, ESCUCHA, PIENSA, HABLA}

    /** Cuando la burbuja es una ventana encima de otras apps: se mueve la ventana, no la vista. */
    public interface Ventana {
        void empieza();

        void mueve(float dx, float dy);

        void suelta();
    }

    private final Paint disco = new Paint(Paint.ANTI_ALIAS_FLAG), letra = new Paint(Paint.ANTI_ALIAS_FLAG),
            aro = new Paint(Paint.ANTI_ALIAS_FLAG), sombra = new Paint(Paint.ANTI_ALIAS_FLAG), canto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF caja = new RectF();
    private final float dp, radio, lado;
    private final int toque;
    private Modo modo = Modo.ESPERA;
    private volatile float nivel;
    private float nivelSuave;
    private long sacudida = -1, destello = -1;
    private final long t0 = SystemClock.uptimeMillis();
    private Movida alMover;
    private Ventana ventana;
    private float fx = 0.5f, fy = 0.74f;

    public Burbuja(Context c) {
        super(c);
        DisplayMetrics m = getResources().getDisplayMetrics();
        dp = m.density;
        float ppp = (m.xdpi + m.ydpi) / 2;                       // puntos por pulgada reales de la pantalla
        if (ppp < 0.6f * m.densityDpi || ppp > 1.6f * m.densityDpi) ppp = m.densityDpi;
        radio = MM_EURO / 25.4f * ppp / 2;
        lado = radio * 2 * 1.45f;
        toque = ViewConfiguration.get(c).getScaledTouchSlop();
        int tinta = c.getColor(R.color.tinta), fondo = c.getColor(R.color.fondo);
        disco.setColor(tinta);
        letra.setColor(fondo);
        letra.setTextAlign(Paint.Align.CENTER);
        letra.setTextSize(radio * 1.08f);
        letra.setFakeBoldText(true);
        aro.setStyle(Paint.Style.STROKE);
        aro.setColor(tinta);
        aro.setStrokeCap(Paint.Cap.ROUND);
        canto.setStyle(Paint.Style.STROKE);
        canto.setColor(fondo);
        canto.setAlpha(110);
        canto.setStrokeWidth(Math.max(1, dp * 0.8f));
        sombra.setColor(0xFF000000);
        sombra.setAlpha(40);
        setContentDescription("L.A.N.A: toca para hablar, arrastra para moverla");
        setClickable(true);
    }

    /** Lado de la vista en pixeles (la moneda y su halo). */
    public int lado() {
        return Math.round(lado);
    }

    public float diametroPx() {
        return radio * 2;
    }

    public void alMover(Movida m) {
        alMover = m;
    }

    public void ventana(Ventana v) {
        ventana = v;
    }

    public Modo modo() {
        return modo;
    }

    public void modo(Modo m) {
        if (m == modo) return;
        modo = m;
        invalidate();
    }

    public void nivel(float n) {
        nivel = n;
    }

    public void sacude() {
        sacudida = SystemClock.uptimeMillis();
        invalidate();
    }

    public void destella() {
        destello = SystemClock.uptimeMillis();
        invalidate();
    }

    /** Pone la burbuja en (fx, fy): fracciones del espacio libre del padre (0..1). */
    public void coloca(float x, float y) {
        fx = Math.max(0, Math.min(1, x));
        fy = Math.max(0, Math.min(1, y));
        aplica();
    }

    private void aplica() {
        if (ventana != null) return;                    // como ventana flotante la coloca el servicio
        if (!(getParent() instanceof View)) return;
        View p = (View) getParent();
        if (p.getWidth() == 0) {
            post(this::aplica);
            return;
        }
        setX(fx * (p.getWidth() - lado));
        setY(fy * (p.getHeight() - lado));
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(lado), Math.round(lado));
    }

    @Override
    protected void onLayout(boolean cambio, int l, int t, int r, int b) {
        super.onLayout(cambio, l, t, r, b);
        if (cambio) aplica();
    }

    // ---------------- dibujo ----------------
    @Override
    protected void onDraw(Canvas c) {
        long ahora = SystemClock.uptimeMillis();
        float t = (ahora - t0) / 1000f;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        boolean anima = modo != Modo.ESPERA;
        if (sacudida >= 0) {
            float s = (ahora - sacudida) / 550f;
            if (s < 1) {
                cx += (float) Math.sin(s * 38) * dp * 5 * (1 - s);
                anima = true;
            } else sacudida = -1;
        }
        nivelSuave += (nivel - nivelSuave) * 0.35f;
        // halo segun lo que hace
        switch (modo) {
            case ESCUCHA: {
                float r = radio + dp * 3 + nivelSuave * radio * 0.36f;
                aro.setStrokeWidth(dp * (1.5f + 2.5f * nivelSuave));
                aro.setAlpha((int) (120 + 135 * nivelSuave));
                c.drawCircle(cx, cy, r, aro);
                break;
            }
            case PIENSA: {
                float r = radio + dp * 5;
                caja.set(cx - r, cy - r, cx + r, cy + r);
                aro.setStrokeWidth(dp * 2.5f);
                aro.setAlpha(220);
                float a = (t * 300) % 360;
                c.drawArc(caja, a, 80, false, aro);
                c.drawArc(caja, a + 180, 80, false, aro);
                break;
            }
            case HABLA: {
                float latido = (float) (0.5 + 0.5 * Math.sin(t * 9.0)) * (float) Math.abs(Math.sin(t * 2.3) * 0.7 + 0.3);
                float r = radio + dp * 3 + latido * radio * 0.28f;
                aro.setStrokeWidth(dp * 2);
                aro.setAlpha((int) (90 + 140 * latido));
                c.drawCircle(cx, cy, r, aro);
                aro.setAlpha(60);
                c.drawCircle(cx, cy, r + dp * 5, aro);
                break;
            }
            default: {
                float resp = (float) (0.5 + 0.5 * Math.sin(t * 1.6));
                aro.setStrokeWidth(dp);
                aro.setAlpha((int) (40 + 50 * resp));
                c.drawCircle(cx, cy, radio + dp * 3, aro);
            }
        }
        if (destello >= 0) {
            float s = (ahora - destello) / 500f;
            if (s < 1) {
                aro.setStrokeWidth(dp * 2);
                aro.setAlpha((int) (255 * (1 - s)));
                c.drawCircle(cx, cy, radio + dp * 2 + s * radio * 0.4f, aro);
                anima = true;
            } else destello = -1;
        }
        // la moneda
        float pulsada = isPressed() ? 0.95f : 1f;
        float r = radio * pulsada;
        c.drawCircle(cx + dp * 1.2f, cy + dp * 2f, r, sombra);
        c.drawCircle(cx, cy, r, disco);
        c.drawCircle(cx, cy, r * 0.87f, canto);
        letra.setTextSize(radio * 1.08f * pulsada);
        Paint.FontMetrics fm = letra.getFontMetrics();
        c.drawText("暴", cx, cy - (fm.ascent + fm.descent) / 2, letra);
        if (anima) postInvalidateOnAnimation();
        else postInvalidateDelayed(60);
    }

    // ---------------- arrastrar, tocar o mantener ----------------
    private float x0, y0, vx0, vy0;
    private boolean arrastrando, largo;
    private final Runnable pulsacionLarga = () -> {
        if (!arrastrando && isPressed()) {
            largo = true;
            setPressed(false);
            performLongClick();
        }
    };

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        View p = getParent() instanceof View ? (View) getParent() : null;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getRawX();
                y0 = e.getRawY();
                vx0 = getX();
                vy0 = getY();
                arrastrando = false;
                largo = false;
                setPressed(true);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (isLongClickable()) postDelayed(pulsacionLarga, ViewConfiguration.getLongPressTimeout());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                if (!arrastrando && !largo && Math.hypot(dx, dy) > toque) {
                    arrastrando = true;
                    removeCallbacks(pulsacionLarga);
                    setPressed(false);
                    if (ventana != null) ventana.empieza();
                }
                if (arrastrando) {
                    if (ventana != null) ventana.mueve(dx, dy);
                    else if (p != null) {
                        setX(Math.max(0, Math.min(p.getWidth() - lado, vx0 + dx)));
                        setY(Math.max(0, Math.min(p.getHeight() - lado, vy0 + dy)));
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                removeCallbacks(pulsacionLarga);
                setPressed(false);
                invalidate();
                if (largo) return true;
                if (arrastrando) {
                    if (ventana != null) ventana.suelta();
                    else if (p != null) {
                        float libreX = Math.max(1, p.getWidth() - lado), libreY = Math.max(1, p.getHeight() - lado);
                        fx = getX() / libreX;
                        fy = getY() / libreY;
                        if (alMover != null) alMover.movida(fx, fy);
                    }
                } else performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(pulsacionLarga);
                setPressed(false);
                if (arrastrando && ventana != null) ventana.suelta();
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    public static ViewGroup.LayoutParams medidas(Burbuja b) {
        return new ViewGroup.LayoutParams(b.lado(), b.lado());
    }
}
