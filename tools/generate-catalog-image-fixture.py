"""Generate original abstract raster test artwork, no external images or libraries.
Fixture artwork is dedicated under CC0-1.0. It represents no actual device/configuration.
"""
from pathlib import Path
import struct
import zlib


def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff)


width, height = 96, 64
scanlines = bytearray()
for y in range(height):
    scanlines.append(0)
    for x in range(width):
        color = (238, 245, 252)
        if 16 <= x < 80 and 8 <= y < 48:
            color = (30, 65, 95)
        if 20 <= x < 76 and 12 <= y < 44:
            color = (70, 165, 210)
        if 40 <= x < 56 and 48 <= y < 54 or 30 <= x < 66 and 54 <= y < 58:
            color = (30, 65, 95)
        scanlines.extend(color)
png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
png += chunk(b'IDAT', zlib.compress(bytes(scanlines), 9)) + chunk(b'IEND', b'')
target = Path(__file__).resolve().parents[1] / 'src/test/resources/catalog-images/techzone-device.png'
target.parent.mkdir(parents=True, exist_ok=True)
target.write_bytes(png)
print(target)
