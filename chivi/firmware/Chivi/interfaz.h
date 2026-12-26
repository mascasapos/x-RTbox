// =====================================================================
//  Chivi: lo que se ve y lo que pasa al tocar (portable).
//  La placa llama a tick(ms) a menudo, a cadaMinuto() cada minuto y a
//  toque(id) al tocar; cuando "sucio" esta a true, construye(pantalla)
//  y la dibuja. En el PC (herramientas/vista.cpp) se hace lo mismo.
// =====================================================================
#pragma once
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include "juego.h"
#include "graficos.h"

namespace chivi {

enum Modo : uint8_t { M_PRINCIPAL, M_COMER, M_ESTADO, M_JUEGO, M_ANIM, M_AJUSTES, M_CALIBRA, M_CIELO };
enum Anim : uint8_t { A_NADA, A_COMIDA, A_CHUCHE, A_NO, A_LIMPIA, A_MEDICINA, A_RINE, A_FELIZ, A_TRISTE, A_NACE };
enum Son : uint8_t { SN_NADA, SN_TOQUE, SN_LLAMADA, SN_FELIZ, SN_TRISTE, SN_COMER, SN_NACE, SN_SEVA, SN_NO };
enum Id : int8_t {
  ID_COMER = 1, ID_LUZ, ID_JUGAR, ID_MEDICINA, ID_BANO, ID_ESTADO, ID_RINE, ID_ATENCION,
  ID_LCD_IZQ, ID_LCD_DER, ID_AJUSTES, ID_H_MENOS, ID_H_MAS, ID_M_MENOS, ID_M_MAS,
  ID_SONIDO, ID_NUEVO, ID_CALIBRAR, ID_VOLVER,
};

// Calibracion del tactil: la misma que guarda el maestro X-RTbox (se comparte en la memoria de la placa)
struct TCal { float ax, bx, ay, by; uint8_t swap, flip, ok, pad; };

// donde va cada cosa en la pantalla (240x320, vertical)
static const int Y_ARRIBA = 2, Y_LCD = 62, Y_INFO = 226, Y_ABAJO = 266;
static const int CAL_PX[3][2] = {{30, 30}, {SW - 30, 30}, {30, SH - 30}};

static const char* nombreDe(const Estado& e) {
  switch (e.etapa) {
    case HUEVO: return "UN HUEVO...";
    case BEBE: return "CHIVI BEBÉ";
    case NINO: return "CHIVI PEQUE";
    case JOVEN: return "CHIVI JOVEN";
    case ADULTO: return e.forma == 0 ? "CHIVI ESTRELLA" : "CHIVI GORDI";
    default: return "EN EL CIELO ♥";
  }
}

static const char* motivoDe(uint8_t ll) {
  switch (ll) {
    case LL_HAMBRE: return "TIENE HAMBRE";
    case LL_FELIZ: return "QUIERE MIMOS";
    case LL_LUZ: return "APAGA LA LUZ";
    case LL_ENFERMO: return "ESTÁ MALITO";
    case LL_CAPRICHO: return "SE PORTA MAL";
    default: return "TODO BIEN";
  }
}

// dibujo de Chivi segun etapa y forma: 0 quieto A, 1 quieto B, 2 feliz, 3 duerme
static const Sprite& spriteDe(const Estado& e, int cual) {
  static const Sprite* const T[5][4] = {
    {&S_HUEVO, &S_HUEVO, &S_HUEVO, &S_HUEVO},
    {&S_BEBE_A, &S_BEBE_B, &S_BEBE_FELIZ, &S_BEBE_DUERME},
    {&S_NINO_A, &S_NINO_B, &S_NINO_FELIZ, &S_NINO_DUERME},
    {&S_JOVEN_A, &S_JOVEN_B, &S_JOVEN_FELIZ, &S_JOVEN_DUERME},
    {&S_ADULTO_A, &S_ADULTO_B, &S_ADULTO_FELIZ, &S_ADULTO_DUERME},
  };
  static const Sprite* const G[4] = {&S_GORDI_A, &S_GORDI_B, &S_GORDI_FELIZ, &S_GORDI_DUERME};
  if (e.etapa == ADULTO && e.forma == 1) return *G[cual & 3];
  if (e.etapa > ADULTO) return S_ANGEL;
  return *T[e.etapa][cual & 3];
}

struct Interfaz {
  Estado e;
  uint8_t modo = M_PRINCIPAL;
  uint8_t anim = A_NADA;
  uint32_t animT0 = 0;
  uint8_t cacasAntes = 0;
  uint8_t pagina = 0;
  // juego de izquierda o derecha
  uint8_t ronda = 0, aciertos = 0, fase = 0;
  int8_t eleccion = 0, salto = 0;
  uint32_t faseT0 = 0;
  // ajustes y calibracion
  bool primeraVez = false, pideCalibrar = false;
  uint32_t nuevoT = 0;
  int calPaso = 0;
  int calRaw[3][2];
  TCal cal = {0, 0, 0, 0, 0, 0, 0, 0};
  bool calNueva = false;
  char calMsg[32] = "";
  // Chivi se mueve
  int petX = 14;
  int8_t dir = 1;
  uint32_t uiSem = 0x1234567u;
  uint32_t frame = 0, ultimoFrame = 0;
  // mensajes, sonido y avisos para la placa
  char msg[40] = "";
  uint32_t msgHasta = 0;
  uint8_t sonido = SN_NADA;
  uint8_t pulsado = 0;
  uint32_t pulsadoHasta = 0;
  bool sucio = true, guardar = false;
  uint32_t ahora = 0;

