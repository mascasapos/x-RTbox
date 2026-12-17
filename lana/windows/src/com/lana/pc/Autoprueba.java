package com.lana.pc;

import com.lana.asistente.Huella;
import com.lana.asistente.Local;
import com.lana.asistente.Ordenes;
import com.lana.asistente.VozNeuronal;

import javax.swing.SwingUtilities;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Prueba de L.A.N.A en un Windows de verdad (la compilacion): la caja de claves con DPAPI, las fechas en espanol,
 * el cerebro sin IA, la voz de Windows, el oido neuronal (sherpa-onnx), la voz a texto (Canary) y el registro de voz
 * de principio a fin en la ventana, con capturas.
 *
 *   LANA.exe --autoprueba informe.txt carpeta-de-voces carpeta-de-datos [carpeta-de-capturas]
 */
final class Autoprueba {

    private static PrintWriter inf;
    private static File zipModelo;
    private static int fallos;

    private static void ok(String s) {
        inf.println("OK    " + s);
        inf.flush();
    }

    private static void mal(String s) {
        inf.println("FALLO " + s);
        inf.flush();
        fallos++;
    }

    private static void info(String s) {
        inf.println("INFO  " + s);
        inf.flush();
    }

    private static void comprueba(boolean b, String s) {
        if (b) ok(s);
        else mal(s);
    }

    /** Lee un WAV de 16 kHz y lo deja como en una casa: un poco de ruido, silencio antes y despues. */
    static short[] voz(File f, double ruido, long semilla) throws Exception {
        short[] x = OidoPC.leeWav(f);
        int antes = 16000 * 35 / 100, despues = 16000 * 9 / 10;
        short[] y = new short[antes + x.length + despues];
        Random r = new Random(semilla);
        double rosa = 0;
        for (int i = 0; i < y.length; i++) {
            rosa = 0.97 * rosa + r.nextGaussian();
            double v = rosa * ruido * 32768 * 0.25 + (i >= antes && i < antes + x.length ? x[i - antes] : 0);
            y[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
        }
        return y;
    }

    static void escribeWav(short[] x, File f) throws Exception {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + x.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + x.length * 2).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
                .putInt(16).putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(x.length * 2);
        for (short s : x) b.putShort(s);
        java.nio.file.Files.write(f.toPath(), b.array());
    }

    static int ejecuta(String[] a) throws Exception {
        File informe = new File(a.length > 1 ? a[1] : "autoprueba.txt");
        File voces = a.length > 2 ? new File(a[2]) : null;
        File datos = a.length > 3 ? new File(a[3]) : java.nio.file.Files.createTempDirectory("lana-prueba").toFile();
        File capturas = a.length > 4 ? new File(a[4]) : new File(informe.getAbsoluteFile().getParentFile(), "capturas-prueba");
        zipModelo = a.length > 5 ? new File(a[5]) : null;
        System.setProperty("lana.datos", datos.getAbsolutePath());
        //noinspection ResultOfMethodCallIgnored
        capturas.mkdirs();
        inf = new PrintWriter(informe, StandardCharsets.UTF_8);
        try {
            todo(voces, capturas);
        } catch (Throwable e) {
            mal("excepción: " + e);
            e.printStackTrace(inf);
        }
        inf.println(fallos == 0 ? "RESULTADO: TODO BIEN" : "RESULTADO: " + fallos + " FALLOS");
        inf.close();
        return fallos == 0 ? 0 : 1;
    }

    private static void todo(File voces, File capturas) throws Exception {
        info("Java " + System.getProperty("java.version") + " · " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " · " + System.getProperty("os.arch") + " · programa " + Lana.programa());
        info("datos en " + Sistema.datos());

        // ---- fechas en espanol (jdk.localedata dentro del programa)
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 17, 10, 36);
        String fecha = new SimpleDateFormat("EEEE d 'de' MMMM", Sistema.ES).format(cal.getTime());
        comprueba(fecha.equals("jueves 17 de diciembre"), "fecha en español: " + fecha);

        // ---- caja de claves
        Caja.pon("prueba", "gsk_ñandú-暴-" + 12345);
        Caja.olvida();
        String vuelta = Caja.saca("prueba");
        comprueba(("gsk_ñandú-暴-" + 12345).equals(vuelta), "caja de claves: guarda y vuelve a leer (protegida por Windows: " + Caja.protegida() + ")");
        if (Sistema.WINDOWS) comprueba(Caja.protegida(), "caja de claves protegida con DPAPI");
        StringBuilder grande = new StringBuilder();
        for (int i = 0; i < 20000; i++) grande.append((char) ('a' + i % 26));
        Caja.pon("grande", grande.toString());
        Caja.olvida();
        comprueba(grande.toString().equals(Caja.saca("grande")), "caja de claves: datos grandes (huella de voz, 20 KB)");

