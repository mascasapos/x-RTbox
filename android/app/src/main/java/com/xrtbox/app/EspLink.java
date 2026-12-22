package com.xrtbox.app;

import android.Manifest;
import android.app.PendingIntent;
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
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;

/**
 * Enlace con el ESP32 que lleva el firmware X-RTbox, por Bluetooth LE o por
 * cable USB-C (OTG). Tambien instala el firmware por USB.
 * Todo el estado se maneja en el hilo principal.
 *
 * Protocolo (texto, el primer caracter indica el tipo; por USB va en tramas, ver UsbFraming):
 *   movil -> ESP32:  B<len>|<crc32 hex>|<nombre>   D<datos>   E   R   S   I   M<mtu>   W<texto>
 *   ESP32 -> movil:  L<salida del programa>   K<mensaje ok>   !<error>   T<estado>|<programa>|<memoria>
 */
public class EspLink {

    public static final UUID SERVICE = UUID.fromString("a7c40001-ee5b-4fd0-9052-1429fba680b4");
    public static final UUID RX = UUID.fromString("a7c40002-ee5b-4fd0-9052-1429fba680b4");
    public static final UUID TX = UUID.fromString("a7c40003-ee5b-4fd0-9052-1429fba680b4");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    public static final String NAME_PREFIX = "X-RTbox";
    public static final int MAX_PROGRAM = 32 * 1024;
    private static final int MAX_WIRE_NAME = 46;

    public static final int LINK_IDLE = 0;
    public static final int LINK_CONNECTING = 1;
    public static final int LINK_READY = 2;

    public static final int TRANSPORT_NONE = 0;
    public static final int TRANSPORT_BLE = 1;
    public static final int TRANSPORT_USB = 2;
    private static final int USB_CHUNK = 180;
    private static final String ACTION_USB_PERMISSION = "com.xrtbox.app.USB_PERMISSION";

    public static final int KIND_OUT = 0;
    public static final int KIND_OK = 1;
    public static final int KIND_ERR = 2;
    public static final int KIND_SYS = 3;
    public static final int KIND_IN = 4;

    public interface Listener {
        void onLinkChanged();

        void onBusyChanged();

        void onConsoleChanged();

        void onDevicesChanged();

        /** Resultado de cargar un programa, o error de ejecucion (ok = false). */
        void onProgramResult(boolean ok, String programName, String message);

        void onLinkMessage(String message);

        /** Fin de la instalacion del firmware por USB. */
        void onFlashFinished(boolean ok, String message);

        /** El ESP32 tiene un firmware distinto del que trae la app ("" = antiguo, sin version). */
        void onFirmwareOutdated(String remoteVersion);

        /** Nueva captura del osciloscopio. */
        void onScopeData(ScopeFrame frame);

        /** Fin del envio de una imagen a la pantalla de la placa. */
        void onImageResult(boolean ok, String message);

        /** Fin del envio de un video a la pantalla de la placa. */
        void onVideoResult(boolean ok, String message);

        /** La placa con pantalla ha mandado su estado (que muestra, video guardado, fps reales). */
        void onScreenStatus();

        /** Resumen del osciloscopio que dibuja la placa en su pantalla (medidas de cada pin). */
        void onLcdScope(LcdScopeInfo info);

        /** Lista de programas de la tarjeta SD del maestro (ESP32-32E). */
        void onMasterLibrary(LibraryInfo info);

        /** CONTROLAR EL MAESTRO: su estado (a qué esclavo manda, qué ejecuta, avisos, esclavos encontrados). */
        void onMasterControl(MasterCtl state);

        /** CONTROLAR EL MAESTRO: programas de su memoria interna o de su SD. */
        void onMasterPrograms(MasterProgs progs);

        /** CONTROLAR EL MAESTRO: últimas líneas de su consola (lo que escribe el esclavo). */
        void onMasterConsole(List<String> lines);

        /** Fin de "BORRAR FIRMWARE". */
        void onEraseFinished(boolean ok, String message);

        /** La placa del USB no contesta: que se sabe (diagnosis) y lo ultimo que dijo (log, puede estar vacio). */
        void onUsbNoAnswer(String diagnosis, String log);

        /** La placa arranco en MODO SEGURO (se reinicio sola al arrancar): explicacion para el usuario. */
        void onBoardSafeMode(String text);
    }

    /** Estado del maestro para mandarlo desde el móvil (mensaje xs del firmware). */
    public static final class MasterCtl {
        public static final int TARGET_LOCAL = 0, TARGET_CABLE = 1, TARGET_BLE = 2;
        public int target;
        public String targetName = "", state = "", busy = "", msg = "";
        public boolean connected, sd;
        public long conSeq;
        public int foundCount;
        public final List<String> foundNames = new ArrayList<>(), foundAddrs = new ArrayList<>();
        public final List<Integer> foundRssi = new ArrayList<>();
    }

    /** Programas de un sitio del maestro (mensajes xm/xq). src: 0 memoria interna, 1 tarjeta SD. */
    public static final class MasterProgs {
        public int src, count;
        public long freeKb, totalKb;
        public final List<String> names = new ArrayList<>();
        public final List<Long> sizes = new ArrayList<>();
    }

    /** Programas en la SD del maestro (mensajes x del firmware). */
    public static final class LibraryInfo {
        public boolean sd;
        public int count;
        public long freeKb, totalKb;
        public final List<String> names = new ArrayList<>();
        public final List<Long> sizes = new ArrayList<>();
    }

    // Placas que la app reconoce por el firmware X-RTbox que llevan
    public static final String BOARD_WS147 = "waveshare_esp32c6_lcd147";
    public static final String BOARD_FEATHER_C6 = "adafruit_feather_esp32c6";
    public static final String BOARD_E32 = "elegoo_esp32_32e_28";   // ELEGOO / LCDWIKI ESP32-32E 2,8" (el MAESTRO)
    public static final int SCREEN_W = 172, SCREEN_H = 320;   // pantalla de la Waveshare ESP32-C6-LCD-1.47

    /** Nombre legible de una placa (lo que manda el firmware). */
    public static String boardName(String id) {
        if (id == null || id.isEmpty()) return "";
        switch (id) {
            case BOARD_WS147: return "Waveshare ESP32-C6-LCD-1.47";
            case BOARD_FEATHER_C6: return "Adafruit Feather ESP32-C6";
            case BOARD_E32: return "ESP32-32E 2,8\" (maestro)";
            case "esp32": return "ESP32";
            case "esp32s3": return "ESP32-S3";
            case "esp32c3": return "ESP32-C3";
            case "esp32c6": return "ESP32-C6";
            default: return id;
        }
    }

    /** Firmware de la app para una placa elegida al instalar ("" = segun el chip). */
    public static String firmwareForBoard(String id) {
        if (BOARD_WS147.equals(id)) return "esp32c6-ws147";
        if (BOARD_FEATHER_C6.equals(id)) return "esp32c6-feather";
        if (BOARD_E32.equals(id)) return "esp32-32e";
        return "";
    }

    /** Pines del cable al maestro que se proponen para cada placa esclava (RX, TX). */
    public static int[] defaultSlavePins(String boardOrChip) {
        if (boardOrChip == null) return new int[]{16, 17};
        switch (boardOrChip) {
            case "esp32s3": return new int[]{18, 17};
            case "esp32c3": return new int[]{20, 21};
            case "esp32c6":
            case BOARD_WS147:
            case BOARD_FEATHER_C6: return new int[]{17, 16};
            default: return new int[]{16, 17};
        }
    }

    /** Captura del osciloscopio: muestras 0..255 (0..3,3 V) de cada pin activo. */
    public static final class ScopeFrame {
        public int seq;
        public int windowUs;
        public int n;
        public int[] pins = new int[0];
        public boolean[] analog = new boolean[0];
        public byte[][] data = new byte[0][];
        public int trigPin = -1;
        public boolean triggered;
    }

    /** Estado de la pantalla de la placa (mensaje F del firmware). */
    public static final class ScreenStatus {
        public String showing = "";     // logo, imagen, video, osciloscopio, ocupada
        public boolean hasImage;
        public int videoFrames, videoFps, videoScale;
        public long freeForVideo;       // bytes que puede ocupar un video nuevo
        public int realFps10;           // fps reales x10 (video u osciloscopio)
        public long videoBytes;
        public long time;               // cuando llego
        // ESP32-32E: foto y video en la memoria interna o en la tarjeta SD
        public boolean sd;              // tiene tarjeta SD
        public int loc;                 // sitio que se ve: 0 memoria interna, 1 tarjeta SD
        public long memFree = -1, sdFree;   // bytes para un video nuevo en cada sitio (-1: firmware antiguo)
        public int have;                // bits: foto memoria, video memoria, foto SD, video SD

        public boolean imageAt(int where) { return (have >> (where * 2) & 1) != 0; }
        public boolean videoAt(int where) { return (have >> (where * 2 + 1) & 1) != 0; }
        public long freeAt(int where) { return where == 1 ? sdFree : where == 0 && memFree >= 0 ? memFree : freeForVideo; }
    }

    /** Resumen del osciloscopio de la pantalla de la placa (mensaje q del firmware). */
    public static final class LcdScopeInfo {
        public int divUs, mvDiv, trigPin, chanPin, fps10;
        public boolean triggered, running;
        public int[] pins = new int[0];
        public boolean[] analog = new boolean[0];
        public double[] hz = new double[0], duty = new double[0];
        public int[] vppmV = new int[0];
    }

    public interface UsbPermissionCallback {
        void onResult(boolean granted);
    }

    public static class Found {
        public final BluetoothDevice device;
        public final String name;
        public int rssi;

        Found(BluetoothDevice d, String n, int r) {
            device = d;
            name = n;
            rssi = r;
        }
    }

    private static EspLink instance;