  int urnd(int n) {
    uiSem ^= uiSem << 13;
    uiSem ^= uiSem >> 17;
    uiSem ^= uiSem << 5;
    return n > 0 ? (int)(uiSem % (uint32_t)n) : 0;
  }
  void dice(const char* s, uint32_t ms = 3500) {
    strncpy(msg, s, sizeof msg - 1);
    msg[sizeof msg - 1] = 0;
    msgHasta = ahora + ms;
    sucio = true;
  }
  void suena(uint8_t s) {
    if (e.sonido && s > sonido) sonido = s;
  }

  // arranque: con o sin un Chivi guardado, con o sin el tactil calibrado
  void empieza(bool hayEstado, bool calibrado, uint32_t semilla) {
    uiSem = semilla | 1u;
    if (!hayEstado) {
      nuevo(e, 12 * 60, 1, semilla, 1);
      primeraVez = true;
      modo = M_AJUSTES;
    } else {
      modo = e.etapa == CIELO ? M_CIELO : M_PRINCIPAL;
    }
    if (!calibrado) {
      pideCalibrar = modo == M_AJUSTES;
      empiezaCalibrar();
    }
    sucio = true;
  }

  void empiezaCalibrar() {
    modo = M_CALIBRA;
    calPaso = 0;
    snprintf(calMsg, sizeof calMsg, "TOCA EL CENTRO");
    sucio = true;
  }

  // toque en bruto (0..4095) durante la calibracion; mismas cuentas que el maestro X-RTbox
  void calToque(int rx, int ry, bool flip) {
    calRaw[calPaso][0] = rx;
    calRaw[calPaso][1] = ry;
    suena(SN_TOQUE);
    sucio = true;
    if (++calPaso < 3) return;
    calPaso = 0;
    int dx = calRaw[1][0] - calRaw[0][0], dy = calRaw[1][1] - calRaw[0][1];
    TCal c;
    memset(&c, 0, sizeof c);
    c.swap = abs(dy) > abs(dx);
    float s0 = (float)calRaw[0][c.swap ? 1 : 0], s1 = (float)calRaw[1][c.swap ? 1 : 0];
    float o0 = (float)calRaw[0][c.swap ? 0 : 1], o2 = (float)calRaw[2][c.swap ? 0 : 1];
    float d1 = s1 - s0, d2 = o2 - o0;
    if (fabsf(d1) < 300 || fabsf(d2) < 300) {
      snprintf(calMsg, sizeof calMsg, "NO HA IDO BIEN: OTRA VEZ");
      suena(SN_NO);
      return;
    }
    c.ax = (SW - 60) / d1;
    c.bx = 30 - c.ax * s0;
    c.ay = (SH - 60) / d2;
    c.by = 30 - c.ay * o0;
    c.flip = flip;
    c.ok = 1;
    cal = c;
    calNueva = true;
    modo = pideCalibrar || primeraVez ? M_AJUSTES : (e.etapa == CIELO ? M_CIELO : M_PRINCIPAL);
    pideCalibrar = false;
    dice("TÁCTIL CALIBRADO");
    suena(SN_FELIZ);
  }

