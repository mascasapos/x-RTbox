package com.lana.asistente;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.method.ScrollingMovementMethod;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * L.A.N.A en segundo plano: su burbuja 暴 flota encima de cualquier app (WhatsApp, el navegador...).
 * Se arrastra por toda la pantalla y se queda donde la sueltas; tocarla es hablarle; mantenerla pulsada abre
 * L.A.N.A; soltarla sobre la ✕ de abajo la quita. Lo que contesta sale en un bocadillo al lado y lo dice en voz alta.
 * Es un servicio en primer plano de tipo microfono (con su aviso fijo), que es lo que Android exige para
 * poder escuchar con otra app delante.
 */
public class Flotante extends Service implements Herramientas.Puente {

    static final String TAG = "LANA-voz";
    static final String CANAL = "lana_flotante";
    static final int AVISO = 7;
    public static final String PARAR = "com.lana.asistente.PARAR_BURBUJA";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Nucleo n;
    private WindowManager wm;
    private float dp;
    private Burbuja burbuja;
    private WindowManager.LayoutParams lp;
    private boolean puesta, escuchando, trabajando;
    private int x0, y0;
    // bocadillo con lo que dice
    private LinearLayout bocadillo;
    private TextView bocTexto;
    private WindowManager.LayoutParams lpBoc;
    private boolean bocPuesto;
    // papelera para quitarla
    private TextView papelera;
    private boolean papPuesta;
    // tarjeta para confirmar o pedir un acceso
    private View tarjeta;
    private Consumer<Boolean> tarjetaHecho;
    private StringBuilder respuesta = new StringBuilder();
    private final Runnable ocultaBocadillo = () -> {
        quitaBocadillo();
        brillo(false);
    };

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        n = Nucleo.de(this);
        n.flotante = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        dp = getResources().getDisplayMetrics().density;
        burbuja = new Burbuja(this);
        burbuja.setOnClickListener(v -> toca());
        burbuja.setLongClickable(true);
        burbuja.setOnLongClickListener(v -> {
            abreApp(null);
            return true;
        });
        burbuja.ventana(new Burbuja.Ventana() {
            @Override
            public void empieza() {
                x0 = lp.x;
                y0 = lp.y;
                quitaBocadillo();
                muestraPapelera();
            }

            @Override
            public void mueve(float dx, float dy) {
                int[] s = pantalla();
                int lado = burbuja.lado();
                lp.x = Math.max(0, Math.min(s[0] - lado, Math.round(x0 + dx)));
                lp.y = Math.max(0, Math.min(s[1] - lado, Math.round(y0 + dy)));
                if (puesta) wm.updateViewLayout(burbuja, lp);
                if (papelera != null) {
                    boolean c = cerca();
                    papelera.setScaleX(c ? 1.25f : 1f);
                    papelera.setScaleY(c ? 1.25f : 1f);
                }
            }

            @Override
            public void suelta() {
                boolean quitar = cerca();
                quitaPapelera();
                if (quitar) {
                    Log.i(TAG, "burbuja flotante quitada");
                    n.prefs.edit().putBoolean("flotante", false).apply();
                    stopSelf();
                    return;
                }
                int[] s = pantalla();
                int lado = burbuja.lado();
                n.prefs.edit().putFloat("flota_x", lp.x / (float) Math.max(1, s[0] - lado))
                        .putFloat("flota_y", lp.y / (float) Math.max(1, s[1] - lado)).apply();
                logPosicion();
            }
        });
        int lado = burbuja.lado();
        lp = new WindowManager.LayoutParams(lado, lado, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int[] s = pantalla();
        lp.x = Math.round(n.prefs.getFloat("flota_x", 1f) * (s[0] - lado));
        lp.y = Math.round(n.prefs.getFloat("flota_y", 0.32f) * (s[1] - lado));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && PARAR.equals(i.getAction())) {
            n.prefs.edit().putBoolean("flotante", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification aviso = aviso();
            if (Build.VERSION.SDK_INT >= 29) startForeground(AVISO, aviso, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(AVISO, aviso);
        } catch (RuntimeException e) {
            Log.w(TAG, "la burbuja flotante no puede arrancar: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }
        Log.i(TAG, "burbuja flotante en marcha");
        actualiza();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (n.flotante == this) n.flotante = null;
        if (escuchando) n.oido.cancela();
        if (tarjetaHecho != null) {
            Consumer<Boolean> h = tarjetaHecho;
            tarjetaHecho = null;
            h.accept(false);
        }
        quitaTarjeta();
        quitaPapelera();
        quitaBocadillo();
        if (puesta) {
            try {
                wm.removeView(burbuja);
            } catch (RuntimeException e) {
                // ya no estaba
            }
            puesta = false;
        }
        super.onDestroy();
    }

    private Notification aviso() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CANAL) == null) {
            NotificationChannel c = new NotificationChannel(CANAL, "Burbuja flotante", NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Aviso fijo mientras L.A.N.A flota encima de otras apps");
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        }
        PendingIntent abrir = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent parar = PendingIntent.getService(this, 1, new Intent(this, Flotante.class).setAction(PARAR), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CANAL)
                .setSmallIcon(R.drawable.ic_aviso)
                .setContentTitle("L.A.N.A está flotando")
                .setContentText("Toca la burbuja 暴 para hablarle; mantenla pulsada para abrirla.")
                .setContentIntent(abrir)
                .setOngoing(true)
                .setColor(getColor(R.color.tinta))
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "QUITAR BURBUJA", parar).build())
                .build();
    }

    // =====================================================================
    //  Mostrar u ocultar (con la pantalla de L.A.N.A delante no hace falta)
    // =====================================================================
    public void actualiza() {
        boolean ver = !n.actividadVisible && Settings.canDrawOverlays(this);
        if (ver && !puesta) {
            try {
                wm.addView(burbuja, lp);
                puesta = true;
                burbuja.post(() -> burbuja.post(this::logPosicion));
            } catch (RuntimeException e) {
                Log.w(TAG, "no puedo poner la burbuja: " + e);
            }
        } else if (!ver && puesta) {
            if (escuchando) {
                n.oido.cancela();
                escuchando = false;
            }
            quitaBocadillo();
            quitaPapelera();
            brillo(false);
            try {
                wm.removeView(burbuja);
            } catch (RuntimeException e) {
                // ya no estaba
            }
            puesta = false;
        }
    }

    private void logPosicion() {
        if (!puesta) return;
        int[] p = new int[2];
        burbuja.getLocationOnScreen(p);
        Log.i(TAG, "flotante en " + (p[0] + burbuja.getWidth() / 2) + " " + (p[1] + burbuja.getHeight() / 2)
                + " diametro " + Math.round(burbuja.diametroPx()) + " px");
    }

    private int[] pantalla() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect r = wm.getCurrentWindowMetrics().getBounds();
            return new int[]{r.width(), r.height()};
        }
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    private int dp(float v) {
        return Math.round(v * dp);
    }

    // =====================================================================
    //  Hablarle desde la burbuja
    // =====================================================================
    private void toca() {
        if (escuchando) {
            n.oido.para();
            return;
        }
        if (trabajando || n.ocupado) {
            if (n.voz.habla()) n.voz.calla();
            else burbuja.sacude();
            return;
        }
        if (!Accesos.tiene(this, Accesos.MICROFONO)) {
            bocadillo("Necesito el micrófono. Mantén pulsada la burbuja para abrirme y dármelo.");
            programaOcultar();
            return;
        }
        if (n.prueba == null && !n.usaTuberia()) {
            bocadillo("Desde la burbuja solo puedo escucharte en Android 13 o superior. Mantenla pulsada para abrirme.");
            programaOcultar();
            return;
        }
        n.voz.calla();
        escuchando = true;
        ui.removeCallbacks(ocultaBocadillo);
        burbuja.modo(Burbuja.Modo.ESCUCHA);
        brillo(true);
        bocadillo(n.perfil() == null ? "TE ESCUCHO… (aún no conozco tu voz: ábreme y di «Lana, inicia registro de voz»)" : "TE ESCUCHO…");
        n.oido.escucha(20000, new Oido.Oyente() {
            @Override
            public void nivel(float x) {
                burbuja.nivel(x);
            }

            @Override
            public void empieza() {
            }

            @Override
            public void frase(short[] pcm, int len) {
                procesa(pcm, len);
            }

            @Override
            public void nada(String porque) {
                ui.post(() -> {
                    escuchando = false;
                    burbuja.nivel(0);
                    burbuja.modo(Burbuja.Modo.ESPERA);
                    if (porque.isEmpty()) quitaBocadillo();
                    else bocadillo(porque);
                    programaOcultar();
                });
            }
        });
    }

    /** En el hilo del oido: ¿eres tu? Si si, a texto y a L.A.N.A. */
    private void procesa(short[] pcm, int len) {
        ui.post(() -> {
            escuchando = false;
            trabajando = true;
            burbuja.nivel(0);
            burbuja.modo(Burbuja.Modo.PIENSA);
        });
        Nucleo.Juicio j = n.juzga(pcm, len);
        ui.post(() -> {
            if (j.problema != null) {
                termina();
                bocadillo(j.problema);
                return;
            }
            if (j.esOtro()) {
                rechaza(j.veredicto);
                return;
            }
            if (j.veredicto != null) burbuja.destella();
            if (n.prueba != null) {            // pruebas de la compilacion: sin reconocimiento de voz ni Claude
                termina();
                bocadillo(j.veredicto == null ? "Te he oído (aún sin registro de voz)." : "Voz reconocida: eres tú (" + j.veredicto.parecido() + " %).");
                Log.i(TAG, "burbuja: prueba terminada");
                return;
            }
            bocadillo("…");
            n.oido.transcribe(pcm, 0, len, new Oido.Texto() {
                @Override
                public void texto(String t) {
                    pregunta(t);
                }

                @Override
                public void falla(String porque, boolean sinTuberia) {
                    termina();
                    if (sinTuberia) {
                        n.prefs.edit().putBoolean("sin_tuberia", true).apply();
                        bocadillo("Tu móvil no me deja pasarle el audio para entenderte desde la burbuja. Ábreme para hablar.");
                    } else bocadillo(porque);
                }
            });
        });
    }

    private void rechaza(Huella.Veredicto v) {
        termina();
        burbuja.sacude();
        String nombre = n.nombre();
        String m = "No reconozco tu voz. Solo le hago caso a " + (nombre.isEmpty() ? "mi dueño" : nombre) + ".";
        bocadillo(m);
        if (n.prueba != null) Log.i(TAG, "burbuja: prueba terminada (voz rechazada)");
        n.anota("accion", "voz no reconocida desde la burbuja: ignorada (parecido " + v.parecido() + " %)");
        if (n.prefs.getBoolean("voz", true) && n.prueba == null) n.voz.dice(m);
    }

    private void termina() {
        trabajando = false;
        burbuja.modo(Burbuja.Modo.ESPERA);
        programaOcultar();
    }

    private void pregunta(String t) {
        if (Ordenes.de(t) != Ordenes.NINGUNA) {       // el registro de voz se hace en la pantalla de L.A.N.A
            termina();
            abreApp(t);
            return;
        }
        n.anota("yo", t);
        bocadillo("TÚ ◂ " + t);
        respuesta = new StringBuilder();
        n.ocupado = true;
        burbuja.modo(Burbuja.Modo.PIENSA);
        final boolean hablar = n.prefs.getBoolean("voz", true);
        n.hilo.execute(() -> n.responde(t, "burbuja", new Agente.Oyente() {
            @Override
            public void estado(String q) {
            }

            @Override
            public void texto(String trozo) {
                if (hablar) n.voz.trozo(trozo);
                ui.post(() -> {
                    respuesta.append(trozo);
                    bocadillo(respuesta.toString());
                });
            }

            @Override
            public void herramienta(String nombre, Map<String, Object> entrada) {
                ui.post(() -> {
                    if (respuesta.length() > 0) n.anota("lana", respuesta.toString());
                    respuesta = new StringBuilder();
                    String d = MainActivity.describe(nombre, entrada);
                    n.anota("accion", d);
                    bocadillo("▸▸ " + d.toUpperCase());
                });
            }

            @Override
            public void fin(String texto, List<String[]> fuentes) {
                if (hablar) n.voz.termina();
                ui.post(() -> {
                    String r = respuesta.length() > 0 ? respuesta.toString() : texto;
                    if (r != null && !r.isEmpty()) {
                        n.anota("lana", r);
                        bocadillo(r);
                    }
                    if (fuentes != null && !fuentes.isEmpty()) {
                        StringBuilder g = new StringBuilder();
                        for (String[] f : fuentes) g.append(f[0]).append('\u0001').append(f[1]).append('\u0002');
                        n.anota("fuentes", g.toString());
                    }
                    n.ocupado = false;
                    trabajando = false;
                    if (!n.voz.habla()) {
                        burbuja.modo(Burbuja.Modo.ESPERA);
                        programaOcultar();
                    }
                });
            }

            @Override
            public void error(String m) {
                n.voz.calla();
                ui.post(() -> {
                    n.anota("error", m);
                    bocadillo(m);
                    n.ocupado = false;
                    termina();
                });
            }
        }));
    }

    /** Avisos de la voz del nucleo (hilo principal). */
    public void hablando(boolean si) {
        if (!puesta) return;
        if (si) {
            ui.removeCallbacks(ocultaBocadillo);
            burbuja.modo(Burbuja.Modo.HABLA);
            brillo(true);
        } else if (!n.ocupado && !escuchando && !trabajando) {
            burbuja.modo(Burbuja.Modo.ESPERA);
            programaOcultar();
        }
    }

    private void programaOcultar() {
        ui.removeCallbacks(ocultaBocadillo);
        ui.postDelayed(ocultaBocadillo, 9000);
    }

    /** Mientras hablais, el brillo baja a un 60 % (si este Android se lo deja hacer a una burbuja). */
    private void brillo(boolean bajo) {
        if (!puesta) return;
        float b = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (bajo) {
            float actual = 0.5f;
            try {
                actual = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
            } catch (Settings.SettingNotFoundException e) {
                // la mitad
            }
            b = Math.max(0.03f, Math.min(1f, actual) * 0.6f);
        }
        if (lp.screenBrightness == b) return;
        lp.screenBrightness = b;
        try {
            wm.updateViewLayout(burbuja, lp);
        } catch (RuntimeException e) {
            // no estaba puesta
        }
    }

    // =====================================================================
    //  Bocadillo, papelera y tarjetas
    // =====================================================================
    private void bocadillo(String texto) {
        if (!puesta) return;
        if (bocadillo == null) {
            bocadillo = new LinearLayout(this);
            bocadillo.setOrientation(LinearLayout.VERTICAL);
            bocadillo.setBackgroundResource(R.drawable.caja);
            bocadillo.setPadding(dp(12), dp(8), dp(12), dp(10));
            TextView c = new TextView(this);
            c.setText("▸ L.A.N.A");
            c.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            c.setLetterSpacing(0.12f);
            c.setTextColor(getColor(R.color.tinta2));
            c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            bocadillo.addView(c);
            bocTexto = new TextView(this);
            bocTexto.setTextColor(getColor(R.color.tinta));
            bocTexto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            bocTexto.setLineSpacing(0, 1.08f);
            bocTexto.setMaxLines(10);
            bocTexto.setEllipsize(android.text.TextUtils.TruncateAt.START);
            bocadillo.addView(bocTexto);
            bocadillo.setOnClickListener(v -> abreApp(null));
        }
        bocTexto.setText(texto);
        int[] s = pantalla();
        int lado = burbuja.lado(), margen = dp(8);
        int ancho = Math.min(s[0] - 2 * margen, dp(300));
        if (lpBoc == null) {
            lpBoc = new WindowManager.LayoutParams(ancho, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            lpBoc.gravity = Gravity.TOP | Gravity.START;
        }
        lpBoc.width = ancho;
        // la moneda dentro de su ventana (la ventana es mas grande por el halo)
        int d = Math.round(burbuja.diametroPx()), borde = (lado - d) / 2;
        int izq = lp.x + borde, der = lp.x + borde + d, arriba = lp.y + borde, abajo = lp.y + borde + d;
        if (izq - margen >= ancho || s[0] - der - margen >= ancho) {          // cabe al lado
            boolean aLaDerecha = s[0] - der >= izq;
            lpBoc.gravity = Gravity.TOP | Gravity.START;
            lpBoc.x = aLaDerecha ? der + dp(4) : izq - ancho - dp(4);
            lpBoc.y = Math.max(dp(30), Math.min(s[1] - dp(320), arriba));
        } else {                                                             // debajo o encima, centrado en la moneda
            int cx = (izq + der) / 2;
            lpBoc.x = Math.max(margen, Math.min(s[0] - ancho - margen, cx - ancho / 2));
            if (abajo < s[1] * 0.6f) {
                lpBoc.gravity = Gravity.TOP | Gravity.START;
                lpBoc.y = abajo + dp(6);
            } else {
                lpBoc.gravity = Gravity.BOTTOM | Gravity.START;
                lpBoc.y = s[1] - arriba + dp(6);
            }
        }
        try {
            if (!bocPuesto) {
                wm.addView(bocadillo, lpBoc);
                bocPuesto = true;
            } else wm.updateViewLayout(bocadillo, lpBoc);
        } catch (RuntimeException e) {
            Log.w(TAG, "bocadillo: " + e);
        }
    }

    private void quitaBocadillo() {
        if (!bocPuesto) return;
        try {
            wm.removeView(bocadillo);
        } catch (RuntimeException e) {
            // ya no estaba
        }
        bocPuesto = false;
    }

    private void muestraPapelera() {
        if (papPuesta) return;
        if (papelera == null) {
            papelera = new TextView(this);
            papelera.setText("✕");
            papelera.setGravity(Gravity.CENTER);
            papelera.setTextColor(getColor(R.color.fondo));
            papelera.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            papelera.setBackgroundResource(R.drawable.papelera);
        }
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(dp(64), dp(64), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.TOP | Gravity.START;
        int[] s = pantalla();
        l.x = s[0] / 2 - dp(32);
        l.y = s[1] - dp(150);
        try {
            wm.addView(papelera, l);
            papPuesta = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "papelera: " + e);
        }
    }

    private void quitaPapelera() {
        if (!papPuesta) return;
        try {
            wm.removeView(papelera);
        } catch (RuntimeException e) {
            // ya no estaba
        }
        papPuesta = false;
    }

    /** ¿Esta la burbuja encima de la ✕? */
    private boolean cerca() {
        if (!papPuesta) return false;
        int[] s = pantalla();
        int lado = burbuja.lado();
        float cx = lp.x + lado / 2f, cy = lp.y + lado / 2f;
        float px = s[0] / 2f, py = s[1] - dp(150) + dp(32);
        return Math.hypot(cx - px, cy - py) < dp(70);
    }

    private TextView boton(String txt, boolean lleno) {
        TextView b = new TextView(this);
        b.setText(txt);
        b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        b.setLetterSpacing(0.12f);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setBackgroundResource(lleno ? R.drawable.boton_lleno : R.drawable.boton);
        b.setTextColor(getColor(lleno ? R.color.fondo : R.color.tinta));
        return b;
    }

    /** Tarjeta encima de la app que estes usando, con dos botones. */
    private void tarjeta(String cabecera, String detalle, String si, String no, Consumer<Boolean> h) {
        quitaTarjeta();
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackgroundResource(R.drawable.caja);
        TextView c = new TextView(this);
        c.setText(cabecera);
        c.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        c.setLetterSpacing(0.12f);
        c.setTextColor(getColor(R.color.fondo));
        c.setBackgroundResource(R.drawable.lleno);
        c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        c.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.addView(c);
        TextView d = new TextView(this);
        d.setText(detalle);
        d.setTextColor(getColor(R.color.tinta));
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        d.setPadding(dp(12), dp(10), dp(12), 0);
        d.setMaxLines(12);
        d.setMovementMethod(new ScrollingMovementMethod());
        t.addView(d);
        LinearLayout fila = new LinearLayout(this);
        fila.setPadding(dp(12), dp(10), dp(12), dp(12));
        TextView bSi = boton(si, true), bNo = boton(no, false);
        fila.addView(bSi, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(44), 1);
        l2.leftMargin = dp(8);
        fila.addView(bNo, l2);
        t.addView(fila);
        tarjetaHecho = h;
        AtomicBoolean usada = new AtomicBoolean(false);
        View.OnClickListener pulsa = v -> {
            if (usada.getAndSet(true)) return;
            quitaTarjeta();
            Consumer<Boolean> hh = tarjetaHecho;
            tarjetaHecho = null;
            if (hh != null) hh.accept(v == bSi);
        };
        bSi.setOnClickListener(pulsa);
        bNo.setOnClickListener(pulsa);
        int[] s = pantalla();
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(s[0] - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        l.y = dp(64);
        try {
            wm.addView(t, l);
            tarjeta = t;
        } catch (RuntimeException e) {
            Log.w(TAG, "tarjeta: " + e);
            tarjetaHecho = null;
            h.accept(false);
        }
    }

    private void quitaTarjeta() {
        if (tarjeta == null) return;
        try {
            wm.removeView(tarjeta);
        } catch (RuntimeException e) {
            // ya no estaba
        }
        tarjeta = null;
    }

    // =====================================================================
    //  Puente para las herramientas cuando no se ve la pantalla de L.A.N.A
    // =====================================================================
    private boolean espera(Consumer<Consumer<Boolean>> que) {
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        final CountDownLatch fin = new CountDownLatch(1);
        final AtomicBoolean r = new AtomicBoolean(false);
        ui.post(() -> que.accept(si -> {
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
    public boolean confirma(String titulo, String detalle, String boton) {
        return espera(h -> tarjeta("確認 · " + titulo, detalle, boton, "NO", h));
    }

    @Override
    public boolean pideAcceso(String acceso, String motivo) {
        if (Accesos.tiene(this, acceso)) return true;
        return espera(h -> tarjeta("アクセス · L.A.N.A PIDE ACCESO: " + Accesos.nombre(acceso),
                (motivo == null || motivo.isEmpty() ? "" : "«" + motivo + "»\n\n") + Accesos.descripcion(acceso) + "\n\nPara dármelo te abro mi pantalla.",
                "ABRIR L.A.N.A", "AHORA NO", si -> {
                    if (!si) {
                        h.accept(false);
                        return;
                    }
                    n.dejaPendiente(acceso, motivo, h);
                    abreApp(null);
                }));
    }

    @Override
    public boolean flota(boolean activar) {
        if (activar) return true;            // ya estoy flotando
        n.prefs.edit().putBoolean("flotante", false).apply();
        ui.post(this::stopSelf);
        return true;
    }

    /** Esconde la burbuja y el bocadillo un momento (para la captura de pantalla); espera a que se apliquen. */
    public void escondeBurbuja(boolean esconder) {
        java.util.concurrent.CountDownLatch fin = new java.util.concurrent.CountDownLatch(1);
        ui.post(() -> {
            int v = esconder ? View.INVISIBLE : View.VISIBLE;
            if (burbuja != null) burbuja.setVisibility(v);
            if (bocadillo != null) bocadillo.setVisibility(v);
            fin.countDown();
        });
        try {
            fin.await(800, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean abre(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Abre la pantalla de L.A.N.A (con una orden suya, si la hay). */
    private void abreApp(String orden) {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (orden != null) i.putExtra("orden", orden);
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            Log.w(TAG, "no puedo abrir L.A.N.A: " + e);
        }
    }
}