    public static synchronized EspLink get(Context ctx) {
        if (instance == null) instance = new EspLink(ctx.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private final SharedPreferences prefs;
    private final List<Listener> listeners = new ArrayList<>();
    private final List<Found> found = new ArrayList<>();

    // conexion
    private int link = LINK_IDLE;
    private int transport = TRANSPORT_NONE;
    private boolean scanning = false;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothDevice device;
    private BluetoothGattCharacteristic rxChar, txChar;
    private int mtu = 23;
    private boolean mtuDone;
    private int attempts;
    private boolean silentConnect;
    private String deviceName = "";

    // cola de escritura
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private boolean writing;
    private int writeRetries;

    // estado del ESP32
    private String remoteState = "NONE";
    private String remoteProgram = "";
    private String remoteFw = null;       // version del firmware del ESP32 (null = aun no se sabe)
    private String remoteBoard = "";      // placa que dice el firmware (p. ej. waveshare_esp32c6_lcd147)
    private String remoteRole = "";       // M (maestro), S<rx>,<tx> (esclavo con cable) o vacio
    // Para que se enlaza: desde ENLAZAR (pantalla y programas) o desde MAESTRO / ESCLAVO (solo configuracion)
    public static final int PURPOSE_SCREEN = 0;
    public static final int PURPOSE_MS = 1;
    private int linkPurpose = PURPOSE_SCREEN;
    private String remoteBoot = "";       // como arranco: S<nivel>,<paso>,<motivo> (modo seguro), C<paso>,<motivo> o vacio
    private boolean bootReported;
    // imagen para la pantalla de la placa
    private boolean imageSending = false;
    private int imageFrames = 0;
    private int imagePercent = 0;
    private final Runnable imageProgress = new Runnable() {
        @Override
        public void run() {
            if (!imageSending) return;
            int left = queue.size();
            int p = imageFrames > 0 ? (int) ((imageFrames - Math.min(left, imageFrames)) * 100L / imageFrames) : 0;
            if (p != imagePercent) {
                imagePercent = p;
                computeBusy();
                notifyLink();
            }
            main.postDelayed(this, 200);
        }
    };
    // video para la pantalla de la placa
    private boolean videoSending = false;
    private int videoFramesQueued = 0;
    private int videoPercent = 0;
    private ScreenStatus screenStatus = null;
    private final Runnable videoProgress = new Runnable() {
        @Override
        public void run() {
            if (!videoSending) return;
            int left = queue.size();
            int p = videoFramesQueued > 0 ? (int) ((videoFramesQueued - Math.min(left, videoFramesQueued)) * 100L / videoFramesQueued) : 0;
            if (p != videoPercent) {
                videoPercent = p;
                computeBusy();
                notifyLink();
            }
            main.postDelayed(this, 250);
        }
    };
    private final Runnable videoTimeout = new Runnable() {
        @Override
        public void run() {
            finishVideo(false, "La placa no confirmó el vídeo. Vuelve a intentarlo.");
        }
    };
    private final Runnable imageTimeout = new Runnable() {
        @Override
        public void run() {
            finishImage(false, "La placa no confirmó la imagen. Vuelve a intentarlo.");
        }
    };
    // osciloscopio
    private static final int SCOPE_POINTS = 250;
    private boolean scopeOn = false;
    private int scopeDivUs = 1000;
    private int scopeTrig = -1;
    private ScopeFrame scopeBuild = null;
    private int scopeGot = 0;
    private final Runnable scopeRequestRunnable = new Runnable() {
        @Override
        public void run() {
            requestScope();
        }
    };
    private boolean fwWarned = false;
    private String bundledFw = null;
    private int remoteHeap = 0;

    // envio de programas
    private boolean sending;
    private boolean gotReceived;
    private String sendingName = "";
    private String lastError;
    private boolean commandPending;
    private String commandText = "";

    // consola
    private final SpannableStringBuilder console = new SpannableStringBuilder();
    private byte[] utfPending = new byte[0];
    private boolean atLineStart = true;
    private boolean consolePosted;

    private String busyText;

    // USB
    private final UsbManager usbManager;
    private final ExecutorService usbWriter = Executors.newSingleThreadExecutor();
    private UsbSerial usb;
    private UsbDevice usbDevice;
    private UsbFraming.Parser usbParser;
    private int helloTries;
    private UsbPermissionCallback pendingPermission;
    // lo que dice la placa mientras se intenta enlazar por USB (para explicar por que no contesta)
    private final StringBuilder usbBootLog = new StringBuilder();
    private boolean usbResetTried;

    // instalacion de firmware
    private boolean flashing;
    private boolean erasing;
    private boolean zipFlash;       // se graba un programa de un .zip (no el firmware X-RTbox)
    private int flashPercent;
    private String flashStep = "";

    private EspLink(Context c) {
        ctx = c;
        BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
        prefs = c.getSharedPreferences("xrtbox", Context.MODE_PRIVATE);
        linkPurpose = prefs.getInt("purpose", PURPOSE_SCREEN);
        usbManager = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_USB_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(usbReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(usbReceiver, f);
    }

    // ------------------------------------------------------------------
    //  Oyentes
    // ------------------------------------------------------------------
    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void notifyLink() {
        for (Listener l : new ArrayList<>(listeners)) l.onLinkChanged();
    }

    private void notifyDevices() {
        for (Listener l : new ArrayList<>(listeners)) l.onDevicesChanged();
    }

    private void notifyMessage(String m) {
        for (Listener l : new ArrayList<>(listeners)) l.onLinkMessage(m);
    }

    private void notifyResult(boolean ok, String name, String msg) {
        for (Listener l : new ArrayList<>(listeners)) l.onProgramResult(ok, name, msg);
    }

    private void notifyFlash(boolean ok, String msg) {
        for (Listener l : new ArrayList<>(listeners)) l.onFlashFinished(ok, msg);
    }

    private final Runnable consoleNotifier = new Runnable() {
        @Override
        public void run() {
            consolePosted = false;
            for (Listener l : new ArrayList<>(listeners)) l.onConsoleChanged();
        }
    };

    private void notifyConsole() {
        if (consolePosted) return;
        consolePosted = true;
        main.postDelayed(consoleNotifier, 80);
    }

    // ------------------------------------------------------------------
    //  Consultas
    // ------------------------------------------------------------------
    public boolean isSupported() {
        return adapter != null && ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }

    public boolean isEnabled() {
        try {
            return adapter != null && adapter.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

    public boolean isReady() {
        return link == LINK_READY;
    }

    public int getLinkState() {
        return link;
    }

    public int getTransport() {
        return transport;
    }

    public boolean isFlashing() {
        return flashing;
    }

    public String getFlashStep() {
        return flashStep;
    }

    public int getFlashPercent() {
        return flashPercent;
    }

    public boolean isScanning() {
        return scanning;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public String getRemoteState() {
        return remoteState;
    }

    public String getRemoteProgram() {
        return remoteProgram;
    }

    public int getRemoteHeap() {
        return remoteHeap;
    }

    public String getBusyText() {
        return busyText;
    }

    public List<Found> getFound() {
        return found;
    }

    public CharSequence getConsole() {
        return console;
    }

    public String getLastAddress() {
        return prefs.getString("last_address", null);
    }

    public String getLastName() {
        return prefs.getString("last_name", "");
    }

    public void clearConsole() {
        console.clear();
        console.clearSpans();
        atLineStart = true;
        notifyConsole();
    }

    /** Nombre tal y como viaja al ESP32 (max. 46 bytes UTF-8, sin '|'). */
    public static String wireName(String name) {
        String s = name.replace('|', '_');
        while (s.getBytes(StandardCharsets.UTF_8).length > MAX_WIRE_NAME) s = s.substring(0, s.length() - 1);
        return s;
    }

    private boolean hasPerm(String p) {
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    public boolean hasConnectPermission() {
        return Build.VERSION.SDK_INT < 31 || hasPerm(Manifest.permission.BLUETOOTH_CONNECT);
    }

    // ------------------------------------------------------------------
    //  Indicador de "ocupado" (hace girar el logo)
    // ------------------------------------------------------------------
    private void computeBusy() {
        String b = null;
        if (flashing) b = (erasing ? "BORRANDO FIRMWARE " : zipFlash ? "GRABANDO PROGRAMA " : "INSTALANDO FIRMWARE ") + flashPercent + "%";
        else if (sending) b = "CARGANDO PROGRAMA";
        else if (imageSending) b = "ENVIANDO IMAGEN " + imagePercent + "%";
        else if (videoSending) b = "ENVIANDO VÍDEO " + videoPercent + "%";
        else if (link == LINK_CONNECTING) b = transport == TRANSPORT_USB ? "CONECTANDO POR USB" : (silentConnect ? "RECONECTANDO" : "CONECTANDO");
        else if (commandPending) b = commandText;
        else if (scanning) b = "BUSCANDO ESP32";
        boolean changed = b == null ? busyText != null : !b.equals(busyText);
        busyText = b;
        if (changed) for (Listener l : new ArrayList<>(listeners)) l.onBusyChanged();
    }

    // ------------------------------------------------------------------
    //  Busqueda
    // ------------------------------------------------------------------
    private final Runnable scanTimeout = new Runnable() {
        @Override
        public void run() {
            stopScan();
        }
    };

    private final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, final ScanResult result) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    handleScan(result);
                }
            });
        }

        @Override
        public void onBatchScanResults(final List<ScanResult> results) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    for (ScanResult r : results) handleScan(r);
                }
            });
        }

        @Override
        public void onScanFailed(final int errorCode) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    scanning = false;
                    main.removeCallbacks(scanTimeout);
                    computeBusy();
                    notifyLink();
                    notifyMessage("No se pudo buscar dispositivos (código " + errorCode + "). Prueba a apagar y encender el Bluetooth.");
                }
            });
        }
    };

    private void handleScan(ScanResult r) {
        if (!scanning || r == null) return;
        BluetoothDevice d = r.getDevice();
        ScanRecord rec = r.getScanRecord();
        String name = rec != null ? rec.getDeviceName() : null;
        if (name == null) {
            try {
                name = d.getName();
            } catch (SecurityException e) {
                name = null;
            }
        }
        boolean match = name != null && name.startsWith(NAME_PREFIX);
        if (!match && rec != null && rec.getServiceUuids() != null) {
            match = rec.getServiceUuids().contains(new ParcelUuid(SERVICE));
        }
        if (!match) return;
        if (name == null || name.isEmpty()) name = NAME_PREFIX;
        for (Found f : found) {
            if (f.device.getAddress().equals(d.getAddress())) {
                f.rssi = r.getRssi();
                notifyDevices();
                return;
            }
        }
        found.add(new Found(d, name, r.getRssi()));
        notifyDevices();
    }

    public boolean startScan() {
        if (!isEnabled()) return false;
        if (scanning) return true;
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return false;
        found.clear();
        notifyDevices();
        ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try {
            scanner.startScan(null, st, scanCb);
        } catch (SecurityException e) {
            notifyMessage("Falta el permiso de Bluetooth");
            return false;
        } catch (IllegalStateException e) {
            notifyMessage("El Bluetooth está apagado");
            return false;
        }
        scanning = true;
        main.postDelayed(scanTimeout, 12000);
        computeBusy();
        notifyLink();
        return true;
    }

    public void stopScan() {
        if (!scanning) return;
        scanning = false;
        main.removeCallbacks(scanTimeout);
        try {
            if (scanner != null && isEnabled()) scanner.stopScan(scanCb);
        } catch (SecurityException | IllegalStateException e) {
            // ignorar
        }
        computeBusy();
        notifyLink();
    }

    // ------------------------------------------------------------------
    //  Conexion
    // ------------------------------------------------------------------
    private final Runnable connectTimeout = new Runnable() {
        @Override
        public void run() {
            if (link != LINK_CONNECTING) return;
            closeGatt();
            link = LINK_IDLE;
            computeBusy();
            notifyLink();
            if (!silentConnect) notifyMessage("No se pudo conectar: el ESP32 no responde. Comprueba que está encendido y cerca.");
        }
    };

    private final Runnable mtuFallback = new Runnable() {
        @Override
        public void run() {
            if (gatt != null && !mtuDone && link == LINK_CONNECTING) {
                mtuDone = true;
                discover(gatt);
            }
        }
    };

    public void connect(BluetoothDevice d, String name, boolean silent) {
        if (flashing) return;
        stopScan();
        if (gatt != null) closeGatt();
        if (usb != null) closeUsb();
        transport = TRANSPORT_BLE;
        device = d;
        deviceName = name == null || name.isEmpty() ? NAME_PREFIX : name;
        silentConnect = silent;
        attempts = 0;
        link = LINK_CONNECTING;
        remoteState = "NONE";
        remoteProgram = "";
        remoteFw = null;
        remoteUsbRx = 0;
        remoteBoard = "";
        remoteRole = "";
        remoteBoot = "";
        bootReported = false;
        screenStatus = null;
        fwWarned = false;
        main.removeCallbacks(connectTimeout);
        main.postDelayed(connectTimeout, 15000);
        if (!silent) appendLine("» Conectando con " + deviceName + "...", KIND_SYS);
        computeBusy();
        notifyLink();
        openGatt();
    }

    public boolean connectAddress(String address, String name, boolean silent) {
        if (!isEnabled() || address == null) return false;
        try {
            BluetoothDevice d = adapter.getRemoteDevice(address);
            connect(d, name, silent);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void openGatt() {
        mtuDone = false;
        mtu = 23;
        try {
            gatt = device.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            gatt = null;
        }
        if (gatt == null) {
            link = LINK_IDLE;
            main.removeCallbacks(connectTimeout);
            computeBusy();
            notifyLink();
            notifyMessage("No se pudo iniciar la conexión Bluetooth (permiso denegado)");
        }
    }

    public void disconnect() {
        if (link == LINK_IDLE && gatt == null && usb == null) return;
        boolean wasReady = link == LINK_READY;
        closeGatt();
        closeUsb();
        link = LINK_IDLE;
        main.removeCallbacks(connectTimeout);
        failSending("Desconectado");
        if (wasReady) appendLine("» Desconectado de " + deviceName, KIND_SYS);
        computeBusy();
        notifyLink();
    }

    private void closeGatt() {
        main.removeCallbacks(mtuFallback);
        main.removeCallbacks(writeWatchdog);
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (SecurityException e) {
                // ignorar
            }
        }
        gatt = null;
        rxChar = null;
        txChar = null;
        queue.clear();
        writing = false;
        commandPending = false;
        main.removeCallbacks(commandTimeout);
        remoteState = "NONE";
        remoteProgram = "";
        remoteFw = null;
        remoteUsbRx = 0;
        remoteBoard = "";
        remoteRole = "";
        remoteBoot = "";
        bootReported = false;
        screenStatus = null;
        fwWarned = false;
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(final BluetoothGatt g, final int status, final int newState) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    handleConnection(g, status, newState);
                }
            });
        }

        @Override
        public void onMtuChanged(final BluetoothGatt g, final int newMtu, final int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g != gatt || mtuDone) return;
                    mtuDone = true;
                    main.removeCallbacks(mtuFallback);
                    mtu = status == BluetoothGatt.GATT_SUCCESS ? newMtu : 23;
                    discover(g);
                }
            });
        }

        @Override
        public void onServicesDiscovered(final BluetoothGatt g, final int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    handleServices(g, status);
                }
            });
        }

        @Override
        public void onDescriptorWrite(final BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt && link == LINK_CONNECTING) onReady();
                }
            });
        }

        @Override
        public void onCharacteristicWrite(final BluetoothGatt g, BluetoothGattCharacteristic c, final int status) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt) handleWritten(status);
                }
            });
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v == null) return;
            final byte[] copy = v.clone();
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt) handleFrame(copy);
                }
            });
        }

        @Override
        public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            final byte[] copy = value.clone();
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (g == gatt) handleFrame(copy);
                }
            });
        }
    };

    private void handleConnection(final BluetoothGatt g, int status, int newState) {
        if (g != gatt) {
            try {
                g.close();
            } catch (SecurityException e) {
                // ignorar
            }
            return;
        }
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (g != gatt) return;
                    boolean asked;
                    try {
                        asked = g.requestMtu(517);
                    } catch (SecurityException e) {
                        asked = false;
                    }
                    if (asked) main.postDelayed(mtuFallback, 2500);
                    else {
                        mtuDone = true;
                        discover(g);
                    }
                }
            }, 250);
            return;
        }
        if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
            boolean wasReady = link == LINK_READY;
            boolean wasConnecting = link == LINK_CONNECTING;
            closeGatt();
            if (wasConnecting && attempts < 2) {
                // el error 133 es muy comun en Android: se reintenta
                attempts++;
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (link == LINK_CONNECTING && gatt == null && device != null) openGatt();
                    }
                }, 700);
                return;
            }
            link = LINK_IDLE;
            main.removeCallbacks(connectTimeout);
            failSending("Se perdió la conexión");
            if (wasReady) {
                appendLine("» Se perdió la conexión con " + deviceName, KIND_ERR);
                notifyMessage("Se perdió la conexión con el ESP32");
            } else if (wasConnecting && !silentConnect) {
                notifyMessage("No se pudo conectar con " + deviceName + " (código " + status + ")");
            }
            computeBusy();
            notifyLink();
        }
    }

    private void discover(BluetoothGatt g) {
        boolean ok;
        try {
            ok = g.discoverServices();
        } catch (SecurityException e) {
            ok = false;
        }
        if (!ok) failConnect("No se pudieron leer los servicios del dispositivo");
    }

    private void failConnect(String msg) {
        closeGatt();
        link = LINK_IDLE;
        main.removeCallbacks(connectTimeout);
        computeBusy();
        notifyLink();
        if (!silentConnect) notifyMessage(msg);
    }

    @SuppressWarnings("deprecation")
    private void handleServices(BluetoothGatt g, int status) {
        if (g != gatt || link != LINK_CONNECTING) return;
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failConnect("No se pudieron leer los servicios del dispositivo");
            return;
        }
        BluetoothGattService svc = g.getService(SERVICE);
        if (svc == null) {
            failConnect("Ese dispositivo no tiene el firmware X-RTbox");
            return;
        }
        rxChar = svc.getCharacteristic(RX);
        txChar = svc.getCharacteristic(TX);
        if (rxChar == null || txChar == null) {
            failConnect("El firmware del ESP32 no es compatible con esta app");
            return;
        }
        try {
            g.setCharacteristicNotification(txChar, true);
            BluetoothGattDescriptor d = txChar.getDescriptor(CCCD);
            boolean started = false;
            if (d != null) {
                if (Build.VERSION.SDK_INT >= 33) {
                    started = g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
                } else {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    started = g.writeDescriptor(d);
                }
            }
            if (!started) onReady();
        } catch (SecurityException e) {
            failConnect("Falta el permiso de Bluetooth");
        }
    }

    private void onReady() {
        if (link == LINK_READY) return;
        link = LINK_READY;
        attempts = 0;
        main.removeCallbacks(connectTimeout);
        if (transport == TRANSPORT_USB) {
            appendLine("» Enlazado por USB-C (" + deviceName + ")", KIND_OK);
            main.removeCallbacks(usbHello);
            main.postDelayed(usbPing, 4000);
            computeBusy();
            notifyLink();
            return;
        }
        prefs.edit().putString("last_address", device.getAddress()).putString("last_name", deviceName).apply();
        try {
            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        } catch (SecurityException e) {
            // ignorar
        }
        appendLine("» Enlazado con " + deviceName + " (Bluetooth)", KIND_OK);
        enqueue(("M" + mtu).getBytes(StandardCharsets.UTF_8));
        enqueue("I".getBytes(StandardCharsets.UTF_8));
        computeBusy();
        notifyLink();
    }

    // ------------------------------------------------------------------
    //  Escritura
    // ------------------------------------------------------------------
    private final Runnable writeWatchdog = new Runnable() {
        @Override
        public void run() {
            if (!writing) return;
            writing = false;
            queue.clear();
            failSending("El ESP32 dejó de responder");
        }
    };

    private final Runnable pumpRunnable = new Runnable() {
        @Override
        public void run() {
            pump();
        }
    };

    private void enqueue(byte[] data) {
        queue.add(data);
        pump();
    }

    private void pump() {
        if (writing || queue.isEmpty()) return;
        if (transport == TRANSPORT_USB) {
            pumpUsb();
            return;
        }
        if (gatt == null || rxChar == null) return;
        byte[] d = queue.peek();
        if (writeChar(d)) {
            writing = true;
            writeRetries = 0;
            main.postDelayed(writeWatchdog, 6000);
        } else if (++writeRetries > 25) {
            writeRetries = 0;
            queue.clear();
            failSending("No se pudo enviar al ESP32");
        } else {
            main.postDelayed(pumpRunnable, 40);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean writeChar(byte[] d) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return gatt.writeCharacteristic(rxChar, d, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                        == BluetoothStatusCodes.SUCCESS;
            }
            rxChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            rxChar.setValue(d);
            return gatt.writeCharacteristic(rxChar);
        } catch (SecurityException e) {
            return false;
        }
    }

    private void handleWritten(int status) {
        main.removeCallbacks(writeWatchdog);
        writing = false;
        if (status != BluetoothGatt.GATT_SUCCESS) {
            queue.clear();
            failSending("Error al enviar (código " + status + ")");
            return;
        }
        queue.poll();
        pump();
    }

    // ------------------------------------------------------------------
    //  Programas y ordenes
    // ------------------------------------------------------------------
    private final Runnable sendTimeout = new Runnable() {
        @Override
        public void run() {
            if (sending) finishSending(false, "El ESP32 no respondió a tiempo");
        }
    };

    private final Runnable commandTimeout = new Runnable() {
        @Override
        public void run() {
            commandPending = false;
            computeBusy();
        }
    };

    /** Envia un programa al ESP32. Devuelve false si no hay conexion. */
    public boolean sendProgram(String name, String code) {
        if (link != LINK_READY) return false;
        if (sending) {
            notifyMessage("Ya se está cargando un programa, espera un momento");
            return true;
        }
        String clean = code.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "");
        byte[] data = clean.getBytes(StandardCharsets.UTF_8);
        if (data.length == 0) {
            notifyResult(false, name, "El programa está vacío");
            return true;
        }
        if (data.length > MAX_PROGRAM) {
            notifyResult(false, name, "El programa es demasiado grande (" + data.length + " bytes, máximo " + MAX_PROGRAM + ")");
            return true;
        }
        CRC32 crc = new CRC32();
        crc.update(data);
        String wn = wireName(name);
        queue.add(("B" + data.length + "|" + Long.toHexString(crc.getValue()) + "|" + wn).getBytes(StandardCharsets.UTF_8));
        int chunk = transport == TRANSPORT_USB ? USB_CHUNK : Math.max(19, Math.min(mtu - 4, 500));
        for (int off = 0; off < data.length; off += chunk) {
            int n = Math.min(chunk, data.length - off);
            byte[] f = new byte[n + 1];
            f[0] = 'D';
            System.arraycopy(data, off, f, 1, n);
            queue.add(f);
        }
        queue.add(new byte[]{'E'});
        sending = true;
        gotReceived = false;
        sendingName = name;
        lastError = null;
        main.removeCallbacks(sendTimeout);
        main.postDelayed(sendTimeout, 25000 + data.length / 10);
        appendLine("» Cargando '" + name + "' (" + data.length + " bytes)...", KIND_SYS);
        computeBusy();
        pump();
        return true;
    }

    private void failSending(String msg) {
        if (sending) finishSending(false, msg);
        if (imageSending) finishImage(false, msg);
        if (videoSending) finishVideo(false, msg);
    }

    private void finishSending(boolean ok, String msg) {
        if (!sending) return;
        sending = false;
        main.removeCallbacks(sendTimeout);
        computeBusy();
        notifyResult(ok, sendingName, msg);
    }

    private void command(String cmd, String busy) {
        if (link != LINK_READY) return;
        commandPending = true;
        commandText = busy;
        main.removeCallbacks(commandTimeout);
        main.postDelayed(commandTimeout, 4000);
        computeBusy();
        enqueue(cmd.getBytes(StandardCharsets.UTF_8));
    }

    public void sendStop() {
        command("S", "DETENIENDO");
    }

    public void sendRun() {
        command("R", "REINICIANDO");
    }

    public void requestInfo() {
        if (link == LINK_READY) enqueue("I".getBytes(StandardCharsets.UTF_8));
    }

    /** Envia texto a la entrada Serial del programa (Serial.read / readStringUntil). */
    public void sendInput(String text) {
        if (link != LINK_READY) return;
        byte[] data = (text + "\n").getBytes(StandardCharsets.UTF_8);
        int chunk = transport == TRANSPORT_USB ? USB_CHUNK : Math.max(19, Math.min(mtu - 4, 500));
        for (int off = 0; off < data.length; off += chunk) {
            int n = Math.min(chunk, data.length - off);
            byte[] f = new byte[n + 1];
            f[0] = 'W';
            System.arraycopy(data, off, f, 1, n);
            enqueue(f);
        }
        appendLine("> " + text, KIND_IN);
    }

    // ------------------------------------------------------------------
    //  USB-C (OTG)
    // ------------------------------------------------------------------
    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override
        public void onReceive(Context c, Intent intent) {
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                UsbPermissionCallback cb = pendingPermission;
                pendingPermission = null;
                if (cb != null) cb.onResult(granted);
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d != null && usbDevice != null && d.getDeviceName().equals(usbDevice.getDeviceName()) && usb != null) {
                    boolean wasReady = link == LINK_READY;
                    closeUsb();
                    link = LINK_IDLE;
                    failSending("Se desconecto el cable USB");
                    if (wasReady) {
                        appendLine("» Cable USB desconectado", KIND_ERR);
                        notifyMessage("Se desconecto el cable USB del ESP32");
                    }
                    computeBusy();
                    notifyLink();
                }
            }
        }
    };

    /** Dispositivos USB conectados que parecen un ESP32 (puerto serie compatible). */
    public List<UsbDevice> getUsbDevices() {
        List<UsbDevice> out = new ArrayList<>();
        if (usbManager == null) return out;
        for (UsbDevice d : usbManager.getDeviceList().values()) {
            if (UsbSerial.isSupported(d)) out.add(d);
        }
        return out;
    }

    public boolean hasUsbPermission(UsbDevice d) {
        return usbManager != null && usbManager.hasPermission(d);
    }

    public void requestUsbPermission(UsbDevice d, UsbPermissionCallback cb) {
        if (usbManager == null) {
            cb.onResult(false);
            return;
        }
        if (usbManager.hasPermission(d)) {
            cb.onResult(true);
            return;
        }
        pendingPermission = cb;
        Intent i = new Intent(ACTION_USB_PERMISSION);
        i.setPackage(ctx.getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usbManager.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, i, flags));
    }

    private final Runnable usbHello = new Runnable() {
        @Override
        public void run() {
            if (transport != TRANSPORT_USB || link != LINK_CONNECTING || usb == null) return;
            // si el firmware X-RTbox esta arrancando (la primera vez prepara la memoria) se le espera hasta ~20 s
            int limit = usbBootLog.indexOf("[X-RTbox]") >= 0 ? 24 : 8;
            if (helloTries++ >= limit) {
                final UsbSerial port = usb;
                if (!usbResetTried && !port.isNativeUsb()) {
                    // no contesta: se reinicia la placa (EN) para que arranque y ver que dice
                    usbResetTried = true;
                    helloTries = 0;
                    usbBootLog.setLength(0);
                    appendLine("» No contesta: se reinicia la placa para ver qué dice al arrancar...", KIND_SYS);
                    usbWriter.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                port.setLines(false, true);    // EN a 0 (IO0 libre): reinicio normal
                                Thread.sleep(150);
                                port.setLines(false, false);
                            } catch (Exception e) {
                                // sin auto-reset: se sigue esperando
                            }
                        }
                    });
                    main.postDelayed(this, 1500);
                    return;
                }
                final String log = usbBootLog.toString();
                final String diag = diagnoseBootLog(log, port.isNativeUsb());
                closeUsb();
                link = LINK_IDLE;
                computeBusy();
                notifyLink();
                appendLine("» El ESP32 del USB no responde: " + diag, KIND_ERR);
                final String tail = lastLines(log, 28);
                for (Listener l : new ArrayList<>(listeners)) l.onUsbNoAnswer(diag, tail);
                return;
            }
            writeUsbRaw(UsbFraming.encode('I', new byte[0]));
            main.postDelayed(this, 900);
        }
    };

    static String lastLines(String log, int n) {
        String t = log == null ? "" : log.replace("\r", "").trim();
        if (t.isEmpty()) return "";
        String[] ls = t.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, ls.length - n); i < ls.length; i++) {
            String x = ls[i];
            if (x.length() > 120) x = x.substring(0, 120) + "…";
            if (b.length() > 0) b.append('\n');
            b.append(x);
        }
        return b.toString();
    }

    private static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + what.length())) n++;
        return n;
    }

    /** Explica, con lo que dijo la placa al arrancar, por que no contesta. */
    static String diagnoseBootLog(String log, boolean nativeUsb) {
        String l = log == null ? "" : log;
        if (l.contains("Brownout") || l.contains("BROWNOUT")) {
            return "A la placa le falta corriente: se apaga sola al arrancar. Prueba con otro cable USB-C o aliméntala con un cargador de 5 V y enlázala por Bluetooth.";
        }
        if (l.contains("waiting for download") || l.contains("DOWNLOAD")) {
            return "La placa está en modo programación (como si BOOT estuviera pulsado). Suelta BOOT y pulsa RST/EN; si sigue igual, pulsa INSTALAR FIRMWARE.";
        }
        if (l.contains("Guru Meditation") || l.contains("abort()") || l.contains("Backtrace:") || l.contains("panic'ed")
                || l.contains("assert failed") || count(l, "rst:") >= 2) {
            return "El firmware de la placa se cuelga al arrancar y se reinicia una y otra vez. Pulsa BORRAR FIRMWARE y luego INSTALAR FIRMWARE; "
                    + "si vuelve a pasar, mándame el texto de abajo.";
        }
        if (l.contains("invalid header") || l.contains("flash read err") || l.contains("No bootable")
                || (l.contains("image") && l.contains("invalid"))) {
            return "La memoria de la placa no tiene ningún firmware que arranque (está vacía o dañada). Pulsa INSTALAR FIRMWARE.";
        }
        if (l.contains("[X-RTbox]")) {
            return "El firmware X-RTbox arranca pero no termina de contestar. Pulsa BORRAR FIRMWARE y vuelve a instalarlo; si sigue igual, mándame el texto de abajo.";
        }
        if (l.contains("rst:") || l.contains("ESP-ROM") || l.contains("ets ")) {
            return "La placa arranca, pero con otro programa (no el firmware X-RTbox). Pulsa INSTALAR FIRMWARE.";
        }
        String t = l.trim();
        if (!t.isEmpty()) {
            int bad = 0;
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c == '\uFFFD' || (c < 32 && c != '\n' && c != '\t')) bad++;
            }
            if (bad * 3 > t.length()) return "Llegan datos que no se entienden: la placa tiene otro programa (no X-RTbox). Pulsa INSTALAR FIRMWARE.";
            return "La placa tiene otro programa (no el firmware X-RTbox). Pulsa INSTALAR FIRMWARE.";
        }
        if (nativeUsb) {
            return "No contesta nada. Si acabas de instalar, espera unos segundos y vuelve a pulsar USB-C; si sigue igual, pulsa INSTALAR FIRMWARE.";
        }
        return "No llega nada de la placa. Comprueba que está encendida y el cable (algunos solo cargan); si sigue igual, "
                + "mantén pulsado BOOT, pulsa y suelta RST y pulsa INSTALAR FIRMWARE.";
    }

    private final Runnable usbPing = new Runnable() {
        @Override
        public void run() {
            if (transport != TRANSPORT_USB || link != LINK_READY) return;
            if (queue.isEmpty() && !writing) enqueue(new byte[]{'P'});
            main.postDelayed(this, 4000);
        }
    };


    /** Para que se va a usar el proximo enlace (lo recuerda tambien para reconectar). */
    public void setPurpose(int p) {
        linkPurpose = p;
        prefs.edit().putInt("purpose", p).apply();
    }

    public int getPurpose() {
        return linkPurpose;
    }

    /** La ESP32-32E enlazada desde ENLAZAR: solo su pantalla (fotos y videos). */
    public boolean isScreenOnlyLink() {
        return link == LINK_READY && BOARD_E32.equals(remoteBoard) && linkPurpose == PURPOSE_SCREEN;
    }

    /** Enlazada desde MAESTRO / ESCLAVO: solo la configuracion maestro / esclavo. */
    public boolean isConfigLink() {
        return link == LINK_READY && linkPurpose == PURPOSE_MS;
    }

    /** Placa que se vio en esa direccion Bluetooth la ultima vez ("" si nunca se enlazo). */
    public String knownBoard(String address) {
        if (address == null) return "";
        String b = prefs.getString("placa:" + address, "");
        if (b.isEmpty() && isKnownE32(address)) return BOARD_E32;
        return b;
    }

    /** Esa direccion Bluetooth ya se vio que es una ESP32-32E (para marcarla en la lista). */
    public boolean isKnownE32(String address) {
        return address != null && prefs.getStringSet("e32", new java.util.HashSet<String>()).contains(address);
    }

    /** Enlaza con el ESP32 conectado por USB (hace falta el permiso). */
    public void connectUsb(final UsbDevice d) {
        if (flashing) return;
        stopScan();
        if (gatt != null) closeGatt();
        if (usb != null) closeUsb();
        transport = TRANSPORT_USB;
        usbDevice = d;
        deviceName = UsbSerial.describe(d);
        link = LINK_CONNECTING;
        silentConnect = false;
        remoteState = "NONE";
        remoteProgram = "";
        remoteFw = null;
        remoteUsbRx = 0;
        remoteBoard = "";
        remoteRole = "";
        remoteBoot = "";
        bootReported = false;
        screenStatus = null;
        fwWarned = false;
        usbBootLog.setLength(0);
        usbResetTried = false;
        appendLine("» Conectando por USB-C (" + deviceName + ")...", KIND_SYS);
        computeBusy();
        notifyLink();
        final UsbSerial port = new UsbSerial(d);
        try {
            port.open(usbManager);
            port.setBaud(115200);
            port.setLines(false, false);   // sin tocar EN/IO0: no se reinicia el ESP32
        } catch (IOException e) {
            port.close();
            link = LINK_IDLE;
            computeBusy();
            notifyLink();
            notifyMessage("No se pudo abrir el USB: " + e.getMessage());
            return;
        }
        usb = port;
        utfPending = new byte[0];
        usbParser = new UsbFraming.Parser(new UsbFraming.Sink() {
            @Override
            public void onText(byte[] data) {
                String t = decodeStream(data).replace("\r", "");
                if (link == LINK_CONNECTING) {
                    usbBootLog.append(t);
                    if (usbBootLog.length() > 12000) usbBootLog.delete(0, usbBootLog.length() - 8000);
                }
                appendConsole(t, KIND_OUT);
            }

            @Override
            public void onFrame(char type, String text) {
                if (type == 'A') {
                    // el acuse indica que trama confirma: se ignoran los de los saludos
                    byte[] head = queue.peek();
                    char acked = text.isEmpty() ? 0 : text.charAt(0);
                    if (writing && head != null && (acked == 0 || acked == (char) (head[0] & 0xFF))) {
                        handleWritten(BluetoothGatt.GATT_SUCCESS);
                    }
                    return;
                }
                byte[] t = text.getBytes(StandardCharsets.UTF_8);
                byte[] f = new byte[t.length + 1];
                f[0] = (byte) type;
                System.arraycopy(t, 0, f, 1, t.length);
                handleFrame(f);
            }
        });
        port.startReading(new UsbSerial.DataListener() {
            @Override
            public void onData(final byte[] data) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (usb == port && usbParser != null) usbParser.feed(data);
                    }
                });
            }
        });
        helloTries = 0;
        main.postDelayed(usbHello, 300);
    }

    private void writeUsbRaw(final byte[] wire) {
        final UsbSerial port = usb;
        if (port == null) return;
        usbWriter.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    port.write(wire);
                } catch (IOException e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (usb == port) {
                                writing = false;
                                main.removeCallbacks(writeWatchdog);
                                queue.clear();
                                failSending("Error al enviar por USB");
                            }
                        }
                    });
                }
            }
        });
    }

    private void pumpUsb() {
        if (usb == null) return;
        byte[] d = queue.peek();
        writing = true;
        main.postDelayed(writeWatchdog, 5000);
        writeUsbRaw(UsbFraming.encode((char) (d[0] & 0xFF), Arrays.copyOfRange(d, 1, d.length)));
    }

    private void closeUsb() {
        main.removeCallbacks(usbHello);
        main.removeCallbacks(usbPing);
        main.removeCallbacks(writeWatchdog);
        if (usb != null) {
            final UsbSerial port = usb;
            usb = null;
            usbParser = null;
            port.stopReading();
            port.close();
        }
        if (transport == TRANSPORT_USB) {
            queue.clear();
            writing = false;
            commandPending = false;
            main.removeCallbacks(commandTimeout);
            remoteState = "NONE";
            remoteProgram = "";
            remoteFw = null;
            remoteUsbRx = 0;
            remoteBoard = "";
            remoteRole = "";
            remoteBoot = "";
            screenStatus = null;
            fwWarned = false;
        }
    }

    // ------------------------------------------------------------------
    //  Instalar el firmware X-RTbox por USB
    // ------------------------------------------------------------------
    /** Version del firmware que trae la app (assets/firmware/version.txt), o "" si no la tiene. */
    public String getBundledFirmwareVersion() {
        if (bundledFw != null) return bundledFw;
        bundledFw = "";
        try (InputStream in = ctx.getAssets().open("firmware/version.txt")) {
            byte[] b = new byte[64];
            int n = in.read(b);
            if (n > 0) bundledFw = new String(b, 0, n, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            // app compilada sin version
        }
        return bundledFw;
    }

    /** Version del firmware del ESP32 enlazado: null si aun no se sabe, "" si es antiguo (no la envia). */
    public String getRemoteFirmwareVersion() {
        return remoteFw;
    }

    /** true si el ESP32 enlazado tiene un firmware distinto del que trae la app. */
    public boolean isFirmwareOutdated() {
        String b = getBundledFirmwareVersion();
        return link == LINK_READY && remoteFw != null && !b.isEmpty() && !b.equals(remoteFw);
    }

    /** El ESP32 enlazado por USB (o null). */
    public UsbDevice getConnectedUsbDevice() {
        return transport == TRANSPORT_USB ? usbDevice : null;
    }

    // ------------------------------------------------------------------
    //  Placa e imagen para su pantalla
    // ------------------------------------------------------------------
    public String getRemoteBoard() {
        return remoteBoard;
    }

    /** true si la placa enlazada tiene pantalla (y el firmware X-RTbox la controla). */
    /** Ancho y alto de la pantalla de la placa enlazada (vertical). */
    public int screenW() {
        return BOARD_E32.equals(remoteBoard) ? 240 : SCREEN_W;
    }

    public int screenH() {
        return SCREEN_H;
    }

    /** Papel en el enlace maestro-esclavo: "M", "S<rx>,<tx>" o "" (de la trama T). */
    public String getRemoteRole() {
        return link == LINK_READY ? remoteRole : "";
    }

    /** Ya se sabe que placa y firmware hay al otro lado (llego la trama T). */
    public boolean knowsRemote() {
        return link == LINK_READY && remoteFw != null;
    }

    public boolean isMaster() {
        return link == LINK_READY && BOARD_E32.equals(remoteBoard);
    }

    /** Activa el modo esclavo por cable en la placa enlazada (rx o tx -1 = sin cable). */
    public void configureSlave(int rx, int tx) {
        if (link != LINK_READY) return;
        enqueue(("Xc" + rx + "|" + tx).getBytes(StandardCharsets.UTF_8));
    }

    /** Reinicio normal de la placa enlazada (sale del MODO SEGURO). */
    public void restartBoard() {
        if (link != LINK_READY) return;
        appendLine("» Reiniciando la placa...", KIND_SYS);
        enqueue("Xr".getBytes(StandardCharsets.UTF_8));
    }

    public boolean isSafeMode() {
        return link == LINK_READY && remoteBoot.startsWith("S");
    }

    static String bootStageName(int s, boolean master) {
        switch (s) {
            case 1: return "inicio";
            case 2: return "memoria interna";
            case 3: return master ? "tarjeta SD y táctil" : "cable del maestro";
            case 4: return "Bluetooth";
            case 5: return "pantalla";
            case 6: return "tareas";
            case 7: return "primer minuto en marcha";
            case 8: return "programa guardado";
            case 9: return "maestro (enlace con el esclavo)";
            case 100: return "funcionando";
            default: return "desconocido";
        }
    }

    static String bootReasonName(int r) {
        switch (r) {
            case 4: return "fallo del firmware";
            case 5:
            case 6:
            case 7: return "se quedó bloqueada";
            case 9: return "le faltó corriente";
            default: return "reinicio (" + r + ")";
        }
    }

    /** Detalles opcionales del campo de arranque: que se bloqueo y si falto memoria. */
    private static String bootExtra(String[] q, int from) {
        StringBuilder b = new StringBuilder();
        if (q.length > from && !q[from].trim().isEmpty()) b.append(" [").append(q[from].trim()).append("]");
        try {
            long mem = q.length > from + 1 ? Long.parseLong(q[from + 1].trim()) : 0;
            if (mem > 0) b.append(". Antes le faltó memoria (pidió ").append(mem).append(" bytes)");
        } catch (NumberFormatException e) {
            // sin dato
        }
        return b.toString();
    }

    /** Texto para el usuario a partir del campo de arranque de la trama T ("" si no hay nada que contar). */
    static String bootReportText(String f, boolean master) {
        try {
            if (f.startsWith("S")) {
                String[] q = f.substring(1).split(",");
                int level = Integer.parseInt(q[0]), stage = Integer.parseInt(q[1]), reason = Integer.parseInt(q[2]);
                StringBuilder b = new StringBuilder();
                b.append("La placa se ha reiniciado sola varias veces mientras arrancaba (")
                        .append(bootReasonName(reason)).append(", en el paso: ").append(bootStageName(stage, master)).append(bootExtra(q, 3)).append(").\n\n");
                if (level >= 2) {
                    b.append("Para que puedas verla ha arrancado solo con el USB: sin Bluetooth, sin pantalla, sin tarjeta SD y sin ejecutar el programa guardado.");
                } else {
                    b.append("Para que puedas verla ha arrancado sin ese paso y sin ejecutar el programa guardado.");
                }
                b.append("\n\nREINICIAR NORMAL lo vuelve a intentar. Si se repite, pulsa BORRAR FIRMWARE y vuelve a instalarlo");
                if (reason == 9) b.append(", y prueba con otro cable o un cargador (le falta corriente)");
                if (stage == 8) b.append(", o manda otro programa: el guardado es el que la cuelga");
                b.append('.');
                return b.toString();
            }
            if (f.startsWith("C")) {
                String[] q = f.substring(1).split(",");
                int stage = Integer.parseInt(q[0]), reason = Integer.parseInt(q[1]);
                return "La placa se reinició sola (" + bootReasonName(reason) + ", en: " + bootStageName(stage, master) + bootExtra(q, 2) + "). Ya funciona.";
            }
        } catch (RuntimeException e) {
            // campo raro: no se cuenta nada
        }
        return "";
    }

    private void reportBoot(String f) {
        final String text = bootReportText(f, BOARD_E32.equals(remoteBoard));
        if (text.isEmpty()) return;
        if (f.startsWith("S")) {
            appendLine("⚠ MODO SEGURO: " + text.replace("\n\n", " "), KIND_ERR);
            main.post(new Runnable() {
                @Override
                public void run() {
                    for (Listener l : new ArrayList<>(listeners)) l.onBoardSafeMode(text);
                }
            });
        } else {
            appendLine("⚠ " + text, KIND_SYS);
        }
    }

    /** Pide al maestro la lista de programas de su SD (llega en onMasterLibrary). */
    public void requestLibrary() {
        if (isMaster()) enqueue("Xl".getBytes(StandardCharsets.UTF_8));
    }

    public void deleteFromLibrary(String fileName) {
        if (isMaster()) enqueue(("Xd" + fileName).getBytes(StandardCharsets.UTF_8));
    }

    /** Copia programas (nombre y codigo) a la SD del maestro. Devuelve cuantos se encolaron. */
    public int copyToMasterSd(List<String> names, List<String> codes) {
        if (!isMaster() || sending || imageSending || videoSending || flashing) return 0;
        int n = 0;
        int chunk = transport == TRANSPORT_USB ? USB_CHUNK : Math.max(19, Math.min(mtu - 4, 500));
        for (int i = 0; i < names.size(); i++) {
            byte[] data = codes.get(i).getBytes(StandardCharsets.UTF_8);
            if (data.length == 0 || data.length > 32 * 1024) continue;
            CRC32 crc = new CRC32();
            crc.update(data);
            queue.add(("L" + data.length + "|" + Long.toHexString(crc.getValue()) + "|" + names.get(i)).getBytes(StandardCharsets.UTF_8));
            for (int off = 0; off < data.length; off += chunk) {
                int m = Math.min(chunk, data.length - off);
                byte[] f = new byte[m + 1];
                f[0] = 'D';
                System.arraycopy(data, off, f, 1, m);
                queue.add(f);
            }
            queue.add(new byte[]{'E'});
            n++;
        }
        queue.add("Xl".getBytes(StandardCharsets.UTF_8));
        appendLine("» Copiando " + n + " programas a la SD del maestro...", KIND_SYS);
        pump();
        return n;
    }

    /**
     * Orden para CONTROLAR EL MAESTRO: s estado, t0/t1 destino este maestro/cable, b buscar esclavos Bluetooth,
     * u&lt;i&gt; elegir el encontrado i, m0/m1 lista de la memoria/SD, g&lt;sitio&gt;|&lt;nombre&gt; cargar, x parar, y otra vez,
     * o consola.
     */
    public void masterCommand(String cmd) {
        if (isMaster()) enqueue(("X" + cmd).getBytes(StandardCharsets.UTF_8));
    }

    private MasterCtl ctlBuilding = null;
    private MasterProgs progsBuilding = null;
    private List<String> consoleBuilding = new ArrayList<>();

    private void masterControlFrame(String f) {
        char t = f.charAt(0);
        String body = f.substring(1);
        if (t == 's') {
            String[] p = body.split("\\|", -1);
            if (p.length < 9) return;
            MasterCtl c = new MasterCtl();
            c.target = Integer.parseInt(p[0].trim());
            c.targetName = p[1];
            c.state = p[2];
            c.connected = "1".equals(p[3].trim());
            c.busy = p[4];
            c.conSeq = Long.parseLong(p[5].trim());
            c.sd = "1".equals(p[6].trim());
            c.foundCount = Integer.parseInt(p[7].trim());
            StringBuilder m = new StringBuilder(p[8]);
            for (int i = 9; i < p.length; i++) m.append('|').append(p[i]);
            c.msg = m.toString().trim();
            ctlBuilding = c;
        } else if (t == 'f' && ctlBuilding != null) {
            String[] p = body.split("\\|", -1);
            if (p.length < 4) return;
            ctlBuilding.foundNames.add(p[1]);
            ctlBuilding.foundAddrs.add(p[2]);
            ctlBuilding.foundRssi.add(Integer.parseInt(p[3].trim()));
        } else if (t == 'm') {
            String[] p = body.split("\\|", -1);
            if (p.length < 4) return;
            MasterProgs g = new MasterProgs();
            g.src = Integer.parseInt(p[0].trim());
            g.count = Integer.parseInt(p[1].trim());
            g.freeKb = Long.parseLong(p[2].trim());
            g.totalKb = Long.parseLong(p[3].trim());
            progsBuilding = g;
        } else if (t == 'q' && progsBuilding != null) {
            int k = body.lastIndexOf('|');
            progsBuilding.names.add(k >= 0 ? body.substring(0, k) : body);
            progsBuilding.sizes.add(k >= 0 ? Long.parseLong(body.substring(k + 1).trim()) : 0L);
        } else if (t == 'o') {
            if (consoleBuilding == null) consoleBuilding = new ArrayList<>();
            consoleBuilding.add(body);
            return;
        } else if (t == 'O') {
            List<String> lines = consoleBuilding == null ? new ArrayList<String>() : consoleBuilding;
            consoleBuilding = new ArrayList<>();
            for (Listener l : new ArrayList<>(listeners)) l.onMasterConsole(lines);
            return;
        } else {
            return;
        }
        if (ctlBuilding != null && ctlBuilding.foundNames.size() >= ctlBuilding.foundCount) {
            MasterCtl done = ctlBuilding;
            ctlBuilding = null;
            for (Listener l : new ArrayList<>(listeners)) l.onMasterControl(done);
        }
        if (progsBuilding != null && progsBuilding.names.size() >= progsBuilding.count) {
            MasterProgs done = progsBuilding;
            progsBuilding = null;
            for (Listener l : new ArrayList<>(listeners)) l.onMasterPrograms(done);
        }
    }

    private LibraryInfo libBuilding = null;

    private void libraryFrame(String f) {
        if (f.isEmpty()) return;
        if ("sfmqoO".indexOf(f.charAt(0)) >= 0) {   // CONTROLAR EL MAESTRO
            try {
                masterControlFrame(f);
            } catch (RuntimeException e) {
                // mensaje roto: se ignora
            }
            return;
        }
        try {
            if (f.charAt(0) == 'l') {
                String[] p = f.substring(1).split("\\|", -1);
                LibraryInfo in = new LibraryInfo();
                in.count = Integer.parseInt(p[0].trim());
                in.freeKb = p.length > 1 ? Long.parseLong(p[1].trim()) : 0;
                in.totalKb = p.length > 2 ? Long.parseLong(p[2].trim()) : 0;
                in.sd = p.length > 3 && "1".equals(p[3].trim());
                libBuilding = in;
            } else if (f.charAt(0) == 'p' && libBuilding != null) {
                String body = f.substring(1);
                int k = body.lastIndexOf('|');
                libBuilding.names.add(k >= 0 ? body.substring(0, k) : body);
                libBuilding.sizes.add(k >= 0 ? Long.parseLong(body.substring(k + 1).trim()) : 0L);
            } else {
                return;
            }
        } catch (RuntimeException e) {
            return;
        }
        if (libBuilding != null && libBuilding.names.size() >= libBuilding.count) {
            LibraryInfo done = libBuilding;
            libBuilding = null;
            for (Listener l : new ArrayList<>(listeners)) l.onMasterLibrary(done);
        }
    }

    public boolean hasScreen() {
        return link == LINK_READY && (BOARD_WS147.equals(remoteBoard) || BOARD_E32.equals(remoteBoard));
    }

    public boolean isImageSending() {
        return imageSending;
    }

    /** Envia una imagen RGB565 (2 bytes por pixel, primero el byte alto) a la pantalla de la placa. */
    public boolean sendImage(byte[] rgb565, int w, int h) {
        return sendImage(rgb565, w, h, -1);
    }

    /** dest: 0 memoria interna, 1 tarjeta SD (ESP32-32E); -1 donde este lo que se ve. */
    public boolean sendImage(byte[] rgb565, int w, int h, int dest) {
        if (link != LINK_READY || sending || imageSending || videoSending || flashing) return false;
        CRC32 crc = new CRC32();
        crc.update(rgb565);
        queue.add(("G" + rgb565.length + "|" + Long.toHexString(crc.getValue()) + "|" + w + "|" + h + (dest >= 0 ? "|" + dest : "")).getBytes(StandardCharsets.UTF_8));
        int chunk = bulkChunk();
        int frames = 1;
        for (int off = 0; off < rgb565.length; off += chunk) {
            int n = Math.min(chunk, rgb565.length - off);
            byte[] f = new byte[n + 1];
            f[0] = 'H';
            System.arraycopy(rgb565, off, f, 1, n);
            queue.add(f);
            frames++;
        }
        queue.add(new byte[]{'J'});
        imageFrames = frames + 1;
        imageSending = true;
        imagePercent = 0;
        appendLine("» Enviando la imagen a la pantalla (" + (rgb565.length / 1024) + " KB)...", KIND_SYS);
        main.removeCallbacks(imageTimeout);
        main.postDelayed(imageTimeout, 30000 + rgb565.length / 4);
        main.postDelayed(imageProgress, 200);
        computeBusy();
        notifyLink();
        pump();
        return true;
    }

    private void finishImage(boolean ok, String msg) {
        if (!imageSending) return;
        imageSending = false;
        main.removeCallbacks(imageTimeout);
        main.removeCallbacks(imageProgress);
        appendLine((ok ? "✔ " : "✖ ") + msg, ok ? KIND_OK : KIND_ERR);
        computeBusy();
        notifyLink();
        for (Listener l : new ArrayList<>(listeners)) l.onImageResult(ok, msg);
    }

    // ------------------------------------------------------------------
    //  Video y control de la pantalla de la placa
    // ------------------------------------------------------------------
    // Por USB, trozos de 600 bytes (tramas de ~800) solo si la placa tiene buffer de recepcion grande;
    // el USB de los C3/C6 guarda solo 256 bytes por defecto y lo que no cabe se pierde.
    private static final int BIG_USB_CHUNK = 600;
    private int remoteUsbRx = 0;

    private int bulkChunk() {
        if (transport != TRANSPORT_USB) return Math.max(19, Math.min(mtu - 4, 500));
        return remoteUsbRx >= 2048 ? BIG_USB_CHUNK : USB_CHUNK;
    }

    public boolean isVideoSending() {
        return videoSending;
    }

    public int getVideoPercent() {
        return videoPercent;
    }

    /** Ultimo estado recibido de la pantalla de la placa (o null). */
    public ScreenStatus getScreenStatus() {
        return hasScreen() ? screenStatus : null;
    }

    /** Pide a la placa el estado de su pantalla (llega en onScreenStatus). */
    public void requestScreenStatus() {
        if (hasScreen()) enqueue("Ci".getBytes(StandardCharsets.UTF_8));
    }

    /** Orden para la pantalla: v1 reproducir video, v0 pararlo, vd borrarlo, id borrar la imagen. */
    public void screenCommand(String cmd) {
        if (hasScreen()) enqueue(("C" + cmd).getBytes(StandardCharsets.UTF_8));
    }

    /** Envia un video (fichero XRV1 con los fotogramas en JPEG) a la pantalla de la placa. */
    public boolean sendVideo(byte[] xrv) {
        return sendVideo(xrv, -1);
    }

    /** dest: 0 memoria interna, 1 tarjeta SD (ESP32-32E); -1 donde este lo que se ve. */
    public boolean sendVideo(byte[] xrv, int dest) {
        if (link != LINK_READY || sending || imageSending || videoSending || flashing) return false;
        CRC32 crc = new CRC32();
        crc.update(xrv);
        queue.add(("V" + xrv.length + "|" + Long.toHexString(crc.getValue()) + (dest >= 0 ? "|" + dest : "")).getBytes(StandardCharsets.UTF_8));
        int chunk = bulkChunk();
        int frames = 1;
        for (int off = 0; off < xrv.length; off += chunk) {
            int n = Math.min(chunk, xrv.length - off);
            byte[] f = new byte[n + 1];
            f[0] = 'U';
            System.arraycopy(xrv, off, f, 1, n);
            queue.add(f);
            frames++;
        }
        queue.add(new byte[]{'N'});
        videoFramesQueued = frames + 1;
        videoSending = true;
        videoPercent = 0;
        appendLine("» Enviando el vídeo a la pantalla (" + (xrv.length / 1024) + " KB)...", KIND_SYS);
        main.removeCallbacks(videoTimeout);
        // por Bluetooth van unos 15-30 KB/s; la placa ademas lo graba en su memoria
        main.postDelayed(videoTimeout, 60000L + xrv.length / (transport == TRANSPORT_USB ? 8 : 4));
        main.postDelayed(videoProgress, 250);
        computeBusy();
        notifyLink();
        pump();
        return true;
    }

    /** Cancela un envio de video en curso. */
    public void cancelVideo() {
        if (!videoSending) return;
        byte[] head = writing ? queue.peek() : null;   // la que ya esta saliendo termina normalmente
        queue.clear();
        if (head != null) queue.add(head);
        finishVideo(false, "Envío cancelado");
    }

    private void finishVideo(boolean ok, String msg) {
        if (!videoSending) return;
        videoSending = false;
        main.removeCallbacks(videoTimeout);
        main.removeCallbacks(videoProgress);
        appendLine((ok ? "✔ " : "✖ ") + msg, ok ? KIND_OK : KIND_ERR);
        computeBusy();
        notifyLink();
        for (Listener l : new ArrayList<>(listeners)) l.onVideoResult(ok, msg);
        requestScreenStatus();
    }

    private void screenStatusFrame(String f) {
        String[] p = f.split("\\|", -1);
        if (p.length < 7) return;
        try {
            ScreenStatus s = new ScreenStatus();
            s.showing = p[0].trim();
            s.hasImage = "1".equals(p[1].trim());
            s.videoFrames = Integer.parseInt(p[2].trim());
            s.videoFps = Integer.parseInt(p[3].trim());
            s.videoScale = Integer.parseInt(p[4].trim());
            s.freeForVideo = Long.parseLong(p[5].trim());
            s.realFps10 = Integer.parseInt(p[6].trim());
            s.videoBytes = p.length > 7 ? Long.parseLong(p[7].trim()) : 0;
            if (p.length > 12) {
                s.sd = "1".equals(p[8].trim());
                s.loc = Integer.parseInt(p[9].trim());
                s.memFree = Long.parseLong(p[10].trim());
                s.sdFree = Long.parseLong(p[11].trim());
                s.have = Integer.parseInt(p[12].trim());
            } else {
                s.have = (s.hasImage ? 1 : 0) | (s.videoFrames > 0 ? 2 : 0);
            }
            s.time = System.currentTimeMillis();
            screenStatus = s;
        } catch (RuntimeException e) {
            return;
        }
        for (Listener l : new ArrayList<>(listeners)) l.onScreenStatus();
    }

    // ---- osciloscopio dibujado en la pantalla de la placa ----
    private boolean lcdScopeOn = false;
    private boolean lcdMirror = false;     // la placa tambien manda sus capturas al movil

    /** Arranca o ajusta el osciloscopio de la pantalla de la placa (chanPin -1 = todos los pines). */
    public void setLcdScope(int divUs, int trigPin, int chanPin, int mvPerDiv, boolean run) {
        setLcdScope(divUs, trigPin, chanPin, mvPerDiv, run, false);
    }

    /** Igual, y con mirror = true la placa manda tambien cada captura al movil (osciloscopio en los dos a la vez). */
    public void setLcdScope(int divUs, int trigPin, int chanPin, int mvPerDiv, boolean run, boolean mirror) {
        if (!hasScreen()) return;
        lcdScopeOn = true;
        lcdMirror = mirror;
        enqueue(("Cs" + divUs + "|" + trigPin + "|" + chanPin + "|" + mvPerDiv + "|" + (run ? 1 : 0) + "|" + (mirror ? 1 : 0))
                .getBytes(StandardCharsets.UTF_8));
    }

    public void stopLcdScope() {
        if (!lcdScopeOn) return;
        lcdScopeOn = false;
        lcdMirror = false;
        scopeBuild = null;
        if (link == LINK_READY) enqueue("Cx".getBytes(StandardCharsets.UTF_8));
    }

    private void lcdScopeFrame(String f) {
        String[] p = f.split("\\|", -1);
        if (p.length < 8) return;
        try {
            LcdScopeInfo in = new LcdScopeInfo();
            in.divUs = Integer.parseInt(p[0].trim());
            in.mvDiv = Integer.parseInt(p[1].trim());
            in.trigPin = Integer.parseInt(p[2].trim());
            in.triggered = "1".equals(p[3].trim());
            in.chanPin = Integer.parseInt(p[4].trim());
            in.fps10 = Integer.parseInt(p[5].trim());
            in.running = "1".equals(p[6].trim());
            String[] ch = p[7].isEmpty() ? new String[0] : p[7].split(";");
            List<String> ok = new ArrayList<>();
            for (String c : ch) if (c.split(":").length >= 4) ok.add(c);
            int n = ok.size();
            in.pins = new int[n];
            in.analog = new boolean[n];
            in.hz = new double[n];
            in.duty = new double[n];
            in.vppmV = new int[n];
            for (int k = 0; k < n; k++) {
                String[] q = ok.get(k).split(":");
                String pin = q[0].trim();
                in.analog[k] = pin.endsWith("a");
                in.pins[k] = Integer.parseInt(pin.substring(0, pin.length() - 1));
                in.hz[k] = Double.parseDouble(q[1]);
                in.duty[k] = Double.parseDouble(q[2]);
                in.vppmV[k] = Integer.parseInt(q[3].trim());
            }
            for (Listener l : new ArrayList<>(listeners)) l.onLcdScope(in);
        } catch (RuntimeException e) {
            // trama incompleta
        }
    }

    // ------------------------------------------------------------------
    //  Osciloscopio: el ESP32 mide sus pines de salida y manda las muestras
    // ------------------------------------------------------------------
    /** Empieza a pedir capturas (us por division, pin de disparo o -1). */
    public void startScope(int divUs, int trigPin) {
        scopeOn = true;
        scopeDivUs = divUs;
        scopeTrig = trigPin;
        requestScope();
    }

    public void stopScope() {
        scopeOn = false;
        scopeBuild = null;
        main.removeCallbacks(scopeRequestRunnable);
    }

    public boolean isScopeOn() {
        return scopeOn;
    }

    public void setScopeTimebase(int divUs) {
        scopeDivUs = divUs;
        if (scopeOn) requestScope();
    }

    public void setScopeTrigger(int pin) {
        scopeTrig = pin;
        if (scopeOn) requestScope();
    }

    private void requestScope() {
        main.removeCallbacks(scopeRequestRunnable);
        if (!scopeOn) return;
        if (link != LINK_READY || flashing || sending) {
            main.postDelayed(scopeRequestRunnable, 700);
            return;
        }
        enqueue(("O" + scopeDivUs + "|" + SCOPE_POINTS + "|" + scopeTrig).getBytes(StandardCharsets.UTF_8));
        // si no llega la captura entera, se vuelve a pedir
        main.postDelayed(scopeRequestRunnable, scopeDivUs * 10L / 1000L + 3000L);
    }

    private void scopeHeader(String h) {
        if (!scopeOn && !lcdMirror) return;
        String[] p = h.split("\\|", -1);
        if (p.length < 6) return;
        try {
            ScopeFrame f = new ScopeFrame();
            f.seq = Integer.parseInt(p[0].trim()) & 0xFF;
            f.windowUs = Integer.parseInt(p[1].trim());
            f.n = Integer.parseInt(p[2].trim());
            String[] ps = p[3].isEmpty() ? new String[0] : p[3].split(",");
            f.pins = new int[ps.length];
            f.analog = new boolean[ps.length];
            f.data = new byte[ps.length][f.n];
            for (int k = 0; k < ps.length; k++) {
                String q = ps[k].trim();
                f.analog[k] = q.endsWith("a");
                f.pins[k] = Integer.parseInt(q.substring(0, q.length() - 1));
            }
            f.trigPin = Integer.parseInt(p[4].trim());
            f.triggered = "1".equals(p[5].trim());
            scopeBuild = f;
            scopeGot = 0;
            if (ps.length == 0) scopeDeliver();
        } catch (RuntimeException e) {
            scopeBuild = null;
        }
    }

    private void scopeChunk(String b64) {
        ScopeFrame f = scopeBuild;
        if (f == null) return;
        byte[] b;
        try {
            b = java.util.Base64.getDecoder().decode(b64.trim());
        } catch (IllegalArgumentException e) {
            return;
        }
        if (b.length < 5 || (b[0] & 0xFF) != f.seq) return;
        int k = b[1] & 0xFF;
        int off = ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
        int m = b.length - 4;
        if (k >= f.data.length || off + m > f.n) return;
        System.arraycopy(b, 4, f.data[k], off, m);
        scopeGot += m;
        if (scopeGot >= f.n * f.data.length) scopeDeliver();
    }

    private void scopeDeliver() {
        ScopeFrame f = scopeBuild;
        scopeBuild = null;
        if (f != null && !scopeOn && lcdMirror) {      // capturas que manda sola la placa (osciloscopio de su pantalla)
            for (Listener l : new ArrayList<>(listeners)) l.onScopeData(f);
            return;
        }
        if (f == null || !scopeOn) return;
        main.removeCallbacks(scopeRequestRunnable);
        for (Listener l : new ArrayList<>(listeners)) l.onScopeData(f);
        main.postDelayed(scopeRequestRunnable, transport == TRANSPORT_USB ? 40 : 150);
    }

    /** Firmwares incluidos en la app (assets/firmware/*.bin). */
    public List<String> bundledFirmwares() {
        List<String> out = new ArrayList<>();
        try {
            String[] l = ctx.getAssets().list("firmware");
            if (l != null) for (String n : l) if (n.endsWith(".bin")) out.add(n.substring(0, n.length() - 4));
        } catch (IOException e) {
            // ninguno
        }
        return out;
    }

    private byte[] loadFirmware(String asset) throws IOException {
        InputStream in;
        try {
            in = ctx.getAssets().open("firmware/" + asset + ".bin");
        } catch (IOException e) {
            return null;
        }
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 21);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    public void flashFirmware(final UsbDevice d) {
        flashFirmware(d, "");
    }

    /** Instala el firmware; board = "" (segun el chip) o una placa concreta (BOARD_WS147, BOARD_FEATHER_C6). */
    public void flashFirmware(final UsbDevice d, final String board) {
        if (flashing) return;
        stopScan();
        if (transport == TRANSPORT_USB) disconnect();
        flashing = true;
        flashPercent = 0;
        flashStep = "Preparando...";
        appendLine("» Instalando el firmware X-RTbox por USB-C (" + UsbSerial.describe(d) + ")...", KIND_SYS);
        computeBusy();
        notifyLink();
        new Thread(new Runnable() {
            @Override
            public void run() {
                UsbSerial port = new UsbSerial(d);
                boolean ok = false;
                String msg;
                try {
                    port.open(usbManager);
                    port.setBaud(115200);
                    EspFlasher f = new EspFlasher(port, new EspFlasher.Progress() {
                        @Override
                        public void onProgress(final String message, final int percent) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    flashStep = message;
                                    flashPercent = percent;
                                    computeBusy();
                                    notifyLink();
                                }
                            });
                        }
                    });
                    final String special = firmwareForBoard(board);
                    String chip = f.run(new EspFlasher.ImageSource() {
                        @Override
                        public byte[] load(String asset) throws IOException {
                            if (special.isEmpty()) return loadFirmware(asset);
                            String needChip = special.substring(0, special.indexOf('-'));
                            if (!needChip.equals(asset)) {
                                throw new EspFlasher.FlashException("La placa conectada lleva un " + boardName(asset)
                                        + ", no es una " + boardName(board) + ". Vuelve a instalar eligiendo \"Según el chip\".");
                            }
                            return loadFirmware(special);
                        }
                    });
                    ok = true;
                    String who = special.isEmpty() ? chip : boardName(board);
                    msg = "Firmware X-RTbox instalado en tu " + who + ". Ya puedes enlazarlo por Bluetooth o por USB-C.";
                } catch (IOException e) {
                    msg = e.getMessage() != null ? e.getMessage() : "Error al instalar el firmware";
                } finally {
                    port.close();
                }
                final boolean fok = ok;
                final String fmsg = msg;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        flashing = false;
                        flashStep = "";
                        appendLine((fok ? "✔ " : "✖ ") + fmsg, fok ? KIND_OK : KIND_ERR);
                        computeBusy();
                        notifyLink();
                        notifyFlash(fok, fmsg);
                    }
                });
            }
        }, "xrtbox-flash").start();
    }

    public boolean isZipFlash() {
        return flashing && zipFlash;
    }

    /** Graba por USB un programa de un .zip (bootloader, particiones, programa...: cada parte en su direccion). */
    public void flashZip(final UsbDevice d, final ProgramaZip prog) {
        if (flashing) return;
        stopScan();
        if (transport == TRANSPORT_USB) disconnect();
        flashing = true;
        zipFlash = true;
        flashPercent = 0;
        flashStep = "Preparando...";
        final String nombre = prog.nombre.isEmpty() ? "el programa" : "«" + prog.nombre + "»";
        appendLine("» Grabando " + nombre + " por USB-C (" + UsbSerial.describe(d) + ")...", KIND_SYS);
        computeBusy();
        notifyLink();
        new Thread(new Runnable() {
            @Override
            public void run() {
                UsbSerial port = new UsbSerial(d);
                boolean ok = false;
                String msg;
                try {
                    port.open(usbManager);
                    port.setBaud(115200);
                    GrabadorZip g = new GrabadorZip(port, new GrabadorZip.Progress() {
                        @Override
                        public void onProgress(final String message, final int percent) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    flashStep = message;
                                    flashPercent = percent;
                                    computeBusy();
                                    notifyLink();
                                }
                            });
                        }
                    });
                    String chip = g.install(prog.partes, prog.chip);
                    ok = true;
                    msg = nombre.substring(0, 1).toUpperCase(Locale.ROOT) + nombre.substring(1) + " grabado en tu " + chip
                            + " y comprobado. La placa ya lo está arrancando.";
                } catch (IOException e) {
                    msg = e.getMessage() != null ? e.getMessage() : "Error al grabar el programa";
                } finally {
                    port.close();
                }
                final boolean fok = ok;
                final String fmsg = msg;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        flashing = false;
                        zipFlash = false;
                        flashStep = "";
                        appendLine((fok ? "✔ " : "✖ ") + fmsg, fok ? KIND_OK : KIND_ERR);
                        computeBusy();
                        notifyLink();
                        notifyFlash(fok, fmsg);
                    }
                });
            }
        }, "xrtbox-zip").start();
    }

    /** BORRAR FIRMWARE: deja la placa vacia (cualquier chip, por USB). */
    public void eraseFirmware(final UsbDevice d) {
        if (flashing) return;
        stopScan();
        if (transport == TRANSPORT_USB) disconnect();
        flashing = true;
        erasing = true;
        flashPercent = 0;
        flashStep = "Preparando...";
        appendLine("» Borrando el firmware de la placa por USB-C (" + UsbSerial.describe(d) + ")...", KIND_SYS);
        computeBusy();
        notifyLink();
        new Thread(new Runnable() {
            @Override
            public void run() {
                UsbSerial port = new UsbSerial(d);
                boolean ok = false;
                String msg;
                try {
                    port.open(usbManager);
                    port.setBaud(115200);
                    EspFlasher f = new EspFlasher(port, new EspFlasher.Progress() {
                        @Override
                        public void onProgress(final String message, final int percent) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    flashStep = message;
                                    flashPercent = percent;
                                    computeBusy();
                                    notifyLink();
                                }
                            });
                        }
                    });
                    String chip = f.eraseAll();
                    ok = true;
                    msg = "Firmware borrado: tu " + chip + " está vacío (sin firmware, programas ni ajustes). "
                            + "No hará nada hasta que vuelvas a instalar un firmware.";
                } catch (IOException e) {
                    msg = e.getMessage() != null ? e.getMessage() : "Error al borrar el firmware";
                } finally {
                    port.close();
                }
                final boolean fok = ok;
                final String fmsg = msg;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        flashing = false;
                        erasing = false;
                        flashStep = "";
                        appendLine((fok ? "✔ " : "✖ ") + fmsg, fok ? KIND_OK : KIND_ERR);
                        computeBusy();
                        notifyLink();
                        for (Listener l : new ArrayList<>(listeners)) l.onEraseFinished(fok, fmsg);
                    }
                });
            }
        }, "xrtbox-erase").start();
    }

    // ------------------------------------------------------------------
    //  Mensajes del ESP32
    // ------------------------------------------------------------------
    private void handleFrame(byte[] v) {
        if (v.length == 0) return;
        char type = (char) v[0];
        byte[] payload = Arrays.copyOfRange(v, 1, v.length);
        switch (type) {
            case 'L':
                appendConsole(decodeStream(payload).replace("\r", ""), KIND_OUT);
                break;
            case 'K': {
                String msg = new String(payload, StandardCharsets.UTF_8);
                appendLine("✔ " + msg, KIND_OK);
                if (sending && msg.startsWith("Recibido")) gotReceived = true;
                break;
            }
            case '!': {
                String msg = new String(payload, StandardCharsets.UTF_8);
                appendLine("✖ " + msg, KIND_ERR);
                lastError = msg;
                if (sending) finishSending(false, msg);
                else notifyResult(false, remoteProgram, msg);
                break;
            }
            case 'O':
                scopeHeader(new String(payload, StandardCharsets.UTF_8));
                break;
            case 'Y': {   // respuesta al envio de una imagen
                String y = new String(payload, StandardCharsets.UTF_8);
                finishImage(y.startsWith("1"), y.length() > 2 ? y.substring(2) : y);
                break;
            }
            case 'Q':
                scopeChunk(new String(payload, StandardCharsets.UTF_8));
                break;
            case 'Z': {   // respuesta al envio de un video (o error al reproducirlo)
                String z = new String(payload, StandardCharsets.UTF_8);
                boolean ok = z.startsWith("1");
                String m = z.length() > 2 ? z.substring(2) : z;
                if (videoSending) finishVideo(ok, m);
                else if (!ok) {
                    appendLine("✖ " + m, KIND_ERR);
                    notifyMessage(m);
                }
                break;
            }
            case 'F':
                screenStatusFrame(new String(payload, StandardCharsets.UTF_8));
                break;
            case 'q':
                lcdScopeFrame(new String(payload, StandardCharsets.UTF_8));
                break;
            case 'x':   // biblioteca de la SD del maestro
                libraryFrame(new String(payload, StandardCharsets.UTF_8));
                break;
            case 'T': {
                String s = new String(payload, StandardCharsets.UTF_8);
                String[] p = s.split("\\|", -1);
                remoteState = p.length > 0 ? p[0] : "NONE";
                remoteProgram = p.length > 1 ? p[1] : "";
                try {
                    remoteHeap = p.length > 2 ? Integer.parseInt(p[2].trim()) : 0;
                } catch (NumberFormatException e) {
                    remoteHeap = 0;
                }
                remoteFw = p.length > 3 ? p[3].trim() : "";
                remoteBoard = p.length > 4 ? p[4].trim() : "";
                try {
                    remoteUsbRx = p.length > 5 ? Integer.parseInt(p[5].trim()) : 0;
                } catch (NumberFormatException e) {
                    remoteUsbRx = 0;
                }
                remoteRole = p.length > 6 ? p[6].trim() : "";
                remoteBoot = p.length > 7 ? p[7].trim() : "";
                if (!remoteBoard.isEmpty() && transport == TRANSPORT_BLE && device != null
                        && !remoteBoard.equals(prefs.getString("placa:" + device.getAddress(), ""))) {
                    prefs.edit().putString("placa:" + device.getAddress(), remoteBoard).apply();
                }
                if (BOARD_E32.equals(remoteBoard) && transport == TRANSPORT_BLE && device != null && !isKnownE32(device.getAddress())) {
                    java.util.Set<String> e32 = new java.util.HashSet<>(prefs.getStringSet("e32", new java.util.HashSet<String>()));
                    e32.add(device.getAddress());
                    prefs.edit().putStringSet("e32", e32).apply();
                    notifyDevices();
                }
                if (!bootReported && !remoteBoot.isEmpty()) {
                    bootReported = true;
                    reportBoot(remoteBoot);
                }
                if (commandPending) {
                    commandPending = false;
                    main.removeCallbacks(commandTimeout);
                }
                if (transport == TRANSPORT_USB && link == LINK_CONNECTING) onReady();
                if (screenStatus == null && hasScreen()) requestScreenStatus();   // que muestra la pantalla
                if (sending && gotReceived) {
                    if ("RUN".equals(remoteState) || "FIN".equals(remoteState)) {
                        finishSending(true, "Programa cargado");
                    } else if ("ERR".equals(remoteState)) {
                        finishSending(false, lastError != null ? lastError : "Error al cargar el programa");
                    }
                }
                if (!fwWarned && isFirmwareOutdated()) {
                    fwWarned = true;
                    final String rv = remoteFw;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            for (Listener l : new ArrayList<>(listeners)) l.onFirmwareOutdated(rv);
                        }
                    });
                }
                computeBusy();
                notifyLink();
                break;
            }
            default:
                break;
        }
    }

    /** Decodifica UTF-8 por trozos sin romper caracteres partidos entre paquetes. */
    private String decodeStream(byte[] in) {
        byte[] all = new byte[utfPending.length + in.length];
        System.arraycopy(utfPending, 0, all, 0, utfPending.length);
        System.arraycopy(in, 0, all, utfPending.length, in.length);
        int cut = all.length;
        for (int i = Math.max(0, all.length - 3); i < all.length; i++) {
            int b = all[i] & 0xFF;
            if (b < 0xC0) continue;
            int need = b >= 0xF0 ? 4 : (b >= 0xE0 ? 3 : 2);
            if (i + need > all.length) {
                cut = i;
                break;
            }
        }
        utfPending = Arrays.copyOfRange(all, cut, all.length);
        return new String(all, 0, cut, StandardCharsets.UTF_8);
    }

    private static int colorFor(int kind) {
        switch (kind) {
            case KIND_OK:
                return 0xFF4DFF9A;
            case KIND_ERR:
                return 0xFFFF5C7A;
            case KIND_SYS:
                return 0xFFC58BFF;
            case KIND_IN:
                return 0xFF7FD4FF;
            default:
                return 0xFFFFFFFF;
        }
    }

    private void appendConsole(String text, int kind) {
        if (text.isEmpty()) return;
        int start = console.length();
        console.append(text);
        if (kind != KIND_OUT) {
            console.setSpan(new ForegroundColorSpan(colorFor(kind)), start, console.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (console.length() > 24000) {
            int cut = console.length() - 18000;
            int nl = -1;
            for (int i = cut; i < Math.min(console.length(), cut + 200); i++) {
                if (console.charAt(i) == '\n') {
                    nl = i + 1;
                    break;
                }
            }
            console.delete(0, nl > 0 ? nl : cut);
        }
        atLineStart = text.endsWith("\n");
        notifyConsole();
    }

    private void appendLine(String text, int kind) {
        if (!atLineStart) appendConsole("\n", KIND_OUT);
        appendConsole(text + "\n", kind);
    }
}
