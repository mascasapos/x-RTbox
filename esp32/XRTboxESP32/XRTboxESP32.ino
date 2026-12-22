// =====================================================================
//  X-RTbox - Firmware para ESP32
//
//  Se sube UNA sola vez (con el Arduino IDE o desde la propia app por
//  USB-C). Despues, los programas se mandan desde la app X-RTbox del movil
//  por Bluetooth (BLE) o por cable USB y se ejecutan al instante con el
//  interprete MiniC, sin recompilar.
//
//  - El ultimo programa recibido se guarda en la memoria (LittleFS) y
//    se vuelve a ejecutar solo al encender el ESP32.
//  - Si mantienes pulsado el boton BOOT al encender, NO se ejecuta el
//    programa guardado (arranque seguro).
//  - Lo que el programa imprime con Serial.print sale por el USB y en
//    la consola de la app.
//
//  Placas: ESP32, ESP32-S3, ESP32-C3, ESP32-C6 (cualquiera con BLE).
//  Core: "esp32" de Espressif 3.x (recomendado 3.3.x) en el Arduino IDE.
//        (La 4.0 cambio la API de Bluetooth y no es compatible.)
//  Menu Herramientas -> Partition Scheme -> "Huge APP (3MB No OTA/1MB SPIFFS)"
//  (Waveshare ESP32-C6-LCD-1.47: "No OTA (2MB APP/2MB SPIFFS)", para que quepa el video)
// =====================================================================

#include <Arduino.h>
#if __has_include("esp_arduino_version.h")
#include "esp_arduino_version.h"
#endif
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <LittleFS.h>
#include <atomic>
#include <string>
#include <stdarg.h>
#include "soc/soc_caps.h"
#include "driver/gpio.h"
#include "esp_system.h"
#include "esp_attr.h"        // RTC_NOINIT_ATTR (arranque vigilado)
#include "esp_heap_caps.h"
#if __has_include("esp_random.h")
#include "esp_random.h"
#endif
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"
#include "esp_timer.h"
#include "esp_idf_version.h"
#include "esp32-hal-periman.h"
#include "driver/ledc.h"
#include "soc/soc.h"
#include "soc/gpio_reg.h"
#include "hal/gpio_hal.h"
#include <Wire.h>
#include <SPI.h>
#include "MiniC.h"
// Version del firmware: la escribe GitHub al compilar (huella del codigo fuente).
// La app la compara con la del firmware que lleva dentro y avisa si el ESP32 tiene uno antiguo.
#if __has_include("xrtbox_version.h")
#include "xrtbox_version.h"
#endif
#ifndef XRTBOX_FW_VERSION
#define XRTBOX_FW_VERSION "dev"
#endif

// Placa: la app la muestra y activa sus funciones propias (p. ej. la imagen en la pantalla)
#if defined(XRTBOX_WS_C6_LCD147)
#define XRTBOX_BOARD "waveshare_esp32c6_lcd147"
#elif defined(XRTBOX_E32R28T)
#define XRTBOX_BOARD "elegoo_esp32_32e_28"
#elif defined(ARDUINO_VARIANT)
#define XRTBOX_BOARD ARDUINO_VARIANT
#else
#define XRTBOX_BOARD "esp32"
#endif

// Waveshare ESP32-C6-LCD-1.47: pantalla ST7789 de 172x320 por SPI
#if defined(XRTBOX_WS_C6_LCD147)
#define XRT_LCD 1
#define XRT_WS147 1
#define XRT_E32 0
#define LCD_ILI9341 0
#define LCD_SHARED_SPI 1   // los programas que usan SPI comparten el bus con la pantalla
#define LCD_MOSI 6
#define LCD_SCLK 7
#define LCD_CS 14
#define LCD_DC 15
#define LCD_RST 21
#define LCD_BL 22
#define LCD_W 172
#define LCD_H 320
#define LCD_XOFF 34   // la memoria del ST7789 es de 240 columnas: la pantalla de 172 va centrada
#define LCD_YOFF 0
#define TF_MISO 5
#define TF_CS 4
#define LCD_MAD_V 0x00   // MADCTL vertical
#define LCD_MAD_H 0x70   // MADCTL horizontal (osciloscopio)
#define LCD_INVERT_DEF 1 // panel IPS: colores invertidos
// ELEGOO / LCDWIKI ESP32-32E de 2,8" (E32R28T): ILI9341 de 240x320, tactil XPT2046 y microSD.
// Es el MAESTRO: guarda programas en la SD y controla a los esclavos por cable o Bluetooth.
#elif defined(XRTBOX_E32R28T)
#define XRT_LCD 1
#define XRT_WS147 0
#define XRT_E32 1
#define LCD_ILI9341 1
#define LCD_SHARED_SPI 0   // la pantalla va en su propio bus (HSPI); el SPI de los programas es el de la SD
#define LCD_MOSI 13
#define LCD_SCLK 14
#define LCD_MISO 12
#define LCD_CS 15
#define LCD_DC 2
#define LCD_RST -1         // el reset de la pantalla es el EN del ESP32
#define LCD_BL 21
#define LCD_W 240
#define LCD_H 320
#define LCD_XOFF 0
#define LCD_YOFF 0
#define LCD_MAD_V 0x48     // MX + BGR (vertical)
#define LCD_MAD_H 0x28     // MV + BGR (horizontal)
#define LCD_INVERT_DEF 0
#define TP_CLK 25          // tactil resistivo XPT2046 (bus propio)
#define TP_DIN 32
#define TP_DOUT 39
#define TP_CS 33
#define TP_IRQ 36
#define SD_CS 5            // microSD en el SPI de siempre (VSPI): 18, 19, 23
#define SD_SCK 18
#define SD_MISO 19
#define SD_MOSI 23
#define E32_LED_R 22       // LED RGB de anodo comun (se enciende con LOW)
#define E32_LED_G 16
#define E32_LED_B 17
#define E32_SPK 26         // altavoz (DAC) y su habilitacion (activa a nivel bajo)
#define E32_SPK_EN 4
#define E32_BAT 34
#define E32_SPI_CS 27      // CS del conector SPI (cable TX del maestro)
#define E32_EXP 35         // conector de expansion, solo entrada (cable RX del maestro)
#else
#define XRT_LCD 0
#define XRT_WS147 0
#define XRT_E32 0
#endif
#define XRT_MASTER XRT_E32
#include <Preferences.h>
#if XRT_E32
#include <SD.h>
#endif
#if XRT_LCD
#include <new>
#include "driver/spi_master.h"
#include "esp_heap_caps.h"
#include "src/JPEGDEC/JPEGDEC.h"
#endif

// Las funciones de PWM, temporizadores, etc. son las del core 3.x.
#if !defined(ESP_ARDUINO_VERSION_MAJOR) || (ESP_ARDUINO_VERSION_MAJOR < 3)
#error "X-RTbox necesita el core esp32 3.x. En Herramientas > Placa > Gestor de placas instala 'esp32' version 3.3.x."
#endif
// La version 4.0 del core reescribio la libreria Bluetooth con otra API.
#if defined(ESP_ARDUINO_VERSION_MAJOR) && (ESP_ARDUINO_VERSION_MAJOR >= 4)
#error "X-RTbox usa la API Bluetooth del core esp32 2.x/3.x. En Herramientas > Placa > Gestor de placas instala 'esp32' version 3.3.x."
#endif
// Descriptor 2902 (CCCD) para las notificaciones, como en los ejemplos
// oficiales. Con NimBLE el core lo crea solo y este no estorba.
#include <BLE2902.h>
#define XRTBOX_ADD_2902 1

// El interprete corre en su propia tarea con una pila grande (si no hay RAM, se prueba con 24 KB).
#if defined(XRTBOX_E32R28T)
static const uint32_t VM_STACK = 24 * 1024;   // el maestro tiene pantalla, SD y Bluetooth en un ESP32 clasico
static const uint32_t VM_STACK_MIN = 16 * 1024;
#else
static const uint32_t VM_STACK = 40 * 1024;
static const uint32_t VM_STACK_MIN = 24 * 1024;
#endif
#ifndef ARDUINO_RUNNING_CORE
#define ARDUINO_RUNNING_CORE 0
#endif

// ---------------------------------------------------------------------
//  Configuracion (debe coincidir con la app)
// ---------------------------------------------------------------------
#define SERVICE_UUID "a7c40001-ee5b-4fd0-9052-1429fba680b4"
#define RX_UUID      "a7c40002-ee5b-4fd0-9052-1429fba680b4"   // movil -> ESP32 (write)
#define TX_UUID      "a7c40003-ee5b-4fd0-9052-1429fba680b4"   // ESP32 -> movil (notify)

static const char* PROG_FILE = "/xrtbox_programa.cpp";
static const char* NAME_FILE = "/xrtbox_nombre.txt";
static const size_t MAX_PROGRAM = 32 * 1024;   // tamano maximo del codigo

#if CONFIG_IDF_TARGET_ESP32C3 || CONFIG_IDF_TARGET_ESP32C6 || CONFIG_IDF_TARGET_ESP32H2 || CONFIG_IDF_TARGET_ESP32C2
static const int SAFE_BOOT_PIN = 9;     // boton BOOT
#else
static const int SAFE_BOOT_PIN = 0;     // boton BOOT
#endif


// ---------------------------------------------------------------------
//  Buffer circular protegido (varias tareas)
// ---------------------------------------------------------------------
template <size_t N>
class Ring {
 public:
  size_t write(const char* s, size_t n) {
    size_t w = 0;
    portENTER_CRITICAL(&mux);
    for (; w < n; w++) {
      size_t nh = (head + 1) % N;
      if (nh == tail) { lost = true; break; }
      buf[head] = s[w];
      head = nh;
    }
    portEXIT_CRITICAL(&mux);
    return w;
  }
  size_t read(char* out, size_t max) {
    size_t r = 0;
    portENTER_CRITICAL(&mux);
    while (r < max && tail != head) {
      out[r++] = buf[tail];
      tail = (tail + 1) % N;
    }
    portEXIT_CRITICAL(&mux);
    return r;
  }
  int peek() {
    int c = -1;
    portENTER_CRITICAL(&mux);
    if (tail != head) c = (unsigned char)buf[tail];
    portEXIT_CRITICAL(&mux);
    return c;
  }
  size_t size() {
    portENTER_CRITICAL(&mux);
    size_t s = (head + N - tail) % N;
    portEXIT_CRITICAL(&mux);
    return s;
  }
  void clear() {
    portENTER_CRITICAL(&mux);
    head = tail = 0;
    lost = false;
    portEXIT_CRITICAL(&mux);
  }
  bool takeLost() {
    portENTER_CRITICAL(&mux);
    bool l = lost;
    lost = false;
    portEXIT_CRITICAL(&mux);
    return l;
  }

 private:
  char buf[N];
  size_t head = 0, tail = 0;
  bool lost = false;
  portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
};

static Ring<4096> consoleOut;   // salida del programa -> movil
static Ring<1024> progInput;    // entrada Serial del programa (consola del movil o USB)
static void linkWrite(const char* s, size_t n);   // salida del programa por el cable (esclavo) o a la consola del maestro

// ---------------------------------------------------------------------
//  Estado compartido
// ---------------------------------------------------------------------
enum ProgState { ST_NONE = 0, ST_RUN, ST_STOP, ST_ERR, ST_FIN };
static std::atomic<int> progState(ST_NONE);
static char progName[48] = "";
static portMUX_TYPE nameMux = portMUX_INITIALIZER_UNLOCKED;

static std::atomic<bool> bleConnected(false);
static std::atomic<int> bleMtu(23);
static std::atomic<bool> cmdRun(false), cmdStop(false), cmdInfo(false);

// Recepcion de programas: un estado por cada via (Bluetooth y USB)
struct RxState {
  std::string buf;
  std::string name;
  size_t expected = 0;
  uint32_t crc = 0;
  bool active = false;
  bool toLib = false;   // programa para la biblioteca de la SD del maestro (no se ejecuta)
};
static RxState bleRx, usbRx;

// Peticion de captura del osciloscopio (aqui arriba por los prototipos que genera Arduino)
struct ScopeReq { uint32_t divUs; int n; int trig; int dest; };
static const size_t USB_RX_BUF = 4096;   // buffer de recepcion por USB (por defecto el core usa 256)
#if XRT_LCD
// osciloscopio dibujado en la pantalla de la placa (lo controla el movil)
struct LcdScopeCfg { uint32_t divUs; int trig; int chan; int mvDiv; bool run; int dest; bool mirror; };   // mirror: tambien al movil
struct ScText { int x, y; uint16_t c; char t[48]; };   // texto del osciloscopio de la pantalla
// elementos de la interfaz del maestro (rectangulos y textos que dibuja la tarea de la pantalla)
struct UiEl { int16_t x, y, w, h; uint16_t c, c2; uint8_t kind, scale, act; char t[41]; };   // act: lo que hace al tocarlo
static void lcdProgramWantsSpi();
static void lcdProgramDoneSpi();
#endif
#if XRT_E32
static std::atomic<bool> sdMounted(false);      // tarjeta microSD montada
static std::atomic<bool> masterCableOn(false);  // el maestro usa el cable (pines 27 y 35)
#endif

// Enlace por cable maestro-esclavo: UART con las mismas tramas que el USB (0x1E tipo base64 \n).
// En los esclavos se activa desde la app (pines guardados en la memoria); el maestro lo usa como cliente.
static std::atomic<int> linkRxPin(-1), linkTxPin(-1);
static std::atomic<bool> slaveMode(false);       // configurada como esclavo desde la app (MAESTRO / ESCLAVO)
static std::atomic<bool> lcdSlavePhoto(false);   // en un esclavo con pantalla: la foto se ve solo si se acaba de mandar
static uint32_t linkBaud = 230400;
static std::atomic<uint32_t> lastLinkFrame(0);
static std::atomic<bool> linkSeen(false);
static RxState linkRx;
static bool linkActive() {   // un maestro nos habla por el cable
#if XRT_MASTER
  return false;
#else
  return linkSeen.load() && (uint32_t)(millis() - lastLinkFrame.load()) < 6000u;
#endif
}

// La app esta conectada por USB si ha mandado alguna trama hace poco
static std::atomic<uint32_t> lastUsbFrame(0);
static std::atomic<bool> usbSeen(false);
static bool usbAppActive() {
  return usbSeen.load() && (uint32_t)(millis() - lastUsbFrame.load()) < 12000u;
}

// ---------------------------------------------------------------------
//  Arranque vigilado. Se apunta en la memoria RTC (sobrevive a los reinicios por
//  fallo, no a quitar la corriente) por que paso va el arranque. Si la placa se
//  reinicia sola mientras arranca, al volver se sabe donde fue; con dos fallos
//  seguidos arranca en MODO SEGURO (se salta ese paso y el programa guardado) y
//  con tres, solo con el USB: asi la app siempre puede verla, decir que paso y
//  borrarla o reinstalarla. Se sale con un reinicio normal (EN, cable o la app).
// ---------------------------------------------------------------------
enum { BS_NONE = 0, BS_START = 1, BS_FS = 2, BS_PERIPH = 3, BS_BLE = 4, BS_SCREEN = 5, BS_TASKS = 6,
       BS_RUNNING = 7, BS_PROGRAM = 8, BS_MASTER = 9, BS_STABLE = 100 };
RTC_NOINIT_ATTR static uint32_t rtcBootMagic;
RTC_NOINIT_ATTR static uint32_t rtcBootStage;
RTC_NOINIT_ATTR static uint32_t rtcBootFails;
RTC_NOINIT_ATTR static uint32_t rtcLcdOp;     // 1 mientras la pantalla hace algo (si se cae ahi, es la pantalla)
RTC_NOINIT_ATTR static uint32_t rtcSwCrash;   // el propio firmware reinicio la placa al ver algo bloqueado
RTC_NOINIT_ATTR static char rtcWhy[32];       // que se quedo bloqueado
RTC_NOINIT_ATTR static uint32_t rtcAllocFail; // bytes del ultimo malloc que fallo (0: ninguno)
static char bootWhy[32] = "";                 // del arranque anterior
static uint32_t bootAllocFail = 0;
static std::atomic<uint32_t> allocFails(0);   // mallocs fallidos en este arranque

static void allocFailed(size_t size, uint32_t caps, const char* fn) {   // ESP-IDF: un malloc sin memoria
  (void)caps;
  (void)fn;
  rtcAllocFail = (uint32_t)size;
  allocFails.fetch_add(1);
}
static const uint32_t BOOT_MAGIC = 0x58524233;
static int bootCrashStage = 0;     // paso en el que se cayo el arranque anterior (0: no se cayo)
static int bootReason = 0;         // esp_reset_reason() de este arranque
static int bootSafeLevel = 0;      // 0 normal, 1 sin el paso que fallo ni el programa, 2 solo USB
static bool bootStableMarked = false;
static bool bleStackUp = false;    // el Bluetooth arranco (en modo seguro puede que no)

static const char* bootStageName(int s) {
  switch (s) {
    case BS_START: return "inicio";
    case BS_FS: return "memoria interna";
#if XRT_MASTER
    case BS_PERIPH: return "tarjeta SD y tactil";
#else
    case BS_PERIPH: return "cable del maestro";
#endif
    case BS_BLE: return "Bluetooth";
    case BS_SCREEN: return "pantalla";
    case BS_TASKS: return "tareas";
    case BS_RUNNING: return "en marcha (primer minuto)";
    case BS_PROGRAM: return "programa guardado";
    case BS_MASTER: return "maestro (enlace con el esclavo)";
    case BS_STABLE: return "en marcha";
    default: return "?";
  }
}

static bool bootIsCrash(int r) {
  return r == ESP_RST_PANIC || r == ESP_RST_INT_WDT || r == ESP_RST_TASK_WDT || r == ESP_RST_WDT || r == ESP_RST_BROWNOUT;
}

static const char* bootReasonName(int r) {
  switch (r) {
    case ESP_RST_PANIC: return "fallo del firmware";
    case ESP_RST_INT_WDT:
    case ESP_RST_TASK_WDT:
    case ESP_RST_WDT: return "se quedo bloqueada";
    case ESP_RST_BROWNOUT: return "le falto corriente";
    default: return "reinicio";
  }
}

static void bootSet(int s) {
  rtcBootStage = (uint32_t)s;
#ifdef XRT_SIM_HOOKS
  simBootStage(s);
#endif
}
static int bootGet() { return (int)rtcBootStage; }

// true si en este arranque hay que saltarse ese paso
static bool bootSkip(int s) {
#ifdef XRT_TEST_SKIP_BLE   // solo para probar el arranque en el emulador (QEMU no tiene Bluetooth)
  if (s == BS_BLE) return true;
#endif
#ifdef XRT_TEST_SKIP_SD    // ni el SPI de la tarjeta SD
  if (s == BS_PERIPH) return true;
#endif
  if (bootSafeLevel >= 2) return s == BS_PERIPH || s == BS_BLE || s == BS_SCREEN || s == BS_PROGRAM;
  if (bootSafeLevel == 1) return s == BS_PROGRAM || s == bootCrashStage;
  return false;
}

static void bootBegin() {
  bootReason = (int)esp_reset_reason();
  if (rtcBootMagic != BOOT_MAGIC) {
    rtcBootMagic = BOOT_MAGIC;
    rtcBootFails = 0;
    rtcBootStage = BS_NONE;
    rtcLcdOp = 0;
    rtcSwCrash = 0;
    rtcWhy[0] = 0;
    rtcAllocFail = 0;
  }
  if (bootReason == ESP_RST_SW && rtcSwCrash == BOOT_MAGIC) bootReason = ESP_RST_TASK_WDT;   // bloqueo detectado por el firmware
  rtcSwCrash = 0;
  if (bootIsCrash(bootReason)) {
    rtcWhy[sizeof rtcWhy - 1] = 0;
    for (char* c = rtcWhy; *c; c++)
      if (*c < 32 || *c > 126 || *c == ',' || *c == '|') *c = ' ';
    snprintf(bootWhy, sizeof bootWhy, "%s", rtcWhy);
    bootAllocFail = rtcAllocFail;
    bootCrashStage = rtcLcdOp == 1 ? BS_SCREEN : (int)rtcBootStage;
    if (bootCrashStage == BS_STABLE || bootCrashStage == BS_NONE) rtcBootFails = 0;   // ya iba bien: no es del arranque
    else rtcBootFails++;
  } else {
    rtcBootFails = 0;
  }
  bootSafeLevel = rtcBootFails >= 3 ? 2 : (rtcBootFails >= 2 ? 1 : 0);
  rtcBootStage = BS_START;
  rtcLcdOp = 0;
  rtcWhy[0] = 0;
  rtcAllocFail = 0;
  heap_caps_register_failed_alloc_callback(allocFailed);
}

// algo se quedo bloqueado (lo ve el propio firmware): reinicio que cuenta como fallo en ese paso
static void bootFailRestart(int stage, const char* why) {
  snprintf(rtcWhy, sizeof rtcWhy, "%s", why ? why : "");
  rtcBootStage = (uint32_t)stage;
  rtcLcdOp = 0;
  rtcSwCrash = BOOT_MAGIC;
  Serial.flush();
  delay(50);
  esp_restart();
}

// cada segundo desde loop(): un minuto en marcha sin caerse es un arranque bueno
static void bootTick() {
  if (bootStableMarked || millis() < 60000) return;
  bootStableMarked = true;
  if (bootSafeLevel == 0) rtcBootStage = BS_STABLE;
}

// la app lo recibe en la trama T: "S<nivel>,<paso>,<motivo>" (modo seguro), "C<paso>,<motivo>" (se cayo y ya va bien) o ""
static void bootInfo(char* o, size_t n) {
  if (bootSafeLevel > 0) snprintf(o, n, "S%d,%d,%d,%s,%u", bootSafeLevel, bootCrashStage, bootReason, bootWhy, (unsigned)bootAllocFail);
  else if (bootCrashStage) snprintf(o, n, "C%d,%d,%s,%u", bootCrashStage, bootReason, bootWhy, (unsigned)bootAllocFail);
  else o[0] = 0;
}

static void bootLogHeap(const char* what) {
  Serial.printf("[X-RTbox] Arranque: %s (RAM libre %u, bloque mayor %u)\n", what, (unsigned)ESP.getFreeHeap(),
                (unsigned)heap_caps_get_largest_free_block(MALLOC_CAP_8BIT));
}

// Entrega al loop()
static std::atomic<bool> pendingReady(false);
static std::atomic<bool> pendingClaim(false);
static std::string pendingCode;
static std::string pendingName;

struct CtlMsg {
  char text[200];
};
static QueueHandle_t ctlQueue = nullptr;

static BLEServer* pServer = nullptr;
static BLECharacteristic* pTx = nullptr;
static char devName[24];

// ---------------------------------------------------------------------
//  Utilidades
// ---------------------------------------------------------------------
static uint32_t crc32Update(uint32_t c, const uint8_t* d, size_t n) {   // empezar con 0xFFFFFFFF y negar al final
  for (size_t i = 0; i < n; i++) {
    c ^= d[i];
    for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xEDB88320u & (0u - (c & 1u)));
  }
  return c;
}

static uint32_t crc32(const uint8_t* d, size_t n) {
  return ~crc32Update(0xFFFFFFFFu, d, n);
}

static void setProgName(const char* n) {
  portENTER_CRITICAL(&nameMux);
  strncpy(progName, n, sizeof(progName) - 1);
  progName[sizeof(progName) - 1] = 0;
  portEXIT_CRITICAL(&nameMux);
}

static void getProgName(char* out, size_t n) {
  portENTER_CRITICAL(&nameMux);
  strncpy(out, progName, n - 1);
  out[n - 1] = 0;
  portEXIT_CRITICAL(&nameMux);
}

// Mensaje de control hacia el movil: tipo 'K' (ok), '!' (error), 'T' (estado)
static void sendCtl(char type, const char* fmt, ...) {
  CtlMsg m;
  m.text[0] = type;
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(m.text + 1, sizeof(m.text) - 1, fmt, ap);
  va_end(ap);
  bool usb = usbAppActive();
  if (!usb) Serial.printf("[X-RTbox] %s\n", m.text);
  if (ctlQueue && (bleConnected.load() || usb || linkActive())) xQueueSend(ctlQueue, &m, 0);
}

static void sendState() {
  static const char* names[] = {"NONE", "RUN", "STOP", "ERR", "FIN"};
  char n[48];
  getProgName(n, sizeof n);
  int st = progState.load();
  // el ultimo campo es el buffer de recepcion por USB: con uno grande la app manda trozos mas grandes (foto y video)
  // y el ultimo, el papel en el enlace maestro-esclavo: M (maestro), S<rx>,<tx> (esclavo con cable) o nada
  char role[16] = "";
#if XRT_MASTER
  strcpy(role, "M");
#else
  if (linkRxPin.load() >= 0) snprintf(role, sizeof role, "S%d,%d", linkRxPin.load(), linkTxPin.load());
  else if (slaveMode.load()) strcpy(role, "S");   // esclavo solo por Bluetooth
#endif
  // y despues como fue el arranque (modo seguro o un fallo anterior), vacio si fue normal
  char boot[64];
  bootInfo(boot, sizeof boot);
  sendCtl('T', "%s|%s|%u|%s|%s|%u|%s|%s", names[st < 0 || st > 4 ? 0 : st], n, (unsigned)ESP.getFreeHeap(), XRTBOX_FW_VERSION, XRTBOX_BOARD,
          (unsigned)USB_RX_BUF, role, boot);
}

// ---------------------------------------------------------------------
//  Interrupciones, temporizadores y generadores de senal
//  Las interrupciones reales solo anotan el evento; el interprete llama
//  a la funcion del programa justo despues (entre dos instrucciones).
// ---------------------------------------------------------------------
#if CONFIG_IDF_TARGET_ESP32 || CONFIG_IDF_TARGET_ESP32S2
#include "hal/dac_ll.h"
#define XRT_HAS_DAC 1
#else
#define XRT_HAS_DAC 0
#endif
#if SOC_SDM_SUPPORTED
#include "driver/sdm.h"
#endif
#if (SOC_I2C_NUM > 1) || (defined(SOC_HP_I2C_NUM) && (SOC_HP_I2C_NUM > 1))
#define XRT_HAS_WIRE1 1
#else
#define XRT_HAS_WIRE1 0
#endif
#ifdef SOC_LEDC_SUPPORT_HS_MODE
#define XRT_LEDC_CH (SOC_LEDC_CHANNEL_NUM * 2)
#else
#define XRT_LEDC_CH (SOC_LEDC_CHANNEL_NUM)
#endif
#define XRT_LEDC_BITS ((SOC_LEDC_TIMER_BIT_WIDTH) > 14 ? 14 : (SOC_LEDC_TIMER_BIT_WIDTH))

static portMUX_TYPE evMux = portMUX_INITIALIZER_UNLOCKED;
static volatile uint32_t evCount[32];
static volatile uint32_t* evBits = nullptr;   // -> hal.eventBits
static SemaphoreHandle_t evSem = nullptr;     // despierta al interprete si esta en delay()

static void ARDUINO_ISR_ATTR postEvent(int slot) {
  portENTER_CRITICAL_ISR(&evMux);
  evCount[slot] = evCount[slot] + 1;
  *evBits = *evBits | (1u << slot);
  portEXIT_CRITICAL_ISR(&evMux);
  if (evSem) {
    BaseType_t woken = pdFALSE;
    xSemaphoreGiveFromISR(evSem, &woken);
    if (woken == pdTRUE) portYIELD_FROM_ISR();
  }
}

// Interrupciones de pines (attachInterrupt) y contadores de pulsos
struct PinIrq {
  volatile uint32_t count;
  volatile int8_t slot;   // evento del programa (-1 = solo cuenta)
  bool active;
  bool counter;
};
static PinIrq pinIrq[SOC_GPIO_PIN_COUNT];

static void ARDUINO_ISR_ATTR pinIsr(void* arg) {
  PinIrq* p = (PinIrq*)arg;
  p->count = p->count + 1;
  int s = p->slot;
  if (s >= 0) postEvent(s);
}

// Temporizadores del programa (timerBegin...)
static const int MAX_UTIMERS = 4;
struct UserTimer {
  hw_timer_t* t;
  volatile int8_t slot;
  volatile bool armed;
  volatile bool duty;   // este temporizador aplica las tablas de duty (interrupcion acelerada)
  bool warned;
  bool alarmOn;
  bool reload;
  uint64_t alarm;
};
static UserTimer utm[MAX_UTIMERS];

// Tablas de duty (SPWM): en cada tick se pone en cada canal LEDC la muestra siguiente
// de su tabla. ledc_set_duty + ledc_update_duty se pueden usar en una interrupcion si el
// canal no tiene fade (por eso se desinstala el fade al empezar).
struct DutyTrack { uint8_t mode, ch; uint32_t* tab; int len; volatile int pos; };
static const int DT_MAX = 8;
static DutyTrack dtk[DT_MAX];
static volatile int ndtk = 0;
static volatile bool dtOn = false;
static hw_timer_t* dtTimer = nullptr;
static uint32_t dtRes = 0;

