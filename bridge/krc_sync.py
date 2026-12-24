"""Local bridge between FullWidget's limited media state and Kugou's own
playback snapshot / native KRC lyric cache. Reads only; sends nothing anywhere.
"""
import glob
import json
import os
import re
import sys
import time
import zlib

sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")

APPDATA = os.environ.get("APPDATA", r"C:\Users\25574\AppData\Roaming")
INI = os.path.join(APPDATA, "KuGou8", "KuGou.ini")
LYRIC_DIR = os.environ.get("KUGOU_LYRIC_DIR", r"D:\KuGou\Lyric")
KRC_KEY = bytes((64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105))

CREDITS = re.compile(
    r"词\s*Lyrics|曲\s*Composed|^OP\s*[:：]|出品人|^监制|^制作人|编曲|混音|录音师|和声|"
    r"发行人|发行统筹|封面设计|企划|宣推|出品|^词\s*[:：]|^曲\s*[:：]|"
    r"Publisher|Executive producer|Produced|Arranger|Mixing Engineer|Recording Engineer|"
    r"Backing vocals|Release Coordinator|Cover designer|Planner|Marketing|Lyrics\s*[:：]|Composed\s*[:：]|"
    r"Vocal Producer|配唱制作|贝斯|电吉他|木吉他|钢琴|打击乐器|合声|和声|录音室|制作助理|"
    r"Production Assistant|Recording Studio|Background Vocal|\bBass\b|\bPiano\b|Percussion|Electric Guitar|Acoustic Guitar",
    re.I,
)


def emit(obj):
    print(json.dumps(obj, ensure_ascii=False, separators=(",", ":")))


def read_state():
    last_error = None
    for _ in range(4):
        try:
            st = os.stat(INI)
            raw = open(INI, "rb").read()
            text = raw.decode("utf-16", errors="ignore") if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else raw.decode("gb18030", errors="ignore")
            pos = re.search(r"^LastPlayingSongPos=(-?\d+)\s*$", text, re.M)
            title = re.search(r"^LastPlayingTitleName=([^\r\n]*)\s*$", text, re.M)
            if pos is None or not title or not title.group(1).strip():
                raise ValueError("ini snapshot mid-write")
            return {
                "ok": True,
                "mtime": st.st_mtime_ns // 1_000_000,
                "pos": int(pos.group(1)),
                "title": title.group(1).strip(),
            }
        except Exception as e:  # file may be mid-write
            last_error = e
            time.sleep(0.045)
    return {"ok": False, "error": str(last_error)}


def decode_krc(path):
    raw = open(path, "rb").read()
    if raw[:4] != b"krc1":
        raise ValueError("not a krc1 file")
    dec = bytes(raw[4 + i] ^ KRC_KEY[i % 16] for i in range(len(raw) - 4))
    return zlib.decompress(dec).decode("utf-8-sig")


def parse_krc(text, title="", artist=""):
    lines = []
    nt, na = norm(title), norm(artist)
    for row in text.splitlines():
        m = re.match(r"^\[(\d+),(\d+)\](.*)$", row)
        if not m:
            continue
        t, duration, body = int(m.group(1)), int(m.group(2)), m.group(3)
        # Keep KRC word/character timing tags: <offsetMs,durationMs,?>text.
        plain = re.sub(r"<[^>]*>", "", body).strip()
        if not plain:
            continue
        char_times = []
        tags = list(re.finditer(r"<([^>]+)>([^<]*)", body))
        if tags:
            raw_text = "".join(m.group(2) for m in tags)
            for m in tags:
                parts = m.group(1).split(",")
                try:
                    off = int(parts[0])
                    dur = int(parts[1]) if len(parts) > 1 else 0
                except Exception:
                    off, dur = 0, 0
                token = m.group(2)
                L = len(token)
                for j in range(L):
                    char_times.append(round(off + (dur * j / L if L else 0)))
            lead = len(raw_text) - len(raw_text.lstrip())
            char_times = char_times[lead:lead + len(plain)]
        if len(char_times) != len(plain):
            # Fallback only if a file uses an unfamiliar token layout.
            char_times = [round(duration * i / max(1, len(plain) - 1)) for i in range(len(plain))]
        # Production credits flash by for ~130 ms each at the start of Kugou KRCs.
        if duration < 300 or CREDITS.search(plain):
            continue
        # KRC production rolls use "Role：Name" (and are usually 1–2 seconds each).
        if "：" in plain or ":" in plain:
            continue
        # Some official KRC files start with a title card and a spoken copyright notice.
        if plain.startswith("【") or any(k in plain for k in ("著作权", "版权保留", "未经著作权人", "不得以任何方式")):
            continue
        if nt and t < 3000 and nt in norm(plain):
            parts = [norm(x) for x in re.split(r"[、,/&]", artist or "") if norm(x)]
            if " - " in plain or any(part in norm(plain) for part in parts):
                continue
        lines.append({"t": t, "d": duration, "end": t + duration, "text": plain, "chars": char_times})
    lines.sort(key=lambda x: x["t"])
    return lines


