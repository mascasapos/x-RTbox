// =====================================================================
//  Chivi: mascota virtual (como los Tamagotchi de los 90) para la
//  ELEGOO / LCDWIKI ESP32-32E de 2,8" (E32R28T): ILI9341 240x320,
//  tactil XPT2046, altavoz y LED RGB.
//
//  Se carga desde la app X-RTbox: ALMACEN -> ESP32-32E -> CARGAR CHIVI.
//  Las reglas, los dibujos y la pantalla estan en juego.h, graficos.h e
//  interfaz.h (portables: tambien se prueban en el PC).
//
//  La calibracion del tactil es la misma que la del maestro X-RTbox (se
//  comparte en la memoria de la placa). Chivi se guarda cada minuto; con
//  la placa apagada el tiempo no corre (Chivi se queda en pausa).
// =====================================================================
#include <Arduino.h>
#include <Preferences.h>
#include <algorithm>
#include "driver/spi_master.h"
#include "esp_heap_caps.h"
#include "esp_random.h"
#include "interfaz.h"
#include "version.h"

using namespace chivi;

// ---------------- pines de la placa ----------------
#define LCD_MOSI 13
#define LCD_SCLK 14
#define LCD_CS 15
#define LCD_DC 2
#define LCD_BL 21
#define LCD_HZ 40000000
#define MAD_NORMAL 0x48   // MX + BGR: vertical
#define MAD_GIRADA 0x88   // MY + BGR: vertical girada 180 grados
#define TP_CLK 25         // tactil XPT2046 (bus propio)
#define TP_DIN 32
#define TP_DOUT 39
#define TP_CS 33
#define TP_IRQ 36
#define LED_R 22          // LED RGB (se enciende con LOW)
#define LED_G 16
#define LED_B 17
#define SPK 26            // altavoz (con amplificador)
#define SPK_EN 4          // habilitacion del amplificador (activa a nivel bajo)

static const int FRANJA = 20;   // filas por envio a la pantalla
static const size_t BUF_BYTES = (size_t)SW * FRANJA * 2;

// ---------------- pantalla ILI9341 (como L.A.N.A y X-RTbox) ----------------
static spi_device_handle_t lcd = nullptr;
static uint8_t* buf[2] = {nullptr, nullptr};
static spi_transaction_t tr[2];
static int enCola = 0, bufSig = 0;
static uint16_t lut[C__N];        // color -> RGB565 con los bytes como los quiere la pantalla
static bool lcdFlip = false, lcdInvert = false;

