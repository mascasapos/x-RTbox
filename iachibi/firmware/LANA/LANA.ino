// =====================================================================
//  L.A.N.A  ·  asistente de iachibi para la ESP32-32E de 2,8" (ELEGOO / LCDWIKI E32R28T)
//
//  Pantalla: el kanji 暴 en naranja fosforito, la bateria arriba a la derecha (0-100 %)
//  y debajo 5 barras que se mueven como un analizador de espectro mientras "habla".
//  Bluetooth LE: el movil lee el estado (bateria, version...) y manda ordenes.
//
//  Como esta hecho para no fallar:
//   - Una sola tarea dibuja (la pantalla no se comparte): sin cerrojos ni esperas cruzadas.
//   - El kanji se dibuja una vez; cada fotograma solo se manda la zona de las barras (130x60),
//     y la bateria y el punto del Bluetooth solo cuando cambian.
//   - Toda la memoria se pide al arrancar: nada de new/malloc mientras funciona.
//   - Las ordenes del Bluetooth se copian a una cola y las hace loop(), no la tarea del Bluetooth.
//   - Las esperas al SPI tienen tiempo maximo: si algo se atasca, se sigue sin colgarse.
//
//  Pines de la placa: pantalla ILI9341 en HSPI (SCK 14, MOSI 13, MISO 12, CS 15, DC 2, luz 21),
//  bateria en IO34 (con divisor a la mitad).
// =====================================================================
#include <Arduino.h>
#include <Preferences.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <atomic>
#include <math.h>
#include "driver/spi_master.h"
#include "esp_heap_caps.h"
#include "kanji.h"
#include "cifras.h"
#include "version.h"

// ---------------- pines y medidas ----------------
#define LCD_MOSI 13
#define LCD_SCLK 14
#define LCD_CS 15
#define LCD_DC 2
#define LCD_BL 21
#define BAT_PIN 34
#define LCD_W 240
#define LCD_H 320
#define LCD_HZ 40000000
#define MAD_NORMAL 0x48   // MX + BGR: vertical
#define MAD_GIRADA 0x88   // MY + BGR: vertical girada 180 grados

// zonas de la pantalla
#define KANJI_X ((LCD_W - KANJI_W) / 2)
#define KANJI_Y 34
#define BARRAS_N 5
#define BARRA_W 18
#define BARRA_HUECO 10
#define BARRAS_W (BARRAS_N * BARRA_W + (BARRAS_N - 1) * BARRA_HUECO)   // 130
#define BARRAS_H 60
#define BARRAS_X ((LCD_W - BARRAS_W) / 2)
#define BARRAS_Y 252
#define BAT_X 140   // zona de la bateria: 96 x 24 arriba a la derecha
#define BAT_Y 4
#define BAT_ZW 96
#define BAT_ZH 24
#define BT_X 6      // punto del Bluetooth arriba a la izquierda
#define BT_Y 8
#define BT_Z 14

#define FPS 30
#define BUF_BYTES (BARRAS_W * BARRAS_H * 2)   // 15600: cabe tambien una franja de 16 filas del kanji

// ---------------- Bluetooth ----------------
#define SERVICE_UUID "6a1f0001-3c2d-4b8e-9f6a-7d5e2b1c0a90"
#define CMD_UUID     "6a1f0002-3c2d-4b8e-9f6a-7d5e2b1c0a90"   // el movil escribe ordenes: "hab=1;bri=80"
#define STATE_UUID   "6a1f0003-3c2d-4b8e-9f6a-7d5e2b1c0a90"   // la placa avisa del estado: "fw=..;bat=..;..."

static inline int limita(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }

// ---------------- estado compartido (atomicos: los lee la tarea de dibujo) ----------------
static std::atomic<bool> hablando(true);
static std::atomic<int> brillo(100);        // 5-100 %
static std::atomic<bool> girada(false);
static std::atomic<bool> invertida(false);
static std::atomic<int> batPct(-1);         // -1: sin bateria
static std::atomic<int> batMv(0);
static std::atomic<bool> btConectado(false);
static std::atomic<bool> pideTodo(true);    // redibujar la pantalla entera
static std::atomic<bool> pideBat(true);
static std::atomic<bool> pideBt(true);
static std::atomic<uint32_t> fotogramas(0);

