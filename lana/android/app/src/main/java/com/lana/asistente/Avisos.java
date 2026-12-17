package com.lana.asistente;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lee las notificaciones de las apps de mensajes (acceso "mensajes"). Asi L.A.N.A sabe lo que te han
 * escrito por WhatsApp, Telegram, SMS... y puede responder con la respuesta rapida de la notificacion.
 * Solo se guardan en memoria (no en disco) los ultimos mensajes de esas apps.
 */
public class Avisos extends NotificationListenerService {

    public static final class Aviso {
        public String app, paquete, chat, texto;
        public long cuando;
        Notification.Action responder;
    }

    static final Map<String, String> APPS = new HashMap<>();

    static {
        APPS.put("com.whatsapp", "WhatsApp");
        APPS.put("com.whatsapp.w4b", "WhatsApp Business");
        APPS.put("org.telegram.messenger", "Telegram");
        APPS.put("org.thunderdog.challegram", "Telegram");
        APPS.put("com.google.android.apps.messaging", "SMS");
        APPS.put("com.samsung.android.messaging", "SMS");
        APPS.put("com.android.mms", "SMS");
        APPS.put("com.facebook.orca", "Messenger");
        APPS.put("com.instagram.android", "Instagram");
        APPS.put("com.google.android.gm", "Gmail");
        APPS.put("com.discord", "Discord");
        APPS.put("com.snapchat.android", "Snapchat");
        APPS.put("org.thoughtcrime.securesms", "Signal");
    }

    private static final ArrayList<Aviso> recientes = new ArrayList<>();
    private static final int MAX = 80;

    @Override
    public void onListenerConnected() {
        try {
            StatusBarNotification[] act = getActiveNotifications();
            if (act != null) for (StatusBarNotification s : act) procesa(s);
        } catch (RuntimeException e) {
            // sin permiso todavia
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            procesa(sbn);
        } catch (RuntimeException e) {
            // notificacion rara: se ignora
        }
    }

    private static CharSequence cs(Bundle b, String k) {
        Object o = b == null ? null : b.get(k);
        return o instanceof CharSequence ? (CharSequence) o : null;
    }

    static void procesa(StatusBarNotification sbn) {
        String app = APPS.get(sbn.getPackageName());
        if (app == null) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Bundle ex = n.extras;
        CharSequence titulo = cs(ex, Notification.EXTRA_CONVERSATION_TITLE);
        if (titulo == null) titulo = cs(ex, Notification.EXTRA_TITLE);
        String texto = null;
        Parcelable[] ms = ex == null ? null : ex.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (ms != null && ms.length > 0 && ms[ms.length - 1] instanceof Bundle) {
            Bundle ult = (Bundle) ms[ms.length - 1];
            CharSequence t = cs(ult, "text"), quien = cs(ult, "sender");
            if (t != null) texto = (quien != null && ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) ? quien + ": " : "") + t;
        }
        if (texto == null) {
            CharSequence t = cs(ex, Notification.EXTRA_BIG_TEXT);
            if (t == null) t = cs(ex, Notification.EXTRA_TEXT);
            if (t != null) texto = t.toString();
        }
        if (titulo == null || texto == null || texto.trim().isEmpty()) return;
        Aviso a = new Aviso();
        a.app = app;
        a.paquete = sbn.getPackageName();
        a.chat = titulo.toString();
        a.texto = texto.length() > 600 ? texto.substring(0, 600) + "…" : texto;
        a.cuando = sbn.getPostTime();
        a.responder = accionResponder(n);
        synchronized (recientes) {
            for (int i = recientes.size() - 1; i >= 0; i--) {
                Aviso b = recientes.get(i);
                if (b.paquete.equals(a.paquete) && b.chat.equals(a.chat) && b.texto.equals(a.texto)) {
                    if (a.responder != null) b.responder = a.responder;
                    return;
                }
            }
            recientes.add(a);
            while (recientes.size() > MAX) recientes.remove(0);
        }
    }

    private static Notification.Action accionResponder(Notification n) {
        List<Notification.Action> todas = new ArrayList<>();
        if (n.actions != null) for (Notification.Action a : n.actions) todas.add(a);
        todas.addAll(new Notification.WearableExtender(n).getActions());
        for (Notification.Action a : todas) {
            RemoteInput[] ri = a.getRemoteInputs();
            if (ri == null) continue;
            for (RemoteInput r : ri) if (r.getAllowFreeFormInput()) return a;
        }
        return null;
    }

    /** Ultimos avisos (del mas viejo al mas nuevo), filtrando por app y/o chat. */
    public static List<Aviso> lista(String app, String chat, int cuantos) {
        String fa = Correo.normal(app), fc = Correo.normal(chat);
        List<Aviso> r = new ArrayList<>();
        synchronized (recientes) {
            for (int i = recientes.size() - 1; i >= 0 && r.size() < cuantos; i--) {
                Aviso a = recientes.get(i);
                if (!fa.isEmpty() && !Correo.normal(a.app).contains(fa)) continue;
                if (!fc.isEmpty() && !Correo.normal(a.chat).contains(fc)) continue;
                r.add(0, a);
            }
        }
        return r;
    }

    /** El aviso mas reciente de ese chat que se pueda responder. */
    public static Aviso paraResponder(String chat) {
        String fc = Correo.normal(chat);
        synchronized (recientes) {
            Aviso parecido = null;
            for (int i = recientes.size() - 1; i >= 0; i--) {
                Aviso a = recientes.get(i);
                if (a.responder == null) continue;
                String c = Correo.normal(a.chat);
                if (c.equals(fc)) return a;
                if (parecido == null && (c.contains(fc) || fc.contains(c))) parecido = a;
            }
            return parecido;
        }
    }

    /** Responde con la respuesta rapida de la notificacion (como si se escribiera en ella). */
    public static void responde(Context c, Aviso a, String texto) throws PendingIntent.CanceledException {
        RemoteInput[] ri = a.responder.getRemoteInputs();
        Intent i = new Intent();
        Bundle b = new Bundle();
        for (RemoteInput r : ri) b.putCharSequence(r.getResultKey(), texto);
        RemoteInput.addResultsToIntent(ri, i, b);
        a.responder.actionIntent.send(c, 0, i);
    }
}