        // ---- cerebro sin IA y herramientas del PC
        Centro c = new Centro();
        c.prueba = "autoprueba";
        Local.Plan p = c.local.entiende("Lana, ¿qué hora es?", cx(c));
        comprueba(p != null && p.texto != null && (p.texto.startsWith("Son las") || p.texto.startsWith("Es la")), "sin IA: «¿qué hora es?» → " + (p == null ? null : p.texto));
        p = c.local.entiende("pon una alarma a las 7 y media", cx(c));
        String r = p != null && p.herramienta != null ? c.herramientas.ejecuta(p.herramienta, p.entrada) : null;
        comprueba(r != null && r.startsWith("Alarma puesta a las 07:30"), "sin IA: alarma → " + r);
        p = c.local.entiende("¿quién eres?", cx(c));
        comprueba(p != null && p.texto != null && p.texto.contains("el PC"), "sin IA: se presenta en el PC → " + (p == null ? null : p.texto));
        p = c.local.entiende("explícame por qué el cielo es azul", cx(c));
        comprueba(p == null || Local.Plan.CEREBRO.equals(p.tipo), "sin IA: lo complicado va a un cerebro (Groq)");
        p = c.local.entiende("enciende la linterna", cx(c));
        r = p != null && p.herramienta != null ? c.herramientas.ejecuta(p.herramienta, p.entrada) : null;
        comprueba(r != null && r.contains("PC"), "herramienta del móvil en el PC → " + r);
        String est = HerramientasPC.estado();
        comprueba(est.contains("2026") || est.contains("202"), "estado del PC: " + est);
        if (Sistema.WINDOWS) {
            String apps = Sistema.powershell("(Get-StartApps | Measure-Object).Count", 60);
            info("apps del menú Inicio: " + apps);
            String vol = HerramientasPC.volumen(37);
            info("volumen: " + vol + " → ahora " + Sistema.powershell(HerramientasPC.AUDIO + "\n[math]::Round([Audio]::Volume * 100)", 60));
            info("brillo del portátil: " + Sistema.brillo());
        }

        // ---- voz de Windows
        long t0 = System.currentTimeMillis();
        while (!c.voz.lista() && System.currentTimeMillis() - t0 < 20000) Capturas.espera(200);
        if (Sistema.WINDOWS) {
            String voces2 = Sistema.powershell("Add-Type -AssemblyName System.Speech\n(New-Object System.Speech.Synthesis.SpeechSynthesizer).GetInstalledVoices() | "
                    + "ForEach-Object { $_.VoiceInfo.Name + ' (' + $_.VoiceInfo.Culture.Name + ')' }", 60);
            info("voces de Windows: " + (voces2 == null ? "?" : voces2.replace("\r", "").replace("\n", ", ")));
        }
        info("voz de L.A.N.A: " + (c.voz.lista() ? c.voz.voz() : "no arranca (¿sin tarjeta de sonido?)"));

        // ---- oido neuronal
        c.cargaRed();
        comprueba(c.red != null && c.red.dim == 512, "oído neuronal (sherpa-onnx + CAM++): " + (c.red == null ? "no carga" : "vector de " + c.red.dim));

        // ---- voz a texto
        if (zipModelo != null && zipModelo.exists() && !Dictado.listo()) {
            long t1 = System.currentTimeMillis();
            try {
                Dictado.instalaZip(zipModelo, (h, tt, q) -> {
                });
                comprueba(Dictado.listo(), "voz a texto: instalada desde el .zip (" + (System.currentTimeMillis() - t1) / 1000 + " s)");
            } catch (Exception e) {
                mal("voz a texto desde el .zip: " + e);
            }
        }
        if (Sistema.WINDOWS) info("tar de Windows: " + Sistema.powershell("& \"$env:SystemRoot\\System32\\tar.exe\" --version", 30));
        if (Dictado.listo()) {
            File ej = new File(Dictado.carpeta(), "test_wavs/en.wav");
            if (ej.exists()) {
                Centro.preparaLibrerias();
                Dictado d = new Dictado("en");
                short[] x = OidoPC.leeWav(ej);
                long t1 = System.currentTimeMillis();
                String tx = d.texto(x, 0, x.length);
                comprueba(tx != null && tx.trim().length() > 5, "voz a texto (Canary, inglés, " + (System.currentTimeMillis() - t1) + " ms): " + tx);
                d.cierra();
            }
            File es = voces == null ? null : new File(voces, "es-pru.wav");
            if (es != null && es.exists()) {
                short[] x = voz(es, 0.004, 3);
                String tx = c.transcribe(x, 0, x.length);
                info("voz a texto en español (voz de Windows): «" + tx + "»");
                Local.Plan pp = tx == null ? null : c.local.entiende(tx, cx(c));
                info("y L.A.N.A lo entiende como: " + pp);
            }
        } else info("sin modelo de voz a texto (se descarga al concederlo)");

