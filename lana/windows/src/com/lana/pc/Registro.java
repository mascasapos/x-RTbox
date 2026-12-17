package com.lana.pc;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

/** Un registro sencillo (lana.log en la carpeta de datos), para entender que paso si algo falla. */
public final class Registro {

    private static PrintStream f;

    public static synchronized void anota(String s) {
        String l = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "  " + s;
        System.out.println(l);
        try {
            if (f == null) {
                File a = new File(Sistema.datos(), "lana.log");
                if (a.length() > 2_000_000) //noinspection ResultOfMethodCallIgnored
                    a.delete();
                f = new PrintStream(new FileOutputStream(a, true), true, StandardCharsets.UTF_8);
            }
            f.println(l);
        } catch (Exception e) {
            // sin registro
        }
    }
}
