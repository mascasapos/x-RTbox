// =====================================================================
//  Chivi: dibujos (matriz LCD de 48x32 puntos), iconos, letras y la
//  pantalla de 240x320. Todo portable: se usa en la placa y en el PC
//  (herramientas/vista.cpp saca las pantallas a PNG para revisarlas).
//
//  Chivi es un gatito original de X-RTbox: sentado de frente, orejas
//  de punta y una mancha en forma de corazon en el pecho.
// =====================================================================
#pragma once
#include <stdint.h>
#include <string.h>

namespace chivi {

// ---------------- matriz LCD (como la de los Tamagotchi de los 90) ----------------
static const int MW = 48, MH = 32;      // puntos
static const int DOT = 5;               // pixeles por punto en la pantalla (4 + 1 de separacion)

struct Matriz {
  uint8_t p[MH][MW];
  void limpia() { memset(p, 0, sizeof p); }
  void pon(int x, int y, uint8_t v = 1) {
    if (x >= 0 && x < MW && y >= 0 && y < MH) p[y][x] = v;
  }
  bool get(int x, int y) const { return x >= 0 && x < MW && y >= 0 && y < MH && p[y][x]; }
};

// Dibujo de puntos: '#' encendido, '.' apagado, 'o' apagado que tapa (borra lo de detras)
struct Sprite {
  uint8_t w, h;
  const char* const* f;
};

#define SPR(nombre, ...)                                        \
  static const char* const nombre##_f[] = {__VA_ARGS__};        \
  static const Sprite nombre = {(uint8_t)strlen(nombre##_f[0]), \
                                (uint8_t)(sizeof(nombre##_f) / sizeof(nombre##_f[0])), nombre##_f};

// ---- huevo ----
SPR(S_HUEVO,
    ".....##.....",
    "...##oo##...",
    "..#oooooo#..",
    ".#oooooooo#.",
    ".#oo#oo#oo#.",
    "#oooooooooo#",
    "#o#oo#oo#oo#",
    "#oooooooooo#",
    "#oo#oo#oo#o#",
    "#oooooooooo#",
    ".#oooooooo#.",
    ".#oooooooo#.",
    "..##oooo##..",
    "....####....")
SPR(S_HUEVO_ROTO,
    "............",
    "....#..#....",
    "..##.##.##..",
    ".#.#oooo#.#.",
    ".#oooooooo#.",
    "#oooooooooo#",
    "#o#oo#oo#oo#",
    "#oooooooooo#",
    "#oo#oo#oo#o#",
    "#oooooooooo#",
    ".#oooooooo#.",
    ".#oooooooo#.",
    "..##oooo##..",
    "....####....")

// ---- bebe: una bolita con orejas ----
SPR(S_BEBE_A,
    ".#........#.",
    ".##......##.",
    ".#o######o#.",
    "#oooooooooo#",
    "#oo#oooo#oo#",
    "#oo#oooo#oo#",
    "#oooo##oooo#",
    "#ooo#oo#ooo#",
    ".#oooooooo#.",
    "..########..")
SPR(S_BEBE_B,
    "............",
    ".#........#.",
    ".##......##.",
    "#o########o#",
    "#oooooooooo#",
    "#oo#oooo#oo#",
    "#oooo##oooo#",
    "#ooo#oo#ooo#",
    ".#oooooooo#.",
    "..########..")
SPR(S_BEBE_FELIZ,
    ".#........#.",
    ".##......##.",
    ".#o######o#.",
    "#oooooooooo#",
    "#o#o#oo#o#o#",
    "#oooooooooo#",
    "#oooo##oooo#",
    "#ooo####ooo#",
    ".#oo####oo#.",
    "..########..")
SPR(S_BEBE_DUERME,
    "............",
    ".#........#.",
    ".##......##.",
    "#o########o#",
    "#oooooooooo#",
    "#o###oo###o#",
    "#oooo##oooo#",
    "#oooooooooo#",
    ".#oooooooo#.",
    "..########..")

// ---- nino: gatito pequeno con cola ----
SPR(S_NINO_A,
    ".#.........#..",
    ".##.......##..",
    ".#o#######o#..",
    "#ooooooooooo#.",
    "#oo##ooo##oo#.",
    "#oo##ooo##oo#.",
    "#ooooo#ooooo#.",
    "#oooo#o#oooo#.",
    ".#ooooooooo#..",
    "..#########...",
    "..#ooo#ooo#.#.",
    "..#ooo#ooo##..",
    "..#ooooooo#...",
    "...##...##....")
SPR(S_NINO_B,
    "..............",
    ".#.........#..",
    ".##.......##..",
    ".#o#######o#..",
    "#ooooooooooo#.",
    "#oo##ooo##oo#.",
    "#oo##ooo##oo#.",
    "#ooooo#ooooo#.",
    "#oooo#o#oooo#.",
    ".#ooooooooo#.#",
    "..#########.#.",
    "..#ooo#ooo##..",
    "..#ooooooo#...",
    "...##...##....")
SPR(S_NINO_FELIZ,
    ".#.........#..",
    ".##.......##..",
    ".#o#######o#..",
    "#ooooooooooo#.",
    "#o#o#ooo#o#o#.",
    "#ooooooooooo#.",
    "#ooooo#ooooo#.",
    "#oooo###oooo#.",
    ".#oooo#oooo#..",
    "..#########...",
    "..#ooo#ooo#.#.",
    "..#ooo#ooo##..",
    "..#ooooooo#...",
    "...##...##....")
SPR(S_NINO_DUERME,
    "..............",
    "..............",
    ".#.........#..",
    ".##.......##..",
    "#o#########o#.",
    "#ooooooooooo#.",
    "#o###ooo###o#.",
    "#ooooo#ooooo#.",
    ".#ooooooooo#..",
    "..#########...",
    ".#ooooooooo##.",
    "#ooooooooooo#.",
    "#ooooooooooo#.",
    ".###########..")

// ---- joven ----
SPR(S_JOVEN_A,
    ".#............#.",
    ".##..........##.",
    ".#o#........#o#.",
    ".#oo########oo#.",
    "#oooooooooooooo#",
    "#ooo##oooo##ooo#",
    "#ooo#ooooo#oooo#",
    "#oooooo##oooooo#",
    "#ooooo#oo#ooooo#",
    ".#oooooooooooo#.",
    "..############..",
    "...#oooooooo#...",
    "..#oooo##oooo#.#",
    "..#ooo####ooo#.#",
    "..#oooo##oooo##.",
    "...##########...")
SPR(S_JOVEN_B,
    "................",
    ".#............#.",
    ".##..........##.",
    ".#o#........#o#.",
    "#oo##########oo#",
    "#oooooooooooooo#",
    "#ooo##oooo##ooo#",
    "#ooo#ooooo#oooo#",
    "#oooooo##oooooo#",
    "#ooooo#oo#ooooo#",
    ".#oooooooooooo#.",
    "..############.#",
    "..#oooo##oooo#.#",
    "..#ooo####ooo##.",
    "..#oooo##oooo#..",
    "...##########...")
SPR(S_JOVEN_FELIZ,
    ".#............#.",
    ".##..........##.",
    ".#o#........#o#.",
    ".#oo########oo#.",
    "#oooooooooooooo#",
    "#oo#o#oooo#o#oo#",
    "#oooooooooooooo#",
    "#oooooo##oooooo#",
    "#oooo######oooo#",
    ".#oooo####oooo#.",
    "..############..",
    "...#oooooooo#...",
    "..#oooo##oooo#.#",
    "..#ooo####ooo#.#",
    "..#oooo##oooo##.",
    "...##########...")
SPR(S_JOVEN_DUERME,
    "................",
    "................",
    "................",
    ".#............#.",
    ".##..........##.",
    "#o############o#",
    "#oooooooooooooo#",
    "#oo####oo####oo#",
    "#oooooo##oooooo#",
    ".#oooooooooooo#.",
    "..############..",
    ".#oooooooooooo#.",
    "#oooooo##oooooo#",
    "#ooooo####ooooo#",
    "#oooooo##ooooooo",
    ".###############")

// ---- adulto "Chivi" (buen cuidado): ojos grandes con brillo y el corazon en el pecho ----
SPR(S_ADULTO_A,
    "..#..............#..",
    "..##............##..",
    "..#o#..........#o#..",
    "..#oo##########oo#..",
    ".#oooooooooooooooo#.",
    "#oooooooooooooooooo#",
    "#ooo###oooooo###ooo#",
    "#oo##o##oooo##o##oo#",
    "#oo#####oooo#####oo#",
    "#ooo###oo##oo###ooo#",
    "#oooooooo##oooooooo#",
    "#ooooooo#oo#ooooooo#",
    ".#oooooooooooooooo#.",
    "..################..",
    "...#oooooooooooo#...",
    "..#ooooo#oo#ooooo#..",
    "..#oooo######oooo#.#",
    "..#ooooo####ooooo#.#",
    "..#oooooo##oooooo##.",
    "...##############...")
SPR(S_ADULTO_B,
    "....................",
    "..#..............#..",
    "..##............##..",
    "..#o#..........#o#..",
    ".#oo############oo#.",
    "#oooooooooooooooooo#",
    "#ooo###oooooo###ooo#",
    "#oo##o##oooo##o##oo#",
    "#oo#####oooo#####oo#",
    "#ooo###oo##oo###ooo#",
    "#oooooooo##oooooooo#",
    "#ooooooo#oo#ooooooo#",
    ".#oooooooooooooooo#.",
    "..################.#",
    "...#oooooooooooo#..#",
    "..#ooooo#oo#ooooo##.",
    "..#oooo######oooo#..",
    "..#ooooo####ooooo#..",
    "..#oooooo##oooooo#..",
    "...##############...")
SPR(S_ADULTO_FELIZ,
    "..#..............#..",
    "..##............##..",
    "..#o#..........#o#..",
    "..#oo##########oo#..",
    ".#oooooooooooooooo#.",
    "#oooooooooooooooooo#",
    "#oooooooooooooooooo#",
    "#oo#ooo#oooo#ooo#oo#",
    "#ooo###oooooo###ooo#",
    "#oooooooo##oooooooo#",
    "#oooooo######oooooo#",
    "#ooooooo####ooooooo#",
    ".#oooooooooooooooo#.",
    "..################..",
    "...#oooooooooooo#...",
    "..#ooooo#oo#ooooo#..",
    "..#oooo######oooo#.#",
    "..#ooooo####ooooo#.#",
    "..#oooooo##oooooo##.",
    "...##############...")
SPR(S_ADULTO_DUERME,
    "....................",
    "....................",
    "....................",
    "..#..............#..",
    "..##............##..",
    ".#o##############o#.",
    "#oooooooooooooooooo#",
    "#oooooooooooooooooo#",
    "#oo#####oooo#####oo#",
    "#oooooooo##oooooooo#",
    "#ooooooo#oo#ooooooo#",
    ".#oooooooooooooooo#.",
    "..################..",
    ".#oooooooooooooooo#.",
    "#oooooo#oo#ooooooo##",
    "#ooooo######oooooo#.",
    "#oooooo####ooooooo#.",
    "#ooooooo##oooooooo#.",
    ".##################.",
    "....................")

// ---- adulto "Chivi Gordi" (cuidado regular): mas redondo, ojos entornados ----
SPR(S_GORDI_A,
    "...#..............#...",
    "...##............##...",
    "...#o############o#...",
    "..#oooooooooooooooo#..",
    ".#oooooooooooooooooo#.",
    "#oooooooooooooooooooo#",
    "#ooo#####oooo#####ooo#",
    "#oooo###oooooo###oooo#",
    "#ooooooooo##ooooooooo#",
    "#oooooooo#oo#oooooooo#",
    ".#oooooooooooooooooo#.",
    "..##################..",
    ".#oooooooooooooooooo#.",
    "#ooooooo#oo#ooooooooo#",
    "#oooooo######ooooooo#.",
    "#ooooooo####oooooooo#.",
    "#oooooooo##ooooooooo##",
    ".###################..")
SPR(S_GORDI_B,
    "......................",
    "...#..............#...",
    "...##............##...",
    "..#o##############o#..",
    ".#oooooooooooooooooo#.",
    "#oooooooooooooooooooo#",
    "#ooo#####oooo#####ooo#",
    "#oooo###oooooo###oooo#",
    "#ooooooooo##ooooooooo#",
    "#oooooooo#oo#oooooooo#",
    ".#oooooooooooooooooo#.",
    "..##################.#",
    ".#oooooooooooooooooo##",
    "#ooooooo#oo#ooooooooo#",
    "#oooooo######ooooooo#.",
    "#ooooooo####oooooooo#.",
    "#oooooooo##ooooooooo#.",
    ".###################..")
SPR(S_GORDI_FELIZ,
    "...#..............#...",
    "...##............##...",
    "...#o############o#...",
    "..#oooooooooooooooo#..",
    ".#oooooooooooooooooo#.",
    "#oooooooooooooooooooo#",
    "#ooo#ooo#oooo#ooo#ooo#",
    "#oooo###oooooo###oooo#",
    "#ooooooooo##ooooooooo#",
    "#oooooo########oooooo#",
    ".#oooooo######oooooo#.",
    "..##################..",
    ".#oooooooooooooooooo#.",
    "#ooooooo#oo#ooooooooo#",
    "#oooooo######ooooooo#.",
    "#ooooooo####oooooooo#.",
    "#oooooooo##ooooooooo##",
    ".###################..")
SPR(S_GORDI_DUERME,
    "......................",
    "......................",
    "...#..............#...",
    "...##............##...",
    "..#o##############o#..",
    ".#oooooooooooooooooo#.",
    "#oooooooooooooooooooo#",
    "#ooo#####oooo#####ooo#",
    "#ooooooooo##ooooooooo#",
    ".#oooooooooooooooooo#.",
    "..##################..",
    ".#oooooooooooooooooo#.",
    "#ooooooo#oo#ooooooooo#",
    "#oooooo######ooooooo##",
    "#ooooooo####oooooooo#.",
    "#oooooooo##ooooooooo#.",
    "#oooooooooooooooooooo#",
    ".####################.")

// ---- angelito (cuando Chivi se va al cielo de los gatos) ----
SPR(S_ANGEL,
    "....######....",
    "...#......#...",
    "....######....",
    "..............",
    ".#..........#.",
    ".##........##.",
    ".#o########o#.",
    "#oooooooooooo#",
    "#oo###oo###oo#",
    "#oooooooooooo#",
    "#ooooo##ooooo#",
    ".#oooooooooo#.",
    "..##########..",
    "##.#oooooo#.##",
    "#o##oooooo##o#",
    ".##oooooooo##.",
    "...#oooooo#...",
    "....######....")

// ---- cosas ----
SPR(S_CACA_A,
    "..##..",
    ".#oo#.",
    ".####.",
    "#oooo#",
    "######")
SPR(S_OLOR,
    ".#.#.",
    "#.#.#",
    ".....")
SPR(S_CALAVERA,
    ".#####.",
    "#ooooo#",
    "#o#o#o#",
    "#ooooo#",
    ".#o#o#.",
    "..###..")
SPR(S_ZZZ,
    "####......",
    "..#.......",
    ".#........",
    "####.###..",
    ".......#..",
    "......#...",
    ".....###..")
SPR(S_CORAZON,
    ".##.##.",
    "#######",
    "#######",
    ".#####.",
    "..###..",
    "...#...")
SPR(S_CORAZON_VACIO,
    ".##.##.",
    "#oo#oo#",
    "#ooooo#",
    ".#ooo#.",
    "..#o#..",
    "...#...")
SPR(S_ENFADO,
    "#.#",
    ".#.",
    "#.#")
SPR(S_NOTA,
    "..###",
    "..#.#",
    "..#.#",
    "###.#",
    "###..")
SPR(S_COMIDA,     // cuenco de pienso
    "..#.#.#..",
    ".#.#.#.#.",
    "#########",
    "#ooooooo#",
    ".#ooooo#.",
    "..#####..")
SPR(S_CHUCHE,     // pescadito de chuche
    "#....##..",
    "##.##oo#.",
    "#.#ooo#o#",
    "##.##oo#.",
    "#....##..")
SPR(S_JERINGA,
    "#.........",
    ".#........",
    "..######..",
    "..#oooo###",
    "..######..",
    ".#........",
    "#.........")
SPR(S_FLECHA_I,
    "...#",
    "..##",
    ".###",
    "####",
    ".###",
    "..##",
    "...#")
SPR(S_FLECHA_D,
    "#...",
    "##..",
    "###.",
    "####",
    "###.",
    "##..",
    "#...")
SPR(S_NO,
    "#...#.###",
    "##..#.#.#",
    "#.#.#.#.#",
    "#..##.#.#",
    "#...#.###")
SPR(S_OLA,
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.",
    "...#...#",
    ".#...#..",
    "#.#.#.#.")

static void dibuja(Matriz& m, const Sprite& s, int x, int y, bool espejo = false) {
  for (int j = 0; j < s.h; j++) {
    const char* r = s.f[j];
    for (int i = 0; i < s.w; i++) {
      char c = r[espejo ? s.w - 1 - i : i];
      if (c == '#') m.pon(x + i, y + j, 1);
      else if (c == 'o') m.pon(x + i, y + j, 0);
    }
  }
}

// ---------------- letras de 3x5 (dentro de la matriz) ----------------
// Cada letra: 5 filas de 3 bits (bit 2 = izquierda)
static const char* const L35_CH = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ%:/-.!? ";
static const uint8_t L35[][5] = {
  {7, 5, 5, 5, 7}, {2, 6, 2, 2, 7}, {7, 1, 7, 4, 7}, {7, 1, 3, 1, 7}, {5, 5, 7, 1, 1},   // 0-4
  {7, 4, 7, 1, 7}, {7, 4, 7, 5, 7}, {7, 1, 1, 2, 2}, {7, 5, 7, 5, 7}, {7, 5, 7, 1, 7},   // 5-9
  {2, 5, 7, 5, 5}, {6, 5, 6, 5, 6}, {3, 4, 4, 4, 3}, {6, 5, 5, 5, 6}, {7, 4, 6, 4, 7},   // A-E
  {7, 4, 6, 4, 4}, {3, 4, 5, 5, 3}, {5, 5, 7, 5, 5}, {7, 2, 2, 2, 7}, {1, 1, 1, 5, 2},   // F-J
  {5, 5, 6, 5, 5}, {4, 4, 4, 4, 7}, {5, 7, 7, 5, 5}, {6, 5, 5, 5, 5}, {2, 5, 5, 5, 2},   // K-O
  {6, 5, 6, 4, 4}, {2, 5, 5, 6, 3}, {6, 5, 6, 5, 5}, {3, 4, 2, 1, 6}, {7, 2, 2, 2, 2},   // P-T
  {5, 5, 5, 5, 7}, {5, 5, 5, 5, 2}, {5, 5, 7, 7, 5}, {5, 5, 2, 5, 5}, {5, 5, 2, 2, 2},   // U-Y
  {7, 1, 2, 4, 7}, {5, 1, 2, 4, 5}, {0, 2, 0, 2, 0}, {1, 1, 2, 4, 4}, {0, 0, 7, 0, 0},   // Z % : / -
  {0, 0, 0, 0, 2}, {2, 2, 2, 0, 2}, {6, 1, 2, 0, 2}, {0, 0, 0, 0, 0}};                   // . ! ? espacio

static int texto35(Matriz& m, const char* s, int x, int y) {
  for (; *s; s++) {
    const char* q = strchr(L35_CH, *s);
    int k = q ? (int)(q - L35_CH) : (int)strlen(L35_CH) - 1;
    for (int j = 0; j < 5; j++)
      for (int i = 0; i < 3; i++)
        if (L35[k][j] & (4 >> i)) m.pon(x + i, y + j);
    x += 4;
  }
  return x;
}
static int ancho35(const char* s) { return (int)strlen(s) * 4 - 1; }

// ---------------- letras de 5x7 (en la pantalla, a color) ----------------
// Mayusculas, cifras y algunos signos. Acentos y la Ñ con su propio dibujo.
struct Letra5 {
  const char* c;     // la letra en UTF-8
  uint8_t f[7];      // 7 filas de 5 bits (bit 4 = izquierda)
};
static const Letra5 L57[] = {
  {" ", {0, 0, 0, 0, 0, 0, 0}},          {"A", {14, 17, 17, 31, 17, 17, 17}},  {"B", {30, 17, 17, 30, 17, 17, 30}},
  {"C", {14, 17, 16, 16, 16, 17, 14}},   {"D", {30, 17, 17, 17, 17, 17, 30}},  {"E", {31, 16, 16, 30, 16, 16, 31}},
  {"F", {31, 16, 16, 30, 16, 16, 16}},   {"G", {14, 17, 16, 23, 17, 17, 15}},  {"H", {17, 17, 17, 31, 17, 17, 17}},
  {"I", {14, 4, 4, 4, 4, 4, 14}},        {"J", {7, 2, 2, 2, 2, 18, 12}},       {"K", {17, 18, 20, 24, 20, 18, 17}},
  {"L", {16, 16, 16, 16, 16, 16, 31}},   {"M", {17, 27, 21, 21, 17, 17, 17}},  {"N", {17, 17, 25, 21, 19, 17, 17}},
  {"O", {14, 17, 17, 17, 17, 17, 14}},   {"P", {30, 17, 17, 30, 16, 16, 16}},  {"Q", {14, 17, 17, 17, 21, 18, 13}},
  {"R", {30, 17, 17, 30, 20, 18, 17}},   {"S", {15, 16, 16, 14, 1, 1, 30}},    {"T", {31, 4, 4, 4, 4, 4, 4}},
  {"U", {17, 17, 17, 17, 17, 17, 14}},   {"V", {17, 17, 17, 17, 17, 10, 4}},   {"W", {17, 17, 17, 21, 21, 21, 10}},
  {"X", {17, 17, 10, 4, 10, 17, 17}},    {"Y", {17, 17, 10, 4, 4, 4, 4}},      {"Z", {31, 1, 2, 4, 8, 16, 31}},
  {"0", {14, 17, 19, 21, 25, 17, 14}},   {"1", {4, 12, 4, 4, 4, 4, 14}},       {"2", {14, 17, 1, 2, 4, 8, 31}},
  {"3", {31, 2, 4, 2, 1, 17, 14}},       {"4", {2, 6, 10, 18, 31, 2, 2}},      {"5", {31, 16, 30, 1, 1, 17, 14}},
  {"6", {6, 8, 16, 30, 17, 17, 14}},     {"7", {31, 1, 2, 4, 8, 8, 8}},        {"8", {14, 17, 17, 14, 17, 17, 14}},
  {"9", {14, 17, 17, 15, 1, 2, 12}},     {".", {0, 0, 0, 0, 0, 12, 12}},       {",", {0, 0, 0, 0, 12, 4, 8}},
  {":", {0, 12, 12, 0, 12, 12, 0}},      {"!", {4, 4, 4, 4, 4, 0, 4}},         {"?", {14, 17, 1, 2, 4, 0, 4}},
  {"-", {0, 0, 0, 31, 0, 0, 0}},         {"+", {0, 4, 4, 31, 4, 4, 0}},        {"/", {1, 1, 2, 4, 8, 16, 16}},
  {"%", {24, 25, 2, 4, 8, 19, 3}},       {"'", {4, 4, 8, 0, 0, 0, 0}},         {"(", {2, 4, 8, 8, 8, 4, 2}},
  {")", {8, 4, 2, 2, 2, 4, 8}},          {"<", {2, 4, 8, 16, 8, 4, 2}},        {">", {8, 4, 2, 1, 2, 4, 8}},
  {"Á", {2, 0, 14, 17, 31, 17, 17}},     {"É", {2, 0, 31, 16, 30, 16, 31}},    {"Í", {2, 0, 14, 4, 4, 4, 14}},
  {"Ó", {2, 0, 14, 17, 17, 17, 14}},     {"Ú", {2, 0, 17, 17, 17, 17, 14}},    {"Ñ", {14, 0, 17, 25, 21, 19, 17}},
  {"¡", {4, 0, 4, 4, 4, 4, 4}},          {"¿", {4, 0, 4, 8, 16, 17, 14}},      {"♥", {0, 10, 31, 31, 14, 4, 0}},
};
static const int NL57 = sizeof(L57) / sizeof(L57[0]);

// Busca la letra que empieza en s; devuelve cuantos bytes ocupa
static int letra57(const char* s, const uint8_t** filas) {
  for (int k = 0; k < NL57; k++) {
    size_t n = strlen(L57[k].c);
    if (strncmp(s, L57[k].c, n) == 0) {
      *filas = L57[k].f;
      return (int)n;
    }
  }
  // minusculas como mayusculas
  if (*s >= 'a' && *s <= 'z') {
    char up[2] = {(char)(*s - 32), 0};
    return letra57(up, filas) > 0 ? 1 : 1;
  }
  *filas = L57[0].f;
  int n = 1;   // salta un caracter UTF-8 desconocido entero
  while ((s[n] & 0xC0) == 0x80) n++;
  return n;
}
static int letras57(const char* s) {
  int n = 0;
  const uint8_t* f;
  while (*s) {
    s += letra57(s, &f);
    n++;
  }
  return n;
}

// ---------------- iconos de 16x16 (los botones de arriba y abajo) ----------------
SPR(I_COMER,
    "................",
    "...#.#.#........",
    "...#.#.#........",
    "...#.#.#...###..",
    "...#####..#####.",
    "....###...#####.",
    ".....#....#####.",
    ".....#....#####.",
    ".....#.....###..",
    ".....#......#...",
    ".....#......#...",
    ".....#......#...",
    ".....#......#...",
    ".....#......#...",
    ".....#......#...",
    "................")
SPR(I_LUZ,
    "................",
    "......####......",
    "....##....##....",
    "...#........#...",
    "..#..........#..",
    "..#..........#..",
    "..#..........#..",
    "...#........#...",
    "....#......#....",
    ".....#....#.....",
    ".....######.....",
    ".....######.....",
    ".....######.....",
    "......####......",
    "................",
    "................")
SPR(I_JUGAR,
    "................",
    ".....######.....",
    "...##......##...",
    "..#..##..##..#..",
    ".#.....##.....#.",
    ".#....#..#....#.",
    "#....#....#....#",
    "#...#......#...#",
    "#...#......#...#",
    "#....#....#....#",
    ".#....#..#....#.",
    ".#.....##.....#.",
    "..#..##..##..#..",
    "...##......##...",
    ".....######.....",
    "................")
SPR(I_MEDICINA,
    "................",
    "................",
    "................",
    "................",
    "..............#.",
    "....########..#.",
    "....#.#.#..#..#.",
    "#####......####.",
    "....#.#.#..#..#.",
    "....########..#.",
    "..............#.",
    "................",
    "................",
    "................",
    "................",
    "................")
SPR(I_BANO,
    "................",
    ".......#........",
    "......###.......",
    "......###.......",
    ".....#####......",
    "....##.####.....",
    "....#.#####.....",
    "...##.######....",
    "...#.#######....",
    "...#########....",
    "...#########....",
    "....#######.....",
    ".....#####......",
    "................",
    ".#.#.#.#.#.#.#..",
    "................")
SPR(I_ESTADO,
    "................",
    "...###...###....",
    "..#####.#####...",
    "..###########...",
    "..###########...",
    "...#########....",
    "....#######.....",
    ".....#####......",
    "......###.......",
    ".......#........",
    "................",
    "..###########...",
    "..#....#....#...",
    "..###########...",
    "................",
    "................")
SPR(I_DISCIPLINA,
    "................",
    ".....######.....",
    "...##......##...",
    "..#..........#..",
    ".#..##....##..#.",
    ".#...##..##...#.",
    "#..............#",
    "#...##....##...#",
    "#...##....##...#",
    "#..............#",
    "#..............#",
    ".#....####....#.",
    ".#...#....#...#.",
    "..#..........#..",
    "...##......##...",
    ".....######.....")
SPR(I_ATENCION,
    "................",
    ".......##.......",
    "......####......",
    ".....#....#.....",
    ".....#.##.#.....",
    "....#..##..#....",
    "....#..##..#....",
    "...#...##...#...",
    "...#...##...#...",
    "..#..........#..",
    "..#....##....#..",
    ".#.....##.....#.",
    ".##############.",
    "................",
    "................",
    "................")

// ---------------- colores de la pantalla (indices) ----------------
enum Color : uint8_t {
  C_FONDO,        // carcasa (lila claro)
  C_BORDE,        // bordes y letras de la carcasa (morado oscuro)
  C_ICONO,        // iconos
  C_ICONO_ON,     // icono pulsado (fondo)
  C_LCD,          // fondo de la pantallita LCD
  C_PUNTO,        // punto encendido
  C_PUNTO_OFF,    // punto apagado (se ve un poco, como en los LCD)
  C_LCD_NOCHE,    // LCD con la luz apagada
  C_PUNTO_NOCHE,  // punto encendido con la luz apagada
  C_AVISO,        // rojo: llamada de atencion
  C_TEXTO,        // texto normal
  C_SUAVE,        // texto secundario
  C_BOTON,        // botones de los ajustes
  C_BLANCO,
  C_VERDE,
  C__N
};
static const uint8_t PALETA[C__N][3] = {
  {238, 230, 245}, {72, 40, 96},   {96, 62, 126},  {214, 196, 234}, {182, 196, 160},
  {40, 46, 34},    {170, 184, 149}, {54, 62, 52},   {150, 162, 130}, {214, 58, 70},
  {60, 34, 80},    {128, 108, 146}, {222, 208, 238}, {255, 255, 255}, {60, 150, 80},
};

// ---------------- la pantalla: una lista de cosas que se dibujan por franjas ----------------
enum TipoEl : uint8_t { E_RECT, E_MARCO, E_TEXTO, E_ICONO, E_MATRIZ, E_ZONA };
struct Elemento {
  uint8_t tipo;
  int16_t x, y, w, h;      // en pixeles
  uint8_t color, fondo;    // indices de PALETA (fondo 255 = transparente)
  uint8_t escala;
  const char* texto;       // E_TEXTO (debe seguir vivo mientras se dibuja)
  const Sprite* icono;     // E_ICONO
  int8_t id;               // para el tactil (-1 = no se puede tocar)
};

static const int SW = 240, SH = 320;   // pantalla en vertical
static const int MAX_EL = 48;

struct Pantalla {
  Elemento el[MAX_EL];
  int n = 0;
  Matriz lcd;
  bool noche = false;     // luz apagada: la matriz se ve oscura
  char textos[14][40];    // memoria para los textos de esta pantalla
  int nt = 0;

  void vacia() { n = 0; nt = 0; }
  Elemento& add(uint8_t tipo, int x, int y, int w, int h, uint8_t color, uint8_t fondo = 255, int8_t id = -1) {
    Elemento& e = el[n < MAX_EL ? n++ : MAX_EL - 1];
    memset(&e, 0, sizeof e);
    e.tipo = tipo;
    e.x = (int16_t)x;
    e.y = (int16_t)y;
    e.w = (int16_t)w;
    e.h = (int16_t)h;
    e.color = color;
    e.fondo = fondo;
    e.escala = 1;
    e.id = id;
    return e;
  }
  void rect(int x, int y, int w, int h, uint8_t c) { add(E_RECT, x, y, w, h, c); }
  void marco(int x, int y, int w, int h, uint8_t c, uint8_t fondo, int8_t id = -1) { add(E_MARCO, x, y, w, h, c, fondo, id); }
  // texto centrado en [x, x+w) si w > 0
  void texto(const char* s, int x, int y, int w, uint8_t c, int esc = 2, int8_t id = -1) {
    if (nt >= 14) return;
    strncpy(textos[nt], s, sizeof textos[0] - 1);
    textos[nt][sizeof textos[0] - 1] = 0;
    int tw = letras57(textos[nt]) * 6 * esc - esc;
    int xx = w > 0 ? x + (w - tw) / 2 : x;
    Elemento& e = add(E_TEXTO, xx, y, tw, 7 * esc, c, 255, id);
    e.escala = (uint8_t)esc;
    e.texto = textos[nt++];
  }
  void icono(const Sprite& s, int x, int y, int esc, uint8_t c, uint8_t fondo, int8_t id) {
    Elemento& e = add(E_ICONO, x, y, s.w * esc, s.h * esc, c, fondo, id);
    e.escala = (uint8_t)esc;
    e.icono = &s;
  }
  void matriz(int x, int y) { add(E_MATRIZ, x, y, MW * DOT, MH * DOT, C_PUNTO); }
  void zona(int x, int y, int w, int h, int8_t id) { add(E_ZONA, x, y, w, h, 0, 255, id); }   // solo tactil

  // que hay en (x, y) para el tactil: el ultimo elemento tocable que lo contiene (con margen)
  int toca(int x, int y) const {
    for (int k = n - 1; k >= 0; k--) {
      const Elemento& e = el[k];
      if (e.id < 0) continue;
      if (x >= e.x - 4 && x < e.x + e.w + 4 && y >= e.y - 4 && y < e.y + e.h + 4) return e.id;
    }
    return -1;
  }

  // Pinta las filas [y0, y0+h) de la pantalla en buf (un indice de color por pixel, SW por fila)
  void pinta(uint8_t* buf, int y0, int h) const {
    memset(buf, C_FONDO, (size_t)SW * h);
    for (int k = 0; k < n; k++) {
      const Elemento& e = el[k];
      int ya = e.y > y0 ? e.y : y0, yb = e.y + e.h < y0 + h ? e.y + e.h : y0 + h;
      if (ya >= yb || e.tipo == E_ZONA) continue;
      for (int y = ya; y < yb; y++) {
        uint8_t* row = buf + (size_t)(y - y0) * SW;
        int ly = y - e.y;
        switch (e.tipo) {
          case E_RECT:
            for (int x = e.x; x < e.x + e.w; x++)
              if (x >= 0 && x < SW) row[x] = e.color;
            break;
          case E_MARCO: {   // rectangulo con esquinas recortadas y borde de 2 px
            for (int x = e.x; x < e.x + e.w; x++) {
              if (x < 0 || x >= SW) continue;
              int lx = x - e.x;
              int dx = lx < 3 ? 3 - lx : (lx >= e.w - 3 ? lx - (e.w - 4) : 0);
              int dy = ly < 3 ? 3 - ly : (ly >= e.h - 3 ? ly - (e.h - 4) : 0);
              if (dx + dy > 3) continue;   // esquina recortada
              bool borde = lx < 2 || ly < 2 || lx >= e.w - 2 || ly >= e.h - 2 || dx + dy == 3;
              if (borde) row[x] = e.color;
              else if (e.fondo != 255) row[x] = e.fondo;
            }
            break;
          }
          case E_TEXTO: {
            int fy = ly / e.escala;
            if (fy >= 7) break;
            const char* s = e.texto;
            int cx = e.x;
            while (*s) {
              const uint8_t* f;
              s += letra57(s, &f);
              for (int i = 0; i < 5; i++)
                if (f[fy] & (16 >> i))
                  for (int q = 0; q < e.escala; q++) {
                    int x = cx + i * e.escala + q;
                    if (x >= 0 && x < SW) row[x] = e.color;
                  }
              cx += 6 * e.escala;
            }
            break;
          }
          case E_ICONO: {
            int fy = ly / e.escala;
            const char* r = e.icono->f[fy];
            for (int x = e.x; x < e.x + e.w; x++) {
              if (x < 0 || x >= SW) continue;
              char c = r[(x - e.x) / e.escala];
              if (c == '#') row[x] = e.color;
              else if (e.fondo != 255) row[x] = e.fondo;
            }
            break;
          }
          case E_MATRIZ: {
            int my = ly / DOT, sy = ly % DOT;
            for (int x = e.x; x < e.x + e.w; x++) {
              if (x < 0 || x >= SW) continue;
              int lx = x - e.x, mx = lx / DOT, sx = lx % DOT;
              if (sx == DOT - 1 || sy == DOT - 1) {
                row[x] = noche ? C_LCD_NOCHE : C_LCD;
                continue;
              }
              bool on = lcd.p[my][mx];
              row[x] = noche ? (on ? C_PUNTO_NOCHE : C_LCD_NOCHE) : (on ? C_PUNTO : C_PUNTO_OFF);
            }
            break;
          }
        }
      }
    }
  }
};

}  // namespace chivi
