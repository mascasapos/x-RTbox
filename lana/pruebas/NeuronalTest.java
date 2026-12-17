import com.lana.asistente.Huella;
import com.lana.asistente.VozNeuronal;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Calibra y prueba el oido neuronal (CAM++ con sherpa-onnx) con las mismas voces que HuellaTest.
 *   java -Dsherpa_onnx.native.path=<libs> NeuronalTest <modelo.onnx> <voces flite> [<voces reales>]
 */
public class NeuronalTest {
    static int fallos = 0;

    static void ok(boolean c, String que) {
        System.out.println((c ? "  ok   " : "  FALLO ") + que);
        if (!c) fallos++;
    }

    static VozNeuronal red;

    static Object[] analiza(File d, String n) throws Exception {
        short[] x = HuellaTest.wav(new File(d, n + ".wav"));
        Huella.Frase f = Huella.analiza(x, x.length);
        float[] v = f.hasta > f.desde ? red.vector(x, f.desde, f.hasta - f.desde) : null;
        return new Object[]{f, v};
    }

    /** {dueno aceptado, total, otros aceptados, total} por exigencia; y las listas de parecidos. */
    static int[][] evalua(File d, String[] gente, List<Double> propias, List<Double> ajenas) throws Exception {
        int[][] r = new int[3][4];
        for (String p : gente) {
            List<Huella.Frase> fs = new ArrayList<>();
            List<float[]> vs = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                Object[] a = analiza(d, p + "-reg" + i);
                fs.add((Huella.Frase) a[0]);
                vs.add((float[]) a[1]);
            }
            Huella.Perfil perfil = Huella.crea(fs, vs);
            double[] cr = perfil.cruzadasRed();
            StringBuilder own = new StringBuilder(), oth = new StringBuilder();
            double maxAjena = -1;
            int repite = 0;
            for (String q : gente)
                for (int i = 1; i <= 8; i++) {
                    Object[] a = analiza(d, q + "-pru" + i);
                    // como en la app: si la frase no vale (ruido, muy corta) se pide repetirla, no se juzga
                    if (Huella.problema((Huella.Frase) a[0], false) != null) {
                        repite++;
                        continue;
                    }
                    for (int ex = 0; ex < 3; ex++) {
                        Huella.Veredicto v = Huella.comprueba(perfil, (Huella.Frase) a[0], (float[]) a[1], ex);
                        int k = q.equals(p) ? 0 : 2;
                        r[ex][k + 1]++;
                        if (v.eres) r[ex][k]++;
                        if (ex == 1) {
                            if (q.equals(p)) {
                                propias.add(v.valor);
                                own.append(String.format(Locale.ROOT, "%.2f ", v.valor));
                            } else {
                                ajenas.add(v.valor);
                                maxAjena = Math.max(maxAjena, v.valor);
                            }
                        }
                    }
                }
            System.out.printf(Locale.ROOT, "%-9s cruzadas %s | umbral normal %.2f | propias %s| ajena max %.2f | piden repetir %d%n", p,
                    Arrays.toString(Arrays.stream(cr).map(x -> Math.round(x * 100) / 100.0).toArray()), Huella.umbralRed(perfil, 1), own, maxAjena, repite);
        }
        String[] nom = {"flexible", "normal", "estricta"};
        for (int ex = 0; ex < 3; ex++)
            System.out.printf(Locale.ROOT, "exigencia %-8s: te acepta %d/%d (%.0f %%), acepta a otros %d/%d (%.1f %%)%n", nom[ex],
                    r[ex][0], r[ex][1], 100.0 * r[ex][0] / r[ex][1], r[ex][2], r[ex][3], 100.0 * r[ex][2] / r[ex][3]);
        return r;
    }

    static void tabla(List<Double> propias, List<Double> ajenas) {
        System.out.println("umbral fijo -> rechaza al dueno / acepta a otros");
        for (int t = 20; t <= 80; t += 5) {
            double u = t / 100.0;
            long fr = propias.stream().filter(x -> x < u).count(), fa = ajenas.stream().filter(x -> x >= u).count();
            System.out.printf(Locale.ROOT, "  %.2f -> %5.1f %% / %5.1f %%%n", u, 100.0 * fr / propias.size(), 100.0 * fa / ajenas.size());
        }
    }

    public static void main(String[] a) throws Exception {
        long t0 = System.nanoTime();
        red = new VozNeuronal(a[0], 2);
        System.out.printf(Locale.ROOT, "red cargada en %.0f ms, vector de %d%n", (System.nanoTime() - t0) / 1e6, red.dim);
        short[] x = HuellaTest.wav(new File(a[1], "A-pru1.wav"));
        t0 = System.nanoTime();
        float[] v1 = red.vector(x, 0, x.length);
        System.out.printf(Locale.ROOT, "una frase de %.1f s: %.0f ms%n", x.length / 16000.0, (System.nanoTime() - t0) / 1e6);
        ok(v1 != null && v1.length == red.dim, "da un vector por frase");
        ok(Math.abs(VozNeuronal.coseno(v1, v1) - 1) < 1e-4, "un vector se parece 1 a si mismo");
        ok(red.vector(x, 0, 1000) == null, "un trozo minimo no da vector");

        List<Double> propias = new ArrayList<>(), ajenas = new ArrayList<>();
        System.out.println("== voces sinteticas (flite)");
        int[][] r = evalua(new File(a[1]), new String[]{"A", "B", "C", "D", "E", "F"}, propias, ajenas);
        tabla(propias, ajenas);
        ok(r[1][0] >= 0.90 * r[1][1], "flite, normal: acepta al dueno en el 90 % o mas");
        ok(r[1][2] <= 0.03 * r[1][3], "flite, normal: acepta a otros en el 3 % o menos (E y F son A y C con otra garganta)");
        ok(r[2][2] == 0, "flite, estricta: no acepta a nadie mas");
        if (a.length > 2 && new File(a[2]).isDirectory()) {
            List<Double> p2 = new ArrayList<>(), a2 = new ArrayList<>();
            System.out.println("== voces reales (free-spoken-digit-dataset: 6 hombres diciendo cifras)");
            int[][] r2 = evalua(new File(a[2]), new String[]{"george", "jackson", "lucas", "nicolas", "theo", "yweweler"}, p2, a2);
            tabla(p2, a2);
            ok(r2[1][0] >= 0.80 * r2[1][1], "reales, normal: acepta al dueno en el 80 % o mas de las frases que valen");
            ok(r2[1][2] <= 0.02 * r2[1][3], "reales, normal: acepta a otros en el 2 % o menos");
        }

        // el perfil con vectores se guarda y se lee igual
        List<Huella.Frase> fs = new ArrayList<>();
        List<float[]> vs = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            Object[] o = analiza(new File(a[1]), "C-reg" + i);
            fs.add((Huella.Frase) o[0]);
            vs.add((float[]) o[1]);
        }
        Huella.Perfil p1 = Huella.crea(fs, vs), p2 = Huella.Perfil.deJson(p1.json());
        Object[] o = analiza(new File(a[1]), "C-pru4");
        double s1 = Huella.comprueba(p1, (Huella.Frase) o[0], (float[]) o[1], 1).valor, s2 = Huella.comprueba(p2, (Huella.Frase) o[0], (float[]) o[1], 1).valor;
        ok(p2.usaRed() && Math.abs(s1 - s2) < 1e-3, "perfil con red guardado y leido igual (" + p1.json().length() + " bytes)");
        // una frase ajena colada en el registro
        List<float[]> mezcla = new ArrayList<>(vs);
        List<Huella.Frase> fm = new ArrayList<>(fs);
        Object[] ajena = analiza(new File(a[1]), "B-reg2");
        mezcla.set(2, (float[]) ajena[1]);
        fm.set(2, (Huella.Frase) ajena[0]);
        ok(Huella.intrusa(Huella.crea(fm, mezcla)) == 2, "detecta la frase ajena colada en el registro");
        red.cierra();
        System.out.println(fallos == 0 ? "NeuronalTest: todo bien" : "NeuronalTest: " + fallos + " fallos");
        System.exit(fallos == 0 ? 0 : 1);
    }
}
