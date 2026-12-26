// =====================================================================
//  Chivi: las reglas del Tamagotchi (portables: sin nada de Arduino).
//  Todo avanza de minuto en minuto con minuto(); el tiempo con la placa
//  apagada no cuenta (Chivi se queda "en pausa").
// =====================================================================
#pragma once
#include <stdint.h>
#include <string.h>

namespace chivi {

enum Etapa : uint8_t { HUEVO, BEBE, NINO, JOVEN, ADULTO, CIELO };
enum Llamada : uint8_t { LL_NADA, LL_HAMBRE, LL_FELIZ, LL_LUZ, LL_ENFERMO, LL_CAPRICHO };

// sucesos de minuto() (para sonidos y avisos)
enum : uint16_t {
  EV_NACE = 1, EV_CRECE = 2, EV_CACA = 4, EV_ENFERMA = 8, EV_LLAMA = 16,
  EV_DUERME = 32, EV_DESPIERTA = 64, EV_SEVA = 128, EV_ERROR = 256,
};

// resultados de las acciones
enum Res : uint8_t {
  RS_OK, RS_NADA, RS_DORMIDO, RS_LLENO, RS_NO_QUIERE, RS_ENFERMO, RS_LIMPIO, RS_CURADO,
  RS_OTRA_DOSIS, RS_NO_HACE_FALTA, RS_BIEN_HECHO, RS_INJUSTO, RS_GANA, RS_PIERDE,
};

static const uint32_t MAGIA = 0x31564843;   // "CHV1"

struct Estado {
  uint32_t magia;
  uint8_t etapa, forma;                 // forma del adulto: 0 Chivi Estrella, 1 Chivi Gordi
  uint8_t hambre, feliz;                // 0..4 corazones
  uint8_t disciplina;                   // 0..100
  uint8_t cacas, enfermo, dosis;        // dosis que faltan
  uint8_t dormido, luz;
  uint8_t llamada, llamadaMin;
  uint8_t errores, chuches;             // fallos de cuidado; chuches seguidas
  uint8_t sonido, pad;
  uint16_t peso;
  uint16_t reloj;                       // minuto del dia (0..1439)
  uint16_t generacion;
  uint16_t tHambre, tFeliz, tCaca;      // minutos hasta la proxima bajada / caca
  uint16_t ceroMin, enfermoMin, calmaMin;
  uint32_t edadMin, etapaMin;
  uint32_t semilla;
};

// ---- ritmos de cada etapa (minutos) ----
//                                HUEVO BEBE NINO JOVEN ADULTO
static const uint16_t T_HAMBRE[] = {0, 6, 40, 50, 60};
static const uint16_t T_FELIZ[] = {0, 8, 45, 55, 65};
static const uint16_t T_CACA[] = {0, 25, 120, 150, 180};
static const uint16_t PESO_BASE[] = {0, 5, 10, 20, 30};
static const uint32_t DURA[] = {3, 60, 1440, 2880, 0};          // minutos en la etapa (0 = siempre)
static const uint16_t DUERME[] = {0, 0, 20 * 60, 21 * 60, 22 * 60};
static const uint16_t DESPIERTA[] = {0, 0, 9 * 60, 9 * 60, 8 * 60};
static const uint16_t LLAMADA_MAX = 15;    // minutos para atender una llamada
static const uint16_t SE_VA_CERO = 18 * 60;     // hambre o felicidad a 0 tanto tiempo (despierto)
static const uint16_t SE_VA_ENFERMO = 16 * 60;  // enfermo sin curar tanto tiempo

static inline int rnd(Estado& e, int n) {   // xorshift: igual en la placa y en el PC
  uint32_t x = e.semilla ? e.semilla : 0x9E3779B9u;
  x ^= x << 13;
  x ^= x >> 17;
  x ^= x << 5;
  e.semilla = x;
  return n > 0 ? (int)(x % (uint32_t)n) : 0;
}

static inline bool vivo(const Estado& e) { return e.etapa >= BEBE && e.etapa <= ADULTO; }

static void nuevo(Estado& e, uint16_t reloj, uint16_t generacion, uint32_t semilla, uint8_t sonido) {
  memset(&e, 0, sizeof e);
  e.magia = MAGIA;
  e.etapa = HUEVO;
  e.luz = 1;
  e.reloj = reloj % 1440;
  e.generacion = generacion;
  e.semilla = semilla | 1u;
  e.sonido = sonido;
}

static bool horaDeDormir(const Estado& e) {
  if (e.etapa < NINO || e.etapa > ADULTO) return false;
  uint16_t a = DUERME[e.etapa], b = DESPIERTA[e.etapa];
  return a > b ? (e.reloj >= a || e.reloj < b) : (e.reloj >= a && e.reloj < b);
}

static void llama(Estado& e, uint8_t motivo, uint16_t& ev) {
  if (e.llamada != LL_NADA) return;
  e.llamada = motivo;
  e.llamadaMin = 0;
  ev |= EV_LLAMA;
}

static void atiende(Estado& e, uint8_t motivo) {
  if (e.llamada == motivo) {
    e.llamada = LL_NADA;
    e.llamadaMin = 0;
  }
}

static void enferma(Estado& e, uint16_t& ev) {
  if (e.enfermo || !vivo(e)) return;
  e.enfermo = 1;
  e.dosis = e.etapa == BEBE ? 1 : 2;
  e.enfermoMin = 0;
  ev |= EV_ENFERMA;
  llama(e, LL_ENFERMO, ev);
}

static void creceA(Estado& e, uint8_t etapa, uint16_t& ev) {
  e.etapa = etapa;
  e.etapaMin = 0;
  if (etapa == ADULTO) e.forma = (e.errores <= 3 && e.disciplina >= 50) ? 0 : 1;
  uint16_t base = PESO_BASE[etapa] + (etapa == ADULTO && e.forma == 1 ? 10 : 0);
  if (e.peso < base) e.peso = base;
  e.tHambre = T_HAMBRE[etapa];
  e.tFeliz = T_FELIZ[etapa];
  if (e.tCaca == 0 || e.tCaca > T_CACA[etapa]) e.tCaca = T_CACA[etapa];
  ev |= EV_CRECE;
}

// Un minuto de la vida de Chivi
static uint16_t minuto(Estado& e) {
  uint16_t ev = 0;
  e.reloj = (uint16_t)((e.reloj + 1) % 1440);
  if (e.etapa == CIELO) return ev;
  if (e.etapa == HUEVO) {
    if (++e.etapaMin >= DURA[HUEVO]) {
      creceA(e, BEBE, ev);
      ev = (uint16_t)((ev & ~EV_CRECE) | EV_NACE);
      e.hambre = 1;
      e.feliz = 1;
      e.peso = PESO_BASE[BEBE];
    }
    return ev;
  }
  e.edadMin++;
  e.etapaMin++;

  // dormir y despertar
  bool hora = horaDeDormir(e);
  if (!e.dormido && hora) {
    e.dormido = 1;
    ev |= EV_DUERME;
    if (e.llamada == LL_HAMBRE || e.llamada == LL_FELIZ || e.llamada == LL_CAPRICHO) atiende(e, e.llamada);
    if (e.luz) llama(e, LL_LUZ, ev);
  } else if (e.dormido && !hora) {
    e.dormido = 0;
    e.luz = 1;
    atiende(e, LL_LUZ);
    ev |= EV_DESPIERTA;
  }

  // crecer (nunca mientras duerme)
  if (!e.dormido && DURA[e.etapa] && e.etapaMin >= DURA[e.etapa]) creceA(e, (uint8_t)(e.etapa + 1), ev);

  if (!e.dormido) {
    if (e.tHambre == 0 || --e.tHambre == 0) {
      if (e.hambre) e.hambre--;
      e.tHambre = T_HAMBRE[e.etapa];
    }
    if (e.tFeliz == 0 || --e.tFeliz == 0) {
      if (e.feliz) e.feliz--;
      e.tFeliz = T_FELIZ[e.etapa];
    }
    if (e.tCaca == 0 || --e.tCaca == 0) {
      if (e.cacas < 4) {
        e.cacas++;
        ev |= EV_CACA;
      }
      if (e.cacas >= 3 && rnd(e, 2) == 0) enferma(e, ev);
      e.tCaca = T_CACA[e.etapa];
    }
    if (e.cacas >= 4) enferma(e, ev);

    // se porta mal: llama sin necesitar nada (hay que reganarle)
    if (e.llamada == LL_NADA && e.calmaMin == 0 && e.etapa >= NINO && e.hambre && e.feliz && !e.enfermo &&
        rnd(e, 150) == 0)
      llama(e, LL_CAPRICHO, ev);

    // llamadas por hambre o tristeza
    if (e.llamada == LL_NADA && e.calmaMin == 0) {
      if (e.hambre == 0) llama(e, LL_HAMBRE, ev);
      else if (e.feliz == 0) llama(e, LL_FELIZ, ev);
    }

    // descuidado demasiado tiempo: se va al cielo de los gatos
    e.ceroMin = (e.hambre == 0 || e.feliz == 0) ? (uint16_t)(e.ceroMin + 1) : 0;
  }
  if (e.enfermo) e.enfermoMin++;
  if (e.ceroMin >= SE_VA_CERO || e.enfermoMin >= SE_VA_ENFERMO) {
    e.etapa = CIELO;
    e.llamada = LL_NADA;
    e.dormido = 0;
    ev |= EV_SEVA;
    return ev;
  }

  // llamada sin atender: cuenta como fallo de cuidado (el capricho no)
  if (e.llamada != LL_NADA && ++e.llamadaMin >= LLAMADA_MAX) {
    if (e.llamada != LL_CAPRICHO) {
      if (e.errores < 255) e.errores++;
      ev |= EV_ERROR;
    }
    e.llamada = LL_NADA;
    e.llamadaMin = 0;
    e.calmaMin = 60;   // durante una hora no vuelve a llamar por lo mismo
  }
  if (e.calmaMin) e.calmaMin--;
  return ev;
}

// ---------------- acciones ----------------
static uint8_t comer(Estado& e, bool chuche) {
  if (!vivo(e)) return RS_NADA;
  if (e.dormido) return RS_DORMIDO;
  if (!chuche && e.llamada == LL_CAPRICHO) return RS_NO_QUIERE;
  uint16_t ev = 0;
  if (!chuche) {
    if (e.hambre >= 4) return RS_LLENO;
    e.hambre++;
    e.peso++;
    e.chuches = 0;
    atiende(e, LL_HAMBRE);
  } else {
    if (e.enfermo) return RS_NO_QUIERE;
    if (e.feliz < 4) e.feliz++;
    e.peso = (uint16_t)(e.peso + 2);
    if (++e.chuches >= 3 && rnd(e, 3) == 0) enferma(e, ev);
    atiende(e, LL_FELIZ);
  }
  if (e.peso >= 99) {   // demasiado gordito: se pone malo (y no engorda mas)
    e.peso = 99;
    enferma(e, ev);
  }
  return RS_OK;
}

static uint8_t puedeJugar(const Estado& e) {
  if (!vivo(e)) return RS_NADA;
  if (e.dormido) return RS_DORMIDO;
  if (e.enfermo) return RS_ENFERMO;
  return RS_OK;
}

static uint8_t finJuego(Estado& e, int aciertos) {
  uint16_t base = PESO_BASE[e.etapa] + (e.etapa == ADULTO && e.forma == 1 ? 10 : 0);
  if (e.peso > base) e.peso--;
  if (aciertos >= 3) {
    if (e.feliz < 4) e.feliz++;
    atiende(e, LL_FELIZ);
    return RS_GANA;
  }
  return RS_PIERDE;
}

static uint8_t limpiar(Estado& e) {
  if (!vivo(e)) return RS_NADA;
  if (e.cacas == 0) return RS_LIMPIO;
  e.cacas = 0;
  return RS_OK;
}

static uint8_t medicina(Estado& e) {
  if (!vivo(e)) return RS_NADA;
  if (!e.enfermo) return RS_NO_HACE_FALTA;
  if (e.dosis > 1) {
    e.dosis--;
    return RS_OTRA_DOSIS;
  }
  e.dosis = 0;
  e.enfermo = 0;
  e.enfermoMin = 0;
  atiende(e, LL_ENFERMO);
  return RS_CURADO;
}

static uint8_t reganar(Estado& e) {
  if (!vivo(e)) return RS_NADA;
  if (e.dormido) return RS_DORMIDO;
  if (e.llamada == LL_CAPRICHO) {
    e.disciplina = (uint8_t)(e.disciplina + 25 > 100 ? 100 : e.disciplina + 25);
    atiende(e, LL_CAPRICHO);
    e.calmaMin = 30;
    return RS_BIEN_HECHO;
  }
  if (e.feliz) e.feliz--;
  return RS_INJUSTO;
}

static uint8_t cambiaLuz(Estado& e) {
  e.luz = !e.luz;
  if (!e.luz) atiende(e, LL_LUZ);
  return RS_OK;
}

static int dias(const Estado& e) { return (int)(e.edadMin / 1440); }

}  // namespace chivi
