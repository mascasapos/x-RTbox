package com.lana.asistente;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * El archivo de L.A.N.A: todo lo que hablais y todo lo que hace, guardado en la memoria interna del movil
 * (un fichero, una linea por cosa), no en la RAM. No se borra al empezar otra conversacion.
 * Busca por palabras clave y por fechas («ayer», «la semana pasada»...) leyendo el fichero de arriba abajo,
 * sin cargarlo entero en memoria.
 */
public final class Archivo {

    static final Locale ES = new Locale("es", "ES");

    public static final class Entrada {
        public long t;
        public String quien, texto, canal;

        public String fecha() {
            return new SimpleDateFormat("EEE d/M HH:mm", ES).format(new Date(t));
        }

        @Override
        public String toString() {
            String q = "yo".equals(quien) ? "Tú" : "lana".equals(quien) ? "L.A.N.A" : "accion".equals(quien) ? "Hecho" : quien;
            return fecha() + " · " + q + ": " + texto;
        }
    }

    private final File f;

    public Archivo(File carpeta) {
        f = new File(carpeta, "archivo.jsonl");
    }

    public File fichero() {
        return f;
    }

    /** Apunta una cosa (quien: yo, lana, accion, error). */
    public synchronized void anota(String quien, String texto, String canal) {
        anota(System.currentTimeMillis(), quien, texto, canal);
    }

