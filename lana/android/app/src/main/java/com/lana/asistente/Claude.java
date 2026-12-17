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
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cliente de la API de Claude (Messages) con respuesta en directo (SSE). Sin dependencias de Android.
 * Cada bloque de la respuesta (texto, pensamiento, uso de herramienta, busqueda web...) se guarda tal
 * cual llega, para devolverlo igual en el siguiente turno.
 */
public class Claude {

    public static final String API = "https://api.anthropic.com";
    public static final String VERSION = "2023-06-01";

    public interface Flujo {
        /** Trozo de texto de la respuesta, en cuanto llega. */
        void texto(String trozo);

        /** Empieza un bloque que no es texto (tool_use, server_tool_use, thinking...). */
        void bloque(String tipo, String nombre);
    }

    public static final class Respuesta {
        public final List<Map<String, Object>> contenido = new ArrayList<>();
        public String parada = "";
        public long tokensEntrada, tokensSalida;
    }

    /** Error de la API, con el mensaje ya en castellano. */
    public static final class ErrorApi extends IOException {
        public final int codigo;
        public final String tipo;
        public final String original;
        /** Segundos que pide esperar el servidor antes de reintentar (0 si no lo dice). */
        public int espera;

        ErrorApi(int codigo, String tipo, String original, String mensaje) {
            super(mensaje);
            this.codigo = codigo;
            this.tipo = tipo == null ? "" : tipo;
            this.original = original == null ? "" : original;
        }

        public boolean reintentable() {
            return codigo == 529 || codigo == 500 || codigo == 502 || codigo == 503 || "overloaded_error".equals(tipo) || "api_error".equals(tipo);
        }
    }

    public static final class Cancelado extends IOException {
        Cancelado() {
            super("Cancelado");
        }
    }

    private final String base;
    private final String clave;

    public Claude(String clave) {
        this(API, clave);
    }

    public Claude(String base, String clave) {
        this.base = base;
        this.clave = clave == null ? "" : clave.trim();
    }

    /** Como se llama este cerebro (para los mensajes). */
    public String nombre() {
        return "Claude";
    }

