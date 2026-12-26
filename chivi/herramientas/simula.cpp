// Simula la vida de Chivi con distintos cuidados (sin placa) para revisar las reglas.
#include "juego.h"
#include <cstdio>
using namespace chivi;

struct Cuidador { const char* nombre; int desde, hasta; int retraso; bool juegaBien; int desde2 = 0, hasta2 = 0; };

static void vive(const Cuidador& c, int diasMax) {
  Estado e;
  nuevo(e, 10 * 60, 1, 4242, 1);
  int espera = 0, comidas = 0, juegos = 0, curas = 0, rinas = 0, limpiezas = 0, luces = 0;
  uint32_t m;
  int etapaVista[6] = {0};
  for (m = 0; m < (uint32_t)diasMax * 1440; m++) {
    uint16_t ev = minuto(e);
    if (!etapaVista[e.etapa]) { etapaVista[e.etapa] = 1; printf("   min %6u (dia %d %02d:%02d): etapa %d%s\n", m, m / 1440, e.reloj / 60, e.reloj % 60, e.etapa, e.etapa == ADULTO ? (e.forma ? " gordi" : " estrella") : ""); }
    if (ev & EV_SEVA) { printf("   se fue al cielo en el minuto %u (dia %d): hambre %d feliz %d enfermo %d errores %d\n", m, m / 1440, e.hambre, e.feliz, e.enfermo, e.errores); break; }
    bool despierto = (e.reloj >= c.desde && e.reloj < c.hasta) || (c.desde2 && e.reloj >= c.desde2 && e.reloj < c.hasta2);
    if (!despierto || !vivo(e)) continue;
    if (e.llamada == LL_NADA && e.cacas == 0 && !e.enfermo) { espera = 0; continue; }
    if (++espera < c.retraso) continue;
    espera = 0;
    switch (e.llamada) {
      case LL_HAMBRE: while (comer(e, false) == RS_OK) comidas++; break;
      case LL_FELIZ: finJuego(e, c.juegaBien ? 4 : 1); juegos++; if (!c.juegaBien) comer(e, true); break;
      case LL_LUZ: cambiaLuz(e); luces++; break;
      case LL_ENFERMO: while (medicina(e) == RS_OTRA_DOSIS) {} curas++; break;
      case LL_CAPRICHO: reganar(e); rinas++; break;
    }
    if (e.cacas) { limpiar(e); limpiezas++; }
    if (e.enfermo) { while (medicina(e) == RS_OTRA_DOSIS) {} curas++; }
  }
  printf("%-22s -> etapa %d%s, %d dias, peso %d, disciplina %d, errores %d | comidas %d juegos %d curas %d riñas %d limpiezas %d luces %d\n",
         c.nombre, e.etapa, e.etapa == ADULTO ? (e.forma ? " (gordi)" : " (estrella)") : "", dias(e), e.peso, e.disciplina, e.errores,
         comidas, juegos, curas, rinas, limpiezas, luces);
}

int main() {
  Cuidador cs[] = {
    {"muy bien (siempre)", 0, 1440, 1, true},
    {"bien (8:00-23:00)", 8 * 60, 23 * 60, 3, true},
    {"regular (9-21, tarde)", 9 * 60, 21 * 60, 12, false},
    {"trabaja (7-9 y 18-23)", 7 * 60, 9 * 60, 2, true, 18 * 60, 23 * 60},
    {"abandono", 0, 0, 1, true},
  };
  for (auto& c : cs) { printf("== %s\n", c.nombre); vive(c, 8); }
}
