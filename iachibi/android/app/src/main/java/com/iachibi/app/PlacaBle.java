package com.iachibi.app;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bluetooth LE con L.A.N.A (la placa). La placa tiene un servicio con dos caracteristicas:
 * ORDEN (el movil escribe "hab=1;bri=80") y ESTADO (la placa avisa "fw=..;bat=..;hab=..").
 * Todo lo que llega al oyente llega en el hilo principal.
 */
public class PlacaBle {

    public static final UUID SERVICE = UUID.fromString("6a1f0001-3c2d-4b8e-9f6a-7d5e2b1c0a90");
    public static final UUID ORDEN = UUID.fromString("6a1f0002-3c2d-4b8e-9f6a-7d5e2b1c0a90");
    public static final UUID ESTADO = UUID.fromString("6a1f0003-3c2d-4b8e-9f6a-7d5e2b1c0a90");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    public static final String PREFIJO = "LANA";

    public static final int APAGADO = 0, BUSCANDO = 1, CONECTANDO = 2, LISTO = 3;

    public interface Oyente {
        void onBleEstado(int estado, String texto);

        void onBleEncontradas(List<Encontrada> lista);

        void onBleDatos(Map<String, String> datos);
    }

    public static final class Encontrada {
        public final BluetoothDevice dispositivo;
        public final String nombre;
        public int rssi;

        Encontrada(BluetoothDevice d, String n, int r) {
            dispositivo = d;
            nombre = n;
            rssi = r;
        }
    }

    private final Context ctx;
    private final Oyente oyente;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private boolean buscando = false;
    private final List<Encontrada> encontradas = new ArrayList<>();
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic chOrden, chEstado;
    private int estado = APAGADO;
    private String nombre = "";
    private final ArrayDeque<String> cola = new ArrayDeque<>();
    private boolean escribiendo = false;
    private int reintentos = 0;
    private Map<String, String> ultimos = new LinkedHashMap<>();

    public PlacaBle(Context c, Oyente o) {
        ctx = c.getApplicationContext();
        oyente = o;
        BluetoothManager m = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = m == null ? null : m.getAdapter();
    }

    public int estado() {
        return estado;
    }

    public String nombre() {
        return nombre;
    }

    public Map<String, String> ultimos() {
        return ultimos;
    }

    public boolean hayBluetooth() {
        return adapter != null;
    }

