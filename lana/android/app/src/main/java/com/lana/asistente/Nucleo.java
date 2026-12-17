package com.lana.asistente;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * El nucleo de L.A.N.A, uno solo por app: su cerebro (Claude), su voz, su oido, la huella de tu voz y la
 * conversacion. Lo usan la pantalla de L.A.N.A y la burbuja flotante, asi las dos hablan con la misma L.A.N.A.
 * Cuando una herramienta necesita preguntarte algo (un acceso, confirmar un envio), se lo pregunta
 * a la pantalla si la estas viendo, y si no a la burbuja.
 */
public final class Nucleo implements Herramientas.Puente, Voz.Oyente {

    static final String TAG = "LANA-voz";
    private static Nucleo uno;

    public static synchronized Nucleo de(Context c) {
        if (uno == null) uno = new Nucleo(c.getApplicationContext());
        return uno;
    }

    public final Context ctx;
    public final SharedPreferences prefs;
    public final Handler ui = new Handler(Looper.getMainLooper());
    /** Preguntas a Claude (de una en una). */
    public final ExecutorService hilo = Executors.newSingleThreadExecutor();
    /** Trabajo de voz pesado (cargar la red). */
    public final ExecutorService hiloVoz = Executors.newSingleThreadExecutor();
    public volatile Agente agente;
    public final Voz voz;
    public final Oido oido;
    /** Hay una pregunta en marcha (de la pantalla o de la burbuja). */
    public volatile boolean ocupado;
    /** Modo de prueba de voz (ficheros en vez de microfono, sin reconocimiento ni Claude). */
    public volatile String prueba;

    /** La conversacion que se ve en pantalla: {quien, texto}. Solo desde el hilo principal. */
    public final List<String[]> pantalla = new ArrayList<>();
    /** Sube cada vez que la burbuja anade algo, para que la pantalla lo repinte al volver. */
    public int versionPantalla;

    /** Caras: la pantalla (si se ve) y la burbuja flotante (si esta en marcha). */
    public volatile Herramientas.Puente actividad;
    public volatile Voz.Oyente oyenteVoz;
    public volatile Flotante flotante;
    public volatile boolean actividadVisible;

    /** Un acceso que la burbuja ha pedido abrir en la pantalla: la pantalla lo muestra y contesta. */
    public static final class Pendiente {
        public final String acceso, motivo;
        public final java.util.function.Consumer<Boolean> hecho;

        Pendiente(String a, String m, java.util.function.Consumer<Boolean> h) {
            acceso = a;
            motivo = m;
            hecho = h;
        }
    }

    private volatile Pendiente pendiente;