static uint16_t rgb565(int r, int g, int b) {
  uint16_t v = (uint16_t)(((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3));
  return (uint16_t)((v >> 8) | (v << 8));
}

static void lcdRecoge() {
  if (enCola <= 0) return;
  spi_transaction_t* r;
  spi_device_get_trans_result(lcd, &r, pdMS_TO_TICKS(250));
  enCola--;
}
static void lcdEsperaTodo() {
  while (enCola > 0) lcdRecoge();
}
static void lcdEnvia(const uint8_t* d, size_t n) {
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
  lcdEsperaTodo();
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
static uint8_t* lcdBuffer() {
  if (enCola >= 2) lcdRecoge();
  return buf[bufSig];
}
static void lcdManda(size_t n) {
  spi_transaction_t& t = tr[bufSig];
  memset(&t, 0, sizeof t);
  t.length = n * 8;
  t.tx_buffer = buf[bufSig];
  if (spi_device_queue_trans(lcd, &t, pdMS_TO_TICKS(250)) == ESP_OK) enCola++;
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
  v = lcdFlip ? MAD_GIRADA : MAD_NORMAL; lcdCmd(0x36, &v, 1);
  v = 0x00; lcdCmd(0x37, &v, 1);
  v = 0x55; lcdCmd(0x3A, &v, 1);   // 16 bits por pixel
  lcdCmd(0xB1, b1, 2);
  lcdCmd(0xB6, b6, 3);
  v = 0x00; lcdCmd(0xF2, &v, 1);
  v = 0x01; lcdCmd(0x26, &v, 1);
  lcdCmd(0xE0, gp, sizeof gp);
  lcdCmd(0xE1, gn, sizeof gn);
  lcdOrden(lcdInvert ? 0x21 : 0x20);
  lcdOrden(0x11);   // salir del reposo
  delay(120);
  lcdOrden(0x29);   // encender
  return true;
}

// ---------------- dibujo: la pantalla entera, por franjas ----------------
static Pantalla pant;
static uint8_t idx[SW * FRANJA];

static void dibujaPantalla() {
  for (int y0 = 0; y0 < SH; y0 += FRANJA) {
    int h = SH - y0 < FRANJA ? SH - y0 : FRANJA;
    pant.pinta(idx, y0, h);
    uint16_t* p = (uint16_t*)lcdBuffer();
    for (int i = 0; i < SW * h; i++) p[i] = lut[idx[i]];
    lcdVentana(0, y0, SW - 1, y0 + h - 1);
    lcdManda((size_t)SW * h * 2);
  }
  lcdEsperaTodo();
}

// ---------------- tactil XPT2046 (como el maestro X-RTbox) ----------------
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

static uint16_t tpXfer(uint8_t cmd) {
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

static bool tpRaw(int& rx, int& ry) {
  digitalWrite(TP_CS, LOW);
  int z1 = tpXfer(0xB1), z2 = tpXfer(0xC1);
  int xs[5], ys[5];
  for (int i = 0; i < 5; i++) {
    xs[i] = tpXfer(0xD1);
    ys[i] = tpXfer(0x91);
  }
  tpXfer(0x90);
  digitalWrite(TP_CS, HIGH);
  int z = z1 + 4095 - z2;
  if (z1 < 60 || z < 300 || z > 4000) return false;
  std::sort(xs, xs + 5);
  std::sort(ys, ys + 5);
  if (xs[3] - xs[1] > 120 || ys[3] - ys[1] > 120) return false;
  rx = xs[2];
  ry = ys[2];
  return rx > 50 && rx < 4050 && ry > 50 && ry < 4050;
}

static bool tpRead(int rx, int ry, int& x, int& y) {
  if (!tcal.ok) {
    x = rx * SW / 4096;
    y = ry * SH / 4096;
  } else {
    float a = tcal.swap ? ry : rx, b = tcal.swap ? rx : ry;
    x = (int)lroundf(tcal.ax * a + tcal.bx);
    y = (int)lroundf(tcal.ay * b + tcal.by);
    if ((bool)tcal.flip != lcdFlip) {
      x = SW - 1 - x;
      y = SH - 1 - y;
    }
  }
  x = x < 0 ? 0 : (x >= SW ? SW - 1 : x);
  y = y < 0 ? 0 : (y >= SH ? SH - 1 : y);
  return true;
}

// ---------------- sonido (altavoz con amplificador) ----------------
struct Nota { uint16_t hz, ms; };
static const Nota SN_T_TOQUE[] = {{2400, 25}, {0, 0}};
static const Nota SN_T_LLAMADA[] = {{2200, 90}, {0, 60}, {2200, 90}, {0, 60}, {2200, 90}, {0, 0}};
static const Nota SN_T_FELIZ[] = {{1319, 80}, {1568, 80}, {2093, 140}, {0, 0}};
static const Nota SN_T_TRISTE[] = {{988, 140}, {784, 140}, {659, 220}, {0, 0}};
static const Nota SN_T_COMER[] = {{1760, 50}, {0, 50}, {1760, 50}, {0, 50}, {1760, 50}, {0, 0}};
static const Nota SN_T_NACE[] = {{1047, 120}, {1319, 120}, {1568, 120}, {2093, 260}, {0, 0}};
static const Nota SN_T_SEVA[] = {{1568, 220}, {1319, 220}, {1047, 220}, {784, 500}, {0, 0}};
static const Nota SN_T_NO[] = {{440, 120}, {0, 40}, {440, 160}, {0, 0}};
static const Nota* const SN_TABLA[] = {nullptr, SN_T_TOQUE, SN_T_LLAMADA, SN_T_FELIZ, SN_T_TRISTE, SN_T_COMER, SN_T_NACE, SN_T_SEVA, SN_T_NO};
static const Nota* sonando = nullptr;
static uint32_t notaHasta = 0;
static bool ampOn = false;

static void tono(uint16_t hz) {
  if (hz) {
    if (!ampOn) {
      digitalWrite(SPK_EN, LOW);
      ampOn = true;
    }
    ledcWriteTone(SPK, hz);
    ledcWrite(SPK, 96);   // volumen moderado (de 1023)
  } else {
    ledcWriteTone(SPK, 0);
  }
}

static void suena(uint8_t s) {
  if (s == SN_NADA || s >= sizeof(SN_TABLA) / sizeof(SN_TABLA[0])) return;
  sonando = SN_TABLA[s];
  tono(sonando->hz);
  notaHasta = millis() + sonando->ms;
}

static void sonidoPaso(uint32_t ahora) {
  if (!sonando || (int32_t)(ahora - notaHasta) < 0) return;
  sonando++;
  if (sonando->ms == 0) {
    sonando = nullptr;
    tono(0);
    digitalWrite(SPK_EN, HIGH);
    ampOn = false;
    return;
  }
  tono(sonando->hz);
  notaHasta = ahora + sonando->ms;
}

// ---------------- memoria (NVS) ----------------
static Preferences prefs;

static void cargaAjustesPlaca() {   // los del maestro X-RTbox: calibracion y giro de la pantalla
  Preferences pr;
  if (!pr.begin("xrtbox", true)) return;
  if (pr.getBytesLength("tcal") == sizeof tcal) pr.getBytes("tcal", &tcal, sizeof tcal);
  lcdFlip = pr.getBool("flip", false);
  lcdInvert = pr.getBool("inv", false);
  pr.end();
}

static void guardaCalibracion() {
  Preferences pr;
  if (!pr.begin("xrtbox", false)) return;
  pr.putBytes("tcal", &tcal, sizeof tcal);
  pr.end();
}

static bool cargaChivi(Estado& e) {
  if (!prefs.begin("chivi", true)) return false;
  bool ok = prefs.getBytesLength("estado") == sizeof e && prefs.getBytes("estado", &e, sizeof e) == sizeof e && e.magia == MAGIA;
  prefs.end();
  return ok;
}

static void guardaChivi(const Estado& e) {
  if (!prefs.begin("chivi", false)) return;
  prefs.putBytes("estado", &e, sizeof e);
  prefs.end();
}

// ---------------- todo junto ----------------
static Interfaz ui;
static uint32_t siguienteMinuto = 0, ultimoGuardado = 0;
static bool tocando = false;
static int8_t idTocado = -1;
static uint32_t toqueT0 = 0, repiteT = 0;
static uint8_t brilloPuesto = 0;

static void ponBrillo(uint8_t b) {
  if (b == brilloPuesto) return;
  brilloPuesto = b;
  ledcWrite(LCD_BL, b);
}

static void ponLed(uint32_t ahora) {
  bool verde = ui.atencion() && (ahora % 1500) < 180;   // llamada: el LED parpadea en verde
  digitalWrite(LED_R, HIGH);
  digitalWrite(LED_G, verde ? LOW : HIGH);
  digitalWrite(LED_B, HIGH);
}

static void leeTactil(uint32_t ahora) {
  int rx, ry;
  bool t = tpRaw(rx, ry);
  if (!t) {
    if (tocando) tocando = false;
    return;
  }
  if (!tocando) {   // toque nuevo
    tocando = true;
    toqueT0 = repiteT = ahora;
    if (ui.modo == M_CALIBRA) {
      ui.calToque(rx, ry, lcdFlip);
      idTocado = -1;
      return;
    }
    int x, y;
    tpRead(rx, ry, x, y);
    idTocado = (int8_t)pant.toca(x, y);
    ui.toque(idTocado);
    return;
  }
  // mantenido sobre H/M +/-: se repite
  if (ui.modo == M_AJUSTES && idTocado >= ID_H_MENOS && idTocado <= ID_M_MAS && ahora - toqueT0 > 500 && ahora - repiteT > 110) {
    repiteT = ahora;
    uint8_t s = ui.e.sonido;
    ui.e.sonido = 0;   // sin pitido en cada repeticion
    ui.toque(idTocado);
    ui.e.sonido = s;
  }
}

static void leeSerie() {   // "hora=HH:MM" ajusta el reloj (por si se quiere hacer desde el PC)
  static char l[32];
  static int n = 0;
  while (Serial.available()) {
    char c = (char)Serial.read();
    if (c == '\n' || c == '\r') {
      l[n] = 0;
      int h, m;
      if (n && sscanf(l, "hora=%d:%d", &h, &m) == 2 && h >= 0 && h < 24 && m >= 0 && m < 60) {
        ui.e.reloj = (uint16_t)(h * 60 + m);
        ui.sucio = ui.guardar = true;
        Serial.printf("[Chivi] hora %02d:%02d\n", h, m);
      }
      n = 0;
    } else if (n < (int)sizeof l - 1) {
      l[n++] = c;
    }
  }
}

void setup() {
  Serial.begin(115200);
  pinMode(SPK_EN, OUTPUT);
  digitalWrite(SPK_EN, HIGH);   // amplificador apagado (sin ruido)
  pinMode(LED_R, OUTPUT);
  pinMode(LED_G, OUTPUT);
  pinMode(LED_B, OUTPUT);
  digitalWrite(LED_R, HIGH);
  digitalWrite(LED_G, HIGH);
  digitalWrite(LED_B, HIGH);
  ledcAttach(SPK, 2000, 10);
  ledcWrite(SPK, 0);
  ledcAttach(LCD_BL, 5000, 8);
  ponBrillo(0);

  cargaAjustesPlaca();
  for (int k = 0; k < C__N; k++) lut[k] = rgb565(PALETA[k][0], PALETA[k][1], PALETA[k][2]);
  if (!lcdArranca()) Serial.println("[Chivi] la pantalla no arranca");
  tpInit();

  bool hay = cargaChivi(ui.e);
  ui.empieza(hay, tcal.ok, esp_random());
  ui.tick(millis());
  ui.construye(pant);
  dibujaPantalla();
  ponBrillo(255);
  siguienteMinuto = millis() + 60000;
  Serial.printf("[Chivi] version %s, %s, etapa %d, %02d:%02d\n", CHIVI_VERSION, hay ? "Chivi guardado" : "nuevo",
                ui.e.etapa, ui.e.reloj / 60, ui.e.reloj % 60);
}

void loop() {
  uint32_t ahora = millis();
  if ((int32_t)(ahora - siguienteMinuto) >= 0) {
    siguienteMinuto += 60000;
    ui.cadaMinuto();
  }
  leeTactil(ahora);
  leeSerie();
  ui.tick(ahora);
  if (ui.sonido != SN_NADA) {
    suena(ui.sonido);
    ui.sonido = SN_NADA;
  }
  sonidoPaso(ahora);
  if (ui.calNueva) {
    ui.calNueva = false;
    tcal = ui.cal;
    guardaCalibracion();
  }
  if (ui.guardar && ahora - ultimoGuardado > 5000) {
    ui.guardar = false;
    ultimoGuardado = ahora;
    guardaChivi(ui.e);
  }
  ponLed(ahora);
  // con la luz apagada y Chivi dormido, la pantalla baja el brillo
  ponBrillo(!ui.e.luz && ui.modo == M_PRINCIPAL ? 40 : 255);
  if (ui.sucio) {
    ui.construye(pant);
    dibujaPantalla();
  }
  delay(15);
}
