// =====================================================================
//  X-RTbox MAESTRO: ELEGOO / LCDWIKI ESP32-32E de 2,8" (E32R28T)
//
//  - Guarda los programas en la tarjeta microSD (/xrtbox/programas) y los
//    manda al ESCLAVO elegido: por cable (UART en IO27 -> RX del esclavo,
//    IO35 <- TX del esclavo, GND con GND) o por Bluetooth; o los ejecuta el
//    propio maestro.
//  - Se maneja con su pantalla tactil, sin movil (el movil sigue sirviendo).
//
//  Se incluye desde XRTboxESP32.ino (solo en el firmware de esta placa), despues
//  del protocolo; por eso aqui todo esta definido en orden.
// =====================================================================
#pragma once
#include <vector>
#include <string>
#include <algorithm>

// ---------------- colores (RGB565) ----------------
static const uint16_t MC_NEON = 0xB13F, MC_DARK = 0x1003, MC_SEL = 0x500C, MC_GREEN = 0x3FE2, MC_RED = 0xF8A2,
                      MC_WHITE = 0xFFFF, MC_GRAY = 0x8410, MC_DIM = 0x4208, MC_AMBER = 0xFD20, MC_BAR = 0x1082;

// =====================================================================
//  Tactil resistivo XPT2046 (bus propio: CLK 25, DIN 32, DOUT 39, CS 33, IRQ 36)
// =====================================================================
struct TCal { float ax, bx, ay, by; uint8_t swap, flip, ok, pad; };
static TCal tcal = {0, 0, 0, 0, 0, 0, 0, 0};

static void tpInit() {
  pinMode(TP_CLK, OUTPUT);
  pinMode(TP_DIN, OUTPUT);
  pinMode(TP_CS, OUTPUT);
  pinMode(TP_DOUT, INPUT);
  pinMode(TP_IRQ, INPUT);
  digitalWrite(TP_CS, HIGH);
  digitalWrite(TP_CLK, LOW);
}

static uint16_t tpXfer(uint8_t cmd) {   // orden de 8 bits y lectura de 12 bits
  for (int i = 7; i >= 0; i--) {
    digitalWrite(TP_DIN, (cmd >> i) & 1);
    delayMicroseconds(1);
    digitalWrite(TP_CLK, HIGH);
    delayMicroseconds(1);
    digitalWrite(TP_CLK, LOW);
  }
  digitalWrite(TP_DIN, LOW);
  uint16_t v = 0;
  for (int i = 0; i < 16; i++) {
    delayMicroseconds(1);
    digitalWrite(TP_CLK, HIGH);
    delayMicroseconds(1);
    v = (uint16_t)((v << 1) | (digitalRead(TP_DOUT) ? 1 : 0));
    digitalWrite(TP_CLK, LOW);
  }
  return (uint16_t)((v >> 3) & 0x0FFF);
}

// Lectura en bruto (0..4095); false si no se esta tocando
static bool tpRaw(int& rx, int& ry) {
  digitalWrite(TP_CS, LOW);
  int z1 = tpXfer(0xB1), z2 = tpXfer(0xC1);
  int xs[5], ys[5];
  for (int i = 0; i < 5; i++) {
    xs[i] = tpXfer(0xD1);
    ys[i] = tpXfer(0x91);
  }
  tpXfer(0x90);   // a reposo, con la interrupcion de toque activa
  digitalWrite(TP_CS, HIGH);
  int z = z1 + 4095 - z2;
  if (z1 < 60 || z < 300 || z > 4000) return false;
  std::sort(xs, xs + 5);
  std::sort(ys, ys + 5);
  if (xs[3] - xs[1] > 120 || ys[3] - ys[1] > 120) return false;   // lectura inestable
  rx = xs[2];
  ry = ys[2];
  return rx > 50 && rx < 4050 && ry > 50 && ry < 4050;
}

// Coordenadas de pantalla (vertical, 240x320)
static bool tpRead(int& x, int& y) {
  int rx, ry;
  if (!tpRaw(rx, ry)) return false;
  if (!tcal.ok) {
    x = rx * LCD_W / 4096;
    y = ry * LCD_H / 4096;
  } else {
    float a = tcal.swap ? ry : rx, b = tcal.swap ? rx : ry;
    x = (int)lroundf(tcal.ax * a + tcal.bx);
    y = (int)lroundf(tcal.ay * b + tcal.by);
    if ((bool)tcal.flip != lcdFlip) {   // se giro la pantalla despues de calibrar
      x = LCD_W - 1 - x;
      y = LCD_H - 1 - y;
    }
  }
  x = x < 0 ? 0 : (x >= LCD_W ? LCD_W - 1 : x);
  y = y < 0 ? 0 : (y >= LCD_H ? LCD_H - 1 : y);
  return true;
}

// =====================================================================
//  Ajustes guardados (calibracion, pantalla, esclavo elegido)
// =====================================================================
enum { MT_LOCAL = 0, MT_CABLE = 1, MT_BLE = 2 };
static int mTarget = MT_LOCAL;
static String mBleAddr;                // esclavo por Bluetooth elegido
static uint8_t mBleType = 0;
static String mBleName;

static void mSaveSettings() {
  Preferences pr;
  if (!pr.begin("xrtbox", false)) return;
  pr.putBytes("tcal", &tcal, sizeof tcal);
  pr.putBool("flip", lcdFlip);
  pr.putBool("inv", lcdInvert);
  pr.putInt("mtgt", mTarget);
  pr.putString("mble", mBleAddr);
  pr.putUChar("mblet", mBleType);
  pr.putString("mblen", mBleName);
  pr.end();
}

static void mLoadSettings() {
  Preferences pr;
  if (!pr.begin("xrtbox", true)) return;
  if (pr.getBytesLength("tcal") == sizeof tcal) pr.getBytes("tcal", &tcal, sizeof tcal);
  lcdFlip = pr.getBool("flip", false);
  lcdInvert = pr.getBool("inv", LCD_INVERT_DEF);
  mTarget = pr.getInt("mtgt", MT_LOCAL);
  mBleAddr = pr.getString("mble", "");
  mBleType = pr.getUChar("mblet", 0);
  mBleName = pr.getString("mblen", "");
  pr.end();
  if (mTarget == MT_BLE && mBleAddr.length() == 0) mTarget = MT_LOCAL;
}

// =====================================================================
//  Biblioteca de programas: en la tarjeta SD (/xrtbox/programas y la raiz) o, sin tarjeta,
//  en la memoria interna (LittleFS, /programas: unos 800 KB, sitio para mas de 100 programas)
// =====================================================================
static const char* LIB_DIR = "/xrtbox/programas";
static const char* LIB_DIR_INT = "/programas";
static fs::FS& mLibFs() { return sdMounted.load() ? (fs::FS&)SD : (fs::FS&)LittleFS; }
static const char* mLibDir() { return sdMounted.load() ? LIB_DIR : LIB_DIR_INT; }
static const char* mLibWhere() { return sdMounted.load() ? "la SD" : "la memoria"; }
static std::vector<std::string> mProgs;     // rutas completas
static std::atomic<bool> mLibChanged(true);

static bool mIsProgName(const char* n) {
  size_t l = strlen(n);
  if (l < 3 || n[0] == '.') return false;
  const char* e = strrchr(n, '.');
  if (!e) return false;
  return strcasecmp(e, ".cpp") == 0 || strcasecmp(e, ".ino") == 0 || strcasecmp(e, ".c") == 0;
}

static std::string mBaseName(const std::string& path) {
  size_t k = path.rfind('/');
  return k == std::string::npos ? path : path.substr(k + 1);
}

static void mScanDir(fs::FS& fsys, const char* dir, std::vector<std::string>& out) {
  File d = fsys.open(dir);
  if (!d || !d.isDirectory()) return;
  File f = d.openNextFile();
  while (f && out.size() < 120) {
    if (!f.isDirectory() && mIsProgName(f.name())) {
      std::string p = dir;
      if (p.empty() || p.back() != '/') p += '/';
      p += mBaseName(f.name());
      out.push_back(p);
    }
    f = d.openNextFile();
  }
}

// La lista que se ve (y de la que se carga) es de un sitio: la memoria interna o la tarjeta SD
enum { SRC_MEM = 0, SRC_SD = 1 };
static int mSrc = SRC_MEM;
static fs::FS& mSrcFs(int src) { return src == SRC_SD ? (fs::FS&)SD : (fs::FS&)LittleFS; }
static void mScanSrc(int src, std::vector<std::string>& v) {
  if (src == SRC_SD) {
    if (!sdMounted.load()) return;
    mScanDir(SD, LIB_DIR, v);
    mScanDir(SD, "/", v);
  } else {
    mScanDir(LittleFS, LIB_DIR_INT, v);   // en la raiz de la memoria esta el programa guardado: no se lista
  }
}

static void mScanLib(std::vector<std::string>& v) {
  if (sdMounted.load()) {
    mScanDir(SD, LIB_DIR, v);
    mScanDir(SD, "/", v);
  } else {
    mScanDir(LittleFS, LIB_DIR_INT, v);   // en la raiz de la memoria esta el programa guardado: no se lista
  }
}

static void mScanSd() {   // la lista del sitio elegido
  mProgs.clear();
  if (mSrc == SRC_SD && !sdMounted.load()) mSrc = SRC_MEM;
  mScanSrc(mSrc, mProgs);
  std::sort(mProgs.begin(), mProgs.end(), [](const std::string& a, const std::string& b) {
    return strcasecmp(mBaseName(a).c_str(), mBaseName(b).c_str()) < 0;
  });
}