    private HttpURLConnection abre(String ruta, String metodo) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + ruta).openConnection();
        c.setRequestMethod(metodo);
        c.setConnectTimeout(15000);
        c.setReadTimeout(120000);
        c.setRequestProperty("x-api-key", clave);
        c.setRequestProperty("anthropic-version", VERSION);
        c.setRequestProperty("content-type", "application/json");
        c.setRequestProperty("accept", metodo.equals("POST") ? "text/event-stream" : "application/json");
        return c;
    }

    /** Modelos disponibles para la clave: lista de {id, nombre}. Sirve tambien para comprobar la clave. */
    @SuppressWarnings("unchecked")
    public List<String[]> modelos() throws IOException {
        HttpURLConnection c = abre("/v1/models?limit=100", "GET");
        try {
            int st = c.getResponseCode();
            String cuerpo = leeTodo(st >= 400 ? c.getErrorStream() : c.getInputStream());
            if (st != 200) throw error(st, cuerpo);
            Map<String, Object> m = Json.objeto(cuerpo);
            List<String[]> r = new ArrayList<>();
            Object d = m.get("data");
            if (d instanceof List) {
                for (Object o : (List<Object>) d) {
                    if (!(o instanceof Map)) continue;
                    Map<String, Object> e = (Map<String, Object>) o;
                    r.add(new String[]{Json.texto(e, "id", ""), Json.texto(e, "display_name", Json.texto(e, "id", ""))});
                }
            }
            return r;
        } catch (IllegalArgumentException e) {
            throw new IOException("Respuesta rara de la API: " + e.getMessage());
        } finally {
            c.disconnect();
        }
    }

    /** Manda la peticion y va contando la respuesta por el flujo. Bloquea hasta el final. */
    @SuppressWarnings("unchecked")
    public Respuesta envia(Map<String, Object> peticion, Flujo flujo, AtomicBoolean cancela) throws IOException {
        Map<String, Object> p = new LinkedHashMap<>(peticion);
        p.put("stream", Boolean.TRUE);
        byte[] cuerpo = Json.escribe(p).getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = abre("/v1/messages", "POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(cuerpo.length);
        try {
            try (OutputStream o = c.getOutputStream()) {
                o.write(cuerpo);
            }
            int st = c.getResponseCode();
            if (st != 200) throw error(st, leeTodo(c.getErrorStream()));
            Respuesta r = new Respuesta();
            TreeMap<Integer, Map<String, Object>> bloques = new TreeMap<>();
            Map<Integer, StringBuilder> jsonParcial = new LinkedHashMap<>();
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder datos = new StringBuilder();
            String linea;
            boolean fin = false;
            while (!fin && (linea = in.readLine()) != null) {
                if (cancela != null && cancela.get()) throw new Cancelado();
                if (linea.startsWith("data:")) {
                    if (datos.length() > 0) datos.append('\n');
                    datos.append(linea.substring(linea.startsWith("data: ") ? 6 : 5));
                    continue;
                }
                if (!linea.isEmpty() || datos.length() == 0) continue;
                Map<String, Object> ev;
                try {
                    ev = Json.objeto(datos.toString());
                } catch (IllegalArgumentException e) {
                    datos.setLength(0);
                    continue;
                }
                datos.setLength(0);
                fin = evento(ev, r, bloques, jsonParcial, flujo);
            }
            if (cancela != null && cancela.get()) throw new Cancelado();
            r.contenido.addAll(bloques.values());
            return r;
        } catch (IllegalArgumentException e) {
            throw new IOException("Respuesta rara de la API: " + e.getMessage());
        } finally {
            c.disconnect();
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean evento(Map<String, Object> ev, Respuesta r, TreeMap<Integer, Map<String, Object>> bloques,
                                  Map<Integer, StringBuilder> jsonParcial, Flujo flujo) throws IOException {
        String tipo = Json.texto(ev, "type", "");
        switch (tipo) {
            case "message_start": {
                Object m = ev.get("message");
                if (m instanceof Map) uso(r, (Map<String, Object>) ((Map<String, Object>) m).get("usage"));
                return false;
            }
            case "content_block_start": {
                int idx = (int) Json.numero(ev, "index", bloques.size());
                Object cb = ev.get("content_block");
                if (!(cb instanceof Map)) return false;
                Map<String, Object> b = new LinkedHashMap<>((Map<String, Object>) cb);
                bloques.put(idx, b);
                String t = Json.texto(b, "type", "");
                if (t.equals("tool_use") || t.equals("server_tool_use")) {
                    jsonParcial.put(idx, new StringBuilder());
                }
                if (!t.equals("text") && flujo != null) flujo.bloque(t, Json.texto(b, "name", ""));
                if (t.equals("text")) {
                    String ya = Json.texto(b, "text", "");
                    if (!ya.isEmpty() && flujo != null) flujo.texto(ya);
                }
                return false;
            }
            case "content_block_delta": {
                int idx = (int) Json.numero(ev, "index", 0);
                Map<String, Object> b = bloques.get(idx);
                Object dd = ev.get("delta");
                if (b == null || !(dd instanceof Map)) return false;
                Map<String, Object> d = (Map<String, Object>) dd;
                switch (Json.texto(d, "type", "")) {
                    case "text_delta": {
                        String t = Json.texto(d, "text", "");
                        b.put("text", Json.texto(b, "text", "") + t);
                        if (flujo != null && !t.isEmpty()) flujo.texto(t);
                        break;
                    }
                    case "thinking_delta":
                        b.put("thinking", Json.texto(b, "thinking", "") + Json.texto(d, "thinking", ""));
                        break;
                    case "signature_delta":
                        b.put("signature", Json.texto(d, "signature", ""));
                        break;
                    case "input_json_delta": {
                        StringBuilder sb = jsonParcial.get(idx);
                        if (sb != null) sb.append(Json.texto(d, "partial_json", ""));
                        break;
                    }
                    case "citations_delta": {
                        Object cit = d.get("citation");
                        if (cit != null) {
                            Object l = b.get("citations");
                            List<Object> lista = l instanceof List ? (List<Object>) l : new ArrayList<>();
                            lista.add(cit);
                            b.put("citations", lista);
                        }
                        break;
                    }
                    default:
                        break;
                }
                return false;
            }
            case "content_block_stop": {
                int idx = (int) Json.numero(ev, "index", 0);
                StringBuilder sb = jsonParcial.remove(idx);
                Map<String, Object> b = bloques.get(idx);
                if (sb != null && b != null) {
                    String j = sb.toString().trim();
                    Object entrada;
                    try {
                        entrada = j.isEmpty() ? new LinkedHashMap<String, Object>() : Json.lee(j);
                    } catch (IllegalArgumentException e) {
                        entrada = new LinkedHashMap<String, Object>();   // cortado (max_tokens): entrada vacia
                    }
                    b.put("input", entrada);
                }
                return false;
            }
            case "message_delta": {
                Object d = ev.get("delta");
                if (d instanceof Map) {
                    String sr = Json.texto((Map<String, Object>) d, "stop_reason", null);
                    if (sr != null) r.parada = sr;
                }
                uso(r, (Map<String, Object>) ev.get("usage"));
                return false;
            }
            case "message_stop":
                return true;
            case "error": {
                Map<String, Object> e = ev.get("error") instanceof Map ? (Map<String, Object>) ev.get("error") : null;
                String t = Json.texto(e, "type", "api_error");
                String m = Json.texto(e, "message", "");
                throw new ErrorApi(t.equals("overloaded_error") ? 529 : 500, t, m, explica(t.equals("overloaded_error") ? 529 : 500, t, m));
            }
            default:
                return false;   // ping y otros
        }
    }

    private static void uso(Respuesta r, Map<String, Object> u) {
        if (u == null) return;
        long in = Json.numero(u, "input_tokens", -1), out = Json.numero(u, "output_tokens", -1);
        if (in >= 0) r.tokensEntrada = in;
        if (out >= 0) r.tokensSalida = out;
    }

    @SuppressWarnings("unchecked")
    static ErrorApi error(int st, String cuerpo) {
        String tipo = "", msg = cuerpo == null ? "" : cuerpo;
        try {
            Map<String, Object> m = Json.objeto(cuerpo);
            Object e = m.get("error");
            if (e instanceof Map) {
                tipo = Json.texto((Map<String, Object>) e, "type", "");
                msg = Json.texto((Map<String, Object>) e, "message", msg);
            }
        } catch (RuntimeException ignorado) {
            // no era JSON
        }
        return new ErrorApi(st, tipo, msg, explica(st, tipo, msg));
    }

    static String explica(int st, String tipo, String msg) {
        String m = msg == null ? "" : msg;
        String l = m.toLowerCase();
        if (st == 401 || "authentication_error".equals(tipo)) return "La clave de Claude no vale. Revísala en AJUSTES.";
        if (l.contains("credit balance") || l.contains("billing")) return "Tu cuenta de la API de Claude no tiene saldo. Añade crédito en la Claude Console.";
        if (st == 403 || "permission_error".equals(tipo)) return "Esa clave no tiene permiso para esto: " + m;
        if (st == 404 || "not_found_error".equals(tipo)) return "No encuentro ese modelo de Claude (" + m + "). Elige otro en AJUSTES.";
        if (st == 429 || "rate_limit_error".equals(tipo)) return "Demasiadas peticiones seguidas a Claude. Espera un momento.";
        if (st == 529 || "overloaded_error".equals(tipo)) return "Claude está saturado ahora mismo. Vuelve a intentarlo en un rato.";
        if (st >= 500) return "Fallo en los servidores de Claude (" + st + "). Vuelve a intentarlo.";
        return "Claude no ha aceptado la petición: " + m;
    }

    static String leeTodo(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            byte[] b = new byte[8192];
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            int n;
            while ((n = i.read(b)) > 0) o.write(b, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
