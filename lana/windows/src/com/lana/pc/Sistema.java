package com.lana.pc;

import java.awt.Desktop;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Lo que toca de Windows: carpeta de datos, PowerShell, abrir enlaces. */
public final class Sistema {

    public static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    public static final Locale ES = new Locale("es", "ES");

    private static File datos;

    /** %APPDATA%\LANA (o ~/.lana fuera de Windows, para las pruebas). */
    public static synchronized File datos() {
        if (datos == null) {
            String forzada = System.getProperty("lana.datos");
            if (forzada != null) datos = new File(forzada);
            else if (WINDOWS && System.getenv("APPDATA") != null) datos = new File(System.getenv("APPDATA"), "LANA");
            else datos = new File(System.getProperty("user.home"), ".lana");
            //noinspection ResultOfMethodCallIgnored
            datos.mkdirs();
        }
        return datos;
    }

    /** Ejecuta un guion de PowerShell. Devuelve lo que escribe, o null si falla. */
    public static String powershell(String guion, int segundos) {
        return powershell(guion, segundos, null);
    }

    /**
     * Ejecuta un guion de PowerShell (codificado, asi van bien las tildes). Los datos delicados (claves) van en variables
     * de entorno del proceso ($env:NOMBRE), no en la linea de ordenes.
     */
    public static String powershell(String guion, int segundos, java.util.Map<String, String> entorno) {
        if (!WINDOWS) return null;
        try {
            String todo = "$ProgressPreference='SilentlyContinue'\n[Console]::OutputEncoding=[Text.Encoding]::UTF8\n" + guion;
            String cod = java.util.Base64.getEncoder().encodeToString(todo.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", cod);
            if (entorno != null) pb.environment().putAll(entorno);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.getOutputStream().close();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            Thread lector = new Thread(() -> {
                try (InputStream in = p.getInputStream()) {
                    in.transferTo(b);
                } catch (Exception e) {
                    // nada
                }
            });
            lector.start();
            if (!p.waitFor(segundos, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            lector.join(2000);
            return b.toString(StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    /** Texto seguro dentro de comillas simples de PowerShell. */
    public static String ps(String s) {
        return "'" + (s == null ? "" : s.replace("'", "''")) + "'";
    }

    public static boolean abre(String url) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(url));
                return true;
            }
        } catch (Exception e) {
            // probamos otra forma
        }
        try {
            if (WINDOWS) new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            else new ProcessBuilder("xdg-open", url).start();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Ejecuta un programa y espera (para tar, etc.). */
    public static int ejecuta(List<String> orden, File dir, int segundos) {
        try {
            ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(orden));
            if (dir != null) pb.directory(dir);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process p = pb.start();
            if (!p.waitFor(segundos, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            return p.exitValue();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Brillo de la pantalla del portatil (0-100), o -1 si no se puede (PC de sobremesa, monitor externo). */
    public static int brillo() {
        String r = powershell("try { (Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightness -ErrorAction Stop | Select-Object -First 1).CurrentBrightness } catch { -1 }", 15);
        try {
            return r == null ? -1 : Integer.parseInt(r.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void brillo(int v) {
        powershell("try { Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightnessMethods -ErrorAction Stop | Select-Object -First 1 | "
                + "Invoke-CimMethod -MethodName WmiSetBrightness -Arguments @{Timeout=[uint32]1; Brightness=[byte]" + Math.max(0, Math.min(100, v)) + "} | Out-Null } catch { }", 15);
    }
}
