package com.lana.asistente;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Random;

/**
 * El oido de L.A.N.A. El microfono es suyo: graba la frase entera (hasta que callas) a 16 kHz,
 * para poder comprobar de quien es la voz, y despues se la pasa al reconocimiento de voz del movil
 * para tenerla en texto (Android 13 o superior: RecognizerIntent.EXTRA_AUDIO_SOURCE).
 */
public class Oido {

    static final String TAG = "LANA-oido";
    static final int TASA = Huella.TASA, TROZO = 320;   // 20 ms

    /** De donde sale el sonido: el microfono, o ficheros en las pruebas. */
    public interface Fuente {
        boolean abre();

        /** Lee hasta n muestras; -1 si se acabo. */
        int lee(short[] b, int n);

        void cierra();
    }

    public interface Oyente {
        /** 0..1, unas 50 veces por segundo (hilo del oido). */
        void nivel(float n);

        /** Ha empezado a oir voz. */
        void empieza();

        /** Frase terminada: muestras [0, n) (hilo del oido). */
        void frase(short[] pcm, int n);

        /** No hubo voz o no se pudo abrir el microfono. */
        void nada(String porque);
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Thread hilo;
    private volatile boolean parar, cancelar;
    /** Ficheros de prueba (cada escucha usa el siguiente); vacia = microfono. */
    public final ArrayDeque<File> pruebas = new ArrayDeque<>();

    public Oido(Context c) {
        ctx = c.getApplicationContext();
    }

    public boolean escuchando() {
        return hilo != null;
    }

    /** Termina la frase ya (como si hubieras callado). */
    public void para() {
        parar = true;
    }

    /** Corta sin avisar. */
    public void cancela() {
        cancelar = true;
        parar = true;
    }

    // =====================================================================
    //  Grabar una frase
    // =====================================================================
    public void escucha(int maxMs, Oyente o) {
        cancela();
        Thread viejo = hilo;
        if (viejo != null) try {
            viejo.join(500);
        } catch (InterruptedException e) {
            // sigue
        }
        parar = false;
        cancelar = false;
        final Fuente f = pruebas.isEmpty() ? new Microfono() : new Fichero(pruebas.poll());
        Thread t = new Thread(() -> {
            try {
                graba(f, maxMs, o);
            } catch (Throwable e) {
                Log.e(TAG, "fallo grabando", e);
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
            o.nada("No puedo abrir el micrófono.");
            return;
        }
        short[] buf = new short[TASA * (maxMs / 1000 + 3)];
        short[] t = new short[TROZO];
        int n = 0, trozos = 0, seguidos = 0, silencio = 0, inicio = -1;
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
            for (int i = 0; i < k; i++) s += (double) t[i] * t[i];
            double e = 10 * Math.log10(s / k / (32768.0 * 32768.0) + 1e-12);
            trozos++;
            if (trozos <= arranque) {
                suelo = trozos == 1 ? e : Math.min(suelo, e);
            } else if (inicio < 0) {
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
                    o.nada(parar ? "" : "No te he oído.");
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

    /** El microfono del movil, sin el procesado de llamadas (VOICE_RECOGNITION). */
    private static class Microfono implements Fuente {
        AudioRecord rec;

        @SuppressLint("MissingPermission")
        @Override
        public boolean abre() {
            try {
                int min = AudioRecord.getMinBufferSize(TASA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, TASA, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, TASA));
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) return false;
                rec.startRecording();
                return rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
            } catch (RuntimeException e) {
                Log.e(TAG, "microfono", e);
                return false;
            }
        }

        @Override
        public int lee(short[] b, int n) {
            int k = rec.read(b, 0, n);
            return k < 0 ? -1 : k;
        }

        @Override
        public void cierra() {
            if (rec == null) return;
            try {
                rec.stop();
            } catch (RuntimeException e) {
                // ya estaba parado
            }
            rec.release();
            rec = null;
        }
    }

    /** Para las pruebas: 0,4 s de ruido flojo, el fichero WAV (16 kHz mono) y ruido flojo hasta que se cierre. */
    static class Fichero implements Fuente {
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
            } catch (IOException e) {
                Log.e(TAG, "no leo " + f, e);
                return false;
            }
        }

        @Override
        public int lee(short[] b, int n) {
            if (pos >= fin) return -1;
            for (int i = 0; i < n; i++, pos++)
                b[i] = pos >= 0 && pos < x.length ? x[pos] : (short) (r.nextGaussian() * 12);
            try {
                Thread.sleep(5);     // a 4x la velocidad real
            } catch (InterruptedException e) {
                return -1;
            }
            return n;
        }

        @Override
        public void cierra() {
        }
    }

    static short[] leeWav(File f) throws IOException {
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
        throw new IOException("WAV sin datos");
    }

    // =====================================================================
    //  Pasar a texto lo grabado (Android 13+)
    // =====================================================================
    public interface Texto {
        void texto(String t);

        /** sinTuberia: este movil no acepta que le pasemos el audio (hay que usar su microfono). */
        void falla(String porque, boolean sinTuberia);
    }

    public static boolean puedeTranscribir(Context c) {
        return Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(c);
    }

    /** Llamar desde el hilo principal. Prueba el reconocimiento del propio movil y, si no, el normal. */
    public void transcribe(short[] pcm, int ini, int n, Texto cb) {
        if (Build.VERSION.SDK_INT < 33) {
            cb.falla("Hace falta Android 13 o superior.", true);
            return;
        }
        ArrayList<Boolean> intentos = new ArrayList<>();
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) intentos.add(true);
        if (SpeechRecognizer.isRecognitionAvailable(ctx)) intentos.add(false);
        if (intentos.isEmpty()) {
            cb.falla("Este móvil no tiene reconocimiento de voz.", false);
            return;
        }
        intento(pcm, ini, n, intentos, 0, cb, false);
    }

