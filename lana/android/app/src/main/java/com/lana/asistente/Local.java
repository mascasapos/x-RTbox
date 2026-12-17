package com.lana.asistente;

import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * El cerebro sin IA de L.A.N.A: entiende en el propio movil, sin internet y gratis, las ordenes sencillas
 * (alarmas, temporizadores, linterna, volumen, musica, llamar, abrir apps, WhatsApp, mensajes, correo, agenda,
 * hora, bateria, recordar, buscar en su archivo) y la charla basica. Lo que no entiende es «complicado» y devuelve null:
 * entonces se lo pasa a una IA (Groq, Nemotron o Claude) o te pide unirse a Groq.
 */
public final class Local {

    static final Locale ES = new Locale("es", "ES");

    /** Lo que L.A.N.A necesita saber del movil para entender (se cambia en las pruebas). */
    public interface Contexto {
        long ahora();

        String nombre();

        /** ¿Hay un mensaje reciente de ese chat que se pueda responder desde la notificacion? */
        boolean mensajeDe(String chat);

        List<String> notas();

        /** ¿Lo ultimo que se hablo fue con una IA (hace poco)? Entonces las respuestas cortas son para ella. */
        boolean ultimaFueIA();
    }

    /** Lo que hay que hacer. */
    public static final class Plan {
        public static final String DICE = "dice", HERRAMIENTA = "herramienta", ARCHIVO = "archivo", ULTIMAS = "ultimas",
                CEREBRO = "cerebro", UNIRSE = "unirse";
        public String tipo, texto, herramienta, cerebro, consulta, quien, filtro;
        public Map<String, Object> entrada;
        public long desde, hasta;

        static Plan dice(String t) {
            Plan p = new Plan();
            p.tipo = DICE;
            p.texto = t;
            return p;
        }

        static Plan herramienta(String n, Object... kv) {
            Plan p = new Plan();
            p.tipo = HERRAMIENTA;
            p.herramienta = n;
            p.entrada = new LinkedHashMap<>(Json.mapa(kv));
            return p;
        }

        @Override
        public String toString() {
            return tipo + (herramienta != null ? " " + herramienta + " " + Json.escribe(entrada) : "") + (texto != null ? " «" + texto + "»" : "")
                    + (cerebro != null ? " [" + cerebro + "]" : "") + (consulta != null ? " consulta=«" + consulta + "»" : "") + (quien != null ? " quien=" + quien : "");
        }
    }

    private final Random azar = new Random();
    /** Lo que se le ha preguntado al usuario y espera respuesta: "alarma" (¿a que hora?) o "temporizador" (¿de cuanto?). */
    private String espera;

    // =====================================================================
    //  Texto normalizado que recuerda de donde sale cada letra (para copiar tal cual un mensaje)
    // =====================================================================
    static final class Texto {
        final String original, n;     // n: " minusculas sin tildes ni signos "
        final int[] origen;

        Texto(String s) {
            original = s;
            StringBuilder b = new StringBuilder(" ");
            List<Integer> o = new ArrayList<>();
            o.add(0);
            boolean espacio = true;
            for (int i = 0; i < s.length(); i++) {
                String d = Normalizer.normalize(String.valueOf(s.charAt(i)), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
                char c = d.isEmpty() ? ' ' : d.charAt(0);
                boolean letra = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
                if (letra) {
                    b.append(c);
                    o.add(i);
                    espacio = false;
                } else if (!espacio) {
                    b.append(' ');
                    o.add(i);
                    espacio = true;
                }
            }
            if (!espacio) {
                b.append(' ');
                o.add(s.length());
            }
            n = b.toString();
            origen = new int[o.size()];
            for (int i = 0; i < origen.length; i++) origen[i] = o.get(i);
        }

        /** El trozo original que corresponde a [ini, fin) del normalizado. */
        String trozo(int ini, int fin) {
            while (ini < fin && n.charAt(ini) == ' ') ini++;
            while (fin > ini && n.charAt(fin - 1) == ' ') fin--;
            if (ini >= fin) return "";
            int a = origen[ini], z = origen[fin - 1] + 1;
            return original.substring(Math.max(0, a), Math.min(original.length(), z)).trim();
        }
    }

    // =====================================================================
    //  Numeros, horas y duraciones dichos con palabras
    // =====================================================================
    static final String[] UNIDADES = {"cero", "un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once", "doce", "trece",
            "catorce", "quince", "dieciseis", "diecisiete", "dieciocho", "diecinueve", "veinte", "veintiun", "veintidos", "veintitres", "veinticuatro",
            "veinticinco", "veintiseis", "veintisiete", "veintiocho", "veintinueve"};

    /** «7», «siete», «veinticinco», «cuarenta y cinco», «una»: el numero, o -1. */
    static int numero(String s) {
        s = s.trim();
        if (s.matches("\\d{1,5}")) return Integer.parseInt(s);
        if (s.equals("uno") || s.equals("una") || s.equals("un")) return 1;
        if (s.equals("veintiuno") || s.equals("veintiuna")) return 21;
        for (int i = 0; i < UNIDADES.length; i++) if (s.equals(UNIDADES[i])) return i;
        String[] decenas = {"treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa"};
        for (int d = 0; d < decenas.length; d++) {
            int v = (d + 3) * 10;
            if (s.equals(decenas[d])) return v;
            if (s.startsWith(decenas[d] + " y ")) {
                int u = numero(s.substring(decenas[d].length() + 3));
                if (u >= 1 && u <= 9) return v + u;
            }
        }
        if (s.equals("cien")) return 100;
        return -1;
    }

