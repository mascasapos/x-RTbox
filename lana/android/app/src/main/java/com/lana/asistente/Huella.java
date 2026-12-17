package com.lana.asistente;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Huella de voz: aprende como suena la voz del dueno y comprueba si una frase es suya.
 * Todo se calcula en el movil, sin red y sin modelos descargados.
 *
 * De cada frase se queda con el "color" de la voz (coeficientes cepstrales MFCC de los tramos con voz)
 * y con el tono (frecuencia fundamental, por YIN). Compara frases con la distancia de Bhattacharyya
 * entre gaussianas, que no depende del volumen ni de la escala de cada coeficiente.
 * El umbral sale de las propias frases del registro: cuanto se parecen entre si (validacion cruzada).
 *
 * No es una cerradura biometrica: distingue bien voces distintas, pero una voz muy parecida
 * o una grabacion del dueno podrian pasar.
 */
public final class Huella {

    public static final int TASA = 16000;
    static final int VENTANA = 400, SALTO = 160, NFFT = 512, NMEL = 40, NCEP = 20;
    /** Se usan c1..c19 (c0 es el volumen). */
    public static final int DIM = NCEP - 1;
    static final double PESO_TONO = 3.0;
    static final double MEL_MIN = Double.parseDouble(System.getProperty("huella.melmin", "70")), MEL_MAX = Double.parseDouble(System.getProperty("huella.melmax", "5500"));
    static final int MAX_APRENDIDAS = 24;

    // ------------------------------------------------------------------
    //  Una frase: estadisticos suficientes (n, suma, suma de cuadrados)
    // ------------------------------------------------------------------
    public static final class Frase {
        public int n;                                   // tramos con voz
        public final double[] s1 = new double[DIM], s2 = new double[DIM];
        public int nt;                                  // tramos con tono
        public double t1, t2;                           // tono en octavas (log2 Hz)
        public float segundos;                          // voz util
        public float nivel = -99;                       // dBFS medio de la voz
        public float saturado;                          // fraccion de muestras al tope
        public int desde, hasta;                        // donde esta la voz (muestras)
        public float ruido = -99;                       // dBFS del fondo

        void suma(Frase o) {
            n += o.n;
            nt += o.nt;
            t1 += o.t1;
            t2 += o.t2;
            for (int d = 0; d < DIM; d++) {
                s1[d] += o.s1[d];
                s2[d] += o.s2[d];
            }
            segundos += o.segundos;
        }

        /** Tono medio en Hz (0 si no hay). */
        public double tonoHz() {
            return nt == 0 ? 0 : Math.pow(2, t1 / nt);
        }

        Map<String, Object> json() {
            List<Object> me = new ArrayList<>(), va = new ArrayList<>();
            for (int d = 0; d < DIM; d++) {
                double m = n == 0 ? 0 : s1[d] / n;
                me.add(redondea(m));
                va.add(redondea(n == 0 ? 0 : Math.max(0, s2[d] / n - m * m)));
            }
            double tm = nt == 0 ? 0 : t1 / nt, tv = nt == 0 ? 0 : Math.max(0, t2 / nt - tm * tm);
            return Json.mapa("n", (long) n, "m", me, "v", va, "nt", (long) nt, "tm", redondea(tm), "tv", redondea(tv), "seg", redondea(segundos));
        }

        @SuppressWarnings("unchecked")
        static Frase deJson(Map<String, Object> m) {
            Frase f = new Frase();
            f.n = (int) Json.numero(m, "n", 0);
            f.nt = (int) Json.numero(m, "nt", 0);
            double tm = Json.real(m, "tm", 0), tv = Json.real(m, "tv", 0);
            f.t1 = tm * f.nt;
            f.t2 = (tv + tm * tm) * f.nt;
            f.segundos = (float) Json.real(m, "seg", 0);
            List<Object> me = (List<Object>) m.get("m"), va = (List<Object>) m.get("v");
            for (int d = 0; d < DIM; d++) {
                double mm = ((Number) me.get(d)).doubleValue(), vv = ((Number) va.get(d)).doubleValue();
                f.s1[d] = mm * f.n;
                f.s2[d] = (vv + mm * mm) * f.n;
            }
            return f;
        }

