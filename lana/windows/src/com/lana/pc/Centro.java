package com.lana.pc;

import com.lana.asistente.Agente;
import com.lana.asistente.Archivo;
import com.lana.asistente.Claude;
import com.lana.asistente.Huella;
import com.lana.asistente.Json;
import com.lana.asistente.Local;
import com.lana.asistente.Nube;
import com.lana.asistente.VozNeuronal;

import java.io.File;
import java.io.FileOutputStream;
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
 * El centro de L.A.N.A en el PC (como el Nucleo del movil): sus cerebros, su voz, su oido, tu huella de voz,
 * el archivo y la conversacion. Lo usan la ventana y la burbuja flotante.
 */
public final class Centro implements HerramientasPC.Puente, VozPC.Oyente {

    static final String MODELO_POR_DEFECTO = "claude-sonnet-5-5";
    static final String[] GROQ_POR_DEFECTO = {"openai/gpt-oss-120b", "qwen/qwen3-32b", "llama-3.3-70b-versatile", "llama-3.1-8b-instant"};
    static final String[] NVIDIA_POR_DEFECTO = {"nvidia/nemotron-3-super-120b-a12b", "nvidia/llama-3.3-nemotron-super-49b-v1.5", "meta/llama-3.3-70b-instruct"};

    public final Ajustes aj;
    public final ExecutorService hilo = Executors.newSingleThreadExecutor(r -> hiloDemonio(r, "lana-cerebro"));
    public final ExecutorService hiloVoz = Executors.newSingleThreadExecutor(r -> hiloDemonio(r, "lana-voz-pesada"));
    public final Agente agente;
    public final HerramientasPC herramientas;
    public final Alarmas alarmas;
    public final Archivo archivo;
    public final Local local = new Local();
    public final VozPC voz;
    public final OidoPC oido = new OidoPC();
    public final Dictado dictado = new Dictado();
    public volatile boolean ocupado;
    /** Modo de prueba (ficheros en vez de microfono, sin voz de Windows). */
    public volatile String prueba;

    /** La conversacion que se ve: {quien, texto}. Solo desde el hilo de Swing. */
    public final List<String[]> pantalla = new ArrayList<>();

    /** La ventana: pregunta los accesos y las confirmaciones. */
    public volatile HerramientasPC.Puente cara;
    public volatile VozPC.Oyente oyenteVoz;

    private static Thread hiloDemonio(Runnable r, String n) {
        Thread t = new Thread(r, n);
        t.setDaemon(true);
        return t;
    }

    public Centro() {
        File d = Sistema.datos();
        aj = new Ajustes(d);
        AccesosPC.aj = aj;
        voz = new VozPC(this);
        archivo = new Archivo(d);
        alarmas = new Alarmas(aj);
        herramientas = new HerramientasPC(this, alarmas);
        herramientas.archivo = archivo;
        local.aparato = "el PC";
        local.ayuda = "Sin ninguna IA puedo: poner alarmas y temporizadores, cambiar el volumen, controlar la música, abrir apps y páginas, "
                + "buscar en Google, YouTube o mapas, escribir por WhatsApp, leerte el correo, decirte la hora y la batería, "
                + "recordar lo que me cuentes y buscar en todo lo que hemos hablado. Para lo complicado me uno a Groq, que es gratis.";
        cargaPantalla();
        agente = new Agente(new Claude(Caja.saca(AccesosPC.CLAUDE)), herramientas, ajustesClaude(), d);
        herramientas.memoria = agente.memoria();
        herramientas.ojos = this::mira;
        hiloVoz.execute(this::cargaRed);
    }

    // =====================================================================
    //  Cerebros
    // =====================================================================
    public synchronized void creaAgente() {
        groqC = null;
        nvidiaC = null;
    }

    private void comunes(Agente.Ajustes a) {
        a.nombre = aj.texto("nombre", "");
        a.aparato = "PC";
        a.casa = "su PC con Windows (L.A.N.A para Windows)";
        a.sinHerramientas = HerramientasPC.NO_HAY;
        a.accesos = AccesosPC.PEDIBLES;
    }

