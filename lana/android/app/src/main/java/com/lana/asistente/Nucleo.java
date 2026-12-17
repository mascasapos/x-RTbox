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
import java.util.Arrays;
import java.util.Collections;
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
    public final Herramientas herramientas;
    /** Todo lo hablado y hecho, en un fichero del movil. */
    public final Archivo archivo;
    /** El cerebro sin IA. */
    public final Local local = new Local();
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
        archivo = new Archivo(c.getFilesDir());
        herramientas = new Herramientas(c, this);
        herramientas.archivo(archivo);
        cargaPantalla();
        agente = new Agente(new Claude(Caja.saca(ctx, "claude")), herramientas, ajustesClaude(), ctx.getFilesDir());
        herramientas.memoria(agente.memoria());
        herramientas.ojos = this::mira;
        hiloVoz.execute(this::cargaRed);          // el oido neuronal se prepara en segundo plano
    }

    // =====================================================================
    //  Ojos: una IA que ve la captura (Groq gratis; NVIDIA de reserva; Claude si es tu cerebro o no hay otra)
    // =====================================================================
    private volatile List<String> visionGroq, visionNvidia;

    private static List<String> vision(String nombre, String base, String clave, String[] conocidos) {
        List<String> ids = new java.util.ArrayList<>();
        try {
            for (String[] m : new Nube(nombre, base, clave, new java.util.ArrayList<>()).modelos()) ids.add(m[0]);
        } catch (Exception e) {
            ids.clear();      // sin lista: los conocidos
        }
        return Vista.eligeVision(ids, conocidos);
    }

    private String mira(byte[] jpeg, String pregunta) throws Exception {
        String ck = Caja.saca(ctx, Accesos.CLAUDE), g = Caja.saca(ctx, Accesos.GROQ), nv = Caja.saca(ctx, Accesos.NVIDIA);
        boolean hayClaude = ck != null && !ck.trim().isEmpty();
        String modelo = prefs.getString("modelo", MainActivity.MODELO_POR_DEFECTO);
        if (hayClaude && "claude".equals(prefs.getString("cerebro", "gratis"))) return Vista.claude(ck, modelo, jpeg, pregunta);
        Exception ultimo = null;
        if (g != null && !g.trim().isEmpty()) try {
            if (visionGroq == null) visionGroq = vision("Groq", Nube.GROQ, g, Vista.GROQ);
            return Vista.openai(Nube.GROQ, g, visionGroq, jpeg, pregunta);
        } catch (Exception e) {
            ultimo = e;
            Log.w(TAG, "ojos de Groq: " + e.getMessage());
        }
        if (nv != null && !nv.trim().isEmpty()) try {
            if (visionNvidia == null) visionNvidia = vision("Nemotron", Nube.NVIDIA, nv, Vista.NVIDIA);
            return Vista.openai(Nube.NVIDIA, nv, visionNvidia, jpeg, pregunta);
        } catch (Exception e) {
            ultimo = e;
            Log.w(TAG, "ojos de NVIDIA: " + e.getMessage());
        }
        if (hayClaude) return Vista.claude(ck, modelo, jpeg, pregunta);
        if (ultimo != null) throw ultimo;
        throw new Exception("para ver imágenes necesito unirme a Groq, que es gratis; dime «únete a Groq»");
    }

    // =====================================================================
    //  Cerebro
    // =====================================================================
    /** Se han cambiado claves o ajustes: los cerebros se vuelven a preparar en la siguiente pregunta. */
    public synchronized void creaAgente() {
        groqC = null;
        nvidiaC = null;
    }

    private Agente.Ajustes ajustesClaude() {
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.modelo = prefs.getString("modelo", MainActivity.MODELO_POR_DEFECTO);
        aj.esfuerzo = prefs.getString("esfuerzo", "low");
        aj.web = prefs.getBoolean("web", true);
        aj.nombre = prefs.getString("nombre", "");
        return aj;
    }

    /** Los cerebros gratis tienen cupos pequenos: menos conversacion y herramientas cortas. */
    private Agente.Ajustes ajustesNube() {
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.nombre = prefs.getString("nombre", "");
        aj.web = false;
        aj.esfuerzo = "";
        aj.cortas = true;
        aj.maxMensajes = 16;
        aj.maxCaracteres = 16000;
        aj.maxTokens = 1500;
        return aj;
    }

    private Nube groqC, nvidiaC;
    private String groqK, nvidiaK;

    @SuppressWarnings("unchecked")
    private List<String> modelos(String acceso, String[] porDefecto) {
        try {
            List<String> l = new ArrayList<>();
            for (Object o : (List<Object>) Json.lee(prefs.getString(acceso + "_modelos", "[]"))) l.add(String.valueOf(o));
            if (!l.isEmpty()) return l;
        } catch (RuntimeException e) {
            // por defecto
        }
        return new ArrayList<>(Arrays.asList(porDefecto));
    }

    static final String[] GROQ_POR_DEFECTO = {"openai/gpt-oss-120b", "qwen/qwen3-32b", "llama-3.3-70b-versatile", "llama-3.1-8b-instant"};
    static final String[] NVIDIA_POR_DEFECTO = {"nvidia/nemotron-3-super-120b-a12b", "nvidia/llama-3.3-nemotron-super-49b-v1.5", "meta/llama-3.3-70b-instruct"};

    private synchronized Nube groq() {
        String k = Caja.saca(ctx, Accesos.GROQ);
        if (k == null || k.trim().isEmpty()) return null;
        if (groqC == null || !k.equals(groqK)) {
            groqC = new Nube("Groq", Nube.GROQ, k, modelos(Accesos.GROQ, GROQ_POR_DEFECTO));
            groqK = k;
        }
        return groqC;
    }

    private synchronized Nube nvidia() {
        String k = Caja.saca(ctx, Accesos.NVIDIA);
        if (k == null || k.trim().isEmpty()) return null;
        if (nvidiaC == null || !k.equals(nvidiaK)) {
            nvidiaC = new Nube("Nemotron", Nube.NVIDIA, k, modelos(Accesos.NVIDIA, NVIDIA_POR_DEFECTO));
            nvidiaK = k;
        }
        return nvidiaC;
    }

    /** El cerebro para lo complicado: {Claude, Agente.Ajustes}, o null si no hay ninguno conectado. forzado: groq, nvidia, claude, auto o null. */
    Object[] cerebro(String forzado) {
        String ck = Caja.saca(ctx, Accesos.CLAUDE);
        boolean hayClaude = ck != null && !ck.trim().isEmpty();
        boolean auto = forzado == null || "auto".equals(forzado);
        if ("claude".equals(forzado) || (auto && "claude".equals(prefs.getString("cerebro", "gratis")) && hayClaude))
            return hayClaude ? new Object[]{new Claude(ck), ajustesClaude()} : null;
        List<Claude> l = new ArrayList<>();
        Nube g = "nvidia".equals(forzado) ? null : groq(), n = "groq".equals(forzado) ? null : nvidia();
        if (g != null) l.add(g);
        if (n != null) l.add(n);
        if (l.isEmpty()) return null;
        return new Object[]{l.size() == 1 ? l.get(0) : new Nube.Relevo(l), ajustesNube()};
    }

    public boolean hayCerebro() {
        return cerebro(null) != null;
    }

    static String accesoDe(String cerebro) {
        if ("claude".equals(cerebro)) return Accesos.CLAUDE;
        if ("nvidia".equals(cerebro)) return Accesos.NVIDIA;
        return Accesos.GROQ;
    }

    // =====================================================================
    //  Responder: primero el movil solo; si se complica, una IA; si no hay, pide unirse a Groq
    // =====================================================================
    private final Local.Contexto contexto = new Local.Contexto() {
        @Override
        public long ahora() {
            return System.currentTimeMillis();
        }

        @Override
        public String nombre() {
            return Nucleo.this.nombre();
        }

        @Override
        public boolean mensajeDe(String chat) {
            try {
                return Accesos.avisosActivos(ctx) && Avisos.paraResponder(chat) != null;
            } catch (RuntimeException e) {
                return false;
            }
        }

        @Override
        public List<String> notas() {
            return agente.memoria().notas();
        }

        @Override
        public boolean ultimaFueIA() {
            return System.currentTimeMillis() - agente.ultimaIA < 3 * 60_000L;
        }
    };

    /** Atiende lo que le dices (llamar desde un hilo de fondo: puede esperar a que concedas un acceso). canal: pantalla o burbuja. */
    public void responde(String t, String canal, Agente.Oyente o0) {
        final long inicio = System.currentTimeMillis();
        final StringBuilder dicho = new StringBuilder();
        Agente.Oyente o = new Agente.Oyente() {
            @Override
            public void estado(String q) {
                o0.estado(q);
            }

            @Override
            public void texto(String x) {
                dicho.append(x);
                o0.texto(x);
            }

            @Override
            public void herramienta(String n, Map<String, Object> e) {
                archivo.anota("accion", MainActivity.describe(n, e), canal);
                o0.herramienta(n, e);
            }

            @Override
            public void fin(String x, List<String[]> f) {
                archivo.anota("lana", dicho.length() > 0 ? dicho.toString() : x, canal);
                o0.fin(x, f);
            }

            @Override
            public void error(String m) {
                archivo.anota("error", m, canal);
                o0.error(m);
            }
        };
        agente.accesos(Accesos.resumen(ctx));
        Local.Plan p = null;
        try {
            p = local.entiende(t, contexto);
        } catch (RuntimeException e) {
            Log.w(TAG, "el cerebro sin IA no ha entendido: " + e);
        }
        archivo.anota("yo", t, canal);
        Log.i(TAG, "responde: " + (p == null ? "complicado" : p.toString()));
        if (p != null && !Local.Plan.CEREBRO.equals(p.tipo) && !Local.Plan.UNIRSE.equals(p.tipo)) {
            ejecutaLocal(p, t, o, inicio);
            return;
        }
        if (p != null && Local.Plan.UNIRSE.equals(p.tipo)) {
            String acceso = accesoDe(p.cerebro), quien = Accesos.nombreCorto(acceso);
            boolean ya = Accesos.tiene(ctx, acceso) || pideAcceso(acceso, "Para pensar lo que se complique.");
            creaAgente();
            String r = ya && Accesos.tiene(ctx, acceso) ? "Hecho: ya estoy conectada a " + quien + ". Lo complicado se lo preguntaré a " + quien + "."
                    : "Vale, sin " + quien + " de momento.";
            o.texto(r);
            o.fin(r, Collections.emptyList());
            return;
        }
        String pregunta = p != null ? p.texto : t, forzado = p != null ? p.cerebro : null;
        Object[] c = cerebro(forzado);
        if (c == null) {
            String acceso = accesoDe(forzado), quien = Accesos.nombreCorto(acceso);
            String motivo = Accesos.GROQ.equals(acceso) ? "Esto se me complica sin ayuda. Para pensarlo necesito unirme a Groq, que es gratis."
                    : "Para preguntárselo a " + quien + " necesito que me des acceso.";
            o.estado("piensa");
            if (prefs.getBoolean("voz", true) && prueba == null) voz.dice(motivo);
            boolean si = pideAcceso(acceso, motivo);
            creaAgente();
            c = si ? cerebro(forzado) : null;
            if (c == null) {
                String r = Accesos.GROQ.equals(acceso) ? "Vale. Sin Groq hago lo sencillo: alarmas, temporizadores, llamadas, mensajes, tu agenda, buscar en lo que hemos hablado… "
                        + "Cuando quieras, dime «únete a Groq»." : "Vale, sin " + quien + ".";
                o.texto(r);
                o.fin(r, Collections.emptyList());
                return;
            }
        }
        agente.pregunta(pregunta, o, (Claude) c[0], (Agente.Ajustes) c[1]);
    }

    private void ejecutaLocal(Local.Plan p, String t, Agente.Oyente o, long inicio) {
        String r;
        switch (p.tipo) {
            case Local.Plan.HERRAMIENTA: {
                o.estado("usa");
                o.herramienta(p.herramienta, p.entrada);
                String res;
                try {
                    res = herramientas.ejecuta(p.herramienta, p.entrada);
                } catch (Exception e) {
                    res = "No he podido: " + (e.getMessage() == null ? e.toString() : e.getMessage());
                }
                r = Local.habla(p, res);
                break;
            }
            case Local.Plan.ARCHIVO: {
                List<Archivo.Entrada> l = archivo.busca(p.consulta, p.desde, Math.min(p.hasta, inicio - 1), 4);
                r = l.isEmpty() ? "No encuentro nada de «" + p.consulta + "» en mi archivo."
                        : (l.size() == 1 ? "He encontrado esto:\n" : "Esto es lo que tengo:\n") + Archivo.cuenta(l);
                break;
            }
            case Local.Plan.ULTIMAS: {
                List<Archivo.Entrada> l = archivo.ultimas(p.quien, p.desde, Math.min(p.hasta, inicio - 1), 5);
                r = l.isEmpty() ? "No tengo nada apuntado de ese momento." : "Lo último:\n" + Archivo.cuenta(l);
                break;
            }
            default:
                r = p.texto == null ? "Hecho." : p.texto;
        }
        o.texto(r);
        o.fin(r, Collections.emptyList());
        agente.anotaLocal(t, r);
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

    @Override
    public boolean flota(boolean activar) {
        Herramientas.Puente c = cara();
        return c != null && c.flota(activar);
    }

    @Override
    public void escondeBurbuja(boolean esconder) {
        Flotante f = flotante;
        if (f != null) f.escondeBurbuja(esconder);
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
