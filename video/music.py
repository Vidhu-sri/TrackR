"""Original soundtrack for the TrackR film, synthesized from scratch with numpy (no samples, no copyrighted music).

A minor, 96 BPM. Drone + riser under the hook, an impact when the phone lands, then pads, bass, soft kick,
hats and a plucked arpeggio; whooshes on scene changes. Writes out/music.wav (44.1 kHz stereo, 16-bit).
"""
import wave
from pathlib import Path

import numpy as np

SR = 44100
TOTAL = 80.0
N = int(SR * TOTAL)
BEAT = 60 / 96
BAR = 4 * BEAT
DROP = 4.4                       # the phone lands: the groove starts here
rng = np.random.default_rng(7)
t_all = np.arange(N) / SR


def note(n):                      # MIDI note -> Hz
    return 440.0 * 2 ** ((n - 69) / 12)


def place(buf, start, sig, gain=1.0):
    i = int(start * SR)
    if i >= len(buf) or i + len(sig) <= 0:
        return
    j = min(len(buf), i + len(sig))
    buf[max(i, 0):j] += gain * sig[max(0, -i):j - i]


def fft_filter(x, lo=None, hi=None):
    """Zero-phase band filter in the frequency domain with soft edges."""
    f = np.fft.rfftfreq(len(x), 1 / SR)
    X = np.fft.rfft(x)
    g = np.ones_like(f)
    if hi:
        g *= 1 / (1 + (f / hi) ** 4)
    if lo:
        g *= 1 / (1 + (lo / np.maximum(f, 1)) ** 4)
    return np.fft.irfft(X * g, len(x))


def tone(freq, dur, harmonics=(1, .5, .25, .12), detune=0.0):
    t = np.arange(int(dur * SR)) / SR
    out = np.zeros_like(t)
    for k, a in enumerate(harmonics, start=1):
        out += a * np.sin(2 * np.pi * freq * k * (1 + detune) * t)
    return out


def env(n, a=0.01, r=0.2, dur=None):
    t = np.arange(n) / SR
    d = dur or n / SR
    e = np.minimum(1, t / max(a, 1e-4))
    rel = np.clip((d - t) / max(r, 1e-4), 0, 1)
    return e * rel


# ---------- parts ----------
pad = np.zeros(N); bass = np.zeros(N); drums = np.zeros(N); pluck = np.zeros(N); fx = np.zeros(N)

# hook: low drone and a slow heartbeat, then a riser into the drop
drone = (tone(note(45), DROP + 0.5, (1, .35, .12)) + 0.6 * tone(note(52), DROP + 0.5, (1, .3)))
drone *= np.minimum(1, np.arange(len(drone)) / (SR * 1.5)) * np.clip((DROP + 0.5 - np.arange(len(drone)) / SR) / 0.5, 0, 1)
place(pad, 0, drone, 0.13)
for k in range(int(DROP / (BEAT * 2))):
    tt = 0.3 + k * BEAT * 2
    n = int(0.45 * SR); t = np.arange(n) / SR
    hb = np.sin(2 * np.pi * (55 + 30 * np.exp(-t * 25)) * t) * np.exp(-t * 9)
    place(drums, tt, hb, 0.35)
rise_d = 1.3
n = int(rise_d * SR); t = np.arange(n) / SR
noise = rng.standard_normal(n)
riser = fft_filter(noise, lo=800) * (t / rise_d) ** 2.2 * 0.25
riser += 0.12 * np.sin(2 * np.pi * (200 * t + 900 * t ** 2 / (2 * rise_d))) * (t / rise_d) ** 2
place(fx, DROP - rise_d, riser)

# impact on the drop
n = int(2.2 * SR); t = np.arange(n) / SR
boom = np.sin(2 * np.pi * (38 + 60 * np.exp(-t * 6)) * t) * np.exp(-t * 2.2)
burst = fft_filter(rng.standard_normal(n), hi=2500) * np.exp(-t * 7) * 0.5
place(fx, DROP, boom * 0.9 + burst * 0.6)

