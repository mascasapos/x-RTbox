package com.iachibi.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * iachibi: carga el programa de L.A.N.A (un ZIP) en la ESP32-32E por USB-C y habla con ella por Bluetooth.
 */
public class MainActivity extends Activity implements PlacaBle.Oyente {

    private static final int REQ_ZIP = 1;
    private static final int REQ_PERMISOS = 2;
    private static final String ACCION_USB = "com.iachibi.app.PERMISO_USB";
    private static final String ZIP_GUARDADO = "programa.zip";

    private final Handler main = new Handler(Looper.getMainLooper());
    private PlacaBle ble;
    private ProgramaZip zip;
    private boolean instalando = false;
    private boolean hablando = true, girada = false, invertida = false, moviendoBrillo = false;
    private UsbDevice usbPendiente;

    private TextView bleTexto, bateria, info, zipTexto, progresoTexto, brilloTexto;
    private Button btnBuscar, btnDesconectar, btnHablar, btnGirar, btnInvertir, btnZip, btnInstalar;
    private LinearLayout encontradas, panelPlaca;
    private ProgressBar progreso;
    private SeekBar brillo;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        bleTexto = findViewById(R.id.bleTexto);
        bateria = findViewById(R.id.bateria);
        info = findViewById(R.id.info);
        zipTexto = findViewById(R.id.zipTexto);
        progresoTexto = findViewById(R.id.progresoTexto);
        brilloTexto = findViewById(R.id.brilloTexto);
        btnBuscar = findViewById(R.id.btnBuscar);
        btnDesconectar = findViewById(R.id.btnDesconectar);
        btnHablar = findViewById(R.id.btnHablar);
        btnGirar = findViewById(R.id.btnGirar);
        btnInvertir = findViewById(R.id.btnInvertir);
        btnZip = findViewById(R.id.btnZip);
        btnInstalar = findViewById(R.id.btnInstalar);
        encontradas = findViewById(R.id.encontradas);
        panelPlaca = findViewById(R.id.panelPlaca);
        progreso = findViewById(R.id.progreso);
        brillo = findViewById(R.id.brillo);