  void empiezaAnim(uint8_t a) {
    anim = a;
    animT0 = ahora;
    modo = M_ANIM;
    sucio = true;
  }
  uint32_t duraAnim(uint8_t a) const {
    switch (a) {
      case A_COMIDA: case A_CHUCHE: return 2400;
      case A_LIMPIA: return 1500;
      case A_MEDICINA: return 1500;
      case A_NACE: return 2400;
      default: return 1600;
    }
  }

  // ---- cada minuto ----
  void cadaMinuto() {
    uint16_t ev = minuto(e);
    guardar = true;
    sucio = true;
    if (ev & EV_NACE) {
      empiezaAnim(A_NACE);
      dice("¡HA NACIDO CHIVI!");
      suena(SN_NACE);
    }
    if (ev & EV_CRECE) {
      dice("¡CHIVI HA CRECIDO!");
      suena(SN_FELIZ);
    }
    if (ev & EV_CACA) dice("HA HECHO CACA");
    if (ev & EV_DUERME) dice("BUENAS NOCHES");
    if (ev & EV_DESPIERTA) dice("¡BUENOS DÍAS!");
    if (ev & EV_LLAMA) {
      dice(motivoDe(e.llamada), 5000);
      suena(SN_LLAMADA);
    }
    if (ev & EV_SEVA) {
      modo = M_CIELO;
      dice("SE FUE AL CIELO ♥", 8000);
      suena(SN_SEVA);
    }
  }

  bool atencion() const { return e.llamada != LL_NADA && e.etapa != CIELO; }

  // ---- toques ----
  void toque(int id) {
    if (id < 0) return;
    sucio = true;
    if (modo == M_CALIBRA) return;
    if (modo == M_AJUSTES) {
      toqueAjustes(id);
      return;
    }
    if (id == ID_AJUSTES) {
      suena(SN_TOQUE);
      modo = M_AJUSTES;
      nuevoT = 0;
      return;
    }
    if (modo == M_CIELO) {
      if (id == ID_LCD_IZQ || id == ID_LCD_DER) {
        if (nuevoT && ahora - nuevoT < 4000) {
          uint16_t gen = (uint16_t)(e.generacion + 1);
          nuevo(e, e.reloj, gen, e.semilla, e.sonido);
          modo = M_PRINCIPAL;
          nuevoT = 0;
          guardar = true;
          dice("¡UN HUEVO NUEVO!");
          suena(SN_FELIZ);
        } else {
          nuevoT = ahora;
          dice("TOCA OTRA VEZ: HUEVO");
          suena(SN_TOQUE);
        }
      }
      return;
    }
    if (modo == M_ANIM) return;   // espera a que acabe
    if (modo == M_JUEGO) {
      toqueJuego(id);
      return;
    }
    if (id >= ID_COMER && id <= ID_ATENCION) {
      pulsado = (uint8_t)id;
      pulsadoHasta = ahora + 250;
    }
    if (modo == M_COMER) {
      if (id == ID_LCD_IZQ || id == ID_LCD_DER) {
        bool chuche = id == ID_LCD_DER;
        uint8_t r = comer(e, chuche);
        guardar = true;
        if (r == RS_OK) {
          empiezaAnim(chuche ? A_CHUCHE : A_COMIDA);
          suena(SN_COMER);
        } else {
          modo = M_PRINCIPAL;
          resultado(r);
        }
        return;
      }
      modo = M_PRINCIPAL;   // otro icono: se sale del menu y se hace lo suyo
    }
    if (modo == M_ESTADO) {
      if (id == ID_ESTADO || id == ID_LCD_IZQ || id == ID_LCD_DER) {
        suena(SN_TOQUE);
        if (++pagina >= 4) modo = M_PRINCIPAL;
        return;
      }
      modo = M_PRINCIPAL;
    }
    if (id == ID_LCD_IZQ || id == ID_LCD_DER) return;
    if (id == ID_ATENCION) {
      suena(SN_TOQUE);
      dice(e.etapa == HUEVO ? "AÚN ES UN HUEVO" : (atencion() ? motivoDe(e.llamada) : "TODO BIEN ♥"));
      return;
    }
    if (id == ID_LUZ) {
      cambiaLuz(e);
      guardar = true;
      suena(SN_TOQUE);
      dice(e.luz ? "LUZ ENCENDIDA" : "LUZ APAGADA");
      return;
    }
    if (id == ID_ESTADO && e.etapa != HUEVO) {
      suena(SN_TOQUE);
      modo = M_ESTADO;
      pagina = 0;
      return;
    }
    if (e.etapa == HUEVO) {
      suena(SN_NO);
      dice("AÚN ES UN HUEVO");
      return;
    }
    uint8_t r;
    switch (id) {
      case ID_COMER:
        if (e.dormido) { resultado(RS_DORMIDO); return; }
        suena(SN_TOQUE);
        modo = M_COMER;
        return;
      case ID_JUGAR:
        r = puedeJugar(e);
        if (r != RS_OK) { resultado(r); return; }
        suena(SN_TOQUE);
        modo = M_JUEGO;
        ronda = 1;
        aciertos = 0;
        fase = 0;
        return;
      case ID_MEDICINA:
        r = medicina(e);
        guardar = true;
        if (r == RS_NO_HACE_FALTA) { resultado(r); return; }
        empiezaAnim(A_MEDICINA);
        resultado(r);
        return;
      case ID_BANO:
        cacasAntes = e.cacas;
        r = limpiar(e);
        guardar = true;
        if (r != RS_OK) { resultado(r); return; }
        empiezaAnim(A_LIMPIA);
        suena(SN_TOQUE);
        dice("¡QUÉ LIMPIO!");
        return;
      case ID_RINE:
        r = reganar(e);
        guardar = true;
        if (r == RS_DORMIDO) { resultado(r); return; }
        empiezaAnim(A_RINE);
        resultado(r);
        return;
      default:
        return;
    }
  }

