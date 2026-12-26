package com.xrtbox.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.ImageView;
import android.view.Gravity;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.widget.HorizontalScrollView;
import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.Matrix;
import android.graphics.Canvas;
import android.graphics.BitmapFactory;
import android.graphics.Bitmap;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements EspLink.Listener {

    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_CREATE = 1;
    private static final int SCREEN_STORE = 2;
    private static final int SCREEN_LINK = 3;
    private static final int SCREEN_SCOPE = 4;
    private static final int SCREEN_SCOPE_LCD = 5;   // osciloscopio dibujado en la pantalla de la placa
    private static final int SCREEN_STORE_PICK = 7;  // almacen: que placa
    private static final int SCREEN_BOARD = 8;       // almacen: menu de la placa con pantalla (ESP32-C6 o ESP32-32E)

    // las placas que se eligen con botones (en ENLAZAR y en ALMACEN)
    private static final int PLACA_WROOM = 0, PLACA_OTRA = 1, PLACA_C6 = 2, PLACA_E32 = 3;
    private static final String[] PLACA_CORTO = {"ESP32 WROOM", "ESP32", "ESP32-C6", "ESP32-32E"};
    private static final String[] PLACA_CARPETA = {"wroom", "esp32", "c6", "e32"};   // almacen de cada placa
    private static final int REQ_ZIP_GENERAL = 16;
    private static final String PREF_COMO = "enlazada_como";
    private static final String PREF_E32_PEND = "e32_pendientes";   // programas .pce aun sin mandar al maestro
    private static final String PREF_PLACA = "placa_elegida";
    private static final int REQ_ZIP = 15;

    // osciloscopio: escalas (1-2-5)
    private static final int[] TIME_DIVS_US = {20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000,
            100000, 200000, 500000, 1000000};
    private static final double[] VOLT_DIVS = {0.1, 0.2, 0.5, 1.0, 2.0, 5.0};

    private static final int REQ_PERMS = 10;
    private static final int REQ_ENABLE_BT = 11;
    private static final int REQ_IMPORT = 12;
    private static final int REQ_IMAGE = 13;
    private static final int REQ_VIDEO = 14;
    // video para la pantalla: 10 s como mucho; fluido = 86x160 a 30 fps ampliado x2, nitido = 172x320 a 15 fps
    private static final long VIDEO_MAX_MS = 10000;
    private static final int VIDEO_MAX_FRAME = 40000;
    private static final String PREF_BOARD = "board_choice";

    private static final String TEMPLATE =
            "// Parpadeo del LED integrado\n" +
            "const int LED = 2;\n" +
            "\n" +
            "void setup() {\n" +
            "  Serial.begin(115200);\n" +
            "  pinMode(LED, OUTPUT);\n" +
            "  Serial.println(\"Hola desde X-RTbox!\");\n" +
            "}\n" +
            "\n" +
            "void loop() {\n" +
            "  digitalWrite(LED, HIGH);\n" +
            "  delay(500);\n" +
            "  digitalWrite(LED, LOW);\n" +
            "  delay(500);\n" +
            "}\n";

    private EspLink ble;
    private ProgramStore store;              // el que se usa ahora (general o el de la placa)
    private ProgramStore general;            // CREAR PROGRAMA y los .cpp de un ZIP: de todas las placas
    private final ProgramStore[] tiendas = new ProgramStore[4];   // el de cada placa (la 32E: lo que va al maestro)
    private int enlazadaComo = -1;           // como que placa se enlazo (la WROOM y la ESP32 son el mismo chip)
    private int screen = -1;

    // cabecera
    private RadiationView logo;
    private View btnScope, btnScopeLcd, scopeButtons;
    // osciloscopio en la pantalla de la placa
    private int lcdTimeIdx = 5;        // 1 ms/div
    private int lcdVoltIdx = 3;        // 1 V/div
    private int lcdChan = -1;          // -1 = todos los pines
    private int lcdTrig = -1;
    private boolean lcdPaused = false;
    private LinearLayout lcdChips;
    private TextView lcdMeasure;
    private int[] lcdPins = new int[0];
    private EspLink.LcdScopeInfo lcdLast;
    private int scopeTimeIdx = 5;      // 1 ms/div
    private int scopeVoltIdx = 3;      // 1 V/div
    private int scopeTrigPin = -1;
    private boolean scopePaused = false;
    private LinearLayout scopeList;
    private TextView scopeStatus, scopeTime, scopeVolt, scopeTrig;
    private Button btnScopeRun;
    private TextView busyLabel;
    private TextView appTitle;
    private TextView statusText;
    private FrameLayout content;

    // crear
    private EditText nameEdit;
    private CodeEditText codeEdit;
    private TextView cursorInfo;
    private String editingName;
    private int cursorLine = 1, cursorCol = 1;

    // almacen
    private ListView programList;
    private TextView emptyView;
    private ProgramAdapter programAdapter;
    private TextView consoleText;
    private ScrollView consoleScroll;
    private EditText consoleInput;
    private final List<ProgramStore.Program> programs = new ArrayList<>();
    // video elegido para la pantalla de la placa
    private Uri videoUri;
    private long videoDurMs, videoStartMs;
    private Bitmap videoPreview;
    private boolean videoFluid = true;
    private int videoRotation = 0;
    private boolean videoFit = false;
    private int videoColors = 0;
    private volatile boolean videoCancel;

    // enlazar
    private TextView linkState;
    private TextView linkDetail;
    private Button btnScan;
    private Button btnUsb;
    private Button btnFlash;
    // imagen elegida para la pantalla de la placa
    private Bitmap imageSource;
    private int imageRotation = 0;      // 0, 90, 180, 270
    private boolean imageFit = false;   // false = recortar para llenar, true = encajar entera
    private int imageColors = 0;        // 0 normal, 1 rojo/azul cambiados, 2 invertidos
    private Button btnDisconnect;
    private Button btnReconnect;
    private TextView deviceEmpty;

    private Runnable afterPermission;
    private boolean triedAutoConnect;

    // placa elegida (ALMACEN) y la que se esta enlazando (ENLAZAR, -1 = eligiendo)
    private int placa = PLACA_WROOM;
    private int linkPlaca = -1;
    private boolean autoPick;            // ENLAZAR: conectar sola con la placa buena en cuanto aparezca
    private boolean scopeMirror;         // osciloscopio en la pantalla de la ESP32-C6 y en el movil a la vez
    private boolean zipEnCurso;          // se esta grabando un programa .zip
    private boolean chiviEnCurso;        // ... y es Chivi
    private int volverA = -1;            // al enlazar desde ALMACEN: pantalla a la que se vuelve sola al quedar enlazada

    // ------------------------------------------------------------------
    //  Ciclo de vida
    // ------------------------------------------------------------------
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        logo = findViewById(R.id.logo);
        busyLabel = findViewById(R.id.busyLabel);
        appTitle = findViewById(R.id.appTitle);
        statusText = findViewById(R.id.statusText);
        content = findViewById(R.id.content);
        btnScope = findViewById(R.id.btnScope);
        btnScopeLcd = findViewById(R.id.btnScopeLcd);
        scopeButtons = findViewById(R.id.scopeButtons);
        btnScope.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ble.isReady() && !linkAllows(USE_SCOPE)) return;
                if (placa == PLACA_C6) {     // con la ESP32-C6: ¿en su pantalla y en el movil, o solo en el movil?
                    askScopeWhere();
                    return;
                }
                scopeMirror = false;
                showScreen(SCREEN_SCOPE);
            }
        });
        btnScopeLcd.setVisibility(View.GONE);
        ble = EspLink.get(this);
        general = new ProgramStore(this);
        for (int k = 0; k < 4; k++) tiendas[k] = new ProgramStore(this, PLACA_CARPETA[k], k != PLACA_E32);
        store = general;
        enlazadaComo = getPreferences(MODE_PRIVATE).getInt(PREF_COMO, -1);
        ble.addListener(this);
        placa = getPreferences(MODE_PRIVATE).getInt(PREF_PLACA, PLACA_WROOM);
        showScreen(SCREEN_HOME);
        onBusyChanged();
        updateHeader();
        if (savedInstanceState == null) {
            if (isUsbAttachIntent(getIntent())) handleUsbIntent(getIntent());
            else if (!prueba(getIntent())) autoReconnect();
        }
    }

    /** Para las capturas de la compilacion: abre una pantalla concreta (extra "prueba"). */
    private boolean prueba(Intent i) {
        String q = i == null ? null : i.getStringExtra("prueba");
        if (q == null) return false;
        i.removeExtra("prueba");
        switch (q) {
            case "almacen": showScreen(SCREEN_STORE_PICK); break;
            case "almacen:wroom": eligePlaca(PLACA_WROOM); break;
            case "almacen:esp32": eligePlaca(PLACA_OTRA); break;
            case "almacen:c6": eligePlaca(PLACA_C6); break;
            case "almacen:32e": eligePlaca(PLACA_E32); break;
            case "chivi": eligePlaca(PLACA_E32); cargaChivi(); break;
            case "terminal:c6":
                placa = PLACA_C6;
                showScreen(SCREEN_STORE);
                break;
            case "osc:c6":
                placa = PLACA_C6;
                showScreen(SCREEN_STORE);
                askScopeWhere();
                break;
            case "enlazar": linkPlaca = -1; showScreen(SCREEN_LINK); break;
            case "zipgeneral":           // el ZIP de prueba que la compilacion deja en los archivos de la app
            case "zipgeneral:guardar": {
                showScreen(SCREEN_STORE_PICK);
                autoGuardar = q.endsWith(":guardar");
                final java.io.File f = new java.io.File(getExternalFilesDir(null), "prueba.zip");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try (InputStream in = new java.io.FileInputStream(f)) {
                            abreZipGeneral(f.getName(), leeTodo(in, ZipGeneral.MAX_ZIP));
                        } catch (final IOException e) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    toast("Sin ZIP de prueba: " + e.getMessage());
                                }
                            });
                        }
                    }
                }).start();
                break;
            }
            case "enlazar:c6":     // la pantalla de la placa, sin buscar (en el emulador no hay Bluetooth)
                placa = PLACA_C6;
                linkPlaca = PLACA_C6;
                showScreen(SCREEN_LINK);
                break;
            default: break;
        }
        return true;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!prueba(intent)) handleUsbIntent(intent);
    }

    private static boolean isUsbAttachIntent(Intent i) {
        return i != null && UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction());
    }

    /** Se ha enchufado un ESP32 por USB y Android ha abierto la app. */
    @SuppressWarnings("deprecation")
    private void handleUsbIntent(Intent i) {
        if (!isUsbAttachIntent(i)) return;
        UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
        if (d == null || !UsbSerial.isSupported(d) || ble.isFlashing()) return;
        if (ble.getLinkState() != EspLink.LINK_IDLE) return;
        linkPlaca = -1;
        showScreen(SCREEN_LINK);
        askUsb(d, new UsbAction() {
            @Override
            public void run(UsbDevice dev) {
                ble.setPurpose(EspLink.PURPOSE_SCREEN);
                ble.connectUsb(dev);
            }
        });
    }

    @Override
    protected void onDestroy() {
        ble.removeListener(this);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (screen == SCREEN_STORE) refreshPrograms();
        if (screen == SCREEN_SCOPE && !scopePaused) startScope();
        if (screen == SCREEN_SCOPE_LCD) sendLcdScope();
    }

    @Override
    protected void onPause() {
        if (screen == SCREEN_SCOPE) ble.stopScope();
        super.onPause();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (screen == SCREEN_SCOPE || screen == SCREEN_SCOPE_LCD) {
            showScreen(SCREEN_STORE);
        } else if (screen == SCREEN_STORE) {
            showScreen(placa == PLACA_C6 ? SCREEN_BOARD : SCREEN_STORE_PICK);
        } else if (screen == SCREEN_BOARD) {
            showScreen(SCREEN_STORE_PICK);
        } else if (screen == SCREEN_LINK && linkPlaca >= 0) {
            ble.stopScan();
            autoPick = false;
            if (volverA >= 0) {        // se vino desde ALMACEN: se vuelve alli
                int v = volverA;
                volverA = -1;
                showScreen(v);
                return;
            }
            linkPlaca = -1;
            showScreen(SCREEN_LINK);
        } else if (screen != SCREEN_HOME) {
            if (screen == SCREEN_LINK) {
                ble.stopScan();
                autoPick = false;
            }
            showScreen(SCREEN_HOME);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------
    //  Pantallas
    // ------------------------------------------------------------------
    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void showScreen(int s) {
        if (screen == SCREEN_SCOPE && s != SCREEN_SCOPE) ble.stopScope();
        if (screen == SCREEN_SCOPE_LCD && s != SCREEN_SCOPE_LCD) ble.stopLcdScope();
        screen = s;
        refreshScopeButtons();
        content.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        boolean home = s == SCREEN_HOME;
        int size = dp(home ? 190 : 86);
        ViewGroup.LayoutParams lp = logo.getLayoutParams();
        lp.width = size;
        lp.height = size;
        logo.setLayoutParams(lp);
        appTitle.setVisibility(home ? View.VISIBLE : View.GONE);
        getWindow().setSoftInputMode(s == SCREEN_CREATE
                ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        switch (s) {
            case SCREEN_CREATE:
                inf.inflate(R.layout.screen_create, content, true);
                setupCreate();
                break;
            case SCREEN_STORE:
                inf.inflate(R.layout.screen_store, content, true);
                setupStore();
                break;
            case SCREEN_LINK:
                inf.inflate(R.layout.screen_link, content, true);
                setupLink();
                break;
            case SCREEN_SCOPE:
                inf.inflate(R.layout.screen_scope, content, true);
                setupScope();
                break;
            case SCREEN_SCOPE_LCD:
                inf.inflate(R.layout.screen_scope_lcd, content, true);
                setupScopeLcd();
                break;
            case SCREEN_STORE_PICK:
                inf.inflate(R.layout.screen_store_pick, content, true);
                setupStorePick();
                break;
            case SCREEN_BOARD:
                inf.inflate(R.layout.screen_board, content, true);
                setupBoard();
                break;
            default:
                inf.inflate(R.layout.screen_home, content, true);
                setupHome();
                break;
        }
        View back = content.findViewById(R.id.btnBack);
        if (back != null) {
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onBackPressed();
                }
            });
        }
        updateHeader();
    }

    private void setupHome() {
        content.findViewById(R.id.btnCreate).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store = general;           // lo nuevo de CREAR PROGRAMA vale para todas las placas
                openEditor(null, null, 0);
            }
        });
        content.findViewById(R.id.btnStore).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showScreen(SCREEN_STORE_PICK);
            }
        });
        content.findViewById(R.id.btnLink).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                linkPlaca = -1;
                showScreen(SCREEN_LINK);
            }
        });
    }

    /** Botones de osciloscopio junto al logo: en ALMACEN; el de la placa, solo si tiene pantalla. */
    private void refreshScopeButtons() {
        scopeButtons.setVisibility(screen == SCREEN_STORE ? View.VISIBLE : View.GONE);
        btnScopeLcd.setVisibility(View.GONE);      // con la ESP32-C6 se pregunta al pulsar el osciloscopio
    }

    // ---------------- crear ----------------
    private void openEditor(String name, String code, int gotoLine) {
        showScreen(SCREEN_CREATE);
        editingName = name;
        if (name != null) nameEdit.setText(name);
        if (code != null) codeEdit.setText(code);
        updateCursorInfo();
        if (gotoLine > 0) codeEdit.goToLine(gotoLine);
    }

    private void setupCreate() {
        nameEdit = content.findViewById(R.id.progName);
        codeEdit = content.findViewById(R.id.codeEdit);
        cursorInfo = content.findViewById(R.id.cursorInfo);
        editingName = null;
        cursorLine = 1;
        cursorCol = 1;
        codeEdit.setCursorListener(new CodeEditText.CursorListener() {
            @Override
            public void onCursorMoved(int line, int column) {
                cursorLine = line;
                cursorCol = column;
                updateCursorInfo();
            }
        });
        codeEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateCursorInfo();
            }
        });
        content.findViewById(R.id.btnPaste).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteCode();
            }
        });
        content.findViewById(R.id.btnTemplate).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showExamples();
            }
        });
        content.findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (codeEdit.length() == 0) return;
                dialog().setTitle("Borrar código")
                        .setMessage("Se borrará todo el código del editor.")
                        .setPositiveButton("BORRAR", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                codeEdit.setText("");
                            }
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show();
            }
        });
        content.findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveFromEditor(false);
            }
        });
        content.findViewById(R.id.btnSaveLoad).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveFromEditor(true);
            }
        });
        updateCursorInfo();
    }

    private void updateCursorInfo() {
        if (cursorInfo == null || codeEdit == null) return;
        int lines = 1;
        CharSequence t = codeEdit.getText();
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) == '\n') lines++;
        int bytes = t.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        cursorInfo.setText(String.format(Locale.getDefault(), "Línea %d, col %d  ·  %d líneas  ·  %s",
                cursorLine, cursorCol, lines, formatSize(bytes)));
    }

    private void pasteCode() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = cm != null ? cm.getPrimaryClip() : null;
        if (clip == null || clip.getItemCount() == 0) {
            toast("El portapapeles está vacío");
            return;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null || text.length() == 0) {
            toast("El portapapeles está vacío");
            return;
        }
        Editable e = codeEdit.getText();
        int a = Math.max(0, codeEdit.getSelectionStart());
        int b = Math.max(0, codeEdit.getSelectionEnd());
        if (e.length() == 0) codeEdit.setText(text);
        else e.replace(Math.min(a, b), Math.max(a, b), text);
        toast("Código pegado");
    }

    private void saveFromEditor(final boolean thenLoad) {
        final String name = ProgramStore.cleanName(nameEdit.getText().toString());
        final String code = codeEdit.getText().toString();
        if (name.isEmpty()) {
            nameEdit.setError("Ponle un nombre al programa");
            nameEdit.requestFocus();
            return;
        }
        if (code.trim().isEmpty()) {
            toast("El código está vacío: pega aquí tu programa");
            return;
        }
        if (store.exists(name) && !name.equals(editingName)) {
            dialog().setTitle("Ya existe")
                    .setMessage("Ya hay un programa llamado \"" + name + "\". ¿Quieres reemplazarlo?")
                    .setPositiveButton("REEMPLAZAR", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            doSave(name, code, thenLoad);
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return;
        }
        doSave(name, code, thenLoad);
    }

    private void doSave(String name, String code, boolean thenLoad) {
        try {
            store.save(name, code);
        } catch (IOException e) {
            toast("No se pudo guardar: " + e.getMessage());
            return;
        }
        editingName = name;
        nameEdit.setText(name);
        toast("Guardado \"" + name + "\" en el almacén");
        if (thenLoad) {
            showScreen(SCREEN_STORE);
            loadProgram(name);
        }
    }

    // ---------------- almacen ----------------
    private void setupStore() {
        store = tiendas[placa == PLACA_E32 ? PLACA_WROOM : placa];
        programList = content.findViewById(R.id.programList);
        emptyView = content.findViewById(R.id.emptyView);
        consoleText = content.findViewById(R.id.consoleText);
        consoleScroll = content.findViewById(R.id.consoleScroll);
        consoleInput = content.findViewById(R.id.consoleInput);
        programAdapter = new ProgramAdapter();
        programList.setAdapter(programAdapter);
        programList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                loadProgram(programs.get(position).name);
            }
        });
        programList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                programOptions(programs.get(position));
                return true;
            }
        });
        content.findViewById(R.id.btnImport).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                importFile();
            }
        });
        content.findViewById(R.id.btnRun).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (requireLink()) ble.sendRun();
            }
        });
        content.findViewById(R.id.btnStop).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (requireLink()) ble.sendStop();
            }
        });
        content.findViewById(R.id.btnClearConsole).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ble.clearConsole();
            }
        });
        content.findViewById(R.id.btnSend).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendConsoleInput();
            }
        });
        consoleInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    sendConsoleInput();
                    return true;
                }
                return false;
            }
        });
        TextView st = content.findViewById(R.id.storeTitle);
        st.setText("ALMACÉN · " + PLACA_CORTO[placa]);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        refreshPrograms();
        renderConsole();
    }

    /** Estado de la pantalla de la placa: en el menu de la ESP32-C6 o de la ESP32-32E. */
    private void refreshScreenRow() {
        refreshBoard();
    }

    /** Que muestra la pantalla de la placa enlazada (o null si no hay placa con pantalla). */
    private String screenText() {
        if (!ble.hasScreen()) return null;
        EspLink.ScreenStatus st = ble.getScreenStatus();
        String t;
        if (ble.isVideoSending()) {
            t = "Enviando el vídeo a la placa: " + ble.getVideoPercent() + "%";
        } else if (st == null) {
            t = ble.isFirmwareOutdated() ? "⚠ Actualiza el firmware de la placa (⚡ en ENLAZAR) para el vídeo y el osciloscopio en su pantalla"
                    : "Pantalla de la placa: consultando...";
        } else {
            switch (st.showing) {
                case "video":
                    t = "En la placa: vídeo " + (st.videoScale == 2 ? "fluido" : "nítido") + " de " + st.videoFrames + " fotogramas a "
                            + st.videoFps + " fps" + (st.realFps10 > 0 ? String.format(Locale.US, " (%.1f reales)", st.realFps10 / 10.0) : "");
                    break;
                case "imagen":
                    t = "En la placa: tu foto" + (st.videoFrames > 0 ? " · hay un vídeo guardado" : "");
                    break;
                case "osciloscopio":
                    t = "En la placa: el osciloscopio";
                    break;
                case "maestro":
                    t = "En la placa: su menú de maestro" + (st.hasImage || st.videoFrames > 0 ? " (la foto y el vídeo se ven desde su MENU)" : "");
                    break;
                case "ocupada":
                    t = "Tu programa está usando el SPI: la pantalla se queda como está hasta que lo pares";
                    break;
                default:
                    t = "En la placa: el logo" + (st.videoFrames > 0 ? " · hay un vídeo guardado" : "");
                    break;
            }
            if (st.sd)
                t += "\nMemoria interna: " + (st.imageAt(0) ? "foto" : "sin foto") + ", " + (st.videoAt(0) ? "vídeo" : "sin vídeo")
                        + " · " + sizeText(st.freeAt(0)) + " libres"
                        + "\nTarjeta SD: " + (st.imageAt(1) ? "foto" : "sin foto") + ", " + (st.videoAt(1) ? "vídeo" : "sin vídeo")
                        + " · " + sizeText(st.freeAt(1)) + " libres";
        }
        return t;
    }

    private void sendConsoleInput() {
        String t = consoleInput.getText().toString();
        if (t.isEmpty() || !requireLink()) return;
        ble.sendInput(t);
        consoleInput.setText("");
    }

    private void refreshPrograms() {
        if (programAdapter == null || screen != SCREEN_STORE) return;
        programs.clear();
        programs.addAll(store.list());
        programAdapter.notifyDataSetChanged();
        emptyView.setVisibility(programs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void renderConsole() {
        if (consoleText == null || screen != SCREEN_STORE) return;
        CharSequence c = ble.getConsole();
        consoleText.setText(c.length() == 0 ? "La salida de Serial.print de tu programa aparecerá aquí." : c);
        consoleText.setAlpha(c.length() == 0 ? 0.5f : 1f);
        consoleScroll.post(new Runnable() {
            @Override
            public void run() {
                consoleScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private boolean requireLink() {
        if (ble.isReady()) return true;
        dialog().setTitle("Sin placa enlazada")
                .setMessage("Primero enlaza tu " + PLACA_CORTO[placa] + " (con el firmware X-RTbox), por Bluetooth o por USB-C.")
                .setPositiveButton("ENLAZAR " + PLACA_CORTO[placa], new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        enlazaYVuelve(placa);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
        return false;
    }

    private static final int USE_PROGRAMS = 0, USE_MEDIA = 1, USE_SCOPE = 2;

    /**
     * ENLAZAR es para usar la placa (con la ESP32-32E, solo su pantalla: fotos y videos);
     * MAESTRO / ESCLAVO es solo para la configuracion. Explica y lleva al sitio bueno.
     */
    private boolean linkAllows(int what) {
        if (ble.isConfigLink()) {
            String que = what == USE_MEDIA ? "mandarle fotos o vídeos" : what == USE_SCOPE ? "el osciloscopio" : "cargarle programas";
            dialog().setTitle("Enlazada solo para configurarla")
                    .setMessage("Esta placa está enlazada solo para su configuración. Para " + que + ", vuelve a enlazarla.")
                    .setPositiveButton("ENLAZAR " + PLACA_CORTO[placa], new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            enlazaYVuelve(placa);
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return false;
        }
        if (ble.isScreenOnlyLink() && what != USE_MEDIA) {
            dialog().setTitle("ESP32-32E: solo pantalla")
                    .setMessage("La ESP32-32E enlazada solo recibe imágenes desde aquí.\n\n"
                            + "Su programa se carga en ALMACÉN → ESP32-32E → CARGAR PROGRAMA (un .zip, por cable USB-C).")
                    .setPositiveButton("IR A LA ESP32-32E", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            eligePlaca(PLACA_E32);
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return false;
        }
        return true;
    }

    /** Nombre en las listas de Bluetooth: las ESP32-32E ya vistas van marcadas. */
    private String deviceLabel(EspLink.Found f, boolean forMs) {
        if (!ble.isKnownE32(f.device.getAddress())) return f.name;
        return "👑 " + f.name + (forMs ? "  ·  ESP32-32E (maestro)" : "  ·  ESP32-32E: solo pantalla");
    }

    private void loadProgram(String name) {
        if (!requireLink()) return;
        if (!linkAllows(USE_PROGRAMS)) return;
        String code;
        try {
            code = store.read(name);
        } catch (IOException e) {
            toast("No se pudo leer el programa: " + e.getMessage());
            return;
        }
        ble.sendProgram(name, code);
    }

    private void programOptions(final ProgramStore.Program p) {
        final String[] opts = {"Cargar en el ESP32", "Editar", "Renombrar", "Compartir", "Eliminar"};
        dialog().setTitle(p.name)
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        switch (which) {
                            case 0:
                                loadProgram(p.name);
                                break;
                            case 1:
                                editProgram(p.name, 0);
                                break;
                            case 2:
                                renameProgram(p);
                                break;
                            case 3:
                                shareProgram(p);
                                break;
                            default:
                                deleteProgram(p);
                                break;
                        }
                    }
                })
                .show();
    }

    private void editProgram(String name, int line) {
        try {
            openEditor(name, store.read(name), line);
        } catch (IOException e) {
            toast("No se pudo abrir: " + e.getMessage());
        }
    }

    private void renameProgram(final ProgramStore.Program p) {
        final EditText input = new EditText(this);
        input.setText(p.name);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input);
        dialog().setTitle("Renombrar")
                .setView(box)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String n = ProgramStore.cleanName(input.getText().toString());
                        if (n.isEmpty() || n.equals(p.name)) return;
                        if (!store.rename(p.name, n)) toast("Ya existe un programa con ese nombre");
                        refreshPrograms();
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void shareProgram(ProgramStore.Program p) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, p.name + ".cpp");
            i.putExtra(Intent.EXTRA_TEXT, store.read(p.name));
            startActivity(Intent.createChooser(i, "Compartir " + p.name));
        } catch (IOException e) {
            toast("No se pudo leer el programa");
        }
    }

    private void deleteProgram(final ProgramStore.Program p) {
        dialog().setTitle("Eliminar")
                .setMessage("¿Eliminar \"" + p.name + "\" del almacén?")
                .setPositiveButton("ELIMINAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        store.delete(p.name);
                        refreshPrograms();
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private void importFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            toast("No hay ninguna app para elegir archivos");
        }
    }

    private void handleImport(Uri uri) {
        String display = "programa";
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String d = c.getString(0);
                if (d != null) display = d;
            }
        } catch (Exception e) {
            // nombre por defecto
        }
        int dot = display.lastIndexOf('.');
        if (dot > 0) display = display.substring(0, dot);
        String code;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("no se pudo abrir");
            code = ProgramStore.readAll(in);
        } catch (IOException e) {
            toast("No se pudo importar: " + e.getMessage());
            return;
        }
        String name = store.uniqueName(ProgramStore.cleanName(display));
        try {
            store.save(name, code);
            toast("Importado \"" + name + "\"");
        } catch (IOException e) {
            toast("No se pudo guardar: " + e.getMessage());
        }
        refreshPrograms();
    }

    // ---------------- enlazar ----------------
    private static final int[] BTN_LINK = {R.id.btnLinkWroom, R.id.btnLinkOtra, R.id.btnLinkC6, R.id.btnLinkE32};
    private static final int[] BTN_STORE = {R.id.btnStoreWroom, R.id.btnStoreOtra, R.id.btnStoreC6, R.id.btnStoreE32};

    /** Que placa de las cuatro es la que dice el firmware (-1 si no se sabe). */
    private static int placaDe(String board) {
        if (board == null || board.isEmpty()) return -1;
        if (EspLink.BOARD_WS147.equals(board)) return PLACA_C6;
        if (EspLink.BOARD_E32.equals(board)) return PLACA_E32;
        if ("esp32".equals(board)) return PLACA_WROOM;
        return PLACA_OTRA;
    }

    /** Firmware X-RTbox para cada placa ("" = segun el chip). */
    private static String firmwareDe(int p) {
        if (p == PLACA_C6) return EspLink.BOARD_WS147;
        if (p == PLACA_E32) return EspLink.BOARD_E32;
        return "";
    }

    /** La WROOM y la ESP32 llevan el mismo chip: el firmware no las distingue. */
    private static boolean compatibles(int a, int b) {
        if (a == b) return true;
        return (a == PLACA_WROOM || a == PLACA_OTRA) && (b == PLACA_WROOM || b == PLACA_OTRA);
    }

    private void ponComo(int p) {
        enlazadaComo = p;
        getPreferences(MODE_PRIVATE).edit().putInt(PREF_COMO, p).apply();
    }

    /** La placa enlazada ahora (-1 si ninguna o no se sabe); la WROOM y la ESP32, como se enlazo. */
    private int placaEnlazada() {
        if (!ble.isReady()) return -1;
        int k = placaDe(ble.getRemoteBoard());
        if (k >= 0 && enlazadaComo >= 0 && compatibles(k, enlazadaComo)) return enlazadaComo;
        return k;
    }

    private void setupLink() {
        linkState = content.findViewById(R.id.linkState);
        linkDetail = content.findViewById(R.id.linkDetail);
        btnFlash = content.findViewById(R.id.btnFlash);
        btnDisconnect = content.findViewById(R.id.btnDisconnect);
        for (int k = 0; k < 4; k++) {
            final int pk = k;
            content.findViewById(BTN_LINK[k]).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    enlaza(pk);
                }
            });
        }
        content.findViewById(R.id.btnLinkAgain).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (linkPlaca >= 0) {
                    if (ble.getLinkState() != EspLink.LINK_IDLE) ble.disconnect();
                    empiezaEnlace(linkPlaca);
                }
            }
        });
        btnDisconnect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoPick = false;
                ble.disconnect();
            }
        });
        btnFlash.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (linkPlaca < 0) return;
                instalaFirmware(linkPlaca);
            }
        });
        content.findViewById(R.id.btnOtherBoard).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ble.stopScan();
                autoPick = false;
                volverA = -1;
                linkPlaca = -1;
                showScreen(SCREEN_LINK);
            }
        });
        refreshLink();
    }

    /** Enlaza la placa y, en cuanto queda enlazada, vuelve a la pantalla de ALMACÉN donde estaba. */
    private void enlazaYVuelve(int p) {
        int from = screen;
        enlaza(p);
        volverA = from == SCREEN_LINK ? -1 : from;
    }

    /** ENLAZAR esa placa: va a su pantalla y empieza a enlazarla sola. */
    private void enlaza(int p) {
        volverA = -1;
        placa = p;
        getPreferences(MODE_PRIVATE).edit().putInt(PREF_PLACA, p).apply();
        linkPlaca = p;
        int k = ble.isReady() ? placaDe(ble.getRemoteBoard()) : -1;
        boolean yaEsta = k >= 0 && compatibles(k, p);
        if (yaEsta || !ble.isFlashing()) ponComo(p);
        showScreen(SCREEN_LINK);
        if (yaEsta || ble.isFlashing()) {     // ya lo esta
            refreshLink();
            return;
        }
        if (ble.getLinkState() != EspLink.LINK_IDLE) ble.disconnect();
        empiezaEnlace(p);
    }

    /** Por cable si hay un ESP32 enchufado; si no, por Bluetooth (y se conecta sola si la encuentra). */
    private void empiezaEnlace(int p) {
        if (!ble.getUsbDevices().isEmpty()) {
            withUsbDevice(new UsbAction() {
                @Override
                public void run(UsbDevice dev) {
                    ble.setPurpose(EspLink.PURPOSE_SCREEN);
                    ble.connectUsb(dev);
                }
            });
            return;
        }
        withBluetooth(new Runnable() {
            @Override
            public void run() {
                autoPick = true;
                if (!ble.startScan()) {
                    autoPick = false;
                    toast("No se pudo empezar la búsqueda");
                    return;
                }
                content.removeCallbacks(eligeSola);
                content.postDelayed(eligeSola, 4500);
                refreshLink();
            }
        });
    }

    /** Placas encontradas que pueden ser la buena: las que ya se enlazaron como esa placa y las nunca enlazadas. */
    private List<EspLink.Found> candidatas() {
        List<EspLink.Found> out = new ArrayList<>();
        for (EspLink.Found f : new ArrayList<>(ble.getFound())) {
            int k = placaDe(ble.knownBoard(f.device.getAddress()));
            if (k < 0 || compatibles(k, linkPlaca)) out.add(f);
        }
        return out;
    }

    private void conecta(final EspLink.Found f) {
        autoPick = false;
        content.removeCallbacks(eligeSola);
        withBluetooth(new Runnable() {
            @Override
            public void run() {
                ble.setPurpose(EspLink.PURPOSE_SCREEN);
                ble.connect(f.device, f.name, false);
            }
        });
    }

    /** Mientras busca: si aparece una que ya se enlazo como esta placa, se conecta enseguida. */
    private void autoPickFound() {
        if (!autoPick || screen != SCREEN_LINK || linkPlaca < 0 || ble.getLinkState() != EspLink.LINK_IDLE) return;
        for (EspLink.Found f : new ArrayList<>(ble.getFound())) {
            int k = placaDe(ble.knownBoard(f.device.getAddress()));
            if (k >= 0 && compatibles(k, linkPlaca)) {
                conecta(f);
                return;
            }
        }
    }

    /** A los pocos segundos de buscar: si solo hay una que puede ser, se conecta con ella. */
    private final Runnable eligeSola = new Runnable() {
        @Override
        public void run() {
            if (!autoPick || screen != SCREEN_LINK || linkPlaca < 0 || ble.getLinkState() != EspLink.LINK_IDLE) return;
            List<EspLink.Found> c = candidatas();
            if (c.size() == 1) conecta(c.get(0));
            else if (c.isEmpty() && ble.isScanning()) content.postDelayed(this, 2000);
            else autoPick = false;        // varias: que elija con los botones
            refreshLink();
        }
    };

    private void refreshLink() {
        if (screen != SCREEN_LINK || linkState == null) return;
        int st = ble.getLinkState();
        boolean usbLink = ble.getTransport() == EspLink.TRANSPORT_USB;
        boolean flashing = ble.isFlashing();
        boolean eligiendo = linkPlaca < 0;
        content.findViewById(R.id.linkChoose).setVisibility(eligiendo ? View.VISIBLE : View.GONE);
        content.findViewById(R.id.linkBoard).setVisibility(eligiendo ? View.GONE : View.VISIBLE);
        ((TextView) content.findViewById(R.id.linkTitle)).setText(eligiendo ? "ENLAZAR" : "ENLAZAR · " + PLACA_CORTO[linkPlaca]);
        int enl = placaEnlazada();
        for (int k = 0; k < 4; k++) {
            Button b = content.findViewById(BTN_LINK[k]);
            b.setText(getString(new int[]{R.string.placa_wroom, R.string.placa_otra, R.string.placa_c6, R.string.placa_e32}[k]) + (enl == k ? "  ●" : ""));
        }
        if (flashing) {
            linkState.setText("⚡ " + (ble.isZipFlash() ? "Grabando el programa... " : "Instalando firmware... ") + ble.getFlashPercent() + "%");
            linkState.setTextColor(0xFFE2B3FF);
            linkDetail.setText(ble.getFlashStep() + "\nNo desconectes el cable USB.");
        } else if (st == EspLink.LINK_READY) {
            linkState.setText(usbLink ? "● Enlazada por USB-C (" + ble.getDeviceName() + ")" : "● Enlazada con " + ble.getDeviceName() + " (Bluetooth)");
            linkState.setTextColor(0xFFE2B3FF);
            String fwLine = "";
            if (!ble.getBundledFirmwareVersion().isEmpty() && ble.getRemoteFirmwareVersion() != null && ble.isFirmwareOutdated())
                fwLine = "\n⚠ Firmware antiguo: pulsa ⚡ INSTALAR FIRMWARE";
            String board = EspLink.boardName(ble.getRemoteBoard());
            String d = (board.isEmpty() ? "" : "Placa: " + board + "\n") + remoteSummary()
                    + (ble.getRemoteHeap() > 0 ? "  ·  " + (ble.getRemoteHeap() / 1024) + " KB libres" : "");
            if (linkPlaca >= 0 && enl >= 0 && !compatibles(enl, linkPlaca))
                d += "\n⚠ Esta placa es una " + PLACA_CORTO[enl] + ", no una " + PLACA_CORTO[linkPlaca] + ".";
            if (ble.isScreenOnlyLink()) d += "\nDesde aquí se le mandan imágenes (ALMACÉN → ESP32-32E).";
            linkDetail.setText(d + fwLine);
        } else if (st == EspLink.LINK_CONNECTING) {
            linkState.setText(usbLink ? "◌ Conectando por USB-C..." : "◌ Conectando con " + ble.getDeviceName() + "...");
            linkState.setTextColor(0xFFFFFFFF);
            linkDetail.setText("Espera un momento");
        } else if (!eligiendo && ble.isScanning()) {
            linkState.setText("◌ Buscando tu " + PLACA_CORTO[linkPlaca] + "...");
            linkState.setTextColor(0xFFFFFFFF);
            linkDetail.setText("Acerca la placa al móvil (con el Bluetooth encendido). Si la tienes por cable, conéctala al USB-C y pulsa BUSCAR OTRA VEZ.");
        } else {
            linkState.setText("○ Sin conexión");
            linkState.setTextColor(0xFFFFFFFF);
            linkDetail.setText(eligiendo ? "Elige tu placa: se enlaza sola por cable USB-C o por Bluetooth."
                    : "No la encuentro. Pulsa BUSCAR OTRA VEZ, o conéctala al USB-C del móvil. Si no tiene el firmware X-RTbox, instálalo con ⚡ (por cable).");
        }
        if (eligiendo) return;
        // placas encontradas: un boton por cada una
        LinearLayout box = content.findViewById(R.id.linkFound);
        box.removeAllViews();
        List<EspLink.Found> found = st == EspLink.LINK_IDLE ? new ArrayList<>(ble.getFound()) : new ArrayList<EspLink.Found>();
        content.findViewById(R.id.linkFoundLabel).setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
        for (final EspLink.Found f : found) {
            int k = placaDe(ble.knownBoard(f.device.getAddress()));
            Button b = new Button(this, null, 0, R.style.SmallButton);
            b.setAllCaps(false);
            boolean buena = k >= 0 && compatibles(k, linkPlaca);
            b.setText(f.name + (k >= 0 ? "  ·  " + (buena ? PLACA_CORTO[linkPlaca] + " ✓" : PLACA_CORTO[k] + " (otra placa)") : "") + "   " + f.rssi + " dBm");
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    conecta(f);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            box.addView(b, lp);
        }
        Button again = content.findViewById(R.id.btnLinkAgain);
        again.setText(ble.isScanning() ? "PARAR LA BÚSQUEDA" : getString(R.string.link_again));
        again.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ble.isScanning()) {
                    autoPick = false;
                    ble.stopScan();
                    return;
                }
                if (ble.getLinkState() != EspLink.LINK_IDLE) ble.disconnect();
                empiezaEnlace(linkPlaca);
            }
        });
        again.setVisibility(st == EspLink.LINK_READY || flashing ? View.GONE : View.VISIBLE);
        btnDisconnect.setVisibility(st == EspLink.LINK_IDLE || flashing ? View.GONE : View.VISIBLE);
        btnFlash.setText(linkPlaca == PLACA_E32 ? "⚡ INSTALAR FIRMWARE X-RTbox (MAESTRO)" : getString(R.string.flash));
        setUsable(btnFlash, !flashing);
        setUsable(again, !flashing);
    }

    /** ⚡ INSTALAR FIRMWARE para la placa elegida (sin preguntar cual: ya se sabe). */
    private void instalaFirmware(final int p) {
        withUsbDevice(new UsbAction() {
            @Override
            public void run(final UsbDevice dev) {
                if (ble.bundledFirmwares().isEmpty()) {
                    dialog().setTitle("Falta el firmware")
                            .setMessage("Esta versión de la app no trae el firmware dentro. Instala el APK que compila GitHub.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                dialog().setTitle("Instalar el firmware X-RTbox")
                        .setMessage("Se grabará en tu " + PLACA_CORTO[p] + " conectada por USB-C (" + UsbSerial.describe(dev) + ") el firmware X-RTbox, "
                                + "para usarla por Bluetooth y por USB-C.\n\nSe borra lo que tenga ahora la placa. Tarda uno o dos minutos: no desconectes el cable. "
                                + "Si no empieza, mantén pulsado BOOT al conectarla.")
                        .setPositiveButton("INSTALAR", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                getPreferences(MODE_PRIVATE).edit().putString(PREF_BOARD, firmwareDe(p)).apply();
                                ble.flashFirmware(dev, firmwareDe(p));
                            }
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show();
            }
        });
    }

    private static void setUsable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.4f);
    }

    // ---------------- Osciloscopio ----------------
    private void setupScope() {
        scopeList = content.findViewById(R.id.scopeList);
        scopeStatus = content.findViewById(R.id.scopeStatus);
        scopeTime = content.findViewById(R.id.scopeTime);
        scopeVolt = content.findViewById(R.id.scopeVolt);
        scopeTrig = content.findViewById(R.id.scopeTrig);
        btnScopeRun = content.findViewById(R.id.btnScopeRun);
        DPadView pad = content.findViewById(R.id.dpad);
        pad.setListener(new DPadView.Listener() {
            @Override
            public void onPad(int dir) {
                switch (dir) {
                    case DPadView.LEFT:
                        if (scopeTimeIdx > 0) scopeTimeIdx--;
                        break;
                    case DPadView.RIGHT:
                        if (scopeTimeIdx < TIME_DIVS_US.length - 1) scopeTimeIdx++;
                        break;
                    case DPadView.UP:
                        if (scopeVoltIdx < VOLT_DIVS.length - 1) scopeVoltIdx++;
                        break;
                    default:
                        if (scopeVoltIdx > 0) scopeVoltIdx--;
                        break;
                }
                if (dir == DPadView.LEFT || dir == DPadView.RIGHT) ble.setScopeTimebase(TIME_DIVS_US[scopeTimeIdx]);
                for (int k = 0; k < scopeList.getChildCount(); k++) {
                    View v = scopeList.getChildAt(k);
                    if (v instanceof ScopeView) ((ScopeView) v).setVoltsPerDiv(VOLT_DIVS[scopeVoltIdx]);
                }
                updateScopeLabels();
            }
        });
        btnScopeRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scopePaused = !scopePaused;
                if (scopePaused) ble.stopScope();
                else startScope();
                updateScopeLabels();
            }
        });
        updateScopeLabels();
        updateScopeStatus(null);
        if (!scopePaused) startScope();
    }

    private void startScope() {
        ble.startScope(TIME_DIVS_US[scopeTimeIdx], scopeTrigPin);
    }

    private static String timeDivText(int us) {
        if (us >= 1000000) return (us / 1000000) + " s/div";
        if (us >= 1000) return (us / 1000) + " ms/div";
        return us + " µs/div";
    }

    private void updateScopeLabels() {
        if (screen != SCREEN_SCOPE || scopeTime == null) return;
        scopeTime.setText("⏱ " + timeDivText(TIME_DIVS_US[scopeTimeIdx]));
        double v = VOLT_DIVS[scopeVoltIdx];
        scopeVolt.setText("⚡ " + (v < 1 ? String.format(Locale.US, "%d mV/div", Math.round(v * 1000)) : String.format(Locale.US, "%.0f V/div", v)));
        scopeTrig.setText("Disparo: " + (scopeTrigPin >= 0 ? "GPIO " + scopeTrigPin : "primer pin") + " ↑");
        btnScopeRun.setText(scopePaused ? R.string.scope_resume : R.string.scope_pause);
    }

    private void updateScopeStatus(EspLink.ScopeFrame f) {
        if (screen != SCREEN_SCOPE || scopeStatus == null) return;
        if (ble.getLinkState() != EspLink.LINK_READY) {
            scopeStatus.setText("Enlaza el ESP32 (ENLAZAR ESP32) para ver las señales de sus pines.");
        } else if (scopePaused) {
            scopeStatus.setText("En pausa: pulsa SEGUIR para volver a medir.");
        } else if (f == null) {
            scopeStatus.setText("Midiendo los pines de salida del ESP32...");
        } else if (f.pins.length == 0) {
            scopeStatus.setText("El ESP32 no tiene ningún pin de salida activo: carga un programa que use pines como salida.");
        } else {
            StringBuilder b = new StringBuilder("Pines activos: ");
            for (int k = 0; k < f.pins.length; k++) b.append(k > 0 ? ", " : "").append(f.pins[k]);
            b.append(f.triggered ? "  ·  disparado" : "  ·  sin disparo (libre)");
            if (ble.getRemoteFirmwareVersion() != null && ble.isFirmwareOutdated()) b.append("\n⚠ Actualiza el firmware del ESP32");
            scopeStatus.setText(b);
        }
    }

    @Override
    public void onScopeData(EspLink.ScopeFrame f) {
        final boolean enPlaca = screen == SCREEN_SCOPE_LCD && scopeMirror;   // las mismas capturas que dibuja la placa
        if ((screen != SCREEN_SCOPE && !enPlaca) || scopeList == null) return;
        // una pantalla por pin activo (se rehace si cambian los pines)
        boolean same = scopeList.getChildCount() == f.pins.length;
        for (int k = 0; same && k < f.pins.length; k++) same = ((ScopeView) scopeList.getChildAt(k)).getPin() == f.pins[k];
        if (!same) {
            scopeList.removeAllViews();
            for (int k = 0; k < f.pins.length; k++) {
                final ScopeView sv = new ScopeView(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (k > 0) lp.topMargin = dp(10);
                sv.setLayoutParams(lp);
                sv.setVoltsPerDiv(VOLT_DIVS[enPlaca ? lcdVoltIdx : scopeVoltIdx]);
                sv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (screen == SCREEN_SCOPE_LCD) {
                            lcdTrig = sv.getPin();
                            sendLcdScope();
                            updateLcdLabels();
                        } else {
                            scopeTrigPin = sv.getPin();
                            ble.setScopeTrigger(scopeTrigPin);
                            updateScopeLabels();
                        }
                        toast("Disparo con el GPIO " + sv.getPin());
                    }
                });
                scopeList.addView(sv);
            }
        }
        for (int k = 0; k < f.pins.length; k++) {
            ((ScopeView) scopeList.getChildAt(k)).setTrace(f.pins[k], f.data[k], f.n, f.analog[k], f.windowUs,
                    f.pins[k] == f.trigPin, f.triggered);
        }
        if (!enPlaca) updateScopeStatus(f);
    }

    // ---------------- Osciloscopio en la pantalla de la placa ----------------
    private void setupScopeLcd() {
        scopeStatus = content.findViewById(R.id.scopeStatus);
        scopeTime = content.findViewById(R.id.scopeTime);
        scopeVolt = content.findViewById(R.id.scopeVolt);
        scopeTrig = content.findViewById(R.id.scopeTrig);
        btnScopeRun = content.findViewById(R.id.btnScopeRun);
        lcdChips = content.findViewById(R.id.lcdChips);
        lcdMeasure = content.findViewById(R.id.lcdMeasure);
        lcdPins = new int[0];
        lcdLast = null;
        scopeList = content.findViewById(R.id.scopeList);
        scopeList.removeAllViews();
        scopeList.setVisibility(scopeMirror ? View.VISIBLE : View.GONE);
        ((TextView) content.findViewById(R.id.scopeLcdTitle)).setText(scopeMirror ? "OSC. PLACA + MÓVIL" : getString(R.string.title_scope_lcd));
        DPadView pad = content.findViewById(R.id.dpad);
        pad.setListener(new DPadView.Listener() {
            @Override
            public void onPad(int dir) {
                switch (dir) {
                    case DPadView.LEFT:
                        if (lcdTimeIdx > 0) lcdTimeIdx--;
                        break;
                    case DPadView.RIGHT:
                        if (lcdTimeIdx < TIME_DIVS_US.length - 1) lcdTimeIdx++;
                        break;
                    case DPadView.UP:
                        if (lcdVoltIdx < VOLT_DIVS.length - 1) lcdVoltIdx++;
                        break;
                    default:
                        if (lcdVoltIdx > 0) lcdVoltIdx--;
                        break;
                }
                for (int k = 0; scopeList != null && k < scopeList.getChildCount(); k++) {
                    View sv = scopeList.getChildAt(k);
                    if (sv instanceof ScopeView) ((ScopeView) sv).setVoltsPerDiv(VOLT_DIVS[lcdVoltIdx]);
                }
                sendLcdScope();
                updateLcdLabels();
            }
        });
        btnScopeRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lcdPaused = !lcdPaused;
                sendLcdScope();
                updateLcdLabels();
            }
        });
        rebuildLcdChips(new int[0]);
        updateLcdLabels();
        updateLcdStatus();
        sendLcdScope();
    }

    private void sendLcdScope() {
        if (screen != SCREEN_SCOPE_LCD || !ble.hasScreen()) return;
        ble.setLcdScope(TIME_DIVS_US[lcdTimeIdx], lcdTrig, lcdChan, (int) Math.round(VOLT_DIVS[lcdVoltIdx] * 1000), !lcdPaused, scopeMirror);
    }

    private void updateLcdLabels() {
        if (screen != SCREEN_SCOPE_LCD || scopeTime == null) return;
        scopeTime.setText("⏱ " + timeDivText(TIME_DIVS_US[lcdTimeIdx]));
        double v = VOLT_DIVS[lcdVoltIdx];
        scopeVolt.setText("⚡ " + (v < 1 ? String.format(Locale.US, "%d mV/div", Math.round(v * 1000)) : String.format(Locale.US, "%.0f V/div", v)));
        scopeTrig.setText((lcdChan >= 0 ? "En la placa: GPIO " + lcdChan : "En la placa: todos los pines")
                + "\nDisparo: " + (lcdTrig >= 0 ? "GPIO " + lcdTrig : "primer pin") + " ↑");
        btnScopeRun.setText(lcdPaused ? R.string.scope_resume : R.string.scope_pause);
    }

    private void updateLcdStatus() {
        if (screen != SCREEN_SCOPE_LCD || scopeStatus == null) return;
        EspLink.ScreenStatus st = ble.getScreenStatus();
        if (!ble.hasScreen()) {
            scopeStatus.setText("Enlaza la Waveshare ESP32-C6-LCD-1.47 (ENLAZAR ESP32) para dibujar el osciloscopio en su pantalla.");
        } else if (st != null && "ocupada".equals(st.showing)) {
            scopeStatus.setText("Tu programa está usando el SPI (lo comparte con la pantalla): para verlo en la placa, usa un programa sin SPI.");
        } else if (lcdPaused) {
            scopeStatus.setText("En pausa: la placa mantiene la última captura. Pulsa SEGUIR para volver a medir.");
        } else if (lcdLast == null) {
            scopeStatus.setText(st == null && ble.isFirmwareOutdated() ? "⚠ Actualiza el firmware de la placa (⚡ en ENLAZAR) para usar el osciloscopio en su pantalla."
                    : "Arrancando el osciloscopio en la pantalla de la placa...");
        } else if (lcdLast.pins.length == 0) {
            scopeStatus.setText("La placa no tiene ningún pin de salida activo: carga un programa que use pines como salida.");
        } else {
            scopeStatus.setText(String.format(Locale.US, "La placa dibuja %d %s a %.1f capturas/s%s%s", lcdLast.pins.length,
                    lcdLast.pins.length == 1 ? "señal" : "señales", lcdLast.fps10 / 10.0,
                    lcdLast.trigPin >= 0 ? (lcdLast.triggered ? " · disparado" : " · sin disparo (libre)") : "",
                    scopeMirror ? (scopeList != null && scopeList.getChildCount() > 0 ? " · también aquí"
                            : " · aquí se verán en cuanto lleguen (si no llegan, actualiza el firmware de la placa)") : ""));
        }
    }

    private void rebuildLcdChips(int[] pins) {
        if (lcdChips == null) return;
        lcdPins = pins;
        lcdChips.removeAllViews();
        int n = pins.length + 1;
        for (int k = 0; k < n; k++) {
            final int pin = k == 0 ? -1 : pins[k - 1];
            Button b = new Button(this, null, 0, R.style.SmallButton);
            boolean sel = pin == lcdChan || (k == 0 && lcdChan < 0);
            b.setText((sel ? "● " : "") + (pin < 0 ? "TODOS" : "GPIO " + pin));
            b.setTextSize(12);
            b.setAlpha(sel ? 1f : 0.65f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (k > 0) lp.leftMargin = dp(6);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    lcdChan = pin;
                    if (pin >= 0) lcdTrig = pin;   // al ver un solo pin se dispara con el
                    sendLcdScope();
                    rebuildLcdChips(lcdPins);
                    updateLcdLabels();
                }
            });
            lcdChips.addView(b, lp);
        }
    }

    private static String hzText(double hz) {
        if (hz <= 0) return "   ---   ";
        if (hz >= 1e6) return String.format(Locale.US, "%.2f MHz", hz / 1e6);
        if (hz >= 1e3) return String.format(Locale.US, "%.2f kHz", hz / 1e3);
        return String.format(Locale.US, "%.1f Hz", hz);
    }

    @Override
    public void onLcdScope(EspLink.LcdScopeInfo info) {
        if (screen != SCREEN_SCOPE_LCD || lcdMeasure == null) return;
        lcdLast = info;
        if (!java.util.Arrays.equals(info.pins, lcdPins)) rebuildLcdChips(info.pins);
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < info.pins.length; k++) {
            if (b.length() > 0) b.append('\n');
            b.append(String.format(Locale.US, "GPIO %-3d %s  %5.1f %%  %.2f Vpp%s", info.pins[k], hzText(info.hz[k]), info.duty[k],
                    info.vppmV[k] / 1000.0, info.analog[k] ? "  ∿" : ""));
        }
        lcdMeasure.setText(b.length() == 0 ? "Sin pines activos." : b);
        updateLcdStatus();
    }

    @Override
    public void onScreenStatus() {
        refreshScreenRow();
        updateLcdStatus();
        // en el mando del osciloscopio, si la placa no lo esta dibujando (p. ej. se reinicio), se vuelve a pedir
        EspLink.ScreenStatus st = ble.getScreenStatus();
        if (screen == SCREEN_SCOPE_LCD && st != null && !"osciloscopio".equals(st.showing) && !"ocupada".equals(st.showing)) sendLcdScope();
    }

    // ---------------- USB ----------------
    private interface UsbAction {
        void run(UsbDevice d);
    }

    /** Busca el ESP32 conectado por USB, pide permiso y ejecuta la accion. */
    private void withUsbDevice(final UsbAction action) {
        final List<UsbDevice> list = ble.getUsbDevices();
        if (list.isEmpty()) {
            dialog().setTitle("No hay ningún ESP32 por USB")
                    .setMessage("Conecta el ESP32 al USB-C del móvil con un cable (USB-C a USB-C, o un adaptador OTG si tu placa es micro-USB) y vuelve a pulsar.\n\n"
                            + "Si no aparece, prueba otro cable: algunos solo cargan y no transmiten datos.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        if (list.size() == 1) {
            askUsb(list.get(0), action);
            return;
        }
        String[] names = new String[list.size()];
        for (int k = 0; k < names.length; k++) names[k] = UsbSerial.describe(list.get(k)) + "  (" + list.get(k).getDeviceName() + ")";
        dialog().setTitle("Elige el dispositivo USB")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        askUsb(list.get(which), action);
                    }
                })
                .show();
    }

    private void askUsb(final UsbDevice d, final UsbAction action) {
        ble.requestUsbPermission(d, new EspLink.UsbPermissionCallback() {
            @Override
            public void onResult(boolean granted) {
                if (granted) action.run(d);
                else toast("Sin permiso no se puede usar el USB");
            }
        });
    }

    private static String chipLabel(String asset) {
        switch (asset) {
            case "esp32":
                return "ESP32";
            case "esp32s3":
                return "ESP32-S3";
            case "esp32c3":
                return "ESP32-C3";
            case "esp32c6":
                return "ESP32-C6";
            default:
                return asset;
        }
    }

    private void confirmFlash(final UsbDevice d) {
        List<String> fw = ble.bundledFirmwares();
        if (fw.isEmpty()) {
            dialog().setTitle("Falta el firmware")
                    .setMessage("Esta versión de la app no trae el firmware dentro. Instala el APK que compila GitHub (incluye el firmware para ESP32, S3, C3 y C6).")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        StringBuilder chips = new StringBuilder();
        for (String a : fw) {
            if (a.contains("-")) continue;   // firmwares de placas concretas: se eligen abajo
            if (chips.length() > 0) chips.append(", ");
            chips.append(chipLabel(a));
        }
        // placas con firmware propio (se eligen aqui; despues la app las reconoce sola)
        final List<String> boards = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        boards.add("");
        labels.add("Según el chip (ESP32, S3, C3 o C6)");
        if (fw.contains("esp32c6-ws147")) {
            boards.add(EspLink.BOARD_WS147);
            labels.add("Waveshare ESP32-C6-LCD-1.47 (con pantalla)");
        }
        if (fw.contains("esp32c6-feather")) {
            boards.add(EspLink.BOARD_FEATHER_C6);
            labels.add("Adafruit Feather ESP32-C6");
        }
        if (fw.contains("esp32-32e")) {
            boards.add(EspLink.BOARD_E32);
            labels.add("ESP32-32E 2,8\" con pantalla y SD (maestro)");
        }
        String current = ble.getRemoteBoard();
        String saved = getPreferences(MODE_PRIVATE).getString(PREF_BOARD, "");
        int sel = boards.indexOf(boards.contains(current) ? current : saved);
        if (sel < 0) sel = 0;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), 0);
        TextView msg = new TextView(this);
        msg.setText("Se grabará en el ESP32 conectado por USB (" + UsbSerial.describe(d) + ") el firmware X-RTbox, que permite usarlo por Bluetooth y por USB-C.\n\n"
                + "Se borrará el programa que tenga ahora el ESP32. Tarda entre medio minuto y dos minutos: no desconectes el cable.\n\n"
                + "Chips compatibles: " + chips + ".\n\nPlaca:");
        msg.setTextColor(0xFFFFFFFF);
        msg.setTextSize(14);
        box.addView(msg);
        final RadioGroup group = new RadioGroup(this);
        for (int k = 0; k < labels.size(); k++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(1000 + k);
            rb.setText(labels.get(k));
            rb.setTextColor(0xFFFFFFFF);
            rb.setTextSize(14);
            group.addView(rb);
        }
        group.check(1000 + sel);
        box.addView(group);
        dialog().setTitle("Instalar firmware X-RTbox")
                .setView(box)
                .setPositiveButton("INSTALAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dlg, int w) {
                        int k = group.getCheckedRadioButtonId() - 1000;
                        String board = k >= 0 && k < boards.size() ? boards.get(k) : "";
                        getPreferences(MODE_PRIVATE).edit().putString(PREF_BOARD, board).apply();
                        ble.flashFirmware(d, board);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    // ------------------------------------------------------------------
    //  Cabecera
    // ------------------------------------------------------------------
    private String remoteSummary() {
        String p = ble.getRemoteProgram();
        String q = p.isEmpty() ? "" : " \"" + p + "\"";
        switch (ble.getRemoteState()) {
            case "RUN":
                return "Ejecutando" + q;
            case "STOP":
                return "Detenido" + q;
            case "ERR":
                return "Error en" + q;
            case "FIN":
                return "Terminado" + q;
            default:
                return "Sin programa";
        }
    }

    private void updateHeader() {
        int st = ble.getLinkState();
        boolean usbLink = ble.getTransport() == EspLink.TRANSPORT_USB;
        if (ble.isFlashing()) {
            statusText.setText(ble.isZipFlash() ? "⚡ Grabando el programa por USB-C" : "⚡ Instalando firmware por USB-C");
            statusText.setTextColor(0xFFE2B3FF);
        } else if (st == EspLink.LINK_READY) {
            statusText.setText("● " + (usbLink ? "USB-C" : ble.getDeviceName()) + "  ·  " + remoteSummary());
            statusText.setTextColor(0xFFE2B3FF);
        } else if (st == EspLink.LINK_CONNECTING) {
            statusText.setText(usbLink ? "◌ Conectando por USB-C" : "◌ Conectando con " + ble.getDeviceName());
            statusText.setTextColor(0xFFFFFFFF);
        } else {
            statusText.setText("○ Sin conexión");
            statusText.setTextColor(0xFF9C93AD);
        }
    }

    // ------------------------------------------------------------------
    //  EspLink.Listener
    // ------------------------------------------------------------------
    @Override
    public void onLinkChanged() {
        updateHeader();
        refreshLink();
        refreshScopeButtons();
        applyPendingSlave();
        refreshBoard();
        refreshStorePick();
        mandaPendientesMaestro();
        if (screen == SCREEN_LINK && volverA >= 0 && ble.isReady() && ble.knowsRemote()) {
            int k = placaEnlazada();
            if (k < 0 || compatibles(k, linkPlaca)) {
                final int v = volverA;
                volverA = -1;
                content.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (screen == SCREEN_LINK && ble.isReady()) {
                            toast("Enlazada: " + ble.getDeviceName());
                            showScreen(v);
                        }
                    }
                }, 900);
            }
        }
        if (screen == SCREEN_LINK && autoPick && !ble.isScanning() && ble.getLinkState() == EspLink.LINK_IDLE) {   // termino la busqueda
            content.removeCallbacks(eligeSola);
            content.post(eligeSola);
        }
        if (screen == SCREEN_SCOPE && ble.getLinkState() != EspLink.LINK_READY) updateScopeStatus(null);
        if (screen == SCREEN_SCOPE_LCD) updateLcdStatus();
        if (screen == SCREEN_STORE && programAdapter != null) programAdapter.notifyDataSetChanged();
    }

    @Override
    public void onBusyChanged() {
        mandaPendientesMaestro();
        String b = ble.getBusyText();
        logo.setBusy(b != null);
        busyLabel.setText(b == null ? "" : b + "...");
        busyLabel.setVisibility(b == null ? View.INVISIBLE : View.VISIBLE);
        if (ble.isFlashing()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateHeader();
        refreshLink();
        refreshBoard();
    }

    @Override
    public void onConsoleChanged() {
        renderConsole();
    }

    @Override
    public void onDevicesChanged() {
        autoPickFound();
        refreshLink();
    }

    @Override
    public void onProgramResult(boolean ok, final String programName, String message) {
        if (isFinishing() || isDestroyed()) return;
        if (ok) {
            toast("\"" + programName + "\" cargado en el ESP32");
            if (programAdapter != null) programAdapter.notifyDataSetChanged();
            return;
        }
        final int line = errorLine(message);
        final boolean oldFw = ble.isFirmwareOutdated();
        if (oldFw) message += "\n\n⚠ El ESP32 tiene un firmware X-RTbox antiguo: muchos errores como este desaparecen al actualizarlo.";
        AlertDialog.Builder b = dialog()
                .setTitle(programName == null || programName.isEmpty() ? "Error" : "Error en \"" + programName + "\"")
                .setMessage(message)
                .setPositiveButton("OK", null);
        if (oldFw) {
            b.setNegativeButton("ACTUALIZAR FIRMWARE", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    offerFirmwareUpdate(ble.getRemoteFirmwareVersion());
                }
            });
        }
        if (line > 0 && programName != null && store.exists(programName)) {
            b.setNeutralButton("IR A LA LÍNEA " + line, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    editProgram(programName, line);
                }
            });
        }
        b.show();
    }

    @Override
    public void onFirmwareOutdated(String remoteVersion) {
        if (isFinishing() || isDestroyed() || ble.isFlashing()) return;
        offerFirmwareUpdate(remoteVersion);
    }

    private void offerFirmwareUpdate(String remote) {
        String bundled = ble.getBundledFirmwareVersion();
        String what;
        if (remote == null || remote.isEmpty()) what = "un firmware X-RTbox antiguo";
        else if ("dev".equals(remote)) what = "un firmware X-RTbox compilado a mano";
        else what = "otra versión del firmware X-RTbox (" + remote + ")";
        String msg = "El ESP32 tiene " + what + " y esta app trae la versión " + bundled + ".\n\n"
                + "Con un firmware antiguo, los programas que usan funciones nuevas (ledc_..., struct, signalSquare, Servo, Wire...) "
                + "dan error de compilación aunque estén bien escritos.";
        final UsbDevice dev = ble.getConnectedUsbDevice();
        AlertDialog.Builder b = dialog().setTitle("⚠ Actualiza el firmware del ESP32");
        if (dev != null) {
            b.setMessage(msg + "\n\nPulsa INSTALAR AHORA: tarda menos de dos minutos y no hay que desconectar nada. "
                    + "Se borra el programa que tenga cargado el ESP32; los de tu almacén no se tocan.")
                    .setPositiveButton("INSTALAR AHORA", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            ble.flashFirmware(dev, EspLink.firmwareForBoard(ble.getRemoteBoard()).isEmpty() ? "" : ble.getRemoteBoard());
                        }
                    })
                    .setNegativeButton("MÁS TARDE", null);
        } else {
            b.setMessage(msg + "\n\nConecta la placa al móvil con un cable USB-C y pulsa ENLAZAR → tu placa → ⚡ INSTALAR FIRMWARE.")
                    .setPositiveButton("OK", null);
        }
        b.show();
    }

    @Override
    public void onLinkMessage(String message) {
        if (!isFinishing()) toast(message);
    }

    /** BORRAR FIRMWARE: elige la placa del USB y pide confirmacion. */
    private void eraseWithUsb() {
        withUsbDevice(new UsbAction() {
            @Override
            public void run(final UsbDevice dev) {
                dialog().setTitle("¿Borrar el firmware?")
                        .setMessage("Se borra todo lo que tiene la placa conectada al USB-C (" + UsbSerial.describe(dev) + "): "
                                + "el firmware, el programa guardado y los ajustes (calibración, pines del cable...). "
                                + "Los programas de tu almacén y de la tarjeta SD no se tocan.\n\n"
                                + "La placa se queda vacía hasta que vuelvas a instalar un firmware. "
                                + "Sirve para recuperar una placa que no arranca o no se deja enlazar.\n\n"
                                + "Si no entra en modo programación: mantén pulsado BOOT, pulsa y suelta RST (o EN) y suelta BOOT.")
                        .setPositiveButton("BORRAR", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                pendingSlave = null;
                                pendingMasterLink = false;
                                ble.eraseFirmware(dev);
                            }
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show();
            }
        });
    }

    private void installWithUsb() {
        withUsbDevice(new UsbAction() {
            @Override
            public void run(UsbDevice dev) {
                confirmFlash(dev);
            }
        });
    }

    @Override
    public void onEraseFinished(boolean ok, String message) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder b = dialog().setTitle(ok ? "Placa vacía" : "No se pudo borrar");
        if (ok) {
            b.setMessage(message + "\n\n¿Instalar ahora el firmware X-RTbox?")
                    .setPositiveButton("INSTALAR", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            installWithUsb();
                        }
                    })
                    .setNegativeButton("AHORA NO", null);
        } else {
            b.setMessage(message).setPositiveButton("OK", null);
        }
        b.show();
    }

    @Override
    public void onUsbNoAnswer(String diagnosis, final String log) {
        if (isFinishing() || isDestroyed()) return;
        String msg = diagnosis + (log.isEmpty() ? "\n\n(La placa no ha dicho nada por el USB.)" : "\n\nLo último que ha dicho la placa:\n\n" + log);
        final boolean eraseFirst = diagnosis.contains("Pulsa BORRAR");
        AlertDialog.Builder b = dialog().setTitle("La placa no contesta")
                .setMessage(msg)
                .setPositiveButton(eraseFirst ? "BORRAR FIRMWARE" : "INSTALAR FIRMWARE", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        if (eraseFirst) eraseWithUsb();
                        else installWithUsb();
                    }
                })
                .setNegativeButton("CERRAR", null);
        if (!log.isEmpty()) {
            b.setNeutralButton("COPIAR TEXTO", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("X-RTbox", log));
                        toast("Copiado: pégalo en el chat para ver qué le pasa");
                    }
                }
            });
        }
        b.show();
    }

    @Override
    public void onBoardSafeMode(String text) {
        if (isFinishing() || isDestroyed()) return;
        dialog().setTitle("⚠ La placa está en MODO SEGURO")
                .setMessage(text)
                .setPositiveButton("REINICIAR NORMAL", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        ble.restartBoard();
                    }
                })
                .setNeutralButton("BORRAR FIRMWARE", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        eraseWithUsb();
                    }
                })
                .setNegativeButton("CERRAR", null)
                .show();
    }

    @Override
    public void onFlashFinished(boolean ok, String message) {
        if (isFinishing() || isDestroyed()) return;
        refreshBoard();
        if (zipEnCurso) {      // CARGAR PROGRAMA (.zip) o CARGAR CHIVI de la ESP32-32E
            boolean chivi = chiviEnCurso;
            zipEnCurso = false;
            chiviEnCurso = false;
            dialog().setTitle(ok ? (chivi ? "🐱 Chivi está en la placa" : "Programa grabado") : "No se pudo grabar")
                    .setMessage(message + (ok ? (chivi ? "\n\nEn la pantalla de la placa: pon la hora y toca ¡EMPEZAR!. "
                            + "En unos minutos nace Chivi del huevo." : "")
                            : "\n\nSi no empieza: mantén pulsado BOOT, pulsa y suelta RST (o EN), suelta BOOT y vuelve a probar."))
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (pendingMasterLink) {   // CARGAR CONFIGURACIÓN MAESTRO
            pendingMasterLink = false;
            dialog().setTitle(ok ? "Maestro instalado" : "No se pudo instalar")
                    .setMessage(ok ? "La ESP32-32E ya es el MAESTRO. La primera vez te pedirá tocar tres cruces para calibrar la pantalla táctil.\n\n"
                            + "Sus programas los guarda en la tarjeta microSD (carpeta /xrtbox/programas) o en su memoria interna." : message)
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (pendingSlave != null) {   // CARGAR CONFIGURACIÓN ESCLAVO: se enlaza por cable y se le activa el cable al maestro
            if (!ok) {
                pendingSlave = null;
                dialog().setTitle("No se pudo instalar").setMessage(message).setPositiveButton("OK", null).show();
                return;
            }
            toast("Firmware instalado: enlazando para configurar el esclavo...");
            content.postDelayed(new Runnable() {
                @Override
                public void run() {
                    List<UsbDevice> l = ble.getUsbDevices();
                    if (l.size() == 1) askUsb(l.get(0), new UsbAction() {
                        @Override
                        public void run(UsbDevice dev) {
                            ble.setPurpose(EspLink.PURPOSE_SCREEN);
                            ble.connectUsb(dev);
                        }
                    });
                }
            }, 2500);
            return;
        }
        AlertDialog.Builder b = dialog()
                .setTitle(ok ? "Firmware instalado" : "No se pudo instalar")
                .setMessage(message);
        if (ok) {
            b.setPositiveButton("ENLAZAR POR USB-C", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    withUsbDevice(new UsbAction() {
                        @Override
                        public void run(UsbDevice dev) {
                            ble.setPurpose(EspLink.PURPOSE_SCREEN);
                            ble.connectUsb(dev);
                        }
                    });
                }
            });
            b.setNegativeButton("CERRAR", null);
        } else {
            b.setPositiveButton("OK", null);
        }
        b.show();
    }

    private static int errorLine(String msg) {
        if (msg == null) return 0;
        Matcher m = Pattern.compile("[Ll][ií]nea (\\d+)").matcher(msg);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------
    //  Permisos y Bluetooth
    // ------------------------------------------------------------------
    private String[] neededPermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        return need.toArray(new String[0]);
    }

    @SuppressWarnings("deprecation")
    private boolean locationEnabled() {
        if (Build.VERSION.SDK_INT >= 31) return true;  // no hace falta en Android 12+
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 28) return lm != null && lm.isLocationEnabled();
        try {
            return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE) != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Settings.SettingNotFoundException e) {
            return true;
        }
    }

    /** Ejecuta la accion cuando hay permisos, Bluetooth encendido y (en Android antiguo) ubicacion. */
    @SuppressWarnings("deprecation")
    private void withBluetooth(Runnable action) {
        if (!ble.isSupported()) {
            toast("Este móvil no tiene Bluetooth LE");
            return;
        }
        String[] need = neededPermissions();
        if (need.length > 0) {
            afterPermission = action;
            requestPermissions(need, REQ_PERMS);
            return;
        }
        if (!ble.isEnabled()) {
            afterPermission = action;
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            } catch (SecurityException e) {
                toast("Enciende el Bluetooth desde los ajustes");
            }
            return;
        }
        if (!locationEnabled()) {
            dialog().setTitle("Activa la ubicación")
                    .setMessage("En esta versión de Android hay que tener la ubicación activada para buscar dispositivos Bluetooth. X-RTbox no usa tu ubicación.")
                    .setPositiveButton("AJUSTES", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return;
        }
        action.run();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMS) return;
        boolean all = grantResults.length > 0;
        for (int g : grantResults) if (g != PackageManager.PERMISSION_GRANTED) all = false;
        Runnable a = afterPermission;
        afterPermission = null;
        if (all && a != null) withBluetooth(a);
        else if (!all) toast("Sin el permiso de Bluetooth no se puede enlazar el ESP32");
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT) {
            Runnable a = afterPermission;
            afterPermission = null;
            if (resultCode == RESULT_OK && a != null) withBluetooth(a);
        } else if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            handleImport(data.getData());
        } else if (requestCode == REQ_ZIP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            leeZip(data.getData());
        } else if (requestCode == REQ_ZIP_GENERAL && resultCode == RESULT_OK && data != null && data.getData() != null) {
            leeZipGeneral(data.getData());
        } else if (requestCode == REQ_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            loadPickedImage(data.getData());
        } else if (requestCode == REQ_VIDEO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            loadPickedVideo(data.getData());
        }
    }

    // ---------------- Imagen para la pantalla de la placa ----------------
    private void pickImage() {
        if (!ble.hasScreen()) {
            toast("Enlaza la Waveshare ESP32-C6-LCD-1.47 para mandarle una imagen");
            return;
        }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Elige una foto"), REQ_IMAGE);
        } catch (RuntimeException e) {
            toast("No hay ninguna galería para elegir fotos");
        }
    }

    private void loadPickedImage(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            while (o.outWidth / (sample * 2) >= ble.screenW() * 2 && o.outHeight / (sample * 2) >= ble.screenH() * 2) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap b;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                b = BitmapFactory.decodeStream(in, null, o2);
            }
            if (b == null) throw new IOException("formato no soportado");
            int exifRot = 0;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ExifInterface ex = new ExifInterface(in);
                int or = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (or == ExifInterface.ORIENTATION_ROTATE_90) exifRot = 90;
                else if (or == ExifInterface.ORIENTATION_ROTATE_180) exifRot = 180;
                else if (or == ExifInterface.ORIENTATION_ROTATE_270) exifRot = 270;
            } catch (IOException | RuntimeException e) {
                // sin datos EXIF
            }
            if (exifRot != 0) {
                Matrix m = new Matrix();
                m.postRotate(exifRot);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            }
            imageSource = b;
            // una foto apaisada se gira para aprovechar la pantalla vertical
            imageRotation = b.getWidth() > b.getHeight() ? 90 : 0;
            imageFit = false;
            imageColors = 0;
            showImagePreview();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            dialog().setTitle("No se pudo abrir la foto").setMessage(String.valueOf(e.getMessage())).setPositiveButton("OK", null).show();
        }
    }

    /** La foto ajustada a la pantalla (172x320), con el giro, el encuadre y los colores elegidos. */
    private Bitmap renderForScreen() {
        return renderFrame(imageSource, imageRotation, imageFit, imageColors, ble.screenW(), ble.screenH());
    }

    /**
     * Una imagen girada, encuadrada (recortar para llenar o encajar entera) y con los colores elegidos,
     * al tamano W x H. Si la imagen es mucho mas grande se reduce a mitades antes (sin dientes de sierra).
     */
    private static Bitmap renderFrame(Bitmap src, int rotation, boolean fit, int colors, int W, int H) {
        boolean swap = rotation == 90 || rotation == 270;
        float rw = swap ? src.getHeight() : src.getWidth(), rh = swap ? src.getWidth() : src.getHeight();
        float sc = fit ? Math.min(W / rw, H / rh) : Math.max(W / rw, H / rh);
        Bitmap s = src;
        while (sc < 0.5f && s.getWidth() >= 4 && s.getHeight() >= 4) {
            Bitmap h = Bitmap.createScaledBitmap(s, s.getWidth() / 2, s.getHeight() / 2, true);
            if (s != src) s.recycle();
            s = h;
            sc *= 2;
        }
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF000000);
        Matrix m = new Matrix();
        m.postTranslate(-s.getWidth() / 2f, -s.getHeight() / 2f);
        m.postRotate(rotation);
        float k = fit ? Math.min(W / (swap ? (float) s.getHeight() : s.getWidth()), H / (swap ? (float) s.getWidth() : s.getHeight()))
                : Math.max(W / (swap ? (float) s.getHeight() : s.getWidth()), H / (swap ? (float) s.getWidth() : s.getHeight()));
        m.postScale(k, k);
        m.postTranslate(W / 2f, H / 2f);
        c.drawBitmap(s, m, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        if (s != src) s.recycle();
        if (colors != 0) {
            int[] px = new int[W * H];
            out.getPixels(px, 0, W, 0, 0, W, H);
            for (int i = 0; i < px.length; i++) {
                int v = px[i];
                int r = (v >> 16) & 255, g = (v >> 8) & 255, b = v & 255;
                px[i] = colors == 1 ? (0xFF000000 | (b << 16) | (g << 8) | r) : (0xFF000000 | ((255 - r) << 16) | ((255 - g) << 8) | (255 - b));
            }
            out.setPixels(px, 0, W, 0, 0, W, H);
        }
        return out;
    }

    private void showImagePreview() {
        final Bitmap shown = renderForScreen();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(10), dp(16), 0);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(shown);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setBackgroundColor(0xFF000000);
        box.addView(iv, new LinearLayout.LayoutParams(dp(172), dp(320)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        String[] names = {"↻ GIRAR", imageFit ? "▣ RECORTAR" : "▢ ENCAJAR", imageColors == 0 ? "◐ COLORES" : (imageColors == 1 ? "◐ R↔B" : "◐ INVERT.")};
        final AlertDialog[] dlg = new AlertDialog[1];
        for (int k = 0; k < 3; k++) {
            final int which = k;
            Button b = new Button(this, null, 0, R.style.SmallButton);
            b.setText(names[k]);
            b.setTextSize(11);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dp(3), dp(10), dp(3), 0);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (which == 0) imageRotation = (imageRotation + 90) % 360;
                    else if (which == 1) imageFit = !imageFit;
                    else imageColors = (imageColors + 1) % 3;
                    if (dlg[0] != null) dlg[0].dismiss();
                    showImagePreview();
                }
            });
            row.addView(b, lp);
        }
        box.addView(row);
        TextView hint = new TextView(this);
        hint.setText("Así se verá en la pantalla de " + ble.screenW() + "×" + ble.screenH() + ". Si en la placa salen los colores cambiados, prueba COLORES.");
        hint.setTextColor(0xB0FFFFFF);
        hint.setTextSize(11);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dlg[0] = dialog().setTitle("Imagen para la pantalla")
                .setView(sv)
                .setPositiveButton("ENVIAR A LA PLACA", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        sendScreenImage(shown);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void sendScreenImage(Bitmap bm) {
        int W = bm.getWidth(), H = bm.getHeight();
        int[] px = new int[W * H];
        bm.getPixels(px, 0, W, 0, 0, W, H);
        byte[] out = new byte[W * H * 2];
        for (int i = 0; i < px.length; i++) {   // RGB565, primero el byte alto
            int v = px[i];
            int c = ((v >> 8) & 0xF800) | ((v >> 5) & 0x07E0) | ((v >> 3) & 0x001F);
            out[2 * i] = (byte) (c >> 8);
            out[2 * i + 1] = (byte) c;
        }
        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(new java.io.File(getFilesDir(), "imagen_placa.png"))) {
            bm.compress(Bitmap.CompressFormat.PNG, 100, fo);
        } catch (IOException e) {
            // la miniatura no es imprescindible
        }
        if (!ble.sendImage(out, W, H, mediaDest)) toast("Espera a que termine lo que está haciendo el ESP32");
    }

    @Override
    public void onImageResult(boolean ok, String message) {
        if (ok) {
            toast("✔ Imagen enviada: ya se ve en la pantalla de la placa");
            refreshScreenRow();
        } else {
            dialog().setTitle("No se pudo enviar la imagen").setMessage(message).setPositiveButton("OK", null).show();
        }
    }

    // ---------------- Foto y video en la pantalla de la placa (ALMACEN) ----------------
    /** Donde se guarda en la placa lo que se va a mandar: 0 memoria interna, 1 tarjeta SD, -1 lo de siempre. */
    private int mediaDest = -1;
    private static final String[] PLACE = {"la memoria interna", "la tarjeta SD"};

    static String sizeText(long bytes) {
        if (bytes >= 1048576L) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        return Math.max(0, bytes / 1024) + " KB";
    }

    /** ESP32-32E con tarjeta: antes de elegir la foto o el vídeo, dónde se guarda. */
    private void chooseMediaDest(final boolean video, final Runnable then) {
        final EspLink.ScreenStatus st = ble.getScreenStatus();
        if (st == null || !st.sd) {
            mediaDest = -1;
            then.run();
            return;
        }
        String what = video ? "el vídeo" : "la foto";
        String[] opts = {
                "Memoria interna · " + sizeText(st.freeAt(0)) + " libres" + ((video ? st.videoAt(0) : st.imageAt(0)) ? " (sustituye " + what + " que hay)" : ""),
                "Tarjeta SD · " + sizeText(st.freeAt(1)) + " libres" + ((video ? st.videoAt(1) : st.imageAt(1)) ? " (sustituye " + what + " que hay)" : "")};
        dialog().setTitle("¿Dónde guardo " + what + " en la placa?")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        mediaDest = which;
                        then.run();
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private final Runnable pickImageRun = new Runnable() {
        @Override
        public void run() {
            pickImage();
        }
    };
    private final Runnable pickVideoRun = new Runnable() {
        @Override
        public void run() {
            pickVideo();
        }
    };

    private void imageOptions() {
        if (!linkAllows(USE_MEDIA)) return;
        if (!ble.hasScreen()) {
            toast("Enlaza una placa con pantalla (Waveshare ESP32-C6 o ESP32-32E) para mandarle una foto");
            return;
        }
        final EspLink.ScreenStatus st = ble.getScreenStatus();
        if (st != null && st.sd) {   // ESP32-32E con tarjeta: una foto en cada sitio
            if (!st.imageAt(0) && !st.imageAt(1)) {
                chooseMediaDest(false, pickImageRun);
                return;
            }
            final List<String> opts = new ArrayList<>();
            final List<String> cmds = new ArrayList<>();
            opts.add("Elegir otra foto de la galería");
            cmds.add("");
            for (int w = 0; w < 2; w++) {
                if (!st.imageAt(w)) continue;
                opts.add("Ver la foto de " + PLACE[w]);
                cmds.add("p" + w);
            }
            for (int w = 0; w < 2; w++) {
                if (!st.imageAt(w)) continue;
                opts.add("Borrar la foto de " + PLACE[w]);
                cmds.add("m" + w + ",id");
            }
            dialog().setTitle("Foto en la placa")
                    .setItems(opts.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            String c = cmds.get(which);
                            if (c.isEmpty()) chooseMediaDest(false, pickImageRun);
                            else for (String one : c.split(",")) ble.screenCommand(one);
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return;
        }
        if (st == null || !st.hasImage) {
            mediaDest = -1;
            pickImage();
            return;
        }
        final List<String> opts = new ArrayList<>();
        opts.add("Elegir otra foto de la galería");
        if ("video".equals(st.showing)) opts.add("Mostrar la foto (para el vídeo)");
        opts.add("Borrar la foto de la placa");
        dialog().setTitle("Foto en la placa")
                .setItems(opts.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String o = opts.get(which);
                        if (o.startsWith("Elegir")) {
                            mediaDest = -1;
                            pickImage();
                        } else if (o.startsWith("Mostrar")) ble.screenCommand("v0");
                        else ble.screenCommand("id");
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void videoOptions() {
        if (!linkAllows(USE_MEDIA)) return;
        if (!ble.hasScreen()) {
            toast("Enlaza una placa con pantalla (Waveshare ESP32-C6 o ESP32-32E) para mandarle un vídeo");
            return;
        }
        if (ble.isVideoSending()) {
            dialog().setTitle("Enviando vídeo")
                    .setMessage("Se está enviando un vídeo a la placa (" + ble.getVideoPercent() + "%). ¿Cancelar el envío?")
                    .setPositiveButton("CANCELAR ENVÍO", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            ble.cancelVideo();
                        }
                    })
                    .setNegativeButton("SEGUIR", null)
                    .show();
            return;
        }
        final EspLink.ScreenStatus st = ble.getScreenStatus();
        if (st != null && st.sd) {   // ESP32-32E con tarjeta: un vídeo en cada sitio
            if (!st.videoAt(0) && !st.videoAt(1)) {
                chooseMediaDest(true, pickVideoRun);
                return;
            }
            final boolean playingNow = "video".equals(st.showing);
            final List<String> opts = new ArrayList<>();
            final List<String> cmds = new ArrayList<>();
            opts.add("Elegir otro vídeo de la galería");
            cmds.add("");
            if (playingNow) {
                opts.add("Parar el vídeo");
                cmds.add("v0");
            }
            for (int w = 0; w < 2; w++) {
                if (!st.videoAt(w)) continue;
                opts.add("Reproducir el vídeo de " + PLACE[w]);
                cmds.add("w" + w);
            }
            for (int w = 0; w < 2; w++) {
                if (!st.videoAt(w)) continue;
                opts.add("Borrar el vídeo de " + PLACE[w]);
                cmds.add("m" + w + ",vd");
            }
            dialog().setTitle("Vídeo en la placa")
                    .setItems(opts.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            String c = cmds.get(which);
                            if (c.isEmpty()) chooseMediaDest(true, pickVideoRun);
                            else for (String one : c.split(",")) ble.screenCommand(one);
                        }
                    })
                    .setNegativeButton("CANCELAR", null)
                    .show();
            return;
        }
        if (st == null || st.videoFrames == 0) {
            mediaDest = -1;
            pickVideo();
            return;
        }
        final boolean playing = "video".equals(st.showing);
        final String[] opts = {"Elegir otro vídeo de la galería", playing ? "Parar el vídeo" : "Reproducir el vídeo guardado", "Borrar el vídeo de la placa"};
        dialog().setTitle("Vídeo en la placa (" + st.videoFrames + " fotogramas, " + st.videoFps + " fps)")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            mediaDest = -1;
                            pickVideo();
                        } else if (which == 1) ble.screenCommand(playing ? "v0" : "v1");
                        else ble.screenCommand("vd");
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void pickVideo() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("video/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Elige un vídeo"), REQ_VIDEO);
        } catch (RuntimeException e) {
            toast("No hay ninguna galería para elegir vídeos");
        }
    }

    private static void releaseQuietly(MediaMetadataRetriever r) {
        try {
            r.release();
        } catch (Exception e) {
            // ya estaba cerrado
        }
    }

    /** Un fotograma del video para la vista previa (desde el inicio elegido). */
    private Bitmap videoFrameAt(Uri uri, long ms) throws IOException {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            Bitmap b = r.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
            if (b == null) throw new IOException("Android no puede leer los fotogramas de este vídeo");
            return b;
        } finally {
            releaseQuietly(r);
        }
    }

    private void loadPickedVideo(Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long dur = d == null ? 0 : Long.parseLong(d.trim());
            if (dur <= 0) throw new IOException("no se pudo leer la duración del vídeo");
            releaseQuietly(r);
            Bitmap f = videoFrameAt(uri, Math.min(dur / 2, 500));
            videoUri = uri;
            videoDurMs = dur;
            videoStartMs = 0;
            videoPreview = f;
            videoRotation = f.getWidth() > f.getHeight() ? 90 : 0;   // apaisado: se gira para la pantalla vertical
            videoFit = false;
            videoColors = 0;
            showVideoPreview();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            dialog().setTitle("No se pudo abrir el vídeo").setMessage(String.valueOf(e.getMessage())).setPositiveButton("OK", null).show();
        } finally {
            releaseQuietly(r);
        }
    }

    private static String mmss(long ms) {
        return String.format(Locale.US, "%d:%02d", ms / 60000, (ms / 1000) % 60);
    }

    private void showVideoPreview() {
        final int W = videoFluid ? ble.screenW() / 2 : ble.screenW(), H = videoFluid ? ble.screenH() / 2 : ble.screenH();
        final int fps = videoFluid ? 30 : 15;
        long clip = Math.min(VIDEO_MAX_MS, videoDurMs - videoStartMs);
        int frames = (int) Math.max(1, Math.round(clip * fps / 1000.0));
        Bitmap shown = renderFrame(videoPreview, videoRotation, videoFit, videoColors, W, H);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(10), dp(16), 0);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(shown);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setBackgroundColor(0xFF000000);
        box.addView(iv, new LinearLayout.LayoutParams(dp(172), dp(320)));
        final AlertDialog[] dlg = new AlertDialog[1];
        // giro, encuadre y colores (como en la foto)
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        String[] names = {"↻ GIRAR", videoFit ? "▣ RECORTAR" : "▢ ENCAJAR", videoColors == 0 ? "◐ COLORES" : (videoColors == 1 ? "◐ R↔B" : "◐ INVERT.")};
        for (int k = 0; k < 3; k++) {
            final int which = k;
            Button b = new Button(this, null, 0, R.style.SmallButton);
            b.setText(names[k]);
            b.setTextSize(11);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dp(3), dp(10), dp(3), 0);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (which == 0) videoRotation = (videoRotation + 90) % 360;
                    else if (which == 1) videoFit = !videoFit;
                    else videoColors = (videoColors + 1) % 3;
                    if (dlg[0] != null) dlg[0].dismiss();
                    showVideoPreview();
                }
            });
            row.addView(b, lp);
        }
        box.addView(row);
        // modo: fluido (30 fps a media resolucion) o nitido (15 fps a resolucion completa)
        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < 2; k++) {
            final boolean fluid = k == 0;
            Button b = new Button(this, null, 0, R.style.SmallButton);
            boolean sel = fluid == videoFluid;
            b.setText((sel ? "● " : "") + (fluid ? "FLUIDO 30 fps" : "NÍTIDO 15 fps"));
            b.setTextSize(11);
            b.setAlpha(sel ? 1f : 0.6f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dp(3), dp(8), dp(3), 0);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    videoFluid = fluid;
                    if (dlg[0] != null) dlg[0].dismiss();
                    showVideoPreview();
                }
            });
            modes.addView(b, lp);
        }
        box.addView(modes);
        // trozo del video (si dura mas de 10 s)
        if (videoDurMs > VIDEO_MAX_MS + 300) {
            LinearLayout seek = new LinearLayout(this);
            seek.setOrientation(LinearLayout.HORIZONTAL);
            seek.setGravity(Gravity.CENTER_VERTICAL);
            for (int k = 0; k < 3; k++) {
                if (k == 1) {
                    TextView t = new TextView(this);
                    t.setText("desde " + mmss(videoStartMs) + "\nhasta " + mmss(videoStartMs + clip));
                    t.setTextColor(0xFFFFFFFF);
                    t.setTextSize(12);
                    t.setGravity(Gravity.CENTER);
                    seek.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    continue;
                }
                final long step = k == 0 ? -1000 : 1000;
                Button b = new Button(this, null, 0, R.style.SmallButton);
                b.setText(k == 0 ? "◀ −1 s" : "+1 s ▶");
                b.setTextSize(11);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(dp(3), dp(8), dp(3), 0);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        long ns = Math.max(0, Math.min(videoDurMs - VIDEO_MAX_MS, videoStartMs + step));
                        if (ns == videoStartMs) return;
                        try {
                            videoPreview = videoFrameAt(videoUri, ns + 500);
                            videoStartMs = ns;
                        } catch (IOException | RuntimeException e) {
                            return;
                        }
                        if (dlg[0] != null) dlg[0].dismiss();
                        showVideoPreview();
                    }
                });
                seek.addView(b, lp);
            }
            box.addView(seek);
        }
        TextView hint = new TextView(this);
        hint.setText(String.format(Locale.US, "%.1f s · %d fotogramas · %s.%s\nSe guarda en la placa y se repite en bucle. Por USB-C tarda unos segundos; por Bluetooth, uno o dos minutos.",
                clip / 1000.0, frames,
                videoFluid ? "Fluido: " + W + "×" + H + " ampliado al doble, a 30 fps" : "Nítido: " + W + "×" + H + ", a 15 fps",
                videoDurMs > VIDEO_MAX_MS + 300 ? "\nCaben 10 s: elige el trozo con ◀ ▶." : ""));
        hint.setTextColor(0xB0FFFFFF);
        hint.setTextSize(11);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dlg[0] = dialog().setTitle("Vídeo para la pantalla")
                .setView(sv)
                .setPositiveButton("PREPARAR Y ENVIAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        prepareVideo();
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private interface Progress {
        void step(String text);
    }

    /** Saca los fotogramas del trozo elegido, ya ajustados a la pantalla. */
    private Bitmap[] extractVideoFrames(Uri uri, long startMs, long durMs, int fps, int n, int W, int H, int rot, boolean fit, int colors, Progress pr) throws IOException {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            Bitmap[] out = new Bitmap[n];
            // Android 9 o superior: varios fotogramas seguidos de una vez (mucho mas rapido)
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    String fc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT);
                    int total = fc == null ? 0 : Integer.parseInt(fc.trim());
                    if (total > 0 && durMs > 0) {
                        double srcFps = total * 1000.0 / durMs;
                        int[] idx = new int[n];
                        for (int i = 0; i < n; i++) idx[i] = (int) Math.min(total - 1, Math.floor((startMs + i * 1000.0 / fps) * srcFps / 1000.0));
                        int vw = 1920, vh = 1080;
                        try {
                            vw = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).trim());
                            vh = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).trim());
                        } catch (RuntimeException e) {
                            // tamano desconocido
                        }
                        int batch = (int) Math.max(1, Math.min(12, 24L * 1024 * 1024 / Math.max(1L, (long) vw * vh * 2)));
                        MediaMetadataRetriever.BitmapParams bp = new MediaMetadataRetriever.BitmapParams();
                        bp.setPreferredConfig(Bitmap.Config.RGB_565);
                        int i = 0;
                        while (i < n && !videoCancel) {
                            int a = idx[i];
                            int cnt = Math.min(batch, idx[n - 1] - a + 1);
                            List<Bitmap> got = r.getFramesAtIndex(a, cnt, bp);
                            if (got == null || got.isEmpty()) throw new IllegalStateException("sin fotogramas");
                            while (i < n && idx[i] < a + cnt) {
                                int j = Math.min(idx[i] - a, got.size() - 1);
                                out[i] = renderFrame(got.get(j), rot, fit, colors, W, H);
                                i++;
                                pr.step("Sacando fotogramas: " + i + " de " + n);
                            }
                            for (Bitmap b : got) b.recycle();
                        }
                        return out;
                    }
                } catch (RuntimeException | OutOfMemoryError e) {
                    out = new Bitmap[n];   // este movil no lo permite con este video: de uno en uno
                }
            }
            Bitmap prev = null;
            for (int i = 0; i < n && !videoCancel; i++) {
                long tUs = startMs * 1000L + (long) i * 1000000L / fps;
                Bitmap b = r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST);
                if (b != null) {
                    prev = renderFrame(b, rot, fit, colors, W, H);
                    b.recycle();
                }
                out[i] = prev;
                pr.step("Sacando fotogramas: " + (i + 1) + " de " + n);
            }
            return out;
        } finally {
            releaseQuietly(r);
        }
    }

    /** Fichero XRV1 para el firmware: cabecera y cada fotograma JPEG con su longitud. */
    private static byte[] buildXrv(byte[][] jpg, int w, int h, int scale, int fps) {
        int max = 0;
        long total = 20;
        for (byte[] j : jpg) {
            max = Math.max(max, j.length);
            total += 4 + j.length;
        }
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate((int) total).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.put(new byte[]{'X', 'R', 'V', '1'});
        bb.putShort((short) w).putShort((short) h).put((byte) scale).put((byte) fps).putShort((short) jpg.length).putInt(max).putInt(0);
        for (byte[] j : jpg) bb.putInt(j.length).put(j);
        return bb.array();
    }

    private void prepareVideo() {
        if (!ble.hasScreen()) {
            toast("Se ha desconectado la placa");
            return;
        }
        if (ble.isVideoSending() || ble.isImageSending()) {
            toast("Espera a que termine el envío anterior");
            return;
        }
        final Uri uri = videoUri;
        final long start = videoStartMs, dur = videoDurMs;
        final boolean fluid = videoFluid;
        final int W = fluid ? ble.screenW() / 2 : ble.screenW(), H = fluid ? ble.screenH() / 2 : ble.screenH(), fps = fluid ? 30 : 15, scale = fluid ? 2 : 1;
        final int rot = videoRotation, colors = videoColors;
        final boolean fit = videoFit;
        final int n = (int) Math.max(1, Math.round(Math.min(VIDEO_MAX_MS, dur - start) * fps / 1000.0));
        EspLink.ScreenStatus st = ble.getScreenStatus();
        long free = st != null && st.freeAt(mediaDest) > 0 ? st.freeAt(mediaDest) : 1500000L;
        // en la tarjeta SD del maestro cabe un vídeo largo; en la memoria interna, como mucho 1,8 MB
        boolean big = mediaDest == 1 || (mediaDest < 0 && ble.isMaster() && (st == null || st.memFree < 0 || (st.sd && st.loc == 1)));
        final long budget = (long) (Math.min(free, big ? 12000000L : 1800000L) * 0.95);
        final int dest = mediaDest;
        final TextView msg = new TextView(this);
        msg.setTextColor(0xFFFFFFFF);
        msg.setTextSize(14);
        msg.setPadding(dp(22), dp(16), dp(22), dp(8));
        msg.setText("Preparando el vídeo...");
        videoCancel = false;
        final AlertDialog pd = dialog().setTitle("Vídeo para la placa").setView(msg).setCancelable(false)
                .setNegativeButton("CANCELAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        videoCancel = true;
                    }
                })
                .show();
        final Progress pr = new Progress() {
            long last = 0;

            @Override
            public void step(final String text) {
                long now = System.currentTimeMillis();
                if (now - last < 150) return;
                last = now;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        msg.setText(text);
                    }
                });
            }
        };
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                byte[] xrv = null;
                int quality = 0;
                try {
                    Bitmap[] frames = extractVideoFrames(uri, start, dur, fps, n, W, H, rot, fit, colors, pr);
                    if (!videoCancel) {
                        for (int i = 0; i < n; i++) if (frames[i] == null) frames[i] = i > 0 ? frames[i - 1] : null;
                        if (frames[0] == null) throw new IOException("Android no pudo leer los fotogramas de este vídeo");
                        // calidad JPEG: la mas alta con la que quepa en la memoria de la placa
                        int q = 82;
                        byte[][] jpg = new byte[n][];
                        for (;;) {
                            long total = 20;
                            int max = 0;
                            for (int i = 0; i < n && !videoCancel; i++) {
                                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                                (frames[i] != null ? frames[i] : frames[0]).compress(Bitmap.CompressFormat.JPEG, q, bo);
                                jpg[i] = bo.toByteArray();
                                total += 4 + jpg[i].length;
                                max = Math.max(max, jpg[i].length);
                                pr.step("Comprimiendo (calidad " + q + "): " + (i + 1) + " de " + n);
                            }
                            if (videoCancel) break;
                            if (total <= budget && max <= VIDEO_MAX_FRAME) break;
                            if (q <= 20) {
                                throw new IOException(String.format(Locale.US, "No cabe en la placa ni con la calidad mínima (%.1f MB de %.1f MB). Prueba el modo FLUIDO o un vídeo más sencillo.",
                                        total / 1048576.0, budget / 1048576.0));
                            }
                            q = Math.max(20, q - (total > budget * 1.6 ? 16 : 8));
                        }
                        quality = q;
                        if (!videoCancel) xrv = buildXrv(jpg, W, H, scale, fps);
                    }
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    error = String.valueOf(e.getMessage());
                }
                final String err = error;
                final byte[] data = xrv;
                final int qq = quality;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            pd.dismiss();
                        } catch (RuntimeException e) {
                            // la actividad se cerro
                        }
                        if (videoCancel) return;
                        if (err != null) {
                            dialog().setTitle("No se pudo preparar el vídeo").setMessage(err).setPositiveButton("OK", null).show();
                            return;
                        }
                        if (data == null) return;
                        if (!ble.sendVideo(data, dest)) {
                            toast("Espera a que termine lo que está haciendo el ESP32");
                            return;
                        }
                        toast(String.format(Locale.US, "Enviando %d fotogramas (%d KB, calidad %d) a la placa", n, data.length / 1024, qq));
                        refreshScreenRow();
                    }
                });
            }
        }).start();
    }

    @Override
    public void onVideoResult(boolean ok, String message) {
        refreshScreenRow();
        if (ok) toast("✔ " + message + ": ya se ve en la placa");
        else if (!"Envío cancelado".equals(message)) dialog().setTitle("No se pudo enviar el vídeo").setMessage(message).setPositiveButton("OK", null).show();
    }

    // ---------------- Maestro / esclavo (se instalan desde ALMACÉN) ----------------
    private int[] pendingSlave = null;          // pines del cable que se activan al enlazar tras instalar
    private boolean pendingMasterLink = false;  // se esta instalando el maestro

    // (la pantalla de control del maestro se quito: el maestro se maneja desde su propia pantalla tactil)
    @Override
    public void onMasterLibrary(EspLink.LibraryInfo info) {
    }

    @Override
    public void onMasterControl(EspLink.MasterCtl c) {
    }

    @Override
    public void onMasterPrograms(EspLink.MasterProgs p) {
    }

    @Override
    public void onMasterConsole(List<String> lines) {
    }

    private void installMaster() {
        withUsbDevice(new UsbAction() {
            @Override
            public void run(final UsbDevice dev) {
                dialog().setTitle("Instalar el MAESTRO")
                        .setMessage("Se grabará el firmware de MAESTRO en la ESP32-32E de 2,8\" conectada por USB-C (" + UsbSerial.describe(dev) + ").\n\n"
                                + "Los programas los guarda en una tarjeta microSD en FAT32 (carpeta /xrtbox/programas) o, si no tiene tarjeta, en su memoria interna (caben más de 100). La primera vez te pedirá tocar tres cruces para calibrar la pantalla táctil.\n\n"
                                + "Tarda uno o dos minutos: no desconectes el cable. Si no empieza, mantén pulsado BOOT al conectarla.")
                        .setPositiveButton("INSTALAR", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                pendingSlave = null;
                                pendingMasterLink = true;
                                ble.flashFirmware(dev, EspLink.BOARD_E32);
                            }
                        })
                        .setNegativeButton("CANCELAR", null)
                        .show();
            }
        });
    }

    private interface SlavePins {
        void chosen(int rx, int tx);
    }

    /** Pines del cable del esclavo (o sin cable). */
    private void slavePinsDialog(String boardOrChip, final SlavePins cb) {
        int[] def = EspLink.defaultSlavePins(boardOrChip);
        String role = ble.getRemoteRole();
        if (role.startsWith("S")) {
            try {
                String[] pr = role.substring(1).split(",");
                def = new int[]{Integer.parseInt(pr[0].trim()), Integer.parseInt(pr[1].trim())};
            } catch (RuntimeException e) {
                // se quedan los propuestos
            }
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), 0);
        TextView t = new TextView(this);
        t.setText("Pines del ESCLAVO para el cable con el maestro (comprueba que tu placa los tiene libres). El TX del maestro (IO27) va al RX del esclavo y el RX del maestro (IO35) al TX del esclavo, con GND unidos.");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(13);
        box.addView(t);
        final EditText rx = new EditText(this), tx = new EditText(this);
        rx.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        tx.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        rx.setText(String.valueOf(def[0]));
        tx.setText(String.valueOf(def[1]));
        rx.setHint("RX");
        tx.setHint("TX");
        rx.setTextColor(0xFFFFFFFF);
        tx.setTextColor(0xFFFFFFFF);
        TextView lr = new TextView(this), lt = new TextView(this);
        lr.setText("RX del esclavo (recibe del maestro):");
        lt.setText("TX del esclavo (envía al maestro):");
        lr.setTextColor(0xB0FFFFFF);
        lt.setTextColor(0xB0FFFFFF);
        box.addView(lr);
        box.addView(rx);
        box.addView(lt);
        box.addView(tx);
        dialog().setTitle("Cable del esclavo")
                .setView(box)
                .setPositiveButton("USAR ESTOS PINES", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        try {
                            cb.chosen(Integer.parseInt(rx.getText().toString().trim()), Integer.parseInt(tx.getText().toString().trim()));
                        } catch (NumberFormatException e) {
                            toast("Escribe los dos números de pin");
                        }
                    }
                })
                .setNeutralButton("SOLO BLUETOOTH", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        cb.chosen(-1, -1);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    /** CARGAR CONFIGURACIÓN ESCLAVO (ESP32-C6): firmware de la placa + los pines del cable con el maestro. */
    private void installSlaveC6() {
        dialog().setTitle("Configuración de ESCLAVO")
                .setMessage("La ESP32-C6 pasa a ser un ESCLAVO del maestro (la ESP32-32E): el maestro le manda los programas por Bluetooth o por cable.\n\n"
                        + "Conecta la ESP32-C6 al USB-C del móvil. Se le graba el firmware X-RTbox y se le dejan puestos los pines del cable:\n"
                        + "IO27 del maestro → RX del esclavo\nIO35 del maestro ← TX del esclavo\nGND con GND (a 230400 baudios).")
                .setPositiveButton("SEGUIR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        withUsbDevice(new UsbAction() {
                            @Override
                            public void run(final UsbDevice dev) {
                                slavePinsDialog(EspLink.BOARD_WS147, new SlavePins() {
                                    @Override
                                    public void chosen(int rx, int tx) {
                                        pendingSlave = new int[]{rx, tx};
                                        pendingMasterLink = false;
                                        getPreferences(MODE_PRIVATE).edit().putString(PREF_BOARD, EspLink.BOARD_WS147).apply();
                                        ble.flashFirmware(dev, EspLink.BOARD_WS147);
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    /** Tras instalar un esclavo y enlazarlo: se le activa (o quita) el cable. */
    private void applyPendingSlave() {
        if (pendingSlave == null || !ble.knowsRemote()) return;
        if (ble.isMaster()) {
            pendingSlave = null;
            return;
        }
        if (ble.isFirmwareOutdated()) return;
        int[] p = pendingSlave;
        pendingSlave = null;
        ble.configureSlave(p[0], p[1]);
        toast(p[0] >= 0 ? "Esclavo listo: cable en RX " + p[0] + " y TX " + p[1] : "Esclavo listo (solo Bluetooth)");
    }

    private void autoReconnect() {
        if (triedAutoConnect) return;
        triedAutoConnect = true;
        if (ble.getLinkState() != EspLink.LINK_IDLE) return;
        ble.setPurpose(EspLink.PURPOSE_SCREEN);
        for (UsbDevice d : ble.getUsbDevices()) {
            if (ble.hasUsbPermission(d)) {
                ble.connectUsb(d);
                return;
            }
        }
        String last = ble.getLastAddress();
        if (last == null) return;
        if (neededPermissions().length > 0 || !ble.isEnabled()) return;
        ble.connectAddress(last, ble.getLastName(), true);
    }

    // ---------------- ALMACÉN: qué placa ----------------
    private void setupStorePick() {
        content.findViewById(R.id.btnStoreZip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                eligeZipGeneral();
            }
        });
        for (int k = 0; k < 4; k++) {
            final int pk = k;
            content.findViewById(BTN_STORE[k]).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    eligePlaca(pk);
                }
            });
        }
        refreshStorePick();
    }

    private void refreshStorePick() {
        if (screen != SCREEN_STORE_PICK) return;
        int enl = placaEnlazada();
        int[] txt = {R.string.placa_wroom, R.string.placa_otra, R.string.placa_c6, R.string.placa_e32};
        for (int k = 0; k < 4; k++)
            ((Button) content.findViewById(BTN_STORE[k])).setText(getString(txt[k]) + (enl == k ? "\n● enlazada" : ""));
    }

    /** ALMACÉN → placa: las de sin pantalla van directas a la terminal; las de pantalla, a su menú. */
    private void eligePlaca(int p) {
        placa = p;
        getPreferences(MODE_PRIVATE).edit().putInt(PREF_PLACA, p).apply();
        showScreen(p == PLACA_C6 || p == PLACA_E32 ? SCREEN_BOARD : SCREEN_STORE);
    }

    private void setupBoard() {
        Button b1 = content.findViewById(R.id.btnOpt1), b2 = content.findViewById(R.id.btnOpt2), b3 = content.findViewById(R.id.btnOpt3);
        Button b4 = content.findViewById(R.id.btnOpt4);
        b4.setVisibility(placa == PLACA_E32 ? View.VISIBLE : View.GONE);
        TextView hint = content.findViewById(R.id.boardHint);
        ((TextView) content.findViewById(R.id.boardTitle)).setText(placa == PLACA_C6 ? "ESP32-C6 · PANTALLA" : "ESP32-32E · 2,8\"");
        if (placa == PLACA_C6) {
            b1.setText("🖼  PONER IMAGEN");
            b2.setText("▶  CARGAR PROGRAMA");
            b3.setText("⛓  CARGAR CONFIGURACIÓN ESCLAVO");
            hint.setText("PONER IMAGEN: eliges una foto y se queda en su pantalla.\n"
                    + "CARGAR PROGRAMA: tus programas, la consola y el osciloscopio (en su pantalla y en el móvil, o solo en el móvil).\n"
                    + "CONFIGURACIÓN ESCLAVO: la prepara para el maestro ESP32-32E (por cable USB-C).");
            b1.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ponImagen();
                }
            });
            b2.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showScreen(SCREEN_STORE);
                }
            });
            b3.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    installSlaveC6();
                }
            });
        } else {
            b1.setText("▶  CARGAR PROGRAMA (.ZIP)");
            b2.setText("🖼  CARGAR IMAGEN");
            b3.setText("👑  CARGAR CONFIGURACIÓN MAESTRO");
            b4.setText("🐱  CARGAR CHIVI");
            hint.setText("CARGAR PROGRAMA: eliges un .zip de programa (como LANA-programa.zip) y se graba en la placa por cable USB-C.\n"
                    + "CARGAR IMAGEN: una foto para su pantalla (por Bluetooth o cable).\n"
                    + "CONFIGURACIÓN MAESTRO: le graba el firmware de MAESTRO (por cable USB-C).\n"
                    + "CHIVI: tu mascota virtual, como los Tamagotchi de los 90 (por cable USB-C).");
            b4.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    cargaChivi();
                }
            });
            b1.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    eligeZip();
                }
            });
            b2.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ponImagen();
                }
            });
            b3.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    installMaster();
                }
            });
        }
        refreshBoard();
        if (ble.isReady()) ble.requestScreenStatus();
    }

    private void refreshBoard() {
        if (screen != SCREEN_BOARD) return;
        TextView st = content.findViewById(R.id.boardState), det = content.findViewById(R.id.boardStatus);
        int enl = placaEnlazada();
        boolean flashing = ble.isFlashing();
        if (flashing) {
            st.setText("⚡ " + (ble.isZipFlash() ? "Grabando el programa... " : "Instalando firmware... ") + ble.getFlashPercent() + "%");
            det.setText(ble.getFlashStep() + "\nNo desconectes el cable USB.");
        } else if (enl == placa) {
            st.setText("● Enlazada: " + ble.getDeviceName() + (ble.getTransport() == EspLink.TRANSPORT_USB ? " (USB-C)" : " (Bluetooth)"));
            String t = screenText();
            det.setText(t == null ? "" : t);
        } else if (ble.isReady()) {
            st.setText("○ Enlazada otra placa (" + (enl >= 0 ? PLACA_CORTO[enl] : ble.getDeviceName()) + ")");
            det.setText("Para la imagen enlaza tu " + PLACA_CORTO[placa] + " en ENLAZAR. Lo que va por cable no necesita enlazarla.");
        } else {
            st.setText("○ Sin enlazar");
            det.setText("La imagen va por Bluetooth o cable (se enlaza al pulsar). Lo demás, con la placa conectada al USB-C del móvil.");
        }
        int pend = placa == PLACA_E32 ? pendientesMaestro() : 0;
        if (pend > 0) det.setText(det.getText() + (det.getText().length() > 0 ? "\n" : "") + "⏳ " + pend
                + (pend == 1 ? " programa del ZIP general" : " programas del ZIP general") + " para su memoria: se mandan al enlazarla.");
        setUsable(content.findViewById(R.id.btnOpt1), !flashing);
        setUsable(content.findViewById(R.id.btnOpt2), !flashing);
        setUsable(content.findViewById(R.id.btnOpt3), !flashing);
        setUsable(content.findViewById(R.id.btnOpt4), !flashing);
    }

    /** PONER / CARGAR IMAGEN: enlaza la placa si hace falta y elige la foto directamente. */
    private void ponImagen() {
        if (placaEnlazada() != placa) {
            if (ble.isReady() && placaEnlazada() >= 0) {
                dialog().setTitle("Hay otra placa enlazada")
                        .setMessage("Ahora está enlazada una " + PLACA_CORTO[placaEnlazada()] + ". ¿Enlazo tu " + PLACA_CORTO[placa] + "?")
                        .setPositiveButton("ENLAZAR " + PLACA_CORTO[placa], new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                enlazaYVuelve(placa);
                            }
                        })
                        .setNegativeButton("CANCELAR", null).show();
                return;
            }
            if (!requireLink()) return;
        }
        if (!linkAllows(USE_MEDIA)) return;
        chooseMediaDest(false, pickImageRun);
    }

    /** ESP32-32E: CARGAR CHIVI (la mascota virtual va dentro de la app, en assets/chivi.zip). */
    private void cargaChivi() {
        final ProgramaZip prog;
        try (InputStream in = getAssets().open("chivi.zip")) {
            prog = ProgramaZip.lee(in);
        } catch (Exception e) {
            dialog().setTitle("Falta Chivi")
                    .setMessage("Esta versión de la app no trae a Chivi dentro. Instala la APK que compila GitHub.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        dialog().setTitle("🐱 Cargar Chivi")
                .setMessage("Chivi es una mascota virtual, como los Tamagotchi de los 90: nace de un huevo y crece si la cuidas. "
                        + "Se le da de comer, se juega con ella, se limpian sus cacas, se le pone la medicina, se le apaga la luz para dormir "
                        + "y se le riñe cuando se porta mal.\n\n"
                        + "Conecta la ESP32-32E al USB-C del móvil. Chivi se graba en uno o dos minutos y sustituye al firmware X-RTbox; "
                        + "para volver, usa CARGAR CONFIGURACIÓN MAESTRO.\n\n"
                        + "La primera vez te pide la hora (y calibrar el táctil si nunca lo hiciste). Con la placa apagada, Chivi se queda en pausa.")
                .setPositiveButton("CARGAR CHIVI", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        withUsbDevice(new UsbAction() {
                            @Override
                            public void run(UsbDevice dev) {
                                zipEnCurso = true;
                                chiviEnCurso = true;
                                pendingSlave = null;
                                pendingMasterLink = false;
                                ble.flashZip(dev, prog);
                            }
                        });
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    /** ESP32-32E: CARGAR PROGRAMA (.zip). */
    private void eligeZip() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Elige el programa (.zip)"), REQ_ZIP);
        } catch (Exception e) {
            toast("No hay ninguna app para elegir archivos");
        }
    }

    private void leeZip(final Uri uri) {
        toast("Leyendo el programa...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                ProgramaZip prog = null;
                String err = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("no se pudo abrir el archivo");
                    prog = ProgramaZip.lee(in);
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final ProgramaZip pz = prog;
                final String er = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (pz == null) {
                            dialog().setTitle("Ese .zip no vale").setMessage(er).setPositiveButton("OK", null).show();
                            return;
                        }
                        confirmaZip(pz);
                    }
                });
            }
        }).start();
    }

    private void confirmaZip(final ProgramaZip prog) {
        String aviso = prog.chip != null && !prog.chip.equalsIgnoreCase("ESP32")
                ? "\n\n⚠ Este programa es para " + prog.chip + ", y la ESP32-32E es un ESP32." : "";
        dialog().setTitle("Cargar «" + prog.nombre + "»")
                .setMessage(prog.resumen() + aviso + "\n\nConecta la ESP32-32E al USB-C del móvil. Se borra el firmware que tenga (también el de X-RTbox: "
                        + "luego puedes volver a ponerlo con CARGAR CONFIGURACIÓN MAESTRO). Tarda uno o dos minutos: no desconectes el cable.")
                .setPositiveButton("GRABAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        withUsbDevice(new UsbAction() {
                            @Override
                            public void run(UsbDevice dev) {
                                zipEnCurso = true;
                                pendingSlave = null;
                                pendingMasterLink = false;
                                ble.flashZip(dev, prog);
                            }
                        });
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    // ---------------- ZIP general: varios programas, cada uno a su placa por la extension ----------------
    private void eligeZipGeneral() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Elige el ZIP general"), REQ_ZIP_GENERAL);
        } catch (Exception e) {
            toast("No hay ninguna app para elegir archivos");
        }
    }

    private static byte[] leeTodo(InputStream in, long max) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) {
            if (o.size() + n > max) throw new IOException("El ZIP es demasiado grande (más de " + (max >> 20) + " MB).");
            o.write(b, 0, n);
        }
        return o.toByteArray();
    }

    private String nombreDe(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception e) {
            // sin nombre
        }
        return "ZIP";
    }

    private void leeZipGeneral(final Uri uri) {
        final String nombre = nombreDe(uri);
        toast("Leyendo " + nombre + "...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] bytes = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("no se pudo abrir el archivo");
                    bytes = leeTodo(in, ZipGeneral.MAX_ZIP);
                } catch (Exception e) {
                    final String er = e.getMessage() == null ? e.toString() : e.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) dialog().setTitle("No se pudo leer").setMessage(er).setPositiveButton("OK", null).show();
                        }
                    });
                    return;
                }
                abreZipGeneral(nombre, bytes);
            }
        }).start();
    }

    /** (hilo de fondo) Lee el ZIP ya cargado y pregunta. */
    private void abreZipGeneral(final String nombre, final byte[] bytes) {
        ZipGeneral z = null;
        ProgramaZip compilado = null;
        String err = null;
        try {
            z = ZipGeneral.lee(bytes);
            if (z.progs.isEmpty() && z.compilado) compilado = ProgramaZip.lee(new java.io.ByteArrayInputStream(bytes));
        } catch (Exception e) {
            err = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        final ZipGeneral fz = z;
        final ProgramaZip fc = compilado;
        final String fe = err;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                if (fe != null) {
                    dialog().setTitle("Ese ZIP no vale").setMessage(fe).setPositiveButton("OK", null).show();
                } else if (fc != null) {
                    dialog().setTitle("Es un programa compilado")
                            .setMessage("«" + nombre + "» no es un ZIP general: es un programa compilado para grabar entero en la ESP32-32E "
                                    + "(como ALMACÉN → ESP32-32E → CARGAR PROGRAMA).\n\n" + fc.resumen())
                            .setPositiveButton("GRABARLO EN LA 32E", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    confirmaZip(fc);
                                }
                            })
                            .setNegativeButton("CANCELAR", null).show();
                } else if (fz.progs.isEmpty()) {
                    dialog().setTitle("No hay programas")
                            .setMessage("«" + nombre + "» no tiene ningún programa con extensión de placa:\n"
                                    + ".pcp ESP32 WROOM · .pcn ESP32 · .pca ESP32-C6 · .pce ESP32-32E · .cpp todas."
                                    + saltadosTexto(fz))
                            .setPositiveButton("OK", null).show();
                } else {
                    confirmaZipGeneral(nombre, fz);
                }
            }
        });
    }

    private static String saltadosTexto(ZipGeneral z) {
        if (z.saltados.isEmpty()) return "";
        StringBuilder b = new StringBuilder("\n\nSe saltan " + z.saltados.size() + ":");
        for (int i = 0; i < z.saltados.size() && i < 8; i++) b.append("\n  ✗ ").append(z.saltados.get(i));
        if (z.saltados.size() > 8) b.append("\n  … y ").append(z.saltados.size() - 8).append(" más");
        return b.toString();
    }

    private static final String[] DESTINO = {"ESP32 WROOM (.pcp)", "ESP32 (.pcn)", "ESP32-C6 (.pca)", "ESP32-32E · maestro (.pce)", "Todas las placas (.cpp)"};

    private String resumenZip(ZipGeneral z) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k <= ZipGeneral.TODAS; k++) {
            int n = z.cuantos(k);
            if (n == 0) continue;
            if (b.length() > 0) b.append("\n\n");
            b.append(DESTINO[k]).append(": ").append(n);
            int shown = 0;
            for (ZipGeneral.Prog p : z.progs) {
                if (p.placa != k) continue;
                if (shown++ == 6) {
                    b.append("\n  … y ").append(n - 6).append(" más");
                    break;
                }
                b.append("\n  · ").append(p.nombre);
            }
        }
        return b.toString();
    }

    private boolean autoGuardar;     // prueba de la compilacion: guarda sin preguntar

    private void confirmaZipGeneral(final String nombre, final ZipGeneral z) {
        if (autoGuardar) {
            autoGuardar = false;
            guardaZipGeneral(z);
            return;
        }
        String m = resumenZip(z) + saltadosTexto(z)
                + (z.ignorados == 1 ? "\n\nOtro archivo no es un programa y se ignora." : "")
                + (z.ignorados > 1 ? "\n\nOtros " + z.ignorados + " archivos no son programas y se ignoran." : "")
                + "\n\nSi en una placa ya hay un programa con el mismo nombre, se reemplaza."
                + (z.cuantos(PLACA_E32) > 0 ? " Los de la ESP32-32E se mandan a la memoria del maestro al enlazarlo." : "");
        dialog().setTitle(nombre + " · " + z.progs.size() + (z.progs.size() == 1 ? " programa" : " programas"))
                .setMessage(m)
                .setPositiveButton("GUARDAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        guardaZipGeneral(z);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void guardaZipGeneral(final ZipGeneral z) {
        int ok = 0;
        List<String> fallos = new ArrayList<>();
        java.util.Set<String> pend = new java.util.HashSet<>(getPreferences(MODE_PRIVATE).getStringSet(PREF_E32_PEND, new java.util.HashSet<String>()));
        for (ZipGeneral.Prog p : z.progs) {
            ProgramStore t = p.placa == ZipGeneral.TODAS ? general : tiendas[p.placa];
            try {
                t.saveOwn(p.nombre, p.codigo);
                ok++;
                if (p.placa == PLACA_E32) pend.add(p.nombre);
            } catch (IOException e) {
                fallos.add(p.ruta + ": " + e.getMessage());
            }
        }
        getPreferences(MODE_PRIVATE).edit().putStringSet(PREF_E32_PEND, pend).apply();
        refreshPrograms();
        refreshBoard();
        StringBuilder b = new StringBuilder();
        for (int k = 0; k <= ZipGeneral.TODAS; k++) {
            int n = z.cuantos(k);
            if (n > 0) b.append(DESTINO[k]).append(": ").append(n).append("\n");
        }
        for (String f : fallos) b.append("✗ ").append(f).append("\n");
        int e32 = z.cuantos(PLACA_E32);
        if (e32 > 0) {
            b.append(ble.isMaster() ? "\nMandando los de la ESP32-32E a su memoria..."
                    : "\nLos de la ESP32-32E se mandarán a su memoria en cuanto la enlaces.");
        }
        AlertDialog.Builder d = dialog().setTitle("Guardados " + ok + (ok == 1 ? " programa" : " programas"))
                .setMessage(b.toString().trim())
                .setPositiveButton("OK", null);
        if (e32 > 0 && !ble.isMaster()) {
            d.setNeutralButton("ENLAZAR LA 32E", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface di, int w) {
                    enlazaYVuelve(PLACA_E32);
                }
            });
        }
        d.show();
        mandaPendientesMaestro();
    }

    private int pendientesMaestro() {
        return getPreferences(MODE_PRIVATE).getStringSet(PREF_E32_PEND, new java.util.HashSet<String>()).size();
    }

    /** Si la ESP32-32E esta enlazada y hay .pce sin mandar: a la memoria (SD o interna) del maestro. */
    private void mandaPendientesMaestro() {
        if (ble == null || !ble.isMaster() || !ble.knowsRemote() || ble.getBusyText() != null) return;
        java.util.Set<String> pend = getPreferences(MODE_PRIVATE).getStringSet(PREF_E32_PEND, new java.util.HashSet<String>());
        if (pend.isEmpty()) return;
        List<String> names = new ArrayList<>(), codes = new ArrayList<>();
        for (String n : pend) {
            try {
                String c = tiendas[PLACA_E32].read(n);
                names.add(n);
                codes.add(c);
            } catch (IOException e) {
                // ya no esta: se olvida
            }
        }
        getPreferences(MODE_PRIVATE).edit().remove(PREF_E32_PEND).apply();
        if (names.isEmpty()) return;
        int n = ble.copyToMasterSd(names, codes);
        if (n == 0) {     // ocupada: se queda pendiente
            getPreferences(MODE_PRIVATE).edit().putStringSet(PREF_E32_PEND, new java.util.HashSet<>(pend)).apply();
            return;
        }
        toast("Mandando " + n + (n == 1 ? " programa" : " programas") + " a la memoria de la ESP32-32E");
    }

    /** ESP32-C6: el osciloscopio ¿en su pantalla y en el móvil a la vez, o solo en el móvil? */
    private void askScopeWhere() {
        dialog().setTitle("Osciloscopio")
                .setItems(new CharSequence[]{"En la pantalla de la ESP32-C6 y en el móvil a la vez", "Solo en el móvil"},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                if (which == 0) {
                                    if (!ble.hasScreen()) {
                                        if (!ble.isReady()) {
                                            requireLink();
                                            return;
                                        }
                                        toast("La placa enlazada no tiene pantalla: enlaza tu ESP32-C6");
                                        return;
                                    }
                                    scopeMirror = true;
                                    showScreen(SCREEN_SCOPE_LCD);
                                } else {
                                    scopeMirror = false;
                                    showScreen(SCREEN_SCOPE);
                                }
                            }
                        })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    // ------------------------------------------------------------------
    //  Utilidades
    // ------------------------------------------------------------------
    // ---- ejemplos incluidos en la app (assets/ejemplos/*.cpp) ----
    private void showExamples() {
        final List<String> files = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        try {
            String[] list = getAssets().list("ejemplos");
            if (list != null) {
                java.util.Arrays.sort(list);
                for (String f : list) {
                    if (!f.endsWith(".cpp")) continue;
                    String code = readAsset("ejemplos/" + f);
                    if (code == null) continue;
                    String name = f.substring(0, f.length() - 4);
                    String first = code.split("\n", 2)[0].trim();
                    String title = first.startsWith("//") ? first.substring(2).trim() : name;
                    files.add(f);
                    titles.add(name.replace('_', ' ') + "\n" + title);
                }
            }
        } catch (IOException e) {
            // sin ejemplos: se usa la plantilla
        }
        if (files.isEmpty()) {
            applyExample("Parpadeo", TEMPLATE);
            return;
        }
        dialog().setTitle("Ejemplos")
                .setItems(titles.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String f = files.get(which);
                        String code = readAsset("ejemplos/" + f);
                        if (code != null) applyExample(f.substring(0, f.length() - 4).replace('_', ' '), code);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void applyExample(final String name, final String code) {
        if (codeEdit.length() == 0) {
            codeEdit.setText(code);
            nameEdit.setText(name);
            return;
        }
        dialog().setTitle("Ejemplo: " + name)
                .setMessage("Se reemplazará el código actual por este ejemplo. ¿Continuar?")
                .setPositiveButton("REEMPLAZAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        codeEdit.setText(code);
                        nameEdit.setText(name);
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private String readAsset(String path) {
        try (InputStream in = getAssets().open(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, R.style.DialogTheme);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
    }

    // ------------------------------------------------------------------
    //  Adaptadores
    // ------------------------------------------------------------------
    private class ProgramAdapter extends BaseAdapter {
        private final DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);

        @Override
        public int getCount() {
            return programs.size();
        }

        @Override
        public Object getItem(int position) {
            return programs.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : getLayoutInflater().inflate(R.layout.item_program, parent, false);
            ProgramStore.Program p = programs.get(position);
            ((TextView) v.findViewById(R.id.itemName)).setText(p.name);
            ((TextView) v.findViewById(R.id.itemInfo)).setText(formatSize(p.size) + "  ·  " + df.format(new Date(p.modified))
                    + (p.general ? "  ·  todas las placas" : ""));
            TextView badge = v.findViewById(R.id.itemBadge);
            String badgeText = null;
            if (ble.isReady() && EspLink.wireName(p.name).equals(ble.getRemoteProgram())) {
                switch (ble.getRemoteState()) {
                    case "RUN":
                        badgeText = "EN EJECUCIÓN";
                        break;
                    case "ERR":
                        badgeText = "ERROR";
                        break;
                    case "STOP":
                        badgeText = "DETENIDO";
                        break;
                    case "FIN":
                        badgeText = "TERMINADO";
                        break;
                    default:
                        break;
                }
            }
            badge.setVisibility(badgeText == null ? View.GONE : View.VISIBLE);
            if (badgeText != null) badge.setText(badgeText);
            return v;
        }
    }
}