    static final String NUM = "(\\d{1,5}|un|una|uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce|trece|catorce|quince|dieciseis|diecisiete|dieciocho|diecinueve|veinte|veinti\\w+|(?:treinta|cuarenta|cincuenta|sesenta|setenta|ochenta|noventa)(?: y \\w+)?|cien)";

    /** Hora dicha en el texto: {hora 0-23, minuto} o null. «a las 7», «a las 7 30», «a las siete y media de la tarde», «a la una menos cuarto». */
    static int[] hora(String n) {
        Matcher m = Pattern.compile(" (?:a|para|sobre|hacia) (?:las|la) " + NUM + "(?: (?:y )?(media|cuarto|en punto|" + NUM + ")| menos (cuarto|" + NUM + "))?"
                + "(?: (?:horas|h))?(?: (?:de la|por la) (manana|tarde|noche|madrugada)| (am|pm))?(?= )").matcher(n);
        if (!m.find()) {
            m = Pattern.compile(" (?:a )?(?:las )?(\\d{1,2}) (\\d{2})(?: (am|pm))?(?= )").matcher(n);
            if (!m.find()) return null;
            int h = Integer.parseInt(m.group(1)), mi = Integer.parseInt(m.group(2));
            if (h > 23 || mi > 59) return null;
            if ("pm".equals(m.group(3)) && h < 12) h += 12;
            return new int[]{h, mi};
        }
        int h = numero(m.group(1));
        if (h < 0 || h > 24) return null;
        int mi = 0;
        String y = m.group(2), menos = m.group(4), parte = m.group(6), ampm = m.group(7);
        if (y != null) {
            if (y.equals("media")) mi = 30;
            else if (y.equals("cuarto")) mi = 15;
            else if (!y.equals("en punto")) mi = numero(y);
        } else if (menos != null) {
            mi = 60 - (menos.equals("cuarto") ? 15 : numero(menos));
            h = h - 1;
            if (h < 0) h = 23;
        }
        if (mi < 0 || mi > 59) return null;
        if (parte != null) {
            if ((parte.equals("tarde") || parte.equals("noche")) && h < 12) h += 12;
            if (parte.equals("noche") && h == 24) h = 0;
            if (parte.equals("madrugada") && h == 12) h = 0;
        } else if ("pm".equals(ampm) && h < 12) h += 12;
        if (h == 24) h = 0;
        return new int[]{h % 24, mi};
    }

    /** Duracion dicha en el texto, en segundos, o -1. «10 minutos», «media hora», «hora y media», «un minuto y 30 segundos». */
    static int duracion(String n) {
        if (n.contains(" hora y media ")) return 5400;
        if (n.contains(" media hora ")) return 1800;
        if (n.contains(" un cuarto de hora ") || n.contains(" cuarto de hora ")) return 900;
        if (n.contains(" minuto y medio ")) return 90;
        Matcher m = Pattern.compile(" " + NUM + " (horas?|minutos?|mins?|segundos?|segs?)(?= )").matcher(n);
        int total = 0;
        boolean algo = false;
        while (m.find()) {
            int v = numero(m.group(1));
            if (v < 0) continue;
            String u = m.group(2);
            total += u.startsWith("h") ? v * 3600 : u.startsWith("m") ? v * 60 : v;
            algo = true;
        }
        return algo ? total : -1;
    }

    // =====================================================================
    //  Entender
    // =====================================================================
    private static final String[] PRESENTACION = {
            "Soy L.A.N.A, tu asistente. Lo sencillo lo hago yo sola en el móvil y sin gastar nada; cuando algo se complica, pido ayuda a una IA gratuita.",
    };

    /** Donde vive (para presentarse): "el móvil" o "el PC". */
    public String aparato = "el móvil";
    /** Lo que sabe hacer sin IA en este aparato. */
    public String ayuda = AYUDA;

    static final String AYUDA = "Sin ninguna IA puedo: poner alarmas y temporizadores, encender la linterna, cambiar el volumen, controlar la música, "
            + "llamar, abrir apps, escribir por WhatsApp, leerte los mensajes, el correo y la agenda, decirte la hora y la batería, "
            + "recordar lo que me cuentes y buscar en todo lo que hemos hablado, ponerme en burbuja encima de tus apps, leerte la pantalla "
            + "y moverme por el móvil (atrás, inicio, bajar, pulsar lo que digas). Para lo complicado, como analizar lo que hay en pantalla, me uno a Groq, que es gratis.";

    private static final String[] CHISTES = {
            "¿Qué le dice un móvil a otro? Nada, que estamos los dos sin cobertura.",
            "Iba a contarte un chiste sobre la batería, pero me he quedado sin energía.",
            "¿Por qué el ordenador fue al médico? Porque tenía un virus y le dolía la placa.",
            "Le pregunté a mi alarma si me quería. Me dijo que solo a las siete.",
            "¿Cuál es el colmo de un asistente? Que le pidan ayuda y esté en modo avión.",
    };

    private String elige(String... op) {
        return op[azar.nextInt(op.length)];
    }

    private static boolean corta(String n, int palabras) {
        return n.trim().split(" ").length <= palabras;
    }