static void dutyStep() {
  int n = ndtk;
  for (int k = 0; k < n; k++) {
    DutyTrack& t = dtk[k];
    int p = t.pos;
    uint32_t v = t.tab[p];
    if (++p >= t.len) p = 0;
    t.pos = p;
    ledc_set_duty((ledc_mode_t)t.mode, (ledc_channel_t)t.ch, v);
    ledc_update_duty((ledc_mode_t)t.mode, (ledc_channel_t)t.ch);
  }
}

static void ARDUINO_ISR_ATTR dtIsr() {
  if (dtOn) dutyStep();
}

static void ARDUINO_ISR_ATTR userTimerIsr(void* arg) {
  UserTimer* u = (UserTimer*)arg;
  if (u->duty) {
    if (u->armed && dtOn) dutyStep();
    return;
  }
  int s = u->slot;
  if (u->armed && s >= 0) postEvent(s);
}

// Generador de ondas (senoidal, triangular, diente de sierra) por DDS:
// un temporizador saca 40000 muestras por segundo por el DAC (ESP32: pines
// 25 y 26) o por el modulador sigma-delta en cualquier otro pin.
static const uint32_t DDS_RATE = 40000;
static const int DDS_MAX = 4;
enum { DDS_OFF = 0, DDS_DAC = 1, DDS_SDM = 2 };
struct DdsChan {
  volatile uint8_t kind;
  uint8_t dacCh;
  int8_t pin;
  void* sdm;
  volatile uint32_t phase;
  volatile uint32_t step;
  uint8_t table[256];
};
static DdsChan dds[DDS_MAX];
static hw_timer_t* ddsTimer = nullptr;

static void ARDUINO_ISR_ATTR ddsIsr() {
  for (int c = 0; c < DDS_MAX; c++) {
    DdsChan& d = dds[c];
    uint8_t k = d.kind;
    if (k == DDS_OFF) continue;
    uint32_t ph = d.phase + d.step;
    d.phase = ph;
    uint8_t v = d.table[ph >> 24];
#if XRT_HAS_DAC
    if (k == DDS_DAC) {
      dac_ll_update_output_value((dac_channel_t)d.dacCh, v);
      continue;
    }
#endif
#if SOC_SDM_SUPPORTED
    if (k == DDS_SDM) {
#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(6, 0, 0)
      sdm_channel_set_pulse_density((sdm_channel_handle_t)d.sdm, (int8_t)((int)v - 128));
#else
      sdm_channel_set_duty((sdm_channel_handle_t)d.sdm, (int8_t)((int)v - 128));
#endif
    }
#endif
  }
}

// Reproductor de secuencias (patternStart): un temporizador cambia varios pines
// a la vez, con una sola escritura en el registro de salida del GPIO.
struct PatMask { uint32_t set0, set1; };
struct PatState {
  volatile bool on;
  uint8_t* seq;
  PatMask* lut;
  int len;
  volatile int pos;
  uint32_t mask0, mask1;   // pines de la secuencia (0-31 y 32-63)
};
static PatState pat = {false, nullptr, nullptr, 0, 0, 0, 0};
static hw_timer_t* patTimer = nullptr;
static uint32_t patRes = 0;

static void ARDUINO_ISR_ATTR patIsr() {
  if (!pat.on) return;
  int p = pat.pos;
  const PatMask m = pat.lut[pat.seq[p]];
  if (++p >= pat.len) p = 0;
  pat.pos = p;
  REG_WRITE(GPIO_OUT_REG, (REG_READ(GPIO_OUT_REG) & ~pat.mask0) | m.set0);
#ifdef GPIO_OUT1_REG
  if (pat.mask1) REG_WRITE(GPIO_OUT1_REG, (REG_READ(GPIO_OUT1_REG) & ~pat.mask1) | m.set1);
#endif
}

static int dacChannelOf(int pin) {
#if CONFIG_IDF_TARGET_ESP32
  if (pin == 25) return 0;
  if (pin == 26) return 1;
#elif CONFIG_IDF_TARGET_ESP32S2
  if (pin == 17) return 0;
  if (pin == 18) return 1;
#endif
  (void)pin;
  return -1;
}

static ledc_channel_handle_t* ledcBus(int pin) {
  if (pin < 0 || pin >= SOC_GPIO_PIN_COUNT) return nullptr;
  return (ledc_channel_handle_t*)perimanGetPinBus((uint8_t)pin, ESP32_BUS_TYPE_LEDC);
}

static TwoWire* wireBus(int b) {
#if XRT_HAS_WIRE1
  if (b == 1) return &Wire1;
#endif
  return b == 0 ? &Wire : nullptr;
}

// ---------------------------------------------------------------------
//  Hardware para el interprete
// ---------------------------------------------------------------------
class EspHal : public minic::Hal {
 public:
  uint64_t outPins = 0, pwmPins = 0, tonePins = 0, rgbPins = 0;
  volatile uint8_t dacLast[2] = {0, 0};   // ultimo valor de dacWrite (para el osciloscopio)
  bool rgbUsed = false;
  uint32_t lastYield = 0;
  char perr[120];
  char nerr[160];

  // estado de las librerias
  struct ChCfg { uint32_t freq; uint8_t res; bool setup; uint64_t pins; int64_t duty; };
  ChCfg chCfg[XRT_LEDC_CH];
  bool chMode = false;                 // el programa usa la API 2.x (ledcSetup/canales)
  uint32_t awFreq = 1000;
  uint8_t awRes = 8;
  uint32_t pinAwFreq[64];
  uint8_t pinAwRes[64];
  struct ServoCh { int8_t pin; uint16_t minUs, maxUs, us; };
  ServoCh servos[16];
  uint32_t slotUsed = 0;
  uint32_t idfCh[2] = {0, 0};          // canales LEDC configurados con la API de ESP-IDF
  bool idfFade = false;
  bool wireUsed[2] = {false, false};
  bool spiUsed = false;
  uint32_t bootCpuMhz = 0;

  EspHal() {
    evBits = &eventBits;
    clearTables();
  }

  void clearTables() {
    for (int c = 0; c < XRT_LEDC_CH; c++) { chCfg[c] = ChCfg{0, 0, false, 0, -1}; }
    chMode = false;
    awFreq = 1000;
    awRes = 8;
    memset(pinAwFreq, 0, sizeof pinAwFreq);
    memset(pinAwRes, 0, sizeof pinAwRes);
    for (int s = 0; s < 16; s++) servos[s] = ServoCh{-1, 544, 2400, 1500};
  }

  static bool isRgb(int pin) {
#ifdef RGB_BUILTIN
    return pin == RGB_BUILTIN;
#else
    (void)pin;
    return false;
#endif
  }

  const char* pinError(int pin, bool output) override {
    if (isRgb(pin)) return nullptr;
    bool valid = pin >= 0 && pin < SOC_GPIO_PIN_COUNT;
#ifdef GPIO_IS_VALID_GPIO
    if (valid) valid = GPIO_IS_VALID_GPIO(pin);
#endif
    if (!valid) { snprintf(perr, sizeof perr, "el pin %d no existe en este ESP32", pin); return perr; }
#if CONFIG_IDF_TARGET_ESP32
    if (pin >= 6 && pin <= 11) { snprintf(perr, sizeof perr, "el pin %d es de la memoria flash (los 6 a 11 no se pueden usar); prueba 25, 26, 27, 32 o 33", pin); return perr; }
    if (output && pin >= 34) { snprintf(perr, sizeof perr, "el pin %d solo puede usarse como entrada", pin); return perr; }
#elif CONFIG_IDF_TARGET_ESP32S3 || CONFIG_IDF_TARGET_ESP32S2
    if (pin >= 26 && pin <= 32) { snprintf(perr, sizeof perr, "el pin %d esta reservado para la memoria flash/PSRAM", pin); return perr; }
#elif CONFIG_IDF_TARGET_ESP32C3
    if (pin >= 12 && pin <= 17) { snprintf(perr, sizeof perr, "el pin %d esta reservado para la memoria flash", pin); return perr; }
#elif CONFIG_IDF_TARGET_ESP32C6
    if (pin >= 24 && pin <= 30) { snprintf(perr, sizeof perr, "el pin %d esta reservado para la memoria flash", pin); return perr; }
    if (pin == 12 || pin == 13) { snprintf(perr, sizeof perr, "el pin %d es del USB (D-/D+): si lo usas se corta la conexion", pin); return perr; }
#endif
#if XRT_LCD
    if (pin == LCD_MOSI || pin == LCD_SCLK || pin == LCD_CS || pin == LCD_DC || pin == LCD_RST || pin == LCD_BL) {
      snprintf(perr, sizeof perr, "el pin %d lo usa la pantalla de la placa", pin);
      return perr;
    }
#endif
#if XRT_E32
    if (pin == LCD_MISO) { snprintf(perr, sizeof perr, "el pin %d lo usa la pantalla de la placa", pin); return perr; }
    if (pin == TP_CLK || pin == TP_DIN || pin == TP_DOUT || pin == TP_CS || pin == TP_IRQ) {
      snprintf(perr, sizeof perr, "el pin %d lo usa el tactil de la pantalla", pin);
      return perr;
    }
    if (pin == SD_CS || pin == SD_SCK || pin == SD_MISO || pin == SD_MOSI) {
      snprintf(perr, sizeof perr, "el pin %d es de la tarjeta SD (18, 19 y 23 se usan con SPI.begin())", pin);
      return perr;
    }
    if ((pin == E32_SPI_CS || pin == E32_EXP) && masterCableOn.load()) {
      snprintf(perr, sizeof perr, "el pin %d es del cable con el esclavo", pin);
      return perr;
    }
#else
    if (pin >= 0 && (pin == linkRxPin.load() || pin == linkTxPin.load())) {
      snprintf(perr, sizeof perr, "el pin %d es del cable con el maestro (cambialo en MAESTRO / ESCLAVO)", pin);
      return perr;
    }
#endif
    (void)output;
    return nullptr;
  }

  void markOut(int pin) {
    if (isRgb(pin)) rgbUsed = true;
    else if (pin >= 0 && pin < 64) outPins |= (1ULL << pin);
  }

  void pinMode(int pin, int mode) override {
    uint8_t m = INPUT;
    switch (mode) {
      case minic::MC_OUTPUT: m = OUTPUT; markOut(pin); break;
      case minic::MC_OUTPUT_OPEN_DRAIN: m = OUTPUT_OPEN_DRAIN; markOut(pin); break;
      case minic::MC_INPUT_PULLUP: m = INPUT_PULLUP; break;
      case minic::MC_INPUT_PULLDOWN: m = INPUT_PULLDOWN; break;
      default: m = INPUT; break;
    }
    ::pinMode(pin, m);
  }
  void digitalWrite(int pin, int v) override { markOut(pin); ::digitalWrite(pin, v ? HIGH : LOW); }
  int digitalRead(int pin) override { return ::digitalRead(pin); }
  int analogRead(int pin) override { return ::analogRead(pin); }
  void analogWrite(int pin, int v) override {
    if (v < 0) v = 0;
    if (pin < 0 || pin >= SOC_GPIO_PIN_COUNT || pin >= 64) { ::analogWrite(pin, v); return; }
    pwmPins |= (1ULL << pin);
    outPins |= (1ULL << pin);
    ledc_channel_handle_t* b = ledcBus(pin);
    uint8_t res;
    if (b) {
      res = b->channel_resolution;
    } else {
      res = pinAwRes[pin] ? pinAwRes[pin] : awRes;
      ::analogWriteResolution(pin, res);   // pin sin PWM: fija la resolucion y la frecuencia del siguiente
      ::analogWriteFrequency(pin, pinAwFreq[pin] ? pinAwFreq[pin] : awFreq);
    }
    int maxv = (1 << res) - 1;
    if (v > maxv) v = maxv;
    ::analogWrite(pin, v);
  }
  void analogReadResolution(int bits) override { ::analogReadResolution(bits); }
  void dacWrite(int pin, int v) override {
#if XRT_HAS_DAC
    stopDds(pin);
    markOut(pin);
    if (dacChannelOf(pin) >= 0) dacLast[dacChannelOf(pin)] = (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : v));
    ::dacWrite(pin, (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : v)));
#else
    (void)pin; (void)v;
    write("[X-RTbox] dacWrite no existe en este ESP32 (no tiene DAC)\r\n", 58);
