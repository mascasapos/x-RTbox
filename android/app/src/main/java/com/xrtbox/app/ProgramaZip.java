package com.xrtbox.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * El ZIP de un programa para la placa (por ejemplo LANA-programa.zip). Se lee entero y se comprueba
 * antes de grabar nada:
 *
 * <pre>
 *   programa.txt   formato=1, nombre=, version=, placa=, chip=ESP32, y por cada parte n:
 *                  archivo.n=, direccion.n=0x..., sha256.n=
 *   los .bin       lo que se graba
 *   (lo demas, como LEEME.txt o codigo/, se ignora)
 * </pre>
 */
public final class ProgramaZip {

    public static final long MAX_ZIP = 16L * 1024 * 1024;     // lo que se acepta leer
    public static final int FLASH = 4 * 1024 * 1024;          // memoria de la placa

    public static final class Error extends IOException {
        public Error(String m) {
            super(m);
        }
    }

    public String nombre = "";
    public String version = "";
    public String placa = "";
    public String chip = "ESP32";
    public final List<GrabadorZip.Region> partes = new ArrayList<>();
    public final Map<String, String> datos = new HashMap<>();

    public long bytesTotales() {
        long t = 0;
        for (GrabadorZip.Region r : partes) t += r.data.length;
        return t;
    }

    public String resumen() {
        StringBuilder b = new StringBuilder();
        b.append(nombre.isEmpty() ? "Programa" : nombre);
        if (!version.isEmpty()) b.append(" · versión ").append(version);
        if (!placa.isEmpty()) b.append("\nPara: ").append(placa);
        b.append("\n").append(partes.size()).append(partes.size() == 1 ? " parte" : " partes").append(", ")
                .append(String.format(Locale.US, "%.0f KB", bytesTotales() / 1024.0)).append(" · comprobado ✓");
        for (GrabadorZip.Region r : partes) {
            b.append(String.format(Locale.US, "\n  0x%05X  %s (%.1f KB)", r.addr, r.name, r.data.length / 1024.0));
        }
        return b.toString();
    }

    /** Lee el ZIP entero, comprueba el manifiesto y la huella de cada parte. */
    public static ProgramaZip lee(InputStream in) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            byte[] tmp = new byte[16384];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(tmp)) > 0) {
                    total += n;
                    if (total > MAX_ZIP) throw new Error("El ZIP es demasiado grande (más de 16 MB): no parece un programa para la placa.");
                    o.write(tmp, 0, n);
                }
                files.put(name, o.toByteArray());
            }
        } catch (java.util.zip.ZipException ex) {
            throw new Error("El archivo no es un ZIP válido (" + ex.getMessage() + ").");
        }
        if (files.isEmpty()) throw new Error("El archivo no es un ZIP o está vacío.");
        // el manifiesto puede ir en la raiz o dentro de una carpeta (si se comprimio la carpeta)
        String base = null;
        for (String n : files.keySet()) {
            if (n.equals("programa.txt") || n.endsWith("/programa.txt")) {
                String b = n.substring(0, n.length() - "programa.txt".length());
                if (base == null || b.length() < base.length()) base = b;
            }
        }
        if (base == null) throw new Error("El ZIP no tiene programa.txt: no es un programa para grabar en la placa.");
        ProgramaZip p = new ProgramaZip();
        String txt = new String(files.get(base + "programa.txt"), StandardCharsets.UTF_8);
        for (String line : txt.split("\r?\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            p.datos.put(line.substring(0, eq).trim().toLowerCase(Locale.ROOT), line.substring(eq + 1).trim());
        }
        String fmt = p.datos.get("formato");
        if (fmt != null && !fmt.equals("1")) throw new Error("Este programa es de una versión más nueva de la app (formato " + fmt + "): actualiza la app.");
        p.nombre = val(p.datos, "nombre");
        p.version = val(p.datos, "version");
        p.placa = val(p.datos, "placa");
        if (p.datos.containsKey("chip")) p.chip = val(p.datos, "chip");
        for (int i = 1; i <= 32; i++) {
            String f = p.datos.get("archivo." + i);
            if (f == null) continue;
            String d = p.datos.get("direccion." + i);
            if (d == null) throw new Error("Falta la dirección de " + f + " en programa.txt.");
            int addr;
            try {
                addr = (int) Long.decode(d.trim()).longValue();
            } catch (NumberFormatException ex) {
                throw new Error("Dirección no válida para " + f + ": " + d);
            }
            byte[] data = files.get(base + f);
            if (data == null) throw new Error("Falta " + f + " dentro del ZIP.");
            if (data.length == 0) throw new Error(f + " está vacío.");
            if (addr < 0 || (addr & 0xFFF) != 0) throw new Error(f + ": la dirección " + d + " tiene que ser múltiplo de 4 KB.");
            if ((long) addr + data.length > FLASH) throw new Error(f + " no cabe en los 4 MB de la placa.");
            String sha = p.datos.get("sha256." + i);
            if (sha != null && !sha.isEmpty()) {
                String got = sha256(data);
                if (!got.equalsIgnoreCase(sha.trim())) throw new Error(f + " está dañado (su huella SHA-256 no coincide): vuelve a descargar el ZIP.");
            }
            p.partes.add(new GrabadorZip.Region(f, addr, data));
        }
        if (p.partes.isEmpty()) throw new Error("programa.txt no dice qué grabar (faltan las líneas archivo.1=...).");
        // que no se pisen
        List<GrabadorZip.Region> o = new ArrayList<>(p.partes);
        o.sort((a, b) -> Integer.compare(a.addr, b.addr));
        for (int i = 1; i < o.size(); i++) {
            GrabadorZip.Region a = o.get(i - 1), b = o.get(i);
            if ((long) a.addr + a.data.length > b.addr) throw new Error(a.name + " y " + b.name + " se pisan en la memoria.");
        }
        return p;
    }

    private static String val(Map<String, String> m, String k) {
        String v = m.get(k);
        return v == null ? "" : v;
    }

    static String sha256(byte[] d) {
        try {
            return GrabadorZip.hex(MessageDigest.getInstance("SHA-256").digest(d));
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }
}