    /** Quita «lana», «oye», «por favor»... del principio y del final. */
    static String limpia(String n) {
        String t = n;
        for (int k = 0; k < 3; k++) {
            t = t.replaceFirst("^ (oye |eh |ey |hey )?(lana|lan)( |$)", " ")
                    .replaceFirst("^ (oye|eh|vale|venga|bueno|a ver|porfa|por favor) ", " ")
                    .replaceFirst(" (por favor|porfa|porfavor|lana)( |$)$", " ");
        }
        return t.trim().isEmpty() ? n : " " + t.trim() + " ";
    }

    /** Lo que hay que hacer, o null si es complicado (para una IA). */
    public Plan entiende(String frase, Contexto cx) {
        if (frase == null) return null;
        Texto tx = new Texto(frase);
        String n = limpia(tx.n);
        if (n.trim().isEmpty()) return null;
        String pendiente = espera;
        espera = null;

        // ---- dos cosas a la vez: mejor una IA
        if (n.matches(".* y (luego |despues |tambien |ademas )?(pon|ponme|manda|mandale|envia|enviale|llama|abre|dile|escribe|escribele|apaga|enciende|busca|lee|leeme|recuerdame|avisame|crea|apunta) .*"))
            return null;

        // ---- respuestas a una pregunta suya
        if ("alarma".equals(pendiente)) {
            int[] h = hora(n.replaceFirst("^ (?:a |para )?(?:las |la )?", " a las "));
            if (h != null) return alarma(h);
        }
        if ("temporizador".equals(pendiente)) {
            int d = duracion(n);
            if (d < 0 && numero(n.trim()) > 0) d = numero(n.trim()) * 60;
            if (d > 0) return temporizador(d);
        }

        Matcher m;
        // ---- elegir cerebro a mano
        m = Pattern.compile("^ (?:preguntale|pregunta|consultale|consulta|dile) a (groq|claude|nemotron|nvidia) (.+)$").matcher(n);
        if (m.find()) {
            Plan p = new Plan();
            p.tipo = Plan.CEREBRO;
            p.cerebro = m.group(1).equals("nemotron") ? "nvidia" : m.group(1);
            p.texto = tx.trozo(m.start(2), m.end(2));
            return p;
        }
        m = Pattern.compile("^ (?:piensalo bien|piensa bien|razona|piensa) (?:esto |sobre )?(.+)$").matcher(n);
        if (m.find() && corta(m.group(1), 200) && m.group(1).trim().split(" ").length >= 2) {
            Plan p = new Plan();
            p.tipo = Plan.CEREBRO;
            p.cerebro = "auto";
            p.texto = tx.trozo(m.start(1), m.end(1));
            return p;
        }
        m = Pattern.compile("^ (?:unete|conectate|unir|unirte|conecta|activa|usa) (?:a |con )?(groq|claude|nemotron|nvidia)").matcher(n);
        if (m.find()) {
            Plan p = new Plan();
            p.tipo = Plan.UNIRSE;
            p.cerebro = m.group(1).equals("nemotron") ? "nvidia" : m.group(1);
            return p;
        }

        // ---- no, nada
        if (n.matches("^ (nada|da igual|olvidalo|dejalo|no importa|cancela|cancelar|nada nada|no nada) $")) return Plan.dice(elige("Vale.", "De acuerdo.", "Vale, nada."));

        // ---- modo burbuja: flotar encima de las apps (WhatsApp...)
        if (n.matches(".* (modo burbuja|en burbuja|como burbuja|en una burbuja|como una burbuja|burbuja flotante|tu burbuja|la burbuja|burbujita|modo flotante|flotante|flotando|flota|flotar) .*")
                && corta(n, 22) && !n.matches(".* (registro de voz|inmobiliaria|financiera|economica|bursatil|de jabon|puntocom|de aire|burbujas) .*")) {
            if (n.matches(".* (quita|quitate|quitame|desactiva|apaga|esconde|escondete|oculta|ocultate|sin|deja de|no quiero|cierra|fuera|elimina) .*"))
                return Plan.herramienta("modo_burbuja", "activar", false);
            Plan p = Plan.herramienta("modo_burbuja", "activar", true);
            String app = appNombrada(n);
            if (app != null) p.entrada.put("abrir", app);
            return p;
        }

        // ---- la pantalla: leer lo que hay (sin IA); mirarla y analizarla es para una IA
        if (n.matches("^ (?:lee|leeme|lees|me lees|dime) (?:lo que (?:pone|hay|sale|aparece|se ve) en |que (?:pone|hay|sale) en )?(?:la |esta |mi )?(?:pantalla|pagina) $")
                || n.matches("^ (?:que pone|que hay|que sale|que aparece|que dice) (?:en )?(?:la |esta |mi )?(?:pantalla|pagina)(?: ahora)? $"))
            return Plan.herramienta("ver_pantalla", "pregunta", "leer");
        if (n.matches("^ (?:atras|ve atras|vete atras|vuelve atras|ir atras|para atras|pa tras|retrocede|vuelve a la anterior|pantalla anterior) $"))
            return Plan.herramienta("usar_pantalla", "accion", "atras");
        if (n.matches("^ (?:ve al inicio|vete al inicio|ir al inicio|pantalla de inicio|ve a la pantalla de inicio|vete a la pantalla de inicio|al inicio|ve al escritorio|vete al escritorio|sal al inicio|sal al escritorio|minimiza|minimiza la app) $"))
            return Plan.herramienta("usar_pantalla", "accion", "inicio");
        if (n.matches("^ (?:apps recientes|aplicaciones recientes|recientes|ensename las apps abiertas|ensename las aplicaciones abiertas|multitarea|abre la multitarea|abre recientes) $"))
            return Plan.herramienta("usar_pantalla", "accion", "recientes");
        if (n.matches("^ (?:abre|baja|bajame|ensename|muestrame|despliega) (?:las |la barra de )?notificaciones $"))
            return Plan.herramienta("usar_pantalla", "accion", "notificaciones");
        if (n.matches("^ (?:sigue bajando|mas abajo|baja mas|sigue subiendo|mas arriba|sube mas|haz scroll|scroll|desliza|desplazate|desplaza)(?: (?:un poco|mas))?(?: (?:hacia |para )?(?:abajo|arriba))? $")
                || n.matches("^ (?:baja|bajame|sube|subeme|desliza|desplaza|mueve)(?: (?:un poco|mas))? (?:la pantalla|la pagina|el chat|la lista|la conversacion)(?: (?:un poco|mas))?(?: (?:hacia |para )?(?:abajo|arriba))? $"))
            return Plan.herramienta("usar_pantalla", "accion", n.matches(".* (sube|subeme|sigue subiendo|mas arriba|arriba) .*") ? "subir" : "bajar");

        // ---- memoria: recordar y olvidar notas
        m = Pattern.compile("^ (?:recuerda|apunta|acuerdate de|acuerdate|no olvides|apuntate) que (.+)$").matcher(n);
        if (m.find()) return Plan.herramienta("recordar", "nota", mayuscula(tx.trozo(m.start(1), m.end(1))));
        m = Pattern.compile("^ (?:olvida|borra de tu memoria|olvidate de) (?:que |lo de |lo que te dije de )?(.+)$").matcher(n);
        if (m.find() && !n.contains(" registro de voz ")) return Plan.herramienta("olvidar", "texto", tx.trozo(m.start(1), m.end(1)));
        if (n.matches(".* que (recuerdas|sabes|tienes apuntado) (de mi|sobre mi|de mi vida) .*")) {
            List<String> notas = cx.notas();
            return Plan.dice(notas.isEmpty() ? "Todavía no tengo nada apuntado sobre ti. Si me dices «recuerda que…», lo guardo."
                    : "Recuerdo que: " + String.join(". ", notas) + ".");
        }

        // ---- el archivo: lo que hablamos o hice
        long ahora = cx.ahora();
        long[] r = Archivo.rango(n, ahora);
        String sinFecha = r == null ? n : (n.substring(0, (int) r[2]) + " " + n.substring((int) r[3])).replaceAll(" +", " ");
        m = Pattern.compile("^ (?:que |lo que |de que )?(?:te dije|te conte|hablamos|te pedi|me dijiste|te comente|me contaste|me pediste|dijimos)(?: (?:de|sobre|acerca de|del|de la|de los|con))? (.+)$").matcher(sinFecha);
        Matcher m2 = Pattern.compile("^ (?:busca|buscame|mira) en (?:tu|la|mi|el) (?:memoria|archivo|historial|conversacion|conversaciones|chat) (?:lo de |algo de |algo sobre |sobre )?(.+)$").matcher(sinFecha);
        Matcher m3 = Pattern.compile("^ (?:cuando|que dia) (?:te )?(?:dije|hable|hablamos|te hable|te pedi|te conte|mencione) (?:de |sobre |lo de )?(.+)$").matcher(sinFecha);
        Matcher m4 = Pattern.compile("^ (?:te acuerdas|recuerdas|te acordas) (?:de )?(?:lo de |lo que |cuando |que )?(.+)$").matcher(sinFecha);
        Matcher cual = m.find() ? m : m2.find() ? m2 : m3.find() ? m3 : m4.find() ? m4 : null;
        if (cual != null && !Archivo.claves(cual.group(1)).isEmpty()) {
            Plan p = new Plan();
            p.tipo = Plan.ARCHIVO;
            p.consulta = cual.group(1).trim();
            p.desde = r == null ? 0 : r[0];
            p.hasta = r == null ? ahora : Math.min(ahora, r[1]);
            return p;
        }
        Matcher ul = Pattern.compile("^ (?:que |lo que )?(?:fue lo )?(?:ultimo que )?(hiciste|hicimos|has hecho|hemos hecho|te pedi|me hiciste|hablamos|has hecho por mi)(?: hoy| ultimamente)? $").matcher(sinFecha);
        if (ul.find() || sinFecha.matches("^ (?:que fue )?lo ultimo que (hiciste|hicimos|te pedi|hablamos) $")) {
            Plan p = new Plan();
            p.tipo = Plan.ULTIMAS;
            String v = n.contains(" te pedi ") ? "yo" : n.contains(" hablamos ") ? null : "accion";
            p.quien = v;
            p.desde = r == null ? ahora - 7 * 86400_000L : r[0];
            p.hasta = r == null ? ahora : Math.min(ahora, r[1]);
            return p;
        }

        // ---- hora, fecha y bateria
        if (n.matches(".* (que hora es|que hora tienes|dime la hora|me dices la hora|sabes la hora|que hora son|la hora) .*") && corta(n, 7)) {
            Calendar c = Calendar.getInstance(ES);
            c.setTimeInMillis(ahora);
            int h = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE);
            return Plan.dice((h == 1 ? "Es la " : "Son las ") + String.format(ES, "%d:%02d", h, mi) + ".");
        }
        if (n.matches(".* (que dia es|a que dia estamos|a cuanto estamos|que fecha es|en que dia estamos|que dia es hoy|a que estamos|que dia de la semana es) .*") && corta(n, 8))
            return Plan.dice("Hoy es " + new SimpleDateFormat("EEEE d 'de' MMMM", ES).format(new Date(ahora)) + ".");
        if (n.matches(".* (bateria|pila|cuanta carga|nivel de carga) .*") && corta(n, 8))
            return Plan.herramienta("estado_movil");