#endif
  }
  int touchRead(int pin) override {
#if CONFIG_IDF_TARGET_ESP32 || CONFIG_IDF_TARGET_ESP32S2 || CONFIG_IDF_TARGET_ESP32S3
    return (int)::touchRead(pin);
#else
    (void)pin;
    return 0;
#endif
  }
  void tone(int pin, unsigned freq, unsigned long dur) override {
    if (pin >= 0 && pin < 64) { tonePins |= (1ULL << pin); outPins |= (1ULL << pin); }
    ::tone(pin, freq, dur);
  }
  void noTone(int pin) override { ::noTone(pin); }
  unsigned long pulseIn(int pin, int state, unsigned long timeoutUs) override {
    return ::pulseIn(pin, state ? HIGH : LOW, timeoutUs);
  }
  uint32_t millis() override { return ::millis(); }
  uint32_t micros() override { return ::micros(); }
  void delayMs(uint32_t ms) override {
    // espera, pero se despierta en cuanto llega una interrupcion
    if (!eventBits && ms) {
      if (evSem) xSemaphoreTake(evSem, pdMS_TO_TICKS(ms));
      else ::delay(ms);
    }
    lastYield = ::millis();
  }
  void delayUs(uint32_t us) override { ::delayMicroseconds(us); }
  void write(const char* s, size_t n) override {
    if (Serial) Serial.write((const uint8_t*)s, n);
    if (bleConnected.load()) consoleOut.write(s, n);
    linkWrite(s, n);
  }
  // La tarea de comunicacion pasa aqui lo que llega por USB o Bluetooth
  int available() override { return (int)progInput.size(); }
  int read() override {
    char c;
    if (progInput.read(&c, 1) == 1) return (unsigned char)c;
    return -1;
  }
  int peek() override { return progInput.peek(); }
  void yield() override {
    // deja correr al resto del sistema de vez en cuando (watchdog)
    uint32_t now = ::millis();
    if (now - lastYield >= 200) {
      vTaskDelay(1);
      lastYield = ::millis();
    }
  }
  uint32_t entropy() override { return esp_random(); }
  int ledBuiltin() override {
#if XRT_E32
    return E32_LED_B;   // LED azul (se enciende con LOW)
#elif defined(LED_BUILTIN)
    return LED_BUILTIN;
#else
    return 2;
#endif
  }

  int pinConstant(const std::string& n) override {
#if XRT_E32
    // ESP32-32E: SPI del conector y la SD (CS del conector en 27), LED RGB, altavoz y bateria
    if (n == "MOSI") return SD_MOSI;
    if (n == "MISO") return SD_MISO;
    if (n == "SCK") return SD_SCK;
    if (n == "SS") return E32_SPI_CS;
    if (n == "SD_CS") return SD_CS;
    if (n == "LED_RED" || n == "LED_R") return E32_LED_R;
    if (n == "LED_GREEN" || n == "LED_G") return E32_LED_G;
    if (n == "LED_BLUE" || n == "LED_B") return E32_LED_B;
    if (n == "SPEAKER" || n == "DAC_SPEAKER") return E32_SPK;
    if (n == "SPEAKER_EN" || n == "AUDIO_EN") return E32_SPK_EN;
    if (n == "BAT_ADC") return E32_BAT;
    if (n == "LCD_BL") return LCD_BL;
    if (n == "LCD_WIDTH") return LCD_W;
    if (n == "LCD_HEIGHT") return LCD_H;
#endif
#if XRT_WS147
    // en esta placa el SPI es el de la pantalla y la tarjeta TF; el I2C va en 19/18 (los 22 y 21 son de la pantalla)
    if (n == "SDA") return 19;
    if (n == "SCL") return 18;
    if (n == "MOSI") return LCD_MOSI;
    if (n == "MISO") return TF_MISO;
    if (n == "SCK") return LCD_SCLK;
    if (n == "SS" || n == "TF_CS") return TF_CS;
    if (n == "LCD_BL") return LCD_BL;
    if (n == "LCD_WIDTH") return LCD_W;
    if (n == "LCD_HEIGHT") return LCD_H;
#endif
#if defined(ARDUINO_ADAFRUIT_FEATHER_ESP32C6)
    static const int8_t fa[7] = {1, 4, 6, 5, 3, 2, 0};   // A0..A6 de la Feather
    if (n.size() == 2 && n[0] == 'A' && n[1] >= '0' && n[1] <= '6') return fa[n[1] - '0'];
#endif
#ifdef PIN_NEOPIXEL
    if (n == "PIN_NEOPIXEL" || n == "NEOPIXEL") return PIN_NEOPIXEL;
#endif
#ifdef RGB_BUILTIN
    if (n == "RGB_BUILTIN") return RGB_BUILTIN;
#endif
#ifdef NEOPIXEL_I2C_POWER
    if (n == "NEOPIXEL_I2C_POWER") return NEOPIXEL_I2C_POWER;
#endif
    if (n == "SDA") return SDA;
    if (n == "SCL") return SCL;
    if (n == "MOSI") return MOSI;
    if (n == "MISO") return MISO;
    if (n == "SCK") return SCK;
    if (n == "SS") return SS;
    if (n == "TX") return TX;
    if (n == "RX") return RX;
    // ESP-IDF: valores que cambian segun el chip
    if (n == "LEDC_LOW_SPEED_MODE") return LEDC_LOW_SPEED_MODE;
#if SOC_LEDC_SUPPORT_HS_MODE
    if (n == "LEDC_HIGH_SPEED_MODE") return LEDC_HIGH_SPEED_MODE;
#else
    if (n == "LEDC_HIGH_SPEED_MODE") return LEDC_LOW_SPEED_MODE;   // este chip solo tiene el modo de baja velocidad
#endif
    if (n == "LEDC_SPEED_MODE_MAX") return LEDC_SPEED_MODE_MAX;
    if (n == "LEDC_CHANNEL_MAX") return LEDC_CHANNEL_MAX;
    if (n == "LEDC_TIMER_MAX") return LEDC_TIMER_MAX;
    if (n == "LEDC_TIMER_BIT_MAX") return LEDC_TIMER_BIT_MAX;
    if (n == "LEDC_AUTO_CLK") return (int)LEDC_AUTO_CLK;
    if (n == "LEDC_USE_RC_FAST_CLK" || n == "LEDC_USE_RTC8M_CLK") return (int)LEDC_USE_RC_FAST_CLK;
#if SOC_LEDC_SUPPORT_APB_CLOCK
    if (n == "LEDC_USE_APB_CLK") return (int)LEDC_USE_APB_CLK;
#endif
#if SOC_LEDC_SUPPORT_REF_TICK
    if (n == "LEDC_USE_REF_TICK") return (int)LEDC_USE_REF_TICK;
#endif
#if SOC_LEDC_SUPPORT_XTAL_CLOCK
    if (n == "LEDC_USE_XTAL_CLK") return (int)LEDC_USE_XTAL_CLK;
#endif
#if SOC_LEDC_SUPPORT_PLL_DIV_CLOCK
    if (n == "LEDC_USE_PLL_DIV_CLK") return (int)LEDC_USE_PLL_DIV_CLK;
#endif
#if CONFIG_IDF_TARGET_ESP32
    if (n == "DAC1") return 25;
    if (n == "DAC2") return 26;
#elif CONFIG_IDF_TARGET_ESP32S2
    if (n == "DAC1") return 17;
    if (n == "DAC2") return 18;
#endif
    if (n.size() >= 2 && n.size() <= 3 && n[0] == 'A' && isdigit((unsigned char)n[1]) &&
        (n.size() == 2 || isdigit((unsigned char)n[2]))) {
      int ch = atoi(n.c_str() + 1);
      int p = analogChannelToDigitalPin((uint8_t)ch);
      if (p >= 0) return p;
    }
    return -1;
  }

  // ---- eventos (interrupciones) ----
  uint32_t takeEvents() override {
    portENTER_CRITICAL(&evMux);
    uint32_t b = eventBits;
    eventBits = 0;
    portEXIT_CRITICAL(&evMux);
    return b;
  }
  uint32_t takeEventCount(int s) override {
    if (s < 0 || s >= 32) return 0;
    portENTER_CRITICAL(&evMux);
    uint32_t c = evCount[s];
    evCount[s] = 0;
    portEXIT_CRITICAL(&evMux);
    return c;
  }
  int allocSlot() {
    for (int s = 0; s < 32; s++) {
      if (slotUsed & (1u << s)) continue;
      slotUsed |= 1u << s;
      portENTER_CRITICAL(&evMux);
      evCount[s] = 0;
      eventBits = eventBits & ~(1u << s);
      portEXIT_CRITICAL(&evMux);
      return s;
    }
    return -1;
  }
  void freeSlot(int s) {
    if (s < 0 || s >= 32) return;
    slotUsed &= ~(1u << s);
    portENTER_CRITICAL(&evMux);
    evCount[s] = 0;
    eventBits = eventBits & ~(1u << s);
    portEXIT_CRITICAL(&evMux);
  }

  std::string nativeStr(int fn) override {
    if (fn == minic::NS_CHIP_MODEL) return std::string(ESP.getChipModel());
    if (fn == minic::NS_SDK_VERSION) return std::string(ESP.getSdkVersion());
    return std::string();
  }

  double nfail(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(nerr, sizeof nerr, fmt, ap);
    va_end(ap);
    nativeError = nerr;
    return 0;
  }
  bool pinOk(int pin, bool out) {
    const char* e = pinError(pin, out);
    if (e) { nativeError = e; return false; }
    if (pin < 0 || pin >= SOC_GPIO_PIN_COUNT) { nativeError = "este pin no sirve para esto"; return false; }
    return true;
  }
  void unlinkChannels(int pin) {
    for (int c = 0; c < XRT_LEDC_CH; c++) chCfg[c].pins &= ~(1ULL << pin);
  }
  void releaseLedc(int pin) {
    if (ledcBus(pin)) ::ledcDetach((uint8_t)pin);
    unlinkChannels(pin);
  }
  bool badRes(uint32_t freq, int res) {
    if (freq < 1) { nfail("la frecuencia debe ser mayor que 0"); return true; }
    if (res < 1 || res > SOC_LEDC_TIMER_BIT_WIDTH) { nfail("la resolucion debe estar entre 1 y %d bits", SOC_LEDC_TIMER_BIT_WIDTH); return true; }
    if ((double)freq * (double)(1UL << res) > 80000000.0) {
      nfail("con %d bits la frecuencia maxima es %lu Hz (baja la resolucion)", res, (unsigned long)(80000000UL >> res));
      return true;
    }
    return false;
  }
  // En la API 2.x el primer argumento es un canal; en la 3.x es un pin.
  int ledcTarget(int x) {
    if (chMode && x >= 0 && x < XRT_LEDC_CH && chCfg[x].setup) {
      if (!chCfg[x].pins) return -2;
      return __builtin_ctzll(chCfg[x].pins);
    }
    return x;
  }
  int ledcTargetOrFail(int x) {
    int p = ledcTarget(x);
    if (p == -2) { nfail("el canal %d no tiene ningun pin: usa ledcAttachPin(pin, %d)", x, x); return -1; }
    return p;
  }

  // ---- generadores ----
  int ddsFind(int pin) {
    for (int c = 0; c < DDS_MAX; c++)
      if (dds[c].kind != DDS_OFF && dds[c].pin == pin) return c;
    return -1;
  }
  void stopDds(int pin) {
    int c = ddsFind(pin);
    if (c < 0) return;
    dds[c].kind = DDS_OFF;
    dds[c].pin = -1;
    ::pinMode(pin, OUTPUT);     // libera el DAC / sigma-delta del pin
    ::digitalWrite(pin, LOW);
    bool any = false;
    for (int k = 0; k < DDS_MAX; k++) any = any || dds[k].kind != DDS_OFF;
    if (!any && ddsTimer) {
      ::timerEnd(ddsTimer);
      ddsTimer = nullptr;
    }
  }
  double startWave(int fn, const double* a, int n) {
    int pin = (int)a[0];
    double f = a[1];
    double amp = n > 2 ? a[2] : 1.65;
    double off = n > 3 ? a[3] : 1.65;
    if (!(f > 0) || f > DDS_RATE / 4) return nfail("la frecuencia debe estar entre 0 y %lu Hz (para mas usa signalSquare)", (unsigned long)(DDS_RATE / 4));
    if (amp < 0) return nfail("la amplitud no puede ser negativa");
    uint8_t tab[256];
    for (int i = 0; i < 256; i++) {
      double w;
      if (fn == minic::NF_SIG_SINE) w = sin(2.0 * M_PI * i / 256.0);
      else if (fn == minic::NF_SIG_TRIANGLE) w = i < 128 ? -1.0 + i / 64.0 : 3.0 - i / 64.0;
      else w = -1.0 + i / 127.5;
      double v = (off + amp * w) * 255.0 / 3.3;
      tab[i] = (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : lround(v)));
    }
    int c = ddsFind(pin);
    if (c < 0) {
      for (int k = 0; k < DDS_MAX && c < 0; k++)
        if (dds[k].kind == DDS_OFF) c = k;
      if (c < 0) return nfail("como maximo %d senales a la vez", DDS_MAX);
    }
    uint8_t kind = dds[c].kind;
    dds[c].kind = DDS_OFF;
    if (kind == DDS_OFF) {
      releaseLedc(pin);
      int dch = dacChannelOf(pin);
      if (dch >= 0) {
#if XRT_HAS_DAC
        if (!::dacWrite((uint8_t)pin, tab[0])) return nfail("no se pudo activar el DAC del pin %d", pin);
        dds[c].dacCh = (uint8_t)dch;
        kind = DDS_DAC;
#endif
      } else {
#if SOC_SDM_SUPPORTED
        bool ok = ::sigmaDeltaAttach((uint8_t)pin, 10000000) || ::sigmaDeltaAttach((uint8_t)pin, 1000000) ||
                  ::sigmaDeltaAttach((uint8_t)pin, 312500);
        void* h = ok ? perimanGetPinBus((uint8_t)pin, ESP32_BUS_TYPE_SIGMADELTA) : nullptr;
        if (!h) return nfail("no se pudo usar el modulador sigma-delta en el pin %d (no quedan canales)", pin);
        dds[c].sdm = h;
        kind = DDS_SDM;
#else
        return nfail("el pin %d no puede sacar esta senal en este ESP32", pin);
#endif
      }
    }
    memcpy(dds[c].table, tab, sizeof tab);
    uint32_t step = (uint32_t)llround(f * 4294967296.0 / (double)DDS_RATE);
    dds[c].step = step;
    dds[c].pin = (int8_t)pin;
    markOut(pin);
    if (!ddsTimer) {
      ddsTimer = ::timerBegin(1000000);
      if (!ddsTimer) {
        ::pinMode(pin, OUTPUT);
        return nfail("no queda ningun temporizador libre para el generador");
      }
      ::timerAttachInterrupt(ddsTimer, ddsIsr);
      ::timerAlarm(ddsTimer, 1000000 / DDS_RATE, true, 0);
    }
    dds[c].kind = kind;
    return (double)step * (double)DDS_RATE / 4294967296.0;
  }
  double startSquare(const double* a, int n) {
    int pin = (int)a[0];
    double f = a[1];
    double duty = n > 2 ? a[2] : 50.0;
    if (!(f >= 1) || f > 40000000.0) return nfail("la frecuencia debe estar entre 1 Hz y 40 MHz");
    if (duty < 0 || duty > 100) return nfail("el ciclo de trabajo va de 0 a 100 (%%)");
    stopDds(pin);
    releaseLedc(pin);
    uint32_t fi = (uint32_t)lround(f);
    int res = XRT_LEDC_BITS;
    while (res > 1 && (double)fi * (double)(1UL << res) > 80000000.0) res--;
    bool ok = false;
    for (; res >= 1 && !ok; ) {
      ok = ::ledcAttach((uint8_t)pin, fi, (uint8_t)res);
      if (!ok) res--;
    }
    if (!ok) return nfail("no se pudo generar %lu Hz en el pin %d (no quedan temporizadores PWM libres)", (unsigned long)fi, pin);
    markOut(pin);
    uint32_t full = 1UL << res;
    uint32_t d = (uint32_t)lround(duty / 100.0 * full);
    if (d >= full) d = full;
    ::ledcWrite((uint8_t)pin, d);
    return (double)::ledcReadFreq((uint8_t)pin);
  }

  // ---- ESP-IDF ----
  bool idfMode(int m) {
    if (m >= 0 && m < LEDC_SPEED_MODE_MAX) return true;
#if SOC_LEDC_SUPPORT_HS_MODE
    nfail("speed_mode no valido: usa LEDC_LOW_SPEED_MODE o LEDC_HIGH_SPEED_MODE");
#else
    nfail("speed_mode no valido: usa LEDC_LOW_SPEED_MODE");
#endif
    return false;
  }
  bool idfChan(int c) {
    if (c >= 0 && c < LEDC_CHANNEL_MAX) return true;
    nfail("canal no valido (de LEDC_CHANNEL_0 a LEDC_CHANNEL_%d)", LEDC_CHANNEL_MAX - 1);
    return false;
  }
  bool idfTimer(int t) {
    if (t >= 0 && t < LEDC_TIMER_MAX) return true;
    nfail("temporizador no valido (de LEDC_TIMER_0 a LEDC_TIMER_%d)", LEDC_TIMER_MAX - 1);
    return false;
  }
  void idfEnsureFade() {
    if (idfFade) return;
    if (ledc_fade_func_install(0) == ESP_OK) idfFade = true;
  }
  void idfTakePin(int gpio, bool out) {   // el pin pasa a la API de ESP-IDF
    stopDds(gpio);
    releaseLedc(gpio);
    if (out) markOut(gpio);
  }

  // ---- registros del GPIO ----
  uint32_t gpioSafeMask(int bank) {   // pines que el programa puede tocar (no los de la memoria flash)
    uint32_t m = 0;
    for (int k = 0; k < 32; k++) {
      int p = bank * 32 + k;
      if (p < SOC_GPIO_PIN_COUNT && pinError(p, true) == nullptr) m |= 1u << k;
    }
    return m;
  }
  bool gpioReg(int r, uint32_t& addr) {
    switch (r) {
      case 0: addr = GPIO_OUT_REG; return true;
      case 1: addr = GPIO_OUT_W1TS_REG; return true;
      case 2: addr = GPIO_OUT_W1TC_REG; return true;
      case 3: addr = GPIO_ENABLE_REG; return true;
      case 4: addr = GPIO_ENABLE_W1TS_REG; return true;
      case 5: addr = GPIO_ENABLE_W1TC_REG; return true;
      case 6: addr = GPIO_IN_REG; return true;
#ifdef GPIO_OUT1_REG
      case 7: addr = GPIO_OUT1_REG; return true;
      case 8: addr = GPIO_OUT1_W1TS_REG; return true;
      case 9: addr = GPIO_OUT1_W1TC_REG; return true;
      case 10: addr = GPIO_ENABLE1_REG; return true;
      case 11: addr = GPIO_ENABLE1_W1TS_REG; return true;
      case 12: addr = GPIO_ENABLE1_W1TC_REG; return true;
      case 13: addr = GPIO_IN1_REG; return true;
#endif
      default: break;
    }
    nfail(r >= 7 && r <= 13 ? "este ESP32 no tiene pines del 32 en adelante (usa los registros sin '1')" : "registro GPIO no valido");
    return false;
  }
  double gpioRegWrite(int r, uint32_t v) {
    uint32_t addr;
    if (!gpioReg(r, addr)) return 0;
    int bank = r >= 7 ? 1 : 0;
    uint32_t safe = gpioSafeMask(bank);
    int kind = (r >= 7 ? r - 7 : r);   // 0 out, 1 w1ts, 2 w1tc, 3 enable, 4 enable_w1ts, 5 enable_w1tc, 6 in
    if (kind == 6) return nfail("GPIO.in solo se puede leer");
    if (kind == 3 || kind == 4) {   // habilitar salidas: nunca en los pines de la memoria flash
      uint32_t bad = v & ~safe;
      if (kind == 3) bad &= ~REG_READ(addr);
      if (bad) return nfail("ese valor activa como salida el pin %d, que no se puede usar", bank * 32 + __builtin_ctz(bad));
      for (int k = 0; k < 32; k++)
        if (v & (1u << k)) markOut(bank * 32 + k);
    }
    if (kind == 0 || kind == 3) REG_WRITE(addr, (REG_READ(addr) & ~safe) | (v & safe));
    else REG_WRITE(addr, v & safe);
    return 0;
  }

  // ---- tablas de duty ----
  void dutyUnbindTimers() {
    for (int k = 0; k < MAX_UTIMERS; k++) utm[k].duty = false;
  }
  void stopDuty() {
    dtOn = false;
    dutyUnbindTimers();
    if (dtTimer) { ::timerEnd(dtTimer); dtTimer = nullptr; }
    int n = ndtk;
    ndtk = 0;
    for (int k = 0; k < n; k++) { free(dtk[k].tab); dtk[k].tab = nullptr; }
  }
  void dutyPrepare() {   // el fade del ESP-IDF usa un semaforo que no se puede tomar en una interrupcion
    if (idfFade) { ledc_fade_func_uninstall(); idfFade = false; }
  }
  double dutyTable(int op, int a, int b, const uint32_t* data, int len) override {
    if (op == 0) {
      bool wasOn = dtOn;
      dtOn = false;
      int n = ndtk;
      ndtk = 0;
      for (int k = 0; k < n; k++) { free(dtk[k].tab); dtk[k].tab = nullptr; }
      (void)wasOn;
      return 0;
    }
    int mode, ch;
    if (op == 2) {
      ledc_channel_handle_t* bus = ledcBus(a);
      if (!bus) return nfail("el pin %d no tiene PWM: usa antes ledcAttach(%d, frecuencia, bits)", a, a);
      mode = bus->channel / SOC_LEDC_CHANNEL_NUM;
      ch = bus->channel % SOC_LEDC_CHANNEL_NUM;
    } else {
      mode = a;
      ch = b;
      if (!idfMode(mode) || !idfChan(ch)) return 0;
    }
    if (ndtk >= DT_MAX) return nfail("como maximo %d tablas a la vez", DT_MAX);
    for (int k = 0; k < ndtk; k++)
      if (dtk[k].mode == mode && dtk[k].ch == ch) return nfail("ese canal ya tiene una tabla");
    uint32_t* t = (uint32_t*)malloc(sizeof(uint32_t) * (size_t)len);
    if (!t) return nfail("no hay memoria para la tabla");
    memcpy(t, data, sizeof(uint32_t) * (size_t)len);
    bool on = dtOn;
    dtOn = false;   // la interrupcion no debe leer la lista mientras cambia
    DutyTrack& d = dtk[ndtk];
    d.mode = (uint8_t)mode;
    d.ch = (uint8_t)ch;
    d.tab = t;
    d.len = len;
    d.pos = 0;
    ndtk = ndtk + 1;
    dtOn = on;
    return ndtk;
  }

  // ---- reproductor de secuencias ----
  void stopPattern() {
    pat.on = false;
    if (patTimer) { ::timerEnd(patTimer); patTimer = nullptr; }
    if (pat.mask0) REG_WRITE(GPIO_OUT_W1TC_REG, pat.mask0);   // los pines quedan a 0
#ifdef GPIO_OUT1_REG
    if (pat.mask1) REG_WRITE(GPIO_OUT1_W1TC_REG, pat.mask1);
#endif
    free(pat.seq);
    free(pat.lut);
    pat.seq = nullptr;
    pat.lut = nullptr;
    pat.mask0 = pat.mask1 = 0;
    pat.len = 0;
  }
  uint64_t patAlarm(double hz) {
    double t = (double)patRes / hz;
    if (t < 1) t = 1;
    return (uint64_t)llround(t);
  }
  double startPattern(const int* pins, int np, const uint8_t* seq, int len, double hz) override {
    if (!(hz > 0) || hz > 100000) return nfail("pasosPorSegundo debe estar entre 0 y 100000");
    stopPattern();
    uint32_t m0 = 0, m1 = 0;
    for (int k = 0; k < np; k++) {
      int p = pins[k];
      if (!pinOk(p, true)) return 0;
      if (p >= 64) return nfail("el pin %d no sirve para la secuencia", p);
      for (int q = 0; q < k; q++)
        if (pins[q] == p) return nfail("el pin %d esta repetido", p);
      stopDds(p);
      releaseLedc(p);
      ::pinMode(p, OUTPUT);
      ::digitalWrite(p, LOW);
      markOut(p);
      if (p < 32) m0 |= 1u << p;
      else m1 |= 1u << (p - 32);
    }
    pat.lut = (PatMask*)malloc(sizeof(PatMask) << np);
    pat.seq = (uint8_t*)malloc((size_t)len);
    if (!pat.lut || !pat.seq) { stopPattern(); return nfail("no hay memoria para la secuencia"); }
    for (int v = 0; v < (1 << np); v++) {
      PatMask m = {0, 0};
      for (int k = 0; k < np; k++) {
        if (!(v & (1 << k))) continue;
        if (pins[k] < 32) m.set0 |= 1u << pins[k];
        else m.set1 |= 1u << (pins[k] - 32);
      }
      pat.lut[v] = m;
    }
    memcpy(pat.seq, seq, (size_t)len);
    pat.len = len;
    pat.pos = 0;
    pat.mask0 = m0;
    pat.mask1 = m1;
    static const uint32_t resList[] = {40000000, 10000000, 1000000};
    for (int k = 0; k < 3 && !patTimer; k++) {
      patTimer = ::timerBegin(resList[k]);
      if (patTimer) patRes = resList[k];
    }
    if (!patTimer) { stopPattern(); return nfail("no queda ningun temporizador libre"); }
    uint64_t alarm = patAlarm(hz);
    ::timerAttachInterrupt(patTimer, patIsr);
    pat.on = true;
    ::timerAlarm(patTimer, alarm, true, 0);
    return (double)patRes / (double)alarm;
  }

  void warnFast(UserTimer& u) {   // el interprete atiende unas pocas miles de interrupciones por segundo
    if (u.duty || u.slot < 0 || u.warned || !u.alarm || !u.reload) return;
    double rate = (double)timerGetFrequency(u.t) / (double)u.alarm;
    if (rate <= 2000) return;
    u.warned = true;
    char m[260];
    int len = snprintf(m, sizeof m,
                       "[X-RTbox] Aviso: esta interrupcion salta %.0f veces por segundo y el interprete solo puede atender "
                       "unas 2000 por segundo: ira con retraso. Para PWM con tablas usa tabla[idx] en la interrupcion "
                       "(se hace por hardware) o pwmTableAdd()/pwmTableStart().\r\n", rate);
    write(m, (size_t)len);
  }

  UserTimer* timerOf(double h) {
    int i = (int)h - 1;
    if (i < 0 || i >= MAX_UTIMERS || !utm[i].t) { nfail("temporizador no valido: usa el valor que devuelve timerBegin()"); return nullptr; }
    return &utm[i];
  }
  ServoCh* servoOf(double h) {
    int i = (int)h - 1;
    if (i < 0 || i >= 16 || servos[i].pin < 0) { nfail("el servo no esta conectado: usa primero .attach(pin)"); return nullptr; }
    return &servos[i];
  }
  void servoWriteUs(ServoCh& s, double us) {
    if (us < s.minUs) us = s.minUs;
    if (us > s.maxUs) us = s.maxUs;
    s.us = (uint16_t)lround(us);
    uint32_t duty = (uint32_t)lround(us * (double)(1UL << XRT_LEDC_BITS) / 20000.0);
    ::ledcWrite((uint8_t)s.pin, duty);
  }

  double native(int fn, const double* a, int n) override {
    using namespace minic;
    switch (fn) {
      // ---------------- PWM (LEDC) ----------------
      case NF_LEDC_ATTACH: case NF_LEDC_ATTACH_CH: {
        int pin = (int)a[0];
        uint32_t f = (uint32_t)lround(a[1]);
        int res = (int)a[2];
        if (badRes(f, res)) return 0;
        stopDds(pin);
        releaseLedc(pin);
        markOut(pin);
        bool ok;
        if (fn == NF_LEDC_ATTACH_CH) {
          int ch = (int)a[3];
          if (ch < 0 || ch >= XRT_LEDC_CH) return nfail("el canal debe estar entre 0 y %d", XRT_LEDC_CH - 1);
          ok = ::ledcAttachChannel((uint8_t)pin, f, (uint8_t)res, (uint8_t)ch);
        } else {
          ok = ::ledcAttach((uint8_t)pin, f, (uint8_t)res);
        }
        if (!ok) return nfail("no se pudo poner %lu Hz con %d bits en el pin %d (no quedan temporizadores PWM: usa la misma frecuencia y resolucion que otro pin)", (unsigned long)f, res, pin);
        return 1;
      }
      case NF_LEDC_SETUP: {
        int ch = (int)a[0];
        uint32_t f = (uint32_t)lround(a[1]);
        int res = (int)a[2];
        if (ch < 0 || ch >= XRT_LEDC_CH) return nfail("el canal debe estar entre 0 y %d", XRT_LEDC_CH - 1);
        if (badRes(f, res)) return 0;
        chMode = true;
        chCfg[ch].freq = f;
        chCfg[ch].res = (uint8_t)res;
        chCfg[ch].setup = true;
        if (chCfg[ch].pins) ::ledcChangeFrequency((uint8_t)__builtin_ctzll(chCfg[ch].pins), f, (uint8_t)res);
        return f;
      }
      case NF_LEDC_ATTACH_PIN: {
        int pin = (int)a[0], ch = (int)a[1];
        if (ch < 0 || ch >= XRT_LEDC_CH || !chCfg[ch].setup) return nfail("usa antes ledcSetup(%d, frecuencia, bits)", ch);
        stopDds(pin);
        releaseLedc(pin);
        markOut(pin);
        if (!::ledcAttachChannel((uint8_t)pin, chCfg[ch].freq, chCfg[ch].res, (uint8_t)ch))
          return nfail("no se pudo conectar el pin %d al canal %d", pin, ch);
        chCfg[ch].pins |= 1ULL << pin;
        if (chCfg[ch].duty >= 0) ::ledcWrite((uint8_t)pin, (uint32_t)chCfg[ch].duty);
        return 0;
      }
      case NF_LEDC_DETACH: {
        int pin = (int)a[0];
        bool had = ledcBus(pin) != nullptr;
        releaseLedc(pin);
        return had;
      }
      case NF_LEDC_WRITE: {
        int x = (int)a[0];
        uint32_t duty = a[1] < 0 ? 0 : (uint32_t)a[1];
        if (chMode && x >= 0 && x < XRT_LEDC_CH && chCfg[x].setup) {
          chCfg[x].duty = duty;
          if (!chCfg[x].pins) return 1;   // se aplicara al conectar el pin
          return ::ledcWrite((uint8_t)__builtin_ctzll(chCfg[x].pins), duty);
        }
        if (!ledcBus(x)) {
          if (!pinOk(x, true)) return 0;
          return nfail("el pin %d no tiene PWM: usa antes ledcAttach(%d, frecuencia, bits)", x, x);
        }
        return ::ledcWrite((uint8_t)x, duty);
      }
      case NF_LEDC_TONE: case NF_LEDC_NOTE: {
        int p = ledcTargetOrFail((int)a[0]);
        if (p < 0) return 0;
        uint32_t f = 0;
        if (fn == NF_LEDC_TONE) {
          f = a[1] < 0 ? 0 : (uint32_t)lround(a[1]);
        } else {
          int note = (int)a[1], oct = (int)a[2];
          if (note < 0 || note > 11 || oct < 0 || oct > 8) return nfail("nota 0..11 (NOTE_C..NOTE_B) y octava 0..8");
          static const uint16_t base[12] = {4186, 4435, 4699, 4978, 5274, 5588, 5920, 6272, 6645, 7040, 7459, 7902};
          f = base[note] >> (8 - oct);
        }
        if (!ledcBus(p)) {
          if (!pinOk(p, true)) return 0;
          if (f == 0) return 0;
          stopDds(p);
          markOut(p);
          if (!::ledcAttach((uint8_t)p, f, 10)) return nfail("no se pudo sacar el tono por el pin %d", p);
        }
        if (fn == NF_LEDC_TONE) return ::ledcWriteTone((uint8_t)p, f);
        return ::ledcWriteNote((uint8_t)p, (note_t)(int)a[1], (uint8_t)a[2]);
      }
      case NF_LEDC_READ: case NF_LEDC_READ_FREQ: {
        int p = ledcTarget((int)a[0]);
        if (p < 0 || !ledcBus(p)) return 0;
        return fn == NF_LEDC_READ ? ::ledcRead((uint8_t)p) : ::ledcReadFreq((uint8_t)p);
      }
      case NF_LEDC_CHANGE_FREQ: {
        int x = (int)a[0];
        int p = ledcTargetOrFail(x);
        if (p < 0) return 0;
        uint32_t f = (uint32_t)lround(a[1]);
        int res = (int)a[2];
        if (badRes(f, res)) return 0;
        if (!ledcBus(p)) return nfail("el pin %d no tiene PWM: usa antes ledcAttach()", p);
        uint32_t got = ::ledcChangeFrequency((uint8_t)p, f, (uint8_t)res);
        if (!got) return nfail("no se pudo cambiar a %lu Hz con %d bits", (unsigned long)f, res);
        if (chMode && x >= 0 && x < XRT_LEDC_CH && chCfg[x].setup) { chCfg[x].freq = f; chCfg[x].res = (uint8_t)res; }
        return got;
      }
      case NF_LEDC_FADE: {
        int pin = (int)a[0];
        if (!ledcBus(pin)) return nfail("el pin %d no tiene PWM: usa antes ledcAttach()", pin);
        return ::ledcFade((uint8_t)pin, (uint32_t)a[1], (uint32_t)a[2], (int)a[3]);
      }
      case NF_AW_FREQ: case NF_AW_RES: {
        bool perPin = n == 2;
        int pin = perPin ? (int)a[0] : -1;
        double v = perPin ? a[1] : a[0];
        if (perPin && (!pinOk(pin, true) || pin >= 64)) return 0;
        if (fn == NF_AW_FREQ) {
          if (!(v >= 1)) return nfail("la frecuencia debe ser mayor que 0");
          if (perPin) pinAwFreq[pin] = (uint32_t)lround(v);
          else awFreq = (uint32_t)lround(v);
        } else {
          if (v < 1 || v > SOC_LEDC_TIMER_BIT_WIDTH) return nfail("la resolucion debe estar entre 1 y %d bits", SOC_LEDC_TIMER_BIT_WIDTH);
          if (perPin) pinAwRes[pin] = (uint8_t)v;
          else awRes = (uint8_t)v;
        }
        // aplica el cambio a los pines que ya estan sacando analogWrite
        for (int p = 0; p < SOC_GPIO_PIN_COUNT && p < 64; p++) {
          if (perPin ? p != pin : (!(pwmPins & (1ULL << p)))) continue;
          ledc_channel_handle_t* b = ledcBus(p);
          if (!b) continue;
          uint32_t f = fn == NF_AW_FREQ ? (uint32_t)lround(v) : b->freq_hz;
          uint8_t r = fn == NF_AW_RES ? (uint8_t)v : b->channel_resolution;
          if (!perPin && ((fn == NF_AW_FREQ && pinAwFreq[p]) || (fn == NF_AW_RES && pinAwRes[p]))) continue;
          if (!::ledcChangeFrequency((uint8_t)p, f, r)) return nfail("no se puede poner %lu Hz con %d bits", (unsigned long)f, r);
        }
        return 0;
      }

      // ---------------- generadores de senal ----------------
      case NF_SIG_SINE: case NF_SIG_TRIANGLE: case NF_SIG_SAW:
        return startWave(fn, a, n);
      case NF_SIG_SQUARE:
        return startSquare(a, n);
      case NF_SIG_STOP: {
        int pin = (int)a[0];
        if (ddsFind(pin) >= 0) { stopDds(pin); return 0; }
        if (ledcBus(pin)) {
          releaseLedc(pin);
          ::pinMode(pin, OUTPUT);
          ::digitalWrite(pin, LOW);
        }
        return 0;
      }
      case NF_DAC_DISABLE: {
        int pin = (int)a[0];
#if XRT_HAS_DAC
        if (ddsFind(pin) >= 0) stopDds(pin);
        ::dacDisable((uint8_t)pin);
        return 0;
#else
        (void)pin;
        return nfail("este ESP32 no tiene DAC");
#endif
      }

      // ---------------- contadores y medida ----------------
      case NF_CNT_START: {
        int pin = (int)a[0];
        int mode = n > 1 ? (int)a[1] : RISING;
        if (mode < 1 || mode > 3) return nfail("el modo debe ser RISING, FALLING o CHANGE");
        PinIrq& q = pinIrq[pin];
        if (q.active) { q.counter = true; return 0; }
        q.count = 0;
        q.slot = -1;
        q.counter = true;
        q.active = true;
        ::attachInterruptArg((uint8_t)pin, pinIsr, &q, mode);
        return 1;
      }
      case NF_CNT_READ: {
        int pin = (int)a[0];
        return pinIrq[pin].active ? (double)pinIrq[pin].count : 0.0;
      }
      case NF_CNT_RESET:
        pinIrq[(int)a[0]].count = 0;
        return 0;
      case NF_CNT_STOP: {
        int pin = (int)a[0];
        PinIrq& q = pinIrq[pin];
        q.counter = false;
        if (q.active && q.slot < 0) {
          ::detachInterrupt((uint8_t)pin);
          q.active = false;
        }
        return 0;
      }
      case NF_PULSEIN_LONG: {
        unsigned long to = n > 2 ? (unsigned long)a[2] : 1000000UL;
        return (double)::pulseInLong((uint8_t)a[0], a[1] != 0 ? HIGH : LOW, to);
      }
      case NF_PIN_EVENT_ATTACH: {
        int pin = (int)a[0];
        int mode = (int)a[1];
        if (!((mode >= 1 && mode <= 5) || mode == 0x0C || mode == 0x0D))
          return nfail("el modo debe ser RISING, FALLING, CHANGE, ONLOW u ONHIGH");
        PinIrq& q = pinIrq[pin];
        int s = q.slot;
        if (s < 0) {
          s = allocSlot();
          if (s < 0) return nfail("demasiadas interrupciones a la vez (maximo 32)");
        }
        if (!q.active) q.count = 0;
        q.slot = (int8_t)s;
        q.active = true;
        ::attachInterruptArg((uint8_t)pin, pinIsr, &q, mode);
        return s;
      }
      case NF_PIN_EVENT_DETACH: {
        int pin = (int)a[0];
        if (pin < 0 || pin >= SOC_GPIO_PIN_COUNT) return -1;
        PinIrq& q = pinIrq[pin];
        int s = q.slot;
        if (!q.active || s < 0) return -1;
        q.slot = -1;
        freeSlot(s);
        if (!q.counter) {
          ::detachInterrupt((uint8_t)pin);
          q.active = false;
        }
        return s;
      }

      // ---------------- temporizadores ----------------
      case NF_TIMER_BEGIN: {
        double f = a[0];
        if (!(f >= 1) || f > 80000000.0) return nfail("frecuencia no valida (lo normal es timerBegin(1000000) = 1 MHz)");
        int i = -1;
        for (int k = 0; k < MAX_UTIMERS && i < 0; k++)
          if (!utm[k].t) i = k;
        if (i < 0) return nfail("como maximo %d temporizadores a la vez", MAX_UTIMERS);
        hw_timer_t* t = ::timerBegin((uint32_t)lround(f));
        if (!t) return nfail("no se pudo crear el temporizador a %.0f Hz (usa entre 1250 Hz y 40 MHz, o no quedan libres)", f);
        utm[i].t = t;
        utm[i].slot = -1;
        utm[i].armed = true;
        utm[i].duty = false;
        utm[i].warned = false;
        utm[i].alarmOn = false;
        utm[i].reload = true;
        utm[i].alarm = 0;
        return i + 1;
      }
      case NF_TIMER_ATTACH: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        int s = u->slot;
        if (s < 0) {
          s = allocSlot();
          if (s < 0) return nfail("demasiadas interrupciones a la vez (maximo 32)");
        }
        u->slot = (int8_t)s;
        ::timerAttachInterruptArg(u->t, userTimerIsr, u);
        return s;
      }
      case NF_TIMER_DETACH: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return -1;
        ::timerDetachInterrupt(u->t);
        int s = u->slot;
        u->slot = -1;
        freeSlot(s);
        return s;
      }
      case NF_TIMER_ALARM: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        u->alarm = (uint64_t)a[1];
        u->reload = n > 2 ? a[2] != 0 : true;
        u->armed = true;
        u->alarmOn = true;
        warnFast(*u);
        ::timerAlarm(u->t, u->alarm, u->reload, n > 3 ? (uint64_t)a[3] : 0);
        return 0;
      }
      case NF_TIMER_ALARM_WRITE: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        u->alarm = (uint64_t)a[1];
        u->reload = n > 2 ? a[2] != 0 : true;
        if (u->alarmOn) ::timerAlarm(u->t, u->alarm, u->reload, 0);
        return 0;
      }
      case NF_TIMER_ALARM_ENABLE: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        if (!u->alarm) return nfail("usa antes timerAlarmWrite(timer, valor, true)");
        u->armed = true;
        u->alarmOn = true;
        warnFast(*u);
        ::timerAlarm(u->t, u->alarm, u->reload, 0);
        return 0;
      }
      case NF_TIMER_ALARM_DISABLE: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        u->armed = false;
        u->alarmOn = false;
        return 0;
      }
      case NF_TIMER_START: case NF_TIMER_STOP: case NF_TIMER_RESTART: case NF_TIMER_END:
      case NF_TIMER_READ: case NF_TIMER_READ_US: case NF_TIMER_READ_MS: case NF_TIMER_READ_S:
      case NF_TIMER_WRITE: {
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        switch (fn) {
          case NF_TIMER_START: ::timerStart(u->t); return 0;
          case NF_TIMER_STOP: ::timerStop(u->t); return 0;
          case NF_TIMER_RESTART: ::timerRestart(u->t); return 0;
          case NF_TIMER_READ: return (double)::timerRead(u->t);
          case NF_TIMER_READ_US: return (double)::timerReadMicros(u->t);
          case NF_TIMER_READ_MS: return (double)::timerReadMillis(u->t);
          case NF_TIMER_READ_S: return ::timerReadSeconds(u->t);
          case NF_TIMER_WRITE: ::timerWrite(u->t, (uint64_t)a[1]); return 0;
          default: break;
        }
        endTimer(*u);   // NF_TIMER_END
        return 0;
      }

      // ---------------- I2C ----------------
      case NF_WIRE_BEGIN: case NF_WIRE_END: case NF_WIRE_CLOCK: case NF_WIRE_GETCLOCK: case NF_WIRE_BEGINTX:
      case NF_WIRE_WRITE: case NF_WIRE_ENDTX: case NF_WIRE_REQUEST: case NF_WIRE_AVAILABLE: case NF_WIRE_READ:
      case NF_WIRE_PEEK: {
        int b = (int)a[0];
        TwoWire* w = wireBus(b);
        if (!w) return nfail("este ESP32 solo tiene un bus I2C: usa Wire");
        switch (fn) {
          case NF_WIRE_BEGIN: {
            int argc = n - 1;
            bool ok;
#if XRT_WS147
            if (argc == 0) ok = w->begin(19, 18);
#elif XRT_E32
            if (argc == 0) return nfail("en la ESP32-32E elige los pines: Wire.begin(SDA, SCL), por ejemplo Wire.begin(27, 22)");
#else
            if (argc == 0) ok = w->begin();
#endif
            else if (argc == 1) return nfail("el modo esclavo (Wire.begin(direccion)) no esta soportado: usa Wire.begin() o Wire.begin(SDA, SCL)");
            else {
              if (!pinOk((int)a[1], true) || !pinOk((int)a[2], true)) return 0;
              ok = w->begin((int)a[1], (int)a[2], argc > 2 ? (uint32_t)a[3] : 0);
            }
            wireUsed[b] = true;
            if (!ok) return nfail("no se pudo iniciar el bus I2C (revisa los pines SDA y SCL)");
            return 1;
          }
          case NF_WIRE_END: wireUsed[b] = false; return w->end();
          case NF_WIRE_CLOCK: w->setClock((uint32_t)a[1]); return 0;
          case NF_WIRE_GETCLOCK: return w->getClock();
          case NF_WIRE_BEGINTX: w->beginTransmission((uint8_t)a[1]); return 0;
          case NF_WIRE_WRITE: return (double)w->write((uint8_t)((int)a[1] & 0xFF));
          case NF_WIRE_ENDTX: return n > 1 ? w->endTransmission(a[1] != 0) : w->endTransmission();
          case NF_WIRE_REQUEST:
            return (double)w->requestFrom((uint8_t)a[1], (size_t)a[2], n > 3 ? a[3] != 0 : true);
          case NF_WIRE_AVAILABLE: return w->available();
          case NF_WIRE_READ: return w->read();
          default: return w->peek();
        }
      }

      // ---------------- SPI ----------------
      case NF_SPI_BEGIN: {
        int8_t p[4] = {-1, -1, -1, -1};
        for (int k = 0; k < n && k < 4; k++) {
          p[k] = (int8_t)a[k];
#if XRT_E32
          if (p[k] == SD_SCK || p[k] == SD_MISO || p[k] == SD_MOSI) continue;   // bus de la SD: se comparte
#endif
          if (p[k] >= 0 && !pinOk(p[k], k != 1)) return 0;
        }
#if XRT_E32
        if (n == 0) {   // el del conector SPI, compartido con la tarjeta SD
          p[0] = SD_SCK;
          p[1] = SD_MISO;
          p[2] = SD_MOSI;
          p[3] = E32_SPI_CS;
        }
#endif
#if XRT_WS147
        if (n == 0) {   // bus compartido con la pantalla y la tarjeta TF
          p[0] = LCD_SCLK;
          p[1] = TF_MISO;
          p[2] = LCD_MOSI;
          p[3] = TF_CS;
        }
#endif
#if LCD_SHARED_SPI
        lcdProgramWantsSpi();   // la pantalla le deja el bus al programa
#endif
        SPI.begin(p[0], p[1], p[2], p[3]);
        spiUsed = true;
        return 0;
      }
      case NF_SPI_END:
