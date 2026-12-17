import com.lana.asistente.Huella;
import com.lana.asistente.Ordenes;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Prueba de la huella de voz con voces sinteticas (lana/herramientas/voces_prueba.sh).
 * Cada persona se registra con 6 frases y se le prueban 8 frases con ruido, volumen, ecualizacion
 * y ritmo distintos; tambien se prueban las 8 frases de cada una de las otras 5 personas.
 *   uso: java HuellaTest <carpeta de voces>
 */
public class HuellaTest {
    static int fallos = 0;

    static void ok(boolean c, String que) {
        System.out.println((c ? "  ok   " : "  FALLO ") + que);
        if (!c) fallos++;
    }

    static short[] wav(File f) throws Exception {
        byte[] b = Files.readAllBytes(f.toPath());
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int p = 12;
        while (p + 8 <= b.length) {
            String id = new String(b, p, 4, "US-ASCII");
            int tam = bb.getInt(p + 4);
            if (id.equals("data")) {
                short[] x = new short[Math.min(tam, b.length - p - 8) / 2];
                for (int i = 0; i < x.length; i++) x[i] = bb.getShort(p + 8 + 2 * i);
                return x;
            }
            p += 8 + tam + (tam & 1);
        }
        throw new IllegalArgumentException("sin datos: " + f);
    }

    static Huella.Frase frase(File d, String nombre) throws Exception {
        short[] x = wav(new File(d, nombre + ".wav"));
        return Huella.analiza(x, x.length);
    }