        // ---- alarma y temporizador
        if (n.matches(".* (alarma|alarmas|despiertame|despertador|levantame) .*") && !n.matches(".* (quita|borra|elimina|cancela|apaga|desactiva) .*")) {
            int[] h = hora(n);
            if (h == null) {
                if (corta(n, 7)) {
                    espera = "alarma";
                    return Plan.dice("¿A qué hora te pongo la alarma?");
                }
                return null;
            }
            return alarma(h);
        }
        if (n.matches(".* (temporizador|cronometro|cuenta atras|avisame en|avisame dentro de|cuenta) .*") && !n.matches(".* (cuenta|cuentame) (un chiste|algo|me) .*")) {
            int d = duracion(n);
            if (d <= 0) {
                if (n.matches(".* (temporizador|cronometro|cuenta atras) .*") && corta(n, 6)) {
                    espera = "temporizador";
                    return Plan.dice("¿De cuánto tiempo?");
                }
            } else return temporizador(d);
        }

        // ---- linterna, volumen y musica
        if (n.matches(".* (linterna|flash|luz del movil) .*") && corta(n, 8))
            return Plan.herramienta("linterna", "encender", !n.matches(".* (apaga|apagar|quita|desactiva|apagame) .*"));
        if (n.matches(".* (volumen|sonido) .*|^ (sube|baja|subele|bajale|silencia|silencio|mas alto|mas bajo) .*") && corta(n, 9)) {
            Matcher v = Pattern.compile(" (?:al|a|en) " + NUM + "(?: por ciento)? ").matcher(n);
            int nivel;
            if (v.find() && numero(v.group(1)) >= 0) nivel = Math.min(100, numero(v.group(1)));
            else if (n.matches(".* (maximo|tope|a tope) .*")) nivel = 100;
            else if (n.matches(".* (silencia|silencio|quita el sonido|mute|en silencio|al minimo|cero) .*")) nivel = 0;
            else if (n.matches(".* (sube|subele|mas alto|subir|aumenta) .*")) nivel = 80;
            else if (n.matches(".* (baja|bajale|mas bajo|bajar|reduce) .*")) nivel = 30;
            else nivel = -1;
            if (nivel >= 0) return Plan.herramienta("volumen", "nivel", nivel);
        }
        if (n.matches(".* (musica|cancion|tema|playlist|spotify|reproduc\\w*|pausa|play) .*") && corta(n, 8) && !n.contains(" youtube ")) {
            if (n.matches(".* (siguiente|pasa|salta|la proxima|otra) .*")) return Plan.herramienta("musica", "accion", "siguiente");
            if (n.matches(".* (anterior|vuelve|la de antes) .*")) return Plan.herramienta("musica", "accion", "anterior");
            if (n.matches(".* (pausa|para|deten|parar|pausar|quita|calla|stop|apaga) .*")) return Plan.herramienta("musica", "accion", "pausar");
            if (n.matches(".* (pon|ponme|reproduce|play|continua|sigue|dale|quiero|reanuda) .*") && !n.matches(".* (pon|ponme|reproduce) (la cancion|el tema|musica de|canciones de) .+")) return Plan.herramienta("musica", "accion", "reproducir");
        }
        if (n.matches("^ (siguiente cancion|siguiente|pasa de cancion|cambia de cancion) $")) return Plan.herramienta("musica", "accion", "siguiente");