#if XRT_E32
        if (!sdMounted.load()) SPI.end();   // con la SD montada el bus sigue (es el mismo)
#else
        SPI.end();
#endif
        spiUsed = false;
#if LCD_SHARED_SPI
        lcdProgramDoneSpi();
#endif
        return 0;
      case NF_SPI_BEGINTX: {
        int64_t v = (int64_t)a[0];
        uint32_t clk = (uint32_t)(v & 0xFFFFFFFFLL);
        uint8_t order = (uint8_t)((v >> 32) & 0xFF);
        uint8_t mode = (uint8_t)((v >> 40) & 0xFF);
        if (clk == 0) clk = 1000000;
        SPI.beginTransaction(SPISettings(clk, order ? SPI_MSBFIRST : SPI_LSBFIRST, mode));
        return 0;
      }
      case NF_SPI_ENDTX: SPI.endTransaction(); return 0;
      case NF_SPI_TRANSFER: return SPI.transfer((uint8_t)((int)a[0] & 0xFF));
      case NF_SPI_TRANSFER16: return SPI.transfer16((uint16_t)((int64_t)a[0] & 0xFFFF));
      case NF_SPI_TRANSFER32: return (double)SPI.transfer32((uint32_t)((int64_t)a[0] & 0xFFFFFFFFLL));
      case NF_SPI_FREQ: SPI.setFrequency((uint32_t)a[0]); return 0;
      case NF_SPI_MODE: SPI.setDataMode((uint8_t)a[0]); return 0;
      case NF_SPI_ORDER: SPI.setBitOrder((uint8_t)a[0] ? SPI_MSBFIRST : SPI_LSBFIRST); return 0;
      case NF_SPI_WRITE: SPI.write((uint8_t)((int)a[0] & 0xFF)); return 0;
      case NF_SPI_WRITE16: SPI.write16((uint16_t)((int64_t)a[0] & 0xFFFF)); return 0;
      case NF_SPI_WRITE32: SPI.write32((uint32_t)((int64_t)a[0] & 0xFFFFFFFFLL)); return 0;

      // ---------------- Servo (PWM a 50 Hz) ----------------
      case NF_SERVO_ATTACH: {
        int h = (int)a[0];
        int pin = (int)a[1];
        int mn = n > 2 ? (int)a[2] : 544, mx = n > 3 ? (int)a[3] : 2400;
        if (mn < 100 || mx > 3000 || mn >= mx) return nfail("los limites del servo deben ir de 100 a 3000 us (min < max)");
        int i = (h >= 1 && h <= 16) ? h - 1 : -1;
        if (i >= 0 && servos[i].pin >= 0 && servos[i].pin != pin) releaseLedc(servos[i].pin);
        if (i < 0) {
          for (int k = 0; k < 16 && i < 0; k++)
            if (servos[k].pin < 0) i = k;
          if (i < 0) return nfail("como maximo 16 servos");
        }
        stopDds(pin);
        releaseLedc(pin);
        markOut(pin);
        if (!::ledcAttach((uint8_t)pin, 50, XRT_LEDC_BITS))
          return nfail("no quedan canales PWM libres para el servo del pin %d", pin);
        servos[i].pin = (int8_t)pin;
        servos[i].minUs = (uint16_t)mn;
        servos[i].maxUs = (uint16_t)mx;
        servos[i].us = 0;
        return i + 1;
      }
      case NF_SERVO_WRITE: case NF_SERVO_WRITE_US: {
        ServoCh* s = servoOf(a[0]);
        if (!s) return 0;
        double v = a[1];
        if (fn == NF_SERVO_WRITE && v < s->minUs) {   // como la libreria Servo: < min es un angulo
          if (v < 0) v = 0;
          if (v > 180) v = 180;
          v = s->minUs + (s->maxUs - s->minUs) * v / 180.0;
        }
        servoWriteUs(*s, v);
        return 0;
      }
      case NF_SERVO_READ: {
        ServoCh* s = servoOf(a[0]);
        if (!s) return 0;
        if (s->us == 0) return 90;
        return (double)lround((s->us - s->minUs) * 180.0 / (s->maxUs - s->minUs));
      }
      case NF_SERVO_READ_US: {
        ServoCh* s = servoOf(a[0]);
        if (!s) return 0;
        return s->us ? s->us : 1500;
      }
      case NF_SERVO_ATTACHED: {
        int i = (int)a[0] - 1;
        return i >= 0 && i < 16 && servos[i].pin >= 0;
      }
      case NF_SERVO_DETACH: {
        int i = (int)a[0] - 1;
        if (i >= 0 && i < 16 && servos[i].pin >= 0) {
          releaseLedc(servos[i].pin);
          servos[i].pin = -1;
        }
        return 0;
      }

      // ---------------- sistema ----------------
      case NF_ESP_RESTART: ESP.restart(); return 0;
      case NF_ESP_FREEHEAP: return ESP.getFreeHeap();
      case NF_ESP_HEAPSIZE: return ESP.getHeapSize();
      case NF_ESP_CPUFREQ: return getCpuFrequencyMhz();
      case NF_ESP_CORES: return ESP.getChipCores();
      case NF_ESP_FLASHSIZE: return ESP.getFlashChipSize();
      case NF_ESP_MAC: return (double)ESP.getEfuseMac();
      case NF_TEMPERATURE: return ::temperatureRead();
      case NF_AREAD_MV: return ::analogReadMilliVolts((uint8_t)a[0]);
      case NF_ASET_ATTEN:
        if (a[0] < 0 || a[0] > 3) return nfail("usa ADC_0db, ADC_2_5db, ADC_6db o ADC_11db");
        ::analogSetAttenuation((adc_attenuation_t)(int)a[0]);
        return 0;
      case NF_ASET_PIN_ATTEN:
        if (a[1] < 0 || a[1] > 3) return nfail("usa ADC_0db, ADC_2_5db, ADC_6db o ADC_11db");
        ::analogSetPinAttenuation((uint8_t)a[0], (adc_attenuation_t)(int)a[1]);
        return 0;
      case NF_RGBLED: {
        int pin = (int)a[0];
        if (!isRgb(pin) && !pinOk(pin, true)) return 0;
#if SOC_RMT_SUPPORTED
        if (isRgb(pin)) rgbUsed = true;
        else if (pin < 64) { rgbPins |= 1ULL << pin; outPins |= 1ULL << pin; }
        ::rgbLedWrite((uint8_t)pin, (uint8_t)a[1], (uint8_t)a[2], (uint8_t)a[3]);
        return 0;
#else
        return nfail("este ESP32 no puede controlar LEDs RGB");
#endif
      }
      case NF_SET_CPUFREQ: {
        int mhz = (int)a[0];
        if (mhz < 80) return nfail("por debajo de 80 MHz dejan de funcionar el Bluetooth y el USB");
        if (!bootCpuMhz) bootCpuMhz = getCpuFrequencyMhz();
        return ::setCpuFrequencyMhz((uint32_t)mhz);
      }
      case NF_ESP_RANDOM: return (double)esp_random();

      // ---------------- registros del GPIO y secuencias ----------------
      case NF_GPIO_REG_WRITE:
        return gpioRegWrite((int)a[0], (uint32_t)(int64_t)a[1]);
      case NF_GPIO_REG_READ: {
        uint32_t addr;
        if (!gpioReg((int)a[0], addr)) return 0;
        return (double)REG_READ(addr);
      }
      case NF_PATTERN_STOP:
        stopPattern();
        return 0;
      case NF_DTABLE_START: case NF_DTABLE_RATE: {
        double hz = a[0];
        if (!(hz > 0) || hz > 100000) return nfail("las muestras por segundo deben estar entre 0 y 100000");
        if (fn == NF_DTABLE_RATE && !dtTimer) return nfail("no hay tablas en marcha (usa antes pwmTableStart)");
        if (fn == NF_DTABLE_START) {
          if (!ndtk) return nfail("anade antes alguna tabla con pwmTableAdd() o pwmTableAddPin()");
          dutyUnbindTimers();
          dutyPrepare();
          if (!dtTimer) {
            static const uint32_t resList[] = {40000000, 10000000, 1000000};
            for (int k = 0; k < 3 && !dtTimer; k++) {
              dtTimer = ::timerBegin(resList[k]);
              if (dtTimer) dtRes = resList[k];
            }
            if (!dtTimer) return nfail("no queda ningun temporizador libre");
            ::timerAttachInterrupt(dtTimer, dtIsr);
          }
          for (int k = 0; k < ndtk; k++) dtk[k].pos = 0;
        }
        double tk = (double)dtRes / hz;
        uint64_t alarm = (uint64_t)llround(tk < 1 ? 1 : tk);
        dtOn = true;
        ::timerAlarm(dtTimer, alarm, true, 0);
        return (double)dtRes / (double)alarm;
      }
      case NF_DTABLE_STOP:
        stopDuty();
        return 0;
      case NF_DTABLE_BIND: {   // la interrupcion del temporizador del programa aplica las tablas
        UserTimer* u = timerOf(a[0]);
        if (!u) return 0;
        if (!ndtk) return nfail("no hay tablas");
        if (dtTimer) { ::timerEnd(dtTimer); dtTimer = nullptr; }
        dutyPrepare();
        for (int k = 0; k < ndtk; k++) dtk[k].pos = ((int)a[1]) % dtk[k].len;
        u->duty = true;
        ::timerAttachInterruptArg(u->t, userTimerIsr, u);
        dtOn = true;
        return 0;
      }
      case NF_PATTERN_FREQ: {
        double hz = a[0];
        if (!patTimer) return nfail("no hay ninguna secuencia en marcha (usa antes patternStart)");
        if (!(hz > 0) || hz > 100000) return nfail("pasosPorSegundo debe estar entre 0 y 100000");
        uint64_t alarm = patAlarm(hz);
        ::timerAlarm(patTimer, alarm, true, 0);
        return (double)patRes / (double)alarm;
      }

      // ---------------- extras de Arduino ----------------
      case NF_LEDC_INVERT: {
        int pin = (int)a[0];
        if (!ledcBus(pin)) return nfail("el pin %d no tiene PWM: usa antes ledcAttach()", pin);
        return ::ledcOutputInvert((uint8_t)pin, a[1] != 0);
      }
      case NF_SD_ATTACH: case NF_SD_WRITE: case NF_SD_DETACH: {
        int pin = (int)a[0];
#if SOC_SDM_SUPPORTED
        if (fn == NF_SD_ATTACH) {
          idfTakePin(pin, true);
          if (!::sigmaDeltaAttach((uint8_t)pin, (uint32_t)a[1])) return nfail("no se pudo usar sigma-delta en el pin %d", pin);
          return 1;
        }
        if (fn == NF_SD_WRITE) return ::sigmaDeltaWrite((uint8_t)pin, (uint8_t)((int)a[1] & 0xFF));
        return ::sigmaDeltaDetach((uint8_t)pin);
#else
        (void)pin;
        return nfail("este ESP32 no tiene modulador sigma-delta");
#endif
      }

      // ---------------- ESP-IDF: driver/ledc.h ----------------
      case NF_IDF_LEDC_TIMER: {
        int mode = (int)a[0], res = (int)a[1], tmr = (int)a[2];
        uint32_t f = (uint32_t)a[3];
        bool deconf = n > 5 && a[5] != 0;
        if (!idfMode(mode) || !idfTimer(tmr)) return 0;
        if (!deconf && (res < 1 || res >= LEDC_TIMER_BIT_MAX))
          return nfail("duty_resolution no valida (de LEDC_TIMER_1_BIT a LEDC_TIMER_%d_BIT)", LEDC_TIMER_BIT_MAX - 1);
        if (!deconf && f < 1) return nfail("freq_hz debe ser mayor que 0");
        ledc_timer_config_t c;
        memset(&c, 0, sizeof c);
        c.speed_mode = (ledc_mode_t)mode;
        c.duty_resolution = (ledc_timer_bit_t)res;
        c.timer_num = (ledc_timer_t)tmr;
        c.freq_hz = f;
        c.clk_cfg = (ledc_clk_cfg_t)(int)a[4];
#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(5, 1, 0)
        c.deconfigure = deconf;
#endif
        esp_err_t e = ledc_timer_config(&c);
        if (e != ESP_OK && !deconf) {
          char m[150];
          int len = snprintf(m, sizeof m, "[X-RTbox] ledc_timer_config: no se pueden %lu Hz con %d bits (baja freq_hz o duty_resolution)\r\n",
                             (unsigned long)f, res);
          write(m, (size_t)len);
        }
        return (double)e;
      }
      case NF_IDF_LEDC_CHANNEL: {
        int gpio = (int)a[0], mode = (int)a[1], ch = (int)a[2], tmr = (int)a[4];
        if (!pinOk(gpio, true) || !idfMode(mode) || !idfChan(ch) || !idfTimer(tmr)) return 0;
        idfTakePin(gpio, true);
        ledc_channel_config_t c;
        memset(&c, 0, sizeof c);
        c.gpio_num = gpio;
        c.speed_mode = (ledc_mode_t)mode;
        c.channel = (ledc_channel_t)ch;
        c.intr_type = (ledc_intr_type_t)(int)a[3];
        c.timer_sel = (ledc_timer_t)tmr;
        c.duty = (uint32_t)a[5];
        c.hpoint = (int)a[6];
#if ESP_IDF_VERSION >= ESP_IDF_VERSION_VAL(5, 4, 0)
        c.sleep_mode = (ledc_sleep_mode_t)(int)a[7];
#endif
        c.flags.output_invert = a[8] != 0 ? 1 : 0;
        esp_err_t e = ledc_channel_config(&c);
        if (e == ESP_OK) idfCh[mode] |= 1u << ch;
        return (double)e;
      }
      case NF_IDF_SET_DUTY: case NF_IDF_UPDATE_DUTY: case NF_IDF_SET_DUTY_UPDATE: case NF_IDF_SET_DUTY_HPOINT:
      case NF_IDF_GET_DUTY: case NF_IDF_GET_HPOINT: case NF_IDF_STOP: case NF_IDF_FADE_TIME: case NF_IDF_FADE_STEP:
      case NF_IDF_FADE_START: case NF_IDF_FADE_STOP: case NF_IDF_FADE_TIME_START: case NF_IDF_FADE_STEP_START: {
        int mode = (int)a[0], ch = (int)a[1];
        if (!idfMode(mode) || !idfChan(ch)) return 0;
        ledc_mode_t M = (ledc_mode_t)mode;
        ledc_channel_t C = (ledc_channel_t)ch;
        switch (fn) {
          case NF_IDF_SET_DUTY: return ledc_set_duty(M, C, (uint32_t)a[2]);
          case NF_IDF_UPDATE_DUTY: return ledc_update_duty(M, C);
          case NF_IDF_SET_DUTY_UPDATE: idfEnsureFade(); return ledc_set_duty_and_update(M, C, (uint32_t)a[2], (uint32_t)a[3]);
          case NF_IDF_SET_DUTY_HPOINT: return ledc_set_duty_with_hpoint(M, C, (uint32_t)a[2], (uint32_t)a[3]);
          case NF_IDF_GET_DUTY: return (double)ledc_get_duty(M, C);
          case NF_IDF_GET_HPOINT: return ledc_get_hpoint(M, C);
          case NF_IDF_STOP: return ledc_stop(M, C, (uint32_t)a[2]);
          case NF_IDF_FADE_TIME: idfEnsureFade(); return ledc_set_fade_with_time(M, C, (uint32_t)a[2], (int)a[3]);
          case NF_IDF_FADE_STEP: idfEnsureFade(); return ledc_set_fade_with_step(M, C, (uint32_t)a[2], (uint32_t)a[3], (uint32_t)a[4]);
          case NF_IDF_FADE_START: idfEnsureFade(); return ledc_fade_start(M, C, (ledc_fade_mode_t)(int)a[2]);
          case NF_IDF_FADE_STOP:
#if SOC_LEDC_SUPPORT_FADE_STOP
            return ledc_fade_stop(M, C);
#else
            return ESP_ERR_NOT_SUPPORTED;   // el ESP32 clasico no puede parar un fade a medias
#endif
          case NF_IDF_FADE_TIME_START:
            idfEnsureFade();
            return ledc_set_fade_time_and_start(M, C, (uint32_t)a[2], (uint32_t)a[3], (ledc_fade_mode_t)(int)a[4]);
          default:
            idfEnsureFade();
            return ledc_set_fade_step_and_start(M, C, (uint32_t)a[2], (uint32_t)a[3], (uint32_t)a[4], (ledc_fade_mode_t)(int)a[5]);
        }
      }
      case NF_IDF_SET_FREQ: case NF_IDF_GET_FREQ: case NF_IDF_TIMER_PAUSE: case NF_IDF_TIMER_RESUME: case NF_IDF_TIMER_RST: {
        int mode = (int)a[0], tmr = (int)a[1];
        if (!idfMode(mode) || !idfTimer(tmr)) return 0;
        ledc_mode_t M = (ledc_mode_t)mode;
        ledc_timer_t T = (ledc_timer_t)tmr;
        if (fn == NF_IDF_SET_FREQ) return ledc_set_freq(M, T, (uint32_t)a[2]);
        if (fn == NF_IDF_GET_FREQ) return (double)ledc_get_freq(M, T);
        if (fn == NF_IDF_TIMER_PAUSE) return ledc_timer_pause(M, T);
        if (fn == NF_IDF_TIMER_RESUME) return ledc_timer_resume(M, T);
        return ledc_timer_rst(M, T);
      }
      case NF_IDF_BIND: {
        int mode = (int)a[0], ch = (int)a[1], tmr = (int)a[2];
        if (!idfMode(mode) || !idfChan(ch) || !idfTimer(tmr)) return 0;
        return ledc_bind_channel_timer((ledc_mode_t)mode, (ledc_channel_t)ch, (ledc_timer_t)tmr);
      }
      case NF_IDF_SET_PIN: {
        int gpio = (int)a[0], mode = (int)a[1], ch = (int)a[2];
        if (!idfMode(mode) || !idfChan(ch)) return 0;
        idfTakePin(gpio, true);
        esp_err_t e = ledc_set_pin(gpio, (ledc_mode_t)mode, (ledc_channel_t)ch);
        if (e == ESP_OK) idfCh[mode] |= 1u << ch;
        return e;
      }
      case NF_IDF_FADE_INSTALL: {
        if (idfFade) return ESP_OK;
        esp_err_t e = ledc_fade_func_install((int)a[0]);
        if (e == ESP_OK) idfFade = true;
        else if (e == ESP_ERR_INVALID_STATE) e = ESP_OK;   // ya estaba instalado
        return e;
      }
      case NF_IDF_FADE_UNINSTALL:
        if (idfFade) ledc_fade_func_uninstall();
        idfFade = false;
        return 0;
      case NF_IDF_FIND_RES: {
        uint32_t src = (uint32_t)a[0], f = (uint32_t)a[1];
        if (!f || src < f) return 0;
        uint32_t div = src / f;
        int r = 31 - __builtin_clz(div);
        if (r >= LEDC_TIMER_BIT_MAX) r = LEDC_TIMER_BIT_MAX - 1;
        return r;
      }

      // ---------------- ESP-IDF: driver/gpio.h ----------------
      case NF_IDF_GPIO_CONFIG: {
        uint64_t mask = (uint64_t)a[0];
        int mode = (int)a[1];
        bool out = (mode & 2) != 0;
        if (!mask) return nfail("pin_bit_mask esta vacio: usa (1ULL << pin)");
        for (int pin = 0; pin < 64; pin++) {
          if (!((mask >> pin) & 1)) continue;
          if (!pinOk(pin, out)) return 0;
          idfTakePin(pin, out);
          ::pinMode(pin, out ? ((mode & 4) ? OUTPUT_OPEN_DRAIN : OUTPUT) : INPUT);   // para que digitalRead/Write tambien vayan
        }
        gpio_config_t c;
        memset(&c, 0, sizeof c);
        c.pin_bit_mask = mask;
        c.mode = (gpio_mode_t)mode;
        c.pull_up_en = (gpio_pullup_t)(int)a[2];
        c.pull_down_en = (gpio_pulldown_t)(int)a[3];
        c.intr_type = (gpio_int_type_t)(int)a[4];
        return gpio_config(&c);
      }
      case NF_IDF_GPIO_SET_LEVEL:
        markOut((int)a[0]);
        return gpio_set_level((gpio_num_t)(int)a[0], a[1] != 0 ? 1 : 0);
      case NF_IDF_GPIO_GET_LEVEL:
        return gpio_get_level((gpio_num_t)(int)a[0]);
      case NF_IDF_GPIO_SET_DIR: {
        int pin = (int)a[0], mode = (int)a[1];
        bool out = (mode & 2) != 0;
        if (out && !pinOk(pin, true)) return 0;
        idfTakePin(pin, out);
        ::pinMode(pin, out ? ((mode & 4) ? OUTPUT_OPEN_DRAIN : OUTPUT) : INPUT);
        return gpio_set_direction((gpio_num_t)pin, (gpio_mode_t)mode);
      }
      case NF_IDF_GPIO_RESET: idfTakePin((int)a[0], false); return gpio_reset_pin((gpio_num_t)(int)a[0]);
      case NF_IDF_GPIO_PULL: return gpio_set_pull_mode((gpio_num_t)(int)a[0], (gpio_pull_mode_t)(int)a[1]);
      case NF_IDF_GPIO_PU_EN: return gpio_pullup_en((gpio_num_t)(int)a[0]);
      case NF_IDF_GPIO_PU_DIS: return gpio_pullup_dis((gpio_num_t)(int)a[0]);
      case NF_IDF_GPIO_PD_EN: return gpio_pulldown_en((gpio_num_t)(int)a[0]);
      case NF_IDF_GPIO_PD_DIS: return gpio_pulldown_dis((gpio_num_t)(int)a[0]);
      case NF_ESP_TIMER_US: return (double)esp_timer_get_time();
      default:
        return nfail("esta funcion no esta disponible en el firmware");
    }
  }

  void endTimer(UserTimer& u) {
    if (!u.t) return;
    u.armed = false;
    u.duty = false;
    int s = u.slot;
    u.slot = -1;
    ::timerEnd(u.t);
    u.t = nullptr;
    freeSlot(s);
  }

  // Deja los pines en un estado seguro al detener un programa
  void resetHardware() {
    // primero se paran todas las fuentes de interrupciones
    stopPattern();
    stopDuty();
    for (int c = 0; c < DDS_MAX; c++) dds[c].kind = DDS_OFF;
    if (ddsTimer) { ::timerEnd(ddsTimer); ddsTimer = nullptr; }
    for (int c = 0; c < DDS_MAX; c++) dds[c].pin = -1;
    for (int k = 0; k < MAX_UTIMERS; k++) endTimer(utm[k]);
    for (int p = 0; p < SOC_GPIO_PIN_COUNT; p++) {
      if (pinIrq[p].active) ::detachInterrupt((uint8_t)p);
      pinIrq[p].active = false;
      pinIrq[p].counter = false;
      pinIrq[p].slot = -1;
      pinIrq[p].count = 0;
    }
    slotUsed = 0;
    portENTER_CRITICAL(&evMux);
    for (int s = 0; s < 32; s++) evCount[s] = 0;
    eventBits = 0;
    portEXIT_CRITICAL(&evMux);
    if (evSem) xSemaphoreTake(evSem, 0);
    for (int b = 0; b < 2; b++) {
      TwoWire* w = wireBus(b);
      if (wireUsed[b] && w) w->end();
      wireUsed[b] = false;
    }
#if XRT_E32
    if (spiUsed && !sdMounted.load()) SPI.end();
#else
    if (spiUsed) SPI.end();
#endif
    spiUsed = false;
#if LCD_SHARED_SPI
    lcdProgramDoneSpi();
#endif
    // canales LEDC configurados con la API de ESP-IDF
    for (int m = 0; m < 2; m++)
      for (int c = 0; c < 32; c++)
        if (idfCh[m] & (1u << c)) ledc_stop((ledc_mode_t)m, (ledc_channel_t)c, 0);
    idfCh[0] = idfCh[1] = 0;
    if (idfFade) ledc_fade_func_uninstall();
    idfFade = false;
#if SOC_RMT_SUPPORTED
    for (int p = 0; p < 64; p++)
      if (rgbPins & (1ULL << p)) ::rgbLedWrite((uint8_t)p, 0, 0, 0);
#endif
    for (int p = 0; p < 64; p++) {
      uint64_t b = 1ULL << p;
      if (!(outPins & b)) continue;
      if (tonePins & b) ::noTone(p);
      if (pwmPins & b) ::analogWrite(p, 0);
      ::pinMode(p, INPUT);   // tambien suelta PWM, DAC y sigma-delta
    }
#ifdef RGB_BUILTIN
    if (rgbUsed) ::digitalWrite(RGB_BUILTIN, LOW);
#endif
    if (bootCpuMhz && getCpuFrequencyMhz() != bootCpuMhz) ::setCpuFrequencyMhz(bootCpuMhz);
#ifdef NEOPIXEL_I2C_POWER
    ::pinMode(NEOPIXEL_I2C_POWER, OUTPUT);   // alimentacion del NeoPixel y del STEMMA QT
    ::digitalWrite(NEOPIXEL_I2C_POWER, HIGH);
#endif
    outPins = pwmPins = tonePins = rgbPins = 0;
    rgbUsed = false;
    clearTables();
  }
};

static EspHal hal;
static minic::Interpreter interp(hal);

// ---------------------------------------------------------------------
//  Osciloscopio: el ESP32 mide sus propios pines de salida
//  Peticion (movil -> ESP32):  O<us por division>|<puntos>|<pin de disparo o -1>
//  Respuesta: O<n>|<ventana us>|<puntos>|<19d,21d,25a>|<pin disparo>|<disparado 0/1>
//             y tramas Q<base64 de: n, pin, desplazamiento (2 bytes), muestras 0..255>
//  Cada punto es la media de todas las lecturas hechas en su intervalo: un PWM
//  rapido se ve como su valor medio al alejar la escala y como onda cuadrada al acercarla.
// ---------------------------------------------------------------------
static const int SCOPE_MAXPINS = 8;
static const int SCOPE_MAXPTS = 500;
static portMUX_TYPE scopeMux = portMUX_INITIALIZER_UNLOCKED;
static ScopeReq scopeReq = {1000, 250, -1, 0};
static TaskHandle_t scopeTaskH = nullptr;
static std::atomic<bool> scopeAbort(false);
static std::atomic<bool> scopeBusy(false);
static std::atomic<bool> scopeReady(false);
static std::atomic<int> scopeDest(0);   // 1 = USB, 2 = Bluetooth
static uint8_t scopeData[SCOPE_MAXPINS * SCOPE_MAXPTS];
static char scopeHdr[180];
static int scopeNp = 0, scopeN = 0;
static uint8_t scopeSeq = 0;
// datos de la ultima captura (para dibujarla en la pantalla de la placa)
static int scopePins[SCOPE_MAXPINS], scopeSrc[SCOPE_MAXPINS];
static int scopeTrigPin = -1;
static bool scopeTrigOk = false;
struct ScopeMeas { float hz; float duty; int vppmV; };
static ScopeMeas scopeMeas[SCOPE_MAXPINS];
#if XRT_LCD
static const int LCD_SCOPE_N = 300;   // un punto por columna de la rejilla
static portMUX_TYPE lcdScopeMux = portMUX_INITIALIZER_UNLOCKED;
static LcdScopeCfg lcdScopeCfg = {1000, -1, -1, 1000, true, 0, false};
static std::atomic<bool> lcdScopeOn(false);
static std::atomic<bool> lcdScopeFrame(false);    // captura nueva para dibujar
static std::atomic<bool> lcdScopeRedraw(false);   // volver a dibujar la ultima (cambio de escala)
static TaskHandle_t lcdTaskH = nullptr;
#endif

static void scopeRequest(const char* p, size_t len, int dest) {
  std::string q(p, len);
  unsigned long div = 1000;
  int n = 250, trig = -1;
  sscanf(q.c_str(), "%lu|%d|%d", &div, &n, &trig);
  if (div < 10) div = 10;
  if (div > 2000000) div = 2000000;
  if (n < 50) n = 50;
  if (n > SCOPE_MAXPTS) n = SCOPE_MAXPTS;
  portENTER_CRITICAL(&scopeMux);
  scopeReq.divUs = (uint32_t)div;
  scopeReq.n = n;
  scopeReq.trig = trig;
  scopeReq.dest = dest;
  portEXIT_CRITICAL(&scopeMux);
  if (scopeBusy.load()) scopeAbort.store(true);
  if (scopeTaskH) xTaskNotifyGive(scopeTaskH);
}

static inline uint8_t scopeAnalog(int src) {   // src: 0..DDS_MAX-1 = generador, 100/101 = dacWrite
  if (src >= 100) return hal.dacLast[src - 100];
  const DdsChan& d = dds[src];
  return d.kind != DDS_OFF ? d.table[d.phase >> 24] : 0;
}