    private Agente.Ajustes ajustesClaude() {
        Agente.Ajustes a = new Agente.Ajustes();
        a.modelo = aj.texto("modelo", MODELO_POR_DEFECTO);
        a.esfuerzo = aj.texto("esfuerzo", "low");
        a.web = aj.si("web", true);
        comunes(a);
        return a;
    }

    private Agente.Ajustes ajustesNube() {
        Agente.Ajustes a = new Agente.Ajustes();
        comunes(a);
        a.web = false;
        a.esfuerzo = "";
        a.cortas = true;
        a.maxMensajes = 16;
        a.maxCaracteres = 16000;
        a.maxTokens = 1500;
        return a;
    }

    private Nube groqC, nvidiaC;
    private String groqK, nvidiaK;

    @SuppressWarnings("unchecked")
    private List<String> modelos(String acceso, String[] porDefecto) {
        try {
            List<String> l = new ArrayList<>();
            for (Object o : (List<Object>) Json.lee(aj.texto(acceso + "_modelos", "[]"))) l.add(String.valueOf(o));
            if (!l.isEmpty()) return l;
        } catch (RuntimeException e) {
            // por defecto
        }
        return new ArrayList<>(Arrays.asList(porDefecto));
    }

    private synchronized Nube groq() {
        String k = Caja.saca(AccesosPC.GROQ);
        if (k == null || k.trim().isEmpty()) return null;
        if (groqC == null || !k.equals(groqK)) {
            groqC = new Nube("Groq", Nube.GROQ, k, modelos(AccesosPC.GROQ, GROQ_POR_DEFECTO));
            groqK = k;
        }
        return groqC;
    }

    private synchronized Nube nvidia() {
        String k = Caja.saca(AccesosPC.NVIDIA);
        if (k == null || k.trim().isEmpty()) return null;
        if (nvidiaC == null || !k.equals(nvidiaK)) {
            nvidiaC = new Nube("Nemotron", Nube.NVIDIA, k, modelos(AccesosPC.NVIDIA, NVIDIA_POR_DEFECTO));
            nvidiaK = k;
        }
        return nvidiaC;
    }

    /** {Claude, Agente.Ajustes} para lo complicado, o null. forzado: groq, nvidia, claude, auto o null. */
    Object[] cerebro(String forzado) {
        String ck = Caja.saca(AccesosPC.CLAUDE);
        boolean hayClaude = ck != null && !ck.trim().isEmpty();
        boolean auto = forzado == null || "auto".equals(forzado);
        if ("claude".equals(forzado) || (auto && "claude".equals(aj.texto("cerebro", "gratis")) && hayClaude))
            return hayClaude ? new Object[]{new Claude(ck), ajustesClaude()} : null;
        List<Claude> l = new ArrayList<>();
        Nube g = "nvidia".equals(forzado) ? null : groq(), n = "groq".equals(forzado) ? null : nvidia();
        if (g != null) l.add(g);
        if (n != null) l.add(n);
        if (l.isEmpty()) return null;
        return new Object[]{l.size() == 1 ? l.get(0) : new Nube.Relevo(l), ajustesNube()};
    }

    static String accesoDe(String cerebro) {
        if ("claude".equals(cerebro)) return AccesosPC.CLAUDE;
        if ("nvidia".equals(cerebro)) return AccesosPC.NVIDIA;
        return AccesosPC.GROQ;
    }

    // =====================================================================
    //  Ojos: una IA que ve la captura (Groq gratis; NVIDIA de reserva; Claude si es tu cerebro o no hay otra)
    // =====================================================================
    private volatile List<String> visionGroq, visionNvidia;

    private static List<String> vision(String nombre, String base, String clave, String[] conocidos) {
        List<String> ids = new ArrayList<>();
        try {
            for (String[] m : new Nube(nombre, base, clave, new ArrayList<>()).modelos()) ids.add(m[0]);
        } catch (Exception e) {
            ids.clear();
        }
        return com.lana.asistente.Vista.eligeVision(ids, conocidos);
    }