// ---------------- pantalla (solo la usa la tarea de dibujo) ----------------
static spi_device_handle_t lcd = nullptr;
static uint8_t* buf[2] = {nullptr, nullptr};   // dos buffers: se dibuja en uno mientras el otro sale por DMA
static spi_transaction_t tr[2];
static int enCola = 0;     // envios por DMA sin recoger (0, 1 o 2)
static int bufSig = 0;     // buffer que toca usar
static uint32_t dmaAtascos = 0;
static uint16_t lutKanji[256];   // intensidad -> color (RGB565 en orden de la pantalla)

static inline uint16_t rgb(int r, int g, int b) {   // RGB565 con los bytes como los quiere la pantalla
  if (r > 255) r = 255;
  if (g > 255) g = 255;
  if (b > 255) b = 255;
  uint16_t v = (uint16_t)(((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3));
  return (uint16_t)((v >> 8) | (v << 8));
}

static void lcdRecoge() {   // recoge el envio mas antiguo (con tiempo maximo: nunca se queda colgado)
  if (enCola <= 0) return;
  spi_transaction_t* r;
  if (spi_device_get_trans_result(lcd, &r, pdMS_TO_TICKS(250)) != ESP_OK) dmaAtascos++;
  enCola--;
}

static void lcdEsperaTodo() {
  while (enCola > 0) lcdRecoge();
}

static void lcdEnvia(const uint8_t* d, size_t n) {   // ordenes y parametros (sincrono)
  spi_transaction_t t;
  memset(&t, 0, sizeof t);
  t.length = n * 8;
  if (n <= 4) {
    t.flags = SPI_TRANS_USE_TXDATA;
    memcpy(t.tx_data, d, n);
  } else {
    t.tx_buffer = d;
  }
  spi_device_polling_transmit(lcd, &t);
}

static void lcdCmd(uint8_t c, const uint8_t* d, size_t n) {
  lcdEsperaTodo();   // las ordenes van sin DMA: antes tiene que haber salido todo
  digitalWrite(LCD_DC, LOW);
  lcdEnvia(&c, 1);
  digitalWrite(LCD_DC, HIGH);
  if (n) lcdEnvia(d, n);
}

static void lcdOrden(uint8_t c) { lcdCmd(c, nullptr, 0); }

static void lcdVentana(int x0, int y0, int x1, int y1) {
  uint8_t ca[4] = {(uint8_t)(x0 >> 8), (uint8_t)x0, (uint8_t)(x1 >> 8), (uint8_t)x1};
  uint8_t ra[4] = {(uint8_t)(y0 >> 8), (uint8_t)y0, (uint8_t)(y1 >> 8), (uint8_t)y1};
  lcdCmd(0x2A, ca, 4);
  lcdCmd(0x2B, ra, 4);
  lcdOrden(0x2C);
}

static uint8_t* lcdBuffer() {   // buffer libre para dibujar
  if (enCola >= 2) lcdRecoge();   // con dos en cola, el mas antiguo es justo este
  return buf[bufSig];
}

static void lcdManda(size_t n) {   // manda el buffer de lcdBuffer() en segundo plano (DMA)
  spi_transaction_t& t = tr[bufSig];
  memset(&t, 0, sizeof t);
  t.length = n * 8;
  t.tx_buffer = buf[bufSig];
  if (spi_device_queue_trans(lcd, &t, pdMS_TO_TICKS(250)) == ESP_OK) enCola++;
  else dmaAtascos++;
  bufSig ^= 1;
}

static bool lcdArranca() {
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
  bc.max_transfer_sz = BUF_BYTES + 64;
  if (spi_bus_initialize(SPI2_HOST, &bc, SPI_DMA_CH_AUTO) != ESP_OK) return false;
  spi_device_interface_config_t dc;
  memset(&dc, 0, sizeof dc);
  dc.mode = 0;
  dc.clock_speed_hz = LCD_HZ;
  dc.spics_io_num = LCD_CS;
  dc.queue_size = 2;
  if (spi_bus_add_device(SPI2_HOST, &dc, &lcd) != ESP_OK) return false;
  for (int i = 0; i < 2; i++) {
    buf[i] = (uint8_t*)heap_caps_malloc(BUF_BYTES, MALLOC_CAP_DMA);
    if (!buf[i]) return false;
  }
  pinMode(LCD_DC, OUTPUT);
  digitalWrite(LCD_DC, HIGH);
  // ILI9341 (secuencia de Adafruit, la misma que X-RTbox)
  static const uint8_t ef[] = {0x03, 0x80, 0x02}, cf[] = {0x00, 0xC1, 0x30}, ed[] = {0x64, 0x03, 0x12, 0x81};
  static const uint8_t e8[] = {0x85, 0x00, 0x78}, cb[] = {0x39, 0x2C, 0x00, 0x34, 0x02}, ea[] = {0x00, 0x00};
  static const uint8_t c5[] = {0x3E, 0x28}, b1[] = {0x00, 0x18}, b6[] = {0x08, 0x82, 0x27};
  static const uint8_t gp[] = {0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00};
  static const uint8_t gn[] = {0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F};
  uint8_t v;
  lcdOrden(0x01);   // reset por software (el reset de la pantalla es el EN del ESP32)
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
  v = MAD_NORMAL; lcdCmd(0x36, &v, 1);
  v = 0x00; lcdCmd(0x37, &v, 1);
  v = 0x55; lcdCmd(0x3A, &v, 1);   // 16 bits por pixel
  lcdCmd(0xB1, b1, 2);
  lcdCmd(0xB6, b6, 3);
  v = 0x00; lcdCmd(0xF2, &v, 1);
  v = 0x01; lcdCmd(0x26, &v, 1);
  lcdCmd(0xE0, gp, sizeof gp);
  lcdCmd(0xE1, gn, sizeof gn);
  lcdOrden(0x20);
  lcdOrden(0x11);   // salir del reposo
  delay(120);
  lcdOrden(0x29);   // encender
  return true;
}

// ---------------- dibujo ----------------
static void llenaZona(int x, int y, int w, int h, uint16_t c) {
  int filas = BUF_BYTES / (w * 2);
  for (int f = 0; f < h; f += filas) {
    int n = h - f < filas ? h - f : filas;
    uint16_t* p = (uint16_t*)lcdBuffer();
    for (int i = 0; i < w * n; i++) p[i] = c;
    lcdVentana(x, y + f, x + w - 1, y + f + n - 1);
    lcdManda((size_t)w * n * 2);
  }
}

static void preparaColores() {
  // naranja fosforito: el trazo en naranja vivo y el brillo tirando a rojo
  for (int a = 0; a < 256; a++) {
    float t = a / 255.0f;
    float r = 255.0f, g = 52.0f + 76.0f * t, b = 18.0f * t * t;   // de (255,52,0) en el brillo a (255,128,18) en el trazo
    lutKanji[a] = rgb((int)(r * t + 0.5f), (int)(g * t + 0.5f), (int)(b * t + 0.5f));
  }
}

static void dibujaKanji() {
  const int filas = 16;
  for (int f = 0; f < KANJI_H; f += filas) {
    int n = KANJI_H - f < filas ? KANJI_H - f : filas;
    uint16_t* p = (uint16_t*)lcdBuffer();
    const uint8_t* s = kKanji + f * KANJI_W;
    for (int i = 0; i < KANJI_W * n; i++) p[i] = lutKanji[s[i]];
    lcdVentana(KANJI_X, KANJI_Y + f, KANJI_X + KANJI_W - 1, KANJI_Y + f + n - 1);
    lcdManda((size_t)KANJI_W * n * 2);
  }
}

static const Cifra* buscaCifra(char c) {
  for (const Cifra& g : kCifras)
    if (g.c == c) return &g;
  return nullptr;
}

// mezcla sobre negro: color * a
static inline uint16_t tinte(int r, int g, int b, int a) {
  return rgb((r * a + 127) / 255, (g * a + 127) / 255, (b * a + 127) / 255);
}

static void dibujaBateria() {
  int pct = batPct.load();
  uint16_t* p = (uint16_t*)lcdBuffer();
  memset(p, 0, BAT_ZW * BAT_ZH * 2);
  int r = 255, g = 110, b = 0;   // naranja
  if (pct < 0) {
    r = g = b = 110;             // sin bateria: gris
  } else if (pct <= 15) {
    r = 255; g = 40; b = 20;     // poca: rojo
  }
  // icono: cuerpo 27x15 con borde de 2 px, punta 3x7; dentro, el nivel
  const int ix = BAT_ZW - 33, iy = 4, iw = 27, ih = 15;
  for (int y = 0; y < ih; y++)
    for (int x = 0; x < iw; x++) {
      bool borde = x < 2 || y < 2 || x >= iw - 2 || y >= ih - 2;
      if (borde) p[(iy + y) * BAT_ZW + ix + x] = rgb(r, g, b);
    }
  for (int y = 0; y < 7; y++)
    for (int x = 0; x < 3; x++) p[(iy + 4 + y) * BAT_ZW + ix + iw + x] = rgb(r, g, b);
  if (pct > 0) {
    int lleno = (iw - 6) * pct / 100;
    if (lleno < 1) lleno = 1;
    for (int y = 3; y < ih - 3; y++)
      for (int x = 3; x < 3 + lleno; x++) p[(iy + y) * BAT_ZW + ix + x] = rgb(r, g, b);
  }
  // texto: "87%" o "--%", alineado a la derecha antes del icono
  char t[6];
  if (pct < 0) snprintf(t, sizeof t, "--%%");
  else snprintf(t, sizeof t, "%d%%", pct);
  int ancho = 0;
  for (char* c = t; *c; c++) {
    const Cifra* g2 = buscaCifra(*c);
    if (g2) ancho += g2->w;
  }
  int x = ix - 6 - ancho, y0 = (BAT_ZH - CIFRA_H) / 2 + 1;
  for (char* c = t; *c; c++) {
    const Cifra* gl = buscaCifra(*c);
    if (!gl) continue;
    for (int yy = 0; yy < CIFRA_H; yy++)
      for (int xx = 0; xx < gl->w; xx++) {
        int a = kCifraPix[gl->off + yy * gl->w + xx];
        int px = x + xx, py = y0 + yy;
        if (a && px >= 0 && px < BAT_ZW && py >= 0 && py < BAT_ZH) p[py * BAT_ZW + px] = tinte(r, g, b, a);
      }
    x += gl->w;
  }
  lcdVentana(BAT_X, BAT_Y, BAT_X + BAT_ZW - 1, BAT_Y + BAT_ZH - 1);
  lcdManda(BAT_ZW * BAT_ZH * 2);
}

static void dibujaBt() {   // punto: naranja con el movil conectado, gris oscuro si no
  bool on = btConectado.load();
  uint16_t* p = (uint16_t*)lcdBuffer();
  const float c = BT_Z / 2.0f, rad = 4.2f;
  for (int y = 0; y < BT_Z; y++)
    for (int x = 0; x < BT_Z; x++) {
      float dx = x + 0.5f - c, dy = y + 0.5f - c;
      float cov = rad + 0.5f - sqrtf(dx * dx + dy * dy);
      int a = cov <= 0 ? 0 : cov >= 1 ? 255 : (int)(cov * 255);
      p[y * BT_Z + x] = on ? tinte(255, 110, 0, a) : tinte(70, 70, 70, a);
    }
  lcdVentana(BT_X, BT_Y, BT_X + BT_Z - 1, BT_Y + BT_Z - 1);
  lcdManda(BT_Z * BT_Z * 2);
}

// ---------------- barras: analizador de espectro de "voz" ----------------
struct Barra { float h, objetivo, jitter; uint32_t cambia; };
static Barra barras[BARRAS_N];
static const float pesoBanda[BARRAS_N] = {0.78f, 1.0f, 0.92f, 0.74f, 0.55f};   // la voz pesa mas en los graves-medios
static float envolvente = 0, silaba = 0;
static uint32_t silabaFin = 0, palabraSilabas = 0;
static uint32_t semilla = 0x2545F491;
static uint16_t lutFila[BARRAS_H][16];   // color de cada fila (degradado) con 16 niveles de cobertura

static inline float azar() {   // 0..1 (xorshift: rapido y sin memoria)
  semilla ^= semilla << 13;
  semilla ^= semilla >> 17;
  semilla ^= semilla << 5;
  return (semilla >> 8) * (1.0f / 16777216.0f);
}

static void preparaBarras() {
  for (int y = 0; y < BARRAS_H; y++) {
    float t = (float)(BARRAS_H - 1 - y) / (BARRAS_H - 1);   // 0 abajo, 1 arriba
    int r = 255, g = (int)(58 + 112 * t), b = (int)(36 * t * t);   // de naranja rojizo abajo a naranja claro arriba
    for (int k = 0; k < 16; k++) lutFila[y][k] = tinte(r, g, b, k * 255 / 15);
  }
  for (int i = 0; i < BARRAS_N; i++) barras[i] = {0.08f, 0.08f, 1.0f, 0};
}

static void mueveBarras(uint32_t ahora) {
  float t = ahora / 1000.0f;
  if (hablando.load()) {
    // silabas de 70-200 ms en palabras de 2-6 silabas, con pausas de 120-380 ms entre palabras
    if ((int32_t)(ahora - silabaFin) >= 0) {
      if (palabraSilabas == 0) {
        silaba = 0.06f;
        silabaFin = ahora + 120 + (uint32_t)(azar() * 260);
        palabraSilabas = 2 + (uint32_t)(azar() * 5);
      } else {
        silaba = 0.45f + 0.55f * azar();
        silabaFin = ahora + 70 + (uint32_t)(azar() * 130);
        palabraSilabas--;
      }
    }
    envolvente += (silaba - envolvente) * (silaba > envolvente ? 0.5f : 0.22f);
    for (int i = 0; i < BARRAS_N; i++) {
      Barra& b = barras[i];
      if ((int32_t)(ahora - b.cambia) >= 0) {
        b.jitter = 0.55f + 0.6f * azar();
        b.cambia = ahora + 50 + (uint32_t)(azar() * 90);
      }
      float o = envolvente * pesoBanda[i] * b.jitter;
      b.objetivo = o < 0.06f ? 0.06f : o > 1.0f ? 1.0f : o;
    }
  } else {
    // en silencio: respiran despacio, casi quietas
    for (int i = 0; i < BARRAS_N; i++) barras[i].objetivo = 0.07f + 0.035f * (1.0f + sinf(t * 2.4f + i * 0.9f)) * 0.5f;
    envolvente *= 0.9f;
  }
  for (int i = 0; i < BARRAS_N; i++) {
    Barra& b = barras[i];
    b.h += (b.objetivo - b.h) * (b.objetivo > b.h ? 0.55f : 0.2f);   // suben rapido y bajan suave
  }
}

static void dibujaBarras() {
  uint16_t* p = (uint16_t*)lcdBuffer();
  memset(p, 0, BUF_BYTES);
  const float rad = BARRA_W / 2.0f;
  for (int i = 0; i < BARRAS_N; i++) {
    int x0 = i * (BARRA_W + BARRA_HUECO);
    float alto = BARRA_W + barras[i].h * (BARRAS_H - BARRA_W);   // pastilla: como minimo un circulo
    float yAbajo = BARRAS_H - rad, yArriba = BARRAS_H - alto + rad;   // centros de las puntas redondas
    int yIni = (int)(BARRAS_H - alto);
    if (yIni < 0) yIni = 0;
    for (int y = yIni; y < BARRAS_H; y++) {
      float py = y + 0.5f;
      float dy = py < yArriba ? yArriba - py : py > yAbajo ? py - yAbajo : 0.0f;
      uint16_t* fila = p + y * BARRAS_W + x0;
      for (int x = 0; x < BARRA_W; x++) {
        float dx = x + 0.5f - rad;
        float d2 = dx * dx + dy * dy;
        if (d2 <= (rad - 0.5f) * (rad - 0.5f)) {
          fila[x] = lutFila[y][15];   // dentro del todo
        } else {
          float cov = rad + 0.5f - sqrtf(d2);   // borde suavizado
          if (cov > 0) fila[x] = lutFila[y][(int)(cov * 15.0f + 0.5f)];
        }
      }
    }
  }
  lcdVentana(BARRAS_X, BARRAS_Y, BARRAS_X + BARRAS_W - 1, BARRAS_Y + BARRAS_H - 1);
  lcdManda(BUF_BYTES);
}

static void aplicaPantalla() {
  uint8_t v = girada.load() ? MAD_GIRADA : MAD_NORMAL;
  lcdCmd(0x36, &v, 1);
  lcdOrden(invertida.load() ? 0x21 : 0x20);
}

static void aplicaBrillo() {
  int b = brillo.load();
  float f = b / 100.0f;
  int duty = (int)(255.0f * f * f + 0.5f);   // el ojo ve el brillo en curva
  if (duty < 3) duty = 3;
  ledcWrite(LCD_BL, duty);
}

static void tareaDibujo(void*) {
  TickType_t siguiente = xTaskGetTickCount();
  const TickType_t periodo = pdMS_TO_TICKS(1000 / FPS);
  for (;;) {
    if (pideTodo.exchange(false)) {
      aplicaPantalla();
      llenaZona(0, 0, LCD_W, LCD_H, 0);
      dibujaKanji();
      pideBat.store(true);
      pideBt.store(true);
    }
    if (pideBat.exchange(false)) dibujaBateria();
    if (pideBt.exchange(false)) dibujaBt();
    mueveBarras(millis());
    dibujaBarras();
    fotogramas.fetch_add(1);
    vTaskDelayUntil(&siguiente, periodo);
    if ((int32_t)(xTaskGetTickCount() - siguiente) > (int32_t)(periodo * 3)) siguiente = xTaskGetTickCount();   // no acumular retraso
  }
}

// ---------------- bateria ----------------
#ifdef LANA_SIM
uint32_t simBateriaMv();
static uint32_t leeBateriaMv() { return simBateriaMv(); }
#else
static uint32_t leeBateriaMv() {
  uint32_t s = 0;
  for (int i = 0; i < 8; i++) s += analogReadMilliVolts(BAT_PIN);
  return s / 8 * 2;   // divisor a la mitad en la placa
}
#endif

static int porcentajeLipo(int mv) {   // curva de descarga de una LiPo de 3,7 V en reposo
  static const int16_t tabla[][2] = {{4200, 100}, {4150, 95}, {4110, 90}, {4080, 85}, {4020, 80}, {3980, 75}, {3950, 70},
                                     {3910, 65}, {3870, 60}, {3850, 55}, {3840, 50}, {3820, 45}, {3800, 40}, {3790, 35},
                                     {3770, 30}, {3750, 25}, {3730, 20}, {3710, 15}, {3690, 10}, {3610, 5}, {3270, 0}};
  if (mv >= tabla[0][0]) return 100;
  for (size_t i = 1; i < sizeof tabla / sizeof tabla[0]; i++) {
    if (mv >= tabla[i][0]) {
      int v0 = tabla[i][0], v1 = tabla[i - 1][0], p0 = tabla[i][1], p1 = tabla[i - 1][1];
      return p0 + (p1 - p0) * (mv - v0) / (v1 - v0);
    }
  }
  return 0;
}

static float batFiltro = -1;
static void midiendoBateria() {
  uint32_t mv = leeBateriaMv();
  batMv.store((int)mv);
  int nuevo;
  if (mv < 2500) {   // no hay bateria (o no se puede medir)
    batFiltro = -1;
    nuevo = -1;
  } else {
    batFiltro = batFiltro < 0 ? mv : batFiltro + (mv - batFiltro) * 0.1f;   // media lenta: el numero no baila
    nuevo = porcentajeLipo((int)(batFiltro + 0.5f));
  }
  int antes = batPct.load();
  if (nuevo != antes && (antes < 0 || nuevo < 0 || abs(nuevo - antes) >= 1)) {
    batPct.store(nuevo);
    pideBat.store(true);
  }
}

// ---------------- ajustes guardados ----------------
static Preferences prefs;
static uint32_t guardarEn = 0;

static void cargaAjustes() {
  if (!prefs.begin("lana", true)) return;
  hablando.store(prefs.getBool("hab", true));
  brillo.store(limita((int)prefs.getUChar("bri", 100), 5, 100));
  girada.store(prefs.getBool("rot", false));
  invertida.store(prefs.getBool("inv", false));
  prefs.end();
}

static void guardaAjustes() {
  if (!prefs.begin("lana", false)) return;
  prefs.putBool("hab", hablando.load());
  prefs.putUChar("bri", (uint8_t)brillo.load());
  prefs.putBool("rot", girada.load());
  prefs.putBool("inv", invertida.load());
  prefs.end();
}

// ---------------- Bluetooth ----------------
struct Orden { char t[120]; };
static QueueHandle_t colaOrdenes = nullptr;
static BLECharacteristic* chEstado = nullptr;
static std::atomic<uint32_t> anunciarEn(0);
static std::atomic<bool> avisarYa(false);
static char nombreBle[20];

class ServidorCB : public BLEServerCallbacks {
 public:
  void onConnect(BLEServer*) override {
    btConectado.store(true);
    pideBt.store(true);
    avisarYa.store(true);
  }
  void onDisconnect(BLEServer*) override {
    btConectado.store(false);
    pideBt.store(true);
    anunciarEn.store(millis() + 300 | 1);   // volver a anunciarse (desde loop)
  }
};

class OrdenCB : public BLECharacteristicCallbacks {
 public:
  void onWrite(BLECharacteristic* c) override {
    String v = c->getValue();
    Orden o;
    size_t n = v.length() < sizeof o.t - 1 ? v.length() : sizeof o.t - 1;
    memcpy(o.t, v.c_str(), n);
    o.t[n] = 0;
    if (colaOrdenes) xQueueSend(colaOrdenes, &o, 0);
  }
};

static void arrancaBle() {
  uint64_t mac = ESP.getEfuseMac();
  snprintf(nombreBle, sizeof nombreBle, "LANA-%04X", (unsigned)((mac >> 32) & 0xFFFF));
  BLEDevice::init(nombreBle);
  BLEDevice::setMTU(247);
  BLEServer* s = BLEDevice::createServer();
  s->setCallbacks(new ServidorCB());
  BLEService* sv = s->createService(SERVICE_UUID);
  BLECharacteristic* cmd = sv->createCharacteristic(CMD_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  cmd->setCallbacks(new OrdenCB());
  chEstado = sv->createCharacteristic(STATE_UUID, BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  chEstado->addDescriptor(new BLE2902());
  sv->start();
  BLEAdvertising* adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);   // el nombre va en la respuesta (no cabe con el servicio)
  BLEDevice::startAdvertising();
}

static uint32_t fpsUltimo = 0, fpsCuenta = 0, fpsT = 0;   // fotogramas por segundo medidos

static int textoEstado(char* b, size_t n) {
  return snprintf(b, n, "fw=%s;bat=%d;mv=%d;hab=%d;bri=%d;rot=%d;inv=%d;up=%lu;fps=%u;ram=%u", LANA_VERSION, batPct.load(),
                  batMv.load(), hablando.load() ? 1 : 0, brillo.load(), girada.load() ? 1 : 0, invertida.load() ? 1 : 0,
                  (unsigned long)(millis() / 1000), (unsigned)fpsUltimo, (unsigned)(ESP.getFreeHeap() / 1024));
}

static void avisaEstado() {
  char b[160];
  int n = textoEstado(b, sizeof b);
  if (n < 0) return;
  if ((size_t)n >= sizeof b) n = sizeof b - 1;
  if (chEstado) {
    chEstado->setValue((uint8_t*)b, (size_t)n);
    if (btConectado.load()) chEstado->notify();
  }
}

// ---------------- ordenes (del Bluetooth o del puerto serie) ----------------
// "clave=valor" separadas por ';' o saltos de linea: hab=0/1, bri=5..100, rot=0/1, inv=0/1, ? (estado)
static void haz(const char* k, const char* v) {
  int n = atoi(v);
  if (!strcmp(k, "hab")) {
    hablando.store(n != 0);
    guardarEn = millis() + 2000;
  } else if (!strcmp(k, "bri")) {
    brillo.store(limita(n, 5, 100));
    aplicaBrillo();
    guardarEn = millis() + 2000;
  } else if (!strcmp(k, "rot")) {
    girada.store(n != 0);
    pideTodo.store(true);
    guardarEn = millis() + 2000;
  } else if (!strcmp(k, "inv")) {
    invertida.store(n != 0);
    pideTodo.store(true);
    guardarEn = millis() + 2000;
  }
  avisarYa.store(true);
}

static void ordenes(char* t) {
  char* guarda = nullptr;
  for (char* p = strtok_r(t, ";\n\r", &guarda); p; p = strtok_r(nullptr, ";\n\r", &guarda)) {
    while (*p == ' ') p++;
    if (!*p) continue;
    if (*p == '?') {
      avisarYa.store(true);
      continue;
    }
    char* igual = strchr(p, '=');
    if (!igual) continue;
    *igual = 0;
    haz(p, igual + 1);
  }
}

static char serieLinea[120];
static size_t serieN = 0;
static void leeSerie() {
  while (Serial.available()) {
    int c = Serial.read();
    if (c < 0) break;
    if (c == '\n' || c == '\r') {
      if (serieN) {
        serieLinea[serieN] = 0;
        ordenes(serieLinea);
        char b[160];
        textoEstado(b, sizeof b);
        Serial.printf("[LANA] %s\n", b);
      }
      serieN = 0;
    } else if (serieN < sizeof serieLinea - 1) {
      serieLinea[serieN++] = (char)c;
    }
  }
}

// ---------------- arranque y bucle ----------------
void setup() {
  Serial.begin(115200);
  Serial.printf("\n[LANA] version %s\n", LANA_VERSION);
  cargaAjustes();
  preparaColores();
  preparaBarras();
  ledcAttach(LCD_BL, 5000, 8);   // luz de la pantalla con brillo
  ledcWrite(LCD_BL, 0);          // apagada hasta que haya algo dibujado
  analogSetPinAttenuation(BAT_PIN, ADC_11db);
  midiendoBateria();
  if (!lcdArranca()) {
    Serial.println("[LANA] ERROR: no arranca la pantalla");
  } else {
    xTaskCreatePinnedToCore(tareaDibujo, "dibujo", 4096, nullptr, 2, nullptr, 1);
  }
  for (int i = 0; i < 50 && fotogramas.load() == 0; i++) delay(10);   // la luz, cuando ya esta el kanji dibujado
  aplicaBrillo();
  colaOrdenes = xQueueCreate(6, sizeof(Orden));
  arrancaBle();
  avisaEstado();
  Serial.printf("[LANA] listo: %s (RAM libre %u)\n", nombreBle, (unsigned)ESP.getFreeHeap());
}

void loop() {
  static uint32_t tBat = 0, tAviso = 0;
  uint32_t ahora = millis();
  Orden o;
  while (colaOrdenes && xQueueReceive(colaOrdenes, &o, 0) == pdTRUE) ordenes(o.t);
  leeSerie();
  if (ahora - tBat >= 1000) {
    tBat = ahora;
    midiendoBateria();
    uint32_t f = fotogramas.load();
    if (ahora - fpsT >= 5000) {
      fpsUltimo = (f - fpsCuenta) * 1000 / (ahora - fpsT ? ahora - fpsT : 1);
      fpsCuenta = f;
      fpsT = ahora;
    }
  }
  uint32_t a = anunciarEn.load();
  if (a && (int32_t)(ahora - a) >= 0) {
    anunciarEn.store(0);
    BLEDevice::startAdvertising();
  }
  if (avisarYa.exchange(false) || (btConectado.load() && ahora - tAviso >= 5000)) {
    tAviso = ahora;
    avisaEstado();
  }
  if (guardarEn && (int32_t)(ahora - guardarEn) >= 0) {
    guardarEn = 0;
    guardaAjustes();
  }
  delay(20);
}