static inline uint32_t scopeRead(int pin, int src, uint32_t in0, uint32_t in1) {
  if (src >= 0) return scopeAnalog(src);
  return ((pin < 32 ? (in0 >> pin) : (in1 >> (pin - 32))) & 1u) ? 255u : 0u;
}

static void scopeCapture(const ScopeReq& r, bool forLcd) {
  int pins[SCOPE_MAXPINS], src[SCOPE_MAXPINS];
  int np = 0;
  for (int p = 0; p < SOC_GPIO_PIN_COUNT && p < 64 && np < SCOPE_MAXPINS; p++) {
    if (!(hal.outPins & (1ULL << p))) continue;
    int s = -1;
    for (int c = 0; c < DDS_MAX; c++)
      if (dds[c].kind != DDS_OFF && dds[c].pin == p) s = c;
#if XRT_HAS_DAC
    int dch = dacChannelOf(p);
    if (s < 0 && dch >= 0 && perimanGetPinBus((uint8_t)p, ESP32_BUS_TYPE_DAC_ONESHOT) != nullptr) s = 100 + dch;
#endif
    if (s < 0) {   // lectura digital: se activa la entrada del pin (no cambia la salida)
      gpio_hal_context_t gh;
      gh.dev = GPIO_LL_GET_HW(GPIO_PORT_0);
      gpio_hal_input_enable(&gh, (gpio_num_t)p);
    }
    pins[np] = p;
    src[np] = s;
    np++;
  }
  int n = r.n;
  double winUs = (double)r.divUs * 10.0;
  double dtUs = winUs / n;
  bool trigOk = false;
  int ti = -1;
  for (int k = 0; k < np; k++)
    if (pins[k] == r.trig) ti = k;
  if (ti < 0 && np > 0) ti = 0;
  uint32_t mhz = getCpuFrequencyMhz();
  // disparo: flanco de subida en el pin elegido (o el primero)
  if (ti >= 0) {
    double toUs = winUs * 2;
    if (toUs < (forLcd ? 15000 : 30000)) toUs = forLcd ? 15000 : 30000;
    if (toUs > 250000) toUs = 250000;
    uint32_t c0 = ESP.getCycleCount();
    uint32_t lim = (uint32_t)(toUs * mhz);
    int stage = 0;
    while ((uint32_t)(ESP.getCycleCount() - c0) < lim && !scopeAbort.load()) {
      uint32_t in0 = REG_READ(GPIO_IN_REG), in1 = 0;
#ifdef GPIO_IN1_REG
      in1 = REG_READ(GPIO_IN1_REG);
#endif
      bool hi = scopeRead(pins[ti], src[ti], in0, in1) >= 128;
      if (stage == 0 && !hi) stage = 1;
      else if (stage == 1 && hi) { trigOk = true; break; }
    }
  }
  memset(scopeData, 0, sizeof scopeData);
  if (dtUs < 3000 && winUs <= 1500000) {
    // rapido: bucle con el contador de ciclos de la CPU
    uint32_t t0 = ESP.getCycleCount();
    double cpd = dtUs * mhz;
    for (int i = 0; i < n && !scopeAbort.load(); i++) {
      uint32_t end = t0 + (uint32_t)((double)(i + 1) * cpd);
      uint32_t acc[SCOPE_MAXPINS] = {0};
      uint32_t cnt = 0;
      do {
        uint32_t in0 = REG_READ(GPIO_IN_REG), in1 = 0;
#ifdef GPIO_IN1_REG
        in1 = REG_READ(GPIO_IN1_REG);
#endif
        for (int k = 0; k < np; k++) acc[k] += scopeRead(pins[k], src[k], in0, in1);
        cnt++;
      } while ((int32_t)(ESP.getCycleCount() - end) < 0);
      for (int k = 0; k < np; k++) scopeData[k * n + i] = (uint8_t)(acc[k] / cnt);
    }
  } else {
    // lento: lecturas espaciadas, dejando correr al resto del sistema
    int64_t start = esp_timer_get_time();
    for (int i = 0; i < n && !scopeAbort.load(); i++) {
      int64_t end = start + (int64_t)((double)(i + 1) * dtUs);
      uint32_t acc[SCOPE_MAXPINS] = {0};
      uint32_t cnt = 0;
      for (;;) {
        uint32_t in0 = REG_READ(GPIO_IN_REG), in1 = 0;
#ifdef GPIO_IN1_REG
        in1 = REG_READ(GPIO_IN1_REG);
#endif
        for (int k = 0; k < np; k++) acc[k] += scopeRead(pins[k], src[k], in0, in1);
        cnt++;
        int64_t left = end - esp_timer_get_time();
        if (left <= 0) break;
        if (left > 3000) vTaskDelay(1);
        else ::delayMicroseconds(left > 50 ? 50 : (uint32_t)left);
      }
      for (int k = 0; k < np; k++) scopeData[k * n + i] = (uint8_t)(acc[k] / cnt);
    }
  }
  if (scopeAbort.load()) return;
  for (int k = 0; k < np; k++) {
    scopePins[k] = pins[k];
    scopeSrc[k] = src[k];
  }
  scopeTrigPin = ti >= 0 ? pins[ti] : -1;
  scopeTrigOk = trigOk;
  if (forLcd && r.dest <= 0) {   // solo para la pantalla (en espejo, r.dest dice a que movil se manda tambien)
    scopeNp = np;
    scopeN = n;
    return;
  }
  // cabecera
  scopeSeq++;
  int len = snprintf(scopeHdr, sizeof scopeHdr, "%u|%lu|%d|", (unsigned)scopeSeq, (unsigned long)(winUs + 0.5), n);
  for (int k = 0; k < np && len < (int)sizeof(scopeHdr) - 12; k++)
    len += snprintf(scopeHdr + len, sizeof(scopeHdr) - len, "%s%d%c", k ? "," : "", pins[k], src[k] >= 0 ? 'a' : 'd');
  snprintf(scopeHdr + len, sizeof(scopeHdr) - len, "|%d|%d", ti >= 0 ? pins[ti] : -1, trigOk ? 1 : 0);
  scopeNp = np;
  scopeN = n;
  scopeDest.store(r.dest);
  scopeReady.store(true);
}

// Frecuencia, ciclo de trabajo y tension pico a pico de cada canal de la captura
static void scopeMeasure(uint32_t divUs) {
  double dtUs = (double)divUs * 10.0 / (scopeN > 0 ? scopeN : 1);
  for (int k = 0; k < scopeNp; k++) {
    const uint8_t* d = scopeData + k * scopeN;
    int mn = 255, mx = 0;
    for (int i = 0; i < scopeN; i++) {
      if (d[i] < mn) mn = d[i];
      if (d[i] > mx) mx = d[i];
    }
    int th = scopeSrc[k] >= 0 ? (mn + mx + 1) / 2 : 128;
    // flancos de subida y de bajada: el periodo sale de los que haya mas (al menos dos)
    int first[2] = {-1, -1}, last[2] = {-1, -1}, edges[2] = {0, 0}, high = 0;
    for (int i = 0; i < scopeN; i++) {
      if (d[i] >= th) high++;
      if (i == 0 || mx - mn <= 20) continue;
      int e = (d[i - 1] < th && d[i] >= th) ? 0 : (d[i - 1] >= th && d[i] < th) ? 1 : -1;
      if (e < 0) continue;
      if (first[e] < 0) first[e] = i;
      last[e] = i;
      edges[e]++;
    }
    int e = edges[1] > edges[0] ? 1 : 0;
    ScopeMeas& m = scopeMeas[k];
    m.hz = (edges[e] >= 2 && last[e] > first[e]) ? (float)((edges[e] - 1) * 1e6 / ((last[e] - first[e]) * dtUs)) : 0.0f;
    m.duty = scopeN > 0 ? 100.0f * high / scopeN : 0.0f;
    if (edges[e] >= 2 && last[e] > first[e]) {   // ciclo de trabajo con periodos enteros
      int hc = 0;
      for (int i = first[e]; i < last[e]; i++)
        if (d[i] >= th) hc++;
      m.duty = 100.0f * hc / (last[e] - first[e]);
    }
    m.vppmV = (mx - mn) * 3300 / 255;
  }
}

#if XRT_LCD
static void sendCtlQuiet(char type, const char* fmt, ...);
static void lcdWake();

// Resumen para el mando del movil: q<us/div>|<mV/div>|<disparo>|<disparado>|<canal>|<fps x10>|<marcha>|<pin><a/d>:<Hz>:<duty>:<mVpp>;...
static void lcdScopeSummary(const LcdScopeCfg& c, int fps10) {
  static uint32_t last = 0;
  if (millis() - last < 200) return;
  last = millis();
  char ch[150];
  int len = 0;
  ch[0] = 0;
  for (int k = 0; k < scopeNp && len < (int)sizeof(ch) - 24; k++)
    len += snprintf(ch + len, sizeof(ch) - len, "%s%d%c:%.1f:%.1f:%d", k ? ";" : "", scopePins[k], scopeSrc[k] >= 0 ? 'a' : 'd',
                    scopeMeas[k].hz, scopeMeas[k].duty, scopeMeas[k].vppmV);
  sendCtlQuiet('q', "%u|%d|%d|%d|%d|%d|%d|%s", (unsigned)c.divUs, c.mvDiv, scopeTrigPin, scopeTrigOk ? 1 : 0, c.chan, fps10,
               c.run ? 1 : 0, ch);
}

static std::atomic<int> lcdScopeFps10(0);

// Una vuelta del osciloscopio de la pantalla: captura continua mientras esta en marcha
static void lcdScopeStep() {
  LcdScopeCfg c;
  portENTER_CRITICAL(&lcdScopeMux);
  c = lcdScopeCfg;
  portEXIT_CRITICAL(&lcdScopeMux);
  if (!c.run) {
    lcdScopeSummary(c, 0);
    ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(200));
    return;
  }
  uint32_t t0 = millis();
  while (lcdScopeFrame.load() && lcdScopeOn.load() && millis() - t0 < 1000) vTaskDelay(pdMS_TO_TICKS(2));
  // en espejo, tambien espera a que la captura anterior haya salido hacia el movil (comparten las muestras)
  while (c.mirror && scopeReady.load() && lcdScopeOn.load() && millis() - t0 < 1500) vTaskDelay(pdMS_TO_TICKS(2));
  if (!lcdScopeOn.load()) return;
  static uint32_t lastMs = 0;   // como mucho unas 20 capturas por segundo
  uint32_t el = millis() - lastMs;
  if (el < 50) vTaskDelay(pdMS_TO_TICKS(50 - el));
  lastMs = millis();
  ScopeReq r = {c.divUs, LCD_SCOPE_N, c.trig >= 0 ? c.trig : c.chan, c.mirror ? c.dest : 0};
  scopeAbort.store(false);
  scopeBusy.store(true);
  scopeCapture(r, true);
  scopeBusy.store(false);
  if (scopeAbort.exchange(false) || !lcdScopeOn.load()) return;   // cambio de ajustes: otra captura
  scopeMeasure(c.divUs);
  lcdScopeFrame.store(true);
  lcdWake();
  static uint32_t fT0 = millis(), fN = 0;
  fN++;
  if (millis() - fT0 >= 2000) {
    lcdScopeFps10.store((int)(fN * 10000UL / (millis() - fT0)));
    fN = 0;
    fT0 = millis();
  }
  lcdScopeSummary(c, lcdScopeFps10.load());
}
#endif

static void scopeTask(void*) {
  for (;;) {
#if XRT_LCD
    if (lcdScopeOn.load()) {
      lcdScopeStep();
      continue;
    }
#endif
    ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
#if XRT_LCD
    if (lcdScopeOn.load()) continue;   // el osciloscopio del movil no va mientras se usa el de la pantalla
#endif
    while (scopeReady.load()) vTaskDelay(pdMS_TO_TICKS(5));   // espera a que se envie la anterior
    ScopeReq r;
    portENTER_CRITICAL(&scopeMux);
    r = scopeReq;
    portEXIT_CRITICAL(&scopeMux);
    scopeAbort.store(false);
    scopeBusy.store(true);
    scopeCapture(r, false);
    scopeBusy.store(false);
    if (scopeAbort.exchange(false)) xTaskNotifyGive(scopeTaskH);   // habia una peticion nueva
  }
}

// ---------------------------------------------------------------------
//  Pantalla de la placa (Waveshare ESP32-C6-LCD-1.47: ST7789 de 172x320)
//
//  Solo la toca la tarea xrtbox_lcd. Va por SPI con DMA (driver spi_master de
//  ESP-IDF): mientras se envia un trozo de imagen, el procesador ya prepara el
//  siguiente. Si un programa usa el SPI (SPI.begin), la pantalla le deja el bus
//  y lo recupera cuando el programa termina.
//
//  Imagen:  G<bytes>|<crc32 hex>|<ancho>|<alto>, H<RGB565>..., J   ->  Y1|... o Y0|...
//  Video:   V<bytes>|<crc32 hex>, U<datos>..., N                   ->  Z1|... o Z0|...
//  Control: Cv1 reproducir video, Cv0 pararlo, Cvd borrarlo, Cid borrar la imagen,
//           Ci estado, Cx salir del osciloscopio,
//           Cs<us/div>|<pin disparo>|<pin a ver o -1 = todos>|<mV/div>|<marcha 0/1>[|<espejo 0/1>]  osciloscopio
//              (espejo 1: cada captura se manda tambien al movil, como las del osciloscopio del movil)
//  Estado:  F<que se ve>|<imagen 0/1>|<fotogramas>|<fps>|<escala>|<bytes libres para video>|<fps reales x10>|<bytes del video>
//
//  Fichero de video (XRV1, little endian): "XRV1", u16 ancho, u16 alto, u8 escala (1 o 2),
//  u8 fps, u16 fotogramas, u32 JPEG mas grande, u32 reservado; despues cada fotograma:
//  u32 longitud + JPEG. Escala 2 = video de 86x160 ampliado al doble (modo fluido).
// ---------------------------------------------------------------------
static std::atomic<bool> lcdRedraw(false);
#if XRT_LCD
// foto y video: en la memoria interna, o en la tarjeta SD (ESP32-32E con tarjeta)
static fs::FS* mediaFs = &LittleFS;
#define MFS (*mediaFs)
static const char* IMG_PATH = "/xrtbox_imagen.rgb";
static const char* IMG_TMP = "/xrtbox_imagen.tmp";
static const char* VID_PATH = "/xrtbox_video.xrv";
static const char* VID_TMP = "/xrtbox_video.tmp";
static const char* MODE_PATH = "/xrtbox_pantalla.txt";
static uint64_t mediaTotal() {
#if XRT_E32
  if (mediaFs == &SD) return SD.totalBytes();
#endif
  return LittleFS.totalBytes();
}
static uint64_t mediaUsed() {
#if XRT_E32
  if (mediaFs == &SD) return SD.usedBytes();
#endif
  return LittleFS.usedBytes();
}
#if XRT_E32
// La ESP32-32E guarda foto y video en la memoria interna o en la tarjeta SD (en su carpeta /xrtbox):
// cada sitio tiene su foto y su video, y se elige cual se ve (mediaLoc) y donde se guarda lo que llega.
static int mediaLoc = 0;   // 0 memoria interna, 1 tarjeta SD
static void mediaUseMem() {
  mediaFs = &LittleFS;
  IMG_PATH = "/xrtbox_imagen.rgb";
  IMG_TMP = "/xrtbox_imagen.tmp";
  VID_PATH = "/xrtbox_video.xrv";
  VID_TMP = "/xrtbox_video.tmp";
  MODE_PATH = "/xrtbox_pantalla.txt";
  mediaLoc = 0;
}
static void mediaUseSd() {
  mediaFs = &SD;
  IMG_PATH = "/xrtbox/imagen.rgb";
  IMG_TMP = "/xrtbox/imagen.tmp";
  VID_PATH = "/xrtbox/video.xrv";
  VID_TMP = "/xrtbox/video.tmp";
  MODE_PATH = "/xrtbox/pantalla.txt";
  mediaLoc = 1;
}
static fs::FS& mediaFsAt(int loc) { return loc ? (fs::FS&)SD : (fs::FS&)LittleFS; }
static const char* mediaPathAt(int loc, bool video) {
  return loc ? (video ? "/xrtbox/video.xrv" : "/xrtbox/imagen.rgb") : (video ? "/xrtbox_video.xrv" : "/xrtbox_imagen.rgb");
}
static bool mediaHave(int loc, bool video) {
  if (loc == 1 && !sdMounted.load()) return false;
  return mediaFsAt(loc).exists(mediaPathAt(loc, video));
}
#endif
// ajustes de la pantalla (la 32E los guarda: girar 180 grados e invertir colores)
static bool lcdFlip = false;
static bool lcdInvert = LCD_INVERT_DEF;
static uint8_t lcdMadV() {
#if LCD_ILI9341
  return lcdFlip ? 0x88 : LCD_MAD_V;
#else
  return LCD_MAD_V;
#endif
}
static uint8_t lcdMadH() {
#if LCD_ILI9341
  return lcdFlip ? 0xE8 : LCD_MAD_H;
#else
  return LCD_MAD_H;
#endif
}
static const uint32_t LCD_SPI_HZ = 40000000;
#if XRT_E32
static const int LCD_NBUF = 2;   // 2 x 7,5 KB: el ESP32 clasico va justo de RAM
#else
static const int LCD_NBUF = 3;
#endif
#if XRT_E32
// el ESP32 clasico va justo de RAM (con Bluetooth): 16 lineas en vertical, 12 en horizontal (3 x 7,5 KB)
static const size_t LCD_BUFSZ = LCD_W * 16 * 2;
#else
static const size_t LCD_BUFSZ = LCD_W * 32 * 2;   // 32 lineas en vertical, 17 en horizontal
#endif
static const size_t XRV_HDR = 20;
static const uint32_t XRV_MAXFRAME = 60000;

static spi_device_handle_t lcdDev = nullptr;
static spi_transaction_t lcdTr[LCD_NBUF];
static uint8_t* lcdBuf[LCD_NBUF] = {};
static int lcdBufIdx = 0, lcdTrIdx = 0, lcdInflight = 0;
static int lcdOrientNow = -1;          // 0 vertical, 1 horizontal (osciloscopio)
static bool lcdPanelReady = false;
static bool lcdLightOn = false;
static uint32_t lcdIdleSince = 0;
static std::atomic<bool> lcdBusUp(false);
static std::atomic<bool> lcdProgSpi(false);    // un programa usa el SPI
static SemaphoreHandle_t lcdBusSem = nullptr;  // quien tiene el bus SPI (la pantalla o el programa)
static bool lcdProgHolds = false;              // solo lo toca la tarea del interprete
static std::atomic<bool> lcdWantVideo(false);
static std::atomic<bool> lcdVideoOpen(false);
static std::atomic<bool> lcdStatusReq(false);
static std::atomic<int> lcdShowing(0);         // 0 logo, 1 imagen, 2 video, 3 osciloscopio, 4 ocupada
static std::atomic<int> lcdFps10(0);

// Vigilancia: cada operacion de la pantalla se apunta (aqui y en la memoria RTC). Si una tarda
// mas de 12 s (bloqueada) loop() reinicia la placa; si se cae en ella, el siguiente arranque lo sabe.
static std::atomic<uint32_t> lcdOpSince(0);
static int lcdOpDepth = 0;   // solo la tarea de la pantalla
static const char* volatile lcdOpName = "";
struct LcdOp {
  explicit LcdOp(const char* n) {
    if (lcdOpDepth++ == 0) {
      rtcLcdOp = 1;
      lcdOpName = n;
      lcdOpSince.store(millis() | 1u);
    }
  }
  ~LcdOp() {
    if (--lcdOpDepth == 0) {
      rtcLcdOp = 0;
      lcdOpSince.store(0);
    }
  }
};

static void lcdSetShowing(int v) {   // lo que se ve; si cambia, se avisa a la app
  if (lcdShowing.exchange(v) != v) lcdStatusReq.store(true);
}

static void sendCtlQuiet(char type, const char* fmt, ...) {   // como sendCtl, sin repetirlo por el Serial
  CtlMsg m;
  m.text[0] = type;
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(m.text + 1, sizeof(m.text) - 1, fmt, ap);
  va_end(ap);
  if (ctlQueue && (bleConnected.load() || usbAppActive())) xQueueSend(ctlQueue, &m, 0);
}

// ---- bus SPI con DMA ----
static bool lcdBufsReady() {
  for (int i = 0; i < LCD_NBUF; i++) {
    if (lcdBuf[i]) continue;
    lcdBuf[i] = (uint8_t*)heap_caps_malloc(LCD_BUFSZ, MALLOC_CAP_DMA | MALLOC_CAP_INTERNAL);
    if (!lcdBuf[i]) return false;
  }
  return true;
}

static void lcdWaitOne() {
  spi_transaction_t* r = nullptr;
  if (spi_device_get_trans_result(lcdDev, &r, pdMS_TO_TICKS(500)) == ESP_OK) lcdInflight--;
  else lcdInflight = 0;
}

static void lcdFlush() {   // espera a que salga todo lo que esta en cola
  while (lcdInflight > 0 && lcdDev) lcdWaitOne();
  lcdInflight = 0;
}

static bool lcdBusInit() {
  if (lcdBusUp.load()) return true;
  if (xSemaphoreTake(lcdBusSem, 0) != pdTRUE) return false;   // lo tiene un programa
  spi_bus_config_t bc;
  memset(&bc, 0, sizeof bc);
  bc.mosi_io_num = LCD_MOSI;
  bc.miso_io_num = -1;
  bc.sclk_io_num = LCD_SCLK;
  bc.quadwp_io_num = -1;
  bc.quadhd_io_num = -1;
  bc.data4_io_num = -1;
  bc.data5_io_num = -1;
  bc.data6_io_num = -1;
  bc.data7_io_num = -1;
  bc.max_transfer_sz = LCD_BUFSZ + 64;
  if (spi_bus_initialize(SPI2_HOST, &bc, SPI_DMA_CH_AUTO) != ESP_OK) {
    xSemaphoreGive(lcdBusSem);
    return false;
  }
  spi_device_interface_config_t dc;
  memset(&dc, 0, sizeof dc);
  dc.mode = 0;
  dc.clock_speed_hz = LCD_SPI_HZ;
  dc.spics_io_num = LCD_CS;
  dc.queue_size = LCD_NBUF + 1;
  if (spi_bus_add_device(SPI2_HOST, &dc, &lcdDev) != ESP_OK) {
    spi_bus_free(SPI2_HOST);
    lcdDev = nullptr;
    xSemaphoreGive(lcdBusSem);
    return false;
  }
  lcdInflight = 0;
  lcdBusUp.store(true);
  return true;
}

static void lcdBusFree() {
  LcdOp op("lcdBusFree");
  if (!lcdBusUp.load()) return;
  lcdFlush();
  spi_bus_remove_device(lcdDev);
  lcdDev = nullptr;
  spi_bus_free(SPI2_HOST);
  pinMode(LCD_CS, OUTPUT);   // CS de la pantalla desconectado del SPI y en reposo
  digitalWrite(LCD_CS, HIGH);
  lcdBusUp.store(false);
  xSemaphoreGive(lcdBusSem);
}

static void lcdBufsFree() {
  for (int i = 0; i < LCD_NBUF; i++) {
    if (lcdBuf[i]) heap_caps_free(lcdBuf[i]);
    lcdBuf[i] = nullptr;
  }
}

static void lcdSend(const uint8_t* d, size_t n) {   // envio sincrono (ordenes y parametros)
  spi_transaction_t t;
  memset(&t, 0, sizeof t);
  t.length = n * 8;
  if (n <= 4) {
    t.flags = SPI_TRANS_USE_TXDATA;
    memcpy(t.tx_data, d, n);
  } else {
    t.tx_buffer = d;
  }
  spi_device_polling_transmit(lcdDev, &t);
}

static void lcdCmd(uint8_t c, const uint8_t* d, size_t n) {
  lcdFlush();
  digitalWrite(LCD_DC, LOW);
  lcdSend(&c, 1);
  digitalWrite(LCD_DC, HIGH);
  if (n) lcdSend(d, n);
}

static uint8_t* lcdNextBuf() {   // buffer libre (como mucho hay otros dos saliendo por DMA)
  while (lcdInflight >= LCD_NBUF - 1) lcdWaitOne();
  uint8_t* b = lcdBuf[lcdBufIdx];
  lcdBufIdx = (lcdBufIdx + 1) % LCD_NBUF;
  return b;
}

static void lcdQueue(const uint8_t* b, size_t n) {   // pixeles: se envian en segundo plano
  if (!n) return;
  spi_transaction_t& t = lcdTr[lcdTrIdx];
  lcdTrIdx = (lcdTrIdx + 1) % LCD_NBUF;
  memset(&t, 0, sizeof t);
  t.length = n * 8;
  t.tx_buffer = b;
  if (spi_device_queue_trans(lcdDev, &t, pdMS_TO_TICKS(500)) == ESP_OK) lcdInflight++;
}

static void lcdOrient(int o) {
  if (o == lcdOrientNow) return;
  uint8_t v = o ? lcdMadH() : lcdMadV();   // horizontal: filas y columnas cambiadas
  lcdCmd(0x36, &v, 1);
  lcdOrientNow = o;
}

static void lcdWindow(int x0, int y0, int x1, int y1) {   // en la orientacion actual; deja la RAM lista para pixeles
  int xo = lcdOrientNow == 1 ? 0 : LCD_XOFF;
  int yo = lcdOrientNow == 1 ? LCD_XOFF : LCD_YOFF;
  x0 += xo; x1 += xo; y0 += yo; y1 += yo;
  uint8_t ca[4] = {(uint8_t)(x0 >> 8), (uint8_t)(x0 & 0xFF), (uint8_t)(x1 >> 8), (uint8_t)(x1 & 0xFF)};
  uint8_t ra[4] = {(uint8_t)(y0 >> 8), (uint8_t)(y0 & 0xFF), (uint8_t)(y1 >> 8), (uint8_t)(y1 & 0xFF)};
  lcdCmd(0x2A, ca, 4);
  lcdCmd(0x2B, ra, 4);
  lcdCmd(0x2C, nullptr, 0);
}

static void lcdLight() {
  if (lcdLightOn) return;
  digitalWrite(LCD_BL, HIGH);
  lcdLightOn = true;
}

// Bus y pantalla listos para dibujar (false si el SPI lo tiene un programa)
static bool lcdStart() {
  LcdOp op("lcdStart");
  if (lcdProgSpi.load()) return false;
  if (!lcdBufsReady()) return false;
  if (!lcdBusInit()) return false;
  lcdIdleSince = millis();
  if (lcdPanelReady) return true;
  pinMode(LCD_DC, OUTPUT);
  pinMode(LCD_BL, OUTPUT);
  digitalWrite(LCD_DC, HIGH);
  digitalWrite(LCD_BL, LOW);
  uint8_t v;
#if LCD_RST >= 0
  pinMode(LCD_RST, OUTPUT);
  digitalWrite(LCD_RST, LOW);
  delay(20);
  digitalWrite(LCD_RST, HIGH);
  delay(120);
#endif
#if LCD_ILI9341
  // ILI9341 (como la libreria de Adafruit)
  static const uint8_t ef[] = {0x03, 0x80, 0x02}, cf[] = {0x00, 0xC1, 0x30}, ed[] = {0x64, 0x03, 0x12, 0x81};
  static const uint8_t e8[] = {0x85, 0x00, 0x78}, cb[] = {0x39, 0x2C, 0x00, 0x34, 0x02}, ea[] = {0x00, 0x00};
  static const uint8_t c5[] = {0x3E, 0x28}, b1[] = {0x00, 0x18}, b6[] = {0x08, 0x82, 0x27};
  static const uint8_t gp[] = {0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00};
  static const uint8_t gn[] = {0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F};
  lcdCmd(0x01, nullptr, 0);   // reset por software (el pin de reset es el EN del ESP32)
  delay(150);
  lcdCmd(0xEF, ef, 3);
  lcdCmd(0xCF, cf, 3);
  lcdCmd(0xED, ed, 4);
  lcdCmd(0xE8, e8, 3);
  lcdCmd(0xCB, cb, 5);
  v = 0x20; lcdCmd(0xF7, &v, 1);
  lcdCmd(0xEA, ea, 2);
  v = 0x23; lcdCmd(0xC0, &v, 1);
  v = 0x10; lcdCmd(0xC1, &v, 1);
  lcdCmd(0xC5, c5, 2);
  v = 0x86; lcdCmd(0xC7, &v, 1);
  v = lcdMadV(); lcdCmd(0x36, &v, 1);
  v = 0x00; lcdCmd(0x37, &v, 1);
  v = 0x55; lcdCmd(0x3A, &v, 1);   // 16 bits por pixel
  lcdCmd(0xB1, b1, 2);
  lcdCmd(0xB6, b6, 3);
  v = 0x00; lcdCmd(0xF2, &v, 1);
  v = 0x01; lcdCmd(0x26, &v, 1);
  lcdCmd(0xE0, gp, sizeof gp);
  lcdCmd(0xE1, gn, sizeof gn);
  lcdCmd(lcdInvert ? 0x21 : 0x20, nullptr, 0);
  lcdCmd(0x11, nullptr, 0);   // salir del modo reposo
  delay(120);
  lcdCmd(0x29, nullptr, 0);   // pantalla encendida
#else
  static const uint8_t porch[] = {0x0C, 0x0C, 0x00, 0x33, 0x33};
  static const uint8_t gp[] = {0xF0, 0x00, 0x04, 0x04, 0x04, 0x05, 0x29, 0x33, 0x3E, 0x38, 0x12, 0x12, 0x28, 0x30};
  static const uint8_t gn[] = {0xF0, 0x07, 0x0A, 0x0D, 0x0B, 0x07, 0x28, 0x33, 0x3E, 0x36, 0x14, 0x14, 0x29, 0x32};
  static const uint8_t pw[] = {0xA4, 0xA1};
  lcdCmd(0x11, nullptr, 0);   // salir del modo reposo
  delay(120);
  v = lcdMadV(); lcdCmd(0x36, &v, 1);   // vertical, RGB
  v = 0x05; lcdCmd(0x3A, &v, 1);   // 16 bits por pixel
  lcdCmd(0xB2, porch, sizeof porch);
  v = 0x35; lcdCmd(0xB7, &v, 1);
  v = 0x35; lcdCmd(0xBB, &v, 1);
  v = 0x2C; lcdCmd(0xC0, &v, 1);
  v = 0x01; lcdCmd(0xC2, &v, 1);
  v = 0x13; lcdCmd(0xC3, &v, 1);
  v = 0x20; lcdCmd(0xC4, &v, 1);
  v = 0x0F; lcdCmd(0xC6, &v, 1);
  lcdCmd(0xD0, pw, 2);
  lcdCmd(0xE0, gp, sizeof gp);
  lcdCmd(0xE1, gn, sizeof gn);
  lcdCmd(lcdInvert ? 0x21 : 0x20, nullptr, 0);   // colores invertidos (panel IPS)
  lcdCmd(0x29, nullptr, 0);   // pantalla encendida
#endif
  lcdOrientNow = 0;
  lcdPanelReady = true;
  return true;
}