def norm(s):
    return re.sub(r"[\s\-_—–－·•.,，。'’\"“”«»()（）\[\]【】]+", "", s or "").lower()


def find_krc(title, artist):
    nt, na = norm(title), norm(artist)
    files = sorted(glob.glob(os.path.join(LYRIC_DIR, "*.krc")), key=os.path.getmtime, reverse=True)
    for path in files:
        name = norm(os.path.splitext(os.path.basename(path))[0])
        # A trailing hash follows the "artist - title" part; plain containment is enough.
        if nt and nt in name and (not na or na in name):
            return path
    return None


def lyrics(title, artist):
    for _ in range(3):
        path = find_krc(title, artist)
        if not path:
            return {"ok": True, "found": False, "reason": "no matching cached KRC"}
        try:
            lines = parse_krc(decode_krc(path), title, artist)
            if lines:
                return {
                    "ok": True,
                    "found": True,
                    "source": "kugou-native-krc",
                    "file": os.path.basename(path),
                    "durationMs": max(l["end"] for l in lines),
                    "lines": lines,
                }
        except Exception:
            time.sleep(0.04)  # cache file may still be growing
    return {"ok": False, "found": False, "reason": "unable to decode cached KRC"}


# ── Live playback position from the Kugou main process (read-only) ───────────
# KuGou.ini is only a periodic snapshot. The player keeps the real millisecond
# position in a private-process heap value. We read that value directly:
# it freezes on pause, continues from the same point on resume and resets on
# a new track. The address is cached for the lifetime of the process and is
# rediscovered safely if Kugou restarts.
import ctypes
import ctypes.wintypes as _wt
import struct
import tempfile

_MEM_CACHE = os.path.join(tempfile.gettempdir(), "lyric_orbit_kugou_mem.json")
_MAX_PLAUSIBLE_MS = 6 * 60 * 60 * 1000


class _MBI(ctypes.Structure):
    _fields_ = [("BaseAddress", ctypes.c_ulonglong), ("AllocationBase", ctypes.c_ulonglong),
                ("AllocationProtect", _wt.DWORD), ("align1", _wt.DWORD), ("RegionSize", ctypes.c_ulonglong),
                ("State", _wt.DWORD), ("Protect", _wt.DWORD), ("Type", _wt.DWORD), ("align2", _wt.DWORD)]


def _k32():
    k = ctypes.windll.kernel32
    k.OpenProcess.restype = _wt.HANDLE
    k.OpenProcess.argtypes = [_wt.DWORD, _wt.BOOL, _wt.DWORD]
    k.ReadProcessMemory.argtypes = [_wt.HANDLE, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_size_t, ctypes.POINTER(ctypes.c_size_t)]
    k.ReadProcessMemory.restype = _wt.BOOL
    k.VirtualQueryEx.argtypes = [_wt.HANDLE, ctypes.c_void_p, ctypes.POINTER(_MBI), ctypes.c_size_t]
    k.VirtualQueryEx.restype = ctypes.c_size_t
    k.CloseHandle.argtypes = [_wt.HANDLE]
    return k


