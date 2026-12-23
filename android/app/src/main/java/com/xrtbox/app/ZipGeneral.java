package com.xrtbox.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * ZIP general de programas: la extension de cada archivo dice para que placa es.
 *
 * <pre>
 *   .pcp  ESP32 WROOM        .pcn  ESP32
 *   .pca  ESP32-C6 (pantalla) .pce  ESP32-32E (maestro)
 *   .cpp / .ino  todas las placas (almacen general)
 * </pre>
 *
 * Las carpetas dan igual (solo ordenan). Lo demas (LEEME.txt, imagenes...) se ignora.
 */
public final class ZipGeneral {

    /** Extension de cada placa, en el orden de las placas de la app (WROOM, ESP32, C6, 32E). */
    public static final String[] EXT = {".pcp", ".pcn", ".pca", ".pce"};
    /** "Placa" de los .cpp / .ino: todas. */
    public static final int TODAS = 4;
    public static final int MAX_PROGRAMAS = 200;
    public static final int MAX_PROGRAMA = 32 * 1024;
    public static final long MAX_ZIP = 16L * 1024 * 1024;

    public static final class Prog {
        public final int placa;
        public final String nombre;     // nombre en la app (sin extension, limpio)
        public final String ruta;       // dentro del ZIP
        public final String codigo;

        Prog(int placa, String nombre, String ruta, String codigo) {
            this.placa = placa;
            this.nombre = nombre;
            this.ruta = ruta;
            this.codigo = codigo;
        }
    }

    public final List<Prog> progs = new ArrayList<>();
    /** Archivos de programa que no se cogen, con el motivo. */
    public final List<String> saltados = new ArrayList<>();
    /** Otros archivos del ZIP (no son programas): se ignoran. */
    public int ignorados;
    /** Es un ZIP de programa compilado (programa.txt + .bin), no uno general. */
    public boolean compilado;

    /** Placa de un nombre de archivo (0..3, TODAS) o -1 si no es un programa. */
    public static int placaDe(String archivo) {
        String n = archivo.toLowerCase(Locale.ROOT);
        for (int k = 0; k < EXT.length; k++) if (n.endsWith(EXT[k])) return k;
        if (n.endsWith(".cpp") || n.endsWith(".ino")) return TODAS;
        return -1;
    }

    public int cuantos(int placa) {
        int n = 0;
        for (Prog p : progs) if (p.placa == placa) n++;
        return n;
    }

    /** Lee el ZIP ya cargado en memoria. */
    public static ZipGeneral lee(byte[] zip) throws IOException {
        ZipGeneral z = new ZipGeneral();
        Set<String> nombres = new HashSet<>();   // placa + nombre, para los repetidos dentro del ZIP
        int entradas = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] tmp = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                entradas++;
                String ruta = e.getName().replace('\\', '/');
                String base = ruta.substring(ruta.lastIndexOf('/') + 1);
                if (ruta.startsWith("__MACOSX/") || base.startsWith("._") || base.isEmpty()) continue;
                if (base.equalsIgnoreCase("programa.txt")) z.compilado = true;
                int placa = placaDe(base);
                if (placa < 0) {
                    z.ignorados++;
                    continue;
                }
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                int n;
                boolean grande = false;
                while ((n = in.read(tmp)) > 0) {
                    if (o.size() + n > MAX_PROGRAMA) {
                        grande = true;
                        break;
                    }
                    o.write(tmp, 0, n);
                }
                if (grande) {
                    z.saltados.add(ruta + ": pasa de 32 KB");
                    continue;
                }
                byte[] d = o.toByteArray();
                if (d.length == 0) {
                    z.saltados.add(ruta + ": está vacío");
                    continue;
                }
                boolean binario = false;
                for (byte b : d) {
                    if (b == 0) {
                        binario = true;
                        break;
                    }
                }
                if (binario) {
                    z.saltados.add(ruta + ": no es texto");
                    continue;
                }
                String codigo = new String(d, StandardCharsets.UTF_8);
                if (codigo.startsWith("\uFEFF")) codigo = codigo.substring(1);
                if (codigo.trim().isEmpty()) {
                    z.saltados.add(ruta + ": está vacío");
                    continue;
                }
                if (z.progs.size() >= MAX_PROGRAMAS) {
                    z.saltados.add(ruta + ": ya hay " + MAX_PROGRAMAS + " programas en el ZIP");
                    continue;
                }
                String nombre = ProgramStore.cleanName(base.substring(0, base.lastIndexOf('.')));
                if (nombre.isEmpty()) nombre = "programa";
                nombre = libre(nombres, placa, nombre);
                z.progs.add(new Prog(placa, nombre, ruta, codigo));
            }
        } catch (java.util.zip.ZipException ex) {
            throw new IOException("El archivo no es un ZIP válido (" + ex.getMessage() + ").");
        }
        if (entradas == 0) throw new IOException("El archivo no es un ZIP o está vacío.");
        return z;
    }

    /** "nombre", "nombre (2)"... si el mismo ZIP trae dos iguales para la misma placa. */
    private static String libre(Set<String> usados, int placa, String nombre) {
        String n = nombre;
        for (int k = 2; !usados.add(placa + "/" + n.toLowerCase(Locale.ROOT)); k++) {
            String suf = " (" + k + ")";
            String head = nombre.length() + suf.length() > ProgramStore.MAX_NAME
                    ? nombre.substring(0, ProgramStore.MAX_NAME - suf.length()) : nombre;
            n = head + suf;
        }
        return n;
    }
}