  void resultado(uint8_t r) {
    switch (r) {
      case RS_DORMIDO: dice("ESTÁ DURMIENDO"); suena(SN_NO); break;
      case RS_LLENO: empiezaAnim(A_NO); dice("NO TIENE HAMBRE"); suena(SN_NO); break;
      case RS_NO_QUIERE:
        empiezaAnim(A_NO);
        dice(e.enfermo ? "ESTÁ MALITO" : "¡NO QUIERE! RÍÑELE");
        suena(SN_NO);
        break;
      case RS_ENFERMO: dice("ESTÁ MALITO"); suena(SN_NO); break;
      case RS_LIMPIO: dice("YA ESTÁ LIMPIO"); suena(SN_NO); break;
      case RS_NO_HACE_FALTA: dice("NO ESTÁ MALITO"); suena(SN_NO); break;
      case RS_OTRA_DOSIS: dice("UNA DOSIS MÁS"); suena(SN_TOQUE); break;
      case RS_CURADO: dice("¡YA ESTÁ CURADO!"); suena(SN_FELIZ); break;
      case RS_BIEN_HECHO: dice("¡SE PORTARÁ BIEN!"); suena(SN_TOQUE); break;
      case RS_INJUSTO: dice("NO HABÍA HECHO NADA"); suena(SN_TRISTE); break;
      default: break;
    }
  }

  void toqueJuego(int id) {
    if (fase != 0) return;
    if (id != ID_LCD_IZQ && id != ID_LCD_DER) {
      if (id >= ID_COMER && id <= ID_ATENCION) {   // otro icono: se deja el juego
        modo = M_PRINCIPAL;
        dice("JUEGO TERMINADO");
      }
      return;
    }
    eleccion = id == ID_LCD_IZQ ? -1 : 1;
    salto = urnd(2) ? 1 : -1;
    if (salto == eleccion) aciertos++;
    suena(salto == eleccion ? SN_FELIZ : SN_NO);
    fase = 1;
    faseT0 = ahora;
  }

  void toqueAjustes(int id) {
    suena(SN_TOQUE);
    switch (id) {
      case ID_H_MENOS: e.reloj = (uint16_t)((e.reloj + 1440 - 60) % 1440); break;
      case ID_H_MAS: e.reloj = (uint16_t)((e.reloj + 60) % 1440); break;
      case ID_M_MENOS: e.reloj = (uint16_t)((e.reloj + 1439) % 1440); break;
      case ID_M_MAS: e.reloj = (uint16_t)((e.reloj + 1) % 1440); break;
      case ID_SONIDO: e.sonido = !e.sonido; break;
      case ID_NUEVO:
        if (nuevoT && ahora - nuevoT < 4000) {
          uint16_t gen = (uint16_t)(e.generacion + 1);
          nuevo(e, e.reloj, gen, e.semilla, e.sonido);
          nuevoT = 0;
          modo = M_PRINCIPAL;
          dice("¡UN HUEVO NUEVO!");
        } else {
          nuevoT = ahora;
        }
        break;
      case ID_CALIBRAR: empiezaCalibrar(); break;
      case ID_VOLVER:
        primeraVez = false;
        modo = e.etapa == CIELO ? M_CIELO : M_PRINCIPAL;
        break;
      default: return;
    }
    guardar = true;
  }

