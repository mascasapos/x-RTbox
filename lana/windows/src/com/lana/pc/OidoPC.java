package com.lana.pc;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.Random;

/**
 * El oido de L.A.N.A en el PC: graba del microfono a 16 kHz hasta que callas (la misma deteccion de voz que en el movil).
 * En las pruebas puede leer ficheros WAV en vez del microfono.
 */
public final class OidoPC {

    static final int TASA = 16000, TROZO = 320;

    public interface Oyente {
        void nivel(float n);

        void empieza();

        void frase(short[] pcm, int n);

        void nada(String porque);
    }

    interface Fuente {
        boolean abre();

        int lee(short[] b, int n);

        void cierra();
    }

    private volatile Thread hilo;
    private volatile boolean parar, cancelar;
    public final ArrayDeque<File> pruebas = new ArrayDeque<>();
    private volatile String error;

    public boolean escuchando() {
        return hilo != null;
    }

    public void para() {
        parar = true;
    }

    public void cancela() {
        cancelar = true;
        parar = true;
    }

    /** ¿Hay algun microfono? */
    public static boolean hayMicrofono() {
        try {
            return AudioSystem.isLineSupported(new DataLine.Info(TargetDataLine.class, formato()));
        } catch (Exception e) {
            return false;
        }
    }

    static AudioFormat formato() {
        return new AudioFormat(TASA, 16, 1, true, false);
    }

    public void escucha(int maxMs, Oyente o) {
        cancela();
        Thread viejo = hilo;
        if (viejo != null) try {
            viejo.join(600);
        } catch (InterruptedException e) {
            // sigue
        }
        parar = false;
        cancelar = false;
        final Fuente f;
        synchronized (pruebas) {
            f = pruebas.isEmpty() ? new Microfono() : new Fichero(pruebas.poll());
        }
        Thread t = new Thread(() -> {
            try {
                graba(f, maxMs, o);
            } catch (Throwable e) {
                if (!cancelar) o.nada("No he podido escucharte.");
            } finally {
                f.cierra();
                hilo = null;
            }
        }, "lana-oido");
        hilo = t;
        t.start();
    }

    private void graba(Fuente f, int maxMs, Oyente o) {
        if (!f.abre()) {
            o.nada(error != null ? error : "No encuentro ningún micrófono.");
            return;
        }
        short[] buf = new short[TASA * (maxMs / 1000 + 3)];
        short[] t = new short[TROZO];
        int n = 0, trozos = 0, seguidos = 0, silencio = 0, inicio = -1;
        long ceros = 0, total = 0;
        double suelo = 0;
        final int arranque = 10, esperaVoz = 7000 / 20, finSilencio = 900 / 20, preRollo = 300 / 20;
        while (!cancelar) {
            int k = f.lee(t, TROZO);
            if (k < 0) break;
            if (k == 0) continue;
            if (n + k > buf.length) break;
            System.arraycopy(t, 0, buf, n, k);
            n += k;
            double s = 0;
            for (int i = 0; i < k; i++) {
                s += (double) t[i] * t[i];
                if (t[i] == 0) ceros++;
            }
            total += k;
            double e = 10 * Math.log10(s / k / (32768.0 * 32768.0) + 1e-12);
            trozos++;
            if (trozos <= arranque) suelo = trozos == 1 ? e : Math.min(suelo, e);
            else if (inicio < 0) {
                if (e < suelo) suelo = e;
                else suelo += 0.02 * (e - suelo);
            }
            o.nivel((float) Math.max(0, Math.min(1, (e - suelo) / 40.0)));
            if (trozos <= arranque) continue;
            if (inicio < 0) {
                if (e > Math.max(suelo + 11, -58)) seguidos++;
                else seguidos = 0;
                if (seguidos >= 4) {
                    inicio = Math.max(0, trozos - seguidos - preRollo) * TROZO;
                    o.empieza();
                } else if (trozos > esperaVoz || parar) {
                    if (!parar && total > 0 && ceros > total * 0.98)
                        o.nada("El micrófono no da sonido: mira en Configuración de Windows > Privacidad > Micrófono que las aplicaciones de escritorio puedan usarlo.");
                    else o.nada(parar ? "" : "No te he oído.");
                    return;
                }
            } else {
                if (e < suelo + 7) silencio++;
                else silencio = 0;
                if (silencio >= finSilencio || parar || n - inicio >= maxMs * (TASA / 1000)) break;
            }
        }
        if (cancelar) return;
        if (inicio < 0) {
            o.nada("No te he oído.");
            return;
        }
        short[] frase = new short[n - inicio];
        System.arraycopy(buf, inicio, frase, 0, frase.length);
        o.frase(frase, frase.length);
    }

    private final class Microfono implements Fuente {
        TargetDataLine linea;
        byte[] b = new byte[TROZO * 2];

        @Override
        public boolean abre() {
            try {
                linea = (TargetDataLine) AudioSystem.getLine(new DataLine.Info(TargetDataLine.class, formato()));
                linea.open(formato(), TASA);
                linea.start();
                return true;
            } catch (Exception e) {
                error = "No puedo abrir el micrófono (" + e.getMessage() + ").";
                return false;
            }
        }

        @Override
        public int lee(short[] s, int n) {
            int k = linea.read(b, 0, n * 2);
            if (k <= 0) return k < 0 ? -1 : 0;
            for (int i = 0; i < k / 2; i++) s[i] = (short) ((b[2 * i] & 255) | (b[2 * i + 1] << 8));
            return k / 2;
        }

        @Override
        public void cierra() {
            if (linea == null) return;
            linea.stop();
            linea.close();
        }
    }

    /** Pruebas: 0,4 s de ruido flojo, el WAV y ruido flojo hasta que se cierre, a 4x la velocidad real. */
    static final class Fichero implements Fuente {
        final File f;
        short[] x;
        int pos = -TASA * 4 / 10, fin;
        final Random r = new Random(7);

        Fichero(File f) {
            this.f = f;
        }

        @Override
        public boolean abre() {
            try {
                x = leeWav(f);
                fin = x.length + TASA * 3;
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public int lee(short[] b, int n) {
            if (pos >= fin) return -1;
            for (int i = 0; i < n; i++, pos++) b[i] = pos >= 0 && pos < x.length ? x[pos] : (short) (r.nextGaussian() * 12);
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                return -1;
            }
            return n;
        }

        @Override
        public void cierra() {
        }
    }

    public static short[] leeWav(File f) throws Exception {
        try (RandomAccessFile a = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) a.length()];
            a.readFully(b);
            int p = 12;
            while (p + 8 <= b.length) {
                String id = new String(b, p, 4, "US-ASCII");
                int tam = (b[p + 4] & 255) | (b[p + 5] & 255) << 8 | (b[p + 6] & 255) << 16 | (b[p + 7] & 255) << 24;
                if (id.equals("data")) {
                    int m = Math.min(tam, b.length - p - 8) / 2;
                    short[] x = new short[m];
                    for (int i = 0; i < m; i++) x[i] = (short) ((b[p + 8 + 2 * i] & 255) | b[p + 9 + 2 * i] << 8);
                    return x;
                }
                p += 8 + tam + (tam & 1);
            }
        }
        throw new IllegalArgumentException("WAV sin datos");
    }
}