        // ---- youtube, buscar y mapas
        m = Pattern.compile("^ (?:pon|ponme|reproduce|busca|buscame) (.+?) en youtube $").matcher(n);
        if (m.find()) return Plan.herramienta("buscar_en", "consulta", tx.trozo(m.start(1), m.end(1)), "donde", "youtube");
        m = Pattern.compile("^ (?:como llego a|llevame a|ruta a|como voy a|indicaciones para ir a) (.+)$").matcher(n);
        if (m.find()) return Plan.herramienta("buscar_en", "consulta", tx.trozo(m.start(1), m.end(1)), "donde", "mapas");
        m = Pattern.compile("^ (?:busca|buscame|googlea|busca en google|busca en internet|buscar) (?:en google |en internet )?(?:sobre |informacion de |informacion sobre )?(.+?)(?: en (google|internet))? $").matcher(n);
        if (m.find() && !n.matches(".* (memoria|archivo|historial) .*")) return Plan.herramienta("buscar_en", "consulta", tx.trozo(m.start(1), m.end(1)), "donde", "google");

        // ---- llamar
        m = Pattern.compile("^ (?:llama|llamame|llamale|marca|telefonea|haz una llamada) (?:a |al |a la )?(.+)$").matcher(n);
        if (m.find() && corta(m.group(1), 5)) return Plan.herramienta("llamar", "para", tx.trozo(m.start(1), m.end(1)));

