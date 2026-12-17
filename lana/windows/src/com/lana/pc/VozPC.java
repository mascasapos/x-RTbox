package com.lana.pc;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * La voz de L.A.N.A en Windows: las voces del sistema (SAPI), en castellano si estan instaladas
 * (Helena, Laura, Pablo...). Un PowerShell abierto que va diciendo frase a frase lo que le llega,
 * asi empieza a hablar mientras la respuesta aun se esta escribiendo.
 */
public final class VozPC {

    public interface Oyente {
        void hablando(boolean si);
    }

    private final Oyente oyente;
    private Process ps;
    private BufferedWriter entrada;
    private volatile boolean lista, hablando;
    private volatile String nombre = "";
    private final StringBuilder pendiente = new StringBuilder();
    private final AtomicInteger enviadas = new AtomicInteger();
    private volatile Runnable alCallar;
    private volatile long ultimoEnvio;

    public VozPC(Oyente o) {
        oyente = o;
        if (Sistema.WINDOWS) new Thread(this::arranca, "lana-voz").start();
    }

    public boolean lista() {
        return lista;
    }

    /** Nombre de la voz de Windows que usa (vacio si no hay). */
    public String voz() {
        return nombre;
    }

    public boolean enCastellano() {
        return nombre.contains("es-");
    }

    private static final String GUION = String.join("\n",
            "[Console]::InputEncoding = [Text.Encoding]::UTF8",
            "[Console]::OutputEncoding = [Text.Encoding]::UTF8",
            "Add-Type -AssemblyName System.Speech",
            "$s = New-Object System.Speech.Synthesis.SpeechSynthesizer",
            "$v = $s.GetInstalledVoices() | Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -like 'es-ES' } | Select-Object -First 1",
            "if (-not $v) { $v = $s.GetInstalledVoices() | Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -like 'es-*' } | Select-Object -First 1 }",
            "if ($v) { $s.SelectVoice($v.VoiceInfo.Name) }",
            "$s.Rate = 1",
            "$s.SetOutputToDefaultAudioDevice()",
            "[Console]::Out.WriteLine('VOZ|' + $s.Voice.Name + ' ' + $s.Voice.Culture.Name); [Console]::Out.Flush()",
            "while ($true) {",
            "  $l = [Console]::In.ReadLine()",
            "  if ($l -eq $null) { break }",
            "  if ($l -eq '!CALLA') { $s.SpeakAsyncCancelAll(); continue }",
            "  if ($l -eq '!ESTADO') { [Console]::Out.WriteLine('ESTADO|' + $s.State); [Console]::Out.Flush(); continue }",
            "  [void]$s.SpeakAsync($l)",
            "}");

    private void arranca() {
        try {
            String cod = Base64.getEncoder().encodeToString(GUION.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", cod);
            pb.redirectErrorStream(true);
            ps = pb.start();
            entrada = new BufferedWriter(new OutputStreamWriter(ps.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader salida = new BufferedReader(new InputStreamReader(ps.getInputStream(), StandardCharsets.UTF_8));
            for (String l; (l = salida.readLine()) != null; ) {
                if (l.startsWith("VOZ|")) {
                    nombre = l.substring(4).trim();
                    lista = true;
                } else if (l.startsWith("ESTADO|")) {
                    boolean habla = l.contains("Speaking") || System.currentTimeMillis() - ultimoEnvio < 400;
                    if (!habla && hablando) {
                        hablando = false;
                        oyente.hablando(false);
                        Runnable r = alCallar;
                        alCallar = null;
                        if (r != null) r.run();
                    }
                }
            }
        } catch (Exception e) {
            lista = false;
        }
    }

    private synchronized void manda(String l) {
        if (!lista || entrada == null) return;
        try {
            entrada.write(l.replace('\n', ' ').replace('\r', ' '));
            entrada.newLine();
            entrada.flush();
        } catch (Exception e) {
            lista = false;
        }
    }

    private void dila(String frase) {
        String f = frase.replaceAll("[*#_`>|]", " ").replaceAll("https?://\\S+", "el enlace").replaceAll("\\s+", " ").trim();
        if (f.isEmpty() || !lista) return;
        ultimoEnvio = System.currentTimeMillis();
        enviadas.incrementAndGet();
        if (!hablando) {
            hablando = true;
            oyente.hablando(true);
            vigila();
        }
        manda(f);
    }

    /** Pregunta a PowerShell si sigue hablando, hasta que calle. */
    private void vigila() {
        Thread t = new Thread(() -> {
            while (hablando && lista) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    return;
                }
                manda("!ESTADO");
            }
        }, "lana-voz-estado");
        t.setDaemon(true);
        t.start();
    }

    /** Un trozo de la respuesta que se esta escribiendo: dice las frases que ya estan completas. */
    public synchronized void trozo(String t) {
        pendiente.append(t);
        while (true) {
            int corte = -1;
            for (int i = 0; i < pendiente.length() - 1; i++) {
                char c = pendiente.charAt(i);
                if ((c == '.' || c == '!' || c == '?' || c == ':' || c == ';' || c == '\n') && Character.isWhitespace(pendiente.charAt(i + 1)) && i > 12) {
                    corte = i + 1;
                    break;
                }
            }
            if (corte < 0) break;
            dila(pendiente.substring(0, corte));
            pendiente.delete(0, corte);
        }
    }

    /** Se acabo la respuesta: dice lo que quedaba. */
    public synchronized void termina() {
        if (pendiente.length() > 0) dila(pendiente.toString());
        pendiente.setLength(0);
    }

    public synchronized void dice(String frase) {
        dila(frase);
    }

    public synchronized void calla() {
        pendiente.setLength(0);
        alCallar = null;
        manda("!CALLA");
        if (hablando) {
            hablando = false;
            oyente.hablando(false);
        }
    }

    public boolean habla() {
        return hablando;
    }

    /** Ejecuta r cuando termine de hablar (o enseguida si no habla); como mucho espera lo razonable. */
    public void alCallar(Runnable r, int caracteres) {
        if (!hablando || !lista) {
            r.run();
            return;
        }
        alCallar = r;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(2500 + 80L * caracteres);
            } catch (InterruptedException e) {
                return;
            }
            if (alCallar == r) {
                alCallar = null;
                r.run();
            }
        });
        t.setDaemon(true);
        t.start();
    }

    public void cierra() {
        lista = false;
        if (ps != null) ps.destroy();
    }
}
