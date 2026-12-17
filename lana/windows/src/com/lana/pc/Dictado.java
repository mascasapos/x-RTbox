package com.lana.pc;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;

/**
 * Voz a texto en el propio PC, sin internet y gratis: NVIDIA Canary 180M Flash (ingles, castellano, aleman y frances)
 * con sherpa-onnx. El modelo (unos 200 MB) se descarga una vez, cuando le das el acceso.
 */
public final class Dictado {

    public static final String NOMBRE = "sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8";
    public static final String URL_MODELO = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + NOMBRE + ".tar.bz2";
    /** El mismo modelo en un .zip (se abre con Java, sin depender del tar de Windows), publicado junto a L.A.N.A para Windows. */
    public static final String URL_ZIP = "https://github.com/mascasapos/x-RTbox/releases/download/lana-windows/voz-a-texto-canary.zip";

    public interface Progreso {
        void va(long hecho, long total, String que);
    }

    private OfflineRecognizer rec;
    private final String idioma;

    public Dictado() {
        this("es");
    }

    /** idioma: es, en, de o fr. */
    public Dictado(String idioma) {
        this.idioma = idioma;
    }

    public static File carpeta() {
        return new File(new File(Sistema.datos(), "modelos"), NOMBRE);
    }

    public static boolean listo() {
        File d = carpeta();
        return new File(d, "encoder.int8.onnx").exists() && new File(d, "decoder.int8.onnx").exists() && new File(d, "tokens.txt").exists();
    }

    public synchronized void carga() {
        if (rec != null) return;
        File d = carpeta();
        OfflineCanaryModelConfig canary = OfflineCanaryModelConfig.builder()
                .setEncoder(new File(d, "encoder.int8.onnx").getAbsolutePath())
                .setDecoder(new File(d, "decoder.int8.onnx").getAbsolutePath())
                .setSrcLang(idioma).setTgtLang(idioma).setUsePnc(true).build();
        OfflineModelConfig modelo = OfflineModelConfig.builder().setCanary(canary).setTokens(new File(d, "tokens.txt").getAbsolutePath())
                .setNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2))).setDebug(false).build();
        OfflineRecognizerConfig cfg = OfflineRecognizerConfig.builder().setOfflineModelConfig(modelo)
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(16000).setFeatureDim(128).build())
                .setDecodingMethod("greedy_search").build();
        rec = new OfflineRecognizer(cfg);
    }

    /** Lo que se dice en pcm[ini, ini+n) a 16 kHz. */
    public synchronized String texto(short[] pcm, int ini, int n) {
        carga();
        float[] f = new float[n];
        for (int i = 0; i < n; i++) f[i] = pcm[ini + i] / 32768f;
        OfflineStream s = rec.createStream();
        try {
            s.acceptWaveform(f, 16000);
            rec.decode(s);
            return rec.getResult(s).getText().trim();
        } finally {
            s.release();
        }
    }

    /** Descarga e instala el modelo: primero el .zip; si no esta, el original de sherpa-onnx (.tar.bz2, con el tar de Windows). */
    public static void descarga(Progreso p) throws IOException {
        File modelos = new File(Sistema.datos(), "modelos");
        //noinspection ResultOfMethodCallIgnored
        modelos.mkdirs();
        File zip = new File(modelos, "voz-a-texto.zip.part");
        try {
            baja(URL_ZIP, zip, p);
            instalaZip(zip, p);
            return;
        } catch (IOException e) {
            Registro.anota("modelo en zip: " + e.getMessage() + "; pruebo el original");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
        }
        File tar = new File(modelos, NOMBRE + ".tar.bz2.part");
        try {
            long n = baja(URL_MODELO, tar, p);
            p.va(n, n, "descomprimiendo");
            int r = Sistema.ejecuta(Arrays.asList(Sistema.WINDOWS ? System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\tar.exe" : "tar",
                    "-xjf", tar.getAbsolutePath(), "-C", modelos.getAbsolutePath()), modelos, 900);
            if (r != 0 || !listo()) throw new IOException("No he podido descomprimir el modelo (tar " + r + ").");
            p.va(n, n, "listo");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tar.delete();
        }
    }

    private static long baja(String url, File destino, Progreso p) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "LANA-Windows");
        int st = c.getResponseCode();
        for (int i = 0; i < 5 && st >= 300 && st < 400; i++) {      // redirecciones a otro dominio
            String a = c.getHeaderField("Location");
            c = (HttpURLConnection) new URL(new URL(url), a).openConnection();
            c.setRequestProperty("User-Agent", "LANA-Windows");
            st = c.getResponseCode();
        }
        if (st != 200) throw new IOException("No puedo descargar el modelo (" + st + ").");
        long total = c.getContentLengthLong(), hecho = 0;
        try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(destino)) {
            byte[] b = new byte[1 << 16];
            long ultimo = 0;
            for (int k; (k = in.read(b)) > 0; ) {
                o.write(b, 0, k);
                hecho += k;
                if (hecho - ultimo > (1 << 20)) {
                    ultimo = hecho;
                    p.va(hecho, total, "descargando");
                }
            }
        }
        if (total > 0 && hecho != total) throw new IOException("La descarga se ha cortado.");
        return hecho;
    }

    /** Instala el modelo desde un .zip (encoder, decoder, tokens; en la raiz o en una carpeta). */
    public static void instalaZip(File zip, Progreso p) throws IOException {
        File d = carpeta();
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        long n = zip.length();
        p.va(n, n, "descomprimiendo");
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(zip)))) {
            byte[] b = new byte[1 << 16];
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String nombre = e.getName().replace('\\', '/');
                String base = nombre.substring(nombre.lastIndexOf('/') + 1);
                boolean prueba = nombre.contains("test_wavs/");
                if (base.isEmpty() || base.contains("..") || !(base.endsWith(".onnx") || base.equals("tokens.txt") || (prueba && base.endsWith(".wav")))) continue;
                File f = prueba ? new File(new File(d, "test_wavs"), base) : new File(d, base);
                //noinspection ResultOfMethodCallIgnored
                f.getParentFile().mkdirs();
                File parte = new File(f.getPath() + ".part");
                try (OutputStream o = new FileOutputStream(parte)) {
                    for (int k; (k = z.read(b)) > 0; ) o.write(b, 0, k);
                }
                java.nio.file.Files.move(parte.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        if (!listo()) throw new IOException("El .zip no trae el modelo completo.");
        p.va(n, n, "listo");
    }

    public synchronized void cierra() {
        if (rec != null) rec.release();
        rec = null;
    }
}