        // ---- whatsapp: escribir o responder
        m = Pattern.compile("^ (?:manda|mandale|envia|enviale|escribe|escribele|pon|ponle)(?: un| una)?(?: (?:whatsapp|wasap|guasap|wasa|mensaje|mensajito|msg|sms|mensaje de whatsapp|whatsapp))? a (.+?)(?: por whatsapp)? (?:diciendole que|diciendo que|diciendole|diciendo|que diga|que|con el texto|y dile que|y dile|poniendole|poniendo|:) (.+)$").matcher(n);
        Matcher dile = Pattern.compile("^ (?:dile|contestale|respondele|responde|contesta) a (.+?) (?:que|diciendo|:) (.+)$").matcher(n);
        Matcher q = m.find() ? m : dile.find() ? dile : null;
        if (q != null && corta(q.group(1), 4)) {
            String para = tx.trozo(q.start(1), q.end(1)), texto = mayuscula(tx.trozo(q.start(2), q.end(2)));
            if (cx.mensajeDe(para)) return Plan.herramienta("responder_mensaje", "chat", para, "texto", texto);
            return Plan.herramienta("whatsapp_nuevo", "para", para, "texto", texto);
        }

        // ---- leer mensajes, correo y agenda
        if (n.matches(".* (mensajes?|whatsapps?|wasaps?|guasaps?|sms|telegram) .*") && n.matches(".* (lee|leeme|dime|ensename|mira|hay|tengo|algun|nuevos?|que dicen|que me han|quien me|ultimos?|cuantos) .*")
                && corta(n, 10)) {
            Plan p = Plan.herramienta("leer_mensajes", "cantidad", 8);
            if (n.matches(".* (whatsapps?|wasaps?|guasaps?) .*")) p.entrada.put("app", "whatsapp");
            if (n.contains(" telegram ")) p.entrada.put("app", "telegram");
            if (n.contains(" sms ")) p.entrada.put("app", "sms");
            Matcher d2 = Pattern.compile(" (?:mensajes?|whatsapps?|wasaps?|guasaps?|sms) (?:de|del|de la) (.+?) $").matcher(n);
            if (d2.find() && !d2.group(1).matches("(hoy|ayer|whatsapp|telegram|esta manana|esta tarde)")) p.entrada.put("chat", tx.trozo(d2.start(1), d2.end(1)));
            return p;
        }
        m = Pattern.compile("^ (?:me ha escrito|me ha mandado algo|me escribio|ha escrito|me ha contestado|me ha respondido|tengo algo de|hay algo de) (.+?) $").matcher(n);
        if (m.find() && corta(m.group(1), 4)) return Plan.herramienta("leer_mensajes", "chat", tx.trozo(m.start(1), m.end(1)), "cantidad", 5);
        if (n.matches(".* (correo|correos|email|emails|mail|mails|e mail|bandeja) .*") && corta(n, 10)
                && n.matches(".* (lee|leeme|dime|mira|tengo|hay|revisa|algun|nuevos?|ultimos?|cuantos|que) .*") && !n.matches(".* (manda|envia|escribe|mandale|enviale|redacta|responde|contesta) .*")) {
            boolean nuevos = n.matches(".* (nuevos?|sin leer|no leidos?|pendientes?) .*");
            return Plan.herramienta("leer_correo", "cantidad", 5, "solo_no_leidos", nuevos);
        }
        String cuando = "(hoy|manana|pasado manana|esta semana|este mes|esta tarde|esta noche|esta manana|para hoy|para manana|la semana que viene|el finde|este finde)";
        if ((n.matches(".* que tengo( " + cuando + ")? $") || n.matches(".* (tengo algo|tengo planes|que planes tengo|tengo citas?)( " + cuando + ")? $")
                || n.matches(".* (mi agenda|mi calendario|la agenda|el calendario|mis citas|mis planes) .*")) && corta(n, 9)) {
            Plan p;
            Calendar c = Calendar.getInstance(ES);
            c.setTimeInMillis(ahora);
            if (n.contains(" pasado manana ")) {
                p = Plan.herramienta("ver_calendario", "dias", 3);
                c.add(Calendar.DAY_OF_MONTH, 2);
                p.filtro = c.get(Calendar.DAY_OF_MONTH) + "/" + (c.get(Calendar.MONTH) + 1);
            } else if (n.contains(" manana ") && !n.contains(" esta manana ")) {
                p = Plan.herramienta("ver_calendario", "dias", 2);
                c.add(Calendar.DAY_OF_MONTH, 1);
                p.filtro = c.get(Calendar.DAY_OF_MONTH) + "/" + (c.get(Calendar.MONTH) + 1);
            } else if (n.contains(" hoy ") || n.contains(" esta tarde ") || n.contains(" esta noche ") || n.contains(" esta manana ")) {
                p = Plan.herramienta("ver_calendario", "dias", 1);
                p.filtro = c.get(Calendar.DAY_OF_MONTH) + "/" + (c.get(Calendar.MONTH) + 1);
            } else p = Plan.herramienta("ver_calendario", "dias", n.contains(" mes ") ? 31 : 7);
            return p;
        }
        if (n.matches(".* (donde estoy|en que ciudad estoy|mi ubicacion|donde me encuentro) .*") && corta(n, 7)) return Plan.herramienta("ubicacion");

