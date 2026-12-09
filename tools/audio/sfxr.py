"""sfxr, the 8-bit sound-effect synth, ported to Python for Rune Raid's UI blips and chip layers.

Port of sfxr by Tomas Pettersson (DrPetter), https://www.drpetter.se/project_sfxr.html, MIT License:

  Copyright (c) 2007 Tomas Pettersson
  Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
  documentation files (the "Software"), to deal in the Software without restriction, including without limitation
  the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
  permit persons to whom the Software is furnished to do so, subject to the following conditions: The above
  copyright notice and this permission notice shall be included in all copies or substantial portions of the
  Software. THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED.

A sound is a preset name (one of sfxr's generators: pickup, laser, explosion, powerup, hit, jump, blip) plus optional
parameter overrides. The seed drives the generator's random choices and the noise, so (preset, overrides, seed)
always renders the same samples: a take is reproducible from what the set file records.
"""
from __future__ import annotations

import math
import random

import numpy as np

SQUARE, SAW, SINE, NOISE = 0, 1, 2, 3


def _defaults() -> dict:
    return dict(wave_type=SQUARE, base_freq=0.3, freq_limit=0.0, freq_ramp=0.0, freq_dramp=0.0, duty=0.0,
                duty_ramp=0.0, vib_strength=0.0, vib_speed=0.0, env_attack=0.0, env_sustain=0.3, env_punch=0.0,
                env_decay=0.4, lpf_resonance=0.0, lpf_freq=1.0, lpf_ramp=0.0, hpf_freq=0.0, hpf_ramp=0.0,
                pha_offset=0.0, pha_ramp=0.0, repeat_speed=0.0, arp_speed=0.0, arp_mod=0.0, volume=0.5)


def _gen(preset: str, rnd: random.Random) -> dict:
    """sfxr's generator buttons, as in the original."""
    p = _defaults()
    r = rnd.random
    if preset == "pickup":
        p.update(base_freq=0.4 + r() * 0.5, env_attack=0.0, env_sustain=r() * 0.1, env_decay=0.1 + r() * 0.4,
                 env_punch=0.3 + r() * 0.3)
        if rnd.randrange(2):
            p.update(arp_speed=0.5 + r() * 0.2, arp_mod=0.2 + r() * 0.4)
    elif preset == "laser":
        p["wave_type"] = rnd.randrange(3)
        if p["wave_type"] == SINE and rnd.randrange(2):
            p["wave_type"] = rnd.randrange(2)
        p.update(base_freq=0.5 + r() * 0.5)
        p["freq_limit"] = max(0.2, p["base_freq"] - 0.2 - r() * 0.6)
        p["freq_ramp"] = -0.15 - r() * 0.2
        if rnd.randrange(3) == 0:
            p.update(base_freq=0.3 + r() * 0.6, freq_limit=r() * 0.1, freq_ramp=-0.35 - r() * 0.3)
        if rnd.randrange(2):
            p.update(duty=r() * 0.5, duty_ramp=r() * 0.2)
        else:
            p.update(duty=0.4 + r() * 0.5, duty_ramp=-r() * 0.7)
        p.update(env_attack=0.0, env_sustain=0.1 + r() * 0.2, env_decay=r() * 0.4)
        if rnd.randrange(2):
            p["env_punch"] = r() * 0.3
        if rnd.randrange(3) == 0:
            p.update(pha_offset=r() * 0.2, pha_ramp=-r() * 0.2)
        if rnd.randrange(2):
            p["hpf_freq"] = r() * 0.3
    elif preset == "explosion":
        p["wave_type"] = NOISE
        if rnd.randrange(2):
            p.update(base_freq=0.1 + r() * 0.4, freq_ramp=-0.1 + r() * 0.4)
        else:
            p.update(base_freq=0.2 + r() * 0.7, freq_ramp=-0.2 - r() * 0.2)
        p["base_freq"] *= p["base_freq"]
        if rnd.randrange(5) == 0:
            p["freq_ramp"] = 0.0
        if rnd.randrange(3) == 0:
            p["repeat_speed"] = 0.3 + r() * 0.5
        p.update(env_attack=0.0, env_sustain=0.1 + r() * 0.3, env_decay=r() * 0.5)
        if rnd.randrange(2) == 0:
            p.update(pha_offset=-0.3 + r() * 0.9, pha_ramp=-r() * 0.3)
        p["env_punch"] = 0.2 + r() * 0.6
        if rnd.randrange(2):
            p.update(vib_strength=r() * 0.7, vib_speed=r() * 0.6)
        if rnd.randrange(3) == 0:
            p.update(arp_speed=0.6 + r() * 0.3, arp_mod=0.8 - r() * 1.6)
    elif preset == "powerup":
        if rnd.randrange(2):
            p["wave_type"] = SAW
        else:
            p["duty"] = r() * 0.6
        if rnd.randrange(2):
            p.update(base_freq=0.2 + r() * 0.3, freq_ramp=0.1 + r() * 0.4, repeat_speed=0.4 + r() * 0.4)
        else:
            p.update(base_freq=0.2 + r() * 0.3, freq_ramp=0.05 + r() * 0.2)
            if rnd.randrange(2):
                p.update(vib_strength=r() * 0.7, vib_speed=r() * 0.6)
        p.update(env_attack=0.0, env_sustain=r() * 0.4, env_decay=0.1 + r() * 0.4)
    elif preset == "hit":
        p["wave_type"] = rnd.randrange(3)
        if p["wave_type"] == SINE:
            p["wave_type"] = NOISE
        if p["wave_type"] == SQUARE:
            p["duty"] = r() * 0.6
        p.update(base_freq=0.2 + r() * 0.6, freq_ramp=-0.3 - r() * 0.4, env_attack=0.0, env_sustain=r() * 0.1,
                 env_decay=0.1 + r() * 0.2)
        if rnd.randrange(2):
            p["hpf_freq"] = r() * 0.3
    elif preset == "jump":
        p.update(wave_type=SQUARE, duty=r() * 0.6, base_freq=0.3 + r() * 0.3, freq_ramp=0.1 + r() * 0.2,
                 env_attack=0.0, env_sustain=0.1 + r() * 0.3, env_decay=0.1 + r() * 0.2)
        if rnd.randrange(2):
            p["hpf_freq"] = r() * 0.3
        if rnd.randrange(2):
            p["lpf_freq"] = 1.0 - r() * 0.6
    elif preset == "blip":
        p["wave_type"] = rnd.randrange(2)
        if p["wave_type"] == SQUARE:
            p["duty"] = r() * 0.6
        p.update(base_freq=0.2 + r() * 0.4, env_attack=0.0, env_sustain=0.1 + r() * 0.1, env_decay=r() * 0.2,
                 hpf_freq=0.1)
    else:
        raise ValueError(f"unknown sfxr preset {preset!r}; one of {PRESETS}")
    return p


