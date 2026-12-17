package com.lana.asistente;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cerebros gratis en la nube con la API al estilo OpenAI: Groq y NVIDIA (Nemotron).
 * Traduce lo que L.A.N.A le manda a Claude (mensajes, herramientas) a ese formato y la respuesta de vuelta,
 * asi el agente funciona igual con cualquiera. Si un modelo agota su cupo gratis, prueba el siguiente.
 */
public class Nube extends Claude {

    public static final String GROQ = "https://api.groq.com/openai", NVIDIA = "https://integrate.api.nvidia.com";

    /** Modelos preferidos, del mejor al peor (se quedan los que existan en la cuenta). */
    static final String[] PREF_GROQ = {"openai/gpt-oss-120b", "qwen/qwen3-32b", "moonshotai/kimi-k2-instruct-0905", "moonshotai/kimi-k2-instruct",
            "llama-3.3-70b-versatile", "meta-llama/llama-4-maverick-17b-128e-instruct", "meta-llama/llama-4-scout-17b-16e-instruct",
            "openai/gpt-oss-20b", "llama-3.1-8b-instant"};
    static final String[] PREF_NVIDIA = {"nemotron-3-super", "nemotron-3-ultra", "llama-3.3-nemotron-super", "nemotron-super", "nemotron-3-nano",
            "nemotron-nano", "llama-3.1-nemotron-70b-instruct", "meta/llama-3.3-70b-instruct", "qwen/qwen3"};
    static final String[] NO_CHAT = {"embed", "rerank", "reward", "guard", "safety", "whisper", "tts", "speech", "asr", "vision", "-vl", "vlm", "parse",
            "ocr", "retriever", "clip", "image", "audio", "translate", "nemoretriever", "content-safety", "pii", "detector"};

    public final String nombre;
    private final String base, clave;
    private final List<String> modelos;
    private volatile int actual;
    public volatile String ultimoModelo = "";

    public Nube(String nombre, String base, String clave, List<String> modelos) {
        super(base, clave);
        this.nombre = nombre;
        this.base = base;
        this.clave = clave == null ? "" : clave.trim();
        this.modelos = new ArrayList<>(modelos);
    }

    @Override
    public String nombre() {
        return nombre;
    }

    public List<String> modelosElegidos() {
        return new ArrayList<>(modelos);
    }

    /** De los modelos que hay, los que sirven para charlar, en orden de preferencia (como mucho 5). */
    public static List<String> elige(List<String> hay, boolean groq) {
        List<String> r = new ArrayList<>();
        String[] pref = groq ? PREF_GROQ : PREF_NVIDIA;
        for (String p : pref)
            for (String h : hay) {
                String hl = h.toLowerCase(Locale.ROOT);
                boolean vale = groq ? hl.equals(p) : hl.contains(p);
                if (vale && !r.contains(h) && sirve(hl)) r.add(h);
            }
        if (r.isEmpty())
            for (String h : hay) if (sirve(h.toLowerCase(Locale.ROOT)) && r.size() < 3) r.add(h);
        while (r.size() > 5) r.remove(r.size() - 1);
        return r;
    }

    static boolean sirve(String id) {
        for (String x : NO_CHAT) if (id.contains(x)) return false;
        return true;
    }

