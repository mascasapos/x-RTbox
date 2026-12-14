#!/usr/bin/env python3
"""Arranca una imagen de firmware X-RTbox en el QEMU de Espressif (ESP32 clasico),
guarda lo que dice por el puerto serie, le manda el saludo de la app ('I') y
comprueba que contesta con su estado ('T'). Si se cuelga, traduce el Backtrace.

Uso: qemu_arranque.py <qemu-system-xtensa> <imagen.bin> <programa.elf> <addr2line> <nombre> [segundos]
"""
import os, re, socket, subprocess, sys, time

qemu, img, elf, a2l, name = sys.argv[1:6]
secs = int(sys.argv[6]) if len(sys.argv) > 6 else 60
port = 5555 + (abs(hash(name)) % 1000)
cmd = [qemu, '-nographic', '-machine', 'esp32', '-drive', f'file={img},if=mtd,format=raw',
       '-global', 'driver=timer.esp32.timg,property=wdt_disable,value=true',
       '-serial', f'tcp:127.0.0.1:{port},server=on,wait=on', '-monitor', 'none']
print('$', ' '.join(cmd), flush=True)
q = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
s = None
for _ in range(100):
    try:
        s = socket.create_connection(('127.0.0.1', port), timeout=1)
        break
    except OSError:
        time.sleep(0.1)
if s is None:
    print('No se pudo conectar con el puerto serie de QEMU'); q.kill(); print(q.stdout.read().decode(errors='replace')); sys.exit(2)
s.settimeout(0.2)
out = b''
t0 = time.time()
next_hello = t0 + 8
got_t = False
while time.time() - t0 < secs:
    try:
        d = s.recv(65536)
        if not d:
            break
        out += d
    except socket.timeout:
        pass
    if b'\x1eT' in out and not got_t:
        got_t = True
    if time.time() > next_hello:
        next_hello = time.time() + 2
        try:
            s.sendall(b'\x1eI\n')
        except OSError:
            break
    if q.poll() is not None:
        break
    if b'|S2,' in out or out.count(b'|S1,') >= 2:   # ya en modo seguro estable: suficiente
        break
try:
    s.close()
except Exception:
    pass
q.kill()
text = out.decode('latin1').replace('\x1e', '<1E>')
log = f'qemu-{name}.log'
open(log, 'w').write(text)
print(f'===== {name}: {len(out)} bytes por el puerto serie =====')
print(text[-12000:])
# Backtrace -> lineas del codigo
bts = re.findall(r'Backtrace:((?:\s*0x[0-9a-fA-F]+:0x[0-9a-fA-F]+)+)', text)
for bt in bts[:3]:
    addrs = re.findall(r'(0x[0-9a-fA-F]+):0x', bt)
    print('----- Backtrace -----')
    try:
        print(subprocess.run([a2l, '-pfiaC', '-e', elf] + addrs, capture_output=True, text=True).stdout)
    except Exception as e:
        print('addr2line:', e)
resets = len(re.findall(r'rst:0x', text))
ts = sorted(set(re.findall(r'<1E>(T[^\n]*)', text)))
print('Estados T recibidos:', ts)
print(f'RESULTADO {name}: contesta_T={got_t} reinicios={resets} panico={"Guru Meditation" in text}')
