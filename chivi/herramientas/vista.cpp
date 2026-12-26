// Saca a PNG (via PPM) las pantallas de Chivi para revisarlas sin placa.
// g++ -std=c++17 -I chivi/firmware/Chivi chivi/herramientas/vista.cpp -o vista && ./vista salida/
#include "interfaz.h"
#include <cstdio>
#include <string>
#include <vector>
using namespace chivi;

static std::vector<uint8_t> raster(const Pantalla& p) {
  std::vector<uint8_t> rgb(SW * SH * 3);
  uint8_t buf[SW * 20];
  for (int y0 = 0; y0 < SH; y0 += 20) {
    p.pinta(buf, y0, 20);
    for (int i = 0; i < SW * 20; i++) {
      const uint8_t* c = PALETA[buf[i]];
      size_t o = ((size_t)y0 * SW + i) * 3;
      rgb[o] = c[0]; rgb[o + 1] = c[1]; rgb[o + 2] = c[2];
    }
  }
  return rgb;
}

static void guarda(const std::string& dir, const char* nombre, Interfaz& ui) {
  Pantalla p;
  ui.construye(p);
  auto rgb = raster(p);
  std::string f = dir + "/" + nombre + ".ppm";
  FILE* o = fopen(f.c_str(), "wb");
  fprintf(o, "P6 %d %d 255\n", SW, SH);
  fwrite(rgb.data(), 1, rgb.size(), o);
  fclose(o);
}

static Interfaz base(uint8_t etapa, uint8_t forma = 0) {
  Interfaz ui;
  nuevo(ui.e, 15 * 60 + 42, 1, 12345, 1);
  ui.e.etapa = etapa; ui.e.forma = forma; ui.e.hambre = 3; ui.e.feliz = 2; ui.e.disciplina = 50;
  ui.e.peso = PESO_BASE[etapa < 5 ? etapa : 4]; ui.e.edadMin = 3 * 1440 + 100;
  ui.modo = M_PRINCIPAL; ui.petX = 12;
  ui.tick(1000);
  return ui;
}

int main(int argc, char** argv) {
  std::string d = argc > 1 ? argv[1] : ".";
  { Interfaz ui; ui.empieza(false, true, 77); ui.tick(10); guarda(d, "01_hola_hora", ui); }
  { Interfaz ui; ui.empieza(true, false, 77); ui.tick(10); guarda(d, "02_calibrar", ui); }
  { Interfaz ui = base(HUEVO); ui.e.etapaMin = 1; ui.tick(1500); guarda(d, "03_huevo", ui); }
  { Interfaz ui = base(HUEVO); ui.e.etapaMin = 2; ui.cadaMinuto(); ui.tick(ui.ahora + 1300); guarda(d, "04_nace", ui); }
  { Interfaz ui = base(BEBE); ui.e.hambre = 0; ui.e.llamada = LL_HAMBRE; ui.tick(1500); guarda(d, "05_bebe_hambre", ui); }
  { Interfaz ui = base(BEBE); ui.toque(ID_COMER); guarda(d, "06_menu_comer", ui); }
  { Interfaz ui = base(NINO); ui.e.hambre = 2; ui.toque(ID_COMER); ui.toque(ID_LCD_IZQ); ui.tick(ui.ahora + 900); guarda(d, "07_comiendo", ui); }
  { Interfaz ui = base(NINO); ui.e.cacas = 2; ui.e.enfermo = 1; ui.e.llamada = LL_ENFERMO; ui.tick(2000); guarda(d, "08_nino_cacas_malito", ui); }
  { Interfaz ui = base(JOVEN); ui.e.dormido = 1; ui.e.luz = 1; ui.e.llamada = LL_LUZ; ui.tick(2500); guarda(d, "09_joven_duerme_luz", ui); }
  { Interfaz ui = base(JOVEN); ui.e.dormido = 1; ui.e.luz = 0; ui.tick(2500); guarda(d, "10_joven_duerme_oscuro", ui); }
  { Interfaz ui = base(ADULTO, 0); ui.tick(3000); guarda(d, "11_adulto_estrella", ui); }
  { Interfaz ui = base(ADULTO, 1); ui.e.cacas = 4; ui.tick(3500); guarda(d, "12_adulto_gordi_cacas", ui); }
  { Interfaz ui = base(ADULTO, 0); ui.toque(ID_ESTADO); guarda(d, "13_estado_edad", ui); ui.toque(ID_LCD_DER); guarda(d, "14_estado_hambre", ui); ui.toque(ID_LCD_DER); ui.toque(ID_LCD_DER); guarda(d, "15_estado_disciplina", ui); }
  { Interfaz ui = base(ADULTO, 0); ui.toque(ID_JUGAR); guarda(d, "16_juego", ui); ui.toque(ID_LCD_IZQ); ui.eleccion = -1; ui.salto = -1; guarda(d, "17_juego_bien", ui); }
  { Interfaz ui = base(JOVEN); ui.e.cacas = 3; ui.toque(ID_BANO); ui.tick(ui.ahora + 700); guarda(d, "18_limpiando", ui); }
  { Interfaz ui = base(ADULTO, 1); ui.e.enfermo = 1; ui.e.dosis = 2; ui.toque(ID_MEDICINA); ui.tick(ui.ahora + 900); guarda(d, "19_medicina", ui); }
  { Interfaz ui = base(CIELO); ui.modo = M_CIELO; ui.dice("SE FUE AL CIELO ♥"); ui.tick(1500); guarda(d, "20_cielo", ui); }
  { Interfaz ui = base(NINO); ui.e.llamada = LL_CAPRICHO; ui.toque(ID_RINE); ui.tick(ui.ahora + 500); guarda(d, "21_rine", ui); }
  { Interfaz ui = base(ADULTO, 0); ui.toque(ID_AJUSTES); guarda(d, "22_ajustes", ui); }
  return 0;
}
