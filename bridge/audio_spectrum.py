"""Real-time Windows audio spectrum for Orbit Lyrics.

Captures the current default playback device through WASAPI loopback (not a
microphone), computes 15 logarithmically spaced RMS bands with numpy FFT and
streams one compact JSON object per line. No simulated/random fallback: when
capture is unavailable or the output is silent, every band is zero.
"""
import json
import math
import sys
import time

import numpy as np
import pyaudiowpatch as pyaudio

BANDS = 15
CHUNK = 2048
FLOOR_DB = -64.0
CEIL_DB = -11.0
# Gentle pink-noise compensation so upper bands remain visible on normal music,
# without inventing motion that is not present in the captured PCM.
TILT_DB_PER_OCTAVE = 2.2


def emit(bands, available, error=None):
    msg = {
        "available": bool(available),
        "bands": [round(float(max(0.0, min(1.0, v))), 4) for v in bands],
        "peak": round(float(max(bands)) if bands else 0.0, 4),
        "ts": int(time.time() * 1000),
    }
    if error:
        msg["error"] = str(error)[:180]
    sys.stdout.write(json.dumps(msg, separators=(",", ":")) + "\n")
    sys.stdout.flush()


def open_loopback(pa):
    wasapi = pa.get_host_api_info_by_type(pyaudio.paWASAPI)
    raw = pa.get_device_info_by_index(wasapi["defaultOutputDevice"])
    if not raw.get("isLoopbackDevice"):
        try:
            raw = pa.get_default_wasapi_loopback()
        except Exception:
            # PyAudioWPatch keys loopback twins as "<name> [Loopback]".
            matches = [d for d in pa.get_loopback_device_info_generator()
                       if raw.get("name", "") in d.get("name", "")]
            if not matches:
                raise RuntimeError("no WASAPI loopback device for default output")
            raw = matches[0]
    rate = int(round(float(raw["defaultSampleRate"])))
    channels = max(1, int(raw["maxInputChannels"]))
    stream = pa.open(
        format=pyaudio.paInt16,
        channels=channels,
        rate=rate,
        input=True,
        input_device_index=int(raw["index"]),
        frames_per_buffer=CHUNK,
    )
    return stream, rate, channels, raw.get("name", "default output")


def make_bands(rate):
    hi = min(16000.0, rate * 0.47)
    edges = np.geomspace(42.0, hi, BANDS + 1)
    centers = np.sqrt(edges[:-1] * edges[1:])
    tilt = np.clip(TILT_DB_PER_OCTAVE * np.log2(centers / 1000.0), -7.0, 12.0)
    return edges, tilt


def analyse(samples, window, edges, tilt, bins):
    mono = samples.astype(np.float32) / 32768.0
    windowed = mono * window
    spectrum = np.fft.rfft(windowed)
    # Approximate RMS amplitude per band. Peak-normalised magnitude is robust
    # to absolute playback volume because WASAPI loopback is post-mix PCM.
    magnitude = np.abs(spectrum) * (2.0 / float(window.sum()))
    levels = []
    for lo, hi in zip(edges[:-1], edges[1:]):
        selected = (bins >= lo) & (bins < hi)
        rms = math.sqrt(float(np.sum(magnitude[selected] ** 2)) * 0.5) if np.any(selected) else 0.0
        db = 20.0 * math.log10(max(rms, 1e-8))
        levels.append(db)
    peak_db = max(levels) if levels else -120.0
    out = []
    for db, corr in zip(levels, tilt):
        # Correct the band level for the gentle spectral tilt, then map dBFS.
        v = (db + float(corr) - FLOOR_DB) / (CEIL_DB - FLOOR_DB)
        out.append(max(0.0, min(1.0, v)))
    if peak_db < -72.0:
        return [0.0] * BANDS
    return out


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    zero = [0.0] * BANDS
    smoothed = [0.0] * BANDS
    pa = None
    stream = None
    last_device = ""
    last_error = ""
    last_report = 0.0
    try:
        while True:
            try:
                if pa is None:
                    pa = pyaudio.PyAudio()
                if stream is None or not stream.is_active():
                    stream, rate, channels, name = open_loopback(pa)
                    edges, tilt = make_bands(rate)
                    bins = np.fft.rfftfreq(CHUNK, 1.0 / rate)
                    window = np.hanning(CHUNK).astype(np.float32)
                    smoothed = [0.0] * BANDS
                    if name != last_device:
                        sys.stderr.write("WASAPI loopback: %s @ %dHz x%d\n" % (name, rate, channels))
                        sys.stderr.flush()
                        last_device = name
                raw = stream.read(CHUNK, exception_on_overflow=False)
                pcm = np.frombuffer(raw, dtype=np.int16)
                if channels > 1:
                    pcm = pcm.reshape(-1, channels).mean(axis=1)
                target = analyse(pcm, window, edges, tilt, bins)
                # Fast attack, natural release. All values originate from audio.
                for i, v in enumerate(target):
                    coeff = 0.64 if v > smoothed[i] else 0.19
                    smoothed[i] += (v - smoothed[i]) * coeff
                emit(smoothed, True)
                last_error = ""
            except Exception as exc:
                msg = "%s: %s" % (type(exc).__name__, exc)
                now = time.monotonic()
                if msg != last_error and now - last_report > 2.0:
                    sys.stderr.write("spectrum capture unavailable: " + msg + "\n")
                    sys.stderr.flush()
                    last_error = msg
                    last_report = now
                emit(zero, False, msg)
                try:
                    if stream is not None:
                        stream.stop_stream(); stream.close()
                except Exception:
                    pass
                stream = None
                try:
                    if pa is not None:
                        pa.terminate()
                except Exception:
                    pass
                pa = None
                time.sleep(0.8)
    except KeyboardInterrupt:
        pass
    finally:
        try:
            if stream is not None:
                stream.stop_stream(); stream.close()
        except Exception:
            pass
        try:
            if pa is not None:
                pa.terminate()
        except Exception:
            pass


if __name__ == "__main__":
    main()