# chords: Am7, Fmaj7, C, G (one bar each), from the drop to the end
CHORDS = [[57, 60, 64, 67], [53, 57, 60, 64], [48, 55, 60, 64], [55, 59, 62, 67]]
ROOTS = [33, 29, 36, 31]
ARP = [[69, 72, 76, 79, 76, 72, 69, 67], [65, 69, 72, 76, 72, 69, 65, 64], [64, 67, 72, 76, 72, 67, 64, 60], [62, 67, 71, 74, 71, 67, 62, 59]]
bars = int((TOTAL - DROP) / BAR) + 1
for b in range(bars):
    t0 = DROP + b * BAR
    ci = b % 4
    for nn in CHORDS[ci]:
        for det in (-0.0025, 0.0025):
            s = tone(note(nn), BAR + 0.6, (1, .45, .2, .08), det)
            place(pad, t0, s * env(len(s), a=0.5, r=0.8), 0.045)
    s = tone(note(ROOTS[ci]), BAR, (1, .5, .15))
    for k in range(4):                                     # bass pulses on the beat, ducked under the kick
        seg = s[int(k * BEAT * SR):int((k + 1) * BEAT * SR)]
        ee = np.minimum(1, np.arange(len(seg)) / (SR * 0.06)) * np.exp(-np.arange(len(seg)) / SR * 2.0)
        place(bass, t0 + k * BEAT, seg * ee, 0.22)
    if t0 < 72.8:                                          # drums and arpeggio until the outro
        for k in range(4):
            if k in (0, 2):
                n = int(0.4 * SR); t = np.arange(n) / SR
                kick = np.sin(2 * np.pi * (48 + 70 * np.exp(-t * 32)) * t) * np.exp(-t * 7.5)
                place(drums, t0 + k * BEAT, kick, 0.55)
            n = int(0.08 * SR); t = np.arange(n) / SR
            hat = fft_filter(rng.standard_normal(n), lo=7000) * np.exp(-t * 60)
            place(drums, t0 + k * BEAT + BEAT / 2, hat, 0.10)
            if k == 3 and b % 2 == 1:
                n = int(0.25 * SR); t = np.arange(n) / SR
                clap = fft_filter(rng.standard_normal(n), lo=900, hi=5000) * np.exp(-t * 18)
                place(drums, t0 + k * BEAT, clap, 0.16)
        if b >= 1:
            for k, nn in enumerate(ARP[ci]):
                s = tone(note(nn), 0.6, (1, .3, .12, .05))
                place(pluck, t0 + k * BEAT / 2, s * np.exp(-np.arange(len(s)) / SR * 6.5), 0.07)

# whooshes when the phone moves to a new scene
for tt in [8.6, 12.0, 19.0, 24.8, 34.6, 42.6, 50.0, 55.8, 60.2, 67.0, 72.8]:
    d = 0.9; n = int(d * SR); t = np.arange(n) / SR
    w = fft_filter(rng.standard_normal(n), lo=300, hi=6000) * np.sin(np.pi * t / d) ** 2
    place(fx, tt - 0.45, w, 0.13)
# soft ticks when callouts pop out
for tt in [13.2, 14.0, 14.8, 20.4, 21.2, 21.9, 39.6, 40.4, 46.2, 46.8, 47.4, 61.4, 62.2, 68.6, 69.4]:
    s = tone(note(88), 0.18, (1, .2)) * np.exp(-np.arange(int(0.18 * SR)) / SR * 30)
    place(fx, tt, s, 0.05)
# final chord swell and a soft hit for the logo
for nn in [45, 57, 60, 64, 69]:
    s = tone(note(nn), 7.0, (1, .4, .15))
    place(pad, 73.6, s * env(len(s), a=0.3, r=5.0), 0.06)
n = int(3 * SR); t = np.arange(n) / SR
place(fx, 73.6, np.sin(2 * np.pi * (42 + 40 * np.exp(-t * 5)) * t) * np.exp(-t * 1.6), 0.6)

# ---------- mix ----------
wet_src = pad + pluck * 1.2 + fx * 0.5
ir_n = int(2.2 * SR)
ir = rng.standard_normal(ir_n) * np.exp(-np.arange(ir_n) / SR * 3.0)
ir = fft_filter(ir, hi=6000)
size = 1 << int(np.ceil(np.log2(N + ir_n)))
wet = np.fft.irfft(np.fft.rfft(wet_src, size) * np.fft.rfft(ir, size), size)[:N]
wet *= 0.9 * np.max(np.abs(wet_src)) / (np.max(np.abs(wet)) + 1e-9)

# sidechain: duck pads and bass under each kick
duck = np.ones(N)
for b in range(bars):
    t0 = DROP + b * BAR
    if t0 >= 72.8:
        break
    for k in (0, 2):
        i = int((t0 + k * BEAT) * SR); n = int(0.3 * SR)
        j = min(N, i + n)
        duck[i:j] = np.minimum(duck[i:j], 1 - 0.45 * np.exp(-np.arange(j - i) / SR * 10))

left = (pad * duck + bass * duck + drums + pluck + fx) + 0.35 * wet
right = left.copy()
# a little width: pluck and wet slightly offset between channels
d = int(0.012 * SR)
right[d:] += 0.15 * (pluck[:-d] + 0.35 * wet[:-d])
left += 0.15 * (pluck + 0.35 * wet)
fade_in = np.clip(t_all / 0.4, 0, 1)
fade_out = np.clip((TOTAL - t_all) / 2.5, 0, 1)
st = np.stack([left, right], 1) * (fade_in * fade_out)[:, None]
st = np.tanh(st * 1.4) / np.tanh(1.4)
st *= 0.89 / np.max(np.abs(st))
out = Path(__file__).with_name("out") / "music.wav"
out.parent.mkdir(exist_ok=True)
with wave.open(str(out), "wb") as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
    w.writeframes((st * 32767).astype("<i2").tobytes())
print("wrote", out, f"{TOTAL:.0f}s")