        private static double redondea(double x) {
            return Double.parseDouble(String.format(java.util.Locale.ROOT, "%.9g", x));
        }
    }

    // ------------------------------------------------------------------
    //  Analisis de una frase
    // ------------------------------------------------------------------
    private static final double[] HAMMING = new double[VENTANA];
    private static final double[][] MEL;          // [NMEL][NFFT/2+1]
    private static final double[][] DCT;          // [NCEP][NMEL]
    private static final int[] MEL_DESDE = new int[NMEL], MEL_HASTA = new int[NMEL];
    private static final double[] COS = new double[NFFT / 2], SEN = new double[NFFT / 2];

    static {
        for (int i = 0; i < VENTANA; i++) HAMMING[i] = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (VENTANA - 1));
        for (int i = 0; i < NFFT / 2; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / NFFT);
            SEN[i] = -Math.sin(2 * Math.PI * i / NFFT);
        }
        int nb = NFFT / 2 + 1;
        MEL = new double[NMEL][nb];
        double lo = mel(MEL_MIN), hi = mel(MEL_MAX);
        double[] c = new double[NMEL + 2];
        for (int i = 0; i < NMEL + 2; i++) c[i] = hz(lo + (hi - lo) * i / (NMEL + 1)) * NFFT / TASA;
        for (int m = 0; m < NMEL; m++)
            for (int k = 0; k < nb; k++) {
                double w = 0;
                if (k >= c[m] && k <= c[m + 1]) w = (k - c[m]) / (c[m + 1] - c[m]);
                else if (k > c[m + 1] && k <= c[m + 2]) w = (c[m + 2] - k) / (c[m + 2] - c[m + 1]);
                MEL[m][k] = w;
            }
        for (int m = 0; m < NMEL; m++) {
            MEL_DESDE[m] = nb;
            MEL_HASTA[m] = -1;
            for (int k = 0; k < nb; k++)
                if (MEL[m][k] > 0) {
                    MEL_DESDE[m] = Math.min(MEL_DESDE[m], k);
                    MEL_HASTA[m] = k;
                }
        }
        DCT = new double[NCEP][NMEL];
        for (int i = 0; i < NCEP; i++)
            for (int m = 0; m < NMEL; m++)
                DCT[i][m] = Math.sqrt((i == 0 ? 1.0 : 2.0) / NMEL) * Math.cos(Math.PI * i * (m + 0.5) / NMEL);
    }

    private static double mel(double f) {
        return 2595 * Math.log10(1 + f / 700);
    }

    private static double hz(double m) {
        return 700 * (Math.pow(10, m / 2595) - 1);
    }

    /** Analiza 16 kHz mono. Devuelve la frase aunque tenga poca voz (mira segundos/nt para decidir). */
    public static Frase analiza(short[] x, int len) {
        Frase f = new Frase();
        int nfr = len < VENTANA ? 0 : (len - VENTANA) / SALTO + 1;
        if (nfr < 5) return f;
        // energia de cada tramo (dBFS) para separar voz de silencio
        double[] e = new double[nfr];
        int topes = 0;
        for (int i = 0; i < len; i++) if (x[i] >= 32700 || x[i] <= -32700) topes++;
        f.saturado = topes / (float) len;
        for (int t = 0; t < nfr; t++) {
            double s = 0;
            int o = t * SALTO;
            for (int i = 0; i < VENTANA; i++) s += (double) x[o + i] * x[o + i];
            e[t] = 10 * Math.log10(s / VENTANA / (32768.0 * 32768.0) + 1e-12);
        }
        double[] orden = e.clone();
        Arrays.sort(orden);
        double suelo = orden[(int) (0.10 * (nfr - 1))], pico = orden[(int) (0.98 * (nfr - 1))];
        double umbral = Math.max(Math.max(suelo + 12, pico - 22), -62);
        f.ruido = (float) suelo;
        double[] re = new double[NFFT], im = new double[NFFT], pot = new double[NFFT / 2 + 1], lm = new double[NMEL];
        // ruido de fondo: espectro medio de los tramos mas silenciosos (se resta a los de voz)
        double[] ruido = new double[NFFT / 2 + 1];
        double limRuido = orden[(int) (0.15 * (nfr - 1))];
        int nr = 0;
        for (int t = 0; t < nfr && nr < 60; t++) {
            if (e[t] > limRuido || e[t] > suelo + 6) continue;
            espectro(x, t * SALTO, re, im, pot);
            for (int k = 0; k <= NFFT / 2; k++) ruido[k] += pot[k];
            nr++;
        }
        if (nr > 0) for (int k = 0; k <= NFFT / 2; k++) ruido[k] /= nr;
        double nivel = 0;
        boolean par = false;
        int primero = -1, ultimo = -1;
        for (int t = 0; t < nfr; t++) {
            if (e[t] < umbral) continue;
            if (primero < 0) primero = t;
            ultimo = t;
            int o = t * SALTO;
            // MFCC sobre el espectro sin ruido
            espectro(x, o, re, im, pot);
            for (int k = 0; k <= NFFT / 2; k++) pot[k] = Math.max(pot[k] - 1.5 * ruido[k], 0.05 * pot[k]);
            for (int m = 0; m < NMEL; m++) {
                double s = 0;
                for (int k = MEL_DESDE[m]; k <= MEL_HASTA[m]; k++) s += MEL[m][k] * pot[k];
                lm[m] = Math.log(s + 1e-3);
            }
            for (int d = 0; d < DIM; d++) {
                double c = 0;
                double[] fila = DCT[d + 1];
                for (int m = 0; m < NMEL; m++) c += fila[m] * lm[m];
                f.s1[d] += c;
                f.s2[d] += c * c;
            }
            f.n++;
            nivel += e[t];
            // tono, un tramo de cada dos
            par = !par;
            if (par) {
                double hz = tono(x, o, len);
                if (hz > 0) {
                    double l = Math.log(hz) / Math.log(2);
                    f.t1 += l;
                    f.t2 += l * l;
                    f.nt++;
                }
            }
        }
        f.segundos = f.n * SALTO / (float) TASA;
        if (primero >= 0) {
            f.desde = Math.max(0, primero * SALTO - TASA * 15 / 100);
            f.hasta = Math.min(len, ultimo * SALTO + VENTANA + TASA * 15 / 100);
        }
        if (f.n > 0) f.nivel = (float) (nivel / f.n);
        return f;
    }

    private static void espectro(short[] x, int o, double[] re, double[] im, double[] pot) {
        for (int i = 0; i < NFFT; i++) {
            if (i < VENTANA) {
                double ant = o + i > 0 ? x[o + i - 1] : 0;
                re[i] = (x[o + i] - 0.97 * ant) * HAMMING[i];
            } else re[i] = 0;
            im[i] = 0;
        }
        fft(re, im);
        for (int k = 0; k <= NFFT / 2; k++) pot[k] = re[k] * re[k] + im[k] * im[k];
    }

    /** YIN: frecuencia fundamental entre 60 y 400 Hz, o 0 si el tramo no es periodico. */
    static double tono(short[] x, int o, int len) {
        final int w = 400, tmin = 40, tmax = 266;
        if (o + w + tmax >= len) return 0;
        double[] d = new double[tmax + 1];
        for (int tau = 1; tau <= tmax; tau++) {
            double s = 0;
            for (int j = 0; j < w; j++) {
                double v = x[o + j] - x[o + j + tau];
                s += v * v;
            }
            d[tau] = s;
        }
        double acum = 0;
        double[] c = new double[tmax + 1];
        c[0] = 1;
        for (int tau = 1; tau <= tmax; tau++) {
            acum += d[tau];
            c[tau] = acum == 0 ? 1 : d[tau] * tau / acum;
        }
        int mejor = -1;
        for (int tau = tmin; tau <= tmax; tau++) {
            if (c[tau] < 0.15) {
                while (tau + 1 <= tmax && c[tau + 1] < c[tau]) tau++;
                mejor = tau;
                break;
            }
        }
        if (mejor < 0) return 0;
        double t = mejor;
        if (mejor > tmin && mejor < tmax) {
            double a = c[mejor - 1], b = c[mejor], g = c[mejor + 1], den = a - 2 * b + g;
            if (den != 0) t = mejor + 0.5 * (a - g) / den;
        }
        return TASA / t;
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int paso = n / len;
            for (int i = 0; i < n; i += len)
                for (int k = 0; k < len / 2; k++) {
                    double wr = COS[k * paso], wi = SEN[k * paso];
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                }
        }
    }

    // ------------------------------------------------------------------
    //  Comparar
    // ------------------------------------------------------------------
    /** Distancia media por dimension entre dos frases (0 = iguales). */
    public static double distancia(Frase a, Frase b) {
        if (a.n < 2 || b.n < 2) return Double.MAX_VALUE;
        double s = 0, w = DIM;
        for (int d = 0; d < DIM; d++) s += bhatta(a.s1[d], a.s2[d], a.n, b.s1[d], b.s2[d], b.n, 0.05);
        if (a.nt >= 12 && b.nt >= 12) {
            s += PESO_TONO * bhatta(a.t1, a.t2, a.nt, b.t1, b.t2, b.nt, 0.06);
            w += PESO_TONO;
        }
        return s / w;
    }

    private static double bhatta(double a1, double a2, int an, double b1, double b2, int bn, double minDesv) {
        double ma = a1 / an, mb = b1 / bn;
        double suelo = minDesv * minDesv;
        double va = Math.max(a2 / an - ma * ma, suelo), vb = Math.max(b2 / bn - mb * mb, suelo);
        double sv = va + vb;
        return 0.25 * (ma - mb) * (ma - mb) / sv + 0.5 * Math.log(sv / (2 * Math.sqrt(va * vb)));
    }

    /** Lo que le falta a una frase para servir. null si vale. */
    public static String problema(Frase f, boolean registro) {
        if (f.saturado > 0.02) return "Te oigo saturado: aléjate un poco del móvil.";
        if (f.n > 0 && f.nivel - f.ruido < 14) return "Hay mucho ruido: acércate el móvil a la boca y repítelo.";
        if (f.segundos < (registro ? 1.2f : 0.45f) || f.n < 10) return "No te he oído bien.";
        if (f.nivel < -50) return "Te oigo muy flojito: habla un poco más alto o más cerca.";
        if (registro && f.nt < 20) return "No te he oído bien: lee la frase con tu voz normal.";
        return null;
    }

    // ------------------------------------------------------------------
    //  Perfil del dueno
    // ------------------------------------------------------------------
    /** Umbrales del oido neuronal (coseno) segun la exigencia: flexible, normal, estricta. */
    static final double[] UMBRAL_RED = {
            Double.parseDouble(System.getProperty("huella.red0", "0.42")),
            Double.parseDouble(System.getProperty("huella.red1", "0.50")),
            Double.parseDouble(System.getProperty("huella.red2", "0.60"))};
    static final double PISO_RED = 0.30, PISO_CLASICO = 0.03;

    public static final class Perfil {
        public final List<Frase> frases = new ArrayList<>();
        /** Vector de la red neuronal de cada frase (null si en ese movil no hay red). */
        public final List<float[]> vectores = new ArrayList<>();
        public int registradas;
        /** Umbral base del metodo clasico: distancias de las frases propias entre si. */
        public double umbral;
        public double mediaSegundos;
        /** Red: parecido de cada frase propia con las demas (minimo y medio). */
        public double redMin = 1, redMedia = 1;
        private float[] centro;

        public Frase total() {
            Frase t = new Frase();
            for (Frase f : frases) t.suma(f);
            return t;
        }

        public int conVector() {
            int k = 0;
            for (float[] v : vectores) if (v != null) k++;
            return k;
        }

        public boolean usaRed() {
            return conVector() >= 3;
        }

        float[] centro() {
            if (centro == null) centro = media(vectores, -1);
            return centro;
        }

        static float[] media(List<float[]> vs, int salvo) {
            float[] c = null;
            for (int i = 0; i < vs.size(); i++) {
                float[] v = vs.get(i);
                if (v == null || i == salvo) continue;
                if (c == null) c = new float[v.length];
                for (int k = 0; k < v.length; k++) c[k] += v[k];
            }
            return c == null ? null : VozNeuronal.normaliza(c);
        }

        /** Distancias de cada frase al resto (validacion cruzada, metodo clasico). */
        public double[] cruzadas() {
            Frase t = total();
            double[] d = new double[frases.size()];
            for (int i = 0; i < frases.size(); i++) {
                Frase resto = new Frase(), fi = frases.get(i);
                resto.suma(t);
                resto.n -= fi.n;
                resto.nt -= fi.nt;
                resto.t1 -= fi.t1;
                resto.t2 -= fi.t2;
                resto.segundos -= fi.segundos;
                for (int k = 0; k < DIM; k++) {
                    resto.s1[k] -= fi.s1[k];
                    resto.s2[k] -= fi.s2[k];
                }
                d[i] = distancia(fi, resto);
            }
            return d;
        }

        /** Parecido de cada vector con la media de los demas (validacion cruzada, red). */
        public double[] cruzadasRed() {
            double[] r = new double[vectores.size()];
            for (int i = 0; i < vectores.size(); i++) {
                float[] v = vectores.get(i), c = media(vectores, i);
                r[i] = v == null || c == null ? Double.NaN : VozNeuronal.coseno(v, c);
            }
            return r;
        }

        public void recalcula() {
            centro = null;
            double[] d = cruzadas();
            double m = 0, mx = 0, seg = 0;
            for (double v : d) {
                m += v;
                mx = Math.max(mx, v);
            }
            m /= d.length;
            double s = 0;
            for (double v : d) s += (v - m) * (v - m);
            s = Math.sqrt(s / Math.max(1, d.length - 1));
            umbral = Math.max(PISO_CLASICO, Math.max(mx * 1.15, m + 2.5 * s));
            for (Frase f : frases) seg += f.segundos;
            mediaSegundos = seg / frases.size();
            if (usaRed()) {
                double mn = 1, me = 0;
                int k = 0;
                for (double r : cruzadasRed()) {
                    if (Double.isNaN(r)) continue;
                    mn = Math.min(mn, r);
                    me += r;
                    k++;
                }
                redMin = mn;
                redMedia = me / Math.max(1, k);
            }
        }

        public String json() {
            List<Object> l = new ArrayList<>(), vs = new ArrayList<>();
            for (Frase f : frases) l.add(f.json());
            for (float[] v : vectores) {
                if (v == null) {
                    vs.add(null);
                    continue;
                }
                List<Object> x = new ArrayList<>();
                for (float c : v) x.add(Math.round(c * 1e4) / 1e4);
                vs.add(x);
            }
            return Json.escribe(Json.mapa("v", 2L, "reg", (long) registradas, "frases", l, "red", vs));
        }

        @SuppressWarnings("unchecked")
        public static Perfil deJson(String s) {
            Map<String, Object> m = (Map<String, Object>) Json.lee(s);
            Perfil p = new Perfil();
            p.registradas = (int) Json.numero(m, "reg", 0);
            for (Object o : (List<Object>) m.get("frases")) p.frases.add(Frase.deJson((Map<String, Object>) o));
            List<Object> vs = (List<Object>) m.get("red");
            for (int i = 0; i < p.frases.size(); i++) {
                Object o = vs != null && i < vs.size() ? vs.get(i) : null;
                if (!(o instanceof List)) {
                    p.vectores.add(null);
                    continue;
                }
                List<Object> x = (List<Object>) o;
                float[] v = new float[x.size()];
                for (int k = 0; k < v.length; k++) v[k] = ((Number) x.get(k)).floatValue();
                p.vectores.add(v);
            }
            p.recalcula();
            return p;
        }
    }

    /** Crea el perfil con las frases del registro (y sus vectores de la red, que pueden ser null). */
    public static Perfil crea(List<Frase> fs, List<float[]> vs) {
        Perfil p = new Perfil();
        p.frases.addAll(fs);
        for (int i = 0; i < fs.size(); i++) p.vectores.add(vs != null && i < vs.size() ? vs.get(i) : null);
        p.registradas = fs.size();
        p.recalcula();
        return p;
    }

    public static Perfil crea(List<Frase> fs) {
        return crea(fs, null);
    }

    /** Indice de la frase del registro que desentona mucho con las demas, o -1. */
    public static int intrusa(Perfil p) {
        if (p.usaRed()) {
            double[] r = p.cruzadasRed();
            double[] o = r.clone();
            Arrays.sort(o);
            double mediana = o[o.length / 2];
            int peor = -1;
            for (int i = 0; i < r.length; i++)
                if (!Double.isNaN(r[i]) && r[i] < Math.min(0.55, mediana - 0.2) && (peor < 0 || r[i] < r[peor])) peor = i;
            return peor;
        }
        double[] d = p.cruzadas();
        double[] o = d.clone();
        Arrays.sort(o);
        double mediana = o[o.length / 2];
        int peor = -1;
        for (int i = 0; i < d.length; i++) if (d[i] > 2.5 * mediana && (peor < 0 || d[i] > d[peor])) peor = i;
        return peor;
    }

    // ------------------------------------------------------------------
    //  Veredicto
    // ------------------------------------------------------------------
    public static final class Veredicto {
        public boolean eres, red;
        /** Red: parecido coseno (mas es mejor). Clasico: distancia (menos es mejor). */
        public double valor, umbral;

        /** Parecido de 0 a 100 (50 = justo en el limite). */
        public int parecido() {
            double p;
            if (red) p = valor >= umbral ? 50 + 50 * (valor - umbral) / Math.max(1e-6, 1 - umbral) : 50 * Math.max(0, valor) / umbral;
            else p = umbral <= 0 ? 0 : 100 - 50 * valor / umbral;
            return (int) Math.max(0, Math.min(100, Math.round(p)));
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "%s %s %.3f (umbral %.3f, parecido %d)", red ? "red" : "clasico", eres ? "ACEPTA" : "rechaza", valor, umbral, parecido());
        }
    }

    /** Umbral de la red para este perfil: el fijo de la exigencia, pero sin pasar de lo que se parecen tus propias frases. */
    public static double umbralRed(Perfil p, int exigencia) {
        double fijo = UMBRAL_RED[Math.max(0, Math.min(2, exigencia))];
        return Math.max(PISO_RED, Math.min(fijo, p.redMin - 0.06));
    }

    /** exigencia: 0 flexible, 1 normal, 2 estricta. vector: el de la red (null si no hay). */
    public static Veredicto comprueba(Perfil p, Frase f, float[] vector, int exigencia) {
        Veredicto v = new Veredicto();
        if (p.usaRed() && vector == null && f.n == 0) {   // ni una pizca de voz: no se puede comprobar
            v.red = true;
            v.umbral = umbralRed(p, exigencia);
            v.valor = 0;
            return v;
        }
        if (vector != null && p.usaRed()) {
            v.red = true;
            v.umbral = umbralRed(p, exigencia);
            v.valor = VozNeuronal.coseno(vector, p.centro());
            v.eres = v.valor >= v.umbral;
            return v;
        }
        double factor = exigencia <= 0 ? 1.5 : exigencia >= 2 ? 1.05 : 1.25;
        // una frase corta da medidas mas ruidosas: se le da un poco mas de margen
        double ref = Math.max(1.0, p.mediaSegundos);
        double corta = 1 + 0.6 * Math.max(0, (ref - f.segundos) / ref);
        v.umbral = p.umbral * factor * corta;
        v.valor = distancia(f, p.total());
        v.eres = v.valor <= v.umbral;
        return v;
    }

    public static Veredicto comprueba(Perfil p, Frase f, int exigencia) {
        return comprueba(p, f, null, exigencia);
    }

    /** Si la frase es clarisimamente del dueno, la anade al perfil para ir conociendo mejor su voz. */
    public static boolean aprende(Perfil p, Frase f, float[] vector, Veredicto v) {
        if (!v.eres || f.segundos < 1.0f) return false;
        if (v.red ? v.valor < (v.umbral + p.redMedia) / 2 : v.valor > 0.6 * v.umbral) return false;
        p.frases.add(f);
        p.vectores.add(vector);
        while (p.frases.size() > p.registradas + MAX_APRENDIDAS) {
            p.frases.remove(p.registradas);
            p.vectores.remove(p.registradas);
        }
        p.recalcula();
        return true;
    }

    public static boolean aprende(Perfil p, Frase f, Veredicto v) {
        return aprende(p, f, null, v);
    }
}
