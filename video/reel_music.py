"""Original 30 s soundtrack for the TrackR Reel, synthesized with numpy (no samples, no copyrighted music).

120 BPM, C minor-ish, punchy: a boom on every roast, a drop-out for "wait... it gets better", back in on the drop,
and the last bar leads back into the first so the Reel loops. Writes out/reel_music.wav.
"""
import wave
from pathlib import Path

import numpy as np

SR = 44100
TOTAL = 30.0
N = int(SR * TOTAL)
BEAT = 0.5
rng = np.random.default_rng(11)
ROASTS = [1.55, 4.75, 7.55, 10.55]
SILENT = (15.4, 16.6)          # "wait. it gets better"
OUTRO = 25.2


def note(n):
    return 440.0 * 2 ** ((n - 69) / 12)


def place(buf, start, sig, gain=1.0):
    i = int(round(start * SR))
    j = min(len(buf), i + len(sig))
    if i < len(buf):
        buf[i:j] += gain * sig[:j - i]


def band(x, lo=None, hi=None):
    f = np.fft.rfftfreq(len(x), 1 / SR)
    g = np.ones_like(f)
    if hi:
        g /= 1 + (f / hi) ** 4
    if lo:
        g /= 1 + (lo / np.maximum(f, 1)) ** 4
    return np.fft.irfft(np.fft.rfft(x) * g, len(x))


def tone(freq, dur, harm=(1, .5, .25, .12)):
    t = np.arange(int(dur * SR)) / SR
    return sum(a * np.sin(2 * np.pi * freq * k * t) for k, a in enumerate(harm, 1))


def muted(t):
    return SILENT[0] <= t < SILENT[1]


drums = np.zeros(N); bass = np.zeros(N); keys = np.zeros(N); fx = np.zeros(N)

# drums: four-on-the-floor kick, claps on 2 and 4, 16th hats with a little swing
for k in range(int(TOTAL / BEAT)):
    t0 = k * BEAT
    if muted(t0) or t0 >= TOTAL:
        continue
    n = int(0.35 * SR); t = np.arange(n) / SR
    place(drums, t0, np.sin(2 * np.pi * (50 + 90 * np.exp(-t * 35)) * t) * np.exp(-t * 9), 0.75)
    if k % 2 == 1:
        n = int(0.22 * SR); t = np.arange(n) / SR
        place(drums, t0, band(rng.standard_normal(n), lo=1000, hi=6000) * np.exp(-t * 20), 0.32)
    for h in range(4):
        th = t0 + h * BEAT / 4 + (0.015 if h % 2 else 0)
        if muted(th):
            continue
        n = int(0.05 * SR); t = np.arange(n) / SR
        place(drums, th, band(rng.standard_normal(n), lo=8000) * np.exp(-t * 90), 0.12 if h % 2 else 0.18)

# bass and keys: Cm - Ab - Eb - Bb, one bar each; offbeat bass stabs
PROG = [([60, 63, 67], 36), ([56, 60, 63], 32), ([55, 58, 63], 39), ([58, 62, 65], 34)]
for b in range(int(TOTAL / (4 * BEAT)) + 1):
    t0 = b * 4 * BEAT
    chord, root = PROG[b % 4]
    for k in range(8):
        tt = t0 + k * BEAT / 2
        if muted(tt) or tt >= TOTAL or k % 2 == 0:
            continue
        s = tone(note(root), 0.22, (1, .6, .3, .15))
        place(bass, tt, s * np.exp(-np.arange(len(s)) / SR * 9), 0.32)
    for k in (0, 3, 6):                                        # syncopated chord stabs
        tt = t0 + k * BEAT / 2
        if muted(tt) or tt >= TOTAL:
            continue
        for nn in chord:
            s = tone(note(nn + 12), 0.3, (1, .35, .12))
            place(keys, tt, s * np.exp(-np.arange(len(s)) / SR * 7), 0.05)

