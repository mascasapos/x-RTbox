# Frases de voces reales para probar la huella: free-spoken-digit-dataset (6 hombres, cifras sueltas a 8 kHz)
# unidas de 5 en 5, a 16 kHz, con ruido rosa, volumen y filtros distintos en las de prueba.
#   uso: python3 voces_reales.py <carpeta fsdd/recordings> <salida>
import numpy as np, scipy.io.wavfile as w, scipy.signal as sg, random, os, sys
random.seed(3); np.random.seed(3)
src=sys.argv[1]; out=sys.argv[2]; os.makedirs(out, exist_ok=True)
gente=['george','jackson','lucas','nicolas','theo','yweweler']
def lee(d,s,r):
    sr,x=w.read(f'{src}/{d}_{s}_{r}.wav'); x=x.astype(np.float64)
    if x.ndim>1: x=x[:,0]
    return sg.resample_poly(x,2,1)
def rosa(n,amp):
    b,a=[0.049922035,-0.095993537,0.050612699,-0.004408786],[1,-2.494956002,2.017265875,-0.522189400]
    y=sg.lfilter(b,a,np.random.randn(n)); return y/np.std(y)*amp
def frase(s,reps,ruido,vol,eq):
    partes=[np.zeros(int(0.35*16000))]
    for k in range(5):
        partes.append(lee(random.randint(0,9),s,random.choice(reps))); partes.append(np.zeros(int(random.uniform(0.05,0.15)*16000)))
    partes.append(np.zeros(int(0.9*16000)))
    x=np.concatenate(partes)
    x=x/np.max(np.abs(x))*8000*10**(vol/20)
    if eq=='hp': x=sg.lfilter(*sg.butter(2,200/8000,'high'),x)
    if eq=='lp': x=sg.lfilter(*sg.butter(4,3200/8000,'low'),x)
    x=x+rosa(len(x),ruido)
    return np.clip(x,-32768,32767).astype(np.int16)
for s in gente:
    for i in range(6): w.write(f'{out}/{s}-reg{i+1}.wav',16000,frase(s,range(0,25),8,0,None))
    conf=[(8,0,None),(60,-6,None),(150,0,'hp'),(30,4,None),(300,-8,None),(20,0,'lp'),(100,-3,'hp'),(15,2,None)]
    for i,(r,v,e) in enumerate(conf): w.write(f'{out}/{s}-pru{i+1}.wav',16000,frase(s,range(25,50),r,v,e))
print(len(os.listdir(out)))