        // ---- pulsar algo que se ve en la pantalla
        m = Pattern.compile("^ (?:pulsa|pulsame|toca|tocame|dale a|dale al|presiona|pincha en|pincha|haz clic en|haz click en|clica en|clic en|selecciona|elige) (?:en |sobre )?(?:(?:el |la )?(?:boton|opcion|enlace|icono|pestana) (?:de |del |que pone )?)?(.+)$").matcher(n);
        if (m.find() && corta(m.group(1), 6)) return Plan.herramienta("usar_pantalla", "accion", "pulsar", "texto", tx.trozo(m.start(1), m.end(1)));

        // ---- abrir apps
        m = Pattern.compile("^ (?:abre|abreme|abrir|lanza|arranca|inicia|entra en|ve a|vete a) (?:la app de |la aplicacion de |la app |la aplicacion |el |la |los |las )?(.+)$").matcher(n);
        if (m.find() && corta(m.group(1), 4)) return Plan.herramienta("abrir", "que", tx.trozo(m.start(1), m.end(1)));

        // ---- cuentas sencillas
        m = Pattern.compile("^ (?:cuanto es|cuanto son|calcula) (-?\\d+) (mas|menos|por|x|entre|dividido entre|dividido por|multiplicado por) (-?\\d+) $").matcher(n);
        if (m.find()) {
            long a = Long.parseLong(m.group(1)), b = Long.parseLong(m.group(3));
            String op = m.group(2);
            String res;
            if (op.equals("mas")) res = String.valueOf(a + b);
            else if (op.equals("menos")) res = String.valueOf(a - b);
            else if (op.equals("por") || op.equals("x") || op.startsWith("multiplicado")) res = String.valueOf(a * b);
            else if (b == 0) return Plan.dice("No se puede dividir entre cero.");
            else res = a % b == 0 ? String.valueOf(a / b) : String.format(ES, "%.2f", a / (double) b).replaceAll(",?0+$", "");
            return Plan.dice("Son " + res + ".");
        }

        // ---- charla sencilla
        String nombre = cx.nombre() == null || cx.nombre().trim().isEmpty() ? "" : ", " + cx.nombre().trim();
        if (n.matches("^ (hola|holi|holaa+|buenas|hey|ey|que tal|que pasa|buenos dias|buenas tardes|buenas noches|saludos)( que tal| como estas| como va)? $")) {
            Calendar c = Calendar.getInstance(ES);
            c.setTimeInMillis(ahora);
            int h = c.get(Calendar.HOUR_OF_DAY);
            String saludo = n.contains(" buenas noches ") && h >= 21 ? "Buenas noches" : h < 13 && h >= 6 ? "Buenos días" : h < 21 && h >= 13 ? "Buenas tardes" : "Hola";
            return Plan.dice(saludo + nombre + ". " + elige("¿Qué necesitas?", "¿En qué te ayudo?", "Dime.", "Aquí estoy."));
        }
        if (n.matches(".* (como estas|que tal estas|como te encuentras|como va todo|como te va|que tal te va) .*") && corta(n, 6))
            return Plan.dice(elige("Muy bien, con las pilas cargadas. ¿Y tú?", "Bien, aquí estoy para lo que necesites. ¿Qué tal tú?"));
        if (n.matches("^ (bien|muy bien|genial|estupendo|fenomenal|de lujo|todo bien|bien y tu|bien gracias|perfecto|guay)( y tu)? $"))
            return Plan.dice(elige("Me alegro.", "¡Qué bien! Si necesitas algo, aquí estoy."));
        if (n.matches("^ (mal|regular|fatal|no muy bien|asi asi|cansado|cansada|triste)( y tu)? $"))
            return Plan.dice("Vaya, lo siento. Si te puedo echar una mano con algo, dímelo.");
        if (n.matches(".* (gracias|muchas gracias|mil gracias|te lo agradezco|genial gracias) .*") && corta(n, 5))
            return Plan.dice(elige("De nada.", "A ti.", "Para eso estoy.", "Nada, cuando quieras."));
        if (n.matches("^ (adios|hasta luego|hasta manana|nos vemos|chao|chau|hasta otra|me voy|buenas noches lana)( lana)? $"))
            return Plan.dice(elige("Hasta luego" + nombre + ".", "Nos vemos.", "Hasta luego, aquí estaré."));
        if (n.matches(".* (quien eres|como te llamas|que eres|presentate) .*") && corta(n, 6)) return Plan.dice(PRESENTACION[0].replace("el móvil", aparato));
        if (n.matches(".* (que sabes hacer|que puedes hacer|que haces|para que sirves|ayuda|ayudame con la app|que cosas haces|comandos) .*") && corta(n, 7))
            return Plan.dice(ayuda);
        if (n.matches(".* (te quiero|eres la mejor|buen trabajo|bien hecho|eres genial|que lista) .*") && corta(n, 6))
            return Plan.dice(elige("Gracias. Para eso estoy.", "Me alegra serte útil."));
        if (n.matches(".* (chiste|algo gracioso|hazme reir) .*") && corta(n, 7)) return Plan.dice(elige(CHISTES));
        if (n.matches(".* (lanza|tira|echa) (una )?moneda .*") || n.matches(".* (cara o cruz) .*"))
            return Plan.dice(azar.nextBoolean() ? "Ha salido cara." : "Ha salido cruz.");
        if (n.matches(".* (lanza|tira|echa) (un )?dado .*")) return Plan.dice("Ha salido un " + (1 + azar.nextInt(6)) + ".");
        // respuestas cortas: si estabais hablando con una IA, son para ella
        if (n.matches("^ (si|no|vale|ok|okey|de acuerdo|claro|perfecto|venga|si por favor|no gracias|mejor no)( gracias)? $"))
            return cx.ultimaFueIA() ? null : Plan.dice(elige("Vale.", "Perfecto."));
        return null;
    }

