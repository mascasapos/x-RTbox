package com.xrtbox.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Almacen de programas: un archivo .cpp por programa en la memoria de la app. */
public class ProgramStore {

    public static final int MAX_NAME = 24;

    public static class Program {
        public final String name;
        public final long size;
        public final long modified;
        /** De todas las placas (esta en el almacen general, no en el de la placa). */
        public final boolean general;

        Program(String name, long size, long modified, boolean general) {
            this.name = name;
            this.size = size;
            this.modified = modified;
            this.general = general;
        }
    }

    /**
     * Almacen general (programas/) o el de una placa (programas/&lt;placa&gt;/). El de una placa tambien ve los
     * generales, salvo que se pida lo contrario; los programas nuevos se guardan en el suyo.
     */
    private final File general;
    private final File dir;
    private final boolean conGenerales;

    public ProgramStore(Context ctx) {
        this(ctx, null, false);
    }

    public ProgramStore(Context ctx, String placa, boolean conGenerales) {
        general = new File(ctx.getFilesDir(), "programas");
        dir = placa == null ? general : new File(general, placa);
        this.conGenerales = conGenerales && placa != null;
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
    }

    /** Limpia un nombre para usarlo como archivo. */
    public static String cleanName(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < MAX_NAME; i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_' || c == '.') sb.append(c);
            else sb.append('_');
        }
        String s = sb.toString().trim();
        while (s.startsWith(".")) s = s.substring(1);
        return s.trim();
    }

    private File fileFor(String name) {
        File f = new File(dir, name + ".cpp");
        if (f.exists() || !conGenerales) return f;
        File g = new File(general, name + ".cpp");
        return g.exists() ? g : f;
    }

    public boolean exists(String name) {
        return fileFor(name).exists();
    }

    public List<Program> list() {
        List<Program> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        File[][] dirs = conGenerales ? new File[][]{dir.listFiles(), general.listFiles()} : new File[][]{dir.listFiles()};
        for (int d = 0; d < dirs.length; d++) {
            File[] files = dirs[d];
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName();
                if (!f.isFile() || !n.endsWith(".cpp")) continue;
                String name = n.substring(0, n.length() - 4);
                if (!seen.add(name)) continue;     // el de la placa tapa al general del mismo nombre
                out.add(new Program(name, f.length(), f.lastModified(), d == 1));
            }
        }
        Collections.sort(out, new Comparator<Program>() {
            @Override
            public int compare(Program a, Program b) {
                return Long.compare(b.modified, a.modified);
            }
        });
        return out;
    }

    public void save(String name, String code) throws IOException {
        write(fileFor(name), code);
    }

    /** Guarda en el almacen de esta placa (aunque haya uno general con el mismo nombre). */
    public void saveOwn(String name, String code) throws IOException {
        write(new File(dir, name + ".cpp"), code);
    }

    private static void write(File dst, String code) throws IOException {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        try (FileOutputStream fo = new FileOutputStream(tmp)) {
            fo.write(code.getBytes(StandardCharsets.UTF_8));
            fo.getFD().sync();
        }
        if (dst.exists() && !dst.delete()) throw new IOException("No se pudo reemplazar el archivo");
        if (!tmp.renameTo(dst)) throw new IOException("No se pudo guardar el archivo");
    }

    public String read(String name) throws IOException {
        try (FileInputStream in = new FileInputStream(fileFor(name))) {
            return readAll(in);
        }
    }

    public boolean delete(String name) {
        return fileFor(name).delete();
    }

    public boolean rename(String from, String to) {
        if (fileFor(to).exists()) return false;
        File src = fileFor(from);
        return src.renameTo(new File(src.getParentFile(), to + ".cpp"));
    }

    /** Devuelve un nombre libre: "nombre", "nombre (2)", ... */
    public String uniqueName(String base) {
        if (base.isEmpty()) base = "programa";
        if (!exists(base)) return base;
        for (int k = 2; k < 1000; k++) {
            String suffix = " (" + k + ")";
            String head = base.length() + suffix.length() > MAX_NAME ? base.substring(0, MAX_NAME - suffix.length()) : base;
            String n = head + suffix;
            if (!exists(n)) return n;
        }
        return base + "_" + System.currentTimeMillis();
    }

    public static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > 512 * 1024) throw new IOException("El archivo es demasiado grande");
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }
}