    @SuppressLint("NewApi")
    private void intento(short[] pcm, int ini, int n, ArrayList<Boolean> intentos, int i, Texto cb, boolean huboAtasco) {
        if (i >= intentos.size()) {
            cb.falla(huboAtasco ? "Tu móvil no me deja pasarle el audio." : "No te he entendido.", huboAtasco);
            return;
        }
        final boolean enMovil = intentos.get(i);
        final ParcelFileDescriptor[] tubo;
        try {
            tubo = ParcelFileDescriptor.createPipe();
        } catch (IOException e) {
            cb.falla("No he podido preparar el audio.", true);
            return;
        }
        final SpeechRecognizer sr = enMovil ? SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) : SpeechRecognizer.createSpeechRecognizer(ctx);
        final boolean[] hecho = {false};
        final long[] avance = {System.currentTimeMillis()};
        final boolean[] escrito = {false};
        Runnable[] vigila = new Runnable[1];
        final Runnable cierra = () -> {
            ui.removeCallbacks(vigila[0]);
            try {
                sr.destroy();
            } catch (RuntimeException e) {
                // nada
            }
            try {
                tubo[0].close();
            } catch (IOException e) {
                // nada
            }
            try {
                tubo[1].close();
            } catch (IOException e) {
                // nada
            }
        };
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) {
            }

            public void onBeginningOfSpeech() {
            }

            public void onRmsChanged(float v) {
            }

            public void onBufferReceived(byte[] b) {
            }

            public void onEndOfSpeech() {
            }

            public void onPartialResults(Bundle b) {
            }

            public void onEvent(int t, Bundle b) {
            }

            public void onError(int e) {
                if (hecho[0]) return;
                hecho[0] = true;
                // si el audio sigue en el tubo sin leer, es que no lo ha usado: escucho por otro lado
                boolean sinLeer = false;
                try {
                    // (en Android un FileInputStream sobre un descriptor ajeno no lo cierra)
                    sinLeer = new FileInputStream(tubo[0].getFileDescriptor()).available() > 8000;
                } catch (IOException | RuntimeException x) {
                    // no se sabe
                }
                Log.w(TAG, "reconocimiento " + (enMovil ? "del movil" : "normal") + " error " + e + (sinLeer ? " (audio sin leer)" : ""));
                cierra.run();
                boolean otro = sinLeer || e == SpeechRecognizer.ERROR_CLIENT || e == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                        || e == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || e == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                        || e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_AUDIO || e == SpeechRecognizer.ERROR_SERVER
                        || e == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS || e == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT;
                if (otro) intento(pcm, ini, n, intentos, i + 1, cb, huboAtasco || sinLeer);
                else if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                    cb.falla("Sin conexión para entenderte.", false);
                else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) cb.falla("Me falta el acceso al micrófono.", false);
                else cb.falla("No te he entendido.", false);
            }

            public void onResults(Bundle b) {
                if (hecho[0]) return;
                hecho[0] = true;
                cierra.run();
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                String t = r == null || r.isEmpty() ? "" : r.get(0).trim();
                if (t.isEmpty()) cb.falla("No te he entendido.", false);
                else cb.texto(t);
            }
        });
        Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES");
        it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        if (enMovil) it.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, tubo[0]);
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, TASA);
        try {
            sr.startListening(it);
        } catch (RuntimeException e) {
            hecho[0] = true;
            cierra.run();
            intento(pcm, ini, n, intentos, i + 1, cb, huboAtasco);
            return;
        }
        // escribe el audio (y 0,6 s de silencio) en el tubo, sin bloquear la pantalla
        new Thread(() -> {
            try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(tubo[1])) {
                byte[] b = new byte[3200];
                int total = n + TASA * 6 / 10;
                for (int p = 0; p < total && !hecho[0]; ) {
                    int k = Math.min(b.length / 2, total - p);
                    for (int j = 0; j < k; j++) {
                        int idx = p + j;
                        short v = idx < n ? pcm[ini + idx] : 0;
                        b[2 * j] = (byte) v;
                        b[2 * j + 1] = (byte) (v >> 8);
                    }
                    o.write(b, 0, 2 * k);
                    p += k;
                    avance[0] = System.currentTimeMillis();
                }
                escrito[0] = true;
            } catch (IOException e) {
                // se cerro el tubo: ya hay respuesta o se aborto
            }
        }, "lana-tubo").start();
        // si en 5 s no lee nada (o en 12 s no contesta), este reconocimiento no vale: el siguiente
        vigila[0] = new Runnable() {
            @Override
            public void run() {
                if (hecho[0]) return;
                long ahora = System.currentTimeMillis();
                boolean atasco = !escrito[0] && ahora - avance[0] > 5000;
                if (atasco || (escrito[0] && ahora - avance[0] > 12000)) {
                    hecho[0] = true;
                    Log.w(TAG, "reconocimiento " + (enMovil ? "del movil" : "normal") + (atasco ? ": no lee el audio" : ": no contesta"));
                    try {
                        sr.cancel();
                    } catch (RuntimeException e) {
                        // nada
                    }
                    cierra.run();
                    intento(pcm, ini, n, intentos, i + 1, cb, huboAtasco || atasco);
                    return;
                }
                ui.postDelayed(this, 500);
            }
        };
        ui.postDelayed(vigila[0], 500);
    }
}