def _main_kugou_pid():
    import psutil
    best = None
    for p in psutil.process_iter(["pid", "name", "cmdline", "create_time"]):
        try:
            if (p.info.get("name") or "").lower() != "kugou.exe":
                continue
            cmd = p.info.get("cmdline") or []
            if any(str(x).startswith("--type=") for x in cmd):
                continue  # Chromium child / kgservice, not the player host
            best = (p.info["pid"], p.info.get("create_time") or 0)
            break
        except Exception:
            continue
    return best[0] if best else None


def _read_u32(k, h, addr):
    buf = ctypes.create_string_buffer(4)
    got = ctypes.c_size_t(0)
    if k.ReadProcessMemory(h, ctypes.c_void_p(addr), buf, 4, ctypes.byref(got)) and got.value == 4:
        return struct.unpack("<I", buf.raw)[0]
    return None


def _scan_private_u32(k, pid, lo, hi):
    import numpy as np
    h = k.OpenProcess(0x0410, False, pid)
    if not h:
        return {}, 0
    out = {}
    addr = 0
    while addr < 0x7FFFFFFF0000:
        mbi = _MBI()
        if k.VirtualQueryEx(h, ctypes.c_void_p(addr), ctypes.byref(mbi), ctypes.sizeof(mbi)) == 0:
            break
        base, size = mbi.BaseAddress, mbi.RegionSize
        if size == 0:
            break
        prot = mbi.Protect & 0xFF
        if (mbi.State == 0x1000 and mbi.Type == 0x20000 and size < 0x40000000 and prot in (2, 4, 8, 0x20, 0x40, 0x80)):
            off = 0
            while off < size:
                m = int(min(4 * 1024 * 1024, size - off))
                buf = ctypes.create_string_buffer(m)
                got = ctypes.c_size_t(0)
                if k.ReadProcessMemory(h, ctypes.c_void_p(base + off), buf, m, ctypes.byref(got)) and got.value >= 4:
                    arr = np.frombuffer(buf.raw[:got.value - (got.value % 4)], dtype="<u4")
                    idx = np.nonzero((arr >= lo) & (arr <= hi))[0]
                    for j in idx:
                        out[int(base + off + int(j) * 4)] = int(arr[j])
                off += m
        addr = base + size
    k.CloseHandle(h)
    return out, h


def _discover_position(pid=None):
    """Find the canonical running playback-position counter near Kugou's own snapshot clock."""
    k = _k32()
    pid = pid or _main_kugou_pid()
    if not pid:
        return None, None, "main KuGou process not found"
    snap = read_state()
    if not snap.get("ok"):
        return None, None, "no snapshot to seed discovery"
    t1 = time.time()
    base1 = snap["pos"] + (t1 - snap["mtime"] / 1000.0) * 1000.0
    lo, hi = max(0, int(base1 - 5000)), int(base1 + 9000)
    vals, _ = _scan_private_u32(k, pid, lo, hi)
    t_scan_done = time.time()
    if not vals:
        return None, None, "no candidate values near native clock"
    time.sleep(0.58)
    t2 = time.time()
    h = k.OpenProcess(0x0410, False, pid)
    if not h:
        return None, None, "cannot reopen process"
    # The scan itself takes ~0.3 s; v1 was sampled near its midpoint.
    dt = max(0.05, t2 - (t1 + t_scan_done) / 2.0)
    base2 = snap["pos"] + (t2 - snap["mtime"] / 1000.0) * 1000.0
    cands = []
    for a, v1 in vals.items():
        v2 = _read_u32(k, h, a)
        if v2 is None:
            continue
        rate = (v2 - v1) / dt  # dt is seconds, already clamped above
        # rate is milliseconds of playback per wall-second: a real counter runs near 1000.
        if 600 <= rate <= 1400 and base2 - 6000 <= v2 <= base2 + 10000:
            cands.append((a, v2, rate))
    k.CloseHandle(h)
    if not cands:
        return None, None, "no real-time counter candidate"
    # Kugou keeps several synchronised copies (UI/lyric lead). The canonical
    # player clock is the smallest value in the tight real-time cluster.
    near_one = [c for c in cands if abs(c[2] - 1000.0) <= 180]
    pool = near_one or cands
    # Playback clocks live in the dominant synchronised heap family; other
    # fast counters in unrelated heaps are buffers/timers that may reset to 0.
    from collections import Counter
    families = Counter(a >> 32 for a, v, r in pool)
    family = families.most_common(1)[0][0]
    pool = [c for c in pool if (c[0] >> 32) == family]
    chosen = min(pool, key=lambda c: abs(c[1] - base2))
    return pid, chosen[0], None


