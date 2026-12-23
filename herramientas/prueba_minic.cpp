// Comprueba programas de X-RTbox con el interprete MiniC en el PC (sin placa).
// Uso: prueba_minic <placa: wroom|esp32|c6|e32> <archivo>
#include "MiniC.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <fstream>
#include <sstream>
#include <set>
using namespace minic;

struct HalPC : Hal {
  std::string placa; uint32_t t = 0; std::string out; char perr[128];
  void pinMode(int, int) override {}
  void digitalWrite(int, int) override {}
  int digitalRead(int) override { return 0; }
  int analogRead(int) override { return 0; }
  void analogWrite(int, int) override {}
  uint32_t millis() override { return t; }
  uint32_t micros() override { return t * 1000u; }
  void delayMs(uint32_t ms) override { t += ms; }
  void delayUs(uint32_t us) override { t += us / 1000 + 1; }
  void write(const char* s, size_t n) override { out.append(s, n); }
  const char* pinError(int pin, bool output) override {
    std::set<int> no; int max = 39;
    if (placa == "c6") { max = 30; no = {6, 7, 14, 15, 21, 22, 12, 13, 24, 25, 26, 27, 28, 29, 30}; }
    else { for (int p = 6; p <= 11; p++) no.insert(p); }
    if (placa == "e32") for (int p : {13, 14, 12, 15, 2, 21, 25, 32, 39, 33, 36, 5, 18, 19, 23}) no.insert(p);
    if (pin < 0 || pin > max) { snprintf(perr, sizeof perr, "el pin %d no existe", pin); return perr; }
    if (no.count(pin)) { snprintf(perr, sizeof perr, "el pin %d esta ocupado en la %s", pin, placa.c_str()); return perr; }
    if (placa != "c6" && output && pin >= 34) { snprintf(perr, sizeof perr, "el pin %d solo es entrada", pin); return perr; }
    return nullptr;
  }
  double native(int fn, const double* a, int argc) override {
    (void)fn;
    return argc > 1 ? a[1] : 1;   // generadores: devuelven la frecuencia pedida
  }
  double dutyTable(int, int, int, const uint32_t*, int) override { return 1; }
  double startPattern(const int*, int, const uint8_t*, int, double hz) override { return hz; }
};

int main(int argc, char** argv) {
  if (argc < 3) { fprintf(stderr, "uso: prueba_minic placa archivo\n"); return 2; }
  std::ifstream f(argv[2], std::ios::binary); std::stringstream ss; ss << f.rdbuf(); std::string src = ss.str();
  HalPC hal; hal.placa = argv[1];
  Interpreter in(hal);
  if (!in.load(src.data(), src.size())) { printf("ERROR al analizar %s: %s\n", argv[2], in.error().c_str()); return 1; }
  RunResult r = in.start();
  for (int i = 0; i < 3 && r == RUN_OK; i++) r = in.loopOnce();
  if (r == RUN_ERROR) { printf("ERROR al ejecutar %s: %s\n", argv[2], in.error().c_str()); return 1; }
  printf("OK %s (%s, %zu bytes de programa)\n%s", argv[2], hal.placa.c_str(), in.programBytes(), hal.out.c_str());
  return 0;
}