        ble = new PlacaBle(this, this);
        btnBuscar.setOnClickListener(v -> buscar());
        btnDesconectar.setOnClickListener(v -> ble.desconecta());
        btnDesconectar.setEnabled(false);
        btnHablar.setOnClickListener(v -> {
            hablando = !hablando;
            ble.orden("hab=" + (hablando ? 1 : 0));
            pintaHablar();
        });
        btnGirar.setOnClickListener(v -> {
            girada = !girada;
            ble.orden("rot=" + (girada ? 1 : 0));
        });
        btnInvertir.setOnClickListener(v -> {
            invertida = !invertida;
            ble.orden("inv=" + (invertida ? 1 : 0));
        });
        brillo.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean delUsuario) {
                brilloTexto.setText("BRILLO " + (5 + p) + " %");
                if (delUsuario) ble.orden("bri=" + (5 + p));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                moviendoBrillo = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                moviendoBrillo = false;
            }
        });
        btnZip.setOnClickListener(v -> abrirZip());
        btnInstalar.setOnClickListener(v -> instalar());

        IntentFilter f = new IntentFilter(ACCION_USB);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(permisoUsb, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(permisoUsb, f);

        if (!abreDesdeIntent(getIntent())) cargaGuardado();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        abreDesdeIntent(i);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ble.paraBusqueda();
        ble.desconecta();
        try {
            unregisterReceiver(permisoUsb);
        } catch (IllegalArgumentException e) {
            // ya estaba
        }
    }

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }

    private AlertDialog.Builder dialogo() {
        return new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert);
    }

    // =====================================================================
    //  Bluetooth
    // =====================================================================
    private String[] permisosBle() {
        if (Build.VERSION.SDK_INT >= 31) return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean tienePermisos() {
        for (String p : permisosBle()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void buscar() {
        if (!ble.hayBluetooth()) {
            toast("Este móvil no tiene Bluetooth LE");
            return;
        }
        if (!tienePermisos()) {
            requestPermissions(permisosBle(), REQ_PERMISOS);
            return;
        }
        ble.busca();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] permisos, int[] res) {
        super.onRequestPermissionsResult(req, permisos, res);
        if (req != REQ_PERMISOS) return;
        if (tienePermisos()) ble.busca();
        else toast("Sin el permiso de Bluetooth no se puede buscar a L.A.N.A");
    }

    @Override
    public void onBleEstado(int estado, String texto) {
        bleTexto.setText(texto);
        btnBuscar.setEnabled(estado != PlacaBle.BUSCANDO && estado != PlacaBle.CONECTANDO);
        btnBuscar.setText(estado == PlacaBle.BUSCANDO ? "BUSCANDO..." : estado == PlacaBle.LISTO ? "BUSCAR OTRA" : "BUSCAR");
        btnDesconectar.setEnabled(estado == PlacaBle.CONECTANDO || estado == PlacaBle.LISTO);
        panelPlaca.setVisibility(estado == PlacaBle.LISTO ? View.VISIBLE : View.GONE);
        if (estado == PlacaBle.CONECTANDO || estado == PlacaBle.LISTO) encontradas.removeAllViews();
    }

    @Override
    public void onBleEncontradas(List<PlacaBle.Encontrada> lista) {
        encontradas.removeAllViews();
        for (final PlacaBle.Encontrada e : lista) {
            Button b = new Button(this, null, 0, R.style.Boton);
            b.setText(e.nombre + "   " + e.rssi + " dBm");
            b.setOnClickListener(v -> ble.conecta(e));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            encontradas.addView(b, lp);
        }
    }

    @Override
    public void onBleDatos(Map<String, String> d) {
        int pct = entero(d.get("bat"), -1);
        bateria.setText(pct < 0 ? "--%" : pct + "%");
        bateria.setTextColor(getColor(pct >= 0 && pct <= 15 ? R.color.rojo : R.color.naranja));
        StringBuilder t = new StringBuilder();
        String fw = d.get("fw");
        if (fw != null) t.append("L.A.N.A versión ").append(fw);
        int mv = entero(d.get("mv"), 0);
        if (pct >= 0 && mv > 0) t.append(String.format(Locale.US, "\nbatería %.2f V", mv / 1000.0));
        else if (pct < 0) t.append("\nsin batería (o no se puede medir)");
        long up = entero(d.get("up"), -1);
        if (up >= 0) t.append("\nencendida hace ").append(duracion(up));
        int fps = entero(d.get("fps"), 0), ram = entero(d.get("ram"), 0);
        if (fps > 0 || ram > 0) t.append("\n").append(fps).append(" fps · ").append(ram).append(" KB libres");
        if (zip != null && fw != null && !zip.version.isEmpty() && !zip.version.equals(fw)) {
            t.append("\nEl ZIP abierto es la versión ").append(zip.version).append(": pulsa INSTALAR para cambiarla");
        }
        info.setText(t);
        hablando = entero(d.get("hab"), 1) != 0;
        girada = entero(d.get("rot"), 0) != 0;
        invertida = entero(d.get("inv"), 0) != 0;
        pintaHablar();
        int bri = entero(d.get("bri"), -1);
        if (bri >= 5 && !moviendoBrillo) brillo.setProgress(bri - 5);
    }

    private void pintaHablar() {
        btnHablar.setText(hablando ? "HABLANDO  ·  toca para callar" : "EN SILENCIO  ·  toca para que hable");
    }

    static int entero(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static String duracion(long s) {
        if (s < 60) return s + " s";
        if (s < 3600) return (s / 60) + " min";
        if (s < 86400) return (s / 3600) + " h " + (s % 3600 / 60) + " min";
        return (s / 86400) + " d " + (s % 86400 / 3600) + " h";
    }

    // =====================================================================
    //  ZIP del programa
    // =====================================================================
    private void abrirZip() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_ZIP);
        } catch (android.content.ActivityNotFoundException e) {
            toast("No hay ninguna app para elegir archivos");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ZIP && res == RESULT_OK && data != null && data.getData() != null) leeZip(data.getData());
    }

    private boolean abreDesdeIntent(Intent i) {
        if (i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return false;
        leeZip(i.getData());
        return true;
    }

    /** Lee el ZIP entero, lo comprueba y, si vale, se queda una copia para la proxima vez. */
    private void leeZip(final Uri uri) {
        zipTexto.setText("Leyendo el ZIP...");
        btnInstalar.setEnabled(false);
        new Thread(() -> {
            ProgramaZip p = null;
            String error = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("No se puede abrir el archivo");
                byte[] todo = leeTodo(in);
                p = ProgramaZip.lee(new ByteArrayInputStream(todo));
                try (FileOutputStream o = new FileOutputStream(new File(getFilesDir(), ZIP_GUARDADO))) {
                    o.write(todo);
                }
            } catch (IOException | SecurityException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final ProgramaZip listo = p;
            final String err = error;
            main.post(() -> {
                if (listo != null) {
                    zip = listo;
                    pintaZip();
                    toast("ZIP comprobado: " + listo.nombre + " " + listo.version);
                } else {
                    pintaZip();
                    dialogo().setTitle("Ese ZIP no vale").setMessage(err).setPositiveButton("OK", null).show();
                }
            });
        }, "iachibi-zip").start();
    }

    private void cargaGuardado() {
        final File f = new File(getFilesDir(), ZIP_GUARDADO);
        if (!f.exists()) return;
        new Thread(() -> {
            try (InputStream in = new FileInputStream(f)) {
                final ProgramaZip p = ProgramaZip.lee(in);
                main.post(() -> {
                    if (zip == null) {
                        zip = p;
                        pintaZip();
                    }
                });
            } catch (IOException e) {
                // el guardado no vale: se ignora
            }
        }, "iachibi-zip").start();
    }

    static byte[] leeTodo(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) > 0) {
            o.write(b, 0, n);
            if (o.size() > ProgramaZip.MAX_ZIP) throw new IOException("El archivo es demasiado grande para ser un programa de la placa.");
        }
        return o.toByteArray();
    }

    private void pintaZip() {
        if (zip == null) {
            zipTexto.setText("Abre el ZIP del programa (por ejemplo LANA-programa.zip).");
            btnInstalar.setEnabled(false);
            return;
        }
        zipTexto.setText(zip.resumen());
        btnInstalar.setEnabled(!instalando);
        btnInstalar.setText("INSTALAR " + (zip.nombre.isEmpty() ? "" : zip.nombre + " ") + "EN LA PLACA (USB-C)");
    }

    // =====================================================================
    //  Instalar por USB-C
    // =====================================================================
    private final BroadcastReceiver permisoUsb = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!ACCION_USB.equals(i.getAction())) return;
            UsbDevice d = usbPendiente;
            usbPendiente = null;
            if (d == null) return;
            if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) confirma(d);
            else toast("Sin permiso para usar el USB no se puede instalar");
        }
    };

    private void instalar() {
        if (zip == null || instalando) return;
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbDevice dev = null;
        if (um != null) {
            for (UsbDevice d : um.getDeviceList().values()) {
                if (UsbSerial.isSupported(d)) {
                    dev = d;
                    break;
                }
            }
        }
        if (dev == null) {
            dialogo().setTitle("No hay placa en el USB")
                    .setMessage("Conecta la ESP32-32E al móvil con un cable USB-C (si el móvil es USB-C, un cable C a C o un adaptador OTG) y vuelve a pulsar INSTALAR.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (um.hasPermission(dev)) {
            confirma(dev);
            return;
        }
        usbPendiente = dev;
        Intent i = new Intent(ACCION_USB);
        i.setPackage(getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        um.requestPermission(dev, PendingIntent.getBroadcast(this, 0, i, flags));
    }

    private void confirma(final UsbDevice dev) {
        if (zip == null) return;
        String que = (zip.nombre.isEmpty() ? "el programa" : zip.nombre) + (zip.version.isEmpty() ? "" : " (versión " + zip.version + ")");
        dialogo().setTitle("¿Instalar " + que + "?")
                .setMessage("Se graba en la placa conectada por USB (" + UsbSerial.describe(dev) + "). Lo que tenga ahora "
                        + "(por ejemplo X-RTbox) se sustituye. Tarda menos de un minuto: no desconectes el cable.")
                .setPositiveButton("INSTALAR", (dd, w) -> graba(dev))
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void graba(final UsbDevice dev) {
        final ProgramaZip p = zip;
        instalando = true;
        btnInstalar.setEnabled(false);
        btnZip.setEnabled(false);
        progreso.setVisibility(View.VISIBLE);
        progresoTexto.setVisibility(View.VISIBLE);
        progreso.setProgress(0);
        progresoTexto.setText("Empezando...");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ble.desconecta();   // la placa se va a reiniciar
        final UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        new Thread(() -> {
            String error = null, chip = null;
            UsbSerial s = new UsbSerial(dev);
            try {
                s.open(um);
                EspFlasher f = new EspFlasher(s, (msg, pct) -> main.post(() -> {
                    progreso.setProgress(pct);
                    progresoTexto.setText(msg + "  " + pct + " %");
                }));
                chip = f.install(new ArrayList<>(p.partes), p.chip);
            } catch (IOException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            } finally {
                s.close();
            }
            final String err = error;
            main.post(() -> terminado(p, err));
        }, "iachibi-instalar").start();
    }

    private void terminado(ProgramaZip p, String error) {
        instalando = false;
        btnZip.setEnabled(true);
        pintaZip();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (error == null) {
            progresoTexto.setText("Instalado ✓");
            dialogo().setTitle("¡Instalado!")
                    .setMessage((p.nombre.isEmpty() ? "El programa" : p.nombre) + " " + p.version
                            + " ya está en la placa y se está reiniciando. Pulsa BUSCAR para conectarte por Bluetooth.")
                    .setPositiveButton("BUSCAR", (d, w) -> buscar())
                    .setNegativeButton("CERRAR", null)
                    .show();
        } else {
            progresoTexto.setText("No se pudo instalar");
            dialogo().setTitle("No se pudo instalar").setMessage(error).setPositiveButton("OK", null).show();
        }
    }
}
