package com.lana.asistente;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/** Los accesos que L.A.N.A puede pedir: que son, como se comprueban y que permisos de Android llevan. */
public final class Accesos {

    public static final String CLAUDE = "claude", CORREO = "correo", MENSAJES = "mensajes", CONTACTOS = "contactos",
            CALENDARIO = "calendario", UBICACION = "ubicacion", MICROFONO = "microfono", FLOTAR = "flotar", GROQ = "groq", NVIDIA = "nvidia", PANTALLA = "pantalla";

    /** En el orden en que salen en la pantalla. */
    public static final String[] TODOS = {MICROFONO, FLOTAR, PANTALLA, GROQ, NVIDIA, CLAUDE, CORREO, MENSAJES, CONTACTOS, CALENDARIO, UBICACION};

    private Accesos() {
    }

    public static String nombre(String id) {
        switch (id) {
            case CLAUDE: return "CLAUDE (DE PAGO)";
            case GROQ: return "GROQ (GRATIS)";
            case NVIDIA: return "NEMOTRON (RESERVA)";
            case CORREO: return "CORREO";
            case MENSAJES: return "MENSAJES";
            case CONTACTOS: return "CONTACTOS";
            case CALENDARIO: return "CALENDARIO";
            case UBICACION: return "UBICACIÓN";
            case MICROFONO: return "MICRÓFONO";
            case FLOTAR: return "BURBUJA";
            case PANTALLA: return "VER LA PANTALLA";
            default: return id.toUpperCase();
        }
    }

    /** «Groq», «Nemotron», «Claude»... para las frases. */
    public static String nombreCorto(String id) {
        switch (id) {
            case GROQ: return "Groq";
            case NVIDIA: return "Nemotron";
            case CLAUDE: return "Claude";
            default: return nombre(id).toLowerCase();
        }
    }

    public static String japones(String id) {
        switch (id) {
            case CLAUDE: return "頭脳";
            case GROQ: return "閃き";
            case NVIDIA: return "予備";
            case CORREO: return "メール";
            case MENSAJES: return "伝言";
            case CONTACTOS: return "連絡先";
            case CALENDARIO: return "予定";
            case UBICACION: return "位置";
            case MICROFONO: return "音声";
            case FLOTAR: return "浮遊";
            case PANTALLA: return "画面";
            default: return "";
        }
    }

    public static String descripcion(String id) {
        switch (id) {
            case CLAUDE: return "Cerebro de pago, opcional: la API de Claude (se paga aparte de la suscripción Pro). Solo lo uso si lo eliges en AJUSTES o me dices «pregúntale a Claude…».";
            case GROQ: return "Mi cerebro gratis para lo complicado: Groq, con una clave gratuita (sin tarjeta). Lo sencillo lo sigo haciendo yo sola en el móvil; solo lo complicado se manda a Groq.";
            case NVIDIA: return "Cerebro de reserva gratis: Nemotron de NVIDIA. Solo lo uso si Groq falla o se agota. Es un servicio de prueba: NVIDIA puede guardar lo que se le manda.";
            case CORREO: return "Leer tus últimos correos y mandar los que me pidas (siempre te enseño el correo antes de mandarlo). Con tu dirección y una contraseña de aplicación.";
            case MENSAJES: return "Leer los mensajes que te llegan como notificación (WhatsApp, Telegram, SMS, Instagram...) y responderlos desde la notificación, con tu confirmación.";
            case CONTACTOS: return "Buscar a tus contactos para llamar, escribir por WhatsApp o mandar correos por su nombre.";
            case CALENDARIO: return "Ver tus próximos eventos y apuntarte citas.";
            case UBICACION: return "Saber en qué ciudad estás (para el tiempo, sitios cercanos...).";
            case MICROFONO: return "Escucharte cuando pulsas HABLAR, para que me pidas las cosas de palabra.";
            case FLOTAR: return "Mostrar mi burbuja encima de otras apps (WhatsApp, el navegador...) y seguir funcionando en segundo plano, con un aviso fijo mientras estoy flotando.";
            case PANTALLA: return "Ver lo que hay en la pantalla para leértelo o analizarlo, y moverme por el móvil cuando me lo pidas (atrás, inicio, bajar, pulsar lo que digas). "
                    + "Solo miro cuando me lo pides. Si hace falta ver la imagen, la captura va a la IA (Groq, gratis) solo para analizarla. Es un servicio de accesibilidad de Android.";
            default: return "";
        }
    }

    public static String[] permisos(String id) {
        switch (id) {
            case CONTACTOS: return new String[]{Manifest.permission.READ_CONTACTS};
            case CALENDARIO: return new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR};
            case UBICACION: return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION};
            case MICROFONO: return new String[]{Manifest.permission.RECORD_AUDIO};
            default: return new String[0];
        }
    }

    public static boolean tiene(Context c, String id) {
        switch (id) {
            case CLAUDE: return Caja.hay(c, "claude");
            case GROQ: return Caja.hay(c, GROQ);
            case NVIDIA: return Caja.hay(c, NVIDIA);
            case CORREO: return Caja.hay(c, "correo_email") && Caja.hay(c, "correo_clave");
            case MENSAJES: return avisosActivos(c);
            case FLOTAR: return Settings.canDrawOverlays(c);
            case PANTALLA: return Pantalla.activado(c);
            case UBICACION: return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            default:
                for (String p : permisos(id)) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
                return true;
        }
    }

    public static boolean avisosActivos(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        if (s == null) return false;
        String yo = new ComponentName(c, Avisos.class).flattenToString();
        for (String x : s.split(":")) if (x.equals(yo)) return true;
        return false;
    }

    public static int concedidos(Context c) {
        int n = 0;
        for (String id : TODOS) if (tiene(c, id)) n++;
        return n;
    }

    /** Frase para las instrucciones de L.A.N.A. */
    public static String resumen(Context c) {
        List<String> si = new ArrayList<>(), no = new ArrayList<>();
        for (String id : Agente.ACCESOS) (tiene(c, id) ? si : no).add(id);
        return "Accesos concedidos: " + (si.isEmpty() ? "ninguno" : String.join(", ", si)) + ". Sin conceder: "
                + (no.isEmpty() ? "ninguno" : String.join(", ", no)) + ".";
    }
}
