"""Genera los PNG del ícono (sin dependencias). Uso: python3 tools/make_icons.py
Debe coincidir con icons/icon.svg: ondas de radio 78 y 146, trazo 24, punto 28."""
import math, struct, zlib, os

RED, WHITE = (0xE4, 0x00, 0x2B), (255, 255, 255)
ARCS, STROKE, DOT = (78, 146), 24, 28
HALF = STROKE / 2

def is_white(u, v):  # coordenadas en el espacio 512x512 centrado en 0,0
    r = math.hypot(u, v)
    if r <= DOT:
        return True
    ang = math.degrees(math.atan2(abs(v), abs(u)))  # ángulo respecto al eje horizontal
    for R in ARCS:
        if abs(r - R) <= HALF and ang <= 45:
            return True
        # extremos redondeados
        e = R * math.cos(math.radians(45))
        for sx in (-1, 1):
            for sy in (-1, 1):
                if math.hypot(u - sx * e, v - sy * e) <= HALF:
                    return True
    return False

def png(path, n, ss=4):
    rows = []
    for y in range(n):
        row = bytearray([0])
        for x in range(n):
            hit = sum(is_white(((x + (i + .5) / ss) / n) * 512 - 256, ((y + (j + .5) / ss) / n) * 512 - 256)
                      for i in range(ss) for j in range(ss))
            a = hit / (ss * ss)
            row += bytes(round(RED[k] * (1 - a) + WHITE[k] * a) for k in range(3))
        rows.append(bytes(row))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    data = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", n, n, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))
    with open(path, "wb") as f:
        f.write(data)
    print("✓", path)

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
for n in (180, 192, 512):
    png(f"{root}/icons/icon-{n}.png", n)
for d, n in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144)):
    png(f"{root}/android-version/res/mipmap-{d}/ic_launcher.png", n)