        // ---- huella de voz con voces de Windows
        if (voces != null && new File(voces, "dueno-reg1.wav").exists()) {
            List<Huella.Frase> fs = new ArrayList<>();
            List<float[]> vs = new ArrayList<>();
            for (int i = 1; i <= Ordenes.FRASES.length; i++) {
                short[] x = voz(new File(voces, "dueno-reg" + i + ".wav"), 0.003, i);
                Huella.Frase f = Huella.analiza(x, x.length);
                String pr = Huella.problema(f, true);
                if (pr != null) info("frase " + i + " de registro: " + pr);
                fs.add(f);
                vs.add(c.vector(x, f));
            }
            Huella.Perfil perfil = Huella.crea(fs, vs);
            info(String.format(Locale.ROOT, "perfil: %d frases, red %s (%.2f-%.2f)", perfil.registradas, perfil.usaRed(), perfil.redMin, perfil.redMedia));
            for (String q : new String[]{"dueno", "intruso"}) {
                File w = new File(voces, q + "-pru.wav");
                if (!w.exists()) continue;
                short[] x = voz(w, 0.008, 99);
                Huella.Frase f = Huella.analiza(x, x.length);
                Huella.Veredicto ver = Huella.comprueba(perfil, f, c.vector(x, f), 1);
                comprueba(ver.eres == q.equals("dueno"), "huella: " + q + " → " + ver);
            }
            // ---- y de principio a fin en la ventana, con el oido leyendo los ficheros
            ventana(c, voces, capturas);
        } else info("sin voces de prueba");
        c.cierra();
    }

    private static void ventana(Centro c0, File voces, File capturas) throws Exception {
        Tema.aplica();
        Centro c = c0;
        c.prueba = "registro";
        c.aj.pon("microfono", true).pon("voz", false).pon("brillo", false);
        c.borraPerfil();
        Ventana[] vv = new Ventana[1];
        Capturas.en(() -> {
            vv[0] = new Ventana(c);
            vv[0].setSize(470, 780);
            vv[0].setLocation(30, 20);
            vv[0].setVisible(true);
        });
        Ventana v = vv[0];
        Lana.centro = c;
        Lana.ventana = v;
        File copia = new File(Sistema.datos(), "voces");
        //noinspection ResultOfMethodCallIgnored
        copia.mkdirs();
        for (int i = 1; i <= Ordenes.FRASES.length; i++) {
            File f = new File(copia, "reg" + i + ".wav");
            escribeWav(voz(new File(voces, "dueno-reg" + i + ".wav"), 0.003, i), f);
            c.oido.pruebas.add(f);
        }
        Capturas.en(v::iniciaRegistro);
        Capturas.espera(5000);
        Capturas.guarda(Capturas.pinta(v.getRootPane()), new File(capturas, "prueba-registro.png"));
        long t0 = System.currentTimeMillis();
        while (c.perfil() == null && System.currentTimeMillis() - t0 < 120000) Capturas.espera(500);
        comprueba(c.perfil() != null, "ventana: registro de voz completo (" + (System.currentTimeMillis() - t0) / 1000 + " s)");
        Capturas.espera(800);
        Capturas.guarda(Capturas.pinta(v.getRootPane()), new File(capturas, "prueba-registrada.png"));
        for (String q : new String[]{"dueno", "intruso"}) {
            File f = new File(copia, q + ".wav");
            escribeWav(voz(new File(voces, q + "-pru.wav"), 0.008, 77), f);
            c.oido.pruebas.add(f);
            Capturas.espera(1500);
            Capturas.en(() -> {
                v.limpiaEscena();
                v.microfono();
            });
            String dice = "";
            t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 60000) {
                Capturas.espera(500);
                String[] d = new String[1];
                Capturas.en(() -> d[0] = v.lanaDice());
                dice = d[0];
                if (dice.startsWith("Voz reconocida") || dice.startsWith("No reconozco") || dice.startsWith("Te he oído")) break;
            }
            Capturas.guarda(Capturas.pinta(v.getRootPane()), new File(capturas, "prueba-" + q + ".png"));
            comprueba(q.equals("dueno") ? dice.startsWith("Voz reconocida") : dice.startsWith("No reconozco"), "ventana: " + q + " → «" + dice + "»");
        }
        Capturas.en(() -> {
            v.dispose();
        });
    }

    private static Local.Contexto cx(Centro c) {
        return new Local.Contexto() {
            @Override
            public long ahora() {
                return System.currentTimeMillis();
            }

            @Override
            public String nombre() {
                return "";
            }

            @Override
            public boolean mensajeDe(String chat) {
                return false;
            }

            @Override
            public List<String> notas() {
                return new ArrayList<>();
            }

            @Override
            public boolean ultimaFueIA() {
                return false;
            }
        };
    }

    static void nada() {
        SwingUtilities.isEventDispatchThread();
    }
}
