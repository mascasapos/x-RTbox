package com.lana.pc;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Los ajustes de L.A.N.A en el PC (un fichero en %APPDATA%\LANA). */
public final class Ajustes {

    private final File f;
    private final Properties p = new Properties();

    public Ajustes(File carpeta) {
        f = new File(carpeta, "ajustes.properties");
        if (f.exists()) {
            try (InputStreamReader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (Exception e) {
                // empiezan limpios
            }
        }
    }

    public synchronized String texto(String k, String def) {
        return p.getProperty(k, def);
    }

    public synchronized boolean si(String k, boolean def) {
        String v = p.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v);
    }

    public synchronized int entero(String k, int def) {
        try {
            return Integer.parseInt(p.getProperty(k, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public synchronized float real(String k, float def) {
        try {
            return Float.parseFloat(p.getProperty(k, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public synchronized Ajustes pon(String k, Object v) {
        if (v == null) p.remove(k);
        else p.setProperty(k, String.valueOf(v));
        return this;
    }

    public synchronized void guarda() {
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            p.store(w, "L.A.N.A");
        } catch (Exception e) {
            // sin guardar
        }
    }
}