    private Nucleo(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE);
        voz = new Voz(c, this);
        oido = new Oido(c);
        cargaPantalla();
        creaAgente();
        hiloVoz.execute(this::cargaRed);          // el oido neuronal se prepara en segundo plano
    }

    // =====================================================================
    //  Cerebro
    // =====================================================================
    public void creaAgente() {
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.modelo = prefs.getString("modelo", MainActivity.MODELO_POR_DEFECTO);
        aj.esfuerzo = prefs.getString("esfuerzo", "low");
        aj.web = prefs.getBoolean("web", true);
        aj.nombre = prefs.getString("nombre", "");
        Herramientas h = new Herramientas(ctx, this);
        Agente a = new Agente(new Claude(Caja.saca(ctx, "claude")), h, aj, ctx.getFilesDir());
        h.memoria(a.memoria());
        agente = a;
    }

    // ---------------- Puente: a la pantalla si se ve; si no, a la burbuja ----------------
    private Herramientas.Puente cara() {
        Herramientas.Puente a = actividad;
        if (a != null) return a;
        return flotante;
    }

    @Override
    public boolean pideAcceso(String acceso, String motivo) {
        Herramientas.Puente c = cara();
        return c != null && c.pideAcceso(acceso, motivo);
    }

    @Override
    public boolean confirma(String titulo, String detalle, String boton) {
        Herramientas.Puente c = cara();
        return c != null && c.confirma(titulo, detalle, boton);
    }

    @Override
    public boolean abre(Intent i) {
        Herramientas.Puente c = cara();
        if (c != null) return c.abre(i);
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public void dejaPendiente(String acceso, String motivo, java.util.function.Consumer<Boolean> h) {
        pendiente = new Pendiente(acceso, motivo, h);
    }

    public Pendiente tomaPendiente() {
        Pendiente p = pendiente;
        pendiente = null;
        return p;
    }

    // ---------------- Voz: los avisos van a quien los necesita ----------------
    @Override
    public void oyendo(String parcial) {
        Voz.Oyente o = oyenteVoz;
        if (o != null) o.oyendo(parcial);
    }

    @Override
    public void oido(String frase) {
        Voz.Oyente o = oyenteVoz;
        if (o != null) o.oido(frase);
    }

    @Override
    public void sinOir(String porque) {
        Voz.Oyente o = oyenteVoz;
        if (o != null) o.sinOir(porque);
    }

    @Override
    public void hablando(boolean si) {
        Voz.Oyente o = oyenteVoz;
        if (o != null) o.hablando(si);
        Flotante f = flotante;
        if (f != null) ui.post(() -> f.hablando(si));
    }

    /** La pantalla de L.A.N.A se ve o deja de verse: la burbuja flotante se esconde o aparece. */
    public void visible(boolean si) {
        actividadVisible = si;
        Flotante f = flotante;
        if (f != null) ui.post(f::actualiza);
    }

    // =====================================================================
    //  Conversacion compartida
    // =====================================================================
    @SuppressWarnings("unchecked")
    private void cargaPantalla() {
        File f = new File(ctx.getFilesDir(), "pantalla.json");
        if (!f.exists()) return;
        try {
            Object o = Json.lee(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (Object x : (List<Object>) o) {
                Map<String, Object> m = (Map<String, Object>) x;
                pantalla.add(new String[]{Json.texto(m, "q", ""), Json.texto(m, "t", "")});
            }
        } catch (Exception e) {
            pantalla.clear();
        }
    }

    public void guardaPantalla() {
        List<Object> l = new ArrayList<>();
        for (int i = Math.max(0, pantalla.size() - 120); i < pantalla.size(); i++) l.add(Json.mapa("q", pantalla.get(i)[0], "t", pantalla.get(i)[1]));
        try (FileOutputStream o = new FileOutputStream(new File(ctx.getFilesDir(), "pantalla.json"))) {
            o.write(Json.escribe(l).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // sin guardar
        }
    }

    /** Lo que se dice desde la burbuja tambien queda en la conversacion de la pantalla. */
    public void anota(String quien, String texto) {
        if (prueba != null || texto == null || texto.isEmpty()) return;
        pantalla.add(new String[]{quien, texto});
        versionPantalla++;
        guardaPantalla();
    }

    // =====================================================================
    //  Huella de voz
    // =====================================================================
    private Huella.Perfil perfil;
    private boolean perfilLeido;
    private final Object cerrojoRed = new Object();
    public volatile VozNeuronal red;
    private volatile boolean redProbada;

    public synchronized Huella.Perfil perfil() {
        if (!perfilLeido) {
            perfilLeido = true;
            String j = Caja.saca(ctx, "voz");
            if (j != null && !j.isEmpty()) {
                try {
                    perfil = Huella.Perfil.deJson(j);
                } catch (RuntimeException e) {
                    Log.w(TAG, "perfil de voz ilegible", e);
                    perfil = null;
                }
            }
        }
        return perfil;
    }

    public synchronized void guardaPerfil(Huella.Perfil p) {
        perfil = p;
        perfilLeido = true;
        Caja.pon(ctx, "voz", p.json());
    }

    public synchronized void borraPerfil() {
        Caja.quita(ctx, "voz");
        perfil = null;
        perfilLeido = true;
    }

    /** Carga la red neuronal (una vez). Si este movil no puede (otra arquitectura, sin modelo), queda el metodo clasico. */
    public void cargaRed() {
        synchronized (cerrojoRed) {
            if (redProbada) return;
            redProbada = true;
            long t0 = System.currentTimeMillis();
            try {
                File m = new File(ctx.getFilesDir(), VozNeuronal.MODELO);
                String version = "";
                try (InputStream in = ctx.getAssets().open("voz-version.txt")) {
                    byte[] b = new byte[64];
                    int k = Math.max(0, in.read(b));
                    version = new String(b, 0, k, StandardCharsets.UTF_8).trim();
                } catch (Exception e) {
                    // sin version
                }
                if (!m.exists() || !version.equals(prefs.getString("red_version", "?"))) {
                    File tmp = new File(ctx.getFilesDir(), VozNeuronal.MODELO + ".tmp");
                    try (InputStream in = ctx.getAssets().open(VozNeuronal.MODELO); OutputStream o = new FileOutputStream(tmp)) {
                        byte[] b = new byte[1 << 16];
                        for (int k; (k = in.read(b)) > 0; ) o.write(b, 0, k);
                    }
                    if (!tmp.renameTo(m)) throw new java.io.IOException("no se puede guardar el modelo");
                    prefs.edit().putString("red_version", version).apply();
                }
                red = new VozNeuronal(m.getAbsolutePath(), 2);
                Log.i(TAG, "oido neuronal listo (vector de " + red.dim + ", " + (System.currentTimeMillis() - t0) + " ms)");
            } catch (Throwable e) {
                red = null;
                Log.w(TAG, "sin oido neuronal, uso el clasico: " + e);
            }
        }
    }

    public float[] vector(short[] pcm, Huella.Frase f) {
        cargaRed();
        VozNeuronal r = red;
        if (r == null || f.hasta <= f.desde) return null;
        try {
            return r.vector(pcm, f.desde, f.hasta - f.desde);
        } catch (Throwable e) {
            Log.w(TAG, "la red ha fallado: " + e);
            return null;
        }
    }

    /** Lo que se sabe de una frase: si vale, y si es del dueno. */
    public static final class Juicio {
        public Huella.Frase frase;
        /** No vale (ruido, muy corta...): hay que repetirla. */
        public String problema;
        /** null si aun no hay registro de voz. */
        public Huella.Veredicto veredicto;

        public boolean esOtro() {
            return problema == null && veredicto != null && !veredicto.eres;
        }
    }

    /** Analiza una frase y la compara con tu voz (en cualquier hilo menos el principal). Si es clarisimamente tuya, aprende. */
    public Juicio juzga(short[] pcm, int n) {
        Juicio j = new Juicio();
        j.frase = Huella.analiza(pcm, n);
        j.problema = Huella.problema(j.frase, false);
        if (j.problema != null) {
            Log.i(TAG, "frase sin valor: " + j.problema + " (voz " + j.frase.segundos + " s)");
            return j;
        }
        Huella.Perfil p = perfil();
        if (p == null) return j;
        float[] v = vector(pcm, j.frase);
        j.veredicto = Huella.comprueba(p, j.frase, v, prefs.getInt("exigencia", 1));
        Log.i(TAG, "comprueba: " + j.veredicto);
        if (j.veredicto.eres && Huella.aprende(p, j.frase, v, j.veredicto)) {
            guardaPerfil(p);
            Log.i(TAG, "aprende: ya conoce " + (p.frases.size() - p.registradas) + " frases mas");
        }
        return j;
    }

    /** ¿Puedo grabar yo y pasarle el audio al reconocimiento del movil? (Android 13+) */
    public boolean usaTuberia() {
        return Oido.puedeTranscribir(ctx) && !prefs.getBoolean("sin_tuberia", false);
    }

    public String nombre() {
        return prefs.getString("nombre", "").trim();
    }
}
