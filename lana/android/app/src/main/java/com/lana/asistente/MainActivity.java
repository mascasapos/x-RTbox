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
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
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
    private ExecutorService hilo;
    private SharedPreferences prefs;
    private Nucleo nucleo;
    private Voz voz;
    private boolean escuchando = false, demo = false;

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

    // ---- oido propio, huella de voz y registro
    static final String TAG = "LANA-voz";
    private Oido oido;
    private ExecutorService hiloVoz;
    private boolean avisadoSinTuberia;
    private int versionPintada;
    private boolean registrando, regEnPausa;
    private final ArrayDeque<Integer> regPendientes = new ArrayDeque<>();
    private Huella.Frase[] regFrases;
    private float[][] regVectores;
    private int regFallos, regRepeticiones;
    private String prueba;          // modo de prueba de voz (ficheros en vez de microfono)

    // ---- modo conversacion (pantalla tenue con la burbuja)
    static final String PISTA = "TOCA LA BURBUJA PARA HABLAR · ARRÁSTRALA PARA MOVERLA";
    private View escenario;
    private TextView escEstado, escAviso, escTu, escLana, escPista;
    private ScrollView escScroll;
    private Burbuja burbuja;
    private boolean enEscena;
    private final Runnable salida = () -> {
        if (puedeSalir()) ocultaEscena();
    };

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
            if (nucleo.ocupado) cancela();
            else envia(entrada.getText().toString());
        });
        entrada.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                if (!nucleo.ocupado) envia(entrada.getText().toString());
                return true;
            }
            return false;
        });
        btnVoz.setOnClickListener(v -> microfono());
        btnAccesos.setOnClickListener(v -> panelAccesos());
        findViewById(R.id.btnAjustes).setOnClickListener(v -> ajustes());
        nucleo = Nucleo.de(this);
        voz = nucleo.voz;
        oido = nucleo.oido;
        hilo = nucleo.hilo;
        hiloVoz = nucleo.hiloVoz;
        pantalla = nucleo.pantalla;
        nucleo.oyenteVoz = this;
        preparaEscena();
        estado(nucleo.ocupado ? "piensa" : "espera");
        String d = getIntent().getStringExtra("demo"), pv = getIntent().getStringExtra("prueba_voz");
        if (d != null) {
            demo(d);
        } else if (pv != null) {
            pruebaVoz(pv);
        } else {
            pintaPantalla();
            if (!prefs.getBoolean("bienvenida_sin_ia", false)) {
                prefs.edit().putBoolean("bienvenida_sin_ia", true).apply();
                bienvenida();
            }
            extras(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        extras(i);
    }

    /** Lo que llega de la burbuja flotante: una orden de voz propia, o pruebas de la compilacion. */
    private void extras(Intent i) {
        String orden = i.getStringExtra("orden");
        if (orden != null) {
            i.removeExtra("orden");
            ui.postDelayed(() -> envia(orden), 300);
        }
        String pp = i.getStringExtra("prueba_pantalla");
        if (pp != null) {
            i.removeExtra("prueba_pantalla");
            pruebaPantalla(pp);
        }
        String pf = i.getStringExtra("prueba_flotante");
        if (pf != null) {
            i.removeExtra("prueba_flotante");
            nucleo.prueba = pf;
            File d = getExternalFilesDir("voces");
            oido.pruebas.clear();
            oido.pruebas.add(new File(d, pf + "-pru.wav"));
            prefs.edit().putBoolean("flotante", true).apply();
            arrancaFlotante();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        nucleo.actividad = this;
        nucleo.oyenteVoz = this;
        nucleo.visible(true);
        if (!demo && prueba == null && versionPintada != nucleo.versionPantalla) {   // la burbuja ha hablado mientras no mirabas
            conv.removeAllViews();
            pintaPantalla();
        }
        Nucleo.Pendiente pa = nucleo.tomaPendiente();
        if (pa != null) tarjetaAcceso(pa.acceso, pa.motivo, si -> pa.hecho.accept(si));
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (nucleo.actividad == this) nucleo.actividad = null;
        if (enEscena) ocultaEscena();
        nucleo.visible(false);
    }

    /** Prueba de la compilacion: se va atras y usa la pantalla de la app que queda delante (pasos separados por «;»). */
    private void pruebaPantalla(String pasos) {
        moveTaskToBack(true);
        new Thread(() -> {
            for (String paso : pasos.split(";")) {
                try {
                    Thread.sleep(2500);
                    String r;
                    if (paso.equals("leer")) r = nucleo.herramientas.ejecuta("ver_pantalla", Json.mapa("pregunta", "leer"));
                    else if (paso.equals("captura")) {
                        Pantalla p = Pantalla.activa;
                        byte[] j = p == null ? null : p.captura();
                        r = j == null ? "sin captura" : "captura de " + j.length + " bytes";
                    } else {
                        String[] a = paso.split(":", 2);
                        r = nucleo.herramientas.ejecuta("usar_pantalla", a.length > 1 ? Json.mapa("accion", a[0], "texto", a[1]) : Json.mapa("accion", a[0]));
                    }
                    Log.i(TAG, "pantalla prueba " + paso + " -> " + r.replace('\n', '|'));
                } catch (Exception e) {
                    Log.w(TAG, "pantalla prueba " + paso + " -> error " + e);
                }
            }
            Log.i(TAG, "pantalla prueba terminada");
        }, "lana-prueba-pantalla").start();
    }

    /** Pone en marcha la burbuja flotante (tiene que ser con la pantalla de L.A.N.A delante, por el micrófono). */
    private void arrancaFlotante() {
        if (!prefs.getBoolean("flotante", false) || !Accesos.tiene(this, Accesos.FLOTAR) || !Accesos.tiene(this, Accesos.MICROFONO)) return;
        try {
            startForegroundService(new Intent(this, Flotante.class));
        } catch (RuntimeException e) {
            Log.w(TAG, "no arranca la burbuja flotante: " + e);
        }
    }

    private void paraFlotante() {
        stopService(new Intent(this, Flotante.class));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (registrando) cancelaRegistro();
        if (oido.escuchando()) {
            oido.cancela();
            escuchando = false;
            estado(nucleo.ocupado ? "piensa" : "espera");
        }
    }

    @Override
    public void onBackPressed() {
        if (enEscena) sal();
        else super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        arrancaFlotante();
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
        if (nucleo.oyenteVoz == this) nucleo.oyenteVoz = null;
        if (nucleo.actividad == this) nucleo.actividad = null;
        super.onDestroy();
    }

    private void creaAgente() {
        nucleo.creaAgente();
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
            case "comprueba": activo = 2; piensa = "声紋\nCOMPRUEBA"; break;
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
        String[] txt = {"待機\nESPERA", "聴取\nESCUCHA", piensa, "発話\nHABLA"};
        escEstado.setText(txt[activo]);
        burbuja.modo(activo == 1 ? Burbuja.Modo.ESCUCHA : activo == 2 ? Burbuja.Modo.PIENSA : activo == 3 ? Burbuja.Modo.HABLA : Burbuja.Modo.ESPERA);
        if (enEscena) {
            if (activo == 0) programaSalida();
            else ui.removeCallbacks(salida);
        }
    }

    // =====================================================================
    //  Conversacion en pantalla
    // =====================================================================
    private List<String[]> pantalla;   // {quien, texto}: la del nucleo, compartida con la burbuja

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
        nucleo.guardaPantalla();
    }

    /** Pinta la conversacion guardada (la de la pantalla y la de la burbuja). */
    private void pintaPantalla() {
        versionPintada = nucleo.versionPantalla;
        for (String[] e : new ArrayList<>(pantalla)) {
            String q = e[0], t = e[1];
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
    }

    // =====================================================================
    //  Preguntar
    // =====================================================================
    private void envia(String texto) {
        final String t = texto.trim();
        if (t.isEmpty() || nucleo.ocupado) return;
        int orden = Ordenes.de(t);
        if (orden != Ordenes.NINGUNA) {           // el registro de voz lo lleva ella sola, sin Claude
            entrada.setText("");
            anotaYo(t, true);
            if (orden == Ordenes.REGISTRO) iniciaRegistro();
            else pideBorrarRegistro();
            return;
        }
        entrada.setText("");
        voz.calla();
        anotaYo(t, true);
        muestraEscena();
        escAviso.setVisibility(View.GONE);
        escTu.setText("TÚ ◂ " + t);
        escLana.setText("");
        nucleo.ocupado = true;
        btnEnviar.setText("停止\nPARAR");
        respuesta = null;
        final boolean hablar = prefs.getBoolean("voz", true);
        hilo.execute(() -> nucleo.responde(t, "pantalla", new Agente.Oyente() {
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
                    escLana.append(trozo);
                    escScroll.post(() -> escScroll.fullScroll(View.FOCUS_DOWN));
                });
            }

            @Override
            public void herramienta(String nombre, Map<String, Object> entrada) {
                ui.post(() -> {
                    if (respuesta != null && respuesta.length() > 0) pantalla.add(new String[]{"lana", respuesta.getText().toString()});
                    respuesta = null;
                    anotaAccion(describe(nombre, entrada), true);
                    aviso("▸▸ " + describe(nombre, entrada).toUpperCase(ES));
                    if (escLana.length() > 0) escLana.append("\n\n");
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
                    escLana.setText(m);
                    termina();
                });
            }
        }));
    }

    private void termina() {
        nucleo.ocupado = false;
        btnEnviar.setText("送信\nENVIAR");
        estado("espera");
        guardaPantalla();
        pintaAccesos();
    }

    private void cancela() {
        nucleo.agente.cancela.set(true);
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
            case "buscar_archivo": return "busca en su archivo «" + Json.texto(e, "consulta", "") + "»";
            case "modo_burbuja": return Json.si(e, "activar", true) ? "modo burbuja" + (Json.texto(e, "abrir", "").isEmpty() ? "" : " sobre " + Json.texto(e, "abrir", "")) : "quita la burbuja";
            case "ver_pantalla": return "mira la pantalla";
            case "usar_pantalla": {
                String a = Json.texto(e, "accion", ""), t = Json.texto(e, "texto", "");
                return a.equals("pulsar") ? "pulsa «" + t + "»" : a.equals("escribir") ? "escribe en la pantalla" : "pantalla: " + a;
            }
            default: return n;
        }
    }

    // =====================================================================
    //  Voz
    // =====================================================================
    private void microfono() {
        if (registrando) {
            if (oido.escuchando()) oido.para();
            else if (regEnPausa) {
                regEnPausa = false;
                siguienteFrase();
            }
            return;
        }
        if (oido.escuchando()) {
            oido.para();
            return;
        }
        if (escuchando) {
            voz.dejaDeOir();
            escuchando = false;
            estado(nucleo.ocupado ? "piensa" : "espera");
            return;
        }
        if (nucleo.ocupado) {
            burbuja.sacude();
            return;
        }
        if (!Accesos.tiene(this, Accesos.MICROFONO)) {
            tarjetaAcceso(Accesos.MICROFONO, "Para escucharte cuando pulses HABLAR o toques mi burbuja.", si -> {
                if (si) microfono();
            });
            return;
        }
        voz.calla();
        muestraEscena();
        if (prueba != null || usaTuberia()) escuchaOrden();
        else escuchaSistema();
    }

    /** ¿Puedo grabar yo y pasarle el audio al reconocimiento del movil? (Android 13+) */
    private boolean usaTuberia() {
        return Oido.puedeTranscribir(this) && !prefs.getBoolean("sin_tuberia", false);
    }

    /** Moviles antiguos: escucha el reconocimiento de voz del sistema (no se puede comprobar quien habla). */
    private void escuchaSistema() {
        if (!voz.puedeOir()) {
            Toast.makeText(this, "Este móvil no tiene reconocimiento de voz (instala la app de Google).", Toast.LENGTH_LONG).show();
            return;
        }
        if (perfil() != null && !avisadoSinTuberia) {
            avisadoSinTuberia = true;
            anotaAccion("en este móvil no puedo comprobar tu voz al escucharte", false);
        }
        escuchando = true;
        estado("escucha");
        escTu.setText("");
        voz.escucha();
    }

    @Override
    public void oyendo(String parcial) {
        ui.post(() -> {
            entrada.setText(parcial);
            escTu.setText("TÚ ◂ " + parcial);
        });
    }

    @Override
    public void oido(String frase) {
        ui.post(() -> {
            escuchando = false;
            estado("espera");
            entrada.setText("");
            envia(frase);
        });
    }

    @Override
    public void sinOir(String porque) {
        ui.post(() -> {
            escuchando = false;
            estado(nucleo.ocupado ? "piensa" : "espera");
            if (enEscena) aviso(porque);
            else Toast.makeText(this, porque, Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void hablando(boolean si) {
        ui.post(() -> {
            if (si) estado("habla");
            else if (!nucleo.ocupado && !escuchando) estado("espera");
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

    @Override
    public boolean flota(boolean activar) {
        if (!activar) {
            ui.post(() -> {
                prefs.edit().putBoolean("flotante", false).apply();
                paraFlotante();
                pintaAccesos();
            });
            return true;
        }
        return espera(h -> {
            Runnable listo = () -> {
                prefs.edit().putBoolean("flotante", true).apply();
                arrancaFlotante();
                pintaAccesos();
                h.hecho(true);
            };
            if (Accesos.tiene(this, Accesos.FLOTAR) && Accesos.tiene(this, Accesos.MICROFONO)) listo.run();
            else tarjetaAcceso(Accesos.FLOTAR, "Para flotar encima de tus apps.", si -> {
                if (si && Accesos.tiene(this, Accesos.FLOTAR) && Accesos.tiene(this, Accesos.MICROFONO)) listo.run();
                else h.hecho(false);
            });
        });
    }

    @Override
    public void escondeBurbuja(boolean esconder) {
        nucleo.escondeBurbuja(esconder);
    }

    // =====================================================================
    //  Tarjetas: pedir acceso y confirmar
    // =====================================================================
    private LinearLayout tarjeta(String cabecera) {
        if (enEscena) ocultaEscena();          // las tarjetas se ven y se pulsan en la pantalla normal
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
                if (ok) creaAgente();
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
            case Accesos.GROQ:
            case Accesos.NVIDIA:
                dialogoNube(acceso, h);
                return;
            case Accesos.CORREO:
                dialogoCorreo(h);
                return;
            case Accesos.FLOTAR: {
                if (!Accesos.tiene(this, Accesos.MICROFONO)) {      // la burbuja escucha: primero el microfono
                    concede(Accesos.MICROFONO, ok -> {
                        if (ok) concede(Accesos.FLOTAR, h);
                        else h.hecho(false);
                    });
                    return;
                }
                Toast.makeText(this, "Activa «Mostrar sobre otras apps» para L.A.N.A y vuelve", Toast.LENGTH_LONG).show();
                accesoAlVolver = acceso;
                alVolver = ok -> {
                    if (ok) {
                        prefs.edit().putBoolean("flotante", true).apply();
                        arrancaFlotante();
                        // el aviso fijo de la burbuja se ve mejor con permiso de notificaciones (Android 13+)
                        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_PERMISOS + 1);
                    }
                    h.hecho(ok);
                };
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (ActivityNotFoundException e) {
                    alVolver = null;
                    h.hecho(false);
                }
                return;
            }
            case Accesos.PANTALLA: {
                // Android protege la accesibilidad de las apps instaladas a mano: a veces hay que «permitir ajustes restringidos» antes
                new AlertDialog.Builder(this).setTitle("画面 · VER LA PANTALLA")
                        .setMessage("1. Pulsa ACTIVAR: se abren los ajustes de Accesibilidad.\n2. Busca «L.A.N.A (ver la pantalla)» (a veces dentro de «Apps descargadas» "
                                + "o «Servicios instalados») y actívalo.\n\nSi Android dice «Ajuste restringido»: vuelve aquí, pulsa AJUSTES RESTRINGIDOS, toca los tres "
                                + "puntos de arriba a la derecha > «Permitir ajustes restringidos», y prueba otra vez ACTIVAR.")
                        .setPositiveButton("ACTIVAR", (d, w) -> {
                            accesoAlVolver = acceso;
                            alVolver = h;
                            Toast.makeText(this, "Activa «L.A.N.A (ver la pantalla)» y vuelve", Toast.LENGTH_LONG).show();
                            try {
                                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                            } catch (ActivityNotFoundException e) {
                                alVolver = null;
                                h.hecho(false);
                            }
                        })
                        .setNeutralButton("AJUSTES RESTRINGIDOS", (d, w) -> {
                            accesoAlVolver = acceso;
                            alVolver = ok -> {
                                if (ok) h.hecho(true);
                                else concede(acceso, h);       // vuelve a explicar y a ofrecer ACTIVAR
                            };
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                        })
                        .setNegativeButton("AHORA NO", (d, w) -> h.hecho(false))
                        .setCancelable(false).show();
                return;
            }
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
            new Thread(() -> {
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
            }).start();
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
            new Thread(() -> {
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
            }).start();
        }));
        d.show();
    }

    /** Groq o NVIDIA: explica como sacar la clave gratis, la comprueba con una pregunta minima y la guarda cifrada. */
    private void dialogoNube(String acceso, Hecho h) {
        final boolean esGroq = acceso.equals(Accesos.GROQ);
        final String nombre = Accesos.nombreCorto(acceso), url = esGroq ? "https://console.groq.com/keys" : "https://build.nvidia.com";
        LinearLayout l = columna();
        TextView ex = parrafo(esGroq
                ? "1. Entra en console.groq.com (vale tu cuenta de Google; no pide tarjeta).\n2. Ve a API Keys y pulsa «Create API Key».\n3. Copia la clave (empieza por gsk_) y pégala aquí.\n\n"
                + "Es gratis, con un límite diario. Lo sencillo lo sigo haciendo yo sola; solo lo complicado se manda a Groq."
                : "1. Entra en build.nvidia.com y crea una cuenta gratis (no pide tarjeta).\n2. Abre un modelo Nemotron y pulsa «Get API Key».\n3. Copia la clave (empieza por nvapi-) y pégala aquí.\n\n"
                + "Es un servicio de prueba: NVIDIA puede guardar lo que se le manda. Solo lo uso de reserva, cuando Groq falla o se agota.", 13, R.color.tinta2);
        ex.setPadding(0, 0, 0, dp(10));
        l.addView(ex);
        TextView abrir = boton("ABRIR " + (esGroq ? "CONSOLE.GROQ.COM" : "BUILD.NVIDIA.COM"), false);
        l.addView(abrir, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
        abrir.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, url, Toast.LENGTH_LONG).show();
            }
        });
        EditText clave = campo(esGroq ? "gsk_…" : "nvapi-…", true);
        l.addView(clave, anchoTotal(10));
        TextView estado = parrafo("", 13, R.color.tinta);
        estado.setPadding(0, dp(8), 0, 0);
        l.addView(estado);
        final boolean[] respondido = {false};
        AlertDialog d = new AlertDialog.Builder(this).setTitle(Accesos.japones(acceso) + " · " + Accesos.nombre(acceso)).setView(l)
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
            estado.setText("Comprobando con " + nombre + "…");
            String base = esGroq ? Nube.GROQ : Nube.NVIDIA;
            new Thread(() -> {
                try {
                    List<String> ids = new ArrayList<>();
                    try {
                        for (String[] m : new Nube(nombre, base, k, new ArrayList<>()).modelos()) ids.add(m[0]);
                    } catch (Claude.ErrorApi e) {
                        if (e.codigo == 401 || e.codigo == 403) throw e;
                    }
                    List<String> elegidos = Nube.elige(ids, esGroq);
                    if (elegidos.isEmpty()) elegidos = new ArrayList<>(java.util.Arrays.asList(esGroq ? Nucleo.GROQ_POR_DEFECTO : Nucleo.NVIDIA_POR_DEFECTO));
                    Nube n = new Nube(nombre, base, k, elegidos);
                    String usado = n.prueba();
                    List<String> orden = new ArrayList<>();
                    orden.add(usado);
                    for (String m : elegidos) if (!m.equals(usado)) orden.add(m);
                    ui.post(() -> {
                        Caja.pon(this, acceso, k);
                        prefs.edit().putString(acceso + "_modelos", Json.escribe(orden)).apply();
                        creaAgente();
                        respondido[0] = true;
                        d.dismiss();
                        Toast.makeText(this, nombre + " conectado (" + usado + ")", Toast.LENGTH_SHORT).show();
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    ui.post(() -> estado.setText(e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }).start();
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
                    if (ok) creaAgente();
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
            case Accesos.GROQ:
            case Accesos.NVIDIA:
            case Accesos.CORREO:
            case Accesos.FLOTAR: return "QUITAR";
            case Accesos.PANTALLA: return "DESACTIVAR EN ACCESIBILIDAD";
            default: return "GESTIONAR EN AJUSTES";
        }
    }

    private void quita(String id) {
        switch (id) {
            case Accesos.CLAUDE:
            case Accesos.GROQ:
            case Accesos.NVIDIA:
                Caja.quita(this, id);
                creaAgente();
                break;
            case Accesos.CORREO:
                Caja.quita(this, "correo_email");
                Caja.quita(this, "correo_clave");
                break;
            case Accesos.FLOTAR:
                prefs.edit().putBoolean("flotante", false).apply();
                paraFlotante();
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (ActivityNotFoundException e) {
                    // nada
                }
                break;
            case Accesos.PANTALLA:
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (ActivityNotFoundException e) {
                    // nada
                }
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

        l.addView(etiqueta("PARA LO COMPLICADO", R.color.tinta2, 11), anchoTotal(14));
        TextView ec = parrafo("Lo sencillo lo hago yo sola en el móvil, sin IA y gratis. " + (Accesos.tiene(this, Accesos.GROQ) ? "Groq conectado. " : "Groq sin conectar. ")
                + (Accesos.tiene(this, Accesos.NVIDIA) ? "Nemotron conectado. " : "") + (Accesos.tiene(this, Accesos.CLAUDE) ? "Claude conectado." : ""), 13, R.color.tinta);
        ec.setPadding(0, dp(4), 0, 0);
        l.addView(ec);
        RadioGroup cerebroG = new RadioGroup(this);
        RadioButton rGratis = new RadioButton(this), rClaude = new RadioButton(this);
        rGratis.setText("Gratis: Groq (y Nemotron si falla)");
        rClaude.setText("Claude (de pago)");
        rGratis.setTextColor(getColor(R.color.tinta));
        rClaude.setTextColor(getColor(R.color.tinta));
        cerebroG.addView(rGratis);
        cerebroG.addView(rClaude);
        (prefs.getString("cerebro", "gratis").equals("claude") ? rClaude : rGratis).setChecked(true);
        l.addView(cerebroG);
        TextView tm = etiqueta("MODELO DE CLAUDE (SI LO USAS)", R.color.tinta2, 11);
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

        l.addView(etiqueta("RESPUESTAS DE CLAUDE", R.color.tinta2, 11), anchoTotal(14));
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

        CheckBox hablar = new CheckBox(this), web = new CheckBox(this), flota = new CheckBox(this);
        flota.setText("Burbuja flotante: seguir contigo encima de otras apps (WhatsApp…)");
        flota.setTextColor(getColor(R.color.tinta));
        flota.setChecked(prefs.getBoolean("flotante", false) && Accesos.tiene(this, Accesos.FLOTAR));
        hablar.setText("Leer las respuestas en voz alta");
        web.setText("Buscar en internet cuando haga falta");
        hablar.setTextColor(getColor(R.color.tinta));
        web.setTextColor(getColor(R.color.tinta));
        hablar.setChecked(prefs.getBoolean("voz", true));
        web.setChecked(prefs.getBoolean("web", true));
        l.addView(hablar, anchoTotal(10));
        l.addView(web);
        l.addView(flota);

        final AlertDialog[] dd = new AlertDialog[1];
        l.addView(etiqueta("TU VOZ (SOLO TE HACE CASO A TI)", R.color.tinta2, 11), anchoTotal(16));
        Huella.Perfil pv = perfil();
        String estadoVoz;
        if (pv == null) estadoVoz = "Sin registrar. Di «Lana, inicia registro de voz» y lee seis frases.";
        else {
            int aprendidas = pv.frases.size() - pv.registradas;
            estadoVoz = "Registrada con " + pv.registradas + " frases" + (aprendidas > 0 ? " y " + aprendidas + " aprendidas al usarla" : "") + ". "
                    + (nucleo.red != null && pv.usaRed() ? "Oído neuronal, en el móvil." : "Oído clásico (menos fino que el neuronal).");
        }
        if (prefs.getBoolean("sin_tuberia", false))
            estadoVoz += " Este móvil no deja comprobar la voz al escuchar: ahora escucho sin comprobar.";
        TextView ev = parrafo(estadoVoz, 13, R.color.tinta);
        ev.setPadding(0, dp(4), 0, 0);
        l.addView(ev);
        RadioGroup exig = new RadioGroup(this);
        String[] nombresEx = {"Flexible (te reconoce casi siempre)", "Normal", "Estricta (si hay voces parecidas cerca)"};
        RadioButton[] rex = new RadioButton[3];
        for (int i = 0; i < 3; i++) {
            rex[i] = new RadioButton(this);
            rex[i].setText(nombresEx[i]);
            rex[i].setTextColor(getColor(R.color.tinta));
            exig.addView(rex[i]);
        }
        rex[Math.max(0, Math.min(2, prefs.getInt("exigencia", 1)))].setChecked(true);
        l.addView(exig);
        TextView regVoz = boton(pv == null ? "REGISTRAR MI VOZ" : "REPETIR EL REGISTRO DE VOZ", pv == null);
        l.addView(regVoz, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)) {{
            topMargin = dp(6);
        }});
        regVoz.setOnClickListener(v -> {
            if (dd[0] != null) dd[0].dismiss();
            iniciaRegistro();
        });
        if (pv != null) {
            TextView borraVoz = boton("BORRAR REGISTRO DE VOZ", false);
            l.addView(borraVoz, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)) {{
                topMargin = dp(8);
            }});
            borraVoz.setOnClickListener(v -> {
                if (dd[0] != null) dd[0].dismiss();
                pideBorrarRegistro();
            });
        }
        if (prefs.getBoolean("sin_tuberia", false)) {
            TextView otraVez = boton("VOLVER A PROBAR LA COMPROBACIÓN DE VOZ", false);
            l.addView(otraVez, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)) {{
                topMargin = dp(8);
            }});
            otraVez.setOnClickListener(v -> {
                prefs.edit().putBoolean("sin_tuberia", false).apply();
                otraVez.setText("✓ LO PROBARÉ LA PRÓXIMA VEZ");
            });
        }
        l.addView(etiqueta("MEMORIA Y CONVERSACIÓN", R.color.tinta2, 11), anchoTotal(16));

        TextView ea = parrafo("Archivo: " + Math.max(1, nucleo.archivo.tamano() / 1024) + " KB en la memoria del móvil, con todo lo que habéis hablado y hecho.", 13, R.color.tinta);
        ea.setPadding(0, dp(4), 0, 0);
        l.addView(ea);
        TextView memoria = boton("VER LO QUE RECUERDA", false), buscaAr = boton("BUSCAR EN EL ARCHIVO", false), borraConv = boton("BORRAR LA CONVERSACIÓN", false),
                borraMem = boton("BORRAR SU MEMORIA", false), borraAr = boton("BORRAR EL ARCHIVO", false);
        for (TextView b : new TextView[]{memoria, buscaAr, borraConv, borraMem, borraAr}) l.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)) {{
            topMargin = dp(8);
        }});
        buscaAr.setOnClickListener(v -> buscaArchivo());
        borraAr.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("¿Borrar el archivo?").setMessage("Olvidará todo lo que habéis hablado y hecho hasta hoy.")
                .setPositiveButton("BORRAR", (d2, w) -> nucleo.archivo.borraTodo()).setNegativeButton("NO", null).show());
        memoria.setOnClickListener(v -> {
            List<String> n = nucleo.agente.memoria().notas();
            new AlertDialog.Builder(this).setTitle("記憶 · LO QUE RECUERDA").setMessage(n.isEmpty() ? "Todavía nada." : "· " + String.join("\n· ", n)).setPositiveButton("CERRAR", null).show();
        });
        borraConv.setOnClickListener(v -> {
            if (nucleo.ocupado) return;
            nucleo.agente.olvidaConversacion();
            pantalla.clear();
            conv.removeAllViews();
            guardaPantalla();
            Toast.makeText(this, "Conversación borrada", Toast.LENGTH_SHORT).show();
        });
        borraMem.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("¿Borrar su memoria?").setMessage("Olvidará todo lo que sabe de ti.")
                .setPositiveButton("BORRAR", (d2, w) -> nucleo.agente.memoria().borraTodo()).setNegativeButton("NO", null).show());

        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        dd[0] = new AlertDialog.Builder(this).setTitle("設定 · AJUSTES").setView(sv)
                .setPositiveButton("GUARDAR", (d, w) -> {
                    SharedPreferences.Editor e = prefs.edit();
                    e.putString("nombre", nombre.getText().toString().trim());
                    View marcado = modelos.findViewById(modelos.getCheckedRadioButtonId());
                    if (marcado != null) e.putString("modelo", (String) marcado.getTag());
                    e.putString("esfuerzo", rap.isChecked() ? "low" : "medium");
                    e.putString("cerebro", rClaude.isChecked() ? "claude" : "gratis");
                    e.putBoolean("voz", hablar.isChecked());
                    e.putBoolean("web", web.isChecked());
                    e.putInt("exigencia", rex[0].isChecked() ? 0 : rex[2].isChecked() ? 2 : 1);
                    e.putBoolean("flotante", flota.isChecked());
                    e.apply();
                    if (!flota.isChecked()) paraFlotante();
                    else if (!Accesos.tiene(this, Accesos.FLOTAR) || !Accesos.tiene(this, Accesos.MICROFONO))
                        concede(Accesos.FLOTAR, ok -> pintaAccesos());
                    else arrancaFlotante();
                    if (!hablar.isChecked()) voz.calla();
                    if (!nucleo.ocupado) creaAgente();
                })
                .setNegativeButton("CANCELAR", null).show();
    }

    // =====================================================================
    //  Modo conversacion: pantalla tenue, brillo mas bajo y la burbuja 暴
    // =====================================================================
    private void preparaEscena() {
        escenario = findViewById(R.id.escenario);
        escEstado = findViewById(R.id.escEstado);
        escAviso = findViewById(R.id.escAviso);
        escTu = findViewById(R.id.escTu);
        escLana = findViewById(R.id.escLana);
        escPista = findViewById(R.id.escPista);
        escScroll = findViewById(R.id.escScroll);
        burbuja = new Burbuja(this);
        ((FrameLayout) escenario).addView(burbuja, Burbuja.medidas(burbuja));
        burbuja.coloca(prefs.getFloat("burbuja_x", 0.5f), prefs.getFloat("burbuja_y", 0.74f));
        burbuja.alMover((x, y) -> {
            prefs.edit().putFloat("burbuja_x", x).putFloat("burbuja_y", y).apply();
            logBurbuja();
        });
        burbuja.setOnClickListener(v -> microfono());
        findViewById(R.id.escSalir).setOnClickListener(v -> sal());
        findViewById(R.id.escEscribir).setOnClickListener(v -> {
            sal();
            entrada.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(entrada, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void logBurbuja() {
        int[] p = new int[2];
        burbuja.getLocationOnScreen(p);
        Log.i(TAG, "burbuja en " + (p[0] + burbuja.getWidth() / 2) + " " + (p[1] + burbuja.getHeight() / 2)
                + " diametro " + Math.round(burbuja.diametroPx()) + " px (" + Burbuja.MM_EURO + " mm)");
    }

    private void muestraEscena() {
        ui.removeCallbacks(salida);
        if (enEscena) return;
        enEscena = true;
        escenario.setAlpha(0f);
        escenario.setVisibility(View.VISIBLE);
        escenario.animate().alpha(1f).setDuration(220).start();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(getColor(R.color.tenue));       // cambia toda la pantalla, barras incluidas
        getWindow().setNavigationBarColor(getColor(R.color.tenue));
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(entrada.getWindowToken(), 0);
        bajaBrillo();
        if (!registrando) pista(perfil() == null ? "PRIMERA VEZ: DI «LANA, INICIA REGISTRO DE VOZ»" : PISTA);
        burbuja.post(() -> burbuja.post(this::logBurbuja));
    }

    private void ocultaEscena() {
        ui.removeCallbacks(salida);
        if (!enEscena) return;
        enEscena = false;
        escenario.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (!enEscena) escenario.setVisibility(View.GONE);
        }).start();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(getColor(R.color.fondo));
        getWindow().setNavigationBarColor(getColor(R.color.fondo));
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
    }

    /** ✕ o atras: deja de escuchar, cancela el registro si lo habia y vuelve a la pantalla normal. */
    private void sal() {
        if (registrando) cancelaRegistro();
        if (oido.escuchando()) oido.cancela();
        if (escuchando) {
            voz.dejaDeOir();
            escuchando = false;
        }
        burbuja.nivel(0);
        ocultaEscena();
        estado(nucleo.ocupado ? "piensa" : "espera");
    }

    private boolean puedeSalir() {
        return enEscena && !registrando && !regEnPausa && !nucleo.ocupado && !escuchando && !oido.escuchando() && !voz.habla() && !demo;
    }

    /** Si no pasa nada en 15 s, vuelve sola a la pantalla normal. */
    private void programaSalida() {
        ui.removeCallbacks(salida);
        ui.postDelayed(salida, 15000);
    }

    /** Baja el brillo poco a poco hasta un 60 % del que tienes puesto. */
    private void bajaBrillo() {
        float actual = 0.5f;
        try {
            actual = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (Settings.SettingNotFoundException e) {
            // se queda en la mitad
        }
        actual = Math.max(0.05f, Math.min(1f, actual));
        final float desde = actual, hasta = Math.max(0.03f, actual * 0.6f);
        for (int k = 1; k <= 6; k++) {
            final float b = desde + (hasta - desde) * k / 6f;
            ui.postDelayed(() -> {
                if (!enEscena) return;
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = b;
                getWindow().setAttributes(lp);
            }, k * 50L);
        }
    }

    private void aviso(String t) {
        if (t == null || t.isEmpty()) {
            escAviso.setVisibility(View.GONE);
            return;
        }
        escAviso.setText(t);
        escAviso.setVisibility(View.VISIBLE);
    }

    private void pista(String t) {
        escPista.setText(t);
    }

    // =====================================================================
    //  Escuchar una orden y comprobar que es tu voz
    // =====================================================================
    private void escuchaOrden() {
        escuchando = true;
        estado("escucha");
        aviso(null);
        escTu.setText("TE ESCUCHO…");
        oido.escucha(20000, new Oido.Oyente() {
            @Override
            public void nivel(float n) {
                burbuja.nivel(n);
            }

            @Override
            public void empieza() {
                ui.post(() -> escTu.setText("TE ESCUCHO… (toca la burbuja si has terminado)"));
            }

            @Override
            public void frase(short[] pcm, int n) {
                compruebaOrden(pcm, n);
            }

            @Override
            public void nada(String porque) {
                ui.post(() -> {
                    escuchando = false;
                    burbuja.nivel(0);
                    escTu.setText("");
                    estado(nucleo.ocupado ? "piensa" : "espera");
                    if (!porque.isEmpty()) aviso(porque.toUpperCase(ES));
                });
            }
        });
    }

    /** En el hilo del oido: analiza la frase, comprueba la voz y, si eres tu, la pasa a texto. */
    private void compruebaOrden(short[] pcm, int n) {
        ui.post(() -> {
            burbuja.nivel(0);
            if (perfil() != null) estado("comprueba");
        });
        Nucleo.Juicio j = nucleo.juzga(pcm, n);
        if (j.problema != null) {
            ui.post(() -> {
                escuchando = false;
                escTu.setText("");
                estado("espera");
                aviso(j.problema.toUpperCase(ES));
            });
            return;
        }
        if (j.esOtro()) {
            ui.post(() -> rechaza(j.veredicto));
            return;
        }
        final Huella.Perfil p = perfil();
        if (j.veredicto != null) ui.post(() -> {
            burbuja.destella();
            aviso("声紋 · ERES TÚ · " + j.veredicto.parecido() + " %");
        });
        if (prueba != null) {      // en las pruebas no hay reconocimiento de voz: se queda aqui
            ui.post(() -> {
                escuchando = false;
                estado("espera");
                escTu.setText("");
                escLana.setText(p == null ? "Te he oído (aún sin registro de voz)." : "Voz reconocida: eres tú.");
            });
            return;
        }
        ui.post(() -> {
            estado("piensa");
            escTu.setText("…");
            oido.transcribe(pcm, 0, n, new Oido.Texto() {
                @Override
                public void texto(String t) {
                    escuchando = false;
                    estado("espera");
                    escTu.setText("TÚ ◂ " + t);
                    envia(t);
                }

                @Override
                public void falla(String porque, boolean sinTuberia) {
                    escuchando = false;
                    escTu.setText("");
                    estado("espera");
                    if (sinTuberia) {
                        prefs.edit().putBoolean("sin_tuberia", true).apply();
                        String m = "Tu móvil no me deja pasarle el audio que grabo, así que no puedo comprobar tu voz y entenderte a la vez. "
                                + "Desde ahora te escucharé con el micrófono del sistema, sin comprobar quién habla. Repítemelo, por favor.";
                        escLana.setText(m);
                        anotaError(m, true);
                    } else aviso(porque.toUpperCase(ES));
                }
            });
        });
    }

    private void rechaza(Huella.Veredicto ver) {
        escuchando = false;
        burbuja.nivel(0);
        estado("espera");
        burbuja.sacude();
        aviso("声紋 · VOZ NO RECONOCIDA · " + ver.parecido() + " %");
        String nombre = prefs.getString("nombre", "").trim();
        String m = "No reconozco tu voz. Solo le hago caso a " + (nombre.isEmpty() ? "mi dueño" : nombre) + ".";
        escTu.setText("");
        escLana.setText(m);
        anotaAccion("voz no reconocida: ignorada (parecido " + ver.parecido() + " %)", !demo && prueba == null);
        if (prefs.getBoolean("voz", true) && prueba == null) voz.dice(m);
    }

    // =====================================================================
    //  Protocolo: «Lana, inicia registro de voz»
    // =====================================================================
    private void iniciaRegistro() {
        if (nucleo.ocupado) return;
        if (!Accesos.tiene(this, Accesos.MICROFONO)) {
            tarjetaAcceso(Accesos.MICROFONO, "Para aprender cómo suena tu voz.", si -> {
                if (si) iniciaRegistro();
            });
            return;
        }
        oido.cancela();
        voz.calla();
        if (escuchando) voz.dejaDeOir();
        escuchando = false;
        registrando = true;
        regEnPausa = false;
        regFrases = new Huella.Frase[Ordenes.FRASES.length];
        regVectores = new float[Ordenes.FRASES.length][];
        regPendientes.clear();
        for (int i = 0; i < Ordenes.FRASES.length; i++) regPendientes.add(i);
        regFallos = 0;
        regRepeticiones = 0;
        muestraEscena();
        anotaAccion("registro de voz iniciado", prueba == null);
        String m = "Registro de voz iniciado. Te voy a enseñar seis frases: léelas en voz alta, con tu voz de siempre y sin prisa.";
        aviso("声紋 · REGISTRO DE VOZ");
        escTu.setText("");
        escLana.setText(m);
        pista("TOCA LA BURBUJA AL ACABAR CADA FRASE (O ESPERA) · ✕ CANCELA");
        estado("habla");
        hiloVoz.execute(nucleo::cargaRed);
        if (prefs.getBoolean("voz", true) && prueba == null) {
            voz.dice(m);
            voz.alCallar(this::siguienteFrase, m.length());
        } else ui.postDelayed(this::siguienteFrase, 2000);
    }

    private void siguienteFrase() {
        if (!registrando || isFinishing()) return;
        final Integer i = regPendientes.peek();
        if (i == null) {
            terminaRegistro();
            return;
        }
        int hechas = 0;
        for (Huella.Frase f : regFrases) if (f != null) hechas++;
        aviso("声紋 · REGISTRO DE VOZ · " + Math.min(Ordenes.FRASES.length, hechas + 1) + "/" + Ordenes.FRASES.length);
        escTu.setText("LEE EN VOZ ALTA:");
        escLana.setText("«" + Ordenes.FRASES[i] + "»");
        estado("escucha");
        oido.escucha(12000, new Oido.Oyente() {
            @Override
            public void nivel(float n) {
                burbuja.nivel(n);
            }

            @Override
            public void empieza() {
            }

            @Override
            public void frase(short[] pcm, int n) {
                Huella.Frase f = Huella.analiza(pcm, n);
                String problema = Huella.problema(f, true);
                float[] v = problema == null ? vector(pcm, f) : null;
                Log.i(TAG, String.format(Locale.ROOT, "registro frase %d: voz %.1f s, tono %.0f Hz, ruido %.0f dB%s%s", i + 1, f.segundos,
                        f.tonoHz(), f.nivel - f.ruido, v != null ? ", red" : "", problema != null ? " -> " + problema : ""));
                ui.post(() -> fraseRegistrada(i, f, v, problema));
            }

            @Override
            public void nada(String porque) {
                ui.post(() -> fraseRegistrada(i, null, null, porque.isEmpty() ? "No te he oído." : porque));
            }
        });
    }

    private void fraseRegistrada(int i, Huella.Frase f, float[] v, String problema) {
        if (!registrando) return;
        burbuja.nivel(0);
        if (f == null || problema != null) {
            regFallos++;
            if (regFallos >= 4) {
                regFallos = 0;
                regEnPausa = true;
                estado("espera");
                aviso("声紋 · REGISTRO EN PAUSA");
                escTu.setText(problema == null ? "" : problema.toUpperCase(ES));
                escLana.setText("Cuando quieras seguir, toca la burbuja y lee:\n«" + Ordenes.FRASES[i] + "»");
                return;
            }
            aviso("声紋 · REPÍTELA");
            escTu.setText(problema == null ? "NO TE HE OÍDO" : problema.toUpperCase(ES));
            estado("espera");
            ui.postDelayed(() -> {
                if (registrando && !regEnPausa) siguienteFrase();
            }, 1600);
            return;
        }
        regFallos = 0;
        regPendientes.poll();
        regFrases[i] = f;
        regVectores[i] = v;
        burbuja.destella();
        estado("espera");
        ui.postDelayed(this::siguienteFrase, 450);
    }

    private void terminaRegistro() {
        Huella.Perfil p = Huella.crea(new ArrayList<>(Arrays.asList(regFrases)), new ArrayList<>(Arrays.asList(regVectores)));
        int intrusa = Huella.intrusa(p);
        if (intrusa >= 0 && regRepeticiones < 2) {
            regRepeticiones++;
            regFrases[intrusa] = null;
            regPendientes.add(intrusa);
            Log.i(TAG, "registro: la frase " + (intrusa + 1) + " no encaja con las demas, se repite");
            aviso("声紋 · UNA FRASE NO ENCAJA");
            escTu.setText("ESA NO ME HA SONADO COMO LAS DEMÁS: REPÍTELA");
            ui.postDelayed(this::siguienteFrase, 1500);
            return;
        }
        guardaPerfil(p);
        registrando = false;
        Log.i(TAG, String.format(Locale.ROOT, "perfil creado: %d frases, red %s, tono %.0f Hz, umbral clasico %.3f", p.registradas,
                p.usaRed() ? String.format(Locale.ROOT, "si (parecido entre ellas %.2f-%.2f)", p.redMin, p.redMedia) : "no", p.total().tonoHz(), p.umbral));
        String nombre = prefs.getString("nombre", "").trim();
        String m = "Listo, ya conozco tu voz" + (nombre.isEmpty() ? "" : ", " + nombre) + ". A partir de ahora solo te hago caso a ti.";
        aviso("声紋 · VOZ REGISTRADA");
        escTu.setText("");
        escLana.setText(m);
        pista(PISTA);
        anotaLana(m, prueba == null);
        guardaPantalla();
        estado("espera");
        if (prefs.getBoolean("voz", true) && prueba == null) voz.dice(m);
    }

    private void cancelaRegistro() {
        if (!registrando && !regEnPausa) return;
        registrando = false;
        regEnPausa = false;
        oido.cancela();
        burbuja.nivel(0);
        anotaAccion("registro de voz cancelado", prueba == null);
        guardaPantalla();
    }

    private void pideBorrarRegistro() {
        if (perfil() == null) {
            anotaLana("No tengo ningún registro de tu voz guardado.", true);
            return;
        }
        tarjetaConfirma("BORRAR REGISTRO DE VOZ", "Olvidaré cómo suena tu voz y haré caso a cualquiera hasta que vuelvas a decir «Lana, inicia registro de voz».", "BORRAR", si -> {
            if (si) borraRegistro();
        });
    }

    private void borraRegistro() {
        nucleo.borraPerfil();
        anotaLana("Hecho: he olvidado tu voz. Cuando quieras, di «Lana, inicia registro de voz».", true);
        guardaPantalla();
    }

    // ---------------- perfil y oido neuronal (en el nucleo) ----------------
    private Huella.Perfil perfil() {
        return nucleo.perfil();
    }

    private void guardaPerfil(Huella.Perfil p) {
        nucleo.guardaPerfil(p);
    }

    private float[] vector(short[] pcm, Huella.Frase f) {
        return nucleo.vector(pcm, f);
    }

    // ---------------- pruebas de voz con ficheros (compilacion) ----------------
    /** prueba_voz = registro | dueno | intruso: lee WAV de files/voces en vez del microfono, sin Claude ni reconocimiento. */
    private void pruebaVoz(String que) {
        prueba = que;
        nucleo.prueba = que;
        File[] dirs = {getExternalFilesDir("voces"), new File(getFilesDir(), "voces")};
        java.util.function.Function<String, File> wav = n -> {
            for (File d : dirs) if (d != null && new File(d, n).exists()) return new File(d, n);
            return new File(dirs[1], n);
        };
        if (que.equals("registro")) {
            for (int i = 1; i <= Ordenes.FRASES.length; i++) oido.pruebas.add(wav.apply("dueno-reg" + i + ".wav"));
            nucleo.borraPerfil();
            ui.postDelayed(this::iniciaRegistro, 2500);
        } else {
            oido.pruebas.add(wav.apply(que + "-pru.wav"));
            ui.postDelayed(this::microfono, 2500);
        }
    }

    /** Busca en el archivo del movil sin preguntar a ninguna IA. */
    private void buscaArchivo() {
        LinearLayout l = columna();
        EditText q = campo("Palabras (p. ej. Ana cena)", false);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        l.addView(q);
        TextView res = parrafo("", 13, R.color.tinta);
        res.setPadding(0, dp(8), 0, 0);
        res.setTextIsSelectable(true);
        l.addView(res);
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("記録 · BUSCAR EN EL ARCHIVO").setView(sv)
                .setPositiveButton("BUSCAR", null).setNegativeButton("CERRAR", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String t = q.getText().toString();
            new Thread(() -> {
                List<Archivo.Entrada> r = nucleo.archivo.busca(t, 0, System.currentTimeMillis(), 30);
                StringBuilder b = new StringBuilder();
                for (Archivo.Entrada e : r) b.append(e).append("\n\n");
                ui.post(() -> res.setText(r.isEmpty() ? "Nada." : b.toString().trim()));
            }).start();
        }));
        d.show();
    }

    // =====================================================================
    //  Primera vez
    // =====================================================================
    private void bienvenida() {
        anotaLana("Hola, soy L.A.N.A. Ya funciono sin ninguna IA, aquí en el móvil y gratis: alarmas, temporizadores, linterna, volumen, música, "
                + "llamadas, WhatsApp, tus mensajes, el correo, la agenda, la hora, la batería… Y me acuerdo de todo lo que hablemos: lo guardo en la memoria del móvil "
                + "y lo busco por palabras («¿qué te dije ayer de Ana?»). Cuando algo se complique, te pediré unirme a Groq, que es gratis.", demo ? false : true);
        anotaLana("Lo primero: pulsa HABLAR y di «Lana, inicia registro de voz», para que aprenda tu voz y solo te haga caso a ti.", demo ? false : true);
        guardaPantalla();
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
            case "charla":
                ui.postDelayed(() -> {
                    muestraEscena();
                    escTu.setText("TÚ ◂ ¿Qué tengo mañana?");
                    escLana.setText("Mañana a las diez tienes dentista, y a las cinco la reunión con Marta. ¿Te pongo una alarma a las nueve?");
                    aviso("声紋 · ERES TÚ · 86 %");
                    estado("habla");
                }, 400);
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
