package com.lana.pc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Lo que L.A.N.A te puede pedir en el PC. */
public final class AccesosPC {

    public static final String MICROFONO = "microfono", DICTADO = "dictado", BURBUJA = "burbuja", GROQ = "groq", NVIDIA = "nvidia",
            CLAUDE = "claude", CORREO = "correo";
    public static final String[] TODOS = {MICROFONO, DICTADO, BURBUJA, GROQ, NVIDIA, CLAUDE, CORREO};
    /** Los que la IA puede pedir con pedir_acceso. */
    public static final List<String> PEDIBLES = Arrays.asList(CORREO, MICROFONO, DICTADO);

    static Ajustes aj;

    public static String nombre(String id) {
        switch (id) {
            case MICROFONO: return "MICRÓFONO";
            case DICTADO: return "VOZ A TEXTO";
            case BURBUJA: return "BURBUJA";
            case GROQ: return "GROQ (GRATIS)";
            case NVIDIA: return "NEMOTRON (RESERVA)";
            case CLAUDE: return "CLAUDE (DE PAGO)";
            case CORREO: return "CORREO";
            default: return id.toUpperCase();
        }
    }

    public static String nombreCorto(String id) {
        switch (id) {
            case GROQ: return "Groq";
            case NVIDIA: return "Nemotron";
            case CLAUDE: return "Claude";
            default: return nombre(id).toLowerCase(Sistema.ES);
        }
    }

    public static String japones(String id) {
        switch (id) {
            case MICROFONO: return "音声";
            case DICTADO: return "聴写";
            case BURBUJA: return "浮遊";
            case GROQ: return "閃き";
            case NVIDIA: return "予備";
            case CLAUDE: return "頭脳";
            case CORREO: return "メール";
            default: return "";
        }
    }

    public static String descripcion(String id) {
        switch (id) {
            case MICROFONO: return "Escucharte cuando pulsas HABLAR (o F2) o haces clic en mi burbuja, para que me pidas las cosas de palabra.";
            case DICTADO: return "Pasar tu voz a texto aquí, en el PC, sin internet y gratis (Canary de NVIDIA). Hay que descargar el modelo una vez: unos 150 MB (ocupa 200 MB).";
            case BURBUJA: return "Mi burbuja flotando encima de todas las ventanas, para hablarme mientras usas otras apps. Sigo funcionando en segundo plano (junto al reloj de Windows).";
            case GROQ: return "Mi cerebro gratis para lo complicado: Groq, con una clave gratuita (sin tarjeta). Lo sencillo lo sigo haciendo yo sola; solo lo complicado se manda a Groq.";
            case NVIDIA: return "Cerebro de reserva gratis: Nemotron de NVIDIA. Solo lo uso si Groq falla o se agota. Es un servicio de prueba: NVIDIA puede guardar lo que se le manda.";
            case CLAUDE: return "Cerebro de pago, opcional: la API de Claude (se paga aparte de la suscripción Pro). Solo lo uso si lo eliges en AJUSTES o me dices «pregúntale a Claude…».";
            case CORREO: return "Leer tus últimos correos y mandar los que me pidas (siempre te enseño antes lo que voy a mandar). Con una contraseña de aplicación.";
            default: return "";
        }
    }

    public static boolean tiene(String id) {
        switch (id) {
            case MICROFONO: return aj != null && aj.si("microfono", false);
            case DICTADO: return Dictado.listo();
            case BURBUJA: return aj != null && aj.si("burbuja", false);
            case GROQ:
            case NVIDIA:
            case CLAUDE: return Caja.hay(id);
            case CORREO: return Caja.hay("correo_email") && Caja.hay("correo_clave");
            default: return false;
        }
    }

    public static int concedidos() {
        int n = 0;
        for (String id : TODOS) if (tiene(id)) n++;
        return n;
    }

    public static String resumen() {
        List<String> si = new ArrayList<>(), no = new ArrayList<>();
        for (String id : PEDIBLES) (tiene(id) ? si : no).add(id);
        return "Accesos concedidos: " + (si.isEmpty() ? "ninguno" : String.join(", ", si)) + ". Sin conceder: "
                + (no.isEmpty() ? "ninguno" : String.join(", ", no)) + ".";
    }
}
