package com.lana.asistente;

import java.text.Normalizer;

/** Ordenes que L.A.N.A atiende ella sola, sin preguntar a Claude: las del registro de voz. */
public final class Ordenes {

    public static final int NINGUNA = 0, REGISTRO = 1, BORRAR_REGISTRO = 2;

    /** Las frases que se leen en voz alta para aprender tu voz (variadas, unos 3 segundos cada una). */
    public static final String[] FRASES = {
            "Lana, soy yo. A partir de ahora solo me haces caso a mí.",
            "Hoy quiero que me recuerdes las cosas importantes del día.",
            "El viejo marinero guardaba un mapa bajo la almohada.",
            "Pon una alarma mañana a las siete y cuarto, por favor.",
            "¿Me lees los correos que me han llegado esta tarde?",
            "Cuatro gatos grises juegan con un ovillo de lana amarilla.",
    };

    public static String normaliza(String s) {
        String n = Normalizer.normalize(s.toLowerCase(java.util.Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return " " + n.replaceAll("[^a-z0-9ñ ]", " ").replaceAll("\\s+", " ").trim() + " ";
    }

    public static int de(String texto) {
        String t = normaliza(texto);
        boolean deVoz = t.contains(" registro de voz ") || t.contains(" registro de mi voz ") || t.contains(" registro vocal ")
                || t.contains(" registra mi voz ") || t.contains(" registrar mi voz ") || t.contains(" aprende mi voz ")
                || t.contains(" aprendete mi voz ") || t.contains(" aprender mi voz ") || t.contains(" huella de voz ")
                || t.contains(" mi huella de voz ") || t.contains(" huella vocal ");
        if (!deVoz) return NINGUNA;
        boolean borra = t.matches(".* (borra|borrar|elimina|eliminar|olvida|olvidar|quita|quitar|resetea|resetear) .*");
        if (borra) return BORRAR_REGISTRO;
        boolean pregunta = t.matches(".* (que es|como funciona|para que sirve|explica|explicame) .*");
        return pregunta ? NINGUNA : REGISTRO;
    }
}