    private HttpURLConnection conecta(String ruta, String metodo) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + ruta).openConnection();
        c.setRequestMethod(metodo);
        c.setConnectTimeout(15000);
        c.setReadTimeout(90000);
        c.setRequestProperty("Authorization", "Bearer " + clave);
        c.setRequestProperty("Accept", metodo.equals("GET") ? "application/json" : "text/event-stream");
        return c;
    }

    /** Los modelos de la cuenta (comprueba la clave en Groq). */
    @Override
    public List<String[]> modelos() throws IOException {
        HttpURLConnection c = conecta("/v1/models", "GET");
        int st = c.getResponseCode();
        String cuerpo = lee(st >= 400 ? c.getErrorStream() : c.getInputStream());
        if (st >= 400) throw error(st, cuerpo, null);
        List<String[]> r = new ArrayList<>();
        Object d = Json.objeto(cuerpo).get("data");
        if (d instanceof List)
            for (Object o : (List<?>) d)
                if (o instanceof Map) {
                    @SuppressWarnings("unchecked") String id = Json.texto((Map<String, Object>) o, "id", "");
                    if (!id.isEmpty()) r.add(new String[]{id, id});
                }
        return r;
    }

    /** Una pregunta minima para comprobar que la clave y el modelo funcionan. Devuelve el modelo que ha contestado. */
    public String prueba() throws IOException {
        Map<String, Object> p = Json.mapa("max_tokens", 16L, "system", "Responde solo: hola.",
                "messages", listaDe(Json.mapa("role", "user", "content", "Di hola.")));
        envia(p, null, new AtomicBoolean(false));
        return ultimoModelo;
    }

    // =====================================================================
    //  Preguntar
    // =====================================================================
    @Override
    public Respuesta envia(Map<String, Object> peticion, Flujo flujo, AtomicBoolean cancela) throws IOException {
        if (modelos.isEmpty()) throw new ErrorApi(404, "sin_modelos", "", nombre + " no tiene ningún modelo de chat disponible.");
        Map<String, Object> cuerpo = convierte(peticion);
        ErrorApi ultimo = null;
        boolean sinHerramientas = false;
        int n = modelos.size();
        for (int i = 0; i < n; i++) {
            int idx = (actual + i) % n;
            String m = modelos.get(idx);
            cuerpo.put("model", m);
            for (int intento = 0; intento < 3; intento++) {
                try {
                    Respuesta r = llama(cuerpo, flujo, cancela);
                    actual = idx;
                    ultimoModelo = m;
                    return r;
                } catch (ErrorApi e) {
                    ultimo = e;
                    if (e.codigo == 401 || e.codigo == 403) throw e;
                    String o = e.original.toLowerCase(Locale.ROOT);
                    if (e.codigo == 400 && !sinHerramientas && cuerpo.containsKey("tools") && (o.contains("tool") || o.contains("function"))) {
                        // este modelo no sabe usar herramientas: que al menos conteste
                        sinHerramientas = true;
                        cuerpo.remove("tools");
                        cuerpo.remove("tool_choice");
                        continue;
                    }
                    if (e.codigo == 429 && e.espera > 0 && e.espera <= 8 && intento == 0) {
                        dormir(e.espera * 1000L, cancela);
                        continue;
                    }
                    if ((e.codigo >= 500 || e.codigo == 498) && intento == 0) {
                        dormir(1200, cancela);
                        continue;
                    }
                    break;      // al siguiente modelo
                }
            }
        }
        throw ultimo;
    }

    private static void dormir(long ms, AtomicBoolean cancela) throws IOException {
        try {
            long fin = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < fin) {
                if (cancela != null && cancela.get()) throw new Cancelado();
                Thread.sleep(100);
            }
        } catch (InterruptedException e) {
            throw new Cancelado();
        }
    }

    // ---------------- Claude -> OpenAI ----------------
    @SuppressWarnings("unchecked")
    static Map<String, Object> convierte(Map<String, Object> p) {
        Map<String, Object> c = new LinkedHashMap<>();
        List<Object> msgs = new ArrayList<>();
        Object sys = p.get("system");
        if (sys instanceof String && !((String) sys).isEmpty()) msgs.add(Json.mapa("role", "system", "content", sys));
        Object ms = p.get("messages");
        if (ms instanceof List)
            for (Object o : (List<Object>) ms) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) o;
                String rol = Json.texto(m, "role", "user");
                Object con = m.get("content");
                if (con instanceof String) {
                    msgs.add(Json.mapa("role", rol, "content", con));
                    continue;
                }
                if (!(con instanceof List)) continue;
                StringBuilder texto = new StringBuilder();
                List<Object> llamadas = new ArrayList<>();
                List<Object> resultados = new ArrayList<>();
                for (Object b0 : (List<Object>) con) {
                    if (!(b0 instanceof Map)) continue;
                    Map<String, Object> b = (Map<String, Object>) b0;
                    String tipo = Json.texto(b, "type", "");
                    if (tipo.equals("text")) texto.append(Json.texto(b, "text", ""));
                    else if (tipo.equals("tool_use")) {
                        Object in = b.get("input");
                        llamadas.add(Json.mapa("id", Json.texto(b, "id", "llamada"), "type", "function",
                                "function", Json.mapa("name", Json.texto(b, "name", ""), "arguments", Json.escribe(in == null ? new LinkedHashMap<>() : in))));
                    } else if (tipo.equals("tool_result")) {
                        Object r = b.get("content");
                        String rs = r instanceof String ? (String) r : r == null ? "" : textoDe(r);
                        if (Boolean.TRUE.equals(b.get("is_error"))) rs = "ERROR: " + rs;
                        resultados.add(Json.mapa("role", "tool", "tool_call_id", Json.texto(b, "tool_use_id", "llamada"), "content", rs));
                    }
                    // thinking, server_tool_use, web_search_tool_result...: solo los entiende Claude
                }
                if (rol.equals("assistant")) {
                    if (texto.length() == 0 && llamadas.isEmpty()) continue;
                    Map<String, Object> a = Json.mapa("role", "assistant", "content", texto.toString());
                    if (!llamadas.isEmpty()) a.put("tool_calls", llamadas);
                    msgs.add(a);
                } else {
                    msgs.addAll(resultados);
                    if (texto.length() > 0) msgs.add(Json.mapa("role", "user", "content", texto.toString()));
                }
            }
        c.put("messages", msgs);
        Object ts = p.get("tools");
        if (ts instanceof List) {
            List<Object> tools = new ArrayList<>();
            for (Object o : (List<Object>) ts) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> t = (Map<String, Object>) o;
                if (t.containsKey("type") && !"custom".equals(t.get("type"))) continue;     // herramientas del servidor de Claude
                if (!t.containsKey("input_schema")) continue;
                tools.add(Json.mapa("type", "function", "function", Json.mapa("name", t.get("name"), "description", Json.texto(t, "description", ""),
                        "parameters", t.get("input_schema"))));
            }
            if (!tools.isEmpty()) {
                c.put("tools", tools);
                c.put("tool_choice", "auto");
            }
        }
        long max = Json.numero(p, "max_tokens", 1500);
        c.put("max_tokens", max);
        c.put("temperature", 0.5);
        c.put("stream", true);
        return c;
    }

    @SuppressWarnings("unchecked")
    private static String textoDe(Object r) {
        if (!(r instanceof List)) return String.valueOf(r);
        StringBuilder b = new StringBuilder();
        for (Object o : (List<Object>) r) if (o instanceof Map) b.append(Json.texto((Map<String, Object>) o, "text", ""));
        return b.toString();
    }

    private static List<Object> listaDe(Object... o) {
        List<Object> l = new ArrayList<>();
        for (Object x : o) l.add(x);
        return l;
    }

    // ---------------- la llamada (SSE) ----------------
    @SuppressWarnings("unchecked")
    private Respuesta llama(Map<String, Object> cuerpo, Flujo flujo, AtomicBoolean cancela) throws IOException {
        if (cancela != null && cancela.get()) throw new Cancelado();
        HttpURLConnection c = conecta("/v1/chat/completions", "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        byte[] datos = Json.escribe(cuerpo).getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode(datos.length);
        try (OutputStream o = c.getOutputStream()) {
            o.write(datos);
        }
        int st = c.getResponseCode();
        if (st >= 400) throw error(st, lee(c.getErrorStream()), c.getHeaderField("retry-after"));
        Respuesta r = new Respuesta();
        StringBuilder texto = new StringBuilder();
        FiltroPiensa filtro = new FiltroPiensa();
        TreeMap<Integer, String[]> llamadas = new TreeMap<>();   // indice -> {id, nombre, argumentos}
        String fin = "";
        try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = in.readLine()) != null; ) {
                if (cancela != null && cancela.get()) {
                    c.disconnect();
                    throw new Cancelado();
                }
                if (!l.startsWith("data:")) continue;
                String d = l.substring(5).trim();
                if (d.equals("[DONE]")) break;
                if (d.isEmpty()) continue;
                Map<String, Object> ev;
                try {
                    ev = Json.objeto(d);
                } catch (RuntimeException e) {
                    continue;
                }
                if (ev.get("error") instanceof Map) {
                    Map<String, Object> er = (Map<String, Object>) ev.get("error");
                    throw new ErrorApi(500, Json.texto(er, "type", "error"), Json.texto(er, "message", d), nombre + " ha fallado: " + Json.texto(er, "message", ""));
                }
                Object us = ev.get("usage");
                if (us instanceof Map) {
                    r.tokensEntrada = Json.numero((Map<String, Object>) us, "prompt_tokens", r.tokensEntrada);
                    r.tokensSalida = Json.numero((Map<String, Object>) us, "completion_tokens", r.tokensSalida);
                }
                Object chs = ev.get("choices");
                if (!(chs instanceof List) || ((List<Object>) chs).isEmpty()) continue;
                Map<String, Object> ch = (Map<String, Object>) ((List<Object>) chs).get(0);
                Object fr = ch.get("finish_reason");
                if (fr instanceof String) fin = (String) fr;
                Object de = ch.get("delta");
                if (!(de instanceof Map)) continue;
                Map<String, Object> delta = (Map<String, Object>) de;
                Object co = delta.get("content");
                if (co instanceof String && !((String) co).isEmpty()) {
                    String visible = filtro.pasa((String) co);
                    if (!visible.isEmpty()) {
                        if (texto.length() == 0) visible = visible.replaceFirst("^\\s+", "");
                        if (!visible.isEmpty()) {
                            texto.append(visible);
                            if (flujo != null) flujo.texto(visible);
                        }
                    }
                }
                Object tc = delta.get("tool_calls");
                if (tc instanceof List)
                    for (Object x : (List<Object>) tc) {
                        if (!(x instanceof Map)) continue;
                        Map<String, Object> t = (Map<String, Object>) x;
                        int i = (int) Json.numero(t, "index", llamadas.size());
                        String[] ll = llamadas.get(i);
                        if (ll == null) {
                            ll = new String[]{"", "", ""};
                            llamadas.put(i, ll);
                        }
                        String id = Json.texto(t, "id", "");
                        if (!id.isEmpty()) ll[0] = id;
                        Object f = t.get("function");
                        if (f instanceof Map) {
                            String nom = Json.texto((Map<String, Object>) f, "name", "");
                            if (!nom.isEmpty() && ll[1].isEmpty()) {
                                ll[1] = nom;
                                if (flujo != null) flujo.bloque("tool_use", nom);
                            }
                            Object a = ((Map<String, Object>) f).get("arguments");
                            if (a instanceof String) ll[2] += (String) a;
                            else if (a instanceof Map) ll[2] = Json.escribe(a);
                        }
                    }
            }
        }
        String t = texto.toString().replaceFirst("\\s+$", "");
        if (!t.isEmpty()) r.contenido.add(Json.mapa("type", "text", "text", t));
        int k = 0;
        for (String[] ll : llamadas.values()) {
            if (ll[1].isEmpty()) continue;
            Map<String, Object> entrada;
            try {
                entrada = ll[2].trim().isEmpty() ? new LinkedHashMap<>() : Json.objeto(ll[2]);
            } catch (RuntimeException e) {
                entrada = new LinkedHashMap<>();
            }
            r.contenido.add(Json.mapa("type", "tool_use", "id", ll[0].isEmpty() ? "llamada_" + (++k) + "_" + System.nanoTime() % 100000 : ll[0],
                    "name", ll[1], "input", entrada));
        }
        boolean hayLlamadas = false;
        for (Map<String, Object> b : r.contenido) if ("tool_use".equals(b.get("type"))) hayLlamadas = true;
        r.parada = hayLlamadas ? "tool_use" : "length".equals(fin) ? "max_tokens" : "end_turn";
        return r;
    }

    /** Quita lo que algunos modelos piensan en voz alta entre <think> y </think>. */
    static final class FiltroPiensa {
        private boolean dentro;
        private final StringBuilder resto = new StringBuilder();

        String pasa(String s) {
            resto.append(s);
            StringBuilder out = new StringBuilder();
            while (true) {
                String x = resto.toString();
                if (dentro) {
                    int f = x.indexOf("</think>");
                    if (f < 0) {
                        // se guarda solo lo justo por si </think> llega partido
                        if (x.length() > 8) resto.delete(0, x.length() - 8);
                        break;
                    }
                    resto.delete(0, f + 8);
                    dentro = false;
                } else {
                    int i = x.indexOf("<think>");
                    if (i < 0) {
                        int corte = x.lastIndexOf('<');
                        if (corte >= 0 && "<think>".startsWith(x.substring(corte))) {      // puede ser el principio de <think>
                            out.append(x, 0, corte);
                            resto.delete(0, corte);
                        } else {
                            out.append(x);
                            resto.setLength(0);
                        }
                        break;
                    }
                    out.append(x, 0, i);
                    resto.delete(0, i + 7);
                    dentro = true;
                }
            }
            return out.toString();
        }
    }

    // ---------------- errores en castellano ----------------
    private ErrorApi error(int st, String cuerpo, String reintento) {
        String msg = cuerpo == null ? "" : cuerpo;
        String tipo = "";
        try {
            Map<String, Object> m = Json.objeto(cuerpo);
            Object e = m.get("error");
            if (e instanceof Map) {
                @SuppressWarnings("unchecked") Map<String, Object> em = (Map<String, Object>) e;
                msg = Json.texto(em, "message", msg);
                tipo = Json.texto(em, "type", Json.texto(em, "code", ""));
            } else if (e instanceof String) msg = (String) e;
            else msg = Json.texto(m, "detail", Json.texto(m, "message", msg));
        } catch (RuntimeException ex) {
            // no era JSON
        }
        String es;
        if (st == 401 || st == 403) es = "La clave de " + nombre + " no vale o no tiene permiso. Revísala en ACCESOS.";
        else if (st == 429) es = nombre + " ha llegado a su límite gratis por ahora. Prueba dentro de un rato.";
        else if (st == 413) es = "La pregunta es demasiado larga para el plan gratis de " + nombre + ".";
        else if (st == 404) es = "Ese modelo ya no está en " + nombre + ".";
        else if (st >= 500 || st == 498) es = nombre + " no responde ahora mismo.";
        else es = nombre + " no ha aceptado la pregunta (" + st + "): " + msg;
        ErrorApi e = new ErrorApi(st, tipo, msg, es);
        if (reintento != null) {
            try {
                e.espera = (int) Math.ceil(Double.parseDouble(reintento.trim()));
            } catch (NumberFormatException x) {
                // sin espera
            }
        }
        return e;
    }

    private static String lee(InputStream in) throws IOException {
        if (in == null) return "";
        StringBuilder b = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) b.append(l).append('\n');
        }
        return b.toString();
    }

    // =====================================================================
    //  Relevo: si un cerebro falla o se agota, el siguiente
    // =====================================================================
    public static final class Relevo extends Claude {
        private final List<Claude> cerebros;
        private volatile Claude ultimo;

        public Relevo(List<Claude> cerebros) {
            super("", "");
            this.cerebros = new ArrayList<>(cerebros);
            this.ultimo = cerebros.isEmpty() ? null : cerebros.get(0);
        }

        @Override
        public String nombre() {
            Claude u = ultimo;
            return u == null ? "la IA" : u.nombre();
        }

        public List<Claude> cerebros() {
            return new ArrayList<>(cerebros);
        }

        @Override
        public Respuesta envia(Map<String, Object> peticion, Flujo flujo, AtomicBoolean cancela) throws IOException {
            IOException primero = null;
            for (Claude c : cerebros) {
                try {
                    Respuesta r = c.envia(peticion, flujo, cancela);
                    ultimo = c;
                    return r;
                } catch (Cancelado e) {
                    throw e;
                } catch (IOException e) {
                    if (primero == null) primero = e;
                }
            }
            if (primero == null) throw new ErrorApi(404, "sin_cerebro", "", "No tengo ninguna IA a la que preguntar.");
            throw primero;
        }
    }
}
