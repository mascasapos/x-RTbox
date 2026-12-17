import com.lana.asistente.Agente;
import com.lana.asistente.Archivo;
import com.lana.asistente.Claude;
import com.lana.asistente.Json;
import com.lana.asistente.Local;
import com.lana.asistente.Nube;
import com.lana.asistente.Vista;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** El cerebro sin IA (Local), el archivo del movil y los cerebros gratis en la nube (Groq / NVIDIA simulados). */
public class CerebroTest {
    static int bien = 0, mal = 0;

    static void ok(boolean c, String m) {
        if (c) bien++;
        else mal++;
        System.out.println((c ? "  ok   " : "  FALLO ") + m);
    }

    // jueves 17 de diciembre de 2026, 11:20
    static final long AHORA;

    static {
        Calendar c = Calendar.getInstance(new Locale("es", "ES"));
        c.set(2026, Calendar.DECEMBER, 17, 11, 20, 0);
        c.set(Calendar.MILLISECOND, 0);
        AHORA = c.getTimeInMillis();
    }

    static boolean conIA = false;
    static final Local.Contexto CX = new Local.Contexto() {
        public long ahora() {
            return AHORA;
        }

        public String nombre() {
            return "Mario";
        }

        public boolean mensajeDe(String chat) {
            return chat.equalsIgnoreCase("Pablo");
        }

        public List<String> notas() {
            return Arrays.asList("Le gusta el café solo", "Su hermana se llama Lucía");
        }

        public boolean ultimaFueIA() {
            return conIA;
        }
    };

    static Local.Plan plan(Local l, String f) {
        return l.entiende(f, CX);
    }

    static void herr(Local l, String frase, String herramienta, Object... kv) {
        Local.Plan p = plan(l, frase);
        boolean c = p != null && Local.Plan.HERRAMIENTA.equals(p.tipo) && herramienta.equals(p.herramienta);
        for (int i = 0; c && i + 1 < kv.length; i += 2) {
            Object v = p.entrada.get((String) kv[i]);
            c = v != null && String.valueOf(v).equals(String.valueOf(kv[i + 1]));
        }
        ok(c, "«" + frase + "» -> " + herramienta + " " + Arrays.toString(kv) + (c ? "" : "   (salio: " + p + ")"));
    }

    static void dice(Local l, String frase, String contiene) {
        Local.Plan p = plan(l, frase);
        boolean c = p != null && Local.Plan.DICE.equals(p.tipo) && p.texto.contains(contiene);
        ok(c, "«" + frase + "» -> dice «" + contiene + "»" + (c ? "" : "   (salio: " + p + ")"));
    }

    static void complicado(Local l, String frase) {
        Local.Plan p = plan(l, frase);
        ok(p == null, "«" + frase + "» -> complicado (IA)" + (p == null ? "" : "   (salio: " + p + ")"));
    }

    // ---------------- servidor al estilo OpenAI simulado ----------------
    static final List<Map<String, Object>> peticiones = new CopyOnWriteArrayList<>();
    static volatile Function<Map<String, Object>, Object[]> guion;     // peticion -> {status, cuerpo, retry-after}

    static String trozo(String json) {
        return "data: " + json + "\n\n";
    }

    static String textoSSE(String... trozos) {
        StringBuilder b = new StringBuilder();
        for (String t : trozos) b.append(trozo("{\"choices\":[{\"index\":0,\"delta\":{\"content\":" + Json.escribe(t) + "}}]}"));
        b.append(trozo("{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":9}}"));
        return b + "data: [DONE]\n\n";
    }

