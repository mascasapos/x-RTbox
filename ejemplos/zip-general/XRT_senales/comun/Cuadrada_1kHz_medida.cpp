// Placa: todas (WROOM, ESP32 y ESP32-C6) · Pin 18 · Cuadrada · 1 kHz al 50 %
// Une el pin 18 con el 4 para medirla: la frecuencia sale por la consola cada segundo.
const int SALIDA = 18;
const int ENTRADA = 4;

void setup() {
  Serial.begin(115200);
  float f = signalSquare(SALIDA, 1000, 50);   // pin, Hz, ciclo de trabajo (%)
  Serial.printf("Cuadrada de %.1f Hz en el pin %d\n", f, SALIDA);
}

void loop() {
  float medida = frequencyRead(ENTRADA, 1000);   // cuenta flancos durante 1000 ms
  Serial.printf("Medido en el pin %d: %.1f Hz\n", ENTRADA, medida);
}