  // ---- el paso del tiempo (animaciones) ----
  void tick(uint32_t ms) {
    ahora = ms;
    uint32_t f = ms / 500;   // dos fotogramas por segundo
    if (f != frame) {
      frame = f;
      sucio = true;
      if (modo == M_PRINCIPAL && vivo(e) && !e.dormido && (f % 2) == 0) {   // pasea
        int w = spriteDe(e, 0).w;
        int r = urnd(5);
        if (r == 0) dir = (int8_t)-dir;
        if (r < 3) petX += dir * 2;
        int maxX = 34 - w;
        if (petX < 1) { petX = 1; dir = 1; }
        if (petX > maxX) { petX = maxX; dir = -1; }
      }
    }
    if (msgHasta && ms >= msgHasta) {
      msgHasta = 0;
      msg[0] = 0;
      sucio = true;
    }
    if (pulsado && ms >= pulsadoHasta) {
      pulsado = 0;
      sucio = true;
    }
    if (modo == M_ANIM && ms - animT0 >= duraAnim(anim)) {
      modo = e.etapa == CIELO ? M_CIELO : M_PRINCIPAL;
      anim = A_NADA;
      sucio = true;
    }
    if (modo == M_JUEGO && fase == 1 && ms - faseT0 >= 1300) {
      if (++ronda > 5) {
        fase = 2;
      } else {
        fase = 0;
      }
      faseT0 = ms;
      sucio = true;
    } else if (modo == M_JUEGO && fase == 2 && ms - faseT0 >= 2200) {
      uint8_t r = finJuego(e, aciertos);
      guardar = true;
      if (r == RS_GANA) {
        empiezaAnim(A_FELIZ);
        dice("¡GANASTE! ♥");
        suena(SN_FELIZ);
      } else {
        empiezaAnim(A_TRISTE);
        dice("OTRA VEZ SERÁ");
        suena(SN_TRISTE);
      }
    }
    if (nuevoT && ms - nuevoT >= 4000) {
      nuevoT = 0;
      sucio = true;
    }
  }

  // ---- dibujo de la matriz ----
  int petY(const Sprite& s) const { return MH - s.h; }

  // cacas: hasta 4, en dos columnas abajo a la derecha (Chivi pasea a su izquierda)
  static void posCaca(int k, int& x, int& y) {
    x = (k & 1) ? 35 : 42;
    y = MH - 5 - (k >> 1) * 6;
  }
  void dibujaCacas(Matriz& m, int n) {
    int x, y;
    for (int k = 0; k < n && k < 4; k++) {
      posCaca(k, x, y);
      dibuja(m, S_CACA_A, x, y);
    }
    if (n > 0 && (frame & 1)) {
      posCaca(n - 1 < 3 ? n - 1 : 3, x, y);
      dibuja(m, S_OLOR, x, y - 3);
    }
  }

  void dibujaPrincipal(Matriz& m) {
    if (e.etapa == HUEVO) {
      const Sprite& s = e.etapaMin >= DURA[HUEVO] - 1 ? S_HUEVO_ROTO : S_HUEVO;
      dibuja(m, s, 18 + ((frame & 1) && e.etapaMin >= 1 ? 1 : 0), MH - s.h - 2);
      return;
    }
    if (e.etapa == CIELO) {
      int y = 4 + ((frame & 1) ? 1 : 0);
      dibuja(m, S_ANGEL, (MW - S_ANGEL.w) / 2, y);
      return;
    }
    int cual = e.dormido ? 3 : (frame & 1);
    const Sprite& s = spriteDe(e, cual);
    int x = e.dormido ? 14 : petX;
    dibuja(m, s, x, petY(s));
    dibujaCacas(m, e.cacas);
    if (e.dormido) dibuja(m, S_ZZZ, x + s.w - 2 > 28 ? 28 : x + s.w - 2, 1 + (frame & 1));
    if (e.enfermo) dibuja(m, S_CALAVERA, x >= 9 ? x - 8 : x + s.w + 1, 2);
  }

