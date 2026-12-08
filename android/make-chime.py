# -*- coding: utf-8 -*-
"""生成一个柔和的提示音 chime.wav（44.1kHz 16bit 单声道）。"""
import math
import struct
import sys

sys.stdout.reconfigure(encoding='utf-8')

RATE = 44100
DURATION = 0.45
OUT = r"C:\Users\马\Documents\deepseek-harness\default-workspace\Evil-Shao\android\app\src\main\res\raw\chime.wav"

def tone(freq, t, amp):
    # 轻微包络：起音 8ms、衰减到结尾
    attack = min(1.0, t / 0.008)
    release = max(0.0, 1.0 - t / DURATION)
    return amp * attack * (release ** 1.6) * math.sin(2 * math.pi * freq * t)

frames = []
for i in range(int(RATE * DURATION)):
    t = i / RATE
    # 两个音叠一点：880Hz 主音 + 1320Hz 泛音，听着像“叮”
    v = tone(880.0, t, 0.55) + tone(1320.0, t, 0.22)
    v = max(-1.0, min(1.0, v))
    frames.append(int(v * 32000))

data = b"".join(struct.pack("<h", s) for s in frames)
header = b"RIFF" + struct.pack("<I", 36 + len(data)) + b"WAVEfmt "
header += struct.pack("<IHHIIHH", 16, 1, 1, RATE, RATE * 2, 2, 16)
header += b"data" + struct.pack("<I", len(data))

import os
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "wb") as fh:
    fh.write(header + data)
print("wrote", OUT, os.path.getsize(OUT), "bytes")