// ---- el programa pide el SPI (tarea del interprete) ----
static void lcdWake() {
  if (lcdTaskH) xTaskNotifyGive(lcdTaskH);
}

static void lcdProgramWantsSpi() {
  if (lcdProgHolds || !lcdBusSem) return;
  lcdProgSpi.store(true);
  lcdWake();
  // la tarea de la pantalla termina el trozo que esta enviando y suelta el bus
  lcdProgHolds = xSemaphoreTake(lcdBusSem, pdMS_TO_TICKS(2000)) == pdTRUE;
}

static void lcdProgramDoneSpi() {
  if (lcdProgHolds) xSemaphoreGive(lcdBusSem);
  lcdProgHolds = false;
  if (lcdProgSpi.exchange(false)) {
    lcdRedraw.store(true);
    lcdWake();
  }
}

// ---- imagen guardada y logo ----
static bool lcdDrawImage() {
  LcdOp op("lcdDrawImage");
  File f = MFS.open(IMG_PATH, "r");
  if (!f) return false;
  if (f.size() != (size_t)LCD_W * LCD_H * 2) {
    f.close();
    return false;
  }
  lcdOrient(0);
  lcdWindow(0, 0, LCD_W - 1, LCD_H - 1);
  for (;;) {
    uint8_t* b = lcdNextBuf();
    size_t n = f.read(b, LCD_BUFSZ);
    if (n == 0) break;
    lcdQueue(b, n);
    if (n < LCD_BUFSZ) break;
  }
  f.close();
  lcdFlush();
  return true;
}

// esclavo: una cadena de 3 eslabones pixelada, solo en gris sobre negro (34 x 64 celdas de 5 px)
static const char* const kChain[64] = {
    "                                  ",
    "             #######.             ",
    "            #########.            ",
    "           ###......##.           ",
    "          ###.      .##.          ",
    "          ##.        .#.          ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         .#.          ##.         ",
    "          ##.  ###.  ##.          ",
    "          .#. #####. ##.          ",
    "           .. #####. #.           ",
    "            . ##..#. .            ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "              #.  #.              ",
    "             #######.             ",
    "            #########.            ",
    "           ###########.           ",
    "          ###..####..##.          ",
    "          ##.  ....  .#.          ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         ##.          ##.         ",
    "         .#.          ##.         ",
    "          ##.        ##.          ",
    "          .##.      ###.          ",
    "           .##########.           ",
    "            .########.            ",
    "             ........             ",
    "                                  ",
};

static void lcdDrawChain() {
  LcdOp op("lcdDrawChain");
  const uint16_t GRAY = 0x9CF3, DARK = 0x5ACB;   // #9C9C9C y #585858
  const int CW = 34, CH = 64, CS = 5;
  const int ox = (LCD_W - CW * CS) / 2, oy = (LCD_H - CH * CS) / 2;
  lcdOrient(0);
  lcdWindow(0, 0, LCD_W - 1, LCD_H - 1);
  const int band = (int)(LCD_BUFSZ / (LCD_W * 2));
  for (int y0 = 0; y0 < LCD_H; y0 += band) {
    int rows = LCD_H - y0 < band ? LCD_H - y0 : band;
    uint8_t* b = lcdNextBuf();
    for (int r = 0; r < rows; r++) {
      int y = y0 + r, cy = (y - oy) / CS;
      for (int x = 0; x < LCD_W; x++) {
        int cx = (x - ox) / CS;
        uint16_t c = 0;
        if (y >= oy && x >= ox && cy < CH && cx < CW) {
          char k = kChain[cy][cx];
          c = k == '#' ? GRAY : (k == '.' ? DARK : 0);
        }
        size_t o = ((size_t)r * LCD_W + x) * 2;
        b[o] = (uint8_t)(c >> 8);
        b[o + 1] = (uint8_t)(c & 0xFF);
      }
    }
    lcdQueue(b, (size_t)rows * LCD_W * 2);
  }
  lcdFlush();
}

// sin imagen: el simbolo de radiactividad en morado sobre negro
static void lcdDrawLogo() {
  LcdOp op("lcdDrawLogo");
  const uint16_t NEON = 0xB13F, DARK = 0x2008;
  const float cx = LCD_W / 2.0f, cy = LCD_H / 2.0f, R = LCD_W * 0.41f;
  lcdOrient(0);
  lcdWindow(0, 0, LCD_W - 1, LCD_H - 1);
  const int band = (int)(LCD_BUFSZ / (LCD_W * 2));
  for (int y0 = 0; y0 < LCD_H; y0 += band) {
    int rows = LCD_H - y0 < band ? LCD_H - y0 : band;
    uint8_t* b = lcdNextBuf();
    for (int r = 0; r < rows; r++) {
      int y = y0 + r;
      for (int x = 0; x < LCD_W; x++) {
        float dx = x - cx, dy = y - cy;
        float rr = sqrtf(dx * dx + dy * dy);
        uint16_t c = 0x0000;
        if (rr < R * 1.18f) {
          if (rr >= R * 1.08f) c = NEON;                    // aro exterior
          else if (rr < R * 0.16f) c = NEON;                // centro
          else if (rr < R * 0.24f) c = 0x0000;
          else if (rr < R) {
            float a = atan2f(dy, dx) * 57.2958f + 90.0f;   // grados, aspas arriba-izquierda-derecha
            if (a < 0) a += 360.0f;
            c = fmodf(a + 30.0f, 120.0f) >= 60.0f ? NEON : DARK;
          }
        }
        size_t o = ((size_t)r * LCD_W + x) * 2;
        b[o] = (uint8_t)(c >> 8);
        b[o + 1] = (uint8_t)(c & 0xFF);
      }
    }
    lcdQueue(b, (size_t)rows * LCD_W * 2);
  }
  lcdFlush();
}

// ---- video MJPEG ----
static File vidF;
static JPEGDEC* vidDec = nullptr;
static uint8_t* vidJpg = nullptr;
static uint16_t* vidRow = nullptr;   // una fila de bloques JPEG (16 lineas) a la resolucion del video
static int vidW = 0, vidH = 0, vidScale = 1, vidFps = 30, vidFrames = 0, vidIdx = 0;
static uint32_t vidMax = 0;
static int64_t vidNext = 0, vidT0 = 0;
static uint32_t vidCount = 0;
static bool vidSizeOk = false;

static uint32_t rd32(const uint8_t* p) { return p[0] | (p[1] << 8) | (p[2] << 16) | ((uint32_t)p[3] << 24); }
static uint16_t rd16(const uint8_t* p) { return (uint16_t)(p[0] | (p[1] << 8)); }

// Lee y comprueba la cabecera de un video (y, si walk, todas las longitudes)
static bool xrvCheck(File& f, int& w, int& h, int& scale, int& fps, int& frames, uint32_t& maxf, bool walk) {
  uint8_t hd[XRV_HDR];
  f.seek(0);
  if (f.read(hd, XRV_HDR) != XRV_HDR || memcmp(hd, "XRV1", 4) != 0) return false;
  w = rd16(hd + 4);
  h = rd16(hd + 6);
  scale = hd[8];
  fps = hd[9];
  frames = rd16(hd + 10);
  maxf = rd32(hd + 12);
  if (scale < 1 || scale > 2 || w * scale != LCD_W || h * scale != LCD_H) return false;
  if (fps < 1 || fps > 60 || frames < 1 || maxf < 16 || maxf > XRV_MAXFRAME) return false;
  if (!walk) return true;
  size_t pos = XRV_HDR, size = f.size();
  for (int i = 0; i < frames; i++) {
    uint8_t lb[4];
    f.seek(pos);
    if (f.read(lb, 4) != 4) return false;
    uint32_t len = rd32(lb);
    if (len < 16 || len > maxf) return false;
    pos += 4 + len;
    if (pos > size) return false;
  }
  return pos == size;
}

static int vidDraw(JPEGDRAW* d) {
  int w = vidW;
  int x = d->x, cw = d->iWidthUsed;
  if (x >= w) return 1;
  if (x + cw > w) cw = w - x;
  int rows = d->iHeight > 16 ? 16 : d->iHeight;
  for (int r = 0; r < rows; r++) memcpy(vidRow + r * w + x, d->pPixels + r * d->iWidth, (size_t)cw * 2);
  if (x + cw < w) return 1;   // falta el resto de la fila
  uint8_t* b = lcdNextBuf();
  if (vidScale == 1) {
    memcpy(b, vidRow, (size_t)rows * w * 2);
    lcdQueue(b, (size_t)rows * w * 2);
  } else {   // cada pixel se convierte en 2x2 (en trozos, si el buffer no da para las 32 lineas)
    const int per = (int)(LCD_BUFSZ / ((size_t)w * 8));   // filas del video por buffer
    for (int r0 = 0; r0 < rows; r0 += per) {
      int n = rows - r0 < per ? rows - r0 : per;
      if (r0) b = lcdNextBuf();
      uint32_t* o = (uint32_t*)b;
      for (int r = 0; r < n; r++) {
        const uint16_t* s = vidRow + (r0 + r) * w;
        uint32_t* line = o + (size_t)r * 2 * w;
        for (int i = 0; i < w; i++) {
          uint32_t p = s[i];
          line[i] = p | (p << 16);
        }
        memcpy(line + w, line, (size_t)w * 4);
      }
      lcdQueue(b, (size_t)n * 2 * w * 4);
    }
  }
  return 1;
}

static void vidClose() {
  LcdOp op("vidClose");
  lcdFlush();
  if (vidF) vidF.close();
  delete vidDec;
  vidDec = nullptr;
  free(vidJpg);
  vidJpg = nullptr;
  free(vidRow);
  vidRow = nullptr;
  lcdVideoOpen.store(false);
  lcdFps10.store(0);
}

static bool vidOpen() {
  LcdOp op("vidOpen");
  File f = MFS.open(VID_PATH, "r");
  if (!f) return false;
  int w, h, sc, fps, fr;
  uint32_t mx;
  if (!xrvCheck(f, w, h, sc, fps, fr, mx, false)) {
    f.close();
    return false;
  }
  vidJpg = (uint8_t*)malloc(mx);
  vidRow = (uint16_t*)malloc((size_t)w * 16 * 2);
  vidDec = new (std::nothrow) JPEGDEC();
  if (!vidJpg || !vidRow || !vidDec) {
    f.close();
    vidClose();
    return false;
  }
  vidF = f;
  vidF.seek(XRV_HDR);
  vidW = w; vidH = h; vidScale = sc; vidFps = fps; vidFrames = fr; vidMax = mx;
  vidIdx = 0;
  vidSizeOk = false;
  vidNext = esp_timer_get_time();
  vidT0 = vidNext;
  vidCount = 0;
  lcdOrient(0);
  lcdWindow(0, 0, LCD_W - 1, LCD_H - 1);
  lcdVideoOpen.store(true);
  return true;
}

static bool vidStep() {
  LcdOp op("vidStep");
  if (vidIdx >= vidFrames) {   // vuelve a empezar
    vidF.seek(XRV_HDR);
    vidIdx = 0;
  }
  uint8_t lb[4];
  if (vidF.read(lb, 4) != 4) return false;
  uint32_t len = rd32(lb);
  if (len < 16 || len > vidMax) return false;
  if (vidF.read(vidJpg, len) != len) return false;
  vidIdx++;
  lcdCmd(0x2C, nullptr, 0);   // espera al fotograma anterior y vuelve al principio de la pantalla
  if (!vidDec->openRAM(vidJpg, (int)len, vidDraw)) return false;
  if (!vidSizeOk) {
    if (vidDec->getWidth() != vidW || vidDec->getHeight() != vidH) {
      vidDec->close();
      return false;
    }
    vidSizeOk = true;
  }
  vidDec->setPixelType(RGB565_BIG_ENDIAN);
  int ok = vidDec->decode(0, 0, 0);
  vidDec->close();
  return ok == 1;
}

static void lcdSaveMode(bool video) {
  File f = MFS.open(MODE_PATH, "w");
  if (f) {
    f.print(video ? "video" : "imagen");
    f.close();
  }
}

static void lcdLoadMode() {
  File f = MFS.open(MODE_PATH, "r");
  if (!f) return;
  String s = f.readString();
  f.close();
  lcdWantVideo.store(strcmp(s.c_str(), "video") == 0 && MFS.exists(VID_PATH));
}

// Para el video y espera a que se cierre su fichero (desde otra tarea)
static void lcdStopVideoSync() {
  lcdWantVideo.store(false);
  lcdWake();
  for (int i = 0; i < 300 && lcdVideoOpen.load(); i++) delay(5);
}

#if XRT_E32
// Elige de donde salen la foto y el video que se ven (y donde se guardan los que lleguen)
static bool mediaSelect(int loc) {
  if (loc != 0 && loc != 1) return false;
  if (loc == 1 && !sdMounted.load()) return false;
  if (loc == mediaLoc) return true;
  lcdStopVideoSync();   // el video abierto es del otro sitio
  if (loc) mediaUseSd();
  else mediaUseMem();
  Preferences pr;
  if (pr.begin("xrtbox", false)) {
    pr.putUChar("mloc", (uint8_t)loc);
    pr.end();
  }
  lcdRedraw.store(true);
  lcdStatusReq.store(true);
  lcdWake();
  return true;
}
// bytes que puede ocupar un video nuevo en ese sitio (el que hay alli se sustituye)
static long mediaFreeAt(int loc) {
  if (loc == 1 && !sdMounted.load()) return 0;
  uint64_t tot = loc ? SD.totalBytes() : LittleFS.totalBytes(), used = loc ? SD.usedBytes() : LittleFS.usedBytes();
  long vb = 0;
  File f = mediaFsAt(loc).open(mediaPathAt(loc, true), "r");
  if (f) {
    vb = (long)f.size();
    f.close();
  }
  int64_t a = (int64_t)tot - (int64_t)used + vb - 48 * 1024;
  if (a < 0) a = 0;
  if (a > 0x7FFFFFFF) a = 0x7FFFFFFF;
  return (long)a;
}
#endif

static void lcdSendStatus() {
  if (!ctlQueue) return;   // aun arrancando (la memoria puede estar montandose): la app lo pide al enlazar
  static const char* names[] = {"logo", "imagen", "video", "osciloscopio", "ocupada", "maestro"};
  int w = 0, h = 0, sc = 0, fps = 0, fr = 0;
  uint32_t mx = 0;
  size_t vbytes = 0;
  File f = MFS.open(VID_PATH, "r");
  if (f) {
    vbytes = f.size();
    if (!xrvCheck(f, w, h, sc, fps, fr, mx, false)) fr = fps = sc = 0;
    f.close();
  }
  long avail = (long)(long)mediaTotal() - (long)(long)mediaUsed() + (long)vbytes - 48L * 1024;
  if (avail < 0) avail = 0;
  int s = lcdShowing.load();
  // despues: tarjeta SD|sitio que se ve|libre para video en la memoria|libre en la SD|que hay (bits: foto y
  // video de la memoria, foto y video de la SD)
#if XRT_E32
  bool sd = sdMounted.load();
  int have = (mediaHave(0, false) ? 1 : 0) | (mediaHave(0, true) ? 2 : 0) | (mediaHave(1, false) ? 4 : 0) | (mediaHave(1, true) ? 8 : 0);
  long memFree = mediaFreeAt(0), sdFree = sd ? mediaFreeAt(1) : 0;
  int loc = mediaLoc;
#else
  bool sd = false;
  int have = (MFS.exists(IMG_PATH) ? 1 : 0) | (vbytes ? 2 : 0);
  long memFree = avail, sdFree = 0;
  int loc = 0;
#endif
  sendCtlQuiet('F', "%s|%d|%d|%d|%d|%ld|%d|%u|%d|%d|%ld|%ld|%d", names[s < 0 || s > 5 ? 0 : s], MFS.exists(IMG_PATH) ? 1 : 0,
               fr, fps, sc, avail, lcdFps10.load(), (unsigned)vbytes, sd ? 1 : 0, loc, memFree, sdFree, have);
}

// ---- osciloscopio en la pantalla (horizontal, 320x172) ----
static const int SC_W = LCD_H, SC_H = LCD_W;   // en horizontal
static const int SC_GX = (SC_W - 300) / 2, SC_GY = 11, SC_DX = 30, SC_DY = (SC_H - SC_GY - 1) / 8;   // rejilla de 10x8 cuadros
#if XRT_E32   // en la ESP32-32E la pantalla solo tiene verde fosforito y negro
static const uint16_t SC_GREEN = 0x3FE2, SC_GLOW = 0x0000, SC_DOT = 0x3FE2, SC_DOTC = 0x3FE2,
                      SC_EDGE = 0x3FE2, SC_BAR = 0x0000, SC_TEXT = 0x3FE2, SC_NEON = 0x3FE2, SC_AMBER = 0x3FE2;
#else
static const uint16_t SC_GREEN = 0x3FE2, SC_GLOW = 0x1401, SC_DOT = 0x4208, SC_DOTC = 0x7BEF,
                      SC_EDGE = 0x52AA, SC_BAR = 0x1082, SC_TEXT = 0xCE79, SC_NEON = 0xB13F, SC_AMBER = 0xFD20;
#endif
static int16_t (*scLo)[300] = nullptr;   // [SCOPE_MAXPINS][300]: solo mientras el osciloscopio esta en la pantalla
static int16_t (*scHi)[300] = nullptr;
static bool scBufs() {
  if (!scLo) scLo = (int16_t(*)[300])malloc(sizeof(int16_t) * SCOPE_MAXPINS * 300);
  if (!scHi) scHi = (int16_t(*)[300])malloc(sizeof(int16_t) * SCOPE_MAXPINS * 300);
  return scLo && scHi;
}
static void scBufsFree() {
  free(scLo);
  free(scHi);
  scLo = nullptr;
  scHi = nullptr;
}

#include "xrtbox_font5x7.h"

static inline uint16_t scSw(uint16_t c) { return (uint16_t)((c >> 8) | (c << 8)); }   // RGB565 con el byte alto primero

static void scText(uint16_t* buf, int s0, int rows, const ScText& t) {
#if XRT_E32
  uint16_t c = scSw(0x3FE2);   // en la 32E todas las letras en verde fosforito
#else
  uint16_t c = scSw(t.c);
#endif
  int x = t.x;
  for (const char* p = t.t; *p && x < SC_W; p++, x += 6) {
    int ch = (unsigned char)*p;
    if (ch < 32 || ch > 126) ch = '?';
    const uint8_t* g = kFont5x7 + (ch - 32) * 5;
    for (int col = 0; col < 5; col++) {
      int px = x + col;
      if (px < 0 || px >= SC_W) continue;
      for (int r = 0; r < 7; r++) {
        if (!(g[col] & (1 << r))) continue;
        int py = t.y + r - s0;
        if (py >= 0 && py < rows) buf[py * SC_W + px] = c;
      }
    }
  }
}

static void scFmtHz(char* o, size_t n, float hz) {
  if (hz <= 0) snprintf(o, n, "---");
  else if (hz >= 1e6f) snprintf(o, n, "%.2f MHz", hz / 1e6f);
  else if (hz >= 1e3f) snprintf(o, n, "%.2f kHz", hz / 1e3f);
  else snprintf(o, n, "%.1f Hz", hz);
}

static void scFmtDiv(char* o, size_t n, uint32_t us) {
  if (us >= 1000000) snprintf(o, n, "%g s/div", us / 1e6);
  else if (us >= 1000) snprintf(o, n, "%g ms/div", us / 1e3);
  else snprintf(o, n, "%u us/div", (unsigned)us);
}

static void scFmtVolt(char* o, size_t n, int mv) {
  if (mv >= 1000) snprintf(o, n, "%g V/div", mv / 1000.0);
  else snprintf(o, n, "%d mV/div", mv);
}

static void scAdd(ScText* tx, int& nt, int x, int y, uint16_t col, const char* t) {
  if (nt >= 24) return;
  tx[nt].x = x;
  tx[nt].y = y;
  tx[nt].c = col;
  snprintf(tx[nt].t, sizeof tx[nt].t, "%s", t);
  nt++;
}

static void lcdDrawScope() {
  LcdOp op("lcdDrawScope");
  if (!scBufs()) return;   // sin RAM: no se dibuja
  LcdScopeCfg c;
  portENTER_CRITICAL(&lcdScopeMux);
  c = lcdScopeCfg;
  portEXIT_CRITICAL(&lcdScopeMux);
  int np = scopeNp, n = scopeN;
  // canales que se ven: uno (el elegido) o todos, cada uno en su franja
  int show[SCOPE_MAXPINS], ns = 0;
  for (int k = 0; k < np; k++)
    if (scopePins[k] == c.chan) show[ns++] = k;
  if (ns == 0)
    for (int k = 0; k < np; k++) show[ns++] = k;
  const int gh = 8 * SC_DY;
  int bandH = ns > 0 ? gh / ns : gh;
  float vdiv = c.mvDiv / 1000.0f;
  for (int s = 0; s < ns; s++) {
    int k = show[s];
    int top = SC_GY + s * bandH;
    float pxDiv = bandH / 8.0f;
    float base = top + bandH - pxDiv;   // 0 V una division por encima del borde de abajo
    float pxV = pxDiv / vdiv;
    const uint8_t* d = scopeData + k * n;
    int prevY = 0;
    for (int x = 0; x < 300; x++) {
      int i = n > 1 ? (int)((long)x * (n - 1) / 299) : 0;
      int j = n > 1 ? (int)((long)(x + 1) * (n - 1) / 299) : 0;
      if (j >= n) j = n - 1;
      int lo = 255, hi = 0;
      for (int q = i; q <= j; q++) {
        if (d[q] < lo) lo = d[q];
        if (d[q] > hi) hi = d[q];
      }
      int y1 = (int)lroundf(base - hi * 3.3f / 255.0f * pxV);
      int y2 = (int)lroundf(base - lo * 3.3f / 255.0f * pxV);
      if (x > 0) {   // une con la columna anterior
        if (prevY < y1) y1 = prevY;
        if (prevY > y2) y2 = prevY;
      }
      prevY = (int)lroundf(base - d[j] * 3.3f / 255.0f * pxV);
      if (y1 < top) y1 = top;
      if (y2 > top + bandH - 1) y2 = top + bandH - 1;
      if (y1 > top + bandH - 1) y1 = top + bandH - 1;
      if (y2 < top) y2 = top;
      scLo[s][x] = (int16_t)y1;
      scHi[s][x] = (int16_t)y2;
    }
  }
  // textos
  static ScText tx[24];
  int nt = 0;
#define add(X, Y, COL, T) scAdd(tx, nt, X, Y, COL, T)
  char a[48], b2[24];
  add(2, 2, SC_NEON, "OSC");
  scFmtDiv(a, sizeof a, c.divUs);
  add(28, 2, SC_TEXT, a);
  scFmtVolt(a, sizeof a, c.mvDiv);
  add(112, 2, SC_TEXT, a);
  if (scopeTrigPin >= 0) {
    snprintf(a, sizeof a, "Disparo GPIO%d", scopeTrigPin);
    add(184, 2, SC_TEXT, a);
  }
  if (!c.run) add(SC_W - 2 - 5 * 6, 2, SC_AMBER, "PAUSA");
  else if (scopeTrigPin >= 0 && !scopeTrigOk) add(SC_W - 2 - 3 * 6, 2, SC_AMBER, "T?");
  if (ns == 0) {
    add(70, 70, SC_TEXT, "Sin pines activos");
    add(34, 86, SC_TEXT, "Carga un programa con salidas");
  }
  for (int s = 0; s < ns; s++) {
    int k = show[s];
    scFmtHz(b2, sizeof b2, scopeMeas[k].hz);
    if (ns == 1) {
      if (scopeSrc[k] >= 0) snprintf(a, sizeof a, "GPIO%d  %s  %.2f Vpp", scopePins[k], b2, scopeMeas[k].vppmV / 1000.0f);
      else snprintf(a, sizeof a, "GPIO%d  %s  %.1f %%", scopePins[k], b2, scopeMeas[k].duty);
      add(SC_GX + 3, SC_GY + gh - 10, SC_GREEN, a);
    } else {
      snprintf(a, sizeof a, "%d %s %.0f%%", scopePins[k], b2, scopeMeas[k].duty);
      add(SC_GX + 3, SC_GY + s * bandH + 2, SC_GREEN, a);
    }
  }
#undef add
  // dibujo por franjas de 17 lineas (cada una sale por DMA mientras se prepara la siguiente)
  lcdOrient(1);
  lcdWindow(0, 0, SC_W - 1, SC_H - 1);
  const uint16_t bgBar = scSw(SC_BAR), cDot = scSw(SC_DOT), cDotC = scSw(SC_DOTC), cEdge = scSw(SC_EDGE),
                 cG = scSw(SC_GREEN), cGlow = scSw(SC_GLOW);
  const int band = (int)(LCD_BUFSZ / (SC_W * 2));
  for (int s0 = 0; s0 < SC_H; s0 += band) {
    int rows = SC_H - s0 < band ? SC_H - s0 : band;
    uint16_t* buf = (uint16_t*)lcdNextBuf();
    for (int r = 0; r < rows; r++) {
      int y = s0 + r;
      uint16_t* row = buf + r * SC_W;
      uint16_t bg = y < SC_GY ? bgBar : 0;
      for (int x = 0; x < SC_W; x++) row[x] = bg;
      if (y < SC_GY) continue;
      int gy = y - SC_GY;
      // lineas horizontales: bordes, franjas y divisiones
      bool edgeRow = gy == 0 || gy == gh;
      bool divRow = false, centerRow = false;
      if (ns <= 1) {
        divRow = gy % SC_DY == 0;
        centerRow = gy == 4 * SC_DY;
      } else {
        for (int s = 1; s < ns; s++)
          if (gy == s * bandH) edgeRow = true;
        int in = gy % bandH;
        divRow = in == bandH - bandH / 8;   // 0 V de cada franja
      }
      if (edgeRow) {
        for (int x = SC_GX; x <= SC_GX + 300; x++) row[x] = cEdge;
      } else if (divRow || centerRow) {
        for (int x = SC_GX; x <= SC_GX + 300; x += 3) row[x] = centerRow ? cDotC : cDot;
      }
      // lineas verticales
      for (int i = 0; i <= 10; i++) {
        int x = SC_GX + i * SC_DX;
        if (i == 0 || i == 10) row[x] = cEdge;
        else if (gy % 3 == 0) row[x] = i == 5 ? cDotC : cDot;
      }
      // marcas en los ejes centrales
      if (ns <= 1 && (gy >= 4 * SC_DY - 2 && gy <= 4 * SC_DY + 2))
        for (int x = SC_GX; x <= SC_GX + 300; x += 6) row[x] = cDotC;
      // trazas (con un poco de brillo alrededor, como el fosforo)
      for (int s = 0; s < ns; s++) {
        const int16_t* lo = scLo[s];
        const int16_t* hi = scHi[s];
        for (int x = 0; x < 300; x++) {
          int px = SC_GX + x;
          if (y >= lo[x] && y <= hi[x]) row[px] = cG;
          else if ((y == lo[x] - 1 || y == hi[x] + 1) && row[px] != cG) row[px] = cGlow;
        }
      }
    }
    for (int t = 0; t < nt; t++)
      if (tx[t].y + 7 > s0 && tx[t].y < s0 + rows) scText(buf, s0, rows, tx[t]);
    lcdQueue((uint8_t*)buf, (size_t)rows * SC_W * 2);
  }
}

