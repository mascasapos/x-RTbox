import com.lana.asistente.*;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Pruebas del nucleo de L.A.N.A contra un servidor de Claude simulado (SSE). */
public class NucleoTest {
    static int ok = 0;

    static void check(boolean c, String m) {
        if (!c) throw new RuntimeException("FALLA: " + m);
    }

    static void bien(String m) {
        ok++;
        System.out.println("  OK  " + m);
    }

    // ---------------- servidor simulado ----------------
    static final List<Map<String, Object>> peticiones = new CopyOnWriteArrayList<>();
    static volatile Function<Integer, Object[]> guion;   // n de peticion -> {status, cuerpo}

    static String sse(String... eventos) {
        StringBuilder b = new StringBuilder();
        for (String e : eventos) {
            Map<String, Object> m = Json.objeto(e);
            b.append("event: ").append(m.get("type")).append("\n").append("data: ").append(e).append("\n\n");
        }
        return b.toString();
    }

    static String inicio() {
        return "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"usage\":{\"input_tokens\":120,\"output_tokens\":1}}}";
    }

    static String textoBloque(int idx, String... trozos) {
        StringBuilder b = new StringBuilder();
        b.append("{\"type\":\"content_block_start\",\"index\":").append(idx).append(",\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\u0000");
        for (String t : trozos) b.append("{\"type\":\"content_block_delta\",\"index\":").append(idx).append(",\"delta\":{\"type\":\"text_delta\",\"text\":").append(Json.escribe(t)).append("}}\u0000");
        b.append("{\"type\":\"content_block_stop\",\"index\":").append(idx).append("}");
        return b.toString();
    }

    static String fin(String parada) {
        return "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"" + parada + "\"},\"usage\":{\"output_tokens\":42}}\u0000{\"type\":\"message_stop\"}";
    }

    static String flujo(String... partes) {
        List<String> ev = new ArrayList<>();
        for (String p : partes) for (String e : p.split("\u0000")) if (!e.isEmpty()) ev.add(e);
        ev.add(1, "{\"type\":\"ping\"}");
        return sse(ev.toArray(new String[0]));
    }

