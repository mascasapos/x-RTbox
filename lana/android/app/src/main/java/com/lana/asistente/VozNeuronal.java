package com.lana.asistente;

import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;

/**
 * Oido fino de L.A.N.A: una red neuronal de reconocimiento de hablante (CAM++ de 3D-Speaker,
 * entrenada con VoxCeleb) que convierte una frase en un vector que resume la voz de quien habla.
 * Funciona en el propio movil con sherpa-onnx (Apache 2.0), sin red.
 */
public final class VozNeuronal {

    public static final String MODELO = "voz-campplus.onnx";
    private final SpeakerEmbeddingExtractor red;
    public final int dim;

    public VozNeuronal(String rutaModelo, int hilos) {
        SpeakerEmbeddingExtractorConfig c = SpeakerEmbeddingExtractorConfig.builder()
                .setModel(rutaModelo).setNumThreads(hilos).setDebug(false).setProvider("cpu").build();
        red = new SpeakerEmbeddingExtractor(c);
        dim = red.getDim();
    }

    /** Vector de voz (normalizado) de x[ini, ini+n) a 16 kHz, o null si es demasiado corto. */
    public synchronized float[] vector(short[] x, int ini, int n) {
        if (n < Huella.TASA / 4) return null;
        float[] f = new float[n];
        for (int i = 0; i < n; i++) f[i] = x[ini + i] / 32768f;
        OnlineStream s = red.createStream();
        try {
            s.acceptWaveform(f, Huella.TASA);
            s.inputFinished();
            if (!red.isReady(s)) return null;
            float[] e = red.compute(s);
            return normaliza(e);
        } finally {
            s.release();
        }
    }

    public synchronized void cierra() {
        red.release();
    }

    static float[] normaliza(float[] e) {
        double s = 0;
        for (float v : e) s += v * v;
        s = Math.sqrt(s);
        if (s > 0) for (int i = 0; i < e.length; i++) e[i] /= s;
        return e;
    }

    public static double coseno(float[] a, float[] b) {
        double s = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length && i < b.length; i++) {
            s += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : s / Math.sqrt(na * nb);
    }
}