  void dibujaAnim(Matriz& m) {
    uint32_t t = ahora - animT0;
    int paso = (int)(t / 400);
    const Sprite& quieto = spriteDe(e, 0);
    int x = petX, y = petY(quieto);
    switch (anim) {
      case A_COMIDA:
      case A_CHUCHE: {
        const Sprite& fs = anim == A_COMIDA ? S_COMIDA : S_CHUCHE;
        x = petX < fs.w + 2 ? fs.w + 2 : petX;
        const Sprite& s = spriteDe(e, (paso & 1) ? 2 : 0);
        dibuja(m, s, x, petY(s));
        int fx = x - fs.w - 1, fy = MH - fs.h;
        dibuja(m, fs, fx, fy);
        int quita = paso * fs.h / 6;   // se lo va comiendo
        for (int j = 0; j < quita && j < fs.h; j++)
          for (int i = 0; i < fs.w; i++) m.pon(fx + i, fy + j, 0);
        dibujaCacas(m, e.cacas);
        break;
      }
      case A_NO:
        dibuja(m, quieto, x, y, (paso & 1) != 0);
        dibuja(m, S_NO, (MW - S_NO.w) / 2, 1);
        dibujaCacas(m, e.cacas);
        break;
      case A_LIMPIA: {
        dibuja(m, quieto, x, y);
        int ox = MW - (int)(t * (MW + 10) / duraAnim(A_LIMPIA));
        for (int k = 0; k < cacasAntes && k < 4; k++) {
          int cx, cy;
          posCaca(k, cx, cy);
          if (cx < ox) dibuja(m, S_CACA_A, cx, cy);
        }
        for (int j = 0; j < MH; j++)
          for (int i = 0; i < S_OLA.w; i++) m.pon(ox + i, j, 0);
        for (int j = 0; j < MH; j += S_OLA.h) dibuja(m, S_OLA, ox, j + 6);
        break;
      }
      case A_MEDICINA: {
        dibuja(m, quieto, x, y);
        int jx = (x - S_JERINGA.w - 1) * paso / 3;
        if (jx < 0) jx = 0;
        if (x - S_JERINGA.w - 1 < 0) jx = x + quieto.w + 1;
        dibuja(m, S_JERINGA, jx, y + 4, x - S_JERINGA.w - 1 < 0);
        dibujaCacas(m, e.cacas);
        break;
      }
      case A_RINE:
        dibuja(m, spriteDe(e, 1), x, petY(spriteDe(e, 1)));
        if (paso & 1) dibuja(m, S_ENFADO, x + quieto.w + 1 > 44 ? x - 4 : x + quieto.w + 1, 3);
        dibujaCacas(m, e.cacas);
        break;
      case A_FELIZ: {
        const Sprite& s = spriteDe(e, 2);
        dibuja(m, s, x, petY(s) - ((paso & 1) ? 2 : 0));
        if (paso & 1) dibuja(m, S_CORAZON, x + s.w + 1 > 36 ? x - 8 : x + s.w + 1, 2);
        dibujaCacas(m, e.cacas);
        break;
      }
      case A_TRISTE:
        dibuja(m, quieto, x, y);
        if (paso & 1) dibuja(m, S_CORAZON_VACIO, x + quieto.w + 1 > 36 ? x - 8 : x + quieto.w + 1, 2);
        dibujaCacas(m, e.cacas);
        break;
      case A_NACE:
        if (paso < 3) {
          dibuja(m, S_HUEVO_ROTO, 18 + (paso & 1), MH - S_HUEVO_ROTO.h - 2);
        } else {
          const Sprite& s = spriteDe(e, 2);
          dibuja(m, s, (MW - s.w) / 2, petY(s));
          dibuja(m, S_CORAZON, (MW - s.w) / 2 + s.w + 2, 2);
        }
        break;
      default:
        dibujaPrincipal(m);
        break;
    }
  }

  void corazones(Matriz& m, int n, int y) {
    for (int k = 0; k < 4; k++) dibuja(m, k < n ? S_CORAZON : S_CORAZON_VACIO, 6 + k * 9, y);
  }