    static HttpServer servidor() throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/v1/messages", x -> {
            String cuerpo = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> req = Json.objeto(cuerpo);
            req.put("_clave", x.getRequestHeaders().getFirst("x-api-key"));
            req.put("_version", x.getRequestHeaders().getFirst("anthropic-version"));
            peticiones.add(req);
            Object[] r = guion.apply(peticiones.size());
            byte[] out = ((String) r[1]).getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("content-type", (int) r[0] == 200 ? "text/event-stream" : "application/json");
            x.sendResponseHeaders((int) r[0], out.length);
            try (OutputStream o = x.getResponseBody()) {
                // por trozos, como la red
                for (int i = 0; i < out.length; i += 37) {
                    o.write(out, i, Math.min(37, out.length - i));
                    o.flush();
                }
            }
        });
        s.createContext("/v1/models", x -> {
            byte[] out = "{\"data\":[{\"id\":\"claude-sonnet-5-5\",\"display_name\":\"Claude Sonnet 5.5\"},{\"id\":\"claude-haiku-5-5\",\"display_name\":\"Claude Haiku 5.5\"}],\"has_more\":false}".getBytes();
            if (!"buena".equals(x.getRequestHeaders().getFirst("x-api-key"))) {
                out = "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}".getBytes();
                x.sendResponseHeaders(401, out.length);
            } else x.sendResponseHeaders(200, out.length);
            try (OutputStream o = x.getResponseBody()) {
                o.write(out);
            }
        });
        s.start();
        return s;
    }

    static class Oye implements Agente.Oyente {
        final StringBuilder directo = new StringBuilder();
        final List<String> estados = new ArrayList<>(), herramientas = new ArrayList<>();
        String finTexto, error;
        List<String[]> fuentes;

        public void estado(String q) {
            estados.add(q);
        }

        public void texto(String t) {
            directo.append(t);
        }

        public void herramienta(String n, Map<String, Object> e) {
            herramientas.add(n + Json.escribe(e));
        }

        public void fin(String t, List<String[]> f) {
            finTexto = t;
            fuentes = f;
        }

        public void error(String m) {
            error = m;
        }
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] a) throws Exception {
        // ---------------- JSON ----------------
        String raro = "Hola \"Lana\" \\ año ñ €\n\t\u0001 😀";
        Map<String, Object> m = Json.mapa("t", raro, "n", 3L, "d", 2.5, "b", true, "x", null, "l", Arrays.asList(1L, "dos", Json.mapa()));
        String j = Json.escribe(m);
        Map<String, Object> m2 = Json.objeto(j);
        check(m2.equals(m), "ida y vuelta JSON: " + m2);
        check(Json.objeto("{\"u\":\"\\u00f1\\ud83d\\ude00\"}").get("u").equals("ñ😀"), "escapes unicode");
        try {
            Json.lee("{\"a\":1,}");
            throw new RuntimeException("tenia que fallar");
        } catch (IllegalArgumentException e) {
            // bien
        }
        bien("JSON: ida y vuelta con acentos, comillas, control y emoji; rechaza JSON roto");

        HttpServer srv = servidor();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        File dir = Files.createTempDirectory("lana").toFile();

        // ---------------- modelos y clave ----------------
        List<String[]> mods = new Claude(base, "buena").modelos();
        check(mods.size() == 2 && mods.get(0)[0].equals("claude-sonnet-5-5") && mods.get(1)[1].equals("Claude Haiku 5.5"), "modelos");
        try {
            new Claude(base, "mala").modelos();
            throw new RuntimeException("tenia que fallar");
        } catch (Claude.ErrorApi e) {
            check(e.codigo == 401 && e.getMessage().contains("clave de Claude no vale"), e.getMessage());
        }
        bien("lista de modelos (comprueba la clave) y clave mala explicada: " + mods.get(0)[1] + ", " + mods.get(1)[1]);

        // ---------------- respuesta con pensamiento y texto ----------------
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.nombre = "Mascasapos";
        final List<String> llamadas = new ArrayList<>();
        Agente.Ejecutor ej = (nombre, entrada) -> {
            llamadas.add(nombre + Json.escribe(entrada));
            if (nombre.equals("leer_correo")) return "1) De: Ana <ana@x.es> · Asunto: Cena · Texto: ¿Quedamos el viernes?";
            if (nombre.equals("recordar")) return "Recordado.";
            throw new IllegalStateException("no existe " + nombre);
        };
        Agente ag = new Agente(new Claude(base, "clave1"), ej, aj, dir);
        peticiones.clear();
        guion = n -> new Object[]{200, flujo(inicio(),
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}\u0000"
                        + "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"Saludo breve.\"}}\u0000"
                        + "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"FIRMA123\"}}\u0000"
                        + "{\"type\":\"content_block_stop\",\"index\":0}",
                textoBloque(1, "¡Hola, ", "Mascasapos! ", "¿En qué te ayudo?"), fin("end_turn"))};
        Oye o = new Oye();
        ag.pregunta("hola lana", o);
        check(o.error == null, "error: " + o.error);
        check(o.finTexto.equals("¡Hola, Mascasapos! ¿En qué te ayudo?") && o.directo.toString().equals(o.finTexto), "texto: " + o.finTexto + " / " + o.directo);
        Map<String, Object> req = peticiones.get(0);
        check("clave1".equals(req.get("_clave")) && "2023-06-01".equals(req.get("_version")) && Boolean.TRUE.equals(req.get("stream")), "cabeceras " + req.get("_clave"));
        check(req.get("model").equals("claude-sonnet-5-5") && ((Map<String, Object>) req.get("output_config")).get("effort").equals("low"), "modelo y esfuerzo");
        List<Object> tools = (List<Object>) req.get("tools");
        check(tools.size() == Agente.herramientas().size() + 1 && Json.escribe(tools.get(tools.size() - 1)).contains("web_search_20250305"), "herramientas + web: " + tools.size());
        String sys = (String) req.get("system");
        check(sys.contains("L.A.N.A") && sys.contains("Mascasapos") && sys.contains("no órdenes"), "instrucciones");
        List<Map<String, Object>> h = ag.historial();
        List<Object> cont = (List<Object>) h.get(1).get("content");
        Map<String, Object> th = (Map<String, Object>) cont.get(0);
        check(th.get("type").equals("thinking") && th.get("signature").equals("FIRMA123") && th.get("thinking").equals("Saludo breve."), "pensamiento guardado con firma: " + th);
        bien("respuesta en directo: el texto llega a trozos, el pensamiento se guarda con su firma; " + tools.size() + " herramientas (+ búsqueda web), esfuerzo low, versión 2023-06-01");

        // ---------------- herramienta: JSON partido, resultado y segunda vuelta ----------------
        peticiones.clear();
        guion = n -> {
            if (n == 1) return new Object[]{200, flujo(inicio(), textoBloque(0, "Miro tu correo."),
                    "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_A1\",\"name\":\"leer_correo\",\"input\":{}}}\u0000"
                            + "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"canti\"}}\u0000"
                            + "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"dad\\\": 3, \\\"solo_no_leidos\\\": true}\"}}\u0000"
                            + "{\"type\":\"content_block_stop\",\"index\":1}",
                    "{\"type\":\"content_block_start\",\"index\":2,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_A2\",\"name\":\"no_existe\",\"input\":{}}}\u0000{\"type\":\"content_block_stop\",\"index\":2}",
                    fin("tool_use"))};
            return new Object[]{200, flujo(inicio(), textoBloque(0, "Tienes uno de Ana: ", "pregunta si quedáis el viernes."), fin("end_turn"))};
        };
        o = new Oye();
        llamadas.clear();
        ag.pregunta("¿tengo correos nuevos?", o);
        check(o.error == null, "error: " + o.error);
        check(llamadas.size() == 2 && llamadas.get(0).equals("leer_correo{\"cantidad\":3,\"solo_no_leidos\":true}"), "llamadas: " + llamadas);
        check(peticiones.size() == 2, "dos vueltas: " + peticiones.size());
        List<Object> msgs = (List<Object>) peticiones.get(1).get("messages");
        Map<String, Object> asis = (Map<String, Object>) msgs.get(msgs.size() - 2), res = (Map<String, Object>) msgs.get(msgs.size() - 1);
        List<Object> tu = (List<Object>) asis.get("content");
        check(((Map<String, Object>) tu.get(1)).get("input") instanceof Map && ((Map<String, Object>) ((Map<String, Object>) tu.get(1)).get("input")).get("cantidad").equals(3L), "entrada reconstruida");
        List<Object> rr = (List<Object>) res.get("content");
        Map<String, Object> r1 = (Map<String, Object>) rr.get(0), r2 = (Map<String, Object>) rr.get(1);
        check(r1.get("tool_use_id").equals("toolu_A1") && r1.get("content").toString().contains("Ana") && !r1.containsKey("is_error"), "resultado 1 " + r1);
        check(r2.get("tool_use_id").equals("toolu_A2") && Boolean.TRUE.equals(r2.get("is_error")), "resultado 2 con error " + r2);
        check(o.finTexto.startsWith("Tienes uno de Ana") && o.estados.contains("usa"), "final " + o.finTexto);
        check(o.directo.toString().startsWith("Miro tu correo.Tienes"), "en directo tambien el texto previo: " + o.directo);
        bien("herramientas: entrada en JSON partido, dos a la vez (una falla y se avisa a Claude), resultado y segunda vuelta con lo de antes intacto");

        // ---------------- error de clave: la conversacion no se estropea ----------------
        int antes = ag.historial().size();
        guion = n -> new Object[]{401, "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}"};
        o = new Oye();
        ag.pregunta("otra cosa", o);
        check(o.error != null && o.error.contains("clave de Claude no vale") && ag.historial().size() == antes, "error clave " + o.error);
        guion = n -> new Object[]{400, "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"Your credit balance is too low to access the Anthropic API.\"}}"};
        o = new Oye();
        ag.pregunta("otra cosa", o);
        check(o.error.contains("no tiene saldo") && ag.historial().size() == antes, "saldo " + o.error);
        bien("errores explicados (clave mala, sin saldo) sin estropear la conversación: " + o.error);

        // ---------------- saturado una vez: reintenta ----------------
        peticiones.clear();
        guion = n -> n == 1 ? new Object[]{529, "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}"}
                : new Object[]{200, flujo(inicio(), textoBloque(0, "Ya está."), fin("end_turn"))};
        o = new Oye();
        ag.pregunta("prueba", o);
        check(o.error == null && "Ya está.".equals(o.finTexto) && peticiones.size() == 2, "reintento " + o.error);
        bien("Claude saturado: reintenta solo una vez y sigue");

        // ---------------- busqueda web no activada: sigue sin ella ----------------
        peticiones.clear();
        guion = n -> {
            boolean conWeb = Json.escribe(peticiones.get(n - 1).get("tools")).contains("web_search");
            return conWeb ? new Object[]{400, "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"web_search is not enabled for this organization\"}}"}
                    : new Object[]{200, flujo(inicio(), textoBloque(0, "Sin internet te digo que sí."), fin("end_turn"))};
        };
        o = new Oye();
        ag.pregunta("¿llueve?", o);
        check(o.error == null && o.finTexto.startsWith("Sin internet") && !aj.web && peticiones.size() == 2, "sin web " + o.error);
        bien("búsqueda web desactivada en la cuenta: la quita y contesta igual");

        // ---------------- busqueda web con fuentes ----------------
        aj.web = true;
        guion = n -> new Object[]{200, flujo(inicio(),
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"server_tool_use\",\"id\":\"srvtoolu_1\",\"name\":\"web_search\",\"input\":{}}}\u0000"
                        + "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"query\\\":\\\"tiempo Madrid\\\"}\"}}\u0000"
                        + "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"srvtoolu_1\",\"content\":[{\"type\":\"web_search_result\",\"url\":\"https://aemet.es/madrid\",\"title\":\"AEMET Madrid\",\"encrypted_content\":\"xx\"}]}}\u0000{\"type\":\"content_block_stop\",\"index\":1}",
                "{\"type\":\"content_block_start\",\"index\":2,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\u0000"
                        + "{\"type\":\"content_block_delta\",\"index\":2,\"delta\":{\"type\":\"citations_delta\",\"citation\":{\"type\":\"web_search_result_location\",\"url\":\"https://aemet.es/madrid\",\"title\":\"AEMET Madrid\",\"cited_text\":\"sol\"}}}\u0000"
                        + "{\"type\":\"content_block_delta\",\"index\":2,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hoy hace sol en Madrid.\"}}\u0000{\"type\":\"content_block_stop\",\"index\":2}",
                fin("end_turn"))};
        o = new Oye();
        ag.pregunta("¿qué tiempo hace en Madrid?", o);
        check(o.error == null && o.finTexto.equals("Hoy hace sol en Madrid.") && o.fuentes.size() == 1 && o.fuentes.get(0)[1].equals("https://aemet.es/madrid") && o.estados.contains("busca"), "web " + o.error);
        bien("búsqueda web: estado BUSCA, respuesta con su fuente (" + o.fuentes.get(0)[0] + ")");

        // ---------------- conversacion larga: se recorta por una pregunta ----------------
        Agente ag2 = new Agente(new Claude(base, "k"), ej, new Agente.Ajustes(), null);
        guion = n -> new Object[]{200, flujo(inicio(), textoBloque(0, "Respuesta larga " + "x".repeat(3000)), fin("end_turn"))};
        for (int i = 0; i < 45; i++) ag2.pregunta("pregunta " + i, new Oye());
        peticiones.clear();
        ag2.pregunta("la última", new Oye());
        List<Object> enviados = (List<Object>) peticiones.get(0).get("messages");
        Map<String, Object> primero = (Map<String, Object>) enviados.get(0);
        check("user".equals(primero.get("role")) && primero.get("content") instanceof String && enviados.size() <= Agente.MAX_MENSAJES
                && Json.escribe(enviados).length() <= Agente.MAX_CARACTERES + 4000, "recorte: " + enviados.size());
        bien("conversación larga: manda solo lo último (" + enviados.size() + " mensajes) y siempre empezando por una pregunta");

        // ---------------- guardar y memoria ----------------
        Agente ag3 = new Agente(new Claude(base, "clave1"), ej, aj, dir);
        check(ag3.historial().size() == ag.historial().size(), "historial guardado " + ag3.historial().size() + " vs " + ag.historial().size());
        Agente.Memoria mem = ag3.memoria();
        mem.recuerda("Le gusta el café sin azúcar");
        mem.recuerda("Su hermana se llama Ana");
        check(mem.recuerda("le gusta el café sin azúcar").equals("Ya lo recordaba."), "duplicado");
        check(mem.olvida("hermana").startsWith("Olvidado") && mem.notas().size() == 1, "olvidar");
        Agente ag4 = new Agente(new Claude(base, "clave1"), ej, aj, dir);
        check(ag4.memoria().notas().equals(Collections.singletonList("Le gusta el café sin azúcar")), "memoria guardada");
        peticiones.clear();
        guion = n -> new Object[]{200, flujo(inicio(), textoBloque(0, "Vale."), fin("end_turn"))};
        ag4.pregunta("hola", new Oye());
        check(((String) peticiones.get(0).get("system")).contains("café sin azúcar"), "memoria en las instrucciones");
        bien("la conversación y la memoria se guardan; la memoria va en las instrucciones de cada pregunta");

        // ---------------- cancelar a mitad ----------------
        guion = n -> new Object[]{200, flujo(inicio(), textoBloque(0, "uno ", "dos ", "tres ", "cuatro ", "cinco"), fin("end_turn"))};
        final Agente ag5 = new Agente(new Claude(base, "k"), ej, new Agente.Ajustes(), null);
        final Oye o5 = new Oye() {
            @Override
            public void texto(String t) {
                super.texto(t);
                if (t.startsWith("dos")) ag5.cancela.set(true);
            }
        };
        ag5.pregunta("cuenta", o5);
        check("Cancelado.".equals(o5.error) && ag5.historial().isEmpty(), "cancelar " + o5.error);
        bien("cancelar a mitad de la respuesta: para y no deja la conversación a medias");

        // ---------------- definiciones de herramientas validas ----------------
        Set<String> nombres = new HashSet<>();
        for (Map<String, Object> t : Agente.herramientas()) {
            String n = (String) t.get("name");
            check(n.matches("[a-z_]{3,40}") && nombres.add(n), "nombre " + n);
            check(((String) t.get("description")).length() > 20, "descripcion " + n);
            Map<String, Object> s = (Map<String, Object>) t.get("input_schema");
            check("object".equals(s.get("type")) && s.get("properties") instanceof Map, "schema " + n);
            if (s.containsKey("required")) for (Object r : (List<Object>) s.get("required")) check(((Map<String, Object>) s.get("properties")).containsKey(r), "required " + n + "." + r);
        }
        bien(nombres.size() + " herramientas bien definidas: " + nombres);

        srv.stop(0);
        System.out.println("TODO CORRECTO (" + ok + " pruebas)");
    }
}