    /** La app que se nombra en la frase (para abrirla debajo de la burbuja), o null. */
    static String appNombrada(String n) {
        String[][] apps = {{"whatsapp|wasap|wasa|guasap|whats", "WhatsApp"}, {"telegram", "Telegram"}, {"instagram|insta", "Instagram"}, {"youtube", "YouTube"},
                {"chrome|navegador|google chrome", "Chrome"}, {"gmail", "Gmail"}, {"tiktok|tik tok", "TikTok"}, {"facebook", "Facebook"}, {"spotify", "Spotify"},
                {"maps|mapas|google maps", "Maps"}, {"twitter", "X"}, {"camara", "Cámara"}, {"galeria|fotos", "Galería"}};
        for (String[] a : apps) if (n.matches(".* (?:" + a[0] + ") .*")) return a[1];
        return null;
    }

    private Plan alarma(int[] h) {
        return Plan.herramienta("poner_alarma", "hora", h[0], "minuto", h[1]);
    }

    private Plan temporizador(int s) {
        return Plan.herramienta("temporizador", "segundos", Math.max(1, Math.min(86400, s)));
    }

    static String mayuscula(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase(ES) + s.substring(1);
    }

    // =====================================================================
    //  Lo que devuelven las herramientas, dicho en voz alta
    // =====================================================================
    public static String habla(Plan p, String r) {
        if (r == null || r.isEmpty()) return "Hecho.";
        if (r.startsWith("Sin acceso") || r.startsWith("No ")) return r;
        switch (p.herramienta) {
            case "estado_movil": {
                Matcher m = Pattern.compile("Batería: (\\d+) %( \\(cargando\\))?").matcher(r);
                if (m.find()) return "Te queda un " + m.group(1) + " % de batería" + (m.group(2) != null ? ", y está cargando." : ".");
                return r;
            }
            case "musica":
                switch (Json.texto(p.entrada, "accion", "")) {
                    case "pausar": return "En pausa.";
                    case "siguiente": return "Siguiente.";
                    case "anterior": return "La anterior.";
                    default: return "Música en marcha.";
                }
            case "buscar_en": return "Te lo abro.";
            case "ver_pantalla": {
                // «App en pantalla: X» + los textos: se leen tal cual, sin la lista de botones
                String t = r.replaceAll("(?m)^\\[(?:botón|campo|casilla)[^\\]]*\\] ?", "").replace("LO QUE SE VE EN LA CAPTURA: ", "").replace("Captura de la pantalla del PC.\n", "").trim();
                return t.length() > 900 ? t.substring(0, t.lastIndexOf(' ', 900)) + "… Hay más; si quieres te lo resumo." : t;
            }
            case "leer_mensajes": {
                String[] l = r.split("\n");
                StringBuilder b = new StringBuilder();
                int n = 0;
                Pattern pa = Pattern.compile("^\\[(.+?) · \\S+ (\\d{1,2}:\\d{2})\\] (.+?): (.*?)( \\(se puede responder\\))?$");
                for (String x : l) {
                    Matcher m = pa.matcher(x.trim());
                    if (!m.find()) continue;
                    b.append(m.group(3)).append(" por ").append(m.group(1)).append(", a las ").append(m.group(2)).append(": ").append(m.group(4)).append('\n');
                    n++;
                }
                if (n == 0) return r;
                return (n == 1 ? "Tienes un mensaje.\n" : "Tienes " + n + " mensajes.\n") + b.toString().trim();
            }
            case "leer_correo": {
                Matcher m = Pattern.compile("\\d+\\) De: (.+?) · Asunto: (.+?) · Fecha: [^\\n]*?( · SIN LEER)?\\n").matcher(r + "\n");
                StringBuilder b = new StringBuilder();
                int n = 0;
                while (m.find()) {
                    String de = m.group(1).replaceAll("<.*?>", "").replace("\"", "").trim();
                    b.append(n + 1).append(". De ").append(de).append(": ").append(m.group(2)).append(m.group(3) != null ? " (sin leer)" : "").append(".\n");
                    n++;
                }
                if (n == 0) return r;
                return (n == 1 ? "Tienes este correo:\n" : "Estos son tus " + n + " últimos correos:\n") + b.toString().trim();
            }
            case "ver_calendario": {
                if (r.startsWith("No hay")) return p.filtro != null ? "No tienes nada apuntado." : r;
                StringBuilder b = new StringBuilder();
                int n = 0;
                for (String x : r.split("\n")) {
                    if (p.filtro != null && !x.contains(" " + p.filtro + " ") && !x.matches("^\\S+ " + Pattern.quote(p.filtro) + "\\b.*")) continue;
                    String y = x.replaceFirst("^(\\S+ \\d{1,2}/\\d{1,2}) (\\d{1,2}:\\d{2})-\\d{1,2}:\\d{2}: ", "$1 a las $2: ");
                    b.append(y.replace(" · ", ", en ")).append('\n');
                    n++;
                }
                if (n == 0) return "No tienes nada apuntado.";
                return (n == 1 ? "Tienes esto:\n" : "Tienes " + n + " cosas:\n") + b.toString().trim();
            }
            default:
                return r;
        }
    }
}