static std::string mSafeName(const std::string& n) {
  std::string o;
  for (char c : n) o += (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' || (unsigned char)c < 32) ? '_' : c;
  while (!o.empty() && (o.back() == ' ' || o.back() == '.')) o.pop_back();
  if (o.empty()) o = "programa";
  if (o.size() > 60) o.resize(60);
  if (!mIsProgName(o.c_str())) o += ".cpp";
  return o;
}

static void mLibSave(const std::string& name, const std::string& code) {
  fs::FS& fsys = mLibFs();
  fsys.mkdir(mLibDir());
  std::string path = std::string(mLibDir()) + "/" + mSafeName(name);
  File f = fsys.open(path.c_str(), FILE_WRITE);
  if (!f) { sendCtl('!', "No se pudo escribir en %s del maestro", mLibWhere()); return; }
  size_t w = f.write((const uint8_t*)code.data(), code.size());
  f.close();
  if (w != code.size()) {
    fsys.remove(path.c_str());
    sendCtl('!', "%s del maestro esta llena", sdMounted.load() ? "La SD" : "La memoria");
    return;
  }
  mLibChanged.store(true);
  sendCtl('K', "Guardado en %s del maestro: %s", mLibWhere(), mSafeName(name).c_str());
}

// Lista para la app: x l<cuantos>|<KB libres>|<KB totales>|<sd 0/1> y una x p<nombre>|<bytes> por programa
static void mLibList() {
  std::vector<std::string> v;
  mScanLib(v);
  bool sd = sdMounted.load();
  uint64_t tot = sd ? SD.totalBytes() : LittleFS.totalBytes(), used = sd ? SD.usedBytes() : LittleFS.usedBytes();
  if (used > tot) used = tot;
  sendCtl('x', "l%u|%u|%u|%d", (unsigned)v.size(), (unsigned)((tot - used) / 1024), (unsigned)(tot / 1024), sd ? 1 : 0);
  fs::FS& fsys = mLibFs();
  for (auto& p : v) {
    File f = fsys.open(p.c_str(), FILE_READ);
    unsigned sz = f ? (unsigned)f.size() : 0;
    if (f) f.close();
    sendCtl('x', "p%s|%u", mBaseName(p).c_str(), sz);
    vTaskDelay(pdMS_TO_TICKS(8));   // que quepan en la cola de mensajes
  }
}

static void mLibDelete(const std::string& name) {
  std::string n = mBaseName(name);
  std::string p1 = std::string(mLibDir()) + "/" + n, p2 = "/" + n;
  bool ok = mLibFs().remove(p1.c_str()) || (sdMounted.load() && SD.remove(p2.c_str()));
  mLibChanged.store(true);
  if (ok) sendCtl('K', "Borrado de %s del maestro: %s", mLibWhere(), n.c_str());
  else sendCtl('!', "No esta en %s del maestro: %s", mLibWhere(), n.c_str());
  mLibList();
}

static bool mSdMount() {
  if (sdMounted.load()) {
    if (mediaLoc == 1) lcdStopVideoSync();   // el video de la SD se cierra antes de desmontarla
    SD.end();
    sdMounted.store(false);
  }
  pinMode(SD_CS, OUTPUT);
  digitalWrite(SD_CS, HIGH);
  SPI.begin(SD_SCK, SD_MISO, SD_MOSI, SD_CS);
  if (!SD.begin(SD_CS, SPI, 20000000, "/sd", 3)) {   // 3 archivos abiertos a la vez (cada uno reserva su bufer)
    mediaUseMem();
    return false;
  }
  SD.mkdir("/xrtbox");
  SD.mkdir(LIB_DIR);
  sdMounted.store(true);
  // foto y video: del sitio elegido la ultima vez (al principio, la SD)
  Preferences pr;
  uint8_t loc = 1;
  if (pr.begin("xrtbox", true)) {
    loc = pr.getUChar("mloc", 1);
    pr.end();
  }
  if (loc) mediaUseSd();
  else mediaUseMem();
  return true;
}

// =====================================================================
//  Consola: lo que escribe el esclavo (o el propio maestro)
// =====================================================================
static const int CON_LINES = 30, CON_COLS = 40;
static char mCon[CON_LINES][CON_COLS + 1];
static int mConHead = 0, mConN = 0, mConCol = 0;
static portMUX_TYPE mConMux = portMUX_INITIALIZER_UNLOCKED;
static std::atomic<bool> mConDirty(false);
static std::atomic<uint32_t> mConSeq(0);   // cambia con cada cosa nueva en la consola (el movil la pide entonces)

static void mConNewLine() {
  mConHead = (mConHead + 1) % CON_LINES;
  if (mConN < CON_LINES) mConN++;
  mCon[(mConHead + CON_LINES - 1) % CON_LINES][0] = 0;
  mConCol = 0;
}

static void mConsole(const char* s, size_t n) {
  portENTER_CRITICAL(&mConMux);
  if (mConN == 0) {
    mConN = 1;
    mConHead = 1;
    mCon[0][0] = 0;
    mConCol = 0;
  }
  for (size_t i = 0; i < n; i++) {
    char c = s[i];
    if (c == '\r') continue;
    if (c == '\n') {
      mConNewLine();
      continue;
    }
    if ((unsigned char)c < 32) c = ' ';
    if (mConCol >= CON_COLS) mConNewLine();
    char* l = mCon[(mConHead + CON_LINES - 1) % CON_LINES];
    l[mConCol++] = c;
    l[mConCol] = 0;
  }
  portEXIT_CRITICAL(&mConMux);
  mConDirty.store(true);
  mConSeq.fetch_add(1);
}

static void mConClear() {
  portENTER_CRITICAL(&mConMux);
  mConHead = mConN = mConCol = 0;
  portEXIT_CRITICAL(&mConMux);
  mConDirty.store(true);
  mConSeq.fetch_add(1);
}

static void linkWrite(const char* s, size_t n) {   // salida de los programas del propio maestro
  if (mTarget == MT_LOCAL) mConsole(s, n);
}

// =====================================================================
//  Enlace con el esclavo
// =====================================================================
static char mSlaveSt[64] = "";        // estado (de la trama T): "RUN|Blink"
static char mSlaveBoard[40] = "";
static uint32_t mLastRx = 0;          // ultimo mensaje del esclavo
static char mMsg[80] = "";            // ultimo aviso (abajo en la pantalla, dos lineas)
static uint16_t mMsgCol = MC_GRAY;
static uint32_t mMsgT = 0;
static std::atomic<bool> mUiNeed(true);
static volatile bool mCableAck = false;
static volatile char mCableAckType = 0;

// Vigilancia: la tarea del maestro apunta cuando da una vuelta (y en los envios largos).
// Si se queda 20 s parada (p. ej. esperando al Bluetooth del esclavo), loop() reinicia la placa.
static std::atomic<uint32_t> mBeat(0);
static const char* volatile mDoing = "";
static void mAlive(const char* what) {
  mBeat.store(millis() | 1u);
  mDoing = what;
}
// La tarea del enlace (Bluetooth y cable) apunta lo mismo: si una espera de la libreria Bluetooth
// no vuelve, la pantalla y el tactil siguen funcionando y se avisa (sin reiniciar).
static std::atomic<uint32_t> mWorkBeat(0);
static const char* volatile mWorkDoing = "";
static std::atomic<bool> mWorking(false);
static std::atomic<bool> mWorkStuck(false);
static void mWorkAlive(const char* what) {
  mWorkBeat.store(millis() | 1u);
  mWorkDoing = what;
}

static portMUX_TYPE mMsgMux = portMUX_INITIALIZER_UNLOCKED;   // mMsg y mBusyTxt (las escriben dos tareas)
static uint32_t mMsgDur = 8000;

static void mSetMsgV(uint32_t dur, uint16_t col, const char* fmt, va_list ap) {
  char t[sizeof mMsg];
  vsnprintf(t, sizeof t, fmt, ap);
  portENTER_CRITICAL(&mMsgMux);
  memcpy(mMsg, t, sizeof mMsg);
  mMsgCol = col;
  mMsgT = millis();
  mMsgDur = dur;
  portEXIT_CRITICAL(&mMsgMux);
  mUiNeed.store(true);
}

static void mSetMsg(uint16_t col, const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  mSetMsgV(8000, col, fmt, ap);
  va_end(ap);
}

static void mSetMsgLong(uint16_t col, const char* fmt, ...) {   // aviso que se queda 30 s
  va_list ap;
  va_start(ap, fmt);
  mSetMsgV(30000, col, fmt, ap);
  va_end(ap);
}

static void mSlaveMsg(const char* t, size_t n) {   // trama de texto del esclavo
  if (n == 0) return;
  mLastRx = millis();
  std::string s(t + 1, n - 1);
  switch (t[0]) {
    case 'A':
      if (n > 1) {
        mCableAckType = t[1];
        mCableAck = true;
      }
      break;
    case 'T': {   // estado|programa|memoria|firmware|placa|...
      size_t a = s.find('|'), b = a == std::string::npos ? a : s.find('|', a + 1);
      std::string st = s.substr(0, a), pr = a == std::string::npos ? "" : s.substr(a + 1, b == std::string::npos ? std::string::npos : b - a - 1);
      snprintf(mSlaveSt, sizeof mSlaveSt, "%s|%s", st.c_str(), pr.c_str());
      size_t c = b == std::string::npos ? b : s.find('|', b + 1);
      size_t d = c == std::string::npos ? c : s.find('|', c + 1);
      size_t e = d == std::string::npos ? d : s.find('|', d + 1);
      if (d != std::string::npos) snprintf(mSlaveBoard, sizeof mSlaveBoard, "%s", s.substr(d + 1, e == std::string::npos ? std::string::npos : e - d - 1).c_str());
      mUiNeed.store(true);
      break;
    }
    case 'K': mSetMsg(MC_GREEN, "%s", s.c_str()); break;
    case '!': mSetMsg(MC_RED, "%s", s.c_str()); break;
    case 'L': mConsole(s.data(), s.size()); break;   // consola (por Bluetooth)
    default: break;
  }
}

// ---- por cable: UART en IO35 (RX) e IO27 (TX) ----
static void mCableOpen() {
  if (masterCableOn.load()) return;
  pinMode(E32_SPI_CS, OUTPUT);
  Serial1.setRxBufferSize(4096);
  Serial1.setTxBufferSize(1024);
  Serial1.begin(linkBaud, SERIAL_8N1, E32_EXP, E32_SPI_CS);
  masterCableOn.store(true);
}

static void mCableClose() {
  if (!masterCableOn.load()) return;
  Serial1.end();
  masterCableOn.store(false);
}

static void mCablePoll() {
  if (!masterCableOn.load()) return;
  static char line[260];
  static size_t ll = 0;
  static bool inF = false;
  char raw[128];
  size_t rn = 0;
  int budget = 4096;
  while (budget-- > 0 && Serial1.available() > 0) {
    int c = Serial1.read();
    if (c < 0) break;
    if (inF) {
      if (c == '\n') {
        inF = false;
        line[ll] = 0;
        mSlaveMsg(line, ll);
        ll = 0;
      } else if (c == 0x1E) {
        ll = 0;
      } else if (c != '\r' && ll < sizeof(line) - 1) {
        line[ll++] = (char)c;
      }
    } else if (c == 0x1E) {
      inF = true;
      ll = 0;
    } else {   // la salida del programa del esclavo va tal cual
      raw[rn++] = (char)c;
      if (rn == sizeof raw) {
        mConsole(raw, rn);
        rn = 0;
      }
    }
  }
  if (rn) mConsole(raw, rn);
}

static void mCableFrame(char type, const uint8_t* d, size_t n) {
  static char out[1200];
  out[0] = 0x1E;
  out[1] = type;
  size_t t = n ? b64encode(d, n, out + 2) : 0;
  out[2 + t] = '\n';
  Serial1.write((const uint8_t*)out, t + 3);
}

static bool mCableSend(char type, const uint8_t* d, size_t n) {   // con acuse de recibo
  for (int att = 0; att < 3; att++) {
    mWorkAlive("enviando por el cable");
    mCableAck = false;
    mCableFrame(type, d, n);
    uint32_t t0 = millis();
    while (millis() - t0 < 700) {
      mCablePoll();
      if (mCableAck && mCableAckType == type) return true;
      vTaskDelay(pdMS_TO_TICKS(2));
    }
  }
  return false;
}

// ---- por Bluetooth: el maestro es cliente del servicio X-RTbox del esclavo ----
struct MNote { uint16_t n; char d[246]; };
static QueueHandle_t mNoteQ = nullptr;
struct MRemote { uint8_t act; int8_t src; char name[64]; };   // orden del movil para la tarea del maestro
static QueueHandle_t mRemoteQ = nullptr;
static BLEClient* mCli = nullptr;
static BLERemoteCharacteristic* mRxCh = nullptr;
static std::atomic<bool> mBleUp(false);
static uint16_t mBleMtu = 23;
struct MFound { String name, addr; uint8_t type; int rssi; };
static std::vector<MFound> mFound;

class MCliCB : public BLEClientCallbacks {
  void onConnect(BLEClient* c) override { (void)c; }
  void onDisconnect(BLEClient* c) override {
    (void)c;
    mBleUp.store(false);
  }
};
static MCliCB mCliCb;

static void mNotify(BLERemoteCharacteristic* ch, uint8_t* d, size_t n, bool isNotify) {
  (void)ch;
  (void)isNotify;
  MNote m;
  m.n = (uint16_t)(n > sizeof(m.d) ? sizeof(m.d) : n);
  memcpy(m.d, d, m.n);
  if (mNoteQ) xQueueSend(mNoteQ, &m, 0);
}

static void mBleDisconnect() {
  if (mCli && mCli->isConnected()) mCli->disconnect();
  mBleUp.store(false);
  mRxCh = nullptr;
}

static bool mBleRamOk(const char* what);
static bool mBleConnect() {
  if (!bleStackUp) {
    mSetMsg(MC_RED, "El Bluetooth no arranco (modo seguro)");
    return false;
  }
  mBleDisconnect();
  if (mBleAddr.length() == 0) return false;
  if (!mBleRamOk("conectar")) return false;
  if (!mCli) {
    mCli = BLEDevice::createClient();
    mCli->setClientCallbacks(&mCliCb);
  }
  BLEAddress addr(mBleAddr, mBleType);
  mWorkAlive("conectando por Bluetooth");
  if (!mCli->connect(addr, mBleType, 10000)) {
    // Si la conexion no llega a tiempo, la libreria se queda con su semaforo cogido y el siguiente
    // intento con el mismo cliente esperaria para siempre: la proxima vez, un cliente nuevo.
    delete mCli;
    mCli = nullptr;
    return false;
  }
  mCli->setMTU(247);
  BLERemoteService* svc = mCli->getService(BLEUUID(SERVICE_UUID));
  if (!svc) {
    mCli->disconnect();
    return false;
  }
  BLERemoteCharacteristic* rx = svc->getCharacteristic(BLEUUID(RX_UUID));
  BLERemoteCharacteristic* tx = svc->getCharacteristic(BLEUUID(TX_UUID));
  if (!rx || !tx) {
    mCli->disconnect();
    return false;
  }
  if (tx->canNotify()) tx->registerForNotify(mNotify);
  mRxCh = rx;
  mBleMtu = mCli->getMTU();
  if (mBleMtu < 23) mBleMtu = 23;
  mBleUp.store(true);
  return true;
}

static bool mBleSend(char type, const uint8_t* d, size_t n) {
  if (!mBleUp.load() || !mRxCh || !mCli || !mCli->isConnected()) return false;
  mWorkAlive("enviando por Bluetooth");
  static uint8_t buf[520];
  if (n + 1 > sizeof buf) return false;
  buf[0] = (uint8_t)type;
  if (n) memcpy(buf + 1, d, n);
  return mRxCh->writeValue(buf, n + 1, true);
}

// Busqueda: sin avisador, la libreria guarda en la RAM CADA aparato que oye (moviles, relojes, la
// tele, los auriculares del vecino...) hasta que acaba: en una casa con muchos se comia la memoria del
// maestro y se reiniciaba ("le falto memoria"). Ahora se le pide que no guarde nada y aqui se apuntan
// solo los X-RTbox (como mucho 4). Y escucha la mitad del tiempo, que gasta menos corriente.
struct MSeen { char name[24]; char addr[18]; uint8_t type; int8_t rssi; };
static MSeen mSeen[4];
static volatile int mSeenN = 0;
static portMUX_TYPE mSeenMux = portMUX_INITIALIZER_UNLOCKED;
static BLEUUID* mWantUuid = nullptr;

class MScanCB : public BLEAdvertisedDeviceCallbacks {
  void onResult(BLEAdvertisedDevice d) override {
    bool named = d.haveName() && d.getName().startsWith("X-RTbox");
    bool ours = named || (mWantUuid && d.haveServiceUUID() && d.isAdvertisingService(*mWantUuid));
    if (!ours) return;
    MSeen e;
    String a = d.getAddress().toString();
    snprintf(e.addr, sizeof e.addr, "%s", a.c_str());
    snprintf(e.name, sizeof e.name, "%s", d.haveName() ? d.getName().c_str() : a.c_str());
    e.type = (uint8_t)d.getAddressType();
    e.rssi = (int8_t)d.getRSSI();
    portENTER_CRITICAL(&mSeenMux);
    int i = 0;
    while (i < mSeenN && strcmp(mSeen[i].addr, e.addr)) i++;
    if (i < mSeenN) {
      mSeen[i].rssi = e.rssi;
      if (named) memcpy(mSeen[i].name, e.name, sizeof e.name);   // el nombre llega en la respuesta al escaneo
    } else if (mSeenN < 4) {
      mSeen[mSeenN] = e;
      mSeenN = mSeenN + 1;
    }
    portEXIT_CRITICAL(&mSeenMux);
  }
};
static MScanCB mScanCb;

// Antes de buscar o conectar: si queda muy poca RAM se avisa en vez de arriesgarse a caer
static bool mBleRamOk(const char* what) {
  size_t fr = ESP.getFreeHeap(), big = heap_caps_get_largest_free_block(MALLOC_CAP_8BIT);
  if (fr >= 24000 && big >= 8000) return true;
  mSetMsgLong(MC_RED, "Poca RAM para %s (%uK libre): reinicia el maestro", what, (unsigned)(fr / 1024));
  return false;
}

static void mBleScan() {
  if (!bleStackUp) {
    mSetMsg(MC_RED, "El Bluetooth no arranco (modo seguro): reinicia la placa");
    return;
  }
  mFound.clear();
  if (!mBleRamOk("buscar")) return;
  if (!mWantUuid) mWantUuid = new BLEUUID(SERVICE_UUID);
  portENTER_CRITICAL(&mSeenMux);
  mSeenN = 0;
  portEXIT_CRITICAL(&mSeenMux);
  BLEScan* sc = BLEDevice::getScan();
  sc->setAdvertisedDeviceCallbacks(&mScanCb, true);   // true: la libreria no guarda los resultados
  sc->setActiveScan(true);   // pide la respuesta al escaneo (ahi va el nombre)
  sc->setInterval(160);      // cada 100 ms...
  sc->setWindow(80);         // ...escucha 50 ms
  mWorkAlive("buscando por Bluetooth");
  sc->start(4, false);
  sc->clearResults();
  MSeen got[4];
  int n;
  portENTER_CRITICAL(&mSeenMux);
  n = mSeenN;
  memcpy(got, mSeen, sizeof got);
  portEXIT_CRITICAL(&mSeenMux);
  for (int i = 0; i < n; i++) {
    MFound f;
    f.name = got[i].name;
    f.addr = got[i].addr;
    f.type = got[i].type;
    f.rssi = got[i].rssi;
    mFound.push_back(f);
  }
  Serial.printf("[X-RTbox] Busqueda Bluetooth: %d X-RTbox (RAM libre %u)\n", n, (unsigned)ESP.getFreeHeap());
}

// ---- envio al esclavo elegido ----
static size_t mChunk() {
  if (mTarget == MT_BLE) {
    size_t c = mBleMtu > 30 ? (size_t)mBleMtu - 4 : 19;
    return c > 500 ? 500 : c;
  }
  return 180;
}

static bool mSend(char type, const uint8_t* d, size_t n) {
  if (mTarget == MT_CABLE) return mCableSend(type, d, n);
  if (mTarget == MT_BLE) return mBleSend(type, d, n);
  return false;
}

static bool mConnected() {
  if (mTarget == MT_LOCAL) return true;
  if (mTarget == MT_BLE) return mBleUp.load();
  return masterCableOn.load() && mLastRx && millis() - mLastRx < 5000;
}

static void vmRelease();
static void mOpenTarget() {
  if (mTarget != MT_LOCAL) vmRelease();   // como mando no ejecuta programas: su RAM al Bluetooth
  mCableClose();
  if (mTarget != MT_BLE) mBleDisconnect();
  mSlaveSt[0] = 0;
  mSlaveBoard[0] = 0;
  mLastRx = 0;
  if (mTarget == MT_CABLE) {
    mCableOpen();
    mCableFrame('I', nullptr, 0);
  }
}

// =====================================================================
//  Interfaz (vertical 240x320)
// =====================================================================
enum { SCR_HOME = 0, SCR_TARGET, SCR_CONSOLE, SCR_MENU, SCR_CAL, SCR_SOURCE, SCR_PICK, SCR_MEDIA };
enum {
  ACT_NONE = 0, ACT_UP, ACT_DOWN, ACT_TARGET, ACT_LOAD, ACT_STOP, ACT_MENU, ACT_BACK, ACT_SCAN, ACT_CLEAR,
  ACT_PHOTO, ACT_VIDEO, ACT_RESCAN, ACT_CAL, ACT_FLIP, ACT_INVERT, ACT_RUN, ACT_CONSOLE,
  ACT_SRC_MEM, ACT_SRC_SD, ACT_PICK_LOAD, ACT_MED_MEM, ACT_MED_SD,
  ACT_ROW0 = 100,   // fila de una lista (ACT_ROW0 + i)
  ACT_TGT_CABLE = 200, ACT_TGT_LOCAL, ACT_TGT_BLE0
};
static int mScr = SCR_HOME;
static int mSel = 0, mTop = 0;
static const int LIST_ROWS = 6, PICK_ROWS = 8;   // filas de la lista en la pantalla principal y en la de elegir
static int mListRows() { return mScr == SCR_PICK ? PICK_ROWS : LIST_ROWS; }
// lo que se ve en CARGAR DESDE (se mira al entrar: preguntar el libre de una SD grande puede tardar)
static uint32_t mFreeMemKb = 0, mFreeSdMb = 0;
static int mCountMem = 0, mCountSd = 0;
static int mCalStep = 0;
static int mCalRaw[3][2];
static UiEl mEls[UI_MAX];
static int mElN = 0;
static volatile bool mBusy = false;   // la tarea del enlace esta haciendo algo (mandar, buscar, conectar)
static char mBusyTxt[40] = "";

static void mSetBusy(const char* t) {   // desde cualquier tarea: la pantalla se rehace en la del maestro
  portENTER_CRITICAL(&mMsgMux);
  snprintf(mBusyTxt, sizeof mBusyTxt, "%s", t);
  mBusy = true;
  portEXIT_CRITICAL(&mMsgMux);
  mUiNeed.store(true);
}

static void uiAdd(uint8_t kind, int x, int y, int w, int h, uint16_t c, uint16_t c2, int scale, const char* t, uint8_t act) {
  if (mElN >= UI_MAX) return;
  UiEl& e = mEls[mElN];
  memset(&e, 0, sizeof e);
  e.kind = kind;
  e.x = (int16_t)x;
  e.y = (int16_t)y;
  e.w = (int16_t)w;
  e.h = (int16_t)h;
  e.c = c;
  e.c2 = c2;
  e.scale = (uint8_t)scale;
  snprintf(e.t, sizeof e.t, "%s", t ? t : "");
  e.act = act;
  mElN++;
}
static void uiTxt(int x, int y, int sc, uint16_t c, const char* t) { uiAdd(UI_TEXT, x, y, 0, 7 * sc, c, 0, sc, t, 0); }
static void uiBtn(int x, int y, int w, int h, const char* t, uint8_t act, uint16_t c = MC_NEON, int sc = 2) {
  uiAdd(UI_BUTTON, x, y, w, h, c, MC_DARK, sc, t, act);
}

static void uiTitle(const char* t) {
  uiAdd(UI_FILL, 0, 0, LCD_W, 26, MC_BAR, 0, 0, nullptr, 0);
  uiAdd(UI_BOX, 0, 26, LCD_W, 2, MC_NEON, 0, 0, nullptr, 0);   // raya bajo el titulo
  if (bootSafeLevel) {   // en modo seguro el titulo deja sitio al aviso
    uiTxt(6, 4, 1, MC_NEON, t);
    uiTxt(6, 15, 1, MC_AMBER, "MODO SEGURO: reiniciala para salir");
  } else {
    uiTxt(6, 6, 2, MC_NEON, t);
  }
  if (sdMounted.load()) uiTxt(LCD_W - 20, 10, 1, MC_GREEN, "SD");
  else uiTxt(LCD_W - 26, 10, 1, MC_AMBER, "MEM");
}

static void mTargetName(char* o, size_t n) {
  if (mTarget == MT_LOCAL) snprintf(o, n, "este maestro");
  else if (mTarget == MT_CABLE) snprintf(o, n, "por cable");
  else snprintf(o, n, "BT %s", mBleName.length() ? mBleName.c_str() : mBleAddr.c_str());
}

static void mStateLine(char* o, size_t n, uint16_t& col) {
  if (mWorkStuck.load()) {
    snprintf(o, n, "ENLACE BLOQUEADO");
    col = MC_RED;
    return;
  }
  if (mBusy) {
    portENTER_CRITICAL(&mMsgMux);
    snprintf(o, n, "%s", mBusyTxt);
    portEXIT_CRITICAL(&mMsgMux);
    col = MC_AMBER;
    return;
  }
  if (!mConnected()) {
    snprintf(o, n, mTarget == MT_BLE ? "SIN CONEXION BT" : "SIN RESPUESTA");
    col = MC_RED;
    return;
  }
  char st[16] = "", pr[40] = "";
  if (mTarget == MT_LOCAL) {
    static const char* names[] = {"NONE", "RUN", "STOP", "ERR", "FIN"};
    int s = progState.load();
    snprintf(st, sizeof st, "%s", names[s < 0 || s > 4 ? 0 : s]);
    getProgName(pr, sizeof pr);
  } else {
    const char* bar = strchr(mSlaveSt, '|');
    snprintf(st, sizeof st, "%.*s", bar ? (int)(bar - mSlaveSt) : (int)strlen(mSlaveSt), mSlaveSt);
    if (bar) snprintf(pr, sizeof pr, "%s", bar + 1);
  }
  if (!strcmp(st, "RUN")) { snprintf(o, n, "EJECUTA %s", pr); col = MC_GREEN; }
  else if (!strcmp(st, "STOP")) { snprintf(o, n, "PARADO %s", pr); col = MC_AMBER; }
  else if (!strcmp(st, "ERR")) { snprintf(o, n, "ERROR en %s", pr); col = MC_RED; }
  else if (!strcmp(st, "FIN")) { snprintf(o, n, "TERMINO %s", pr); col = MC_GRAY; }
  else { snprintf(o, n, mTarget == MT_LOCAL ? "LISTO" : "SIN PROGRAMA"); col = MC_WHITE; }
}

// Lista de programas (del sitio mSrc) a partir de y0, con 'rows' filas; arriba a la derecha, sitio y posicion
static void mDrawList(int y0, int rows) {
  char b[48];
  if (mProgs.empty()) {
    if (mSrc == SRC_SD) {
      uiTxt(10, y0 + 10, 2, MC_GRAY, "SD sin programas");
      uiTxt(10, y0 + 36, 1, MC_GRAY, "Copialos desde la app (MAESTRO /");
      uiTxt(10, y0 + 48, 1, MC_GRAY, "ESCLAVO) o pon archivos .ino o .cpp");
      uiTxt(10, y0 + 60, 1, MC_GRAY, "en la carpeta /xrtbox/programas.");
    } else {
      uiTxt(10, y0 + 10, 2, MC_GRAY, "Sin programas");
      uiTxt(10, y0 + 36, 1, MC_GRAY, "en la memoria interna (caben mas");
      uiTxt(10, y0 + 48, 1, MC_GRAY, "de 100). Copialos desde la app:");
      uiTxt(10, y0 + 60, 1, MC_GRAY, "MAESTRO / ESCLAVO > COPIAR MIS");
      uiTxt(10, y0 + 72, 1, MC_GRAY, "PROGRAMAS AL MAESTRO.");
    }
    snprintf(b, sizeof b, "%s 0", mSrc == SRC_SD ? "SD" : "MEM");
  } else {
    if (mSel >= (int)mProgs.size()) mSel = (int)mProgs.size() - 1;
    if (mSel < 0) mSel = 0;
    if (mSel < mTop) mTop = mSel;
    if (mSel >= mTop + rows) mTop = mSel - rows + 1;
    for (int i = 0; i < rows && mTop + i < (int)mProgs.size(); i++) {
      int k = mTop + i, y = y0 + i * 24;
      std::string nm = mBaseName(mProgs[k]);
      size_t dot = nm.rfind('.');
      if (dot != std::string::npos) nm.resize(dot);
      if (nm.size() > 18) nm.resize(18);
      if (k == mSel) {
        uiAdd(UI_FILL, 2, y, LCD_W - 4, 23, MC_SEL, 0, 0, nullptr, 0);
        uiAdd(UI_BOX, 2, y, LCD_W - 4, 23, MC_NEON, 0, 0, nullptr, 0);
      }
      uiAdd(UI_HIT, 2, y, LCD_W - 4, 23, 0, 0, 0, nullptr, (uint8_t)(ACT_ROW0 + i));   // tocar la fila la elige
      uiTxt(8, y + 5, 2, k == mSel ? MC_WHITE : 0xC618, nm.c_str());
    }
    snprintf(b, sizeof b, "%s %d/%d", mSrc == SRC_SD ? "SD" : "MEM", mSel + 1, (int)mProgs.size());
  }
  if (y0 == 64) uiTxt(LCD_W - 6 - (int)strlen(b) * 6, 32, 1, MC_GRAY, b);
  else {   // en el titulo ya pone el sitio: solo la posicion
    const char* pos = strchr(b, ' ');
    pos = pos ? pos + 1 : b;
    uiTxt(LCD_W - 34 - (int)strlen(pos) * 6, 10, 1, MC_GRAY, pos);
  }
}

// Libre y programas de cada sitio, para CARGAR DESDE
static void mMeasureSources() {
  mAlive("mirando la memoria y la SD");
  size_t tot = LittleFS.totalBytes(), used = LittleFS.usedBytes();
  mFreeMemKb = (uint32_t)((tot > used ? tot - used : 0) / 1024);
  std::vector<std::string> v;
  mScanSrc(SRC_MEM, v);
  mCountMem = (int)v.size();
  v.clear();
  if (sdMounted.load()) {
    uint64_t st = SD.totalBytes(), su = SD.usedBytes();
    mFreeSdMb = (uint32_t)((st > su ? st - su : 0) / (1024 * 1024));
    mScanSrc(SRC_SD, v);
    mCountSd = (int)v.size();
  } else {
    mFreeSdMb = 0;
    mCountSd = 0;
  }
}

// Un boton grande de CARGAR DESDE: nombre a la izquierda, libre a la derecha y cuantos programas tiene
static void mSourceButton(int y, const char* l1, const char* l2, const char* freeTxt, const char* sub, uint8_t act) {
  uiBtn(4, y, LCD_W - 8, 84, "", act);
  uiTxt(16, y + 14, 2, MC_NEON, l1);
  uiTxt(16, y + 36, 2, MC_NEON, l2);
  uiTxt(LCD_W - 16 - uiTextW(freeTxt, 2), y + 14, 2, MC_GREEN, freeTxt);
  if (strcmp(freeTxt, "NO HAY")) uiTxt(LCD_W - 16 - uiTextW("libres", 1), y + 36, 1, MC_GRAY, "libres");
  uiTxt(16, y + 62, 1, MC_GRAY, sub);
}

// VER FOTO / VER VIDEO con tarjeta: de la memoria interna o de la SD
static bool mMediaVideo = false;
static bool mMediaHave[2] = {false, false};
static void mMediaButton(int y, const char* l1, const char* l2, int loc) {
  bool have = mMediaHave[loc], none = loc == 1 && !sdMounted.load();
  const char* right = none ? "NO HAY" : have ? (mMediaVideo ? "1 VIDEO" : "1 FOTO") : "VACIA";
  uiBtn(4, y, LCD_W - 8, 84, "", loc ? ACT_MED_SD : ACT_MED_MEM);
  uiTxt(16, y + 14, 2, MC_NEON, l1);
  uiTxt(16, y + 36, 2, MC_NEON, l2);
  uiTxt(LCD_W - 16 - uiTextW(right, 2), y + 14, 2, have ? MC_GREEN : MC_GRAY, right);
  const char* sub = none ? "Pon una microSD y MENU > RELEER"
                  : have ? (mMediaVideo ? "Toca para reproducirlo" : "Toca para verla")
                         : "Mandala desde la app (ALMACEN)";
  if (loc == mediaLoc && have) sub = mMediaVideo ? "Toca para reproducirlo (el elegido)" : "Toca para verla (la elegida)";
  uiTxt(16, y + 62, 1, MC_GRAY, sub);
}

static void mBuild() {
  mElN = 0;
  char b[48];
  switch (mScr) {
    case SCR_HOME: {
      uiTitle("X-RTbox MAESTRO");
      char tn[40];
      mTargetName(tn, sizeof tn);
      snprintf(b, sizeof b, "Esclavo: %s", tn);
      uiTxt(6, 32, 1, MC_WHITE, b);
      uint16_t col;
      mStateLine(b, sizeof b, col);
      if (strlen(b) > 19) b[19] = 0;
      uiTxt(6, 44, 2, col, b);
      // lista de programas del sitio elegido (memoria o SD)
      mDrawList(64, LIST_ROWS);
      // aviso
      char msg[sizeof mMsg];
      uint32_t msgT, msgDur;
      portENTER_CRITICAL(&mMsgMux);
      memcpy(msg, mMsg, sizeof msg);
      msgT = mMsgT;
      msgDur = mMsgDur;
      portEXIT_CRITICAL(&mMsgMux);
      if (msg[0] && millis() - msgT < msgDur) {
        char l1[41], l2[41];
        snprintf(l1, sizeof l1, "%.40s", msg);
        snprintf(l2, sizeof l2, "%.40s", strlen(msg) > 40 ? msg + 40 : "");
        uiTxt(2, 212, 1, mMsgCol, l1);
        if (l2[0]) uiTxt(2, 222, 1, mMsgCol, l2);
      }
      uiBtn(4, 236, 50, 38, "\x01", ACT_UP);
      uiBtn(58, 236, 50, 38, "\x02", ACT_DOWN);
      uiBtn(112, 236, 124, 38, "ESCLAVO", ACT_TARGET);
      uiBtn(4, 278, 96, 38, "\x03" "CARGAR", ACT_LOAD, MC_GREEN);
      uiBtn(104, 278, 72, 38, "\x04PARA", ACT_STOP, MC_RED);
      uiBtn(180, 278, 56, 38, "MENU", ACT_MENU);
      break;
    }
    case SCR_TARGET: {
      uiTitle("ELEGIR ESCLAVO");
      int y = 34;
      auto row = [&](const char* t, uint8_t act, bool cur) {
        uiBtn(4, y, LCD_W - 8, 30, t, act, cur ? MC_GREEN : MC_NEON, 2);
        y += 34;
      };
      row("POR CABLE", ACT_TGT_CABLE, mTarget == MT_CABLE);
      row("ESTE MAESTRO", ACT_TGT_LOCAL, mTarget == MT_LOCAL);
      for (size_t i = 0; i < mFound.size() && i < 4; i++) {
        snprintf(b, sizeof b, "BT %.15s", mFound[i].name.c_str());
        row(b, (uint8_t)(ACT_TGT_BLE0 + i), mTarget == MT_BLE && mFound[i].addr == mBleAddr);
      }
      if (mFound.empty() && mTarget == MT_BLE) {
        snprintf(b, sizeof b, "BT %.15s", mBleName.c_str());
        row(b, ACT_NONE, true);
      }
      uiTxt(4, y + 2, 1, MC_GRAY, "Cable: IO27 (conector SPI) a RX del");
      uiTxt(4, y + 12, 1, MC_GRAY, "esclavo, IO35 (expansion) a su TX y");
      uiTxt(4, y + 22, 1, MC_GRAY, "GND con GND. 230400 baudios.");
      uiBtn(4, 278, 112, 38, mBusy ? "BUSCANDO" : "BUSCAR BT", ACT_SCAN);
      uiBtn(124, 278, 112, 38, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_CONSOLE: {
      uiTitle("CONSOLA");
      portENTER_CRITICAL(&mConMux);
      int n = mConN, h = mConHead;
      static char lines[CON_LINES][CON_COLS + 1];
      for (int i = 0; i < n; i++) memcpy(lines[i], mCon[(h - n + i + CON_LINES * 2) % CON_LINES], CON_COLS + 1);
      portEXIT_CRITICAL(&mConMux);
      int vis = 30, from = n > vis ? n - vis : 0;
      for (int i = from; i < n; i++) uiTxt(0, 30 + (i - from) * 8, 1, MC_GREEN, lines[i]);
      if (n == 0) uiTxt(4, 40, 1, MC_GRAY, "(sin salida todavia)");
      uiBtn(4, 278, 112, 38, "LIMPIAR", ACT_CLEAR);
      uiBtn(124, 278, 112, 38, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_SOURCE: {
      uiTitle("CARGAR DESDE");
      char fr[16], sub[32];
      if (mFreeMemKb >= 1024) snprintf(fr, sizeof fr, "%u.%u MB", (unsigned)(mFreeMemKb / 1024), (unsigned)(mFreeMemKb % 1024 * 10 / 1024));
      else snprintf(fr, sizeof fr, "%u KB", (unsigned)mFreeMemKb);
      snprintf(sub, sizeof sub, "%d programas", mCountMem);
      mSourceButton(36, "MEMORIA", "INTERNA", fr, sub, ACT_SRC_MEM);
      if (sdMounted.load()) {
        if (mFreeSdMb >= 1024) snprintf(fr, sizeof fr, "%u.%u GB", (unsigned)(mFreeSdMb / 1024), (unsigned)(mFreeSdMb % 1024 * 10 / 1024));
        else snprintf(fr, sizeof fr, "%u MB", (unsigned)mFreeSdMb);
        snprintf(sub, sizeof sub, "%d programas", mCountSd);
      } else {
        snprintf(fr, sizeof fr, "NO HAY");
        snprintf(sub, sizeof sub, "Pon una microSD y MENU > RELEER");
      }
      mSourceButton(132, "TARJETA", "SD", fr, sub, ACT_SRC_SD);
      uiTxt(6, 228, 1, MC_GRAY, "Elige de donde y luego el programa");
      uiBtn(4, 278, LCD_W - 8, 38, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_MEDIA: {
      uiTitle(mMediaVideo ? "VER VIDEO DE" : "VER FOTO DE");
      mMediaButton(36, "MEMORIA", "INTERNA", 0);
      mMediaButton(132, "TARJETA", "SD", 1);
      uiTxt(6, 228, 1, MC_GRAY, "Donde se guarda lo elige la app");
      uiBtn(4, 278, LCD_W - 8, 38, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_PICK: {
      uiTitle(mSrc == SRC_SD ? "TARJETA SD" : "MEMORIA");
      mDrawList(30, PICK_ROWS);
      uiBtn(4, 236, 50, 38, "\x01", ACT_UP);
      uiBtn(58, 236, 50, 38, "\x02", ACT_DOWN);
      uiBtn(112, 236, 124, 38, "\x03" "CARGAR", ACT_PICK_LOAD, MC_GREEN);
      uiBtn(4, 278, LCD_W - 8, 38, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_MENU: {
      uiTitle("MENU");
      snprintf(b, sizeof b, "RAM %uK min %uK%s", (unsigned)(ESP.getFreeHeap() / 1024), (unsigned)(ESP.getMinFreeHeap() / 1024),
               allocFails.load() ? " !" : "");
      uiTxt(LCD_W - 30 - uiTextW(b, 1), 10, 1, MC_GRAY, b);
      static const char* items[] = {"CONSOLA", "EJECUTAR OTRA VEZ", "VER FOTO", "VER VIDEO", "RELEER LA SD", "CALIBRAR TACTIL", "GIRAR 180", "INVERTIR COLORES"};
      static const uint8_t acts[] = {ACT_CONSOLE, ACT_RUN, ACT_PHOTO, ACT_VIDEO, ACT_RESCAN, ACT_CAL, ACT_FLIP, ACT_INVERT};
      for (int i = 0; i < 8; i++) uiBtn(4, 30 + i * 31, LCD_W - 8, 28, items[i], acts[i], MC_NEON, 2);
      uiBtn(4, 282, LCD_W - 8, 34, "VOLVER", ACT_BACK);
      break;
    }
    case SCR_CAL: {
      static const int tx[3] = {30, LCD_W - 30, 30}, ty[3] = {30, 30, LCD_H - 30};
      uiTxt(24, 140, 2, MC_WHITE, "Toca el centro");
      uiTxt(24, 162, 2, MC_WHITE, "de la cruz");
      snprintf(b, sizeof b, "%d de 3", mCalStep + 1);
      uiTxt(84, 190, 2, MC_GRAY, b);
      uiAdd(UI_CROSS, tx[mCalStep], ty[mCalStep], 28, 28, MC_GREEN, 0, 0, nullptr, 0);
      break;
    }
  }
  // solo se redibuja si algo cambio
  xSemaphoreTake(uiMtx, portMAX_DELAY);
  bool same = uiN == mElN && memcmp(uiEls, mEls, sizeof(UiEl) * mElN) == 0;
  if (!same) {
    memcpy(uiEls, mEls, sizeof(UiEl) * mElN);
    uiN = mElN;
    uiDirty.store(true);
  }
  xSemaphoreGive(uiMtx);
  if (!same) lcdWake();
}

// Pantalla de arranque: la dibuja la tarea de la pantalla (setup no espera por ella).
// Si la placa se queda parada, lo ultimo que se ve dice en que paso fue.
static void bootScreen(const char* l1, const char* l2) {
  if (bootSkip(BS_SCREEN) || !uiMtx) return;
  mElN = 0;
  uiTxt((LCD_W - uiTextW("X-RTBOX", 4)) / 2, 92, 4, MC_NEON, "X-RTBOX");
  uiTxt((LCD_W - uiTextW("MAESTRO ESP32-32E", 1)) / 2, 132, 1, MC_GRAY, "MAESTRO ESP32-32E");
  uiTxt((LCD_W - uiTextW(l1, 2)) / 2, 172, 2, MC_WHITE, l1);
  uiTxt((LCD_W - uiTextW(l2, 1)) / 2, 196, 1, MC_GRAY, l2);
  if (bootSafeLevel) {
    uiTxt((LCD_W - uiTextW("MODO SEGURO", 2)) / 2, 236, 2, MC_AMBER, "MODO SEGURO");
    char b[42];
    snprintf(b, sizeof b, "Fallo en: %s", bootStageName(bootCrashStage));
    uiTxt((LCD_W - uiTextW(b, 1)) / 2, 260, 1, MC_AMBER, b);
  }
  xSemaphoreTake(uiMtx, portMAX_DELAY);
  memcpy(uiEls, mEls, sizeof(UiEl) * mElN);
  uiN = mElN;
  uiDirty.store(true);
  xSemaphoreGive(uiMtx);
  lcdWake();
  mElN = 0;
}

// Que boton hay en (x, y) en lo que se ve ahora mismo en la pantalla
static int mHit(int x, int y) {
  int act = ACT_NONE;
  xSemaphoreTake(uiMtx, portMAX_DELAY);
  for (int i = uiShownN - 1; i >= 0; i--) {
    const UiEl& e = uiShown[i];
    if (!e.act) continue;
    if (x >= e.x && x < e.x + e.w && y >= e.y && y < e.y + e.h) {
      act = e.act;
      break;
    }
  }
  xSemaphoreGive(uiMtx);
  return act;
}

// ---- acciones ----
static void mShowBusy(const char* t) {   // solo desde la tarea del maestro
  mSetBusy(t);
  mBuild();
}

static void mJobLoad(int src, const char* pathC) {   // tarea del enlace: lee el programa y lo manda (o lo ejecuta aqui)
  std::string path(pathC);
  if (src == SRC_SD && !sdMounted.load()) { mSetMsg(MC_RED, "No hay tarjeta SD"); return; }
  File f = mSrcFs(src).open(path.c_str(), FILE_READ);
  if (!f) { mSetMsg(MC_RED, "No se pudo leer %s", mBaseName(path).c_str()); return; }
  size_t sz = f.size();
  if (sz == 0 || sz > MAX_PROGRAM) {
    f.close();
    mSetMsg(MC_RED, "%s es demasiado grande (max %u KB)", mBaseName(path).c_str(), (unsigned)(MAX_PROGRAM / 1024));
    return;
  }
  std::string code;
  code.resize(sz);
  size_t rd = f.read((uint8_t*)&code[0], sz);
  f.close();
  if (rd != sz) { mSetMsg(MC_RED, "Error leyendo %s", src == SRC_SD ? "la SD" : "la memoria"); return; }
  std::string name = mBaseName(path);
  size_t dot = name.rfind('.');
  if (dot != std::string::npos) name.resize(dot);
  if (mTarget == MT_LOCAL) {   // lo ejecuta el propio maestro
    mConClear();
    if (submitProgram(name, code)) mSetMsg(MC_GREEN, "Ejecutando %s en el maestro", name.c_str());
    return;
  }
  if (!mConnected()) {
    mSetMsg(MC_RED, mTarget == MT_BLE ? "El esclavo no esta conectado por Bluetooth" : "El esclavo no responde por el cable");
    return;
  }
  char hdr[96];
  snprintf(hdr, sizeof hdr, "%u|%x|%s", (unsigned)code.size(), (unsigned)crc32((const uint8_t*)code.data(), code.size()), name.c_str());
  mSetBusy("ENVIANDO 0%");
  mConClear();
  bool ok = mSend('B', (const uint8_t*)hdr, strlen(hdr));
  size_t ch = mChunk(), last = 0;
  for (size_t off = 0; ok && off < code.size(); off += ch) {
    size_t n = code.size() - off < ch ? code.size() - off : ch;
    ok = mSend('D', (const uint8_t*)code.data() + off, n);
    size_t pc = (off + n) * 100 / code.size();
    if (pc >= last + 20) {
      last = pc;
      char t[24];
      snprintf(t, sizeof t, "ENVIANDO %u%%", (unsigned)pc);
      mSetBusy(t);
    }
  }
  if (ok) ok = mSend('E', nullptr, 0);
  if (ok) mSetMsg(MC_GREEN, "Enviado %s (%u bytes)", name.c_str(), (unsigned)code.size());
  else mSetMsg(MC_RED, "Fallo el envio: revisa el cable o el Bluetooth");
}

enum { MJ_CONNECT = 1, MJ_SCAN, MJ_LOAD, MJ_CMD };
struct MJob {
  uint8_t kind;
  char arg;   // MJ_CMD: la orden (S o R); MJ_CONNECT: 1 = reconexion sin avisos; MJ_LOAD: el sitio (SRC_MEM o SRC_SD)
  char path[100];
};
static QueueHandle_t mJobQ = nullptr;

// Encarga un trabajo a la tarea del enlace (uno cada vez)
static bool mPost(uint8_t kind, char arg = 0, const char* path = nullptr) {
  if (!mJobQ) return false;
  if (mWorkStuck.load()) {
    mSetMsg(MC_RED, "El enlace con el esclavo se quedo bloqueado: reinicia el maestro");
    return false;
  }
  if (mWorking.load()) {
    mSetMsg(MC_AMBER, "Espera: el maestro esta %s", mWorkDoing[0] ? (const char*)mWorkDoing : "ocupado");
    return false;
  }
  MJob j;
  memset(&j, 0, sizeof j);
  j.kind = kind;
  j.arg = arg;
  if (path) snprintf(j.path, sizeof j.path, "%s", path);
  mWorking.store(true);
  if (xQueueSend(mJobQ, &j, 0) != pdTRUE) {
    mWorking.store(false);
    return false;
  }
  return true;
}

static void mJobConnect(bool quiet) {
  if (!quiet) mSetBusy("CONECTANDO BT");
  bool ok = mBleConnect();
  if (ok) {
    char m[8];
    snprintf(m, sizeof m, "%u", (unsigned)mBleMtu);
    mBleSend('M', (const uint8_t*)m, strlen(m));
    mBleSend('I', nullptr, 0);
    mSetMsg(MC_GREEN, "Conectado a %s", mBleName.c_str());
  } else if (!quiet) {
    mSetMsg(MC_RED, "No se pudo conectar con %s (si el movil esta enlazado con el, desenlazalo)", mBleName.c_str());
  }
}

static void mWorkerTask(void*) {
  MJob j;
  for (;;) {
    if (xQueueReceive(mJobQ, &j, portMAX_DELAY) != pdTRUE) continue;
    mWorking.store(true);
    mWorkAlive("trabajando");
    switch (j.kind) {
      case MJ_CONNECT:
        mJobConnect(j.arg == 1);
        break;
      case MJ_SCAN:
        mSetBusy("BUSCANDO...");
        mBleScan();
        if (mFound.empty()) mSetMsg(MC_AMBER, "No se encontro ningun X-RTbox por Bluetooth");
        break;
      case MJ_LOAD:
        mJobLoad(j.arg, j.path);
        break;
      case MJ_CMD:
        mWorkAlive("mandando una orden");
        if (!mSend(j.arg, nullptr, 0)) mSetMsg(MC_RED, "El esclavo no responde");
        break;
    }
    mBusy = false;
    mWorkBeat.store(0);
    mWorkDoing = "";
    mWorking.store(false);
    mUiNeed.store(true);
  }
}

static void mCalTap(int rx, int ry) {
  mCalRaw[mCalStep][0] = rx;
  mCalRaw[mCalStep][1] = ry;
  if (++mCalStep < 3) {
    mBuild();
    return;
  }
  // TL -> TR cambia la x de la pantalla; TL -> BL cambia la y
  int dx = mCalRaw[1][0] - mCalRaw[0][0], dy = mCalRaw[1][1] - mCalRaw[0][1];
  TCal c;
  memset(&c, 0, sizeof c);
  c.swap = abs(dy) > abs(dx);
  auto sel = [&](int i) { return (float)mCalRaw[i][c.swap ? 1 : 0]; };
  auto oth = [&](int i) { return (float)mCalRaw[i][c.swap ? 0 : 1]; };
  float d1 = sel(1) - sel(0), d2 = oth(2) - oth(0);
  mCalStep = 0;
  if (fabsf(d1) < 300 || fabsf(d2) < 300) {
    mSetMsg(MC_RED, "Calibracion dudosa: vuelve a probar");
    mBuild();
    return;
  }
  c.ax = (LCD_W - 60) / d1;
  c.bx = 30 - c.ax * sel(0);
  c.ay = (LCD_H - 60) / d2;
  c.by = 30 - c.ay * oth(0);
  c.flip = lcdFlip;
  c.ok = 1;
  tcal = c;
  mSaveSettings();
  mScr = SCR_HOME;
  mSetMsg(MC_GREEN, "Tactil calibrado");
  mBuild();
}

static void mApplyDisplay() {   // giro y colores: la pantalla se reinicia la proxima vez que se dibuje
  lcdPanelReady = false;
  lcdOrientNow = -1;
  lcdRedraw.store(true);
}

static void mAction(int act) {
  switch (act) {
    case ACT_UP:
      if (mSel > 0) mSel--;
      break;
    case ACT_DOWN:
      if (mSel + 1 < (int)mProgs.size()) mSel++;
      break;
    case ACT_TARGET:
      mScr = SCR_TARGET;
      break;
    case ACT_LOAD:   // CARGAR: primero de donde (memoria o SD)
      mMeasureSources();
      mScr = SCR_SOURCE;
      break;
    case ACT_SRC_MEM:
    case ACT_SRC_SD: {
      int src = act == ACT_SRC_SD ? SRC_SD : SRC_MEM;
      if (src == SRC_SD && !sdMounted.load()) {
        mSetMsg(MC_RED, "No hay tarjeta SD: ponla y pulsa MENU > RELEER LA SD");
        break;
      }
      if (src != mSrc) {
        mSrc = src;
        mSel = mTop = 0;
        mScanSd();
      }
      mScr = SCR_PICK;
      break;
    }
    case ACT_PICK_LOAD:
      if (mProgs.empty()) {
        mSetMsg(MC_RED, "No hay programas en %s", mSrc == SRC_SD ? "la SD" : "la memoria");
        break;
      }
      if (mPost(MJ_LOAD, (char)mSrc, mProgs[mSel].c_str())) mScr = SCR_HOME;
      break;
    case ACT_STOP:
      if (mTarget == MT_LOCAL) {
        cmdStop.store(true);
        interp.requestStop();
      } else {
        mPost(MJ_CMD, 'S');
      }
      break;
    case ACT_RUN:
      if (mTarget == MT_LOCAL) {
        if (vmStart(VM_NO_STORED)) {
          cmdRun.store(true);
          interp.requestStop();
        } else {
          mSetMsg(MC_RED, "No hay memoria para ejecutar el programa");
        }
      } else {
        mPost(MJ_CMD, 'R');
      }
      mScr = SCR_HOME;
      break;
    case ACT_MENU:
      mScr = SCR_MENU;
      break;
    case ACT_CONSOLE:
      mScr = SCR_CONSOLE;
      break;
    case ACT_BACK:
      mScr = SCR_HOME;
      break;
    case ACT_CLEAR:
      mConClear();
      break;
    case ACT_SCAN:
      if (!bleStackUp) mSetMsg(MC_RED, "El Bluetooth no arranco (modo seguro): reinicia la placa");
      else mPost(MJ_SCAN);
      break;
    case ACT_TGT_CABLE:
      if (mWorking.load()) {
        mSetMsg(MC_AMBER, "Espera: el maestro esta %s", (const char*)mWorkDoing);
        break;
      }
      mTarget = MT_CABLE;
      mOpenTarget();
      mSaveSettings();
      mScr = SCR_HOME;
      mSetMsg(MC_WHITE, "Esclavo por cable: esperando respuesta");
      break;
    case ACT_TGT_LOCAL:
      if (mWorking.load()) {
        mSetMsg(MC_AMBER, "Espera: el maestro esta %s", (const char*)mWorkDoing);
        break;
      }
      mTarget = MT_LOCAL;
      mOpenTarget();
      mSaveSettings();
      mScr = SCR_HOME;
      break;
    case ACT_PHOTO:
    case ACT_VIDEO:
      mMediaVideo = act == ACT_VIDEO;
      if (sdMounted.load()) {   // con tarjeta: se elige de donde
        mAlive("mirando la memoria y la SD");
        mMediaHave[0] = mediaHave(0, mMediaVideo);
        mMediaHave[1] = mediaHave(1, mMediaVideo);
        mScr = SCR_MEDIA;
        break;
      }
      act = ACT_MED_MEM;   // sin tarjeta: la de la memoria interna
      [[fallthrough]];
    case ACT_MED_MEM:
    case ACT_MED_SD: {
      int loc = act == ACT_MED_SD ? 1 : 0;
      mScr = SCR_HOME;
      if (!mediaHave(loc, mMediaVideo)) {
        if (loc == 1 && !sdMounted.load()) mSetMsg(MC_AMBER, "No hay tarjeta SD");
        else if (mMediaVideo) mSetMsg(MC_AMBER, "No hay video en %s: mandalo desde la app (ALMACEN)", loc ? "la SD" : "la memoria");
        else mSetMsg(MC_AMBER, "No hay foto en %s: mandala desde la app (ALMACEN)", loc ? "la SD" : "la memoria");
        break;
      }
      mAlive("cambiando de foto o video");
      mediaSelect(loc);
      lcdShowMedia.store(true);
      if (mMediaVideo) lcdWantVideo.store(true);
      lcdRedraw.store(true);
      lcdWake();
      mScr = SCR_HOME;
      return;
    }
    case ACT_RESCAN:
      if (mWorking.load()) {
        mSetMsg(MC_AMBER, "Espera: el maestro esta %s", (const char*)mWorkDoing);
        mScr = SCR_HOME;
        break;
      }
      mShowBusy("LEYENDO LA SD");
      mAlive("leyendo la SD");
      mSdMount();
      mSrc = sdMounted.load() ? SRC_SD : SRC_MEM;
      mSel = mTop = 0;
      mScanSd();
      mBusy = false;
      if (sdMounted.load()) mSetMsg(MC_GREEN, "SD: %u programas", (unsigned)mProgs.size());
      else mSetMsg(MC_AMBER, "Sin SD: %u programas en la memoria", (unsigned)mProgs.size());
      mScr = SCR_HOME;
      break;
    case ACT_CAL:
      mScr = SCR_CAL;
      mCalStep = 0;
      break;
    case ACT_FLIP:
      lcdFlip = !lcdFlip;
      mSaveSettings();
      mApplyDisplay();
      break;
    case ACT_INVERT:
      lcdInvert = !lcdInvert;
      mSaveSettings();
      mApplyDisplay();
      break;
    default:
      if (act >= ACT_ROW0 && act < ACT_ROW0 + mListRows()) {
        int k = mTop + (act - ACT_ROW0);
        if (k < (int)mProgs.size()) mSel = k;
      } else if (act >= ACT_TGT_BLE0 && act < ACT_TGT_BLE0 + 4) {
        size_t i = (size_t)(act - ACT_TGT_BLE0);
        if (i < mFound.size() && !mWorking.load()) {
          mTarget = MT_BLE;
          mBleAddr = mFound[i].addr;
          mBleType = mFound[i].type;
          mBleName = mFound[i].name;
          mOpenTarget();
          mSaveSettings();
          mScr = SCR_HOME;
          mPost(MJ_CONNECT);
        }
      }
      break;
  }
  mBuild();
}

// =====================================================================
//  Arranque y tarea del maestro
// =====================================================================
static void masterSetup(bool withSd) {
  if (!uiMtx) uiMtx = xSemaphoreCreateMutex();   // sin pantalla (modo seguro) no se creo antes
  mNoteQ = xQueueCreate(8, sizeof(MNote));
  mRemoteQ = xQueueCreate(4, sizeof(MRemote));
  mJobQ = xQueueCreate(1, sizeof(MJob));
  xTaskCreatePinnedToCore(mWorkerTask, "xrtbox_link", 8192, nullptr, 1, nullptr, 0);
  mLoadSettings();
  tpInit();
  // LED RGB apagado (anodo comun) y altavoz desactivado
  pinMode(E32_LED_R, OUTPUT);
  pinMode(E32_LED_G, OUTPUT);
  pinMode(E32_LED_B, OUTPUT);
  digitalWrite(E32_LED_R, HIGH);
  digitalWrite(E32_LED_G, HIGH);
  digitalWrite(E32_LED_B, HIGH);
  pinMode(E32_SPK_EN, OUTPUT);
  digitalWrite(E32_SPK_EN, HIGH);
  if (!withSd) Serial.println("[X-RTbox] MODO SEGURO: no se usa la tarjeta SD");
  else if (mSdMount()) Serial.println("[X-RTbox] Maestro: tarjeta SD montada");
  else Serial.println("[X-RTbox] Maestro: sin tarjeta SD");
  LittleFS.mkdir(LIB_DIR_INT);
  mSrc = sdMounted.load() ? SRC_SD : SRC_MEM;
  mScanSd();
  mLibChanged.store(false);
  if (!tcal.ok) mScr = SCR_CAL;   // la primera vez se calibra el tactil
}

// Tres toques en menos de 5 s (fuera de la pantalla principal y de la calibracion) vuelven al
// menu principal desde donde sea: menu, consola, esclavo, foto, video u osciloscopio.
static uint32_t mTapT[3] = {0, 0, 0};
static int mTapI = 0;

static void mTapsClear() {
  mTapT[0] = mTapT[1] = mTapT[2] = 0;
}

static bool mTapTriple(uint32_t now) {   // apunta el toque; true si es el tercero en 5 s
  mTapT[mTapI] = now | 1u;
  mTapI = (mTapI + 1) % 3;
  uint32_t oldest = mTapT[mTapI];   // el de hace dos toques
  return oldest && mTapT[0] && mTapT[1] && mTapT[2] && now - oldest <= 5000;
}

static void mGoHome() {
  if (lcdScopeOn.exchange(false)) {   // el osciloscopio en la pantalla (lo mueve el movil): se quita
    if (scopeBusy.load()) scopeAbort.store(true);
    lcdStatusReq.store(true);
  }
  if (lcdWantVideo.exchange(false)) lcdSaveMode(false);
  lcdShowMedia.store(false);
  lcdRedraw.store(true);
  lcdWake();
  mCalStep = 0;
  mScr = SCR_HOME;
  mSetMsg(MC_GREEN, "Menu principal (3 toques)");
  mBuild();
}

// =====================================================================
//  Mando desde el movil (app: MAESTRO / ESCLAVO > CONTROLAR EL MAESTRO)
//  Las ordenes X llegan por la tarea de comunicacion; las hace la tarea del maestro, como si se tocara
//  la pantalla (mismas comprobaciones y mismos avisos), y contesta con mensajes x.
// =====================================================================
enum { ACT_R_STATUS = 240, ACT_R_LIST, ACT_R_CONSOLE };

static void mRemotePost(uint8_t act, int src = -1, const char* name = nullptr) {
  if (!mRemoteQ) {
    sendCtl('!', "El maestro aun esta arrancando");
    return;
  }
  MRemote r;
  memset(&r, 0, sizeof r);
  r.act = act;
  r.src = (int8_t)src;
  if (name) snprintf(r.name, sizeof r.name, "%s", name);
  if (xQueueSend(mRemoteQ, &r, 0) != pdTRUE) sendCtl('!', "El maestro esta ocupado: repite en un momento");
}

// ordenes del movil (tarea de comunicacion)
static void mRemoteCmd(const std::string& s) {
  switch (s[0]) {
    case 's': mRemotePost(ACT_R_STATUS); break;
    case 't': mRemotePost(s.size() > 1 && s[1] == '1' ? ACT_TGT_CABLE : ACT_TGT_LOCAL); break;
    case 'b': mRemotePost(ACT_SCAN); break;
    case 'u': {
      int i = atoi(s.c_str() + 1);
      if (i >= 0 && i < 4) mRemotePost((uint8_t)(ACT_TGT_BLE0 + i));
      break;
    }
    case 'm': mRemotePost(ACT_R_LIST, s.size() > 1 && s[1] == '1' ? SRC_SD : SRC_MEM); break;
    case 'g': {
      size_t bar = s.find('|');
      if (bar == std::string::npos || bar + 1 >= s.size()) return;
      mRemotePost(ACT_PICK_LOAD, s[1] == '1' ? SRC_SD : SRC_MEM, s.c_str() + bar + 1);
      break;
    }
    case 'x': mRemotePost(ACT_STOP); break;
    case 'y': mRemotePost(ACT_RUN); break;
    case 'o': mRemotePost(ACT_R_CONSOLE); break;
  }
}

static void mClean(char* t) {   // los textos van entre '|'
  for (; *t; t++)
    if (*t == '|' || (unsigned char)*t < 32) *t = ' ';
}

// estado para el movil: xs<destino>|<nombre>|<estado>|<conectado>|<ocupado en>|<consola>|<sd>|<encontrados>|<aviso>
// y xf<i>|<nombre>|<direccion>|<rssi> por cada X-RTbox de la ultima busqueda Bluetooth
static void mRemoteStatus() {
  char tn[40], st[48], msg[sizeof mMsg], busy[40];
  mTargetName(tn, sizeof tn);
  uint16_t col;
  mStateLine(st, sizeof st, col);
  uint32_t t, dur;
  portENTER_CRITICAL(&mMsgMux);
  memcpy(msg, mMsg, sizeof msg);
  t = mMsgT;
  dur = mMsgDur;
  portEXIT_CRITICAL(&mMsgMux);
  if (!t || millis() - t > dur) msg[0] = 0;
  snprintf(busy, sizeof busy, "%s", mWorking.load() ? (const char*)mWorkDoing : "");
  mClean(tn);
  mClean(st);
  mClean(msg);
  mClean(busy);
  int n = mWorking.load() ? 0 : (int)mFound.size();
  if (n > 4) n = 4;
  sendCtl('x', "s%d|%s|%s|%d|%s|%u|%d|%d|%s", mTarget, tn, st, mConnected() ? 1 : 0, busy, (unsigned)mConSeq.load(),
          sdMounted.load() ? 1 : 0, n, msg);
  for (int i = 0; i < n; i++) {
    char nm[24];
    snprintf(nm, sizeof nm, "%s", mFound[i].name.c_str());
    mClean(nm);
    sendCtl('x', "f%d|%s|%s|%d", i, nm, mFound[i].addr.c_str(), mFound[i].rssi);
  }
}

// programas de un sitio: xm<sitio>|<cuantos>|<KB libres>|<KB en total>, y xq<nombre>|<bytes> de cada uno
static void mRemoteList(int src) {
  std::vector<std::string> v;
  mScanSrc(src, v);
  if (v.size() > 60) v.resize(60);
  uint64_t tot = 0, used = 0;
  if (src == SRC_SD && sdMounted.load()) {
    tot = SD.totalBytes();
    used = SD.usedBytes();
  } else if (src == SRC_MEM) {
    tot = LittleFS.totalBytes();
    used = LittleFS.usedBytes();
  }
  if (used > tot) used = tot;
  sendCtl('x', "m%d|%u|%u|%u", src, (unsigned)v.size(), (unsigned)((tot - used) / 1024), (unsigned)(tot / 1024));
  for (auto& p : v) {
    mAlive("mandando la lista al movil");
    File f = mSrcFs(src).open(p.c_str(), FILE_READ);
    unsigned sz = f ? (unsigned)f.size() : 0;
    if (f) f.close();
    sendCtl('x', "q%s|%u", mBaseName(p).c_str(), sz);
    vTaskDelay(pdMS_TO_TICKS(8));   // que quepan en la cola de mensajes
  }
}

// consola (lo que escribe el esclavo): las ultimas lineas, xo<linea> ... y xO<contador>
static void mRemoteConsole() {
  static char lines[12][CON_COLS + 1];
  int n;
  portENTER_CRITICAL(&mConMux);
  n = mConN < 12 ? mConN : 12;
  for (int i = 0; i < n; i++) {
    int k = (mConHead + CON_LINES - n + i) % CON_LINES;
    memcpy(lines[i], mCon[k], CON_COLS + 1);
  }
  portEXIT_CRITICAL(&mConMux);
  for (int i = 0; i < n; i++) {
    sendCtl('x', "o%s", lines[i]);
    vTaskDelay(pdMS_TO_TICKS(4));
  }
  sendCtl('x', "O%u", (unsigned)mConSeq.load());
}

static void mRemoteDo(const MRemote& r) {
  switch (r.act) {
    case ACT_R_STATUS: mRemoteStatus(); return;
    case ACT_R_LIST: mRemoteList(r.src); return;
    case ACT_R_CONSOLE: mRemoteConsole(); return;
    case ACT_PICK_LOAD: {   // cargar un programa por su nombre
      std::vector<std::string> v;
      mScanSrc(r.src, v);
      for (auto& p : v) {
        if (mBaseName(p) != r.name) continue;
        if (mPost(MJ_LOAD, (char)r.src, p.c_str())) {
          mSrc = r.src;
          mScr = SCR_HOME;
        }
        mUiNeed.store(true);
        return;
      }
      mSetMsg(MC_RED, "No esta %s en %s", r.name, r.src == SRC_SD ? "la SD" : "la memoria");
      mUiNeed.store(true);
      return;
    }
    default:
      mAction(r.act);
      mUiNeed.store(true);
      return;
  }
}

static void masterTask(void*) {
  if (bootSafeLevel) mSetMsgLong(MC_AMBER, "MODO SEGURO: la placa se reinicio sola al arrancar. Reiniciala para salir.");
  else {
    if (bootCrashStage) {
      mSetMsgLong(MC_AMBER, "Se reinicio: %s en %s%s%s%s", bootReasonName(bootReason), bootStageName(bootCrashStage),
                  bootWhy[0] ? " (" : "", bootWhy, bootWhy[0] ? ")" : "");
      if (bootAllocFail) {
        char t[80];
        snprintf(t, sizeof t, "%s. Le falto memoria (%u bytes)", mMsg, (unsigned)bootAllocFail);
        mSetMsgLong(MC_AMBER, "%s", t);
      }
    }
    if (mTarget != MT_LOCAL) mOpenTarget();
  }
  mBuild();
  bool wasDown = false;
  int downN = 0;
  uint32_t lastPing = 0, lastInfo = 0, lastUi = 0, lastBleTry = 0;
  for (;;) {
    mAlive("");
    // mensajes del esclavo (el cable lo lee la tarea del enlace mientras manda algo)
    if (!mWorking.load()) mCablePoll();
    MNote nt;
    while (mNoteQ && xQueueReceive(mNoteQ, &nt, 0) == pdTRUE) mSlaveMsg(nt.d, nt.n);
    MRemote rm;   // ordenes del movil
    while (mRemoteQ && xQueueReceive(mRemoteQ, &rm, 0) == pdTRUE) mRemoteDo(rm);
    uint32_t now = millis();
    if (mTarget == MT_CABLE && !mWorking.load() && now - lastPing > 1500) {   // mantiene vivo el enlace (el esclavo contesta)
      lastPing = now;
      mCableFrame(now - lastInfo > 4000 ? 'I' : 'P', nullptr, 0);
      if (now - lastInfo > 4000) lastInfo = now;
    }
    if (mTarget == MT_BLE && bleStackUp && !bootSafeLevel && !mBleUp.load() && !mWorking.load() && !mWorkStuck.load() &&
        now - lastBleTry > 15000) {   // reconexion en segundo plano (la pantalla no espera)
      lastBleTry = now;
      mPost(MJ_CONNECT, 1);
    }
    // la tarea del enlace lleva un minuto con lo mismo: la libreria Bluetooth no ha vuelto
    uint32_t wb = mWorkBeat.load();
    if (wb && !mWorkStuck.load() && (int32_t)(now - wb) > 60000) {
      mWorkStuck.store(true);
      mSetMsgLong(MC_RED, "El enlace con el esclavo se quedo bloqueado (%s): reinicia el maestro", (const char*)mWorkDoing);
      Serial.printf("[X-RTbox] Enlace con el esclavo bloqueado (%s)\n", (const char*)mWorkDoing);
    }
    if (mLibChanged.exchange(false)) {
      mScanSd();
      mUiNeed.store(true);
    }
    // tactil
    bool media = lcdShowMedia.load() || lcdWantVideo.load() || lcdScopeOn.load();
    int x = 0, y = 0, rx = 0, ry = 0;
    bool down = mScr == SCR_CAL ? tpRaw(rx, ry) : tpRead(x, y);
    if (down) {
      downN++;
      if (downN == 2 && !wasDown) {   // toque (dos lecturas seguidas)
        wasDown = true;
        bool atHome = mScr == SCR_HOME && !media;
        if (mScr != SCR_CAL && !atHome && mTapTriple(now)) {
          mTapsClear();
          mGoHome();
        } else if (lcdScopeOn.load()) {
          // el osciloscopio lo maneja el movil
        } else if (media) {
          lcdShowMedia.store(false);
          lcdWantVideo.store(false);
          lcdRedraw.store(true);
          lcdWake();
          mUiNeed.store(true);
        } else if (mScr == SCR_CAL) {
          mCalTap(rx, ry);
        } else {
          int act = mHit(x, y);
          if (act) mAction(act);
        }
        // en la pantalla principal se empieza a contar de nuevo
        if (mScr == SCR_HOME && !lcdShowMedia.load() && !lcdWantVideo.load() && !lcdScopeOn.load()) mTapsClear();
      }
    } else {
      downN = 0;
      wasDown = false;
    }
    // la interfaz: al cambiar algo, y cada segundo (estado y consola)
    bool tick = now - lastUi > 1000;
    if (!media && (mUiNeed.exchange(false) || (mScr == SCR_CONSOLE && mConDirty.exchange(false)) || tick)) {
      if (tick) lastUi = now;
      mBuild();
    }
    vTaskDelay(pdMS_TO_TICKS(20));
  }
}
