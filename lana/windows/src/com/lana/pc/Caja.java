package com.lana.pc;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Caja fuerte de claves (Groq, NVIDIA, Claude, correo, tu huella de voz).
 * En Windows las cifra con DPAPI, la proteccion de Windows ligada a tu cuenta de usuario:
 * solo tu sesion de Windows en este PC puede leerlas. Fuera de Windows (pruebas) usa AES con una llave en un fichero.
 */
public final class Caja {

    private static Ajustes cajon;
    private static final Map<String, String> cache = new HashMap<>();

    private static synchronized Ajustes cajon() {
        if (cajon == null) {
            File d = new File(Sistema.datos(), "caja");
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            cajon = new Ajustes(d);
        }
        return cajon;
    }

    public static synchronized boolean hay(String k) {
        String v = saca(k);
        return v != null && !v.isEmpty();
    }

    public static synchronized String saca(String k) {
        if (cache.containsKey(k)) return cache.get(k);
        String c = cajon().texto(k, null);
        String v = null;
        if (c != null) {
            try {
                v = descifra(c);
            } catch (Exception e) {
                v = null;
            }
        }
        cache.put(k, v);
        return v;
    }

    public static synchronized void pon(String k, String v) {
        try {
            cajon().pon(k, cifra(v)).guarda();
            cache.put(k, v);
        } catch (Exception e) {
            throw new IllegalStateException("No puedo guardar la clave: " + e.getMessage());
        }
    }

    /** Olvida lo que tiene en memoria (para las pruebas: obliga a descifrar de nuevo). */
    static synchronized void olvida() {
        cache.clear();
        llave = null;
        cajon = null;
    }

    public static synchronized void quita(String k) {
        cajon().pon(k, null).guarda();
        cache.remove(k);
    }

    // ---------------- cifrado ----------------
    // Todo se cifra con AES-GCM. La llave AES, en Windows, la guarda DPAPI (ligada a tu cuenta de Windows): asi solo
    // hace falta una llamada a Windows por sesion, y caben datos grandes (tu huella de voz).
    private static SecretKeySpec llave;
    private static boolean protegida;

    /** ¿La llave esta protegida por Windows (DPAPI)? */
    public static synchronized boolean protegida() {
        try {
            llave();
        } catch (Exception e) {
            return false;
        }
        return protegida;
    }

    static String cifra(String v) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        c.init(Cipher.ENCRYPT_MODE, llave(), new GCMParameterSpec(128, iv));
        byte[] x = c.doFinal(v.getBytes(StandardCharsets.UTF_8));
        byte[] t = new byte[12 + x.length];
        System.arraycopy(iv, 0, t, 0, 12);
        System.arraycopy(x, 0, t, 12, x.length);
        return "aes:" + Base64.getEncoder().encodeToString(t);
    }

    static String descifra(String c) throws Exception {
        if (!c.startsWith("aes:")) return null;
        byte[] t = Base64.getDecoder().decode(c.substring(4));
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, llave(), new GCMParameterSpec(128, t, 0, 12));
        return new String(ci.doFinal(t, 12, t.length - 12), StandardCharsets.UTF_8);
    }

    private static String dpapi(boolean proteger, String b64) {
        String r = Sistema.powershell("Add-Type -AssemblyName System.Security\n"
                + "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::" + (proteger ? "Protect" : "Unprotect")
                + "([Convert]::FromBase64String($env:LANA_DATO),$null,'CurrentUser'))", 40, Collections.singletonMap("LANA_DATO", b64));
        if (r == null || r.isEmpty() || !r.trim().matches("[A-Za-z0-9+/=]+")) return null;
        return r.trim();
    }

    private static synchronized SecretKeySpec llave() throws Exception {
        if (llave != null) return llave;
        File d = new File(Sistema.datos(), "caja");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        File fd = new File(d, "llave.dpapi"), fp = new File(d, "llave");
        byte[] k = null;
        if (Sistema.WINDOWS && fd.exists()) {
            String r = dpapi(false, new String(Files.readAllBytes(fd.toPath()), StandardCharsets.US_ASCII).trim());
            if (r == null) throw new IllegalStateException("Windows no me deja abrir la caja de claves (DPAPI).");
            k = Base64.getDecoder().decode(r);
            protegida = true;
        } else if (fp.exists()) {
            k = Files.readAllBytes(fp.toPath());
        }
        if (k == null) {
            k = new byte[32];
            new SecureRandom().nextBytes(k);
            String p = Sistema.WINDOWS ? dpapi(true, Base64.getEncoder().encodeToString(k)) : null;
            if (p != null) {
                Files.write(fd.toPath(), p.getBytes(StandardCharsets.US_ASCII));
                protegida = true;
            } else Files.write(fp.toPath(), k);      // sin DPAPI (o fuera de Windows): llave en un fichero de tu carpeta
        }
        llave = new SecretKeySpec(k, "AES");
        return llave;
    }
}