    public boolean encendido() {
        try {
            return adapter != null && adapter.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

    private void cambia(int e, String texto) {
        estado = e;
        oyente.onBleEstado(e, texto);
    }

    // ---------------- buscar ----------------
    private final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, final ScanResult r) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    visto(r);
                }
            });
        }

        @Override
        public void onScanFailed(int errorCode) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    buscando = false;
                    cambia(APAGADO, "No se pudo buscar por Bluetooth (error " + errorCode + ")");
                }
            });
        }
    };

    private void visto(ScanResult r) {
        if (!buscando) return;
        BluetoothDevice d = r.getDevice();
        ScanRecord rec = r.getScanRecord();
        String n = rec != null ? rec.getDeviceName() : null;
        if (n == null) {
            try {
                n = d.getName();
            } catch (SecurityException e) {
                n = null;
            }
        }
        boolean es = n != null && n.startsWith(PREFIJO);
        if (!es && rec != null && rec.getServiceUuids() != null) es = rec.getServiceUuids().contains(new ParcelUuid(SERVICE));
        if (!es) return;
        if (n == null || n.isEmpty()) n = "L.A.N.A";
        for (Encontrada f : encontradas) {
            if (f.dispositivo.getAddress().equals(d.getAddress())) {
                f.rssi = r.getRssi();
                oyente.onBleEncontradas(new ArrayList<>(encontradas));
                return;
            }
        }
        encontradas.add(new Encontrada(d, n, r.getRssi()));
        oyente.onBleEncontradas(new ArrayList<>(encontradas));
    }

    private final Runnable finBusqueda = new Runnable() {
        @Override
        public void run() {
            paraBusqueda();
            if (estado == BUSCANDO) cambia(APAGADO, encontradas.isEmpty()
                    ? "No se ha encontrado ninguna L.A.N.A. ¿Está encendida y con el programa instalado?" : "Elige tu L.A.N.A");
        }
    };

    public boolean busca() {
        if (!encendido()) {
            cambia(APAGADO, "Enciende el Bluetooth del móvil");
            return false;
        }
        if (estado == CONECTANDO || estado == LISTO) desconecta();
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return false;
        encontradas.clear();
        oyente.onBleEncontradas(new ArrayList<>(encontradas));
        ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try {
            scanner.startScan(null, st, scanCb);   // sin filtro: algunos moviles no ven el servicio con filtro
        } catch (SecurityException e) {
            cambia(APAGADO, "Falta el permiso de Bluetooth");
            return false;
        } catch (IllegalStateException e) {
            cambia(APAGADO, "El Bluetooth está apagado");
            return false;
        }
        buscando = true;
        cambia(BUSCANDO, "Buscando L.A.N.A...");
        main.postDelayed(finBusqueda, 8000);
        return true;
    }

    public void paraBusqueda() {
        main.removeCallbacks(finBusqueda);
        if (!buscando) return;
        buscando = false;
        try {
            if (scanner != null && encendido()) scanner.stopScan(scanCb);
        } catch (SecurityException | IllegalStateException e) {
            // nada
        }
    }

    // ---------------- conectar ----------------
    public void conecta(Encontrada e) {
        paraBusqueda();
        desconecta();
        nombre = e.nombre;
        cambia(CONECTANDO, "Conectando con " + nombre + "...");
        try {
            gatt = e.dispositivo.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException ex) {
            cambia(APAGADO, "Falta el permiso de Bluetooth");
            return;
        }
        main.postDelayed(tiempoConexion, 15000);
    }

    private final Runnable tiempoConexion = new Runnable() {
        @Override
        public void run() {
            if (estado == CONECTANDO) {
                desconecta();
                cambia(APAGADO, "La placa no contesta. Acércala al móvil y vuelve a intentarlo.");
            }
        }
    };

    public void desconecta() {
        main.removeCallbacks(tiempoConexion);
        cola.clear();
        escribiendo = false;
        BluetoothGatt g = gatt;
        gatt = null;
        chOrden = chEstado = null;
        if (g != null) {
            try {
                g.disconnect();
                g.close();
            } catch (SecurityException e) {
                // nada
            }
        }
        if (estado == CONECTANDO || estado == LISTO) cambia(APAGADO, "Desconectado");
    }

    private void falla(String m) {
        desconecta();
        cambia(APAGADO, m);
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(final BluetoothGatt g, final int status, final int nuevo) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g != gatt) return;
                    if (nuevo == BluetoothProfile.STATE_CONNECTED) {
                        try {
                            if (!g.requestMtu(247)) g.discoverServices();
                        } catch (SecurityException e) {
                            falla("Falta el permiso de Bluetooth");
                        }
                    } else if (nuevo == BluetoothProfile.STATE_DISCONNECTED) {
                        boolean estaba = estado == LISTO;
                        desconecta();
                        cambia(APAGADO, estaba ? "Se ha perdido la conexión con " + nombre : "No se pudo conectar (código " + status + ")");
                    }
                }
            });
        }

        @Override
        public void onMtuChanged(final BluetoothGatt g, int mtu, int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g != gatt) return;
                    try {
                        g.discoverServices();
                    } catch (SecurityException e) {
                        falla("Falta el permiso de Bluetooth");
                    }
                }
            });
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt g, int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt) servicios(g);
                }
            });
        }

        @Override
        public void onDescriptorWrite(final BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt && estado == CONECTANDO) lista();
                }
            });
        }

        @Override
        public void onCharacteristicWrite(final BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g != gatt) return;
                    escribiendo = false;
                    siguiente();
                }
            });
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v != null) llega(g, v.clone());
        }

        @Override
        public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            llega(g, value.clone());
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicRead(final BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            byte[] v = c.getValue();
            if (v != null && status == BluetoothGatt.GATT_SUCCESS) llega(g, v.clone());
        }

        @Override
        public void onCharacteristicRead(final BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) llega(g, value.clone());
        }
    };

    private void llega(final BluetoothGatt g, final byte[] v) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (g != gatt) return;
                Map<String, String> d = lee(new String(v, StandardCharsets.UTF_8));
                if (d.isEmpty()) return;
                ultimos = d;
                oyente.onBleDatos(d);
            }
        });
    }

    /** "fw=abc;bat=87;hab=1" -> mapa en orden. */
    public static Map<String, String> lee(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String p : s.split("[;\\n]")) {
            int eq = p.indexOf('=');
            if (eq > 0) m.put(p.substring(0, eq).trim(), p.substring(eq + 1).trim());
        }
        return m;
    }

    @SuppressWarnings("deprecation")
    private void servicios(BluetoothGatt g) {
        BluetoothGattService s = g.getService(SERVICE);
        if (s == null) {
            falla("Esa placa no tiene L.A.N.A instalada (o es otra versión). Instálala desde el ZIP.");
            return;
        }
        chOrden = s.getCharacteristic(ORDEN);
        chEstado = s.getCharacteristic(ESTADO);
        if (chOrden == null || chEstado == null) {
            falla("La L.A.N.A de esa placa es de otra versión. Instala la del ZIP.");
            return;
        }
        try {
            g.setCharacteristicNotification(chEstado, true);
            BluetoothGattDescriptor d = chEstado.getDescriptor(CCCD);
            boolean empezado = false;
            if (d != null) {
                if (Build.VERSION.SDK_INT >= 33) {
                    empezado = g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
                } else {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    empezado = g.writeDescriptor(d);
                }
            }
            if (!empezado) lista();
        } catch (SecurityException e) {
            falla("Falta el permiso de Bluetooth");
        }
    }

    private void lista() {
        main.removeCallbacks(tiempoConexion);
        cambia(LISTO, "Conectado con " + nombre);
        try {
            if (gatt != null && chEstado != null) gatt.readCharacteristic(chEstado);   // el estado enseguida
        } catch (SecurityException e) {
            // llega con el siguiente aviso
        }
    }

    // ---------------- ordenes ----------------
    /** Manda una orden ("hab=1", "bri=60"...). Las de la misma clave seguidas se juntan (el deslizador). */
    public void orden(String o) {
        if (estado != LISTO) return;
        int eq = o.indexOf('=');
        if (eq > 0) {
            String k = o.substring(0, eq + 1);
            cola.removeIf(x -> x.startsWith(k));
        }
        cola.add(o);
        siguiente();
    }

    @SuppressWarnings("deprecation")
    private void siguiente() {
        if (escribiendo || cola.isEmpty() || gatt == null || chOrden == null) return;
        String o = cola.poll();
        byte[] d = o.getBytes(StandardCharsets.UTF_8);
        boolean ok;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ok = gatt.writeCharacteristic(chOrden, d, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS;
            } else {
                chOrden.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                chOrden.setValue(d);
                ok = gatt.writeCharacteristic(chOrden);
            }
        } catch (SecurityException e) {
            ok = false;
        }
        escribiendo = ok;
        if (!ok && reintentos++ < 20) {   // el Bluetooth estaba ocupado: se reintenta
            cola.addFirst(o);
            main.postDelayed(this::siguiente, 150);
        }
        if (ok) reintentos = 0;
    }
}
