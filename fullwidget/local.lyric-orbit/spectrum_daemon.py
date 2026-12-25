"""Real-time Windows WASAPI-loopback spectrum for FullWidget local.lyric-orbit.

Captures the default playback device (system output, NOT a microphone), computes
15 logarithmically spaced RMS bands via numpy FFT, and atomically publishes the
latest frame to spectrum-live.json in this widget folder. No synthetic motion is
generated here: unavailable capture or silence produces zero-valued bands.
"""
import ctypes
import json
import math
import os
import sys
import time

import numpy as np
import pyaudiowpatch as pyaudio

BANDS = 15
CHUNK = 2048
FLOOR_DB = -64.0
CEIL_DB = -11.0
TILT_DB_PER_OCTAVE = 2.2
HERE = os.path.dirname(os.path.abspath(__file__))
OUTPUT = os.path.join(HERE, "spectrum-live.json")
TEMP = os.path.join(HERE, "spectrum-live.tmp.%d" % os.getpid())


def claim_single_instance():
    """Only one capture daemon per user session, even after widget hot reload."""
    try:
        k32 = ctypes.WinDLL("kernel32", use_last_error=True)
        k32.CreateMutexW.restype = ctypes.c_void_p
        handle = k32.CreateMutexW(None, False, "Local\\OrbitFullWidgetWASAPISpectrum")
        if not handle:
            return None
        if ctypes.get_last_error() == 183:  # ERROR_ALREADY_EXISTS
            return None
        return handle
    except Exception:
        return True


def publish(bands, available, error=None):
    msg = {
        "available": bool(available),
        "bands": [round(float(max(0.0, min(1.0, v))), 4) for v in bands],
        "peak": round(float(max(bands)) if bands else 0.0, 4),
        "ts": int(time.time() * 1000),
    }
    if error:
        msg["error"] = str(error)[:160]
    try:
        with open(TEMP, "w", encoding="utf-8") as f:
            json.dump(msg, f, separators=(",", ":"))
        os.replace(TEMP, OUTPUT)
    except Exception:
        pass


def open_loopback(pa):
    wasapi = pa.get_host_api_info_by_type(pyaudio.paWASAPI)
    raw = pa.get_device_info_by_index(wasapi["defaultOutputDevice"])
    if not raw.get("isLoopbackDevice"):
        try:
            raw = pa.get_default_wasapi_loopback()
        except Exception:
            matches = [d for d in pa.get_loopback_device_info_generator()
                       if raw.get("name", "") in d.get("name", "")]
            if not matches:
                raise RuntimeError("no WASAPI loopback for default output")
            raw = matches[0]
    rate = int(round(float(raw["defaultSampleRate"])))
    channels = max(1, int(raw["maxInputChannels"]))
    stream = pa.open(format=pyaudio.paInt16, channels=channels, rate=rate,
                     input=True, input_device_index=int(raw["index"]), frames_per_buffer=CHUNK)
    return stream, rate, channels, raw.get("name", "default output")


def make_bands(rate):
    hi = min(16000.0, rate * 0.47)
    edges = np.geomspace(42.0, hi, BANDS + 1)
    centers = np.sqrt(edges[:-1] * edges[1:])
    tilt = np.clip(TILT_DB_PER_OCTAVE * np.log2(centers / 1000.0), -7.0, 12.0)
    return edges, tilt


def analyse(samples, window, edges, tilt, bins):
    mono = samples.astype(np.float32) / 32768.0
    magnitude = np.abs(np.fft.rfft(mono * window)) * (2.0 / float(window.sum()))
    levels = []
    for lo, hi in zip(edges[:-1], edges[1:]):
        selected = (bins >= lo) & (bins < hi)
        rms = math.sqrt(float(np.sum(magnitude[selected] ** 2)) * 0.5) if np.any(selected) else 0.0
        db = 20.0 * math.log10(max(rms, 1e-8))
        levels.append(db)
    if max(levels) < -72.0:
        return [0.0] * BANDS
    return [max(0.0, min(1.0, (db + float(corr) - FLOOR_DB) / (CEIL_DB - FLOOR_DB)))
            for db, corr in zip(levels, tilt)]


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    mutex = claim_single_instance()
    if mutex is None:
        return
    zero = [0.0] * BANDS
    smoothed = [0.0] * BANDS
    pa = stream = None
    last_device = ""
    last_report = 0.0
    last_error = "capture not started"
    publish(zero, False, last_error)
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
                for i, v in enumerate(target):
                    coeff = 0.64 if v > smoothed[i] else 0.19
                    smoothed[i] += (v - smoothed[i]) * coeff
                publish(smoothed, True)
                last_error = ""
            except Exception as exc:
                msg = "%s: %s" % (type(exc).__name__, exc)
                now = time.monotonic()
                if msg != last_error and now - last_report > 2.0:
                    sys.stderr.write("spectrum capture unavailable: " + msg + "\n")
                    sys.stderr.flush()
                    last_report = now
                last_error = msg
                publish(zero, False, msg)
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
        publish(zero, False, "analyser stopped")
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