    static String llamadaSSE(String id, String nombre, String... argumentos) {
        StringBuilder b = new StringBuilder();
        b.append(trozo("{\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"" + id + "\",\"type\":\"function\",\"function\":{\"name\":\"" + nombre + "\",\"arguments\":\"\"}}]}}]}"));
        for (String a : argumentos)
            b.append(trozo("{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":" + Json.escribe(a) + "}}]}}]}"));
        b.append(trozo("{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}]}"));
        return b + "data: [DONE]\n\n";
    }

    static HttpServer servidor() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/v1/chat/completions", x -> {
            String cuerpo = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> p = Json.objeto(cuerpo);
            p.put("_clave", x.getRequestHeaders().getFirst("Authorization"));
            peticiones.add(p);
            Object[] r = guion.apply(p);
            byte[] b = ((String) r[1]).getBytes(StandardCharsets.UTF_8);
            if (r.length > 2 && r[2] != null) x.getResponseHeaders().add("retry-after", (String) r[2]);
            x.getResponseHeaders().add("Content-Type", (int) r[0] == 200 ? "text/event-stream" : "application/json");
            x.sendResponseHeaders((int) r[0], b.length);
            try (OutputStream o = x.getResponseBody()) {
                o.write(b);
            }
        });
        s.createContext("/v1/models", x -> {
            boolean buena = "Bearer buena".equals(x.getRequestHeaders().getFirst("Authorization"));
            String b = buena ? "{\"object\":\"list\",\"data\":[{\"id\":\"whisper-large-v3\"},{\"id\":\"llama-3.1-8b-instant\"},{\"id\":\"openai/gpt-oss-120b\"},{\"id\":\"qwen/qwen3-32b\"},{\"id\":\"meta-llama/llama-guard-4-12b\"}]}"
                    : "{\"error\":{\"message\":\"Invalid API Key\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}";
            byte[] d = b.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(buena ? 200 : 401, d.length);
            try (OutputStream o = x.getResponseBody()) {
                o.write(d);
            }
        });
        s.start();
        return s;
    }

    static class Oye implements Agente.Oyente {
        final StringBuilder texto = new StringBuilder();
        String fin, error;
        final List<String> herramientas = new ArrayList<>();

        public void estado(String q) {
        }

        public void texto(String t) {
            texto.append(t);
        }

        public void herramienta(String n, Map<String, Object> e) {
            herramientas.add(n + " " + Json.escribe(e));
        }

        public void fin(String t, List<String[]> f) {
            fin = t;
        }

        public void error(String m) {
            error = m;
        }
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] a) throws Exception {
        Local l = new Local();
        System.out.println("== cerebro sin IA");
        herr(l, "Lana, pon una alarma a las 7 y media", "poner_alarma", "hora", 7, "minuto", 30);
        herr(l, "ponme una alarma para las siete y cuarto de la tarde", "poner_alarma", "hora", 19, "minuto", 15);
        herr(l, "despiértame a las 6:45", "poner_alarma", "hora", 6, "minuto", 45);
        herr(l, "alarma a las ocho menos cuarto", "poner_alarma", "hora", 7, "minuto", 45);
        herr(l, "pon una alarma mañana a las 9 de la noche", "poner_alarma", "hora", 21, "minuto", 0);
        dice(l, "pon una alarma", "qué hora");
        herr(l, "a las ocho", "poner_alarma", "hora", 8, "minuto", 0);
        herr(l, "pon un temporizador de 10 minutos", "temporizador", "segundos", 600);
        herr(l, "avísame en media hora", "temporizador", "segundos", 1800);
        herr(l, "temporizador de un minuto y treinta segundos", "temporizador", "segundos", 90);
        dice(l, "pon un temporizador", "cuánto");
        herr(l, "5 minutos", "temporizador", "segundos", 300);
        herr(l, "enciende la linterna", "linterna", "encender", true);
        herr(l, "apaga la linterna por favor", "linterna", "encender", false);
        herr(l, "sube el volumen", "volumen", "nivel", 80);
        herr(l, "pon el volumen al 40", "volumen", "nivel", 40);
        herr(l, "silencio", "volumen", "nivel", 0);
        herr(l, "pon música", "musica", "accion", "reproducir");
        herr(l, "pausa la música", "musica", "accion", "pausar");
        herr(l, "siguiente canción", "musica", "accion", "siguiente");
        herr(l, "llama a mamá", "llamar", "para", "mamá");
        herr(l, "abre WhatsApp", "abrir", "que", "WhatsApp");
        herr(l, "manda un WhatsApp a Ana diciendo que llego en diez minutos", "whatsapp_nuevo", "para", "Ana", "texto", "Llego en diez minutos");
        herr(l, "escríbele a Juan que mañana no puedo, lo siento", "whatsapp_nuevo", "para", "Juan", "texto", "Mañana no puedo, lo siento");
        herr(l, "dile a Pablo que sí, que voy", "responder_mensaje", "chat", "Pablo", "texto", "Sí, que voy");
        herr(l, "lee mis whatsapps", "leer_mensajes", "app", "whatsapp");
        herr(l, "¿me ha escrito Lucía?", "leer_mensajes", "chat", "Lucía");
        herr(l, "tengo correos nuevos?", "leer_correo", "solo_no_leidos", true);
        herr(l, "¿qué tengo mañana?", "ver_calendario", "dias", 2);
        herr(l, "mi agenda de esta semana", "ver_calendario", "dias", 7);
        herr(l, "¿cuánta batería me queda?", "estado_movil");
        herr(l, "¿dónde estoy?", "ubicacion");
        herr(l, "recuerda que el código del garaje es 4321", "recordar", "nota", "El código del garaje es 4321");
        herr(l, "busca recetas de lentejas", "buscar_en", "consulta", "recetas de lentejas", "donde", "google");
        herr(l, "pon Rosalía en YouTube", "buscar_en", "consulta", "Rosalía", "donde", "youtube");
        herr(l, "cómo llego a la Puerta del Sol", "buscar_en", "donde", "mapas");
        // modo burbuja, ver la pantalla y moverse por el movil
        herr(l, "Vale quiero verte modo burbuja por la pantalla dentro de mi teléfono y de mi WhatsApp", "modo_burbuja", "activar", true, "abrir", "WhatsApp");
        herr(l, "ponte en modo burbuja", "modo_burbuja", "activar", true);
        herr(l, "lana, flota por encima de las apps", "modo_burbuja", "activar", true);
        herr(l, "quita la burbuja", "modo_burbuja", "activar", false);
        herr(l, "léeme la pantalla", "ver_pantalla", "pregunta", "leer");
        herr(l, "¿qué pone en la pantalla?", "ver_pantalla", "pregunta", "leer");
        herr(l, "atrás", "usar_pantalla", "accion", "atras");
        herr(l, "ve al inicio", "usar_pantalla", "accion", "inicio");
        herr(l, "abre las notificaciones", "usar_pantalla", "accion", "notificaciones");
        herr(l, "baja la pantalla", "usar_pantalla", "accion", "bajar");
        herr(l, "sigue subiendo", "usar_pantalla", "accion", "subir");
        herr(l, "pulsa enviar", "usar_pantalla", "accion", "pulsar", "texto", "enviar");
        herr(l, "dale al botón de aceptar", "usar_pantalla", "accion", "pulsar", "texto", "aceptar");
        herr(l, "baja el volumen", "volumen", "nivel", 30);
        complicado(l, "analiza lo que hay en la pantalla");
        complicado(l, "¿qué ves en la pantalla?");
        complicado(l, "¿qué es una burbuja inmobiliaria?");
        dice(l, "¿qué hora es?", "Son las 11:20");
        dice(l, "a qué día estamos", "jueves 17 de diciembre");
        dice(l, "hola lana", "Buenos días, Mario");
        dice(l, "¿cómo estás?", "");
        dice(l, "muchas gracias", "");
        dice(l, "qué sabes hacer", "alarmas");
        dice(l, "cuánto es 12 por 7", "84");
        dice(l, "qué recuerdas de mí", "café solo");
        dice(l, "cuéntame un chiste", "");
        Local.Plan p = plan(l, "¿qué te dije ayer de Ana?");
        ok(p != null && Local.Plan.ARCHIVO.equals(p.tipo) && p.consulta.equals("ana") && p.hasta - p.desde < 86400_000L, "«¿qué te dije ayer de Ana?» -> archivo «ana», solo ayer (" + p + ")");
        p = plan(l, "busca en tu memoria lo del cumpleaños de Lucía");
        ok(p != null && Local.Plan.ARCHIVO.equals(p.tipo) && p.consulta.contains("cumpleanos"), "«busca en tu memoria…» -> archivo (" + p + ")");
        p = plan(l, "¿qué hiciste ayer?");
        ok(p != null && Local.Plan.ULTIMAS.equals(p.tipo) && "accion".equals(p.quien), "«¿qué hiciste ayer?» -> últimas acciones (" + p + ")");
        p = plan(l, "lana, únete a Groq");
        ok(p != null && Local.Plan.UNIRSE.equals(p.tipo) && "groq".equals(p.cerebro), "«únete a Groq» -> unirse (" + p + ")");
        p = plan(l, "pregúntale a Claude qué opina de mi plan de negocio");
        ok(p != null && Local.Plan.CEREBRO.equals(p.tipo) && "claude".equals(p.cerebro) && p.texto.startsWith("qué opina"), "«pregúntale a Claude…» -> Claude (" + p + ")");
        complicado(l, "explícame por qué el cielo es azul");
        complicado(l, "escríbele a Ana un correo con el resumen de la reunión y pon una alarma a las 9");
        complicado(l, "¿cuál es la capital de Mongolia?");
        complicado(l, "recuérdame mañana que llame al dentista");
        complicado(l, "qué tengo que hacer para sacarme el carnet de conducir");
        conIA = true;
        complicado(l, "sí");
        conIA = false;
        dice(l, "vale", "");

        // habla: resultados de herramientas en voz
        Local.Plan pm = plan(l, "lee mis mensajes");
        String h = Local.habla(pm, "[WhatsApp · 17/12 10:02] Ana: ¿Quedamos a las 9? (se puede responder)\n[Telegram · 17/12 10:30] Grupo cole: Mañana no hay clase");
        ok(h.startsWith("Tienes 2 mensajes.") && h.contains("Ana por WhatsApp, a las 10:02: ¿Quedamos a las 9?"), "habla mensajes: " + h.replace('\n', '|'));
        Local.Plan pb = plan(l, "cuánta batería tengo");
        ok(Local.habla(pb, "jueves 17 de diciembre de 2026, 11:20. Batería: 64 % (cargando). Conexión: wifi.").equals("Te queda un 64 % de batería, y está cargando."), "habla batería");
        Local.Plan pc = plan(l, "qué tengo mañana");
        String hc = Local.habla(pc, "jue. 17/12 18:00-19:00: Gimnasio\nvie. 18/12 10:00-11:00: Dentista · Calle Mayor 3");
        ok(hc.contains("Dentista") && !hc.contains("Gimnasio") && hc.contains("a las 10:00"), "habla calendario de mañana: " + hc.replace('\n', '|'));

        System.out.println("== archivo en la memoria del movil");
        File dir = Files.createTempDirectory("archivo").toFile();
        Archivo ar = new Archivo(dir);
        long dia = 86400_000L;
        ar.anota(AHORA - 3 * dia, "yo", "El cumpleaños de Lucía es el 3 de marzo", "voz");
        ar.anota(AHORA - dia - 3600_000L, "yo", "Ana dice que la cena es en su casa", "voz");
        ar.anota(AHORA - dia - 3500_000L, "accion", "abre WhatsApp para Ana", "voz");
        ar.anota(AHORA - 3600_000L, "accion", "alarma 07:30", "pantalla");
        ar.anota(AHORA - 60_000L, "lana", "Te he puesto la alarma", "pantalla");
        ok(ar.cuenta() == 5 && ar.fichero().length() > 100, "guarda en un fichero del móvil (" + ar.fichero().length() + " bytes)");
        List<Archivo.Entrada> r = ar.busca("cumple de Lucía", 0, AHORA, 5);
        ok(r.size() == 1 && r.get(0).texto.contains("3 de marzo"), "busca «cumple de Lucía» (prefijo y sin tildes)");
        long[] ayer = Archivo.rango("qué hablamos ayer", AHORA);
        r = ar.busca("Ana", ayer[0], ayer[1], 5);
        ok(r.size() == 2 && r.get(0).quien.equals("accion"), "busca «Ana» solo ayer, lo más reciente primero");
        r = ar.ultimas("accion", AHORA - 7 * dia, AHORA, 5);
        ok(r.size() == 2 && r.get(1).texto.contains("alarma"), "últimas acciones");
        ok(Archivo.cuenta(r).contains("hice: alarma 07:30"), "dicho en voz: " + Archivo.cuenta(r).replace('\n', '|'));
        long[] sem = Archivo.rango("la semana pasada", AHORA);
        Calendar c = Calendar.getInstance(new Locale("es", "ES"));
        c.setTimeInMillis(sem[0]);
        ok(c.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY && c.get(Calendar.DAY_OF_MONTH) == 7, "«la semana pasada» empieza el lunes 7");
        long[] lun = Archivo.rango("el lunes", AHORA);
        c.setTimeInMillis(lun[0]);
        ok(c.get(Calendar.DAY_OF_MONTH) == 14, "«el lunes» es el 14");
        // muchas lineas: se busca sin cargarlo todo
        for (int i = 0; i < 20000; i++) ar.anota(AHORA - 30 * dia + i * 1000L, "yo", "frase de relleno numero " + i + " sobre nada en particular", "voz");
        ar.anota(AHORA - 10_000L, "yo", "La contraseña del wifi de casa es TORTUGA77", "voz");
        long t0 = System.nanoTime();
        r = ar.busca("wifi de casa", 0, AHORA, 3);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        ok(r.size() == 1 && r.get(0).texto.contains("TORTUGA77"), "entre 20.000 líneas encuentra la del wifi en " + ms + " ms (" + ar.fichero().length() / 1024 + " KB)");

        System.out.println("== cerebros gratis (Groq y NVIDIA simulados)");
        HttpServer srv = servidor();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        // modelos y clave
        List<String[]> mods = new Nube("Groq", base, "buena", new ArrayList<>()).modelos();
        List<String> ids = new ArrayList<>();
        for (String[] m : mods) ids.add(m[0]);
        List<String> elegidos = Nube.elige(ids, true);
        ok(elegidos.equals(Arrays.asList("openai/gpt-oss-120b", "qwen/qwen3-32b", "llama-3.1-8b-instant")), "elige modelos de chat en orden: " + elegidos);
        try {
            new Nube("Groq", base, "mala", new ArrayList<>()).modelos();
            ok(false, "clave mala");
        } catch (Claude.ErrorApi e) {
            ok(e.codigo == 401 && e.getMessage().contains("clave de Groq"), "clave mala: " + e.getMessage());
        }
        ok(Nube.elige(Arrays.asList("nvidia/nemotron-3-embed-1b", "meta/llama-3.3-70b-instruct", "nvidia/nemotron-3-super-120b-a12b", "nvidia/nemotron-3-nano-30b-a3b"), false)
                .equals(Arrays.asList("nvidia/nemotron-3-super-120b-a12b", "nvidia/nemotron-3-nano-30b-a3b", "meta/llama-3.3-70b-instruct")), "elige Nemotron en NVIDIA");

        // texto en directo, sin <think>
        guion = q -> new Object[]{200, textoSSE("<thi", "nk>pienso cosas</th", "ink>El cielo es azul ", "por la dispersión de Rayleigh.")};
        Nube groq = new Nube("Groq", base, "buena", elegidos);
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.cortas = true;
        aj.web = false;
        aj.maxMensajes = 16;
        aj.maxCaracteres = 16000;
        File d2 = Files.createTempDirectory("agente").toFile();
        List<String> hechas = new ArrayList<>();
        Agente ag = new Agente(new Claude(base, "nada"), (n, e) -> {
            hechas.add(n + " " + Json.escribe(e));
            return n.equals("poner_alarma") ? "Alarma puesta a las 08:00." : "ok";
        }, new Agente.Ajustes(), d2);
        Oye o = new Oye();
        ag.pregunta("¿Por qué el cielo es azul?", o, groq, aj);
        Map<String, Object> p0 = peticiones.get(peticiones.size() - 1);
        List<Object> msgs = (List<Object>) p0.get("messages");
        ok("El cielo es azul por la dispersión de Rayleigh.".equals(o.fin) && o.texto.toString().equals(o.fin), "contesta en directo y sin <think>: " + o.fin);
        ok("system".equals(((Map<String, Object>) msgs.get(0)).get("role")) && "openai/gpt-oss-120b".equals(p0.get("model"))
                && "Bearer buena".equals(p0.get("_clave")) && Boolean.TRUE.equals(p0.get("stream")), "petición al estilo OpenAI con el primer modelo");
        List<Object> tools = (List<Object>) p0.get("tools");
        String ts = Json.escribe(tools);
        ok(tools.size() == Agente.herramientas().size() && !ts.contains("web_search") && ts.contains("\"parameters\"") && ts.length() < 9000,
                "herramientas cortas sin búsqueda web (" + ts.length() + " letras)");

        // herramienta con argumentos partidos, y vuelta con el resultado
        peticiones.clear();
        guion = q -> {
            List<Object> m = (List<Object>) q.get("messages");
            Map<String, Object> ultimo = (Map<String, Object>) m.get(m.size() - 1);
            if ("tool".equals(ultimo.get("role"))) return new Object[]{200, textoSSE("Listo, alarma a las 8.")};
            return new Object[]{200, llamadaSSE("call_77", "poner_alarma", "{\"hora\":", "8,\"minu", "to\":0}")};
        };
        Oye o2 = new Oye();
        ag.pregunta("Despiértame mañana para ir al médico, que tengo cita a las 9", o2, groq, aj);
        Map<String, Object> p2 = peticiones.get(1);
        List<Object> m2 = (List<Object>) p2.get("messages");
        Map<String, Object> asis = (Map<String, Object>) m2.get(m2.size() - 2), tool = (Map<String, Object>) m2.get(m2.size() - 1);
        ok(hechas.contains("poner_alarma {\"hora\":8,\"minuto\":0}") && "Listo, alarma a las 8.".equals(o2.fin), "usa la herramienta con los argumentos juntados: " + hechas);
        ok(asis.get("tool_calls") != null && "call_77".equals(tool.get("tool_call_id")) && "Alarma puesta a las 08:00.".equals(tool.get("content")),
                "devuelve el resultado como mensaje «tool»");

        // cupo agotado: espera corta, otro modelo
        peticiones.clear();
        guion = q -> "openai/gpt-oss-120b".equals(q.get("model")) ? new Object[]{429, "{\"error\":{\"message\":\"Rate limit reached for tokens per day\",\"type\":\"tokens\"}}", "3600"}
                : new Object[]{200, textoSSE("Hola desde Qwen.")};
        Oye o3 = new Oye();
        ag.pregunta("Hola", o3, groq, aj);
        ok("Hola desde Qwen.".equals(o3.fin) && peticiones.size() == 2 && "qwen/qwen3-32b".equals(peticiones.get(1).get("model")) && groq.ultimoModelo.equals("qwen/qwen3-32b"),
                "si un modelo agota su cupo, usa el siguiente");
        // modelo sin herramientas: contesta sin ellas
        peticiones.clear();
        guion = q -> q.containsKey("tools") ? new Object[]{400, "{\"error\":{\"message\":\"tool calling is not supported for this model\"}}"}
                : new Object[]{200, textoSSE("Sin herramientas, pero contesto.")};
        Oye o4 = new Oye();
        ag.pregunta("¿Qué tal?", o4, groq, aj);
        ok("Sin herramientas, pero contesto.".equals(o4.fin) && peticiones.size() == 2, "modelo que no admite herramientas: contesta sin ellas");

        // relevo Groq -> NVIDIA
        peticiones.clear();
        guion = q -> "Bearer buena".equals(q.get("_clave")) ? new Object[]{429, "{\"error\":{\"message\":\"limit\"}}"} : new Object[]{200, textoSSE("Soy Nemotron.")};
        Nube nv = new Nube("Nemotron", base, "nvapi-x", Arrays.asList("nvidia/nemotron-3-super-120b-a12b"));
        Claude relevo = new Nube.Relevo(Arrays.asList(groq, nv));
        Oye o5 = new Oye();
        ag.pregunta("¿Quién eres?", o5, relevo, aj);
        ok("Soy Nemotron.".equals(o5.fin) && relevo.nombre().equals("Nemotron"), "si Groq está agotado, pregunta a Nemotron");
        // todos agotados: error claro y la conversacion no se rompe
        guion = q -> new Object[]{429, "{\"error\":{\"message\":\"limit\"}}"};
        Oye o6 = new Oye();
        int antes = ag.historial().size();
        ag.pregunta("Otra cosa", o6, relevo, aj);
        ok(o6.error != null && o6.error.contains("límite gratis") && ag.historial().size() == antes, "todo agotado: " + o6.error);
        // la conversacion de Claude (con pensamiento) se traduce bien
        peticiones.clear();
        guion = q -> new Object[]{200, textoSSE("Vale.")};
        ag.anotaLocal("pon una alarma a las 7", "Alarma puesta a las 07:00.");
        Oye o7 = new Oye();
        ag.pregunta("Cámbiala a las 8", o7, groq, aj);
        List<Object> m7 = (List<Object>) peticiones.get(0).get("messages");
        String j7 = Json.escribe(m7);
        ok(j7.contains("pon una alarma a las 7") && j7.contains("Alarma puesta a las 07:00.") && !j7.contains("thinking") && j7.contains("Cámbiala a las 8"),
                "lo que hizo el móvil sin IA llega a la IA en la conversación");
        // pocas palabras: la conversacion mandada cabe en el cupo gratis
        int tam = Json.escribe(peticiones.get(0)).length();
        ok(tam < 26000, "petición pequeña para los cupos gratis: " + tam + " letras");

        // ojos: un modelo que no ve imagenes falla y se prueba el siguiente; la respuesta llega sin <think>
        System.out.println("== ojos (captura de pantalla)");
        peticiones.clear();
        guion = pv -> {
            String m = Json.texto(pv, "model", "");
            if (m.equals("qwen/qwen3.8-27b")) return new Object[]{400, "{\"error\":{\"message\":\"model does not support images\"}}"};
            return new Object[]{200, "{\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"<think>miro</think>Un chat de WhatsApp con Ana.\"}}]}"};
        };
        List<String> vis = Vista.eligeVision(Arrays.asList("llama-3.1-8b-instant", "qwen/qwen3.8-27b", "meta-llama/llama-4-scout-17b-16e-instruct", "algo-vision-preview"), Vista.GROQ);
        ok(vis.equals(Arrays.asList("qwen/qwen3.8-27b", "meta-llama/llama-4-scout-17b-16e-instruct", "algo-vision-preview")), "elige modelos que ven: " + vis);
        String visto = Vista.openai(base, "buena", vis, new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3}, "¿quién me escribe?");
        ok(visto.equals("Un chat de WhatsApp con Ana."), "describe la captura: «" + visto + "»");
        String jv = Json.escribe(peticiones.get(peticiones.size() - 1));
        ok(peticiones.size() == 2 && jv.contains("data:image/jpeg;base64,/9gBAgM=") && jv.contains("quién me escribe"), "manda la imagen y la pregunta (" + peticiones.size() + " peticiones)");
        srv.stop(0);

        System.out.println(mal == 0 ? "CerebroTest: todo bien (" + bien + ")" : "CerebroTest: " + mal + " fallos de " + (bien + mal));
        System.exit(mal == 0 ? 0 : 1);
    }
}