  void dibujaEstado(Matriz& m) {
    char t[24];
    switch (pagina) {
      case 0:
        snprintf(t, sizeof t, "EDAD %dD", dias(e));
        texto35(m, t, 2, 4);
        snprintf(t, sizeof t, "PESO %dG", e.peso);
        texto35(m, t, 2, 13);
        snprintf(t, sizeof t, "GEN %d", e.generacion);
        texto35(m, t, 2, 22);
        break;
      case 1:
        texto35(m, "HAMBRE", (MW - ancho35("HAMBRE")) / 2, 4);
        corazones(m, e.hambre, 16);
        break;
      case 2:
        texto35(m, "FELIZ", (MW - ancho35("FELIZ")) / 2, 4);
        corazones(m, e.feliz, 16);
        break;
      default: {
        texto35(m, "DISCIPLINA", (MW - ancho35("DISCIPLINA")) / 2, 4);
        int seg = e.disciplina / 25;
        for (int k = 0; k < 4; k++)
          for (int j = 0; j < 7; j++)
            for (int i = 0; i < 8; i++) {
              bool borde = j == 0 || j == 6 || i == 0 || i == 7;
              m.pon(6 + k * 9 + i, 16 + j, borde || k < seg);
            }
        break;
      }
    }
  }

  void dibujaComer(Matriz& m) {
    dibuja(m, S_COMIDA, 7, 7);
    dibuja(m, S_CHUCHE, 32, 8);
    texto35(m, "COMIDA", 0, 22);
    texto35(m, "CHUCHE", 25, 22);
    for (int j = 2; j < 19; j += 2) m.pon(23, j);
  }

  void dibujaJuego(Matriz& m) {
    char t[16];
    const Sprite& s = spriteDe(e, fase == 1 && salto == eleccion ? 2 : 0);
    int cx = (MW - s.w) / 2;
    if (fase == 0) {
      dibuja(m, s, cx, petY(s));
      dibuja(m, S_FLECHA_I, 0, 12);
      dibuja(m, S_FLECHA_D, MW - 4, 12);
      snprintf(t, sizeof t, "%d/5", ronda);
      texto35(m, t, (MW - ancho35(t)) / 2, 0);
    } else if (fase == 1) {
      int x = cx + salto * 12;
      if (x < 0) x = 0;
      if (x > MW - s.w) x = MW - s.w;
      dibuja(m, s, x, petY(s) - 2, salto < 0);
      if (salto == eleccion) dibuja(m, S_CORAZON, salto < 0 ? MW - 9 : 2, 2);
      else dibuja(m, S_NO, salto < 0 ? MW - 10 : 1, 2);
    } else {
      snprintf(t, sizeof t, "%d DE 5", aciertos);
      texto35(m, t, (MW - ancho35(t)) / 2, 4);
      const Sprite& f = spriteDe(e, aciertos >= 3 ? 2 : 0);
      dibuja(m, f, (MW - f.w) / 2, petY(f));
    }
  }

