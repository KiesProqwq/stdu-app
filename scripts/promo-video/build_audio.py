"""Build the 16.50s master stereo soundtrack for STDU Campus promo video:
- Clean Chinese voiceover (Edge TTS zh-CN-YunxiNeural)
- Warm, restrained ambient electric-piano chord bed (-23 dB under speech)
- Crisp, tactile UI micro-SFX synced to wheel spin, landing chime, color switches & sheet slide
"""
import os
from pathlib import Path
import wave
import subprocess
import numpy as np

SR = 48000
DURATION = 16.50
N = int(SR * DURATION)

PROMO_DIR = Path(__file__).resolve().parent
WORKDIR_FILE = PROMO_DIR / "workdir.txt"
WORKDIR = PROMO_DIR / (WORKDIR_FILE.read_text(encoding="utf-8-sig").strip() if WORKDIR_FILE.exists() else "work")
SCRATCH_AUDIO = WORKDIR / "audio"
OUT_WAV = os.path.join(SCRATCH_AUDIO, "master_audio.wav")


def load_mono_wav(path: str) -> np.ndarray:
    with wave.open(path, "rb") as wf:
        assert wf.getframerate() == SR, f"Expected {SR}Hz, got {wf.getframerate()}"
        raw = np.frombuffer(wf.readframes(wf.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0
        if wf.getnchannels() == 2:
            raw = raw.reshape(-1, 2).mean(axis=1)
    return raw


def add_stereo(buf: np.ndarray, sig: np.ndarray, t_sec: float, gain: float = 1.0, pan: float = 0.0):
    """Mix mono signal into stereo buffer [N, 2] at t_sec with pan in [-1, 1]."""
    idx = int(round(t_sec * SR))
    if idx >= N or idx + len(sig) <= 0:
        return
    src_start = max(0, -idx)
    dst_start = max(0, idx)
    length = min(len(sig) - src_start, N - dst_start)
    seg = sig[src_start : src_start + length] * gain
    l_gain = np.cos((pan + 1.0) * np.pi / 4.0) * np.sqrt(2.0) * 0.7071
    r_gain = np.sin((pan + 1.0) * np.pi / 4.0) * np.sqrt(2.0) * 0.7071
    buf[dst_start : dst_start + length, 0] += seg * l_gain
    buf[dst_start : dst_start + length, 1] += seg * r_gain


def synth_ep_note(freq: float, dur: float, vel: float = 1.0) -> np.ndarray:
    """Warm mellow Rhodes-like electric piano note (fundamental + soft 2nd/3rd harmonics)."""
    n = int(SR * dur)
    t = np.arange(n, dtype=np.float32) / SR
    attack = 1.0 - np.exp(-t / 0.014)
    decay = np.exp(-t / (dur * 0.55))
    release = np.clip((dur - t) / 0.08, 0.0, 1.0)
    env = attack * decay * release
    # Subtle warm tine on attack
    tine = 0.08 * np.sin(2 * np.pi * freq * 3.0 * t) * np.exp(-t / 0.07)
    body = (
        1.00 * np.sin(2 * np.pi * freq * t)
        + 0.22 * np.sin(2 * np.pi * freq * 2.0 * t) * np.exp(-t / 0.45)
        + 0.05 * np.sin(2 * np.pi * freq * 4.0 * t) * np.exp(-t / 0.18)
    )
    return (body + tine) * env * vel * 0.25


def synth_bgm() -> np.ndarray:
    """Restrained, clean modern campus-tech ambient bed (Cmaj9 -> Am9 -> Fmaj9 -> G6 -> Cmaj9)."""
    bed = np.zeros((N, 2), dtype=np.float32)
    chords = [
        # (start_sec, duration, [freqs_hz], pan_spread)
        (0.00, 3.80, [130.81, 196.00, 246.94, 293.66, 329.63], 0.25),   # Cmaj9
        (3.55, 3.85, [110.00, 164.81, 220.00, 246.94, 329.63], -0.20),  # Am9
        (7.10, 4.10, [174.61, 220.00, 261.63, 329.63, 392.00], 0.20),   # Fmaj9 (Palette act lift!)
        (11.00, 3.60, [196.00, 246.94, 293.66, 329.63, 440.00], -0.25), # G6add9
        (14.30, 2.20, [130.81, 261.63, 329.63, 392.00, 493.88], 0.0),   # Cmaj7 resolve
    ]
    for start, dur, freqs, spread in chords:
        for i, f in enumerate(freqs):
            pan = spread * ((i / max(1, len(freqs) - 1)) * 2.0 - 1.0)
            # Gentle arpeggiated strum (28ms spacing)
            note = synth_ep_note(f, dur, vel=0.85 if i == 0 else 0.65)
            add_stereo(bed, note, start + i * 0.028, gain=0.22, pan=pan)

    # Very gentle rhythmic muted pluck pulse (quarter note every 0.55s, subtle warmth)
    pulse_notes = [523.25, 659.25, 587.33, 659.25, 493.88, 659.25, 587.33, 523.25]
    for k in range(28):
        t = 0.25 + k * 0.55
        if t > 15.2:
            break
        f = pulse_notes[k % len(pulse_notes)]
        n = int(SR * 0.18)
        tt = np.arange(n, dtype=np.float32) / SR
        sig = np.sin(2 * np.pi * f * tt) * np.exp(-tt / 0.045) * (1 - np.exp(-tt / 0.004))
        add_stereo(bed, sig, t, gain=0.022, pan=0.28 if k % 2 == 0 else -0.28)

    # Gentle fade-in (0.3s) and smooth outro fade-out (15.6s..16.5s)
    t_all = np.arange(N, dtype=np.float32) / SR
    fade_in = np.clip(t_all / 0.30, 0.0, 1.0)
    fade_out = np.clip((DURATION - t_all) / 0.85, 0.0, 1.0) ** 1.4
    bed *= (fade_in * fade_out)[:, None]
    return bed


def synth_tick(freq: float = 1350.0, dur: float = 0.022) -> np.ndarray:
    """Crisp mechanical ratchet tick for wheel peg & UI haptic tap."""
    n = int(SR * dur)
    t = np.arange(n, dtype=np.float32) / SR
    f_sweep = freq * np.exp(-t * 28.0)
    phase = 2 * np.pi * np.cumsum(f_sweep) / SR
    env = np.exp(-t / 0.0045) * (1.0 - np.exp(-t / 0.0006))
    return np.sin(phase) * env


def synth_pop(f0: float = 420.0, f1: float = 760.0, dur: float = 0.075) -> np.ndarray:
    """Silky iOS-like bubble pop for color swatch switches & card pops."""
    n = int(SR * dur)
    t = np.arange(n, dtype=np.float32) / SR
    freq = f0 + (f1 - f0) * (1.0 - np.exp(-t / 0.018))
    phase = 2 * np.pi * np.cumsum(freq) / SR
    env = np.exp(-t / 0.022) * (1.0 - np.exp(-t / 0.002))
    return np.sin(phase) * env


def synth_swoosh(dur: float = 0.36, f_lo: float = 280.0, f_hi: float = 1100.0) -> np.ndarray:
    """Smooth frosted-glass air swoosh (bandpassed pink-ish sweep)."""
    n = int(SR * dur)
    t = np.arange(n, dtype=np.float32) / SR
    rng = np.random.default_rng(42)
    noise = rng.standard_normal(n).astype(np.float32)
    # Simple moving-average smoothing to remove harsh highs
    k = 18
    smooth = np.convolve(noise, np.ones(k, dtype=np.float32) / k, mode="same")
    # Modulate with rising soft sine tone for crystalline glass feel
    freq = f_lo + (f_hi - f_lo) * (t / dur) ** 0.7
    tone = np.sin(2 * np.pi * np.cumsum(freq) / SR)
    env = np.sin(np.pi * (t / dur)) ** 1.6
    return (smooth * 0.45 + tone * 0.16) * env


def synth_chime() -> np.ndarray:
    """Warm two-note celebratory marimba chime on wheel landing."""
    out = np.zeros(int(SR * 0.85), dtype=np.float32)
    for offset, f in [(0.0, 1046.50), (0.085, 1318.51), (0.17, 1567.98)]:
        n = int(SR * 0.55)
        t = np.arange(n, dtype=np.float32) / SR
        s = (np.sin(2 * np.pi * f * t) + 0.18 * np.sin(2 * np.pi * f * 2 * t)) * np.exp(-t / 0.14) * (1 - np.exp(-t / 0.003))
        i0 = int(offset * SR)
        out[i0 : i0 + n] += s * 0.45
    return out


def main():
    mix = np.zeros((N, 2), dtype=np.float32)

    # 1. Ambient music bed
    bgm = synth_bgm()

    # 2. Load voiceover segments
    vo_wheel = load_mono_wav(os.path.join(SCRATCH_AUDIO, "v3_wheel_trim.wav"))
    vo_palette = load_mono_wav(os.path.join(SCRATCH_AUDIO, "v4_palette_trim.wav"))

    # Voice envelope for gentle sidechain ducking on BGM
    vo_track = np.zeros(N, dtype=np.float32)
    w_start = int(0.25 * SR)
    p_start = int(7.20 * SR)
    vo_track[w_start : w_start + len(vo_wheel)] += vo_wheel
    vo_track[p_start : p_start + len(vo_palette)] += vo_palette

    # Smooth speech activity detector -> duck BGM by ~5dB during speech
    win = int(SR * 0.12)
    vo_env = np.sqrt(np.convolve(vo_track ** 2, np.ones(win, dtype=np.float32) / win, mode="same"))
    duck = 1.0 - 0.48 * np.clip(vo_env / 0.06, 0.0, 1.0)
    mix += bgm * (0.62 * duck)[:, None]

    # Add crisp voiceover centered
    mix[:, 0] += vo_track * 0.96
    mix[:, 1] += vo_track * 0.96

    # 3. Synced micro-SFX
    # Entrance pop
    add_stereo(mix, synth_pop(360, 620, 0.08), 0.16, gain=0.14)

    # Wheel deceleration ratchet ticks (1.45s -> 5.20s, slowing down naturally)
    tick_t = 1.45
    dt = 0.075
    while tick_t < 5.18:
        prog = (tick_t - 1.45) / (5.18 - 1.45)
        add_stereo(mix, synth_tick(1500 - 350 * prog, 0.018), tick_t, gain=0.055 * (0.7 + 0.5 * prog))
        dt = 0.075 + 0.24 * (prog ** 2.2)
        tick_t += dt

    # Wheel landing chime (right as confetti bursts at 5.35s)
    add_stereo(mix, synth_chime(), 5.35, gain=0.22)

    # Dish photo card pop-in
    add_stereo(mix, synth_pop(480, 860, 0.07), 6.18, gain=0.14, pan=0.25)

    # Color-ripple transition swoosh into dark Palette Act
    add_stereo(mix, synth_swoosh(0.42, 260, 1250), 6.88, gain=0.22)

    # 6-preset color swatch switch taps (aligned to "六组预设一键换色" 8.93s..10.23s)
    add_stereo(mix, synth_pop(440, 680, 0.065), 8.95, gain=0.16, pan=-0.15)
    add_stereo(mix, synth_pop(520, 790, 0.065), 9.45, gain=0.16, pan=0.05)
    add_stereo(mix, synth_pop(600, 920, 0.065), 9.95, gain=0.16, pan=0.20)

    # Bottom sheet slide up ("二维取色")
    add_stereo(mix, synth_swoosh(0.28, 320, 980), 10.42, gain=0.15)

    # Hex code focus click ("输色号")
    add_stereo(mix, synth_tick(1700, 0.016), 11.78, gain=0.09)

    # Material You switch toggle ON ("和壁纸取色")
    add_stereo(mix, synth_pop(540, 960, 0.07), 12.48, gain=0.15, pan=0.15)

    # WCAG contrast demo cards pop-in ("文字对比自动适配")
    add_stereo(mix, synth_pop(480, 740, 0.065), 13.38, gain=0.13)

    # Outro resolving bell ("即时生效" -> Logo settle at 15.52s)
    add_stereo(mix, synth_ep_note(523.25, 0.95, 0.9), 15.50, gain=0.28, pan=-0.1)
    add_stereo(mix, synth_ep_note(783.99, 0.95, 0.7), 15.56, gain=0.24, pan=0.1)

    # Soft peak limiter (tanh knee above 0.88)
    peak = np.max(np.abs(mix))
    if peak > 0.92:
        mix = np.tanh(mix / 0.92) * 0.92

    # Write 16-bit PCM WAV
    pcm16 = np.clip(mix * 32767.0, -32768, 32767).astype(np.int16)
    with wave.open(OUT_WAV, "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(pcm16.tobytes())

    # Also apply gentle EBU R128 loudness normalization via ffmpeg for consistent mobile playback
    norm_wav = os.path.join(SCRATCH_AUDIO, "master_audio_norm.wav")
    subprocess.run([
        "ffmpeg", "-y", "-v", "error", "-i", OUT_WAV,
        "-af", "loudnorm=I=-15:TP=-1.2:LRA=8",
        "-ar", str(SR), "-ac", "2", norm_wav
    ], check=True)
    print(f"Built {norm_wav} ({DURATION}s, peak_raw={peak:.3f})")


if __name__ == "__main__":
    main()
