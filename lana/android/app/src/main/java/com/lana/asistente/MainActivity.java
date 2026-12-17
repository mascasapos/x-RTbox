package com.lana.asistente;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** La pantalla de L.A.N.A: conversacion, voz, accesos y ajustes. */
public class MainActivity extends Activity implements Herramientas.Puente, Voz.Oyente {

    private static final int REQ_PERMISOS = 7;
    private static final Locale ES = new Locale("es", "ES");
    static final String MODELO_POR_DEFECTO = "claude-sonnet-5-5";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Agente agente;
    private Voz voz;
    private boolean ocupado = false, escuchando = false, demo = false;

    private LinearLayout conv;
    private ScrollView scroll;
    private EditText entrada;
    private TextView btnEnviar, btnVoz, btnAccesos, fecha;
    private TextView[] estados;
    private TextView respuesta;          // el mensaje de L.A.N.A que se esta escribiendo
    private float dp;
    private Typeface condensada;

    /** Lo que espera al usuario: permisos de Android o volver de los ajustes. */
    private interface Hecho {
        void hecho(boolean si);
    }

    private Hecho alPermiso, alVolver;
    private String accesoAlVolver;

    // =====================================================================
    //  Arranque
    // =====================================================================
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        dp = getResources().getDisplayMetrics().density;
        condensada = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        prefs = getSharedPreferences("ajustes", MODE_PRIVATE);
        conv = findViewById(R.id.conv);
        scroll = findViewById(R.id.scroll);
        entrada = findViewById(R.id.entrada);
        btnEnviar = findViewById(R.id.btnEnviar);
        btnVoz = findViewById(R.id.btnVoz);
        btnAccesos = findViewById(R.id.btnAccesos);
        fecha = findViewById(R.id.fecha);
        estados = new TextView[]{findViewById(R.id.estEspera), findViewById(R.id.estEscucha), findViewById(R.id.estPiensa), findViewById(R.id.estHabla)};
        btnEnviar.setOnClickListener(v -> {
            if (ocupado) cancela();
            else envia(entrada.getText().toString());
        });
        entrada.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                if (!ocupado) envia(entrada.getText().toString());
                return true;
            }
            return false;
        });
        btnVoz.setOnClickListener(v -> microfono());
        btnAccesos.setOnClickListener(v -> panelAccesos());
        findViewById(R.id.btnAjustes).setOnClickListener(v -> ajustes());
        voz = new Voz(this, this);
        creaAgente();
        estado("espera");
        String d = getIntent().getStringExtra("demo");
        if (d != null) {
            demo(d);
        } else {
            cargaPantalla();
            if (!Accesos.tiene(this, Accesos.CLAUDE)) bienvenida();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        fecha.setText(new SimpleDateFormat("EEE d MMM", ES).format(new Date()).replace(".", "").toUpperCase(ES));
        pintaAccesos();
        if (alVolver != null) {
            Hecho h = alVolver;
            alVolver = null;
            h.hecho(Accesos.tiene(this, accesoAlVolver));
        }
    }

    @Override
    protected void onDestroy() {
        voz.cierra();
        hilo.shutdownNow();
        super.onDestroy();
    }

    private void creaAgente() {
        Agente.Ajustes aj = new Agente.Ajustes();
        aj.modelo = prefs.getString("modelo", MODELO_POR_DEFECTO);
        aj.esfuerzo = prefs.getString("esfuerzo", "low");
        aj.web = prefs.getBoolean("web", true);
        aj.nombre = prefs.getString("nombre", "");
        Herramientas h = new Herramientas(this, this);
        agente = new Agente(new Claude(Caja.saca(this, "claude")), h, aj, getFilesDir());
        h.memoria(agente.memoria());
    }

    private int dp(float v) {
        return Math.round(v * dp);
    }

    // =====================================================================
    //  Estados (ESPERA · ESCUCHA · PIENSA · HABLA)
    // =====================================================================
    private void estado(String q) {
        int activo;
        String piensa = "思考\nPIENSA";
        switch (q) {
            case "escucha": activo = 1; break;
            case "piensa": activo = 2; break;
            case "busca": activo = 2; piensa = "検索\nBUSCA"; break;
            case "usa": activo = 2; piensa = "操作\nACTÚA"; break;
            case "habla": activo = 3; break;
            default: activo = 0;
        }
        estados[2].setText(piensa);
        for (int i = 0; i < estados.length; i++) {
            TextView t = estados[i];
            boolean on = i == activo;
            t.setBackgroundResource(on ? R.drawable.lleno : R.drawable.borde_flojo);
            t.setTextColor(getColor(on ? R.color.fondo : R.color.fantasma));
        }
    }

    // =====================================================================
    //  Conversacion en pantalla
    // =====================================================================
    private final List<String[]> pantalla = new ArrayList<>();   // {quien, texto}

    private TextView etiqueta(String t, int color, float sp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTypeface(condensada);
        v.setLetterSpacing(0.12f);
        v.setTextColor(getColor(color));
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return v;
    }

    private LinearLayout.LayoutParams anchoTotal(int arriba) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(arriba);
        return lp;
    }

    private void abajo() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void anotaYo(String t, boolean guardar) {
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.VERTICAL);
        fila.setGravity(Gravity.END);
        TextView e = etiqueta("TÚ ◂", R.color.tinta2, 10);
        e.setGravity(Gravity.END);
        fila.addView(e);
        TextView x = new TextView(this);
        x.setText(t);
        x.setTextColor(getColor(R.color.tinta));
        x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        x.setBackgroundResource(R.drawable.borde);
        x.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(3);
        lp.leftMargin = dp(40);
        fila.addView(x, lp);
        conv.addView(fila, anchoTotal(12));
        if (guardar) pantalla.add(new String[]{"yo", t});
        abajo();
    }

    private TextView anotaLana(String t, boolean guardar) {
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        View barra = new View(this);
        barra.setBackgroundColor(getColor(R.color.tinta));
        fila.addView(barra, new LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(9), 0, dp(20), 0);
        col.addView(etiqueta("▸ L.A.N.A", R.color.tinta2, 10));
        TextView x = new TextView(this);
        x.setText(t);
        x.setTextColor(getColor(R.color.tinta));
        x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        x.setLineSpacing(0, 1.1f);
        x.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(3);
        col.addView(x, lp);
        fila.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        conv.addView(fila, anchoTotal(12));
        if (guardar) pantalla.add(new String[]{"lana", t});
        abajo();
        return x;
    }

    private void anotaAccion(String t, boolean guardar) {
        TextView v = etiqueta("▸▸ " + t.toUpperCase(ES), R.color.tinta2, 11);
        v.setPadding(dp(12), 0, 0, 0);
        conv.addView(v, anchoTotal(8));
        if (guardar) pantalla.add(new String[]{"accion", t});
        abajo();
    }

    private void anotaError(String t, boolean guardar) {
        TextView v = new TextView(this);
        v.setText("警告 · " + t);
        v.setTypeface(condensada);
        v.setTextColor(getColor(R.color.fondo));
        v.setBackgroundResource(R.drawable.lleno);
        v.setPadding(dp(10), dp(6), dp(10), dp(6));
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        conv.addView(v, anchoTotal(10));
        if (guardar) pantalla.add(new String[]{"error", t});
        abajo();
    }

    private void anotaFuentes(List<String[]> fuentes, boolean guardar) {
        if (fuentes == null || fuentes.isEmpty()) return;
        StringBuilder t = new StringBuilder("FUENTES:");
        for (String[] f : fuentes) t.append("\n").append(f[0]);
        SpannableString s = new SpannableString(t);
        int pos = "FUENTES:".length();
        for (String[] f : fuentes) {
            pos += 1;
            s.setSpan(new URLSpan(f[1]), pos, pos + f[0].length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pos += f[0].length();
        }
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        v.setTextColor(getColor(R.color.tinta2));
        v.setLinkTextColor(getColor(R.color.tinta));
        v.setMovementMethod(LinkMovementMethod.getInstance());
        v.setPadding(dp(12), 0, 0, 0);
        conv.addView(v, anchoTotal(4));
        if (guardar) {
            StringBuilder g = new StringBuilder();
            for (String[] f : fuentes) g.append(f[0]).append('\u0001').append(f[1]).append('\u0002');
            pantalla.add(new String[]{"fuentes", g.toString()});
        }
    }

    private void guardaPantalla() {
        if (demo) return;
        List<Object> l = new ArrayList<>();
        for (int i = Math.max(0, pantalla.size() - 120); i < pantalla.size(); i++) l.add(Json.mapa("q", pantalla.get(i)[0], "t", pantalla.get(i)[1]));
        try (FileOutputStream o = new FileOutputStream(new File(getFilesDir(), "pantalla.json"))) {
            o.write(Json.escribe(l).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // sin guardar
        }
    }

    @SuppressWarnings("unchecked")
    private void cargaPantalla() {
        File f = new File(getFilesDir(), "pantalla.json");
        if (!f.exists()) return;
        try {
            Object o = Json.lee(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (Object x : (List<Object>) o) {
                Map<String, Object> m = (Map<String, Object>) x;
                String q = Json.texto(m, "q", ""), t = Json.texto(m, "t", "");
                pantalla.add(new String[]{q, t});
                switch (q) {
                    case "yo": anotaYo(t, false); break;
                    case "lana": anotaLana(t, false); break;
                    case "accion": anotaAccion(t, false); break;
                    case "error": anotaError(t, false); break;
                    case "fuentes": {
                        List<String[]> fs = new ArrayList<>();
                        for (String par : t.split("\u0002")) {
                            String[] p = par.split("\u0001");
                            if (p.length == 2) fs.add(p);
                        }
                        anotaFuentes(fs, false);
                        break;
                    }
                    default: break;
                }
            }
        } catch (Exception e) {
            pantalla.clear();
        }
    }

    // =====================================================================
    //  Preguntar
    // =====================================================================
    private void envia(String texto) {
        final String t = texto.trim();
        if (t.isEmpty() || ocupado) return;
        if (!Accesos.tiene(this, Accesos.CLAUDE)) {
            if (tarjetaClaude != null) {   // ya hay una pidiendolo: se ensena esa
                scroll.post(() -> scroll.smoothScrollTo(0, tarjetaClaude.getTop()));
                return;
            }
            tarjetaAcceso(Accesos.CLAUDE, "Para pensar y contestarte necesito mi cerebro.", si -> {
                if (si) envia(t);
            });
            return;
        }
        entrada.setText("");
        voz.calla();
        anotaYo(t, true);
        ocupado = true;
        btnEnviar.setText("停止\nPARAR");
        respuesta = null;
        agente.accesos(Accesos.resumen(this));
        final boolean hablar = prefs.getBoolean("voz", true);
        hilo.execute(() -> agente.pregunta(t, new Agente.Oyente() {
            @Override
            public void estado(String q) {
                ui.post(() -> MainActivity.this.estado(q));
            }

            @Override
            public void texto(String trozo) {
                if (hablar) voz.trozo(trozo);
                ui.post(() -> {
                    if (respuesta == null) respuesta = anotaLana("", false);
                    respuesta.append(trozo);
                    abajo();
                });
            }

            @Override
            public void herramienta(String nombre, Map<String, Object> entrada) {
                ui.post(() -> {
                    if (respuesta != null && respuesta.length() > 0) pantalla.add(new String[]{"lana", respuesta.getText().toString()});
                    respuesta = null;
                    anotaAccion(describe(nombre, entrada), true);
                });
            }

            @Override
            public void fin(String texto, List<String[]> fuentes) {
                if (hablar) voz.termina();
                ui.post(() -> {
                    if (respuesta == null && !texto.isEmpty()) respuesta = anotaLana(texto, false);
                    if (respuesta != null) pantalla.add(new String[]{"lana", respuesta.getText().toString()});
                    anotaFuentes(fuentes, true);
                    respuesta = null;
                    termina();
                });
            }

            @Override
            public void error(String m) {
                voz.calla();
                ui.post(() -> {
                    if (respuesta != null && respuesta.length() > 0) pantalla.add(new String[]{"lana", respuesta.getText().toString()});
                    respuesta = null;
                    anotaError(m, true);
                    termina();
                });
            }
        }));
    }

    private void termina() {
        ocupado = false;
        btnEnviar.setText("送信\nENVIAR");
        estado("espera");
        guardaPantalla();
        pintaAccesos();
    }

    private void cancela() {
        agente.cancela.set(true);
        voz.calla();
    }

    static String describe(String n, Map<String, Object> e) {
        switch (n) {
            case "pedir_acceso": return "pide acceso: " + Json.texto(e, "acceso", "");
            case "recordar": return "lo recuerda";
            case "olvidar": return "lo olvida";
            case "estado_movil": return "mira el móvil";
            case "buscar_contacto": return "busca a " + Json.texto(e, "nombre", "");
            case "leer_correo": return "lee el correo";
            case "enviar_correo": return "prepara un correo para " + Json.texto(e, "para", "");
            case "leer_mensajes": return "lee los mensajes";
            case "responder_mensaje": return "prepara la respuesta a " + Json.texto(e, "chat", "");
            case "whatsapp_nuevo": return "abre WhatsApp para " + Json.texto(e, "para", "");
            case "llamar": return "marca a " + Json.texto(e, "para", "");
            case "ver_calendario": return "mira el calendario";
            case "crear_evento": return "apunta «" + Json.texto(e, "titulo", "") + "»";
            case "poner_alarma": return String.format(Locale.ROOT, "alarma %02d:%02d", Json.numero(e, "hora", 0), Json.numero(e, "minuto", 0));
            case "temporizador": return "temporizador";
            case "abrir": return "abre " + Json.texto(e, "que", "");
            case "buscar_en": return "busca «" + Json.texto(e, "consulta", "") + "»";
            case "musica": return "música: " + Json.texto(e, "accion", "");
            case "volumen": return "volumen " + Json.numero(e, "nivel", 0) + " %";
            case "linterna": return Json.si(e, "encender", true) ? "enciende la linterna" : "apaga la linterna";
            case "ubicacion": return "mira dónde estás";
            default: return n;
        }
    }

    // =====================================================================
    //  Voz
    // =====================================================================
    private void microfono() {
        if (escuchando) {
            voz.dejaDeOir();
            escuchando = false;
            estado(ocupado ? "piensa" : "espera");
            return;
        }
        if (ocupado) return;
        if (!Accesos.tiene(this, Accesos.MICROFONO)) {
            tarjetaAcceso(Accesos.MICROFONO, "Para escucharte cuando pulses HABLAR.", si -> {
                if (si) microfono();
            });
            return;
        }
        if (!voz.puedeOir()) {
            Toast.makeText(this, "Este móvil no tiene reconocimiento de voz (instala la app de Google).", Toast.LENGTH_LONG).show();
            return;
        }
        escuchando = true;
        estado("escucha");
        voz.escucha();
    }

    @Override
    public void oyendo(String parcial) {
        ui.post(() -> entrada.setText(parcial));
    }

    @Override
    public void oido(String frase) {
        ui.post(() -> {
            escuchando = false;
            estado("espera");
            envia(frase);
        });
    }

    @Override
    public void sinOir(String porque) {
        ui.post(() -> {
            escuchando = false;
            estado(ocupado ? "piensa" : "espera");
            Toast.makeText(this, porque, Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void hablando(boolean si) {
        ui.post(() -> {
            if (si) estado("habla");
            else if (!ocupado && !escuchando) estado("espera");
        });
    }

    // =====================================================================
    //  Puente para las herramientas (llamado desde el hilo de L.A.N.A)
    // =====================================================================
    private boolean espera(java.util.function.Consumer<Hecho> que) {
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        final CountDownLatch fin = new CountDownLatch(1);
        final AtomicBoolean r = new AtomicBoolean(false);
        ui.post(() -> que.accept(si -> {
            r.set(si);
            fin.countDown();
        }));
        try {
            if (!fin.await(5, TimeUnit.MINUTES)) return false;
        } catch (InterruptedException e) {
            return false;
        }
        return r.get();
    }

    @Override
    public boolean pideAcceso(String acceso, String motivo) {
        return espera(h -> tarjetaAcceso(acceso, motivo, h));
    }

    @Override
    public boolean confirma(String titulo, String detalle, String boton) {
        return espera(h -> tarjetaConfirma(titulo, detalle, boton, h));
    }

    @Override
    public boolean abre(Intent i) {
        return espera(h -> {
            try {
                startActivity(i);
                h.hecho(true);
            } catch (ActivityNotFoundException | SecurityException e) {
                h.hecho(false);
            }
        });
    }

    // =====================================================================
    //  Tarjetas: pedir acceso y confirmar
    // =====================================================================
    private LinearLayout tarjeta(String cabecera) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackgroundResource(R.drawable.caja);
        TextView c = new TextView(this);
        c.setText(cabecera);
        c.setTypeface(condensada);
        c.setLetterSpacing(0.12f);
        c.setTextColor(getColor(R.color.fondo));
        c.setBackgroundResource(R.drawable.lleno);
        c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        c.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.addView(c, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        conv.addView(t, anchoTotal(12));
        abajo();
        return t;
    }

    private TextView parrafo(String s, float sp, int color) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(getColor(color));
        v.setPadding(dp(10), dp(8), dp(10), 0);
        return v;
    }

    private LinearLayout botones(LinearLayout t, String si, String no, Hecho h) {
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setPadding(dp(10), dp(10), dp(10), dp(10));
        TextView bSi = boton(si, true), bNo = boton(no, false);
        fila.addView(bSi, new LinearLayout.LayoutParams(0, dp(42), 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1);
        lp.leftMargin = dp(8);
        fila.addView(bNo, lp);
        t.addView(fila);
        final boolean[] usada = {false};
        bSi.setOnClickListener(v -> {
            if (usada[0]) return;
            usada[0] = true;
            h.hecho(true);
        });
        bNo.setOnClickListener(v -> {
            if (usada[0]) return;
            usada[0] = true;
            h.hecho(false);
        });
        return fila;
    }

    private TextView boton(String txt, boolean lleno) {
        TextView b = new TextView(this);
        b.setText(txt);
        b.setTypeface(condensada);
        b.setLetterSpacing(0.12f);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setBackgroundResource(lleno ? R.drawable.boton_lleno : R.drawable.boton);
        b.setTextColor(getColor(lleno ? R.color.fondo : R.color.tinta));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private void cierraTarjeta(LinearLayout t, LinearLayout fila, String resultado) {
        t.removeView(fila);
        TextView r = etiqueta(resultado, R.color.tinta, 12);
        r.setPadding(dp(10), dp(8), dp(10), dp(10));
        t.addView(r);
    }

    private LinearLayout tarjetaClaude;   // tarjeta abierta pidiendo la clave de Claude

    private void tarjetaAcceso(String acceso, String motivo, Hecho h0) {
        LinearLayout t = tarjeta("アクセス · L.A.N.A PIDE ACCESO: " + Accesos.nombre(acceso));
        final boolean esClaude = acceso.equals(Accesos.CLAUDE);
        if (esClaude) tarjetaClaude = t;
        Hecho h = si -> {
            if (esClaude && tarjetaClaude == t) tarjetaClaude = null;
            h0.hecho(si);
        };
        if (motivo != null && !motivo.isEmpty()) t.addView(parrafo("«" + motivo + "»", 16, R.color.tinta));
        t.addView(parrafo(Accesos.descripcion(acceso), 13, R.color.tinta2));
        final LinearLayout[] fila = new LinearLayout[1];
        fila[0] = botones(t, "CONCEDER", "AHORA NO", si -> {
            if (!si) {
                cierraTarjeta(t, fila[0], "✕ NO CONCEDIDO");
                h.hecho(false);
                return;
            }
            concede(acceso, ok -> {
                cierraTarjeta(t, fila[0], ok ? "✓ CONCEDIDO" : "✕ NO CONCEDIDO");
                pintaAccesos();
                if (ok && (acceso.equals(Accesos.CLAUDE))) creaAgente();
                h.hecho(ok);
            });
        });
    }

    private void tarjetaConfirma(String titulo, String detalle, String boton, Hecho h) {
        LinearLayout t = tarjeta("確認 · " + titulo);
        TextView d = parrafo(detalle, 15, R.color.tinta);
        d.setTextIsSelectable(true);
        t.addView(d);
        final LinearLayout[] fila = new LinearLayout[1];
        fila[0] = botones(t, boton, "NO", si -> {
            cierraTarjeta(t, fila[0], si ? "✓ " + boton : "✕ CANCELADO");
            h.hecho(si);
        });
    }

    // =====================================================================
    //  Conceder un acceso
    // =====================================================================
    private void concede(String acceso, Hecho h) {
        if (Accesos.tiene(this, acceso)) {
            h.hecho(true);
            return;
        }
        switch (acceso) {
            case Accesos.CLAUDE:
                dialogoClaude(h);
                return;
            case Accesos.CORREO:
                dialogoCorreo(h);
                return;
            case Accesos.MENSAJES: {
                Toast.makeText(this, "Activa L.A.N.A en la lista y vuelve", Toast.LENGTH_LONG).show();
                Intent i;
                if (Build.VERSION.SDK_INT >= 30) {
                    i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                    i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, new ComponentName(this, Avisos.class).flattenToString());
                } else {
                    i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                }
                accesoAlVolver = acceso;
                alVolver = h;
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    } catch (ActivityNotFoundException e2) {
                        alVolver = null;
                        h.hecho(false);
                    }
                }
                return;
            }
            default: {
                String[] p = Accesos.permisos(acceso);
                if (p.length == 0) {
                    h.hecho(false);
                    return;
                }
                accesoAlVolver = acceso;
                alPermiso = h;
                requestPermissions(p, REQ_PERMISOS);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] permisos, int[] res) {
        super.onRequestPermissionsResult(req, permisos, res);
        if (req != REQ_PERMISOS || alPermiso == null) return;
        Hecho h = alPermiso;
        alPermiso = null;
        boolean ok = Accesos.tiene(this, accesoAlVolver);
        if (!ok) {
            boolean bloqueado = true;
            for (String p : permisos) if (shouldShowRequestPermissionRationale(p)) bloqueado = false;
            if (bloqueado) {
                Toast.makeText(this, "Está bloqueado: actívalo en Permisos de L.A.N.A y vuelve", Toast.LENGTH_LONG).show();
                alVolver = h;
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                return;
            }
        }
        h.hecho(ok);
    }

    private EditText campo(String pista, boolean secreto) {
        EditText e = new EditText(this);
        e.setHint(pista);
        e.setTextColor(getColor(R.color.tinta));
        e.setBackgroundResource(R.drawable.campo);
        e.setPadding(dp(10), dp(10), dp(10), dp(10));
        e.setSingleLine(true);
        e.setInputType(secreto ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        return e;
    }

    private LinearLayout columna() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(8), dp(18), 0);
        return l;
    }

    private void dialogoClaude(Hecho h) {
        LinearLayout l = columna();
        TextView ex = parrafo("Pega tu clave de la API de Claude. Se crea en console.anthropic.com > API Keys. "
                + "El uso de la API se paga aparte de la suscripción de Claude. La clave se guarda cifrada en este móvil.", 13, R.color.tinta2);
        ex.setPadding(0, 0, 0, dp(10));
        l.addView(ex);
        EditText clave = campo("sk-ant-…", true);
        l.addView(clave);
        TextView estado = parrafo("", 13, R.color.tinta);
        estado.setPadding(0, dp(8), 0, 0);
        l.addView(estado);
        final boolean[] respondido = {false};
        AlertDialog d = new AlertDialog.Builder(this).setTitle("頭脳 · ACCESO A CLAUDE").setView(l)
                .setPositiveButton("COMPROBAR Y GUARDAR", null).setNegativeButton("AHORA NO", null).create();
        d.setOnDismissListener(x -> {
            if (!respondido[0]) {
                respondido[0] = true;
                h.hecho(false);
            }
        });
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String k = clave.getText().toString().trim();
            if (k.isEmpty()) return;
            estado.setText("Comprobando…");
            hilo.execute(() -> {
                try {
                    List<String[]> mods = new Claude(k).modelos();
                    ui.post(() -> {
                        Caja.pon(this, "claude", k);
                        guardaModelos(mods);
                        respondido[0] = true;
                        d.dismiss();
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    ui.post(() -> estado.setText(e.getMessage()));
                }
            });
        }));
        d.show();
    }

    private void guardaModelos(List<String[]> mods) {
        List<Object> l = new ArrayList<>();
        boolean actualEsta = false;
        String actual = prefs.getString("modelo", MODELO_POR_DEFECTO), sonnet = null;
        for (String[] m : mods) {
            l.add(Json.mapa("id", m[0], "n", m[1]));
            if (m[0].equals(actual)) actualEsta = true;
            if (sonnet == null && m[0].contains("sonnet")) sonnet = m[0];
        }
        SharedPreferences.Editor e = prefs.edit().putString("modelos", Json.escribe(l));
        if (!actualEsta && !mods.isEmpty()) e.putString("modelo", sonnet != null ? sonnet : mods.get(0)[0]);
        e.apply();
    }

    private void dialogoCorreo(Hecho h) {
        LinearLayout l = columna();
        TextView ex = parrafo("Tu dirección y una contraseña de aplicación (no la normal). Se guarda cifrada en este móvil.", 13, R.color.tinta2);
        ex.setPadding(0, 0, 0, dp(10));
        l.addView(ex);
        EditText email = campo("tu@gmail.com", false), clave = campo("contraseña de aplicación", true);
        l.addView(email);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        l.addView(clave, lp);
        TextView ayuda = parrafo(Correo.ayudaClave(Correo.cuenta("x@gmail.com", "")), 12, R.color.tinta2);
        ayuda.setPadding(0, dp(8), 0, 0);
        l.addView(ayuda);
        email.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(android.text.Editable s) {
                if (s.toString().contains("@")) ayuda.setText(Correo.ayudaClave(Correo.cuenta(s.toString(), "")));
            }
        });
        TextView estado = parrafo("", 13, R.color.tinta);
        estado.setPadding(0, dp(8), 0, 0);
        l.addView(estado);
        final boolean[] respondido = {false};
        AlertDialog d = new AlertDialog.Builder(this).setTitle("メール · ACCESO AL CORREO").setView(l)
                .setPositiveButton("COMPROBAR Y GUARDAR", null).setNegativeButton("AHORA NO", null).create();
        d.setOnDismissListener(x -> {
            if (!respondido[0]) {
                respondido[0] = true;
                h.hecho(false);
            }
        });
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String em = email.getText().toString().trim(), cl = clave.getText().toString();
            if (!em.contains("@") || cl.trim().isEmpty()) return;
            estado.setText("Entrando en tu correo…");
            hilo.execute(() -> {
                try {
                    new Correo().comprueba(Correo.cuenta(em, cl));
                    ui.post(() -> {
                        Caja.pon(this, "correo_email", em);
                        Caja.pon(this, "correo_clave", cl.replace(" ", ""));
                        respondido[0] = true;
                        d.dismiss();
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    ui.post(() -> estado.setText(e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            });
        }));
        d.show();
    }

    // =====================================================================
    //  Panel de accesos
    // =====================================================================
    private void pintaAccesos() {
        btnAccesos.setText("接続 ACCESOS " + Accesos.concedidos(this) + "/" + Accesos.TODOS.length);
    }

    private void panelAccesos() {
        LinearLayout l = columna();
        final AlertDialog[] dd = new AlertDialog[1];
        for (String id : Accesos.TODOS) {
            boolean si = Accesos.tiene(this, id);
            LinearLayout fila = new LinearLayout(this);
            fila.setOrientation(LinearLayout.VERTICAL);
            fila.setBackgroundResource(R.drawable.borde);
            fila.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout arriba = new LinearLayout(this);
            arriba.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = etiqueta(Accesos.japones(id) + "  " + Accesos.nombre(id), R.color.tinta, 14);
            arriba.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (si) {
                TextView ok = etiqueta("CONCEDIDO", R.color.fondo, 11);
                ok.setBackgroundResource(R.drawable.lleno);
                ok.setPadding(dp(8), dp(4), dp(8), dp(4));
                arriba.addView(ok);
            } else {
                Rayas r = new Rayas(this, null);
                arriba.addView(r, new LinearLayout.LayoutParams(dp(54), dp(20)));
            }
            fila.addView(arriba);
            TextView desc = parrafo(Accesos.descripcion(id), 12, R.color.tinta2);
            desc.setPadding(0, dp(4), 0, dp(6));
            fila.addView(desc);
            TextView b = boton(si ? quitarTexto(id) : "CONCEDER", !si);
            b.setPadding(dp(14), 0, dp(14), 0);
            fila.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            b.setOnClickListener(v -> {
                if (dd[0] != null) dd[0].dismiss();
                if (si) quita(id);
                else concede(id, ok -> {
                    pintaAccesos();
                    if (ok && id.equals(Accesos.CLAUDE)) creaAgente();
                    panelAccesos();
                });
            });
            l.addView(fila, anchoTotal(8));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        dd[0] = new AlertDialog.Builder(this).setTitle("接続 · ACCESOS DE L.A.N.A").setView(sv).setPositiveButton("CERRAR", null).show();
    }

    private static String quitarTexto(String id) {
        switch (id) {
            case Accesos.CLAUDE:
            case Accesos.CORREO: return "QUITAR";
            default: return "GESTIONAR EN AJUSTES";
        }
    }

    private void quita(String id) {
        switch (id) {
            case Accesos.CLAUDE:
                Caja.quita(this, "claude");
                creaAgente();
                break;
            case Accesos.CORREO:
                Caja.quita(this, "correo_email");
                Caja.quita(this, "correo_clave");
                break;
            case Accesos.MENSAJES:
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (ActivityNotFoundException e) {
                    // nada
                }
                break;
            default:
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
        pintaAccesos();
    }

    // =====================================================================
    //  Ajustes
    // =====================================================================
    @SuppressWarnings("unchecked")
    private void ajustes() {
        LinearLayout l = columna();
        l.addView(etiqueta("TU NOMBRE", R.color.tinta2, 11));
        EditText nombre = campo("Cómo quieres que te llame", false);
        nombre.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nombre.setText(prefs.getString("nombre", ""));
        l.addView(nombre, anchoTotal(4));

        TextView tm = etiqueta("CEREBRO (MODELO DE CLAUDE)", R.color.tinta2, 11);
        l.addView(tm, anchoTotal(14));
        RadioGroup modelos = new RadioGroup(this);
        List<String[]> lista = new ArrayList<>();
        try {
            for (Object o : (List<Object>) Json.lee(prefs.getString("modelos", "[]"))) {
                Map<String, Object> m = (Map<String, Object>) o;
                lista.add(new String[]{Json.texto(m, "id", ""), Json.texto(m, "n", "")});
            }
        } catch (RuntimeException e) {
            // sin lista
        }
        if (lista.isEmpty()) {
            lista.add(new String[]{"claude-sonnet-5-5", "Claude Sonnet 5.5"});
            lista.add(new String[]{"claude-haiku-5-5", "Claude Haiku 5.5"});
            lista.add(new String[]{"claude-opus-5-5", "Claude Opus 5.5"});
        }
        String actual = prefs.getString("modelo", MODELO_POR_DEFECTO);
        for (String[] m : lista) {
            if (!m[0].contains("sonnet") && !m[0].contains("haiku") && !m[0].contains("opus")) continue;
            RadioButton r = new RadioButton(this);
            r.setText(m[1] + (m[0].contains("haiku") ? "  · rápida y barata" : m[0].contains("sonnet") ? "  · equilibrada" : m[0].contains("opus") ? "  · la más lista, más cara" : ""));
            r.setTag(m[0]);
            r.setTextColor(getColor(R.color.tinta));
            modelos.addView(r);
            if (m[0].equals(actual)) r.setChecked(true);
        }
        l.addView(modelos);

        l.addView(etiqueta("RESPUESTAS", R.color.tinta2, 11), anchoTotal(14));
        RadioGroup vel = new RadioGroup(this);
        RadioButton rap = new RadioButton(this), pen = new RadioButton(this);
        rap.setText("Rápidas (para hablar)");
        pen.setText("Más pensadas (tardan más)");
        rap.setTextColor(getColor(R.color.tinta));
        pen.setTextColor(getColor(R.color.tinta));
        vel.addView(rap);
        vel.addView(pen);
        (prefs.getString("esfuerzo", "low").equals("low") ? rap : pen).setChecked(true);
        l.addView(vel);

        CheckBox hablar = new CheckBox(this), web = new CheckBox(this);
        hablar.setText("Leer las respuestas en voz alta");
        web.setText("Buscar en internet cuando haga falta");
        hablar.setTextColor(getColor(R.color.tinta));
        web.setTextColor(getColor(R.color.tinta));
        hablar.setChecked(prefs.getBoolean("voz", true));
        web.setChecked(prefs.getBoolean("web", true));
        l.addView(hablar, anchoTotal(10));
        l.addView(web);

        TextView memoria = boton("VER LO QUE RECUERDA", false), borraConv = boton("BORRAR LA CONVERSACIÓN", false), borraMem = boton("BORRAR SU MEMORIA", false);
        for (TextView b : new TextView[]{memoria, borraConv, borraMem}) l.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)) {{
            topMargin = dp(8);
        }});
        memoria.setOnClickListener(v -> {
            List<String> n = agente.memoria().notas();
            new AlertDialog.Builder(this).setTitle("記憶 · LO QUE RECUERDA").setMessage(n.isEmpty() ? "Todavía nada." : "· " + String.join("\n· ", n)).setPositiveButton("CERRAR", null).show();
        });
        borraConv.setOnClickListener(v -> {
            if (ocupado) return;
            agente.olvidaConversacion();
            pantalla.clear();
            conv.removeAllViews();
            guardaPantalla();
            Toast.makeText(this, "Conversación borrada", Toast.LENGTH_SHORT).show();
        });
        borraMem.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("¿Borrar su memoria?").setMessage("Olvidará todo lo que sabe de ti.")
                .setPositiveButton("BORRAR", (d2, w) -> agente.memoria().borraTodo()).setNegativeButton("NO", null).show());

        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        new AlertDialog.Builder(this).setTitle("設定 · AJUSTES").setView(sv)
                .setPositiveButton("GUARDAR", (d, w) -> {
                    SharedPreferences.Editor e = prefs.edit();
                    e.putString("nombre", nombre.getText().toString().trim());
                    View marcado = modelos.findViewById(modelos.getCheckedRadioButtonId());
                    if (marcado != null) e.putString("modelo", (String) marcado.getTag());
                    e.putString("esfuerzo", rap.isChecked() ? "low" : "medium");
                    e.putBoolean("voz", hablar.isChecked());
                    e.putBoolean("web", web.isChecked());
                    e.apply();
                    if (!hablar.isChecked()) voz.calla();
                    if (!ocupado) creaAgente();
                })
                .setNegativeButton("CANCELAR", null).show();
    }

    // =====================================================================
    //  Primera vez
    // =====================================================================
    private void bienvenida() {
        anotaLana("Hola. Soy L.A.N.A, tu asistente. Para pensar necesito mi cerebro: acceso a Claude con tu clave de la API. "
                + "Después te iré pidiendo lo demás (correo, mensajes, agenda…) cuando haga falta, y tú decides.", false);
        tarjetaAcceso(Accesos.CLAUDE, "Para poder pensar y contestarte.", si -> {
            if (si) anotaLana("Listo, ya pienso. Pídeme lo que quieras, escribiendo o con HABLAR. ¿Cómo quieres que te llame?", true);
        });
    }

    // =====================================================================
    //  Demostracion (para las capturas de la compilacion; no guarda nada)
    // =====================================================================
    private void demo(String que) {
        demo = true;
        switch (que) {
            case "accesos":
                ui.postDelayed(this::panelAccesos, 400);
                return;
            case "ajustes":
                ui.postDelayed(this::ajustes, 400);
                return;
            case "inicio":
                bienvenida();
                return;
            default:
                anotaYo("¿Tengo algo importante en el correo?", false);
                anotaAccion("lee el correo", false);
                anotaLana("Tienes dos sin leer. Ana pregunta si quedáis el viernes a las nueve, y del banco te llega el recibo de diciembre: 42,50 €.", false);
                anotaYo("Dile a Ana que sí, que llevo el postre", false);
                anotaAccion("prepara un correo para ana@ejemplo.es", false);
                tarjetaConfirma("ENVIAR CORREO", "Para: ana@ejemplo.es\nAsunto: Re: Cena del viernes\n\n¡Sí! Allí estaré a las nueve. Llevo el postre.", "ENVIAR", si -> {
                });
                anotaYo("Y mira si me ha escrito Pablo por WhatsApp", false);
                tarjetaAcceso(Accesos.MENSAJES, "Para leer los WhatsApp que te llegan y ver si Pablo te ha escrito.", si -> {
                });
                estado("habla");
        }
    }
}
