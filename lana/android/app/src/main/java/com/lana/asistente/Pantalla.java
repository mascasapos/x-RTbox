package com.lana.asistente;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Los ojos y las manos de L.A.N.A en el movil (acceso «pantalla»): un servicio de accesibilidad que, SOLO cuando se lo
 * pides, lee los textos de la app que tienes delante, saca una captura y se mueve por el movil (atras, inicio, bajar,
 * pulsar lo que digas). No escucha nada por su cuenta: no reacciona a los eventos de las apps.
 */
public class Pantalla extends AccessibilityService {

    private static final String TAG = "LANA-voz";
    static volatile Pantalla activa;

    @Override
    protected void onServiceConnected() {
        activa = this;
        Log.i(TAG, "pantalla: servicio de accesibilidad conectado");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        // nada: solo mira cuando se lo pides
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent i) {
        if (activa == this) activa = null;
        return super.onUnbind(i);
    }

    @Override
    public void onDestroy() {
        if (activa == this) activa = null;
        super.onDestroy();
    }

    /** ¿Esta activado en los ajustes de accesibilidad? */
    public static boolean activado(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (s == null) return false;
        ComponentName yo = new ComponentName(c, Pantalla.class);
        for (String x : s.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(x);
            if (yo.equals(cn)) return true;
        }
        return false;
    }

