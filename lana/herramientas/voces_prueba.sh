#!/usr/bin/env bash
# Voces sinteticas para probar la huella de voz de L.A.N.A (ffmpeg con flite).
# Seis "personas": cuatro voces distintas de flite y dos voces cambiadas de tono y de garganta.
# De cada una: 6 frases de registro (silencio de casa) y 8 de prueba con ruido, volumen, ecualizacion y ritmo distintos.
#   uso: voces_prueba.sh <carpeta>
set -eu
OUT=${1:-voces}
mkdir -p "$OUT"

REG=(
  "Lana, it is me. From now on you only listen to me."
  "Today I want you to remind me of the important things."
  "The old sailor kept a map under his pillow every night."
  "Please set an alarm for tomorrow at a quarter past seven."
  "Could you read me the emails that arrived this afternoon?"
  "Four grey cats are playing with a ball of yellow wool."
)
PRU=(
  "What is the weather going to be like this weekend?"
  "Send a message to Anna saying I will be late."
  "Turn the music down a little, it is too loud."
  "How many kilometres is it from Madrid to Valencia?"
  "Remind me to buy bread and milk on the way home."
  "Call my brother and tell him the dinner is at nine."
  "Open the calendar and look at what I have on Friday."
  "Switch on the torch, I cannot find my keys."
)
# variaciones de las frases de prueba: ruido (amplitud), volumen, ecualizador y ritmo
RUIDO=(0.004 0.012 0.02 0.008 0.03 0.006 0.015 0.01)
VOL=(0 -8 4 -4 -10 2 -6 0)
EQ=("highpass=f=120" "lowpass=f=5500" "equalizer=f=250:t=q:w=1:g=5" "equalizer=f=3000:t=q:w=1:g=-5" "highpass=f=200" "anull" "lowpass=f=4500" "equalizer=f=1200:t=q:w=1:g=4")
RITMO=(1.0 1.08 0.93 1.05 0.95 1.1 0.9 1.0)

# persona -> voz de flite y cambio de garganta (1.0 = sin cambio)
declare -A VOZ=([A]=awb [B]=rms [C]=slt [D]=kal16 [E]=awb [F]=slt)
declare -A GARGANTA=([A]=1.0 [B]=1.0 [C]=1.0 [D]=1.0 [E]=1.19 [F]=0.86)

habla() {   # habla <persona> <texto> <salida> <ruido> <volumen> <eq> <ritmo>
  local p=$1 t=$2 o=$3 r=$4 v=$5 eq=$6 rit=$7 g=${GARGANTA[$1]}
  t=${t//\'/}
  t=${t//,/\\,}
  local cambia="anull"
  if [ "$g" != "1.0" ]; then cambia="asetrate=16000*$g,aresample=16000,atempo=$(python3 -c "print(round(1/$g,4))")"; fi
  ffmpeg -nostdin -loglevel error -y -f lavfi -i "flite=text='$t':voice=${VOZ[$p]}" \
    -f lavfi -i "anoisesrc=color=pink:amplitude=$r:r=16000:seed=$RANDOM" \
    -filter_complex "[0:a]aresample=16000,$cambia,atempo=$rit,$eq,volume=${v}dB,adelay=350:all=1,apad=pad_dur=0.9[v];[v][1:a]amix=inputs=2:duration=first:normalize=0[s]" \
    -map "[s]" -ac 1 -ar 16000 -c:a pcm_s16le "$o"
}

for p in A B C D E F; do
  for i in "${!REG[@]}"; do habla $p "${REG[$i]}" "$OUT/$p-reg$((i+1)).wav" 0.002 0 anull 1.0; done
  for i in "${!PRU[@]}"; do habla $p "${PRU[$i]}" "$OUT/$p-pru$((i+1)).wav" "${RUIDO[$i]}" "${VOL[$i]}" "${EQ[$i]}" "${RITMO[$i]}"; done
done
ls "$OUT" | wc -l