    private String mira(byte[] jpeg, String pregunta) throws Exception {
        String ck = Caja.saca(AccesosPC.CLAUDE), g = Caja.saca(AccesosPC.GROQ), nv = Caja.saca(AccesosPC.NVIDIA);
        boolean hayClaude = ck != null && !ck.trim().isEmpty();
        String modelo = aj.texto("modelo", MODELO_POR_DEFECTO);
        if (hayClaude && "claude".equals(aj.texto("cerebro", "gratis"))) return com.lana.asistente.Vista.claude(ck, modelo, jpeg, pregunta);
        Exception ultimo = null;
        if (g != null && !g.trim().isEmpty()) try {
            if (visionGroq == null) visionGroq = vision("Groq", Nube.GROQ, g, com.lana.asistente.Vista.GROQ);
            return com.lana.asistente.Vista.openai(Nube.GROQ, g, visionGroq, jpeg, pregunta);
        } catch (Exception e) {
            ultimo = e;
            Registro.anota("ojos de Groq: " + e.getMessage());
        }
        if (nv != null && !nv.trim().isEmpty()) try {
            if (visionNvidia == null) visionNvidia = vision("Nemotron", Nube.NVIDIA, nv, com.lana.asistente.Vista.NVIDIA);
            return com.lana.asistente.Vista.openai(Nube.NVIDIA, nv, visionNvidia, jpeg, pregunta);
        } catch (Exception e) {
            ultimo = e;
            Registro.anota("ojos de NVIDIA: " + e.getMessage());
        }
        if (hayClaude) return com.lana.asistente.Vista.claude(ck, modelo, jpeg, pregunta);
        if (ultimo != null) throw ultimo;
        throw new Exception("para ver imágenes necesito unirme a Groq, que es gratis; dime «únete a Groq»");
    }

