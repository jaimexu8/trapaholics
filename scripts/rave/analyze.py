"""Beat, energy and section analysis of a track, for composing its show.

Assumes a constant tempo (true of most dance music): the beats are a fitted grid, so they
don't drift the way a frame-quantized tempo estimate does over a whole track.
"""

from pathlib import Path

import librosa
import numpy as np

SAMPLE_RATE = 22050
HOP = 256
ENERGY_RATE = 10
BASS_MAX_HZ = 150


def _ms(t: float) -> float:
    return round(float(t), 3)


def analyze(path: Path) -> dict:
    y, sr = librosa.load(str(path), sr=SAMPLE_RATE, mono=True)
    duration = len(y) / sr

    onset_env = librosa.onset.onset_strength(y=y, sr=sr, hop_length=HOP)
    guess, _ = librosa.beat.beat_track(onset_envelope=onset_env, sr=sr, hop_length=HOP)
    tempo, phase = _fit_grid(onset_env, sr, float(np.atleast_1d(guess)[0]))
    beat_times = np.arange(phase, duration, 60.0 / tempo)
    beat_frames = librosa.time_to_frames(beat_times, sr=sr, hop_length=HOP)

    mel = librosa.feature.melspectrogram(y=y, sr=sr, hop_length=HOP, n_mels=64, fmax=8000)
    mel_freqs = librosa.mel_frequencies(n_mels=64, fmax=8000)
    bass_onset = librosa.onset.onset_strength(S=librosa.power_to_db(mel[mel_freqs <= BASS_MAX_HZ]), sr=sr,
                                              hop_length=HOP)
    downbeats = _downbeats(beat_frames, beat_times, bass_onset)

    rms = librosa.feature.rms(y=y, hop_length=HOP)[0]
    energy = _resample(rms, len(y) / sr, ENERGY_RATE)
    scale = np.percentile(energy, 95) or 1.0
    energy = np.clip(energy / scale, 0, 1)

    bass_power = np.sqrt(np.maximum(mel[mel_freqs <= BASS_MAX_HZ].mean(axis=0), 0))
    bass = _resample(bass_power, duration, ENERGY_RATE)
    bass_scale = np.percentile(bass, 95) or 1.0
    bass = np.clip(bass / bass_scale, 0, 1)

    peaks = librosa.onset.onset_detect(onset_envelope=onset_env, sr=sr, hop_length=HOP, units="frames")
    strength = onset_env[peaks] / (onset_env.max() or 1.0)
    onsets = [{"t": _ms(t), "strength": round(float(s), 3)}
              for t, s in zip(librosa.frames_to_time(peaks, sr=sr, hop_length=HOP), strength) if s >= 0.3]

    sections = _sections(y, sr, beat_frames, beat_times, downbeats, energy, duration)
    return {
        "tempo": round(tempo, 2),
        "duration": _ms(duration),
        "beats": [_ms(t) for t in beat_times],
        "downbeats": [_ms(t) for t in downbeats],
        "onsets": onsets,
        "energy": {"rate": ENERGY_RATE, "values": [round(float(v), 3) for v in energy]},
        "bass": {"rate": ENERGY_RATE, "values": [round(float(v), 3) for v in bass]},
        "sections": sections,
    }


def _fit_grid(onset_env: np.ndarray, sr: int, guess: float) -> tuple[float, float]:
    times = librosa.frames_to_time(np.arange(len(onset_env)), sr=sr, hop_length=HOP)
    duration = times[-1]
    candidates = [guess]
    if 1.5 * guess <= 190.0:
        candidates.append(1.5 * guess)
    best = (-1.0, guess, 0.0)
    for center in candidates:
        for bpm in np.arange(center - 2.0, center + 2.0, 0.01):
            period = 60.0 / bpm
            phases = np.linspace(0, period, 64, endpoint=False)
            grid = phases[:, None] + np.arange(int(duration / period))[None, :] * period
            score = np.interp(grid, times, onset_env).mean(axis=1)
            i = int(np.argmax(score))
            if score[i] > best[0]:
                best = (float(score[i]), float(bpm), float(phases[i]))
    return best[1], best[2]


def _downbeats(beat_frames: np.ndarray, beat_times: np.ndarray, bass_onset: np.ndarray) -> list[float]:
    if len(beat_frames) < 8:
        return list(beat_times)
    frames = np.clip(beat_frames, 0, len(bass_onset) - 1)
    phase = int(np.argmax([bass_onset[frames[p::4]].mean() for p in range(4)]))
    return list(beat_times[phase::4])


def _resample(values: np.ndarray, duration: float, rate: int) -> np.ndarray:
    n = max(1, int(duration * rate))
    src = np.linspace(0, duration, num=len(values))
    return np.interp(np.linspace(0, duration, num=n, endpoint=False), src, values)


def _sections(y, sr, beat_frames, beat_times, downbeats, energy, duration) -> list[dict]:
    k = int(np.clip(round(duration / 20), 4, 16))
    chroma = librosa.feature.chroma_cqt(y=y, sr=sr, hop_length=HOP)
    mfcc = librosa.feature.mfcc(y=y, sr=sr, hop_length=HOP, n_mfcc=13)
    features = librosa.util.sync(np.vstack([librosa.util.normalize(chroma), librosa.util.normalize(mfcc)]),
                                 beat_frames, aggregate=np.median)
    bounds = librosa.segment.agglomerative(features, k)
    starts = sorted({0.0} | {_snap(float(beat_times[min(b, len(beat_times) - 1)]), downbeats)
                             for b in bounds if b > 0})
    starts = [s for i, s in enumerate(starts) if i == 0 or s - starts[i - 1] >= 4.0]

    spans = list(zip(starts, starts[1:] + [duration]))
    means = [float(energy[int(a * ENERGY_RATE):max(int(b * ENERGY_RATE), int(a * ENERGY_RATE) + 1)].mean())
             for a, b in spans]
    top = max(means) or 1.0
    sections = []
    previous = None
    for (start, end), mean in zip(spans, means):
        ratio = mean / top
        level = "high" if ratio >= 0.8 else "low" if ratio < 0.55 else "mid"
        sections.append({
            "start": _ms(start), "end": _ms(end), "energy": round(ratio, 3), "level": level,
            "drop": level == "high" and previous in ("low", "mid"),
        })
        previous = level
    return sections


def _snap(t: float, downbeats: list[float]) -> float:
    if not downbeats:
        return t
    return min(downbeats, key=lambda d: abs(d - t))
