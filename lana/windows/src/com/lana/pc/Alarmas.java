package com.lana.pc;

import com.lana.asistente.Json;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Alarmas y temporizadores de L.A.N.A en el PC (Windows no deja poner alarmas en su reloj desde otra app).
 * Se guardan, asi que sobreviven a un reinicio de L.A.N.A; para que suenen, el PC tiene que estar encendido y L.A.N.A abierta.
 */
public final class Alarmas {

    private final Ajustes aj;
    private final List<long[]> cuando = new ArrayList<>();     // {ms}
    private final List<String> que = new ArrayList<>();
    private Consumer<String> suena = s -> {
    };

    @SuppressWarnings("unchecked")
    public Alarmas(Ajustes aj) {
        this.aj = aj;
        try {
            for (Object o : (List<Object>) Json.lee(aj.texto("alarmas", "[]"))) {
                Map<String, Object> m = (Map<String, Object>) o;
                long t = Json.numero(m, "t", 0);
                if (t > System.currentTimeMillis() - 60_000) {
                    cuando.add(new long[]{t});
                    que.add(Json.texto(m, "x", ""));
                }
            }
        } catch (RuntimeException e) {
            // sin alarmas guardadas
        }
        Thread t = new Thread(this::vigila, "lana-alarmas");
        t.setDaemon(true);
        t.start();
    }

    public void alSonar(Consumer<String> c) {
        suena = c;
    }

    private synchronized void guarda() {
        List<Object> l = new ArrayList<>();
        for (int i = 0; i < cuando.size(); i++) l.add(Json.mapa("t", cuando.get(i)[0], "x", que.get(i)));
        aj.pon("alarmas", Json.escribe(l)).guarda();
    }

    private synchronized void pon(long t, String x) {
        cuando.add(new long[]{t});
        que.add(x);
        guarda();
    }

    public String alarma(int h, int m, String etiqueta) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, h)));
        c.set(Calendar.MINUTE, Math.max(0, Math.min(59, m)));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, 1);
        String hora = String.format("%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
        pon(c.getTimeInMillis(), "¡Alarma! Son las " + hora + "." + (etiqueta.isEmpty() ? "" : " " + etiqueta + "."));
        return "Alarma puesta a las " + hora + (etiqueta.isEmpty() ? "" : " (" + etiqueta + ")") + ". Sonará si el PC está encendido y L.A.N.A abierta.";
    }

    public String temporizador(int segundos, String etiqueta) {
        segundos = Math.max(1, Math.min(86400, segundos));
        pon(System.currentTimeMillis() + segundos * 1000L, "¡Tiempo!" + (etiqueta.isEmpty() ? "" : " " + etiqueta + "."));
        int m = segundos / 60, s = segundos % 60;
        return "Temporizador de " + (m > 0 ? m + " min" : "") + (m > 0 && s > 0 ? " y " : "") + (s > 0 ? s + " s" : "") + " en marcha.";
    }

    public synchronized int pendientes() {
        return cuando.size();
    }

    private void vigila() {
        while (true) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            List<String> ya = new ArrayList<>();
            synchronized (this) {
                long ahora = System.currentTimeMillis();
                for (int i = cuando.size() - 1; i >= 0; i--)
                    if (cuando.get(i)[0] <= ahora) {
                        ya.add(que.get(i));
                        cuando.remove(i);
                        que.remove(i);
                    }
                if (!ya.isEmpty()) guarda();
            }
            for (String x : ya) suena.accept(x);
        }
    }
}
