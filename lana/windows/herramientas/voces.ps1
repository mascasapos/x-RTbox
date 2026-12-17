# Voces de prueba para la compilacion de L.A.N.A en Windows, con las voces del propio Windows (SAPI):
# un "dueno" (voz de hombre) que lee las 6 frases del registro y una frase de prueba, y un "intruso" (voz de mujer).
# Si hay una voz en castellano, tambien una orden en castellano para la voz a texto.
param([string]$salida = "voces")

Add-Type -AssemblyName System.Speech
New-Item -ItemType Directory -Force $salida | Out-Null
$dir = (Resolve-Path $salida).Path
$s = New-Object System.Speech.Synthesis.SpeechSynthesizer
$voces = @($s.GetInstalledVoices() | Where-Object { $_.Enabled } | ForEach-Object { $_.VoiceInfo })
foreach ($v in $voces) { Write-Output ("voz: " + $v.Name + " (" + $v.Culture.Name + ", " + $v.Gender + ")") }
if ($voces.Count -lt 2) { Write-Output "No hay dos voces: sin voces de prueba"; exit 0 }
$hombre = $voces | Where-Object { $_.Gender -eq 'Male' } | Select-Object -First 1
$mujer = $voces | Where-Object { $_.Gender -eq 'Female' } | Select-Object -First 1
if (-not $hombre -or -not $mujer) { $hombre = $voces[0]; $mujer = $voces[-1] }
Write-Output ("dueno: " + $hombre.Name + " · intruso: " + $mujer.Name)

$formato = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo 16000, ([System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen), ([System.Speech.AudioFormat.AudioChannel]::Mono)
function Di($voz, $texto, $fichero) {
    $s.SelectVoice($voz.Name)
    $s.SetOutputToWaveFile((Join-Path $dir $fichero), $formato)
    $s.Speak($texto)
    $s.SetOutputToNull()
}

$frases = @(
    "Lana, soy yo. A partir de ahora solo me haces caso a mi.",
    "Hoy quiero que me recuerdes las cosas importantes del dia.",
    "El viejo marinero guardaba un mapa bajo la almohada.",
    "Pon una alarma para manana a las siete y cuarto, por favor.",
    "Leeme los correos que han llegado esta tarde.",
    "Cuatro gatos grises juegan con un ovillo de lana amarilla."
)
for ($i = 0; $i -lt $frases.Count; $i++) { Di $hombre $frases[$i] ("dueno-reg" + ($i + 1) + ".wav") }
Di $hombre "Que tiempo va a hacer este fin de semana en Sevilla?" "dueno-pru.wav"
Di $mujer "Que tiempo va a hacer este fin de semana en Sevilla?" "intruso-pru.wav"
$es = $voces | Where-Object { $_.Culture.Name -like 'es-*' } | Select-Object -First 1
if ($es) { Di $es "Lana, pon un temporizador de cinco minutos." "es-pru.wav" }
Get-ChildItem $dir | ForEach-Object { Write-Output ($_.Name + "  " + $_.Length) }