    // =====================================================================
    //  Responder: primero ella sola; si se complica, una IA; si no hay, pide unirse a Groq
    // =====================================================================
    private final Local.Contexto contexto = new Local.Contexto() {
        @Override
        public long ahora() {
            return System.currentTimeMillis();
        }

        @Override
        public String nombre() {
            return Centro.this.nombre();
        }

        @Override
        public boolean mensajeDe(String chat) {
            return false;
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

    /** Atiende lo que le dices (desde un hilo de fondo: puede esperar a que concedas un acceso). canal: ventana o burbuja. */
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
                archivo.anota("accion", describe(n, e), canal);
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
        agente.accesos(AccesosPC.resumen());
        Local.Plan p = null;
        try {
            p = local.entiende(t, contexto);
        } catch (RuntimeException e) {
            Registro.anota("el cerebro sin IA no ha entendido: " + e);
        }
        archivo.anota("yo", t, canal);
        Registro.anota("responde: " + (p == null ? "complicado" : p.toString()));
        if (p != null && !Local.Plan.CEREBRO.equals(p.tipo) && !Local.Plan.UNIRSE.equals(p.tipo)) {
            ejecutaLocal(p, t, o, inicio);
            return;
        }
        if (p != null && Local.Plan.UNIRSE.equals(p.tipo)) {
            String acceso = accesoDe(p.cerebro), quien = AccesosPC.nombreCorto(acceso);
            boolean ya = AccesosPC.tiene(acceso) || pideAcceso(acceso, "Para pensar lo que se complique.");
            creaAgente();
            String r = ya && AccesosPC.tiene(acceso) ? "Hecho: ya estoy conectada a " + quien + ". Lo complicado se lo preguntaré a " + quien + "."
                    : "Vale, sin " + quien + " de momento.";
            o.texto(r);
            o.fin(r, Collections.emptyList());
            return;
        }
        String pregunta = p != null ? p.texto : t, forzado = p != null ? p.cerebro : null;
        Object[] c = cerebro(forzado);
        if (c == null) {
            String acceso = accesoDe(forzado), quien = AccesosPC.nombreCorto(acceso);
            String motivo = AccesosPC.GROQ.equals(acceso) ? "Esto se me complica sin ayuda. Para pensarlo necesito unirme a Groq, que es gratis."
                    : "Para preguntárselo a " + quien + " necesito que me des acceso.";
            o.estado("piensa");
            if (aj.si("voz", true) && prueba == null) voz.dice(motivo);
            boolean si = pideAcceso(acceso, motivo);
            creaAgente();
            c = si ? cerebro(forzado) : null;
            if (c == null) {
                String r = AccesosPC.GROQ.equals(acceso) ? "Vale. Sin Groq hago lo sencillo: alarmas, temporizadores, volumen, música, abrir apps, WhatsApp, el correo, "
                        + "buscar en lo que hemos hablado… Cuando quieras, dime «únete a Groq»." : "Vale, sin " + quien + ".";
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

    static String describe(String n, Map<String, Object> e) {
        switch (n) {
            case "pedir_acceso": return "pide acceso: " + Json.texto(e, "acceso", "");
            case "recordar": return "lo recuerda";
            case "olvidar": return "lo olvida";
            case "estado_movil": return "mira el PC";
            case "leer_correo": return "lee el correo";
            case "enviar_correo": return "prepara un correo para " + Json.texto(e, "para", "");
            case "whatsapp_nuevo": return "abre WhatsApp para " + Json.texto(e, "para", "");
            case "poner_alarma": return String.format(java.util.Locale.ROOT, "alarma %02d:%02d", Json.numero(e, "hora", 0), Json.numero(e, "minuto", 0));
            case "temporizador": return "temporizador";
            case "abrir": return "abre " + Json.texto(e, "que", "");
            case "buscar_en": return "busca «" + Json.texto(e, "consulta", "") + "»";
            case "musica": return "música: " + Json.texto(e, "accion", "");
            case "volumen": return "volumen " + Json.numero(e, "nivel", 0) + " %";
            case "ubicacion": return "mira dónde estás";
            case "buscar_archivo": return "busca en su archivo «" + Json.texto(e, "consulta", "") + "»";
            case "modo_burbuja": return Json.si(e, "activar", true) ? "modo burbuja" : "quita la burbuja";
            case "ver_pantalla": return "mira la pantalla";
            case "linterna":
            case "llamar":
            case "leer_mensajes":
            case "responder_mensaje":
            case "buscar_contacto":
            case "ver_calendario":
            case "crear_evento":
            case "usar_pantalla": return n.replace('_', ' ') + " (solo en el móvil)";
            default: return n;
        }
    }

    // ---------------- Puente: lo pregunta la ventana ----------------
    @Override
    public boolean pideAcceso(String acceso, String motivo) {
        HerramientasPC.Puente c = cara;
        return c != null && c.pideAcceso(acceso, motivo);
    }

    @Override
    public boolean confirma(String titulo, String detalle, String boton) {
        HerramientasPC.Puente c = cara;
        return c != null && c.confirma(titulo, detalle, boton);
    }

    @Override
    public void hablando(boolean si) {
        VozPC.Oyente o = oyenteVoz;
        if (o != null) o.hablando(si);
    }

    // =====================================================================
    //  Conversacion guardada
    // =====================================================================
    @SuppressWarnings("unchecked")
    private void cargaPantalla() {
        File f = new File(Sistema.datos(), "pantalla.json");
        if (!f.exists()) return;
        try {
            for (Object x : (List<Object>) Json.lee(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))) {
                Map<String, Object> m = (Map<String, Object>) x;
                pantalla.add(new String[]{Json.texto(m, "q", ""), Json.texto(m, "t", "")});
            }
        } catch (Exception e) {
            pantalla.clear();
        }
    }

    public void guardaPantalla() {
        if (prueba != null) return;
        List<Object> l = new ArrayList<>();
        for (int i = Math.max(0, pantalla.size() - 150); i < pantalla.size(); i++) l.add(Json.mapa("q", pantalla.get(i)[0], "t", pantalla.get(i)[1]));
        try (FileOutputStream o = new FileOutputStream(new File(Sistema.datos(), "pantalla.json"))) {
            o.write(Json.escribe(l).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // sin guardar
        }
    }

    // =====================================================================
    //  Huella de voz (la misma que en el movil)
    // =====================================================================
    private Huella.Perfil perfil;
    private boolean perfilLeido;
    private final Object cerrojoRed = new Object();
    public volatile VozNeuronal red;
    private volatile boolean redProbada;

    public synchronized Huella.Perfil perfil() {
        if (!perfilLeido) {
            perfilLeido = true;
            String j = Caja.saca("voz");
            if (j != null && !j.isEmpty()) {
                try {
                    perfil = Huella.Perfil.deJson(j);
                } catch (RuntimeException e) {
                    perfil = null;
                }
            }
        }
        return perfil;
    }

    public synchronized void guardaPerfil(Huella.Perfil p) {
        perfil = p;
        perfilLeido = true;
        if (prueba == null || Boolean.getBoolean("lana.guardaVoz")) Caja.pon("voz", p.json());
    }

    public synchronized void borraPerfil() {
        Caja.quita("voz");
        perfil = null;
        perfilLeido = true;
    }

    /** La carpeta de L.A.N.A instalada (donde estan el modelo de voz y las librerias). */
    public static File instalacion() {
        String p = System.getProperty("lana.app");
        if (p != null) return new File(p);
        try {
            File jar = new File(Centro.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return jar.getParentFile();
        } catch (Exception e) {
            return new File(".");
        }
    }

    /** Las librerias de sherpa-onnx (sherpa-onnx-jni.dll y onnxruntime.dll) estan junto al programa. */
    public static void preparaLibrerias() {
        if (System.getProperty("sherpa_onnx.native.path") != null) return;
        for (File d : new File[]{instalacion(), new File(instalacion(), "lib"), new File(instalacion(), "nativo")}) {
            if (new File(d, "sherpa-onnx-jni.dll").exists() || new File(d, "libsherpa-onnx-jni.so").exists()) {
                System.setProperty("sherpa_onnx.native.path", d.getAbsolutePath());
                return;
            }
        }
    }

    public void cargaRed() {
        synchronized (cerrojoRed) {
            if (redProbada) return;
            redProbada = true;
            long t0 = System.currentTimeMillis();
            try {
                preparaLibrerias();
                File m = null;
                for (File d : new File[]{instalacion(), new File(instalacion(), "modelos"), new File(Sistema.datos(), "modelos")})
                    if (new File(d, VozNeuronal.MODELO).exists()) m = new File(d, VozNeuronal.MODELO);
                if (m == null) throw new java.io.FileNotFoundException(VozNeuronal.MODELO);
                red = new VozNeuronal(m.getAbsolutePath(), 2);
                Registro.anota("oído neuronal listo (vector de " + red.dim + ", " + (System.currentTimeMillis() - t0) + " ms)");
            } catch (Throwable e) {
                red = null;
                Registro.anota("sin oído neuronal, uso el clásico: " + e);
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
            return null;
        }
    }

    public static final class Juicio {
        public Huella.Frase frase;
        public String problema;
        public Huella.Veredicto veredicto;

        public boolean esOtro() {
            return problema == null && veredicto != null && !veredicto.eres;
        }
    }

    public Juicio juzga(short[] pcm, int n) {
        Juicio j = new Juicio();
        j.frase = Huella.analiza(pcm, n);
        j.problema = Huella.problema(j.frase, false);
        if (j.problema != null) return j;
        Huella.Perfil p = perfil();
        if (p == null) return j;
        float[] v = vector(pcm, j.frase);
        j.veredicto = Huella.comprueba(p, j.frase, v, aj.entero("exigencia", 1));
        Registro.anota("comprueba: " + j.veredicto);
        if (j.veredicto.eres && Huella.aprende(p, j.frase, v, j.veredicto)) guardaPerfil(p);
        return j;
    }

    /** Voz a texto: el modelo de NVIDIA en el PC. Devuelve null si no esta (hay que pedir el acceso DICTADO). */
    public String transcribe(short[] pcm, int ini, int n) {
        if (!Dictado.listo()) return null;
        preparaLibrerias();
        return dictado.texto(pcm, ini, n);
    }

    public String nombre() {
        return aj.texto("nombre", "").trim();
    }

    public void cierra() {
        voz.cierra();
        oido.cancela();
    }
}