PRESETS = ("pickup", "laser", "explosion", "powerup", "hit", "jump", "blip")


def params_for(spec: dict, seed: int) -> dict:
    """spec = {"preset": "blip", "params": {...overrides}}; the seed picks the generator's random choices."""
    p = _gen(spec.get("preset", "blip"), random.Random(seed))
    p.update(spec.get("params", {}))
    return p


def render(spec: dict, seed: int, rate: int = 44100) -> np.ndarray:
    """Render mono float32 samples at `rate` (sfxr synthesizes at 44.1 kHz with 8x oversampling)."""
    p = params_for(spec, seed)
    rnd = random.Random(seed * 7919 + 1)
    noise = [rnd.uniform(-1, 1) for _ in range(32)]
    phaser = [0.0] * 1024

    def reset(restart: bool):
        st = {}
        st["fperiod"] = 100.0 / (p["base_freq"] ** 2 + 0.001)
        st["fmaxperiod"] = 100.0 / (p["freq_limit"] ** 2 + 0.001)
        st["fslide"] = 1.0 - p["freq_ramp"] ** 3 * 0.01
        st["fdslide"] = -p["freq_dramp"] ** 3 * 0.000001
        st["square_duty"] = 0.5 - p["duty"] * 0.5
        st["square_slide"] = -p["duty_ramp"] * 0.00005
        if p["arp_mod"] >= 0:
            st["arp_mod"] = 1.0 - p["arp_mod"] ** 2 * 0.9
        else:
            st["arp_mod"] = 1.0 + p["arp_mod"] ** 2 * 10.0
        st["arp_time"] = 0
        st["arp_limit"] = int((1.0 - p["arp_speed"]) ** 2 * 20000 + 32)
        if p["arp_speed"] == 1.0:
            st["arp_limit"] = 0
        return st

    s = reset(False)
    # filters
    fltp = fltdp = fltphp = 0.0
    fltw = p["lpf_freq"] ** 3 * 0.1
    fltw_d = 1.0 + p["lpf_ramp"] * 0.0001
    fltdmp = min(5.0 / (1.0 + p["lpf_resonance"] ** 2 * 20.0) * (0.01 + fltw), 0.8)
    flthp = p["hpf_freq"] ** 2 * 0.1
    flthp_d = 1.0 + p["hpf_ramp"] * 0.0003
    # vibrato
    vib_phase, vib_speed, vib_amp = 0.0, p["vib_speed"] ** 2 * 0.01, p["vib_strength"] * 0.5
    # envelope
    env_length = [int(p["env_attack"] ** 2 * 100000), int(p["env_sustain"] ** 2 * 100000),
                  int(p["env_decay"] ** 2 * 100000)]
    env_stage, env_time = 0, 0
    # phaser
    fphase = p["pha_offset"] ** 2 * 1020.0 * (1 if p["pha_offset"] >= 0 else -1)
    fdphase = p["pha_ramp"] ** 2 * (1 if p["pha_ramp"] >= 0 else -1)
    ipp = 0
    # repeat
    rep_limit = int((1.0 - p["repeat_speed"]) ** 2 * 20000 + 32)
    if p["repeat_speed"] == 0.0:
        rep_limit = 0
    rep_time = 0
    phase = 0
    out = []
    playing = True
    while playing:
        rep_time += 1
        if rep_limit and rep_time >= rep_limit:
            rep_time = 0
            s = reset(True)
        s["arp_time"] += 1
        if s["arp_limit"] and s["arp_time"] >= s["arp_limit"]:
            s["arp_limit"] = 0
            s["fperiod"] *= s["arp_mod"]
        s["fslide"] += s["fdslide"]
        s["fperiod"] *= s["fslide"]
        if s["fperiod"] > s["fmaxperiod"]:
            s["fperiod"] = s["fmaxperiod"]
            if p["freq_limit"] > 0:
                break
        rfperiod = s["fperiod"]
        if vib_amp > 0:
            vib_phase += vib_speed
            rfperiod = s["fperiod"] * (1.0 + math.sin(vib_phase) * vib_amp)
        period = max(8, int(rfperiod))
        s["square_duty"] = min(0.5, max(0.0, s["square_duty"] + s["square_slide"]))
        env_time += 1
        if env_time > env_length[env_stage]:
            env_time = 0
            env_stage += 1
            if env_stage == 3:
                break
        L = max(env_length[env_stage], 1)
        if env_stage == 0:
            env_vol = env_time / L
        elif env_stage == 1:
            env_vol = 1.0 + (1.0 - env_time / L) ** 1.0 * 2.0 * p["env_punch"]
        else:
            env_vol = 1.0 - env_time / L
        fphase += fdphase
        iphase = min(abs(int(fphase)), 1023)
        if flthp_d != 1.0:
            flthp = min(max(flthp * flthp_d, 0.00001), 0.1)
        ssample = 0.0
        for _ in range(8):
            phase += 1
            if phase >= period:
                phase %= period
                if p["wave_type"] == NOISE:
                    noise = [rnd.uniform(-1, 1) for _ in range(32)]
            fp = phase / period
            w = p["wave_type"]
            if w == SQUARE:
                sample = 0.5 if fp < s["square_duty"] else -0.5
            elif w == SAW:
                sample = 1.0 - fp * 2
            elif w == SINE:
                sample = math.sin(fp * 2 * math.pi)
            else:
                sample = noise[phase * 32 // period]
            pp = fltp
            fltw = min(max(fltw * fltw_d, 0.0), 0.1)
            if p["lpf_freq"] != 1.0:
                fltdp += (sample - fltp) * fltw
                fltdp -= fltdp * fltdmp
            else:
                fltp = sample
                fltdp = 0.0
            fltp += fltdp
            fltphp += fltp - pp
            fltphp -= fltphp * flthp
            sample = fltphp
            phaser[ipp & 1023] = sample
            sample += phaser[(ipp - iphase + 1024) & 1023]
            ipp = (ipp + 1) & 1023
            ssample += sample * env_vol
        out.append(ssample / 8 * 2.0 * p["volume"])
        if len(out) > 44100 * 4:  # never longer than 4 s
            break
    samples = np.clip(np.asarray(out, dtype=np.float32), -1.0, 1.0)
    if rate != 44100:
        n = int(round(len(samples) * rate / 44100))
        samples = np.interp(np.linspace(0, len(samples) - 1, n), np.arange(len(samples)), samples).astype(np.float32)
    return samples