    // =====================================================================
    //  Leer lo que hay en pantalla
    // =====================================================================
    /** La ventana de la app que tienes delante (no la burbuja de L.A.N.A ni el teclado). */
    private AccessibilityNodeInfo raiz() {
        AccessibilityNodeInfo mejor = null;
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                if (getPackageName().contentEquals(r.getPackageName() == null ? "" : r.getPackageName()) && !w.isFocused()) continue;
                if (w.isFocused() || w.isActive()) return r;
                if (mejor == null) mejor = r;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "pantalla: ventanas " + e);
        }
        return mejor != null ? mejor : getRootInActiveWindow();
    }

    String app(AccessibilityNodeInfo r) {
        if (r == null || r.getPackageName() == null) return "";
        String p = r.getPackageName().toString();
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return p;
        }
    }

    /** Los textos de la pantalla en orden de lectura; botones, campos y casillas marcados. */
    public String lee() {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return null;
        StringBuilder b = new StringBuilder();
        String paquete = r.getPackageName() == null ? "" : r.getPackageName().toString();
        b.append("App en pantalla: ").append(app(r)).append(paquete.equals(getPackageName()) ? " (es mi propia pantalla)" : "").append(".\n");
        List<String> lineas = new ArrayList<>();
        recorre(r, lineas, 0);
        String antes = "";
        int total = 0;
        for (String l : lineas) {
            if (l.equals(antes)) continue;
            antes = l;
            if (total + l.length() > 6000) {
                b.append("…\n");
                break;
            }
            b.append(l).append('\n');
            total += l.length() + 1;
        }
        return b.toString().trim();
    }

    private void recorre(AccessibilityNodeInfo n, List<String> out, int prof) {
        if (n == null || prof > 40) return;
        if (!n.isVisibleToUser()) return;
        CharSequence t = n.getText(), d = n.getContentDescription();
        String texto = t != null && t.toString().trim().length() > 0 ? t.toString().trim() : d != null ? d.toString().trim() : "";
        if (n.isPassword()) texto = "••••";
        if (!texto.isEmpty()) {
            String marca = "";
            if (n.isEditable()) marca = "[campo] ";
            else if (n.isCheckable()) marca = "[casilla " + (n.isChecked() ? "sí" : "no") + "] ";
            else if (n.isClickable() && texto.length() < 40) marca = "[botón] ";
            out.add(marca + texto.replaceAll("\\s+", " "));
        }
        for (int i = 0; i < n.getChildCount(); i++) recorre(n.getChild(i), out, prof + 1);
    }

    // =====================================================================
    //  Captura (Android 11 o mas)
    // =====================================================================
    /** La pantalla en JPEG (lado mayor 1280 px), o null. */
    public byte[] captura() {
        if (Build.VERSION.SDK_INT < 30) return null;
        CountDownLatch fin = new CountDownLatch(1);
        AtomicReference<byte[]> res = new AtomicReference<>();
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult s) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(s.getHardwareBuffer(), s.getColorSpace());
                        if (hw != null) {
                            Bitmap bm = hw.copy(Bitmap.Config.ARGB_8888, false);
                            float k = 1280f / Math.max(bm.getWidth(), bm.getHeight());
                            if (k < 1) bm = Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * k), Math.round(bm.getHeight() * k), true);
                            ByteArrayOutputStream o = new ByteArrayOutputStream();
                            bm.compress(Bitmap.CompressFormat.JPEG, 78, o);
                            res.set(o.toByteArray());
                        }
                        s.getHardwareBuffer().close();
                    } catch (RuntimeException e) {
                        Log.w(TAG, "pantalla: captura " + e);
                    }
                    fin.countDown();
                }

                @Override
                public void onFailure(int codigo) {
                    Log.w(TAG, "pantalla: captura fallida " + codigo);
                    fin.countDown();
                }
            });
            fin.await(6, TimeUnit.SECONDS);
        } catch (RuntimeException | InterruptedException e) {
            Log.w(TAG, "pantalla: captura " + e);
        }
        return res.get();
    }

    // =====================================================================
    //  Moverse por el movil
    // =====================================================================
    public String accion(String accion, String texto) {
        switch (accion) {
            case "atras": return performGlobalAction(GLOBAL_ACTION_BACK) ? "Atrás." : "No he podido ir atrás.";
            case "inicio": return performGlobalAction(GLOBAL_ACTION_HOME) ? "En la pantalla de inicio." : "No he podido ir al inicio.";
            case "recientes": return performGlobalAction(GLOBAL_ACTION_RECENTS) ? "Tus apps recientes." : "No he podido abrir las recientes.";
            case "notificaciones": return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ? "Las notificaciones." : "No he podido bajar las notificaciones.";
            case "bajar":
            case "subir": return desliza(accion.equals("bajar"));
            case "pulsar": return pulsa(texto);
            case "escribir": return escribe(texto);
            default: return "No sé hacer «" + accion + "» en la pantalla.";
        }
    }

    private static String normal(CharSequence s) {
        if (s == null) return "";
        return Normalizer.normalize(s.toString(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9ñ ]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private void busca(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int prof) {
        busca(n, out, prof, true);
    }

    private void busca(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int prof, boolean soloVisibles) {
        if (n == null || prof > 40 || (soloVisibles && !n.isVisibleToUser())) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) busca(n.getChild(i), out, prof + 1, soloVisibles);
    }

    /** Lo que se ve ahora (para saber si al deslizar ha cambiado algo). */
    private String firma() {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return "";
        List<AccessibilityNodeInfo> todos = new ArrayList<>();
        busca(r, todos, 0);
        StringBuilder b = new StringBuilder();
        Rect rc = new Rect();
        for (AccessibilityNodeInfo n : todos) if (n.getText() != null) {
            n.getBoundsInScreen(rc);
            b.append(n.getText()).append('@').append(rc.top).append('|');      // con la posicion: asi se nota si se ha movido
        }
        return b.toString();
    }

    /** El elemento que mejor coincide con q entre los visibles, o null. */
    private AccessibilityNodeInfo encuentra(String q) {
        return encuentra(q, true);
    }

    private AccessibilityNodeInfo encuentra(String q, boolean soloVisibles) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return null;
        List<AccessibilityNodeInfo> todos = new ArrayList<>();
        busca(r, todos, 0, soloVisibles);
        AccessibilityNodeInfo mejor = null;
        int puntos = 0;
        for (AccessibilityNodeInfo n : todos) {
            String a = normal(n.getText()), b = normal(n.getContentDescription());
            int p = a.equals(q) || b.equals(q) ? 3 : a.startsWith(q) || b.startsWith(q) ? 2 : (a.contains(q) || b.contains(q)) ? 1 : 0;
            if (p > puntos) {
                puntos = p;
                mejor = n;
            }
        }
        return mejor;
    }

    private String pulsa(String texto) {
        String q = normal(texto);
        if (q.isEmpty()) return "¿Qué pulso?";
        if (raiz() == null) return "No veo la pantalla.";
        AccessibilityNodeInfo mejor = encuentra(q);
        // esta en la lista pero fuera de la vista: que la lista lo traiga
        if (mejor == null) {
            AccessibilityNodeInfo oculto = encuentra(q, false);
            if (oculto != null) {
                oculto.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());
                espera(700);
                mejor = encuentra(q);
            }
        }
        // si no, lo busca bajando un poco, como harias tu
        DisplayMetrics dm = getResources().getDisplayMetrics();
        for (int i = 0; mejor == null && i < 6; i++) {
            String antes = firma();
            desplaza(true);
            espera(700);
            if (firma().equals(antes)) {          // la lista no se ha movido: con el dedo
                gesto(dm.widthPixels / 2, dm.heightPixels * 7 / 10, dm.widthPixels / 2, dm.heightPixels * 35 / 100, 400);
                espera(800);
                if (firma().equals(antes)) break;     // ya no baja mas
            }
            mejor = encuentra(q);
            if (mejor == null) {
                AccessibilityNodeInfo oculto = encuentra(q, false);
                if (oculto != null) {
                    oculto.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());
                    espera(500);
                    mejor = encuentra(q);
                }
            }
        }
        Log.i(TAG, "pantalla: pulsar «" + texto + "» " + (mejor != null ? "encontrado" : "no está"));
        if (mejor == null) return "No veo «" + texto + "» en la pantalla.";
        String visto = mejor.getText() != null ? mejor.getText().toString() : String.valueOf(mejor.getContentDescription());
        for (AccessibilityNodeInfo n = mejor; n != null; n = n.getParent()) {
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "Pulsado «" + visto + "».";
        }
        Rect b = new Rect();
        mejor.getBoundsInScreen(b);
        return gesto(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 60) ? "Pulsado «" + visto + "»." : "No he podido pulsar «" + visto + "».";
    }

    private static void espera(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Desplaza la lista mas grande de la pantalla; false si no hay ninguna que se mueva. */
    private boolean desplaza(boolean bajar) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return false;
        List<AccessibilityNodeInfo> todos = new ArrayList<>();
        busca(r, todos, 0);
        AccessibilityNodeInfo mayor = null;
        long area = 0;
        for (AccessibilityNodeInfo n : todos) {
            if (!n.isScrollable()) continue;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            long a = (long) b.width() * b.height();
            if (a > area) {
                area = a;
                mayor = n;
            }
        }
        if (mayor == null) {
            Log.i(TAG, "pantalla: no hay nada desplazable");
            return false;
        }
        Rect b = new Rect();
        mayor.getBoundsInScreen(b);
        boolean ok = mayor.performAction(bajar ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        Log.i(TAG, "pantalla: desplaza " + mayor.getClassName() + " " + b.toShortString() + " -> " + ok);
        return ok;
    }

    private String desliza(boolean bajar) {
        String antes = firma();
        if (desplaza(bajar)) {
            espera(500);
            if (!firma().equals(antes)) return bajar ? "Bajado." : "Subido.";
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int x = dm.widthPixels / 2, y1 = dm.heightPixels * 7 / 10, y2 = dm.heightPixels * 3 / 10;
        boolean ok = bajar ? gesto(x, y1, x, y2, 350) : gesto(x, y2, x, y1, 350);
        espera(500);
        boolean cambia = !firma().equals(antes);
        Log.i(TAG, "pantalla: deslizar con el dedo " + ok + ", cambia " + cambia);
        if (ok && !cambia) return bajar ? "Ya estás abajo del todo." : "Ya estás arriba del todo.";
        return ok ? (bajar ? "Bajado." : "Subido.") : "No he podido moverme por la pantalla.";
    }

    private String escribe(String texto) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return "No veo la pantalla.";
        AccessibilityNodeInfo campo = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (campo == null || !campo.isEditable()) {
            List<AccessibilityNodeInfo> todos = new ArrayList<>();
            busca(r, todos, 0);
            for (AccessibilityNodeInfo n : todos) if (n.isEditable()) {
                campo = n;
                break;
            }
        }
        if (campo == null) return "No hay ningún sitio para escribir en la pantalla.";
        Bundle a = new Bundle();
        a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texto);
        campo.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        return campo.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a) ? "Escrito (sin enviar)." : "No he podido escribir.";
    }

    private boolean gesto(int x1, int y1, int x2, int y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build();
        CountDownLatch fin = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean lanzado = dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) {
                ok[0] = true;
                fin.countDown();
            }

            @Override
            public void onCancelled(GestureDescription d) {
                fin.countDown();
            }
        }, null);
        if (!lanzado) return false;
        try {
            fin.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            return false;
        }
        return ok[0];
    }
}