    public synchronized void anota(long t, String quien, String texto, String canal) {
        if (texto == null || texto.trim().isEmpty()) return;
        String x = texto.trim();
        if (x.length() > 2000) x = x.substring(0, 2000) + "…";
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) {
            w.write(Json.escribe(Json.mapa("t", t, "q", quien, "x", x, "c", canal == null ? "" : canal)));
            w.write('\n');
        } catch (IOException e) {
            // sin archivo: no pasa nada grave
        }
    }

    public synchronized void borraTodo() {
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    public long tamano() {
        return f.length();
    }

    /** Recorre el archivo de principio a fin sin cargarlo entero. */
    private interface Visita {
        void ve(Entrada e);
    }

    private synchronized void recorre(Visita v) {
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isEmpty()) continue;
                try {
                    Map<String, Object> m = Json.objeto(l);
                    Entrada e = new Entrada();
                    e.t = Json.numero(m, "t", 0);
                    e.quien = Json.texto(m, "q", "");
                    e.texto = Json.texto(m, "x", "");
                    e.canal = Json.texto(m, "c", "");
                    v.ve(e);
                } catch (RuntimeException x) {
                    // linea rota: se salta
                }
            }
        } catch (IOException e) {
            // nada
        }
    }

    public int cuenta() {
        final int[] n = {0};
        recorre(e -> n[0]++);
        return n[0];
    }

    /** Las ultimas n cosas (de quien, o de todos si es null) entre desde y hasta. Las mas recientes al final. */
    public List<Entrada> ultimas(String quien, long desde, long hasta, int n) {
        ArrayDeque<Entrada> cola = new ArrayDeque<>();
        recorre(e -> {
            if (quien != null && !quien.equals(e.quien)) return;
            if (e.t < desde || e.t > hasta) return;
            cola.addLast(e);
            if (cola.size() > n) cola.removeFirst();
        });
        return new ArrayList<>(cola);
    }

    /**
     * Busca por palabras clave (sin tildes ni mayusculas; vale el principio de la palabra: «cumple» encuentra «cumpleaños»).
     * Primero las que tienen todas las palabras; si no hay, las que tienen mas. Las mas recientes primero.
     */
    public List<Entrada> busca(String consulta, long desde, long hasta, int max) {
        final List<String> claves = claves(consulta);
        if (claves.isEmpty()) {
            List<Entrada> u = ultimas(null, desde, hasta, max);
            java.util.Collections.reverse(u);
            return u;
        }
        final List<Entrada> todas = new ArrayList<>(), algunas = new ArrayList<>();
        final List<Integer> aciertos = new ArrayList<>();
        recorre(e -> {
            if (e.t < desde || e.t > hasta) return;
            List<String> palabras = Arrays.asList(Ordenes.normaliza(e.texto).trim().split(" "));
            int k = 0;
            for (String c : claves) {
                for (String p : palabras)
                    if (p.startsWith(c) || (c.length() >= 5 && p.startsWith(c.substring(0, c.length() - 1)))) {
                        k++;
                        break;
                    }
            }
            if (k == claves.size()) {
                todas.add(e);
                if (todas.size() > 400) todas.remove(0);
            } else if (k > 0 && claves.size() > 1) {
                algunas.add(e);
                aciertos.add(k);
                if (algunas.size() > 400) {
                    algunas.remove(0);
                    aciertos.remove(0);
                }
            }
        });
        List<Entrada> r = new ArrayList<>();
        for (int i = todas.size() - 1; i >= 0 && r.size() < max; i--) r.add(todas.get(i));
        if (r.isEmpty() && !algunas.isEmpty()) {
            Integer[] idx = new Integer[algunas.size()];
            for (int i = 0; i < idx.length; i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> aciertos.get(b) != aciertos.get(a).intValue() ? aciertos.get(b) - aciertos.get(a) : b - a);
            for (int i = 0; i < idx.length && r.size() < max; i++) r.add(algunas.get(idx[i]));
        }
        return r;
    }

    // ------------------------------------------------------------------
    //  Palabras clave y fechas
    // ------------------------------------------------------------------
    static final Set<String> VACIAS = new HashSet<>(Arrays.asList(
            "a", "al", "algo", "ante", "con", "contra", "de", "del", "desde", "donde", "el", "ella", "en", "entre", "era", "es", "esa", "ese", "eso",
            "esta", "este", "esto", "fue", "ha", "hace", "hay", "he", "la", "las", "le", "les", "lo", "los", "me", "mi", "mis", "muy", "nos", "o", "para",
            "pero", "por", "que", "se", "si", "sin", "sobre", "su", "sus", "te", "tu", "tus", "un", "una", "uno", "unos", "unas", "y", "ya", "yo",
            "lana", "dije", "dijiste", "dijo", "hablamos", "hablaste", "pedi", "pediste", "busca", "buscame", "memoria", "archivo", "acerca",
            "cuando", "cual", "como", "algun", "alguna", "alguien", "dime", "recuerdas", "acuerdas", "acordarte", "tema", "cosa", "cosas", "vez"));

    public static List<String> claves(String consulta) {
        List<String> r = new ArrayList<>();
        for (String p : Ordenes.normaliza(consulta).trim().split(" ")) {
            if (p.isEmpty() || VACIAS.contains(p)) continue;
            if (p.length() < 3 && !p.matches("\\d+")) continue;
            if (!r.contains(p)) r.add(p);
        }
        return r;
    }

    /** Rango de fechas que aparece en el texto: {desde, hasta, inicio y fin de la expresion en el texto normalizado} o null. */
    public static long[] rango(String texto, long ahora) {
        String t = Ordenes.normaliza(texto);
        Calendar c = Calendar.getInstance(ES);
        c.setTimeInMillis(ahora);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long hoy = c.getTimeInMillis(), dia = 86400_000L;
        String[][] exp = {
                {" anteayer ", "-2", "1"}, {" antes de ayer ", "-2", "1"}, {" ayer ", "-1", "1"}, {" hoy ", "0", "1"}, {" esta manana ", "0", "1"},
                {" esta tarde ", "0", "1"}, {" esta noche ", "0", "1"}, {" la semana pasada ", "S-1", ""}, {" esta semana ", "S0", ""},
                {" el mes pasado ", "M-1", ""}, {" este mes ", "M0", ""}, {" estos dias ", "-7", "8"}, {" ultimamente ", "-14", "15"}};
        for (String[] e : exp) {
            int i = t.indexOf(e[0]);
            if (i < 0) continue;
            long desde, hasta;
            if (e[1].startsWith("S")) {
                Calendar s = (Calendar) c.clone();
                s.setFirstDayOfWeek(Calendar.MONDAY);
                s.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
                if (s.getTimeInMillis() > hoy) s.add(Calendar.DAY_OF_MONTH, -7);
                s.add(Calendar.WEEK_OF_YEAR, Integer.parseInt(e[1].substring(1)));
                desde = s.getTimeInMillis();
                hasta = desde + 7 * dia - 1;
            } else if (e[1].startsWith("M")) {
                Calendar m = (Calendar) c.clone();
                m.set(Calendar.DAY_OF_MONTH, 1);
                m.add(Calendar.MONTH, Integer.parseInt(e[1].substring(1)));
                desde = m.getTimeInMillis();
                m.add(Calendar.MONTH, 1);
                hasta = m.getTimeInMillis() - 1;
            } else {
                desde = hoy + Integer.parseInt(e[1]) * dia;
                hasta = desde + Integer.parseInt(e[2]) * dia - 1;
            }
            return new long[]{desde, hasta, i, i + e[0].length()};
        }
        // «el lunes», «el martes pasado»: el ultimo de ese dia de la semana (hoy no cuenta)
        String[] dias = {"domingo", "lunes", "martes", "miercoles", "jueves", "viernes", "sabado"};
        for (int k = 0; k < 7; k++) {
            String e = " el " + dias[k] + " ";
            int i = t.indexOf(e);
            if (i < 0) continue;
            Calendar d = (Calendar) c.clone();
            do d.add(Calendar.DAY_OF_MONTH, -1); while (d.get(Calendar.DAY_OF_WEEK) != k + 1);
            int fin = i + e.length();
            if (t.startsWith("pasado ", fin)) fin += 7;
            return new long[]{d.getTimeInMillis(), d.getTimeInMillis() + dia - 1, i, fin};
        }
        return null;
    }

    /** Las entradas, en frases cortas para decirlas en voz alta. */
    public static String cuenta(List<Entrada> l) {
        StringBuilder b = new StringBuilder();
        for (Entrada e : l) {
            String x = e.texto.length() > 160 ? e.texto.substring(0, 160) + "…" : e.texto;
            String q = "yo".equals(e.quien) ? "me dijiste" : "lana".equals(e.quien) ? "te dije" : "accion".equals(e.quien) ? "hice" : "hubo un error";
            b.append("El ").append(e.fecha()).append(", ").append(q).append(": ").append(x.replace('\n', ' ')).append("\n");
        }
        return b.toString().trim();
    }
}