    /** Registra a cada persona y le prueba sus frases y las de los demas. Devuelve {aceptado dueno, total dueno, aceptados otros, total otros} por exigencia. */
    static int[][] evalua(File d, String[] gente, boolean detalle) throws Exception {
        int[][] r = new int[3][4];
        double peorPropia = 0, mejorAjena = 99;
        long t0 = System.nanoTime();
        int analizadas = 0;
        for (String p : gente) {
            List<Huella.Frase> reg = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                Huella.Frase f = frase(d, p + "-reg" + i);
                analizadas++;
                if (Huella.problema(f, true) != null) System.out.println("    aviso " + p + "-reg" + i + ": " + Huella.problema(f, true));
                reg.add(f);
            }
            Huella.Perfil perfil = Huella.crea(reg);
            System.out.printf(Locale.ROOT, "%s: tono %.0f Hz, umbral %.3f, voz %.1f s/frase%n", p, perfil.total().tonoHz(), perfil.umbral, perfil.mediaSegundos);
            for (String q : gente)
                for (int i = 1; i <= 8; i++) {
                    Huella.Frase f = frase(d, q + "-pru" + i);
                    analizadas++;
                    for (int ex = 0; ex < 3; ex++) {
                        Huella.Veredicto v = Huella.comprueba(perfil, f, ex);
                        int k = q.equals(p) ? 0 : 2;
                        r[ex][k + 1]++;
                        if (v.eres) r[ex][k]++;
                        if (ex == 1 && q.equals(p)) peorPropia = Math.max(peorPropia, v.valor / v.umbral);
                        if (ex == 1 && !q.equals(p)) mejorAjena = Math.min(mejorAjena, v.valor / v.umbral);
                        if (detalle && ex == 1 && (q.equals(p) != v.eres))
                            System.out.printf(Locale.ROOT, "    %s con frase %s-pru%d: distancia %.3f umbral %.3f -> %s%n", p, q, i, v.valor, v.umbral, v.eres ? "ACEPTA" : "rechaza");
                    }
                }
        }
        String[] nom = {"flexible", "normal", "estricta"};
        for (int ex = 0; ex < 3; ex++)
            System.out.printf(Locale.ROOT, "exigencia %-8s: te acepta %d/%d (%.0f %%), acepta a otros %d/%d (%.1f %%)%n", nom[ex],
                    r[ex][0], r[ex][1], 100.0 * r[ex][0] / r[ex][1], r[ex][2], r[ex][3], 100.0 * r[ex][2] / r[ex][3]);
        System.out.printf(Locale.ROOT, "margen (normal): peor frase propia %.2f x umbral, mejor ajena %.2f x umbral; %.1f ms por frase%n",
                peorPropia, mejorAjena, (System.nanoTime() - t0) / 1e6 / analizadas);
        return r;
    }

    public static void main(String[] a) throws Exception {
        File d = new File(a.length > 0 ? a[0] : "voces");
        System.out.println("== voces sinteticas (flite)");
        int[][] r = evalua(d, new String[]{"A", "B", "C", "D", "E", "F"}, true);
        ok(r[1][0] >= 0.8 * r[1][1], "normal: acepta al dueno en el 80 % o mas (incluidas frases con ruido extremo)");
        ok(r[1][2] <= 0.03 * r[1][3], "normal: acepta a otros en el 3 % o menos");
        ok(r[2][2] <= r[1][2] && r[1][2] <= r[0][2], "mas exigencia, menos aceptados ajenos");
        ok(r[0][0] >= r[1][0] && r[1][0] >= r[2][0], "mas exigencia, menos aceptado el dueno");
        if (a.length > 1 && new File(a[1]).isDirectory()) {
            System.out.println("== voces reales (free-spoken-digit-dataset, 6 hombres, solo informativo)");
            evalua(new File(a[1]), new String[]{"george", "jackson", "lucas", "nicolas", "theo", "yweweler"}, false);
        }

        // guardar y leer el perfil da lo mismo
        List<Huella.Frase> reg = new ArrayList<>();
        for (int i = 1; i <= 6; i++) reg.add(frase(d, "A-reg" + i));
        Huella.Perfil p1 = Huella.crea(reg);
        Huella.Perfil p2 = Huella.Perfil.deJson(p1.json());
        Huella.Frase f = frase(d, "A-pru3");
        double d1 = Huella.comprueba(p1, f, 1).valor, d2 = Huella.comprueba(p2, f, 1).valor;
        ok(Math.abs(d1 - d2) < 1e-3 * Math.max(1, d1) && p2.registradas == 6 && Math.abs(p1.umbral - p2.umbral) < 1e-3 * p1.umbral,
                "perfil guardado y leido igual (" + p1.json().length() + " bytes)");

        // una frase de otra persona colada en el registro se detecta
        List<Huella.Frase> mezcla = new ArrayList<>(reg);
        mezcla.set(3, frase(d, "C-reg4"));
        ok(Huella.intrusa(Huella.crea(mezcla)) == 3, "detecta la frase ajena colada en el registro");
        ok(Huella.intrusa(p1) < 0, "no ve intrusas en un registro limpio");

        // aprende frases claras y no pasa del maximo
        int antes = p1.frases.size();
        int aprendidas = 0;
        for (int vuelta = 0; vuelta < 4; vuelta++)
            for (int i = 1; i <= 8; i++) {
                Huella.Frase g = frase(d, "A-pru" + i);
                if (Huella.aprende(p1, g, Huella.comprueba(p1, g, 1))) aprendidas++;
            }
        ok(aprendidas > 0 && p1.frases.size() <= p1.registradas + 24 && p1.frases.size() > antes, "aprende frases claras (" + aprendidas + "), maximo 24");
        Huella.Frase ajena = frase(d, "B-pru2");
        ok(!Huella.aprende(p1, ajena, Huella.comprueba(p1, ajena, 1)), "no aprende voces ajenas");
        ok(!Huella.comprueba(p1, frase(d, "E-pru5"), 1).eres, "tras aprender sigue rechazando a otros");

        // silencio y frases cortas
        short[] silencio = new short[16000 * 2];
        java.util.Random rnd = new java.util.Random(1);
        for (int i = 0; i < silencio.length; i++) silencio[i] = (short) (rnd.nextGaussian() * 30);
        ok(Huella.problema(Huella.analiza(silencio, silencio.length), false) != null, "el silencio no vale como frase");
        ok(Huella.problema(Huella.analiza(new short[100], 100), false) != null, "un trozo minimo no vale");
        short[] alto = wav(new File(d, "A-pru1.wav"));
        for (int i = 0; i < alto.length; i++) alto[i] = (short) Math.max(-32768, Math.min(32767, alto[i] * 40));
        ok(Huella.problema(Huella.analiza(alto, alto.length), false).contains("saturado"), "avisa si la voz llega saturada");

        // ordenes de voz que atiende ella sola
        String[] registro = {"Lana inicia registro de voz", "lana, inicia registro de voz.", "Lana inicia el registro de voz",
                "Laná, empieza el registro de voz", "registra mi voz", "Lana aprende mi voz por favor", "Ana inicia registro de voz",
                "LANA INICIA REGISTRO DE VOZ", "lana inicia mi huella de voz"};
        for (String o : registro) ok(Ordenes.de(o) == Ordenes.REGISTRO, "registro: «" + o + "»");
        String[] borrar = {"Lana borra el registro de voz", "elimina mi registro de voz", "olvida mi huella de voz"};
        for (String o : borrar) ok(Ordenes.de(o) == Ordenes.BORRAR_REGISTRO, "borrar: «" + o + "»");
        String[] nada = {"pon una alarma a las siete", "lana qué es el registro de voz", "registro de la propiedad", "sube la voz", ""};
        for (String o : nada) ok(Ordenes.de(o) == Ordenes.NINGUNA, "nada: «" + o + "»");

        System.out.println(fallos == 0 ? "HuellaTest: todo bien" : "HuellaTest: " + fallos + " fallos");
        System.exit(fallos == 0 ? 0 : 1);
    }
}