  // ---- la pantalla entera ----
  void construye(Pantalla& p) {
    p.vacia();
    sucio = false;
    if (modo == M_AJUSTES) {
      construyeAjustes(p);
      return;
    }
    if (modo == M_CALIBRA) {
      construyeCalibra(p);
      return;
    }
    // iconos de arriba y de abajo
    static const Sprite* const ARR[4] = {&I_COMER, &I_LUZ, &I_JUGAR, &I_MEDICINA};
    static const Sprite* const ABA[4] = {&I_BANO, &I_ESTADO, &I_DISCIPLINA, &I_ATENCION};
    for (int k = 0; k < 4; k++) {
      int idA = ID_COMER + k, idB = ID_BANO + k;
      bool selA = pulsado == idA || (modo == M_COMER && idA == ID_COMER) || (modo == M_JUEGO && idA == ID_JUGAR);
      bool selB = pulsado == idB || (modo == M_ESTADO && idB == ID_ESTADO);
      bool aviso = idB == ID_ATENCION && atencion();
      p.marco(2 + 60 * k, Y_ARRIBA, 56, 56, C_BORDE, selA ? C_ICONO_ON : C_FONDO, (int8_t)idA);
      p.icono(*ARR[k], 6 + 60 * k, Y_ARRIBA + 4, 3, C_ICONO, 255, -1);
      uint8_t cb = aviso ? C_AVISO : C_BORDE;
      uint8_t fb = aviso && (frame & 1) ? C_AVISO : (selB ? C_ICONO_ON : C_FONDO);
      p.marco(2 + 60 * k, Y_ABAJO, 56, 52, cb, fb, (int8_t)idB);
      p.icono(*ABA[k], 6 + 60 * k, Y_ABAJO + 2, 3, aviso && (frame & 1) ? C_BLANCO : (aviso ? C_AVISO : C_ICONO), 255, -1);
    }
    // la pantallita
    p.rect(0, Y_LCD - 2, SW, 2, C_BORDE);
    p.rect(0, Y_LCD + MH * DOT - 1, SW, 2, C_BORDE);
    p.matriz(0, Y_LCD);
    p.zona(0, Y_LCD, SW / 2, MH * DOT, ID_LCD_IZQ);
    p.zona(SW / 2, Y_LCD, SW / 2, MH * DOT, ID_LCD_DER);
    p.lcd.limpia();
    p.noche = !e.luz && modo == M_PRINCIPAL;
    switch (modo) {
      case M_COMER: dibujaComer(p.lcd); break;
      case M_ESTADO: dibujaEstado(p.lcd); break;
      case M_JUEGO: dibujaJuego(p.lcd); break;
      case M_ANIM: dibujaAnim(p.lcd); break;
      default: dibujaPrincipal(p.lcd); break;
    }
    // lineas de texto
    const char* linea = msg[0] ? msg : (atencion() ? motivoDe(e.llamada) : (e.dormido ? "ZZZ... DURMIENDO" : nombreDe(e)));
    if (modo == M_COMER && !msg[0]) linea = "¿COMIDA O CHUCHE?";
    if (modo == M_JUEGO && !msg[0]) linea = fase == 0 ? "¿A QUÉ LADO SALTA?" : (fase == 1 ? (salto == eleccion ? "¡BIEN!" : "¡FALLASTE!") : "FIN DEL JUEGO");
    if (modo == M_ESTADO && !msg[0]) linea = "TOCA PARA SEGUIR";
    p.texto(linea, 0, Y_INFO + 2, SW, atencion() && !msg[0] ? C_AVISO : C_TEXTO, 2);
    char hora[8];
    snprintf(hora, sizeof hora, "%02d:%02d", e.reloj / 60, e.reloj % 60);
    p.texto(hora, 8, Y_INFO + 21, 0, C_SUAVE, 2, ID_AJUSTES);
    p.texto("AJUSTES", SW - 8 - 7 * 12 + 2, Y_INFO + 21, 0, C_SUAVE, 2, ID_AJUSTES);
  }

  void boton(Pantalla& p, const char* t, int x, int y, int w, int h, int8_t id, bool marcado = false) {
    p.marco(x, y, w, h, C_BORDE, marcado ? C_ICONO_ON : C_BOTON, id);
    p.texto(t, x, y + (h - 14) / 2, w, C_TEXTO, 2, -1);
  }

  void construyeAjustes(Pantalla& p) {
    p.texto(primeraVez ? "¡HOLA! PON LA HORA" : "AJUSTES", 0, 10, SW, C_TEXTO, 2);
    char hora[8];
    snprintf(hora, sizeof hora, "%02d:%02d", e.reloj / 60, e.reloj % 60);
    p.texto(hora, 0, 36, SW, C_BORDE, 4);
    boton(p, "H -", 6, 78, 52, 44, ID_H_MENOS);
    boton(p, "H +", 64, 78, 52, 44, ID_H_MAS);
    boton(p, "M -", 124, 78, 52, 44, ID_M_MENOS);
    boton(p, "M +", 182, 78, 52, 44, ID_M_MAS);
    boton(p, e.sonido ? "SONIDO: SÍ" : "SONIDO: NO", 6, 132, 228, 40, ID_SONIDO);
    bool conf = nuevoT != 0;
    boton(p, conf ? "TOCA OTRA VEZ" : "HUEVO NUEVO", 6, 180, 228, 40, ID_NUEVO, conf);
    boton(p, "CALIBRAR TÁCTIL", 6, 228, 228, 40, ID_CALIBRAR);
    boton(p, primeraVez ? "¡EMPEZAR!" : "VOLVER", 6, 276, 228, 40, ID_VOLVER);
  }

  void construyeCalibra(Pantalla& p) {
    p.texto("CALIBRAR TÁCTIL", 0, 120, SW, C_TEXTO, 2);
    p.texto(calMsg, 0, 146, SW, C_SUAVE, 2);
    char t[16];
    snprintf(t, sizeof t, "%d/3", calPaso + 1);
    p.texto(t, 0, 172, SW, C_SUAVE, 2);
    int cx = CAL_PX[calPaso][0], cy = CAL_PX[calPaso][1];
    p.rect(cx - 12, cy - 1, 25, 3, C_AVISO);
    p.rect(cx - 1, cy - 12, 3, 25, C_AVISO);
  }
};

}  // namespace chivi