# a sub boom and a downward zap on every roast (the "got roasted" moment)
for r in ROASTS:
    n = int(1.2 * SR); t = np.arange(n) / SR
    place(fx, r, np.sin(2 * np.pi * (36 + 70 * np.exp(-t * 7)) * t) * np.exp(-t * 3.2), 0.95)
    zap = np.sin(2 * np.pi * (1600 * np.exp(-t * 9) + 120) * t) * np.exp(-t * 10)
    place(fx, r, zap[: int(0.4 * SR)], 0.10)
    place(fx, r - 0.35, band(rng.standard_normal(int(0.35 * SR)), lo=400, hi=7000) * np.linspace(0, 1, int(0.35 * SR)) ** 2, 0.18)

# "Not today" tap: a bright coin-like chime, then the counter ticks
for k, nn in enumerate([84, 88, 91]):
    s = tone(note(nn), 0.5, (1, .2)) * np.exp(-np.arange(int(0.5 * SR)) / SR * 7)
    place(fx, 14.15 + k * 0.08, s, 0.12)
for k in range(10):
    s = tone(note(96), 0.04, (1,)) * np.exp(-np.arange(int(0.04 * SR)) / SR * 80)
    place(fx, 14.5 + k * 0.07, s, 0.05)

# drop-out: tape-stop feel into near silence, two ticks, then a riser into the drop at 16.6
n = int(0.5 * SR); t = np.arange(n) / SR
place(fx, SILENT[0] - 0.05, np.sin(2 * np.pi * (220 * np.exp(-t * 4)) * t) * np.exp(-t * 4), 0.25)
for tt in (15.65, 15.95):
    s = tone(note(81), 0.06, (1,)) * np.exp(-np.arange(int(0.06 * SR)) / SR * 60)
    place(fx, tt, s, 0.15)
n = int(0.6 * SR); t = np.arange(n) / SR
place(fx, SILENT[1] - 0.6, band(rng.standard_normal(n), lo=600) * (t / 0.6) ** 2.5, 0.3)
n = int(1.4 * SR); t = np.arange(n) / SR
place(fx, SILENT[1], np.sin(2 * np.pi * (34 + 80 * np.exp(-t * 6)) * t) * np.exp(-t * 2.5), 0.95)

# whooshes on the feature cuts, and a hit for the logo
for tt in (19.6, 22.4):
    n = int(0.6 * SR); t = np.arange(n) / SR
    place(fx, tt - 0.3, band(rng.standard_normal(n), lo=500, hi=8000) * np.sin(np.pi * t / 0.6) ** 2, 0.16)
n = int(2 * SR); t = np.arange(n) / SR
place(fx, OUTRO, np.sin(2 * np.pi * (40 + 70 * np.exp(-t * 6)) * t) * np.exp(-t * 1.8), 0.85)

# mix: duck the bass and keys under each kick; light room reverb on keys and fx
duck = np.ones(N)
for k in range(int(TOTAL / BEAT)):
    i = int(k * BEAT * SR); n = int(0.18 * SR); j = min(N, i + n)
    duck[i:j] = np.minimum(duck[i:j], 1 - 0.5 * np.exp(-np.arange(j - i) / SR * 18))
ir_n = int(1.2 * SR)
ir = band(rng.standard_normal(ir_n) * np.exp(-np.arange(ir_n) / SR * 5), hi=7000)
src = keys + 0.4 * fx
size = 1 << int(np.ceil(np.log2(N + ir_n)))
wet = np.fft.irfft(np.fft.rfft(src, size) * np.fft.rfft(ir, size), size)[:N]
wet *= 0.6 * np.max(np.abs(src)) / (np.max(np.abs(wet)) + 1e-9)
mono = drums + (bass + keys) * duck + fx + 0.3 * wet
d = int(0.01 * SR)
left = mono + 0.2 * keys
right = mono.copy(); right[d:] += 0.2 * keys[:-d]
st = np.stack([left, right], 1)
st = np.tanh(st * 1.6) / np.tanh(1.6)
st *= 0.9 / np.max(np.abs(st))
out = Path(__file__).with_name("out") / "reel_music.wav"
out.parent.mkdir(exist_ok=True)
with wave.open(str(out), "wb") as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
    w.writeframes((st * 32767).astype("<i2").tobytes())
print("wrote", out)