def memory_position():
    global _K32
    k = _k32()
    cache = {}
    try:
        cache = json.load(open(_MEM_CACHE, "r", encoding="utf-8"))
    except Exception:
        pass
    pid = cache.get("pid")
    addr = cache.get("addr")
    if pid and addr:
        h = k.OpenProcess(0x0410, False, int(pid))
        if h:
            v = _read_u32(k, h, int(addr))
            k.CloseHandle(h)
            if v is not None and v <= _MAX_PLAUSIBLE_MS:
                return {"ok": True, "pid": int(pid), "addr": hex(int(addr)), "posMs": v, "source": "memory"}
    new_pid, new_addr, err = _discover_position()
    if not new_pid:
        return {"ok": False, "error": err or "discovery failed"}
    h = k.OpenProcess(0x0410, False, new_pid)
    v = _read_u32(k, h, new_addr) if h else None
    if h:
        k.CloseHandle(h)
    if v is None or v > _MAX_PLAUSIBLE_MS:
        return {"ok": False, "error": "discovered address unreadable"}
    try:
        json.dump({"pid": new_pid, "addr": new_addr}, open(_MEM_CACHE, "w", encoding="utf-8"))
    except Exception:
        pass
    return {"ok": True, "pid": new_pid, "addr": hex(new_addr), "posMs": v, "source": "memory", "discovered": True}


def kugou_window_title(pid):
    """Read the live main-window caption so a track change is visible immediately."""
    try:
        user32 = ctypes.windll.user32
        titles = []
        EnumProc = ctypes.WINFUNCTYPE(_wt.BOOL, _wt.HWND, ctypes.c_void_p)
        def cb(hwnd, lparam):
            p = _wt.DWORD(0)
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(p))
            if p.value == pid:
                n = user32.GetWindowTextLengthW(hwnd)
                if n > 0:
                    buf = ctypes.create_unicode_buffer(n + 1)
                    user32.GetWindowTextW(hwnd, buf, n + 1)
                    title = buf.value.strip()
                    if title.endswith("酷狗音乐") and "桌面歌词" not in title and "控制中心" not in title and " - " in title:
                        titles.append(title)
            return True
        user32.EnumWindows(EnumProc(cb), 0)
        if titles:
            titles.sort(key=len, reverse=True)
            return titles[0]
    except Exception:
        pass
    return ""


def send_media_key(action):
    vk = {"next": 0xB0, "previous": 0xB1, "playpause": 0xB3, "toggle": 0xB3, "stop": 0xB2}.get((action or "").lower())
    if vk is None:
        return {"ok": False, "error": "unknown media action"}
    try:
        u = ctypes.windll.user32
        u.keybd_event(vk, 0, 0, 0)
        time.sleep(0.045)
        u.keybd_event(vk, 0, 2, 0)
        return {"ok": True, "action": action}
    except Exception as e:
        return {"ok": False, "error": str(e)}


def state_with_memory():
    st = read_state()
    mem = memory_position()
    st["memory"] = mem
    if mem.get("ok"):
        st["windowTitle"] = kugou_window_title(mem.get("pid"))
    return st

def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "state"
    if mode == "state":
        emit(read_state())
    elif mode == "position":
        emit(state_with_memory())
    elif mode == "control":
        emit(send_media_key(sys.argv[2] if len(sys.argv) > 2 else ""))
    elif mode == "lyrics":
        title = sys.argv[2] if len(sys.argv) > 2 else ""
        artist = sys.argv[3] if len(sys.argv) > 3 else ""
        emit(lyrics(title, artist))
    else:
        emit({"ok": False, "error": "unknown mode"})


if __name__ == "__main__":
    main()
