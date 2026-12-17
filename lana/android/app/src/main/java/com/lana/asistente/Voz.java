package com.lana.asistente;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Locale;

/** Oir (reconocimiento de voz del movil) y hablar (lectura en voz alta), frase a frase. */
public class Voz {

    public interface Oyente {
        void oyendo(String parcial);

        void oido(String frase);

        void sinOir(String porque);

        void hablando(boolean si);
    }

    private final Context ctx;
    private final Oyente oyente;
    private SpeechRecognizer rec;
    private TextToSpeech tts;
    private boolean ttsListo = false;
    private final StringBuilder pendiente = new StringBuilder();
    private int pendientes = 0;
    private int n = 0;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable alCallar;

    public Voz(Context c, Oyente o) {
        ctx = c;
        oyente = o;
        tts = new TextToSpeech(c, st -> {
            if (st != TextToSpeech.SUCCESS) return;
            int r = tts.setLanguage(new Locale("es", "ES"));
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(new Locale("es"));
            tts.setSpeechRate(1.05f);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String id) {
                    oyente.hablando(true);
                }

                @Override
                public void onDone(String id) {
                    synchronized (Voz.this) {
                        pendientes = Math.max(0, pendientes - 1);
                        if (pendientes == 0) {
                            oyente.hablando(false);
                            avisaCallada();
                        }
                    }
                }

                @Override
                public void onError(String id) {
                    onDone(id);
                }
            });
            ttsListo = true;
        });
    }

    public boolean puedeOir() {
        return SpeechRecognizer.isRecognitionAvailable(ctx);
    }

    // ---------------- oir ----------------
    public void escucha() {
        calla();
        if (rec == null) {
            rec = SpeechRecognizer.createSpeechRecognizer(ctx);
            rec.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle b) {
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float v) {
                }

                @Override
                public void onBufferReceived(byte[] b) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int e) {
                    String m;
                    switch (e) {
                        case SpeechRecognizer.ERROR_NO_MATCH:
                        case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: m = "No te he oído."; break;
                        case SpeechRecognizer.ERROR_NETWORK:
                        case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: m = "Sin conexión para entenderte."; break;
                        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: m = "Me falta el acceso al micrófono."; break;
                        case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: m = "El reconocimiento de voz está ocupado; prueba otra vez."; break;
                        default: m = "No he podido escucharte (" + e + ").";
                    }
                    oyente.sinOir(m);
                }

                @Override
                public void onResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r == null || r.isEmpty() || r.get(0).trim().isEmpty()) oyente.sinOir("No te he oído.");
                    else oyente.oido(r.get(0).trim());
                }

                @Override
                public void onPartialResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty()) oyente.oyendo(r.get(0));
                }

                @Override
                public void onEvent(int t, Bundle b) {
                }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        rec.startListening(i);
    }

    public void dejaDeOir() {
        if (rec != null) rec.cancel();
    }

    // ---------------- hablar ----------------
    /** Va recibiendo la respuesta a trozos y dice cada frase en cuanto se completa. */
    public synchronized void trozo(String t) {
        pendiente.append(t);
        int corte = -1;
        for (int i = 0; i < pendiente.length() - 1; i++) {
            char c = pendiente.charAt(i), s = pendiente.charAt(i + 1);
            if ((c == '.' || c == '!' || c == '?' || c == ':' || c == ';' || c == '\n') && (s == ' ' || s == '\n')) corte = i + 1;
        }
        if (corte > 0 && corte >= 2) {
            di(pendiente.substring(0, corte));
            pendiente.delete(0, corte);
        }
    }

    public synchronized void termina() {
        if (pendiente.length() > 0) di(pendiente.toString());
        pendiente.setLength(0);
    }

    /** Dice una frase entera. */
    public synchronized void dice(String frase) {
        di(frase);
    }

    /** Ejecuta r (en el hilo principal) cuando acabe de hablar; si no habla, enseguida. Nunca espera mas de lo razonable. */
    public synchronized void alCallar(Runnable r, int caracteres) {
        alCallar = r;
        if (pendientes == 0 || !ttsListo) {
            avisaCallada();
            return;
        }
        ui.postDelayed(() -> {
            synchronized (Voz.this) {
                if (alCallar == r) avisaCallada();
            }
        }, 2500 + 80L * caracteres);
    }

    private void avisaCallada() {
        Runnable r = alCallar;
        alCallar = null;
        if (r != null) ui.postDelayed(r, 250);   // un respiro para que el altavoz no se cuele en el microfono
    }

    public synchronized boolean habla() {
        return pendientes > 0;
    }

    private void di(String frase) {
        String f = frase.replaceAll("[*_#`>|]", " ").replaceAll("https?://\\S+", "").trim();
        if (f.isEmpty() || !ttsListo) return;
        pendientes++;
        tts.speak(f, TextToSpeech.QUEUE_ADD, null, "lana" + (n++));
    }

    public synchronized void calla() {
        alCallar = null;
        pendiente.setLength(0);
        if (tts != null && ttsListo) tts.stop();
        if (pendientes > 0) {
            pendientes = 0;
            oyente.hablando(false);
        }
    }

    public void cierra() {
        if (rec != null) rec.destroy();
        if (tts != null) tts.shutdown();
    }
}