#if XRT_MASTER
// ---- interfaz del maestro: la arma xrtbox_maestro.h; aqui solo se dibuja ----
static const int UI_MAX = 64;   // la pantalla con mas cosas (la consola) usa unos 40
static UiEl uiEls[UI_MAX];
static int uiN = 0;
static SemaphoreHandle_t uiMtx = nullptr;
static std::atomic<bool> uiDirty(true);
static std::atomic<bool> lcdShowMedia(false);   // foto en vez de la interfaz (el video va con lcdWantVideo)
enum { UI_FILL = 0, UI_BOX, UI_TEXT, UI_BUTTON, UI_CROSS, UI_HIT };   // UI_HIT: zona de toque invisible
// iconos 1..4: subir, bajar, ejecutar, parar (5x7, columnas, bit 0 arriba)
static const uint8_t kIcons5x7[4 * 5] = {0x10, 0x18, 0x1C, 0x18, 0x10, 0x04, 0x0C, 0x1C, 0x0C, 0x04, 0x7F, 0x3E, 0x1C, 0x08, 0x00, 0x3E, 0x3E, 0x3E, 0x3E, 0x3E};

static inline void uiFillClip(uint16_t* buf, int s0, int rows, int x, int y, int w, int h, uint16_t sw) {
  int x0 = x < 0 ? 0 : x, x1 = x + w > LCD_W ? LCD_W : x + w;
  int y0 = y < s0 ? s0 : y, y1 = y + h > s0 + rows ? s0 + rows : y + h;
  for (int yy = y0; yy < y1; yy++) {
    uint16_t* r = buf + (yy - s0) * LCD_W;
    for (int xx = x0; xx < x1; xx++) r[xx] = sw;
  }
}

#if XRT_E32
static const uint16_t UI_TEXT_GREEN = 0x3FE2;   // verde fosforito (#39FF14): todas las letras de la pantalla
#endif

static void uiText(uint16_t* buf, int s0, int rows, int x, int y, const char* t, int sc, uint16_t col) {
#if XRT_E32
  col = UI_TEXT_GREEN;
#endif
  uint16_t c = scSw(col);
  if (sc < 1) sc = 1;
  if (y + 7 * sc <= s0 || y >= s0 + rows) return;
  for (const char* p = t; *p && x < LCD_W; p++, x += 6 * sc) {
    int ch = (unsigned char)*p;
    const uint8_t* g;
    if (ch >= 1 && ch <= 4) g = kIcons5x7 + (ch - 1) * 5;
    else g = kFont5x7 + ((ch < 32 || ch > 126 ? '?' : ch) - 32) * 5;
    for (int col = 0; col < 5; col++)
      for (int r = 0; r < 7; r++)
        if (g[col] & (1 << r)) uiFillClip(buf, s0, rows, x + col * sc, y + r * sc, sc, sc, c);
  }
}

#if XRT_E32   // solo verde fosforito y negro: los trazos en verde y los fondos en negro
#define UI_INK(c) UI_TEXT_GREEN
#define UI_BG(c) ((uint16_t)0)
#else
#define UI_INK(c) (c)
#define UI_BG(c) (c)
#endif

static int uiTextW(const char* t, int sc) {
  int n = (int)strlen(t);
  return n ? n * 6 * sc - sc : 0;
}

// lo que esta en la pantalla: el tactil mira esto (no lo que se esta preparando), asi un toque
// nunca cae en un boton que aun no se ve
static UiEl uiShown[UI_MAX];
static int uiShownN = 0;

static void lcdDrawUi() {
  LcdOp op("lcdDrawUi");
  UiEl* els = uiShown;
  int n;
  xSemaphoreTake(uiMtx, portMAX_DELAY);
  n = uiN;
  memcpy(uiShown, uiEls, sizeof(UiEl) * n);
  uiShownN = n;
  uiDirty.store(false);
  xSemaphoreGive(uiMtx);
  lcdOrient(0);
  lcdWindow(0, 0, LCD_W - 1, LCD_H - 1);
  const int band = (int)(LCD_BUFSZ / (LCD_W * 2));
  for (int s0 = 0; s0 < LCD_H; s0 += band) {
    int rows = LCD_H - s0 < band ? LCD_H - s0 : band;
    uint16_t* buf = (uint16_t*)lcdNextBuf();
    memset(buf, 0, (size_t)rows * LCD_W * 2);
    for (int i = 0; i < n; i++) {
      const UiEl& e = els[i];
      if (e.kind != UI_CROSS && (e.y >= s0 + rows || e.y + e.h <= s0) && e.kind != UI_TEXT) continue;
      switch (e.kind) {
        case UI_FILL:
          uiFillClip(buf, s0, rows, e.x, e.y, e.w, e.h, scSw(UI_BG(e.c)));
          break;
        case UI_BOX: {
          uint16_t c = scSw(UI_INK(e.c));
          uiFillClip(buf, s0, rows, e.x, e.y, e.w, 2, c);
          uiFillClip(buf, s0, rows, e.x, e.y + e.h - 2, e.w, 2, c);
          uiFillClip(buf, s0, rows, e.x, e.y, 2, e.h, c);
          uiFillClip(buf, s0, rows, e.x + e.w - 2, e.y, 2, e.h, c);
          break;
        }
        case UI_TEXT:
          uiText(buf, s0, rows, e.x, e.y, e.t, e.scale, e.c);
          break;
        case UI_BUTTON: {
          uiFillClip(buf, s0, rows, e.x, e.y, e.w, e.h, scSw(UI_BG(e.c2)));
          uint16_t c = scSw(UI_INK(e.c));
          uiFillClip(buf, s0, rows, e.x, e.y, e.w, 2, c);
          uiFillClip(buf, s0, rows, e.x, e.y + e.h - 2, e.w, 2, c);
          uiFillClip(buf, s0, rows, e.x, e.y, 2, e.h, c);
          uiFillClip(buf, s0, rows, e.x + e.w - 2, e.y, 2, e.h, c);
          int sc = e.scale ? e.scale : 2;
          uiText(buf, s0, rows, e.x + (e.w - uiTextW(e.t, sc)) / 2, e.y + (e.h - 7 * sc) / 2, e.t, sc, e.c);
          break;
        }
        case UI_CROSS: {
          uint16_t c = scSw(UI_INK(e.c));
          uiFillClip(buf, s0, rows, e.x - e.w / 2, e.y - 1, e.w, 3, c);
          uiFillClip(buf, s0, rows, e.x - 1, e.y - e.w / 2, 3, e.w, c);
          break;
        }
      }
    }
    lcdQueue((uint8_t*)buf, (size_t)rows * LCD_W * 2);
  }
  lcdFlush();
}
#endif


// ---- la tarea de la pantalla ----
static void lcdTask(void*) {
#if !XRT_MASTER
  lcdLoadMode();   // el maestro arranca siempre en su interfaz
#endif
  lcdRedraw.store(true);
  uint32_t scFrames = 0, scT0 = millis(), stT = millis();
  for (;;) {
    if (lcdStatusReq.exchange(false)) lcdSendStatus();
    // 1) un programa usa el SPI: se suelta todo
    if (lcdProgSpi.load()) {
      if (lcdVideoOpen.load()) vidClose();
      lcdBusFree();
      lcdSetShowing(4);
      ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(200));
      continue;
    }
    // 2) osciloscopio en la pantalla
    if (lcdScopeOn.load()) {
      if (lcdVideoOpen.load()) vidClose();
      if (!lcdStart()) {
        ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(100));
        continue;
      }
      lcdSetShowing(3);
      bool fr = lcdScopeFrame.load();
      if (fr || lcdScopeRedraw.exchange(false)) {
        lcdDrawScope();
        lcdLight();
        if (fr) {
          lcdScopeFrame.store(false);
          scFrames++;
        }
        uint32_t now = millis();
        if (now - scT0 >= 2000) {
          lcdFps10.store((int)(scFrames * 10000UL / (now - scT0)));
          scFrames = 0;
          scT0 = now;
        }
      } else {
        ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(50));
      }
      lcdRedraw.store(true);   // al salir se vuelve a dibujar lo que habia
      continue;
    }
    // 3) video
    if (lcdWantVideo.load()) {
      if (!lcdVideoOpen.load()) {
        if (!lcdStart()) {
          ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(100));
          continue;
        }
        if (!vidOpen()) {
          lcdWantVideo.store(false);
          lcdRedraw.store(true);
          sendCtl('Z', "0|No se pudo abrir el video guardado en la placa");
          continue;
        }
        lcdSetShowing(2);
        lcdStatusReq.store(true);
      }
      int64_t now = esp_timer_get_time();
      if (now < vidNext) {
        uint32_t ms = (uint32_t)((vidNext - now) / 1000);
        if (ms > 0) {
          ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(ms));
          continue;
        }
      }
      if (!vidStep()) {
        vidClose();
        lcdWantVideo.store(false);
        lcdRedraw.store(true);
        sendCtl('Z', "0|El video de la placa esta danado: vuelve a enviarlo");
        continue;
      }
      lcdLight();
      int64_t period = 1000000LL / vidFps;
      vidNext += period;
      if (now - vidNext > period) {   // no da abasto: sin acumular retraso, y deja respirar al resto
        vidNext = now;
        vTaskDelay(1);
      }
      vidCount++;
      int64_t el = esp_timer_get_time() - vidT0;
      if (el >= 2000000) {
        lcdFps10.store((int)(vidCount * 10000000LL / el));
        vidCount = 0;
        vidT0 = esp_timer_get_time();
      }
      if (millis() - stT > 3000) {   // la app muestra los fps reales
        stT = millis();
        lcdSendStatus();
      }
      continue;
    }
    if (lcdVideoOpen.load()) {
      vidClose();
      lcdRedraw.store(true);
    }
    if (scLo) scBufsFree();   // osciloscopio quitado: su memoria se devuelve
    lcdFps10.store(0);
#if XRT_MASTER
    // 4) en el maestro: su interfaz (la foto solo si se pide)
    if (!lcdShowMedia.load()) {
      bool rd = lcdRedraw.exchange(false);
      if (rd || uiDirty.load()) {
        if (lcdStart()) {
          lcdDrawUi();
          lcdLight();
          lcdSetShowing(5);
          lcdIdleSince = millis();
        } else {
          static uint32_t lastWarn = 0;
          if (millis() - lastWarn > 5000) {
            lastWarn = millis();
            Serial.printf("[X-RTbox] La pantalla no puede dibujar (RAM libre %u, bloque mayor %u)\n", (unsigned)ESP.getFreeHeap(),
                          (unsigned)heap_caps_get_largest_free_block(MALLOC_CAP_DMA));
          }
          lcdRedraw.store(true);
          ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(200));
          continue;
        }
      }
      // En el maestro el bus y los buffers de la pantalla (22 KB) no se sueltan nunca: volver a pedirlos
      // con el Bluetooth y la SD en marcha podia fallar y la pantalla se quedaba congelada.
      ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(500));
      continue;
    }
#endif
    // 4) imagen o logo
    if (lcdRedraw.exchange(false)) {
      if (lcdStart()) {
        // un esclavo enseña su cadena (la foto solo si se acaba de mandar)
        bool img = (!slaveMode.load() || lcdSlavePhoto.load()) && lcdDrawImage();
        if (!img) {
          if (slaveMode.load()) lcdDrawChain();
          else lcdDrawLogo();
        }
        lcdLight();
        lcdSetShowing(img ? 1 : 0);
        lcdStatusReq.store(true);
        lcdIdleSince = millis();
      } else {
        lcdRedraw.store(true);
        ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(200));
        continue;
      }
    }
    // sin nada que hacer: se suelta el bus y la memoria de los buffers
    if ((lcdBusUp.load() || lcdBuf[0]) && millis() - lcdIdleSince > 3000) {
      lcdBusFree();
      lcdBufsFree();
    }
    ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(500));
  }
}

// ---- ordenes de la app ----
static void lcdControl(const char* p, size_t len, int dest) {
  std::string s(p, len);
  if (s.empty()) return;
  if (s[0] == 's') {
    unsigned long div = 1000;
    int trig = -1, chan = -1, mv = 1000, run = 1, mirror = 0;
    sscanf(s.c_str() + 1, "%lu|%d|%d|%d|%d|%d", &div, &trig, &chan, &mv, &run, &mirror);
    if (div < 10) div = 10;
    if (div > 2000000) div = 2000000;
    if (mv < 10) mv = 10;
    if (mv > 20000) mv = 20000;
    portENTER_CRITICAL(&lcdScopeMux);
    lcdScopeCfg.divUs = (uint32_t)div;
    lcdScopeCfg.trig = trig;
    lcdScopeCfg.chan = chan;
    lcdScopeCfg.mvDiv = mv;
    lcdScopeCfg.run = run != 0;
    lcdScopeCfg.dest = dest;
    lcdScopeCfg.mirror = mirror != 0;
    portEXIT_CRITICAL(&lcdScopeMux);
    bool was = lcdScopeOn.exchange(true);
    if (scopeBusy.load()) scopeAbort.store(true);
    lcdScopeRedraw.store(true);
    if (scopeTaskH) xTaskNotifyGive(scopeTaskH);
    if (!was) lcdStatusReq.store(true);
  } else if (s == "x") {
    if (lcdScopeOn.exchange(false)) {
      if (scopeBusy.load()) scopeAbort.store(true);
      lcdRedraw.store(true);
      lcdStatusReq.store(true);
    }
  } else if (s == "v1") {
    if (!MFS.exists(VID_PATH)) {
      sendCtl('Z', "0|No hay ningun video en la placa");
      return;
    }
    lcdWantVideo.store(true);
    lcdSaveMode(true);
    sendCtl('K', "Reproduciendo el video en la pantalla de la placa");
  } else if (s == "v0") {
#if XRT_MASTER
    lcdShowMedia.store(false);   // vuelve la interfaz del maestro
#endif
    lcdWantVideo.store(false);
    lcdSaveMode(false);
    lcdRedraw.store(true);
    sendCtl('K', "Video parado");
  } else if (s == "vd") {
    lcdStopVideoSync();
    MFS.remove(VID_PATH);
    lcdSaveMode(false);
    lcdRedraw.store(true);
    lcdStatusReq.store(true);
    sendCtl('K', "Video borrado de la placa");
  } else if (s == "id") {
    MFS.remove(IMG_PATH);
    lcdRedraw.store(true);
    lcdStatusReq.store(true);
    sendCtl('K', "Imagen borrada de la placa");
  } else if (s == "i") {
    lcdStatusReq.store(true);
  } else if (s.size() == 2 && (s[0] == 'm' || s[0] == 'p' || s[0] == 'w') && (s[1] == '0' || s[1] == '1')) {
    // m: elige el sitio (0 memoria interna, 1 tarjeta SD); p: y ensena su foto; w: y reproduce su video
#if XRT_E32
    if (!mediaSelect(s[1] - '0')) {
      sendCtl('!', "No hay tarjeta SD en la placa");
      lcdStatusReq.store(true);
      lcdWake();
      return;
    }
#endif
    if (s[0] == 'p') {
      if (!MFS.exists(IMG_PATH)) {
        sendCtl('!', "No hay foto ahi");
      } else {
        lcdWantVideo.store(false);
        lcdSaveMode(false);
#if XRT_MASTER
        lcdShowMedia.store(true);   // hasta que se toque la pantalla
#endif
        lcdRedraw.store(true);
        sendCtl('K', "Foto en la pantalla de la placa");
      }
    } else if (s[0] == 'w') {
      if (!MFS.exists(VID_PATH)) {
        sendCtl('Z', "0|No hay ningun video ahi");
      } else {
#if XRT_MASTER
        lcdShowMedia.store(true);
#endif
        lcdWantVideo.store(true);
        lcdSaveMode(true);
        sendCtl('K', "Reproduciendo el video en la pantalla de la placa");
      }
    }
    lcdStatusReq.store(true);
  }
  lcdWake();
}

// ---- subida de la imagen ----
static File imgFile;
static bool imgActive = false;
static size_t imgExpected = 0, imgGot = 0;
static uint32_t imgCrc = 0, imgCrcWant = 0;

static void imgFail(const char* why) {
  if (imgFile) imgFile.close();
  imgActive = false;
  MFS.remove(IMG_TMP);
  sendCtl('Y', "0|%s", why);
}

static void imgBegin(const char* p, size_t len) {
  std::string h(p, len);
  unsigned long bytes = 0, crc = 0;
  int w = 0, hh = 0, dest = -1;
  if (imgFile) imgFile.close();
  imgActive = false;
  if (sscanf(h.c_str(), "%lu|%lx|%d|%d|%d", &bytes, &crc, &w, &hh, &dest) < 4) { imgFail("cabecera de imagen no valida"); return; }
#if XRT_E32
  if (dest >= 0 && !mediaSelect(dest)) { imgFail("no hay tarjeta SD en la placa"); return; }   // donde se guarda
#endif
  if (w != LCD_W || hh != LCD_H || bytes != (unsigned long)w * hh * 2) {
    char m[80];
    snprintf(m, sizeof m, "la imagen debe ser de %dx%d", LCD_W, LCD_H);
    imgFail(m);
    return;
  }
  imgFile = MFS.open(IMG_TMP, "w");
  if (!imgFile) { imgFail("no se pudo guardar la imagen en la memoria"); return; }
  imgExpected = bytes;
  imgGot = 0;
  imgCrc = 0xFFFFFFFFu;
  imgCrcWant = (uint32_t)crc;
  imgActive = true;
}

static void imgData(const char* p, size_t len) {
  if (!imgActive) return;
  if (imgGot + len > imgExpected) { imgFail("llegaron mas datos de los esperados"); return; }
  if (imgFile.write((const uint8_t*)p, len) != len) { imgFail("la memoria esta llena"); return; }
  imgCrc = crc32Update(imgCrc, (const uint8_t*)p, len);
  imgGot += len;
}

static void imgEnd() {
  if (!imgActive) { sendCtl('Y', "0|fin de imagen sin inicio"); return; }
  imgFile.close();
  imgActive = false;
  if (imgGot != imgExpected) { imgFail("la imagen llego incompleta"); return; }
  if (~imgCrc != imgCrcWant) { imgFail("la imagen llego danada (CRC)"); return; }
  MFS.remove(IMG_PATH);
  if (!MFS.rename(IMG_TMP, IMG_PATH)) { imgFail("no se pudo guardar la imagen"); return; }
  lcdWantVideo.store(false);   // se ve la foto nueva
  lcdSlavePhoto.store(true);
#if XRT_MASTER
  lcdShowMedia.store(true);   // hasta que se toque la pantalla
#endif
  lcdSaveMode(false);
  lcdRedraw.store(true);
  lcdWake();
  sendCtl('Y', "1|Imagen guardada en la placa (%u bytes)", (unsigned)imgGot);
}

// ---- subida del video ----
static File vupFile;
static bool vupActive = false;
static size_t vupExpected = 0, vupGot = 0;
static uint32_t vupCrc = 0, vupCrcWant = 0;

static void vupFail(const char* why) {
  if (vupFile) vupFile.close();
  vupActive = false;
  MFS.remove(VID_TMP);
  sendCtl('Z', "0|%s", why);
}

static void vupBegin(const char* p, size_t len) {
  std::string h(p, len);
  unsigned long bytes = 0, crc = 0;
  if (vupFile) vupFile.close();
  vupActive = false;
  int dest = -1;
  if (sscanf(h.c_str(), "%lu|%lx|%d", &bytes, &crc, &dest) < 2) { vupFail("cabecera de video no valida"); return; }
  lcdStopVideoSync();   // libera el fichero del video anterior
#if XRT_E32
  if (dest >= 0 && !mediaSelect(dest)) { vupFail("no hay tarjeta SD en la placa"); return; }   // donde se guarda
#endif
  MFS.remove(VID_TMP);
  MFS.remove(VID_PATH);
  long avail = (long)(long)mediaTotal() - (long)(long)mediaUsed() - 32L * 1024;
  if (bytes < XRV_HDR + 20 || (long)bytes > avail) {
    char m[96];
    snprintf(m, sizeof m, "el video no cabe: %lu KB y hay %ld KB libres", bytes / 1024, avail > 0 ? avail / 1024 : 0L);
    vupFail(m);
    return;
  }
  vupFile = MFS.open(VID_TMP, "w");
  if (!vupFile) { vupFail("no se pudo guardar el video en la memoria"); return; }
  vupExpected = bytes;
  vupGot = 0;
  vupCrc = 0xFFFFFFFFu;
  vupCrcWant = (uint32_t)crc;
  vupActive = true;
}

static void vupData(const char* p, size_t len) {
  if (!vupActive) return;
  if (vupGot + len > vupExpected) { vupFail("llegaron mas datos de los esperados"); return; }
  if (vupFile.write((const uint8_t*)p, len) != len) { vupFail("la memoria esta llena"); return; }
  vupCrc = crc32Update(vupCrc, (const uint8_t*)p, len);
  vupGot += len;
}

static void vupEnd() {
  if (!vupActive) { sendCtl('Z', "0|fin de video sin inicio"); return; }
  vupFile.close();
  vupActive = false;
  if (vupGot != vupExpected) { vupFail("el video llego incompleto"); return; }
  if (~vupCrc != vupCrcWant) { vupFail("el video llego danado (CRC)"); return; }
  File f = MFS.open(VID_TMP, "r");
  int w = 0, h = 0, sc = 0, fps = 0, fr = 0;
  uint32_t mx = 0;
  bool ok = f && xrvCheck(f, w, h, sc, fps, fr, mx, true);
  if (f) f.close();
  if (!ok) { vupFail("el fichero de video no es valido"); return; }
  if (!MFS.rename(VID_TMP, VID_PATH)) { vupFail("no se pudo guardar el video"); return; }
  lcdSaveMode(true);
  lcdWantVideo.store(true);
  lcdWake();
  sendCtl('Z', "1|Video guardado: %d fotogramas a %d fps (%u KB)", fr, fps, (unsigned)(vupGot / 1024));
}
#endif

// ---------------------------------------------------------------------
//  Protocolo (igual por Bluetooth, USB y el cable del maestro)
// ---------------------------------------------------------------------
// Programa nuevo para el interprete (de la app, del maestro o de la SD del propio maestro)
// El interprete corre en su tarea, con una pila de 24-40 KB. El maestro la crea solo cuando va a
// ejecutar un programa el mismo (destino ESTE MAESTRO) y la quita al mandar a un esclavo: como mando
// no le hace falta, y esa RAM es la que le faltaba al Bluetooth.
static void vmTask(void* arg);
#define VM_NO_STORED ((void*)2)
static portMUX_TYPE vmMux = portMUX_INITIALIZER_UNLOCKED;
static bool vmAlive = false;
static std::atomic<bool> vmQuit(false);
static bool vmStart(void* arg) {
  portENTER_CRITICAL(&vmMux);
  bool alive = vmAlive;
  vmAlive = true;
  vmQuit.store(false);
  portEXIT_CRITICAL(&vmMux);
  if (alive) return true;
  if (xTaskCreatePinnedToCore(vmTask, "xrtbox_vm", VM_STACK, arg, 1, nullptr, ARDUINO_RUNNING_CORE) != pdPASS &&
      xTaskCreatePinnedToCore(vmTask, "xrtbox_vm", VM_STACK_MIN, arg, 1, nullptr, ARDUINO_RUNNING_CORE) != pdPASS) {
    portENTER_CRITICAL(&vmMux);
    vmAlive = false;
    portEXIT_CRITICAL(&vmMux);
    Serial.printf("[X-RTbox] ERROR: no hay memoria para el interprete (RAM libre %u)\n", (unsigned)ESP.getFreeHeap());
    return false;
  }
  return true;
}
#if XRT_MASTER
static void vmRelease() {   // el maestro deja de ejecutar programas el mismo
  bool alive;
  portENTER_CRITICAL(&vmMux);
  alive = vmAlive;
  if (alive) vmQuit.store(true);
  portEXIT_CRITICAL(&vmMux);
  if (alive) {
    cmdStop.store(true);
    interp.requestStop();
  }
}
// en la tarea del interprete: para el programa, libera lo cargado y decide si se va
static bool vmMaybeQuit() {
  if (pendingClaim.load() || pendingReady.load()) return false;   // llega un programa: se queda
  if (progState.load() == ST_RUN || progState.load() == ST_FIN) {
    progState.store(ST_STOP);
    hal.resetHardware();
  }
  interp.unload();
  bool quit;
  portENTER_CRITICAL(&vmMux);
  quit = vmQuit.load() && !pendingClaim.load();
  if (quit) vmAlive = false;
  portEXIT_CRITICAL(&vmMux);
  if (quit) Serial.printf("[X-RTbox] Maestro: interprete apagado (RAM libre %u)\n", (unsigned)ESP.getFreeHeap());
  return quit;
}
#endif

static bool submitProgram(const std::string& name, std::string& code) {
  if (!vmStart(VM_NO_STORED)) {
    sendCtl('!', "No hay memoria para ejecutar el programa");
    return false;
  }
  bool idle = false;
  if (!pendingClaim.compare_exchange_strong(idle, true)) {
    sendCtl('!', "Ocupado cargando otro programa");
    return false;
  }
  pendingCode.swap(code);
  pendingName = name;
  pendingReady.store(true);
  interp.requestStop();
  sendCtl('K', "Recibido '%s' (%u bytes)", pendingName.c_str(), (unsigned)pendingCode.size());
  return true;
}

static void linkCommand(const char* p, size_t len);
#if XRT_MASTER
static void mRemoteCmd(const std::string& s);
static void mLibSave(const std::string& name, const std::string& code);
static void mLibList();
static void mLibDelete(const std::string& name);
#endif

static void handleIncoming(const uint8_t* d, size_t n, RxState& rx) {
  if (n == 0) return;
  char op = (char)d[0];
  const char* p = (const char*)d + 1;
  size_t len = n - 1;
  switch (op) {
    case 'L':    // L<longitud>|<crc hex>|<nombre>: programa para la SD del maestro (no se ejecuta)
#if !XRT_MASTER
      sendCtl('!', "Esta placa no guarda programas en SD: eso lo hace el maestro (ESP32-32E con tarjeta)");
      return;
#endif
    case 'B': {  // B<longitud>|<crc hex>|<nombre>
      std::string hdr(p, len);
      size_t a = hdr.find('|');
      size_t b = a == std::string::npos ? a : hdr.find('|', a + 1);
      if (a == std::string::npos || b == std::string::npos) { sendCtl('!', "Cabecera de programa no valida"); return; }
      rx.expected = (size_t)strtoul(hdr.substr(0, a).c_str(), nullptr, 10);
      rx.crc = (uint32_t)strtoul(hdr.substr(a + 1, b - a - 1).c_str(), nullptr, 16);
      rx.name = hdr.substr(b + 1);
      if (rx.name.size() > 46) rx.name.resize(46);
      if (rx.expected == 0 || rx.expected > MAX_PROGRAM) {
        sendCtl('!', "El programa es demasiado grande (max %u bytes)", (unsigned)MAX_PROGRAM);
        rx.active = false;
        return;
      }
      rx.buf.clear();
      rx.buf.reserve(rx.expected);
      rx.active = true;
      rx.toLib = op == 'L';
      return;
    }
    case 'D':
      if (!rx.active) return;
      if (rx.buf.size() + len > rx.expected) {
        rx.active = false;
        rx.buf.clear();
        sendCtl('!', "Se recibieron mas datos de los esperados");
        return;
      }
      rx.buf.append(p, len);
      return;
    case 'E': {
      if (!rx.active) { sendCtl('!', "Fin de programa sin inicio"); return; }
      rx.active = false;
      if (rx.buf.size() != rx.expected) {
        sendCtl('!', "Programa incompleto (%u de %u bytes). Intentalo de nuevo", (unsigned)rx.buf.size(), (unsigned)rx.expected);
        rx.buf.clear();
        return;
      }
      if (crc32((const uint8_t*)rx.buf.data(), rx.buf.size()) != rx.crc) {
        sendCtl('!', "El programa llego danado (CRC). Intentalo de nuevo");
        rx.buf.clear();
        return;
      }
      if (rx.toLib) {
#if XRT_MASTER
        mLibSave(rx.name, rx.buf);
#endif
        rx.buf.clear();
        rx.buf.shrink_to_fit();
        return;
      }
      submitProgram(rx.name, rx.buf);
      rx.buf.clear();
      rx.buf.shrink_to_fit();
      return;
    }
    case 'R':
      if (vmStart(VM_NO_STORED)) {
        cmdRun.store(true);
        interp.requestStop();
      }
      return;
    case 'S': cmdStop.store(true); interp.requestStop(); return;
    case 'I': cmdInfo.store(true); return;
    case 'P': return;  // ping (mantiene viva la conexion USB)
    case 'X': linkCommand(p, len); return;   // cable maestro-esclavo y biblioteca de la SD
    case 'M': {
      int m = atoi(std::string(p, len).c_str());
      if (m >= 23 && m <= 517) bleMtu.store(m);
      return;
    }
    case 'W': progInput.write(p, len); return;
    case 'O': scopeRequest(p, len, &rx == &usbRx ? 1 : 2); return;   // osciloscopio
#if XRT_LCD
    case 'G': imgBegin(p, len); return;   // imagen para la pantalla
    case 'H': imgData(p, len); return;
    case 'J': imgEnd(); return;
    case 'V': vupBegin(p, len); return;   // video para la pantalla
    case 'U': vupData(p, len); return;
    case 'N': vupEnd(); return;
    case 'C': lcdControl(p, len, &rx == &usbRx ? 1 : 2); return;   // control de la pantalla
#else
    case 'G': sendCtl('Y', "0|esta placa no tiene pantalla"); return;
    case 'V': sendCtl('Z', "0|esta placa no tiene pantalla"); return;
    case 'H': case 'J': case 'U': case 'N': case 'C': return;
#endif
    default: return;
  }
}

