#!/usr/bin/env python3
"""Comprueba un ZIP general de X-RTbox sin placa: pasa cada programa por el interprete MiniC en el PC.

Uso: python3 herramientas/probar_zip.py XRT_algo.zip
Extensiones: .pcp ESP32 WROOM, .pcn ESP32, .pca ESP32-C6, .pce ESP32-32E, .cpp/.ino todas.
"""
import os, subprocess, sys, tempfile, zipfile

AQUI = os.path.dirname(os.path.abspath(__file__))
FW = os.path.join(AQUI, '..', 'esp32', 'XRTboxESP32')
PLACA = {'.pcp': 'wroom', '.pcn': 'esp32', '.pca': 'c6', '.pce': 'e32', '.cpp': 'c6', '.ino': 'c6'}

def main():
    if len(sys.argv) != 2:
        print(__doc__); sys.exit(2)
    tmp = tempfile.mkdtemp()
    exe = os.path.join(tmp, 'prueba_minic')
    subprocess.run(['g++', '-O1', '-std=c++17', '-I', FW, os.path.join(AQUI, 'prueba_minic.cpp'),
                    os.path.join(FW, 'MiniC.cpp'), '-o', exe], check=True)
    fallos = 0
    with zipfile.ZipFile(sys.argv[1]) as z:
        for n in z.namelist():
            ext = os.path.splitext(n)[1].lower()
            if n.endswith('/') or ext not in PLACA or '__MACOSX' in n:
                continue
            d = z.read(n)
            if len(d) > 32 * 1024:
                print('MAL', n, 'pasa de 32 KB'); fallos += 1; continue
            f = os.path.join(tmp, 'p' + ext)
            open(f, 'wb').write(d)
            r = subprocess.run([exe, PLACA[ext], f], capture_output=True, text=True, timeout=20)
            linea = (r.stdout.strip().splitlines() or ['?'])[0].replace(f, n)
            print(('OK  ' if r.returncode == 0 else 'MAL ') + n + ('' if r.returncode == 0 else ' -> ' + linea))
            fallos += r.returncode != 0
    print('Todo bien' if fallos == 0 else f'{fallos} con fallos')
    sys.exit(1 if fallos else 0)

if __name__ == '__main__':
    main()
