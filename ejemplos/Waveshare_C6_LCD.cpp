// Waveshare ESP32-C6-LCD-1.47: LED RGB que cambia de color y PWM de 1 kHz en el GPIO 0
// La foto de la pantalla se pone desde la app: boton IMAGEN EN LA PANTALLA.
// Pines de la pantalla (no se pueden usar): 6, 7, 14, 15, 21 y 22. USB: 12 y 13.

void setup() {
  Serial.begin(115200);
  float f = signalSquare(0, 1000);                // senal cuadrada de 1 kHz en el GPIO 0
  Serial.printf("PWM de %.0f Hz en el GPIO 0\n", f);
}

void loop() {
  rgbLedWrite(RGB_BUILTIN, 60, 0, 90);   // morado
  delay(500);
  rgbLedWrite(RGB_BUILTIN, 0, 80, 0);    // verde
  delay(500);
}