// ---------------------------------------------------------------------
//  USB (Serial): tramas  0x1E <tipo> <datos en base64> '\n'
//  Lo que no va en tramas es entrada normal del programa (Serial.read).
// ---------------------------------------------------------------------
static int b64val(char c) {
  if (c >= 'A' && c <= 'Z') return c - 'A';
  if (c >= 'a' && c <= 'z') return c - 'a' + 26;
  if (c >= '0' && c <= '9') return c - '0' + 52;
  if (c == '+' || c == '-') return 62;
  if (c == '/' || c == '_') return 63;
  return -1;
}

// Devuelve los bytes escritos o -1 si hay un error
static int b64decode(const char* in, size_t n, uint8_t* out, size_t max) {
  uint32_t acc = 0;
  int bits = 0;
  size_t w = 0;
  for (size_t i = 0; i < n; i++) {
    char c = in[i];
    if (c == '=') break;
    if (c == ' ' || c == '\r' || c == '\t') continue;
    int v = b64val(c);
    if (v < 0) return -1;
    acc = (acc << 6) | (uint32_t)v;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      if (w >= max) return -1;
      out[w++] = (uint8_t)((acc >> bits) & 0xFF);
    }
  }
  return (int)w;
}

// Escribe 0x1E + texto + '\n' de una vez (no se mezcla con la salida del programa)
static void usbSendFrame(const char* text, size_t n) {
  static char buf[212];
  if (n > sizeof(buf) - 2) n = sizeof(buf) - 2;
  buf[0] = 0x1E;
  for (size_t i = 0; i < n; i++) {
    char ch = text[i];
    buf[i + 1] = (ch == '\n' || ch == '\r' || ch == 0x1E) ? ' ' : ch;
  }
  buf[n + 1] = '\n';
  Serial.write((const uint8_t*)buf, n + 2);
}

static void handleUsbFrame(const char* f, size_t n) {
  static uint8_t dec[840];
  if (n == 0) return;
  lastUsbFrame.store(millis());
  usbSeen.store(true);
  dec[0] = (uint8_t)f[0];
  int m = b64decode(f + 1, n - 1, dec + 1, sizeof(dec) - 1);
  if (m >= 0) handleIncoming(dec, (size_t)m + 1, usbRx);
  else sendCtl('!', "Trama USB danada");
  char ack[2] = {'A', f[0]};
  usbSendFrame(ack, 2);  // acuse de recibo (con el tipo): la app manda la siguiente
}

static void pollUsb() {
  static char line[1124];
  static size_t lineLen = 0;
  static bool inFrame = false;
  int budget = 4096;
  while (budget-- > 0 && Serial.available() > 0) {
    int c = Serial.read();
    if (c < 0) break;
    if (inFrame) {
      if (c == '\n') {
        inFrame = false;
        handleUsbFrame(line, lineLen);
        lineLen = 0;
      } else if (c == 0x1E) {
        lineLen = 0;  // empieza otra trama
      } else if (c != '\r') {
        if (lineLen < sizeof(line)) line[lineLen++] = (char)c;
        else inFrame = false;  // trama demasiado larga: se descarta
      }
    } else if (c == 0x1E) {
      inFrame = true;
      lineLen = 0;
    } else {
      char ch = (char)c;
      progInput.write(&ch, 1);
    }
  }
}

// ---------------------------------------------------------------------
//  Cable maestro-esclavo, lado del ESCLAVO: UART con las mismas tramas que el USB.
//  Lo activa la app (MAESTRO / ESCLAVO) con X c<rx>|<tx>; los pines se guardan en la memoria.
// ---------------------------------------------------------------------
#if !XRT_MASTER
static portMUX_TYPE linkTxMux = portMUX_INITIALIZER_UNLOCKED;
static bool linkUp = false;

static void linkSendFrame(const char* text, size_t n) {
  if (!linkUp) return;
  static char buf[212];
  if (n > sizeof(buf) - 2) n = sizeof(buf) - 2;
  buf[0] = 0x1E;
  for (size_t i = 0; i < n; i++) {
    char ch = text[i];
    buf[i + 1] = (ch == '\n' || ch == '\r' || ch == 0x1E) ? ' ' : ch;
  }
  buf[n + 1] = '\n';
  Serial1.write((const uint8_t*)buf, n + 2);
}

static void linkWrite(const char* s, size_t n) {   // salida del programa: al maestro tal cual (como por USB)
  if (linkUp && linkActive()) Serial1.write((const uint8_t*)s, n);
}

static void handleLinkFrame(const char* f, size_t n) {
  static uint8_t dec[840];
  if (n == 0) return;
  lastLinkFrame.store(millis());
  linkSeen.store(true);
  dec[0] = (uint8_t)f[0];
  int m = b64decode(f + 1, n - 1, dec + 1, sizeof(dec) - 1);
  if (m >= 0) handleIncoming(dec, (size_t)m + 1, linkRx);
  char ack[2] = {'A', f[0]};
  linkSendFrame(ack, 2);
}

static void pollLink() {
  if (!linkUp) return;
  static char line[1124];
  static size_t lineLen = 0;
  static bool inFrame = false;
  int budget = 4096;
  while (budget-- > 0 && Serial1.available() > 0) {
    int c = Serial1.read();
    if (c < 0) break;
    if (inFrame) {
      if (c == '\n') {
        inFrame = false;
        handleLinkFrame(line, lineLen);
        lineLen = 0;
      } else if (c == 0x1E) {
        lineLen = 0;
      } else if (c != '\r') {
        if (lineLen < sizeof(line)) line[lineLen++] = (char)c;
        else inFrame = false;
      }
    } else if (c == 0x1E) {
      inFrame = true;
      lineLen = 0;
    } else {
      char ch = (char)c;
      progInput.write(&ch, 1);   // lo que teclee el maestro, al Serial del programa
    }
  }
}

static void linkStop() {
  if (linkUp) Serial1.end();
  linkUp = false;
  linkRxPin.store(-1);
  linkTxPin.store(-1);
}

static bool linkStart(int rx, int tx) {
  linkStop();
  if (rx < 0 || tx < 0) return false;
  Serial1.setRxBufferSize(2048);
  Serial1.setTxBufferSize(1024);
  Serial1.begin(linkBaud, SERIAL_8N1, rx, tx);
  linkRxPin.store(rx);
  linkTxPin.store(tx);
  linkUp = true;
  return true;
}
#else
static void linkWrite(const char* s, size_t n);   // en el maestro: consola del propio maestro (xrtbox_maestro.h)
#endif

// X c<rx>|<tx> esclavo por cable (c-1 lo quita) · X l lista de la SD (maestro) · X d<nombre> borrar de la SD
#if !XRT_MASTER
static void slaveEnable() {   // configurada como esclavo (con o sin cable): se guarda y la pantalla lo enseña
  Preferences pr;
  if (pr.begin("xrtbox", false)) {
    pr.putBool("slv", true);
    pr.end();
  }
  slaveMode.store(true);
  lcdSlavePhoto.store(false);
#if XRT_LCD
  lcdWantVideo.store(false);
  lcdRedraw.store(true);
  lcdWake();
#endif
}
#endif

static void linkCommand(const char* p, size_t len) {
  std::string s(p, len);
  if (s.empty()) return;
  if (s[0] == 'r') {   // salir del modo seguro: reinicio normal
    rtcBootFails = 0;
    rtcBootStage = BS_NONE;
    sendCtl('K', "Reiniciando la placa...");
    vTaskDelay(pdMS_TO_TICKS(300));
    Serial.flush();
    ESP.restart();
    return;
  }
  if (s[0] == 'c') {
#if XRT_MASTER
    sendCtl('!', "La ESP32-32E es el maestro: el cable del maestro va en IO27 (TX) e IO35 (RX)");
#else
    int rx = -1, tx = -1;
    sscanf(s.c_str() + 1, "%d|%d", &rx, &tx);
    Preferences pr;
    if (rx < 0 || tx < 0) {
      linkStop();
      if (pr.begin("xrtbox", false)) {
        pr.putInt("lrx", -1);
        pr.putInt("ltx", -1);
        pr.end();
      }
      slaveEnable();
      sendCtl('K', "Esclavo: cable desactivado (sigue por Bluetooth y USB)");
      cmdInfo.store(true);
      return;
    }
    linkStop();   // para que sus propios pines no cuenten como ocupados
    const char* e1 = hal.pinError(rx, false);
    if (e1) { sendCtl('!', "RX del cable: %s", e1); return; }
    const char* e2 = hal.pinError(tx, true);
    if (e2) { sendCtl('!', "TX del cable: %s", e2); return; }
    if (rx == tx) { sendCtl('!', "RX y TX del cable tienen que ser pines distintos"); return; }
    linkStart(rx, tx);
    if (pr.begin("xrtbox", false)) {
      pr.putInt("lrx", rx);
      pr.putInt("ltx", tx);
      pr.end();
    }
    slaveEnable();
    sendCtl('K', "Esclavo listo: cable en RX %d y TX %d (y Bluetooth)", rx, tx);
    cmdInfo.store(true);
#endif
    return;
  }
#if XRT_MASTER
  if (s[0] == 'l') { mLibList(); return; }
  if (s[0] == 'd') { mLibDelete(s.substr(1)); return; }
  if (strchr("stbumgxyo", s[0])) { mRemoteCmd(s); return; }   // mando del maestro desde el movil
#else
  if (s[0] == 'l' || s[0] == 'd') { sendCtl('!', "Esta placa no tiene biblioteca en SD (es la del maestro ESP32-32E)"); return; }
#endif
}

// ---------------------------------------------------------------------
//  Bluetooth
// ---------------------------------------------------------------------
static void phoneConnected() {
  bleMtu.store(23);
  consoleOut.clear();
  bleConnected.store(true);
  Serial.println("[X-RTbox] Movil conectado");
}

static void phoneDisconnected() {
  bleConnected.store(false);
  bleRx.active = false;
  Serial.println("[X-RTbox] Movil desconectado");
}

class ServerCB : public BLEServerCallbacks {
#if XRT_MASTER
  // El maestro tambien es cliente (se conecta a su esclavo) y esa conexion tambien llega aqui:
  // solo cuenta la que abre el movil (en ella el maestro es periferico: link_role 1).
  int phoneConn = -1;
  void onConnect(BLEServer* s, esp_ble_gatts_cb_param_t* prm) override {
    (void)s;
    if (prm->connect.link_role != 1) return;
    phoneConn = prm->connect.conn_id;
    phoneConnected();
  }
  void onDisconnect(BLEServer* s, esp_ble_gatts_cb_param_t* prm) override {
    (void)s;
    if ((int)prm->disconnect.conn_id != phoneConn) return;
    phoneConn = -1;
    phoneDisconnected();
  }
#else
  void onConnect(BLEServer* s) override {
    (void)s;
    phoneConnected();
  }
  void onDisconnect(BLEServer* s) override {
    (void)s;
    phoneDisconnected();
  }
#endif
};

class RxCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    // getValue() es std::string en el core 2.x y String en el 3.x;
    // ambos tienen c_str() y length(). El protocolo es solo texto.
    auto v = c->getValue();
    handleIncoming((const uint8_t*)v.c_str(), v.length(), bleRx);
  }
};

// Envia los datos del osciloscopio (cabecera O y tramas Q en base64)
static size_t b64encode(const uint8_t* in, size_t n, char* out) {
  static const char* t = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  size_t w = 0;
  for (size_t i = 0; i < n; i += 3) {
    uint32_t v = (uint32_t)in[i] << 16;
    if (i + 1 < n) v |= (uint32_t)in[i + 1] << 8;
    if (i + 2 < n) v |= in[i + 2];
    out[w++] = t[(v >> 18) & 63];
    out[w++] = t[(v >> 12) & 63];
    out[w++] = i + 1 < n ? t[(v >> 6) & 63] : '=';
    out[w++] = i + 2 < n ? t[v & 63] : '=';
  }
  return w;
}

static void scopeSendFrame(char type, const char* txt, size_t n, int dest) {
  static char buf[560];
  if (n > sizeof(buf) - 3) n = sizeof(buf) - 3;
  if (dest == 1) {
    buf[0] = 0x1E;
    buf[1] = type;
    memcpy(buf + 2, txt, n);
    buf[n + 2] = '\n';
    Serial.write((const uint8_t*)buf, n + 3);
  } else if (bleConnected.load()) {
    buf[0] = type;
    memcpy(buf + 1, txt, n);
    pTx->setValue((uint8_t*)buf, n + 1);
    pTx->notify();
    vTaskDelay(pdMS_TO_TICKS(4));
  }
}

static void scopeSend() {
  int dest = scopeDest.load();
  if (dest == 1 && !usbAppActive()) return;
  scopeSendFrame('O', scopeHdr, strlen(scopeHdr), dest);
  size_t chunk = 150;
  if (dest == 2) {
    size_t maxText = (size_t)bleMtu.load() - 4;
    chunk = (maxText / 4) * 3;
    chunk = chunk > 8 ? chunk - 4 : 4;
    if (chunk > 300) chunk = 300;
  }
  static uint8_t raw[310];
  static char txt[420];
  for (int k = 0; k < scopeNp; k++) {
    for (int off = 0; off < scopeN; off += (int)chunk) {
      int m = scopeN - off < (int)chunk ? scopeN - off : (int)chunk;
      raw[0] = scopeSeq;
      raw[1] = (uint8_t)k;
      raw[2] = (uint8_t)(off >> 8);
      raw[3] = (uint8_t)(off & 0xFF);
      memcpy(raw + 4, scopeData + k * scopeN + off, (size_t)m);
      size_t t = b64encode(raw, (size_t)m + 4, txt);
      scopeSendFrame('Q', txt, t, dest);
    }
  }
}

// Tarea de comunicacion: lee el USB y envia al movil (Bluetooth y/o USB)
// los mensajes y la salida del programa
#if XRT_MASTER
#include "xrtbox_maestro.h"   // interfaz tactil, biblioteca de la SD y control del esclavo
#endif

static void commTask(void*) {
  static uint8_t frame[520];
  bool wasConnected = false;
  uint32_t tick = 0;
  for (;;) {
    pollUsb();
#if !XRT_MASTER
    pollLink();
    bool lnk = linkActive();
#endif
    bool conn = bleConnected.load();
    bool usb = usbAppActive();
    if (cmdInfo.exchange(false)) sendState();
    if (scopeReady.load()) {
      scopeSend();
      scopeReady.store(false);
    }
    CtlMsg m;
    while (xQueueReceive(ctlQueue, &m, 0) == pdTRUE) {
      size_t n = strlen(m.text);
      if (usb) usbSendFrame(m.text, n);
#if !XRT_MASTER
      if (lnk) linkSendFrame(m.text, n);
#endif
      if (conn) {
        size_t maxp = (size_t)bleMtu.load() - 3;
        pTx->setValue((uint8_t*)m.text, n > maxp ? maxp : n);
        pTx->notify();
        vTaskDelay(pdMS_TO_TICKS(4));
      }
    }
    // la salida del programa ya va directa por USB; por Bluetooth se envia aqui
    if (conn && (tick % 3) == 0) {
      size_t chunk = (size_t)bleMtu.load() - 4;
      if (chunk > 500) chunk = 500;
      for (int k = 0; k < 3; k++) {
        size_t n = consoleOut.read((char*)frame + 1, chunk);
        if (!n) break;
        frame[0] = 'L';
        pTx->setValue(frame, n + 1);
        pTx->notify();
        vTaskDelay(pdMS_TO_TICKS(4));
      }
      if (consoleOut.takeLost()) {
        const char* lost = "L\r\n[...se perdio salida: el programa imprime demasiado rapido...]\r\n";
        pTx->setValue((uint8_t*)lost, strlen(lost));
        pTx->notify();
      }
    }
    if (!conn && wasConnected) {
      vTaskDelay(pdMS_TO_TICKS(300));
      BLEDevice::startAdvertising();
      Serial.println("[X-RTbox] Esperando conexion Bluetooth...");
    }
    wasConnected = conn;
    tick++;
    vTaskDelay(pdMS_TO_TICKS(5));
  }
}

static void setupBle() {
  uint64_t mac = ESP.getEfuseMac();
  snprintf(devName, sizeof devName, "X-RTbox-%04X", (unsigned)((mac >> 32) & 0xFFFF));
  BLEDevice::init(devName);
  BLEDevice::setMTU(517);
  pServer = BLEDevice::createServer();
  pServer->setCallbacks(new ServerCB());
  BLEService* svc = pServer->createService(SERVICE_UUID);
  BLECharacteristic* rx = svc->createCharacteristic(
      RX_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rx->setCallbacks(new RxCB());
  pTx = svc->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_NOTIFY);
#if XRTBOX_ADD_2902
  pTx->addDescriptor(new BLE2902());
#endif
  svc->start();
  BLEAdvertising* adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  BLEDevice::startAdvertising();
  bleStackUp = true;
  Serial.printf("[X-RTbox] Bluetooth listo: %s\n", devName);
}

// ---------------------------------------------------------------------
//  Programas
// ---------------------------------------------------------------------
static void handleResult(minic::RunResult r) {
  switch (r) {
    case minic::RUN_OK:
      return;
    case minic::RUN_FINISHED:
      progState.store(ST_FIN);
      sendCtl('K', "Programa terminado (no tiene loop)");
      sendState();
      return;
    case minic::RUN_STOPPED:
      progState.store(ST_STOP);
      hal.resetHardware();
      if (!pendingReady.load() && !cmdRun.load()) {
        sendCtl('K', "Programa detenido");
        sendState();
      }
      return;
    case minic::RUN_ERROR:
    default:
      progState.store(ST_ERR);
      hal.resetHardware();
      sendCtl('!', "Error de ejecucion: %s", interp.error().c_str());
      sendState();
      return;
  }
}

static void loadAndStart(const std::string& code, const char* name) {
  setProgName(name);
  hal.resetHardware();
  interp.unload();
  progInput.clear();
  if (!interp.load(code.data(), code.size())) {
    progState.store(ST_ERR);
    sendCtl('!', "Error de compilacion: %s", interp.error().c_str());
    sendState();
    return;
  }
  progState.store(ST_RUN);
  sendCtl('K', "Ejecutando '%s'", name);
  sendState();
  handleResult(interp.start());
}

static bool saveProgram(const std::string& code, const std::string& name) {
  File f = LittleFS.open(PROG_FILE, "w");
  if (!f) return false;
  size_t w = f.write((const uint8_t*)code.data(), code.size());
  f.close();
  File g = LittleFS.open(NAME_FILE, "w");
  if (g) { g.print(name.c_str()); g.close(); }
  return w == code.size();
}

static bool loadStored(std::string& code, std::string& name) {
  if (!LittleFS.exists(PROG_FILE)) return false;
  File f = LittleFS.open(PROG_FILE, "r");
  if (!f) return false;
  size_t sz = f.size();
  if (sz == 0 || sz > MAX_PROGRAM) { f.close(); return false; }
  code.resize(sz);
  size_t r = f.read((uint8_t*)&code[0], sz);
  f.close();
  if (r != sz) return false;
  name = "programa";
  File g = LittleFS.open(NAME_FILE, "r");
  if (g) {
    String n = g.readString();
    g.close();
    if (n.length()) name = n.c_str();
  }
  return true;
}

static void runStored() {
  std::string code, name;
  if (!loadStored(code, name)) {
    progState.store(ST_NONE);
    sendCtl('!', "No hay ningun programa guardado en el ESP32");
    sendState();
    return;
  }
  loadAndStart(code, name.c_str());
}

// Bucle principal del interprete (tarea propia, pila de 40 KB)
static void vmStep() {
  if (pendingReady.load()) {
    std::string code;
    code.swap(pendingCode);
    std::string name = pendingName;
    pendingReady.store(false);
    pendingClaim.store(false);
    cmdStop.store(false);
    cmdRun.store(false);
    if (!saveProgram(code, name)) sendCtl('!', "Aviso: no se pudo guardar el programa en la memoria");
    loadAndStart(code, name.c_str());
    return;
  }
  if (cmdStop.exchange(false)) {
    int st = progState.load();
    if (st == ST_RUN || st == ST_FIN) {
      progState.store(ST_STOP);
      hal.resetHardware();
      sendCtl('K', "Programa detenido");
    }
    sendState();
  }
  if (cmdRun.exchange(false)) {
    runStored();
    return;
  }
  if (progState.load() == ST_RUN) {
    handleResult(interp.loopOnce());
  } else {
    delay(10);
  }
}

static void vmTask(void* arg) {
  bool safeBoot = arg != nullptr;
  if (!evSem) evSem = xSemaphoreCreateBinary();
  if (arg == VM_NO_STORED) {
    // creado al mandar o ejecutar un programa: no se arranca el guardado
  } else if (safeBoot) {
    if (bootSkip(BS_PROGRAM)) Serial.println("[X-RTbox] MODO SEGURO: no se ejecuta el programa guardado");
    else Serial.println("[X-RTbox] Arranque seguro (BOOT pulsado): no se ejecuta el programa guardado");
  } else {
    std::string code, name;
    if (loadStored(code, name)) {
      Serial.printf("[X-RTbox] Ejecutando programa guardado '%s'\n", name.c_str());
      bootSet(BS_PROGRAM);
      loadAndStart(code, name.c_str());
    } else {
      Serial.println("[X-RTbox] No hay programa guardado. Mandalo desde la app.");
    }
  }
  for (;;) {
    vmStep();
#if XRT_MASTER
    if (vmQuit.load() && vmMaybeQuit()) {
      vTaskDelete(nullptr);   // la pila (24 KB) vuelve a la memoria libre
      return;
    }
#endif
  }
}

// ---------------------------------------------------------------------
//  setup / loop
// ---------------------------------------------------------------------
void setup() {
  bootBegin();   // como acabo el arranque anterior (antes que nada)
  // El USB de los C3/C6/S3 guarda solo 256 bytes por defecto y lo que no cabe se pierde:
  // con 4 KB caben varias tramas de la foto o del video aunque la tarea de comunicacion este ocupada.
  Serial.setRxBufferSize(USB_RX_BUF);
  Serial.begin(115200);
  delay(300);
  pinMode(SAFE_BOOT_PIN, INPUT_PULLUP);
  delay(5);
  bool safeBoot = digitalRead(SAFE_BOOT_PIN) == LOW;
  pinMode(SAFE_BOOT_PIN, INPUT);

  Serial.println();
  Serial.println("[X-RTbox] ==== X-RTbox ESP32 ====");
  Serial.printf("[X-RTbox] Firmware %s (%s)\n", XRTBOX_FW_VERSION, XRTBOX_BOARD);
  if (bootCrashStage) {
    Serial.printf("[X-RTbox] El arranque anterior se cayo en el paso '%s': %s (motivo %d)%s%s\n", bootStageName(bootCrashStage),
                  bootReasonName(bootReason), bootReason, bootWhy[0] ? ", en: " : "", bootWhy);
    if (bootAllocFail) Serial.printf("[X-RTbox] Antes se quedo sin memoria (pidio %u bytes)\n", (unsigned)bootAllocFail);
  }
  if (bootSafeLevel) {
    Serial.printf("[X-RTbox] MODO SEGURO %d: %s. Para salir, reinicia la placa (EN/RST o desde la app)\n", bootSafeLevel,
                  bootSafeLevel >= 2 ? "solo USB (sin Bluetooth, pantalla, SD ni programa)" : "sin ese paso ni el programa guardado");
  }
  bootLogHeap("inicio");
#if XRT_LCD
  lcdBusSem = xSemaphoreCreateBinary();
  xSemaphoreGive(lcdBusSem);
#endif
#if XRT_MASTER
  // la pantalla de arranque la dibuja su propia tarea: si la pantalla se bloquea, el USB sigue
  if (!bootSkip(BS_SCREEN)) {
    uiMtx = xSemaphoreCreateMutex();
    xTaskCreatePinnedToCore(lcdTask, "xrtbox_lcd", 8192, nullptr, 1, &lcdTaskH, 0);
  }
#endif

  bootSet(BS_FS);
  if (!LittleFS.begin(false)) {   // la primera vez (o con restos de otro firmware) hay que formatearla
    Serial.println("[X-RTbox] Preparando la memoria interna (solo la primera vez, tarda unos segundos)...");
#if XRT_MASTER
    bootScreen("PREPARANDO LA MEMORIA", "Solo la primera vez: unos segundos");
#endif
    if (!LittleFS.begin(true)) Serial.println("[X-RTbox] Aviso: no se pudo montar LittleFS (no se guardaran programas)");
  }
  bootSet(BS_PERIPH);
#if XRT_MASTER
  bootScreen("ARRANCANDO", "Tarjeta SD y tactil");
  masterSetup(!bootSkip(BS_PERIPH));   // tarjeta SD, ajustes de la pantalla y calibracion del tactil
#else
  if (!bootSkip(BS_PERIPH)) {   // esclavo por cable (si se activo desde la app)
    Preferences pr;
    if (pr.begin("xrtbox", true)) {
      int rx = pr.getInt("lrx", -1), tx = pr.getInt("ltx", -1);
      slaveMode.store(pr.getBool("slv", false) || (rx >= 0 && tx >= 0));
      pr.end();
      if (rx >= 0 && tx >= 0 && linkStart(rx, tx)) Serial.printf("[X-RTbox] Esclavo: cable al maestro en RX %d y TX %d\n", rx, tx);
    }
  }
#endif
  bootLogHeap("perifericos");

  ctlQueue = xQueueCreate(12, sizeof(CtlMsg));
  bootSet(BS_BLE);
#if XRT_MASTER
  bootScreen("ARRANCANDO", "Bluetooth");
#endif
  if (bootSkip(BS_BLE)) Serial.println("[X-RTbox] MODO SEGURO: sin Bluetooth (solo USB)");
  else setupBle();
  bootLogHeap("Bluetooth");
  bootSet(BS_TASKS);
  xTaskCreatePinnedToCore(commTask, "xrtbox_comm", 6144, nullptr, 2, nullptr, 0);
  xTaskCreatePinnedToCore(scopeTask, "xrtbox_scope", 6144, nullptr, 1, &scopeTaskH, 0);
#if XRT_LCD
  // la pantalla (imagen, video u osciloscopio) la maneja su propia tarea (en el maestro ya esta en marcha)
  if (bootSkip(BS_SCREEN)) Serial.println("[X-RTbox] MODO SEGURO: sin pantalla");
  else if (!lcdTaskH) xTaskCreatePinnedToCore(lcdTask, "xrtbox_lcd", 8192, nullptr, 1, &lcdTaskH, 0);
#endif
#if XRT_MASTER
  if (!bootSkip(BS_SCREEN)) xTaskCreatePinnedToCore(masterTask, "xrtbox_master", 8192, nullptr, 1, nullptr, 0);
#endif
  Serial.printf("[X-RTbox] Memoria libre: %u bytes\n", (unsigned)ESP.getFreeHeap());
  bootSet(BS_RUNNING);
  void* vmArg = (safeBoot || bootSkip(BS_PROGRAM)) ? (void*)1 : nullptr;
#if XRT_MASTER
  if (mTarget == MT_LOCAL) vmStart(vmArg);   // el maestro, solo si ejecuta programas el mismo
  else Serial.println("[X-RTbox] Maestro: manda a un esclavo, el interprete no se crea (ahorra RAM)");
#else
  vmStart(vmArg);
#endif
  bootLogHeap("listo");
}

void loop() {
  // todo el trabajo lo hacen las tareas xrtbox_vm y xrtbox_comm
  bootTick();
#if XRT_LCD
  uint32_t op = lcdOpSince.load();
  if (op && (int32_t)(millis() - op) > 12000) {   // con signo: op puede ir 1 ms por delante (millis() | 1)
    Serial.printf("[X-RTbox] La pantalla no responde (%s): se reinicia la placa (si se repite, arrancara sin pantalla)\n", (const char*)lcdOpName);
    bootFailRestart(BS_SCREEN, (const char*)lcdOpName);
  }
#endif
#if XRT_MASTER
  uint32_t mb = mBeat.load();
  if (mb && (int32_t)(millis() - mb) > 20000) {   // la tarea del maestro lleva 20 s sin dar una vuelta
    Serial.printf("[X-RTbox] El maestro se quedo bloqueado (%s): se reinicia la placa\n", (const char*)mDoing);
    bootFailRestart(BS_MASTER, (const char*)mDoing);
  }
#endif
  vTaskDelay(pdMS_TO_TICKS(1000));
}
