// Adafruit Feather ESP32-C6: LED rojo, NeoPixel y PWM de 1 kHz en el pin A0
void setup() {
  Serial.begin(115200);
  pinMode(LED_BUILTIN, OUTPUT);
  float f = signalSquare(A0, 1000);
  Serial.printf("PWM de %.0f Hz en A0 (GPIO %d)\n", f, A0);
}

void loop() {
  digitalWrite(LED_BUILTIN, HIGH);
  rgbLedWrite(RGB_BUILTIN, 0, 0, 80);   // NeoPixel azul
  delay(500);
  digitalWrite(LED_BUILTIN, LOW);
  rgbLedWrite(RGB_BUILTIN, 80, 0, 40);
  delay(500);
}
