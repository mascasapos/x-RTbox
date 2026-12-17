package com.lana.asistente;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Los ojos de L.A.N.A: describe una captura de pantalla con un modelo que ve imagenes.
 * Groq (gratis) con su modelo de vision, NVIDIA de reserva o Claude si lo usas. Solo se usa cuando se lo pides.
 */
public final class Vista {

    /** Quien mira la imagen. */
    public interface Ojos {
        String mira(byte[] jpeg, String pregunta) throws Exception;
    }

    /** Los modelos con vision que se conocen (cambian a menudo: se prueban en orden y se buscan mas en la lista del servicio). */
    public static final String[] GROQ = {"qwen/qwen3.8-27b", "qwen/qwen3.6-27b", "meta-llama/llama-4-scout-17b-16e-instruct",
            "meta-llama/llama-4-maverick-17b-128e-instruct", "meta-models/muse-spark-open"};
    public static final String[] NVIDIA = {"nvidia/nemotron-nano-12b-v2-vl", "meta/llama-4-maverick-17b-128e-instruct", "meta/llama-3.2-90b-vision-instruct",
            "meta/llama-3.2-11b-vision-instruct", "microsoft/phi-4-multimodal-instruct"};

    /** De una lista de modelos, los que ven imagenes: primero los conocidos, luego los que lo parecen por el nombre. */
    public static List<String> eligeVision(List<String> ids, String[] conocidos) {
        List<String> r = new ArrayList<>();
        for (String c : conocidos) if (ids == null || ids.isEmpty() || ids.contains(c)) r.add(c);
        if (ids != null) for (String id : ids) {
            String l = id.toLowerCase(Locale.ROOT);
            if (r.contains(id)) continue;
            if (l.contains("vision") || l.contains("-vl") || l.contains("llama-4") || l.matches(".*qwen3\\.[6-9].*") || l.contains("multimodal") || l.contains("muse-spark"))
                r.add(id);
        }
        return r;
    }

    static String instrucciones(String pregunta) {
        String p = pregunta == null ? "" : pregunta.trim();
        return "Es una captura de la pantalla del móvil (o del PC) de mi usuario. Descríbela en español de España, en pocas frases y sin markdown: "
                + "qué app es, qué se ve y lo importante (textos, nombres, cifras, fotos). No te inventes nada que no se vea."
                + (p.isEmpty() || p.equals("leer") ? "" : " Lo que quiere saber: " + p);
    }

    /** Servicio compatible con OpenAI (Groq, NVIDIA): prueba los modelos en orden hasta que uno vea la imagen. */
    @SuppressWarnings("unchecked")
    public static String openai(String base, String clave, List<String> modelos, byte[] jpeg, String pregunta) throws IOException {
        String url = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg);
        IOException ultimo = null;
        for (String m : modelos) {
            Map<String, Object> cuerpo = Json.mapa("model", m, "max_tokens", 700, "temperature", 0.2, "messages", Arrays.asList(Json.mapa("role", "user",
                    "content", Arrays.asList(Json.mapa("type", "text", "text", instrucciones(pregunta)), Json.mapa("type", "image_url", "image_url", Json.mapa("url", url))))));
            try {
                Map<String, Object> r = (Map<String, Object>) Json.lee(post(base + "/v1/chat/completions", Json.escribe(cuerpo),
                        "Authorization", "Bearer " + clave));
                List<Object> cs = (List<Object>) r.get("choices");
                String t = Json.texto((Map<String, Object>) ((Map<String, Object>) cs.get(0)).get("message"), "content", "");
                t = t.replaceAll("(?s)<think>.*?</think>", "").replaceAll("(?s)^.*</think>", "").trim();
                if (!t.isEmpty()) return t;
            } catch (IOException e) {
                ultimo = e;
                if (e.getMessage() != null && e.getMessage().startsWith("401")) throw new IOException("La clave no vale para ver imágenes.");
            } catch (RuntimeException e) {
                ultimo = new IOException("Respuesta rara de " + m);
            }
        }
        throw ultimo != null ? ultimo : new IOException("No hay ningún modelo que vea imágenes.");
    }

    /** Claude (de pago): ve las imagenes con cualquiera de sus modelos. */
    @SuppressWarnings("unchecked")
    public static String claude(String clave, String modelo, byte[] jpeg, String pregunta) throws IOException {
        Map<String, Object> cuerpo = Json.mapa("model", modelo, "max_tokens", 700, "messages", Arrays.asList(Json.mapa("role", "user", "content", Arrays.asList(
                Json.mapa("type", "image", "source", Json.mapa("type", "base64", "media_type", "image/jpeg", "data", Base64.getEncoder().encodeToString(jpeg))),
                Json.mapa("type", "text", "text", instrucciones(pregunta))))));
        Map<String, Object> r = (Map<String, Object>) Json.lee(post("https://api.anthropic.com/v1/messages", Json.escribe(cuerpo),
                "x-api-key", clave, "anthropic-version", "2023-06-01"));
        StringBuilder b = new StringBuilder();
        for (Object o : (List<Object>) r.get("content")) {
            Map<String, Object> c = (Map<String, Object>) o;
            if ("text".equals(c.get("type"))) b.append(Json.texto(c, "text", ""));
        }
        return b.toString().trim();
    }

    static String post(String url, String cuerpo, String... cabeceras) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(90000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("content-type", "application/json");
        for (int i = 0; i + 1 < cabeceras.length; i += 2) c.setRequestProperty(cabeceras[i], cabeceras[i + 1]);
        try (OutputStream o = c.getOutputStream()) {
            o.write(cuerpo.getBytes(StandardCharsets.UTF_8));
        }
        int st = c.getResponseCode();
        InputStream in = st < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) try (InputStream x = in) {
            byte[] buf = new byte[8192];
            for (int k; (k = x.read(buf)) > 0; ) b.write(buf, 0, k);
        }
        String r = b.toString("UTF-8");
        if (st >= 400) throw new IOException(st + " " + (r.length() > 200 ? r.substring(0, 200) : r));
        return r;
    }
}
