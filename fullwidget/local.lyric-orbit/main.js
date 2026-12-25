/* Orbit Poster Lyrics 4.0 — a responsive lyric ring around a circular song poster. */
const $ = (id) => document.getElementById(id);
const body = document.body;
const els = {
  orbit: $("orbit"), cover: $("cover"), posterFallback: $("posterFallback"), song: $("song"), artist: $("artist"),
  translation: $("translation"), rimProgress: $("rimProgress"), eq: $("eq"),
  caption: document.querySelector(".poster-caption"),
  controls: $("posterControls"), ctlPrev: $("ctlPrev"), ctlPlay: $("ctlPlay"), ctlNext: $("ctlNext")
};

/* ── Real-time measured spectrum (FullWidget instance) ───────────────────────
 * spectrum_daemon.py captures the default Windows playback device through
 * WASAPI loopback and atomically writes FFT bands. Only those measured bands
 * move these bars; there is no synthetic keyframe/random fallback. */
const measuredEqBars = els.eq ? Array.from(els.eq.children) : [];
let spectrumPollBusy = false;
let spectrumHostBusy = false;
let spectrumLastAccepted = 0;
let spectrumFrames = 0;
let spectrumLogAt = 0;
let spectrumHostLogged = false;

function paintMeasuredSpectrum(message) {
  const fresh = !!(message && message.available && Array.isArray(message.bands)
    && Date.now() - Number(message.ts || 0) < 950);
  for (let i = 0; i < measuredEqBars.length; i++) {
    const bar = measuredEqBars[i];
    const value = fresh ? Math.max(0, Math.min(1, Number(message.bands[i]) || 0)) : 0;
    const hiddenTop = value > 0.001 ? (1 - value) * 69.388 : 100;
    bar.style.setProperty("animation", "none", "important");
    bar.style.setProperty("transform", "none", "important");
    bar.style.setProperty("clip-path", `inset(${hiddenTop.toFixed(2)}% 0 0 0)`, "important");
  }
}
paintMeasuredSpectrum(null);

async function spectrumHostLoop() {
  if (spectrumHostBusy) return;
  spectrumHostBusy = true;
  let result = null;
  try {
    result = await widget.shell.exec(NATIVE_PYTHON, ["spectrum_daemon.py"], { timeout: 570000 });
    if (!spectrumHostLogged || Date.now() - spectrumLogAt > 60000) {
      widget.log("lyric-orbit spectrum host exit: code=" + result.code + " timedOut=" + result.timedOut + " err=" + String(result.stderr || "").trim());
      spectrumLogAt = Date.now();
    }
  } catch (e) {
    widget.log("lyric-orbit spectrum host unavailable: " + e.message);
  }
  spectrumHostBusy = false;
  // If another daemon already owns the session mutex, our short-lived child exits
  // immediately while the file keeps updating; just keep a light supervisor.
  const existingDaemonHealthy = Date.now() - spectrumLastAccepted < 1800;
  setTimeout(spectrumHostLoop, existingDaemonHealthy ? 8000 : 900);
}

async function spectrumPollLoop() {
  if (!spectrumPollBusy) {
    spectrumPollBusy = true;
    try {
      const r = await widget.shell.exec("C:\\Windows\\System32\\cmd.exe", ["/d", "/c", "type", "spectrum-live.json"], { timeout: 700 });
      const raw = r && r.ok ? String(r.stdout || "").trim() : "";
      if (raw) {
        const snap = JSON.parse(raw);
        if (snap.available && Date.now() - Number(snap.ts || 0) < 950) {
          paintMeasuredSpectrum(snap);
          spectrumLastAccepted = Date.now();
          spectrumFrames += 1;
          if (!spectrumHostLogged || spectrumFrames % 200 === 0) {
            widget.log("lyric-orbit real WASAPI spectrum frames=" + spectrumFrames + " peak=" + snap.peak + " bands=" + snap.bands.join(","));
            spectrumHostLogged = true;
            spectrumLogAt = Date.now();
          }
        } else {
          paintMeasuredSpectrum(null);
        }
      } else if (spectrumHostLogged && spectrumLastAccepted && Date.now() - spectrumLastAccepted > 950) {
        paintMeasuredSpectrum(null);
      }
    } catch (e) {
      // A writer/rename can race a raw file read; next poll retries. Stale data hides.
      if (Date.now() - spectrumLastAccepted > 950) paintMeasuredSpectrum(null);
    }
    spectrumPollBusy = false;
  }
  setTimeout(spectrumPollLoop, 42);
}

const DEFAULTS = {
  size: 300,
  barColorBottom: "#ffb86b",
  barColorMiddle: "#ff5f9e",
  barColorTop: "#9d7bff",
  accentColor: "#7de2c4",
  textColor: "#f2fbff",
  backgroundColor: "#0a1320",
  backgroundOpacity: 0,
  fontFamily: "Noto Sans SC",
  fontSize: 26,
  orbitMode: "orbit",
  orbitSpeed: 48,
  showHeader: true,
  showTranslation: true,
  showProgress: true,
  lyricOffset: 0
};

let opts = Object.assign({}, DEFAULTS);
let state = null;
let lines = [];
let glyphs = [];
let currentIndex = -1;
let lastLit = -1;
let lastProgress = -1;
let timelineDuration = 0;
let dbgLast = 0;
let trackKey = "";
let loadToken = 0;
let dirty = true;
let ringText = "♪  听一首歌  让歌词绕着海报流动  ♪";
let rawTitle = "歌词";
let titleCanvas = null;
let lastSizeSetting = null;
let rimMetrics = { diameter: 0, thickness: 0 };
let rimCanvas = null;
let rimCtx = null;

function normalize(raw) {
  return Object.assign({}, DEFAULTS, raw || {});
}
function clampNumber(v, fallback, min, max) {
  const n = Number(v);
  return Number.isFinite(n) ? Math.max(min, Math.min(max, n)) : fallback;
}
function rgb(hex) {
  let h = String(hex || "").trim().replace(/^#/, "");
  if (h.length === 3) h = h.split("").map((c) => c + c).join("");
  if (!/^[0-9a-f]{6}$/i.test(h)) return [255, 255, 255];
  return [parseInt(h.slice(0, 2), 16), parseInt(h.slice(2, 4), 16), parseInt(h.slice(4, 6), 16)];
}
function rgba(hex, a) {
  const c = rgb(hex);
  return `rgba(${c[0]}, ${c[1]}, ${c[2]}, ${Math.max(0, Math.min(1, a))})`;
}

function mixHex(a, b, t) {
  const A = rgb(a), B = rgb(b);
  const c = A.map((v, i) => Math.round(v + (B[i] - v) * t));
  return "#" + c.map((v) => v.toString(16).padStart(2, "0")).join("");
}
function paintBarGradients(warm, middle, cool) {
  if (!els.eq) return;
  const bars = Array.from(els.eq.children);
  const spectrum = (t) => {
    const x = Math.max(0, Math.min(1, t));
    return x <= 0.5 ? mixHex(warm, middle, x * 2) : mixHex(middle, cool, (x - 0.5) * 2);
  };
  const n = bars.length;
  bars.forEach((bar, i) => {
    const pos = n > 1 ? i / (n - 1) : 0;
    const t0 = pos * 0.72;
    const t1 = t0 + 0.28;
    const from = spectrum(t0), to = spectrum(t1), glow = spectrum((t0 + t1) / 2);
    bar.style.setProperty("--bar-from", from);
    bar.style.setProperty("--bar-to", to);
    bar.style.setProperty("--bar-glow", rgb(glow).join(", "));
    bar.dataset.gradientFrom = from;
    bar.dataset.gradientTo = to;
  });
}
/*
 * All visual geometry is derived from a 420 px master drawing.
 * The actual widget diameter / 420 gives a unitless factor, so poster, captions,
 * equalizer, lyric type and orbit radius breathe together at every size.
 */
function updateGeometry() {
  const width = body.clientWidth || 300;
  const height = body.clientHeight || 300;
  const diameter = Math.max(120, Math.min(width, height));
  const u = diameter / 420;
  const root = document.documentElement.style;
  const poster = 272 * u;

  root.setProperty("--u", u.toFixed(5));
  root.setProperty("--poster-d", poster.toFixed(2) + "px");
  root.setProperty("--halo-d", (poster + 9 * u).toFixed(2) + "px");
  root.setProperty("--poster-lift", "0px");
  root.setProperty("--rim-d", (poster + 36 * u).toFixed(2) + "px");
  root.setProperty("--rim-w", (18 * u).toFixed(2) + "px");
  rimMetrics.diameter = poster + 36 * u;
  rimMetrics.thickness = 18 * u;
  root.setProperty("--poster-title", (24 * u).toFixed(2) + "px");
  root.setProperty("--poster-artist", (17 * u).toFixed(2) + "px");
  root.setProperty("--poster-trans", (14 * u).toFixed(2) + "px");
  root.setProperty("--poster-glyph", (72 * u).toFixed(2) + "px");
  root.setProperty("--bars-top", (98 * u).toFixed(2) + "px");
  root.setProperty("--bar-w", (13 * u).toFixed(2) + "px");
  root.setProperty("--bar-h", (66 * u).toFixed(2) + "px");
  root.setProperty("--bar-gap", (1.3 * u).toFixed(2) + "px");
  root.setProperty("--bars-margin", (8 * u).toFixed(2) + "px");

  const baseFont = clampNumber(opts.fontSize, 26, 17, 40);
  root.setProperty("--fs", (baseFont * u).toFixed(2) + "px");
  root.setProperty("--pulse-lift", (5 * u).toFixed(2) + "px");
  if (lastProgress >= 0) drawRimProgress(lastProgress / 100);
}

/* Song title typography: one line if it fits. Otherwise split into two deliberately tapered
 * lines — the first is visibly shorter, the second carries more text. Only if the second
 * line itself overflows do we trim it with a real ellipsis character. */
function measureTitle(text, cs) {
  if (!titleCanvas) titleCanvas = document.createElement("canvas");
  const ctx = titleCanvas.getContext("2d");
  ctx.font = `${cs.fontStyle || "normal"} ${cs.fontWeight || 600} ${cs.fontSize} ${cs.fontFamily}`;
  try { ctx.letterSpacing = cs.letterSpacing === "normal" ? "0px" : (cs.letterSpacing || "0px"); } catch (e) {}
  return ctx.measureText(text).width;
}
function fitTitle() {
  const song = els.song, caption = els.caption;
  if (!song || !caption) return;
  song.classList.remove("wrap");
  caption.classList.remove("wrap-title");
  song.replaceChildren(document.createTextNode(rawTitle));
  void song.offsetWidth;
  const maxW = song.clientWidth;
  if (!maxW || song.scrollWidth <= maxW + 0.75) return; // short titles stay on one line

  const cs = getComputedStyle(song);
  const chars = Array.from(rawTitle);
  const measure = (s) => measureTitle(s, cs);
  const ellipsis = "…";
  const ellipsisW = measure(ellipsis);

  // Trim only the trailing-overflow line, reserving room for the ellipsis glyph.
  function fitSecond(rest) {
    const arr = Array.from(rest);
    if (measure(rest) <= maxW + 0.35) return { text: rest, truncated: false, shown: arr.length };
    let lo = 0, hi = arr.length;
    while (lo < hi) {
      const mid = Math.ceil((lo + hi) / 2);
      const candidate = arr.slice(0, mid).join("").replace(/\s+$/, "");
      if (measure(candidate + ellipsis) <= maxW + 0.35) lo = mid; else hi = mid - 1;
    }
    const prefix = arr.slice(0, lo).join("").replace(/\s+$/, "");
    return { text: prefix + ellipsis, truncated: true, shown: prefix.length };
  }

  const isAsciiWord = (c) => !!c && /[A-Za-z0-9]/.test(c);
  let candidates = [];
  for (let k = 1; k < chars.length; k++) {
    const prev = chars[k - 1], next = chars[k];
    if (!(isAsciiWord(prev) && isAsciiWord(next))) candidates.push(k);
  }
  if (!candidates.length) { for (let k = 1; k < chars.length; k++) candidates.push(k); }

  let best = null;
  for (const k of candidates) {
    const left = chars.slice(0, k).join("").replace(/\s+$/, "");
    const rest = chars.slice(k).join("").replace(/^\s+/, "");
    if (!left || !rest) continue;
    const w1 = measure(left);
    if (w1 > maxW + 0.35) continue;
    const second = fitSecond(rest);
    const w2 = measure(second.text);
    if (!(w1 < w2 - 1)) continue; // first line must be visibly shorter than the second
    const shown = k + second.shown;
    const balance = Math.abs(w1 / Math.max(1, w2) - 0.72);
    if (!best || shown > best.shown || (shown === best.shown && balance < best.balance)) {
      best = { first: left, second: second.text, shown, balance };
    }
  }

  // Extremely narrow widgets / unusual characters: still keep the tapered rule if at all possible.
  if (!best) {
    for (let k = 1; k < chars.length; k++) {
      const left = chars.slice(0, k).join("").replace(/\s+$/, "");
      const rest = chars.slice(k).join("").replace(/^\s+/, "");
      if (!left || !rest || measure(left) > maxW + 0.35) continue;
      best = { first: left, second: fitSecond(rest).text, shown: k, balance: 0 };
      break;
    }
  }
  if (!best) return;

  song.classList.add("wrap");
  caption.classList.add("wrap-title");
  const a = document.createElement("span"), b = document.createElement("span");
  a.className = "song-line first"; b.className = "song-line second";
  a.textContent = best.first; b.textContent = best.second;
  song.replaceChildren(a, b);
}
function restartOrbit() {
  els.orbit.classList.remove("spinning");
  void els.orbit.offsetWidth;
  els.orbit.style.setProperty("--orbit-duration", clampNumber(opts.orbitSpeed, 48, 16, 120) + "s");
  if (opts.orbitMode === "orbit") els.orbit.classList.add("spinning");
}

function requestWindowSize(requested) {
  if (!widget.window || typeof widget.window.setSize !== "function") return;
  try {
    Promise.resolve(widget.window.setSize(requested, requested)).then(() => {
      updateGeometry();
      fitTitle();
      if (ringText) layoutRing(false, false);
    }).catch((e) => widget.log("lyric-orbit resize: " + e.message));
  } catch (e) { widget.log("lyric-orbit resize: " + e.message); }
}

function applySettings(raw) {
  opts = normalize(raw);
  const root = document.documentElement.style;
  const ar = rgb(opts.accentColor);
  const tr = rgb(opts.textColor);
  const opacity = clampNumber(opts.backgroundOpacity, 0, 0, 100) / 100;
  const font = String(opts.fontFamily || "").trim().replace(/"/g, "");
  const barBottom = /^#[0-9a-f]{6}$/i.test(String(opts.barColorBottom || "")) ? String(opts.barColorBottom) : "#ffb86b";
  const barMiddle = /^#[0-9a-f]{6}$/i.test(String(opts.barColorMiddle || "")) ? String(opts.barColorMiddle) : "#ff5f9e";
  const barTop = /^#[0-9a-f]{6}$/i.test(String(opts.barColorTop || "")) ? String(opts.barColorTop) : "#9d7bff";
  root.setProperty("--bar-color-1", barBottom);
  root.setProperty("--bar-color-2", barMiddle);
  root.setProperty("--bar-color-3", barTop);
  root.setProperty("--bar-glow-rgb", rgb(barMiddle).join(", "));
  paintBarGradients(barBottom, barMiddle, barTop);
  root.setProperty("--accent", `#${String(opts.accentColor).replace("#", "")}`);
  root.setProperty("--accent-rgb", ar.join(", "));
  root.setProperty("--lyric-text", `#${String(opts.textColor).replace("#", "")}`);
  root.setProperty("--lyric-rgb", tr.join(", "));
  root.setProperty("--orbit-font", font ? `"${font}"` : '"Noto Sans SC"');
  body.style.fontFamily = `${font ? `"${font}", ` : ""}"Microsoft YaHei UI", "Segoe UI", sans-serif`;
  body.style.setProperty("--panel-bg", rgba(opts.backgroundColor, opacity));
  body.style.setProperty("--panel-shadow", opacity > 0.005
    ? `0 12px 34px rgba(0, 0, 0, ${0.48 * Math.min(1, opacity + 0.2)}), inset 0 0 0 1px ${rgba(opts.textColor, 0.10)}`
    : "none");
  body.style.setProperty("--aura-opacity", opacity > 0.005 ? "1" : "0");
  body.classList.toggle("no-bg", opacity <= 0.005);
  body.classList.toggle("no-header", opts.showHeader === false);
  body.classList.toggle("no-trans", opts.showTranslation === false);
  body.classList.toggle("no-progress", opts.showProgress === false);

  const requested = clampNumber(opts.size, 300, 180, 680);
  if (lastSizeSetting !== requested) {
    lastSizeSetting = requested;
    requestWindowSize(requested);
  }
  updateGeometry();
  fitTitle();
  restartOrbit();
  if (ringText) layoutRing(false, false);
}

function setCover(m) {
  if (m.cover) {
    els.cover.src = m.cover;
    els.cover.hidden = false;
    els.posterFallback.hidden = true;
  } else {
    els.cover.hidden = true;
    els.posterFallback.hidden = false;
  }
}

/* Each character sits on a circle around the poster, rotated along its tangent. */
function layoutRing(animateIn, freshStart) {
  const chars = Array.from(ringText || "♪");
  const n = chars.length;
  const width = body.clientWidth || 300;
  const height = body.clientHeight || 300;
  const scale = Math.min(width, height) / 420;
  const baseFont = clampNumber(opts.fontSize, 26, 17, 40);
  const fontPx = baseFont * scale;
  // Inner edge of the lyric glyphs sits only ~3px outside the poster progress rim.
  // Ring sits fully outside poster radius (136u + 18u thickness); lyrics hug the ring outer edge.
  const radius = (272 * scale) / 2 + 18 * scale + 3.2 * scale + fontPx * 0.5;
  // Short phrases hug the top arc more closely; long lines wrap almost all the way around.
  const step = n > 1 ? Math.min(n <= 5 ? 24 : 30, 360 / n) : 0;

  els.orbit.replaceChildren();
  glyphs = [];
  lastLit = -1;
  const frag = document.createDocumentFragment();
  for (let i = 0; i < n; i++) {
    const ch = chars[i];
    const angle = (i - (n - 1) / 2) * step;
    const g = document.createElement("span");
    g.className = "glyph" + (ch === " " || ch === "\u3000" ? " space" : "") + (animateIn ? " enter" : "");
    const ink = document.createElement("span");
    ink.className = "ink";
    ink.textContent = ch === " " ? "\u00a0" : ch;
    g.appendChild(ink);
    g.style.setProperty("--i", i);
    g.style.transform = `translate(-50%, -50%) rotate(${angle.toFixed(3)}deg) translateY(${-radius.toFixed(2)}px)`;
    frag.appendChild(g);
    glyphs.push(g);
  }
  els.orbit.appendChild(frag);
  if (freshStart) restartOrbit();
}

function applyLitCount(lit) {
  const n = Math.max(0, Math.min(glyphs.length, lit));
  if (n === lastLit) return;
  for (let i = 0; i < glyphs.length; i++) glyphs[i].classList.toggle("on", i < n);
  lastLit = n;
}
function paintLit(progress) {
  if (!glyphs.length) return;
  const p = Math.max(0, Math.min(1, progress));
  applyLitCount(Math.round(p * glyphs.length));
}
/* KRC carries a real start offset for every Chinese character / English word.
 * Use those exact offsets for karaoke lighting instead of averaging over the line. */
function paintLitAt(line, elapsedInLine) {
  if (!Array.isArray(line.chars) || line.chars.length !== glyphs.length) return false;
  let lit = 0;
  while (lit < line.chars.length && line.chars[lit] <= elapsedInLine + 0.01) lit++;
  applyLitCount(lit);
  return true;
}

/* ── Native Kugou synchronization ──────────────────────────────────────────
 * Kugou reports position=0 / duration=0 to Windows, so widget.media.position()
 * loses the true offset on every pause or resume. Its native KRC cache carries
 * the real per-line timeline, and KuGou.ini carries a periodic native position
 * snapshot. We anchor a local clock to those snapshots and advance it only
 * while playing; pauses freeze it and resumes continue from the same point.
 */
const NATIVE_PYTHON = "C:\\Program Files\\Python310\\python.exe";
// Calibrated against Kugou's own visible playback clock over five samples: the ini snapshot clock trails real playback by roughly 4.4 s.
// A small lead is preferable to lagging behind the singer; the rate estimate refines it between snapshots.
const NATIVE_SNAPSHOT_LAG_MS = 4400;
// Small compensation for audio pipeline / output latency; native KRC timestamps still drive each glyph.
const KUGOU_OUTPUT_LEAD_MS = 150;
const INTRO_TEXT = "♪  前奏  ♪";
const INTERLUDE_TEXT = "♪  间奏  ♪";
const OUTRO_TEXT = "♪  尾奏  ♪";
let clock = {
  active: false, playing: false, pos: 0, lastWall: Date.now(), trackKey: "",
  intervals: [], stretchStart: null, snapMtime: 0, anchored: false,
  trackStartWall: 0, initialPlaying: false, rate: 1, lastNativePos: null, lastNativeMtime: 0, pauseCount: 0, ratePauseMark: 0
};
let bridgeSupported = true;
let bridgeBusy = false;

function advanceClock(now = Date.now()) {
  const dt = Math.max(0, now - clock.lastWall);
  if (clock.active && clock.playing) clock.pos += dt * clock.rate;
  clock.lastWall = now;
}
function activeElapsedSince(mtime, now) {
  let total = 0;
  for (const [a, b] of clock.intervals) {
    const lo = Math.max(a, mtime), hi = Math.min(b, now);
    if (hi > lo) total += hi - lo;
  }
  if (clock.stretchStart != null) {
    const lo = Math.max(clock.stretchStart, mtime);
    if (now > lo) total += now - lo;
  }
  // Widget started while the song was already playing: extend the first interval
  // back to the snapshot timestamp.
  if (!clock.anchored && clock.initialPlaying && mtime < clock.trackStartWall) {
    total += clock.trackStartWall - mtime;
  }
  return Math.max(0, total);
}
function currentPosition() {
  if (clock.active) return Math.max(0, clock.pos);
  return state && state.available ? Math.max(0, Number(widget.media.position(state)) || 0) : 0;
}
function normName(s) { return String(s || "").toLowerCase().replace(/[\s\-_—–－·•.,，。'’"“”()（）\[\]【】]+/g, ""); }
function snapshotMatches(snapTitle, m) {
  const snap = normName(snapTitle), title = normName(m && m.title), artist = normName(m && m.artist);
  if (!snap || !title || !snap.includes(title)) return false;
  return !artist || snap.includes(artist);
}

function showInterlude(text) {
  if (currentIndex === -2 && ringText === text) return;
  currentIndex = -2;
  ringText = text;
  body.classList.add("interlude");
  els.translation.hidden = true;
  els.translation.textContent = "";
  layoutRing(true, true);
  lastLit = -1;
}

function activateLine(index, pos) {
  if (index < 0 || index >= lines.length) return;
  const line = lines[index];
  if (index !== currentIndex) {
    currentIndex = index;
    body.classList.remove("interlude");
    ringText = line.text.trim() || "♪";
    layoutRing(true, true);
    if (opts.showTranslation && line.tr && line.tr.trim()) {
      els.translation.textContent = line.tr.trim();
      els.translation.hidden = false;
    } else {
      els.translation.hidden = true;
      els.translation.textContent = "";
    }
  }
  const next = lines[index + 1];
  const lineEnd = Number.isFinite(line.end) ? line.end
    : (next ? Math.max(line.t + 600, next.t) : Math.max(line.t + 1800, timelineDuration > 0 ? timelineDuration : line.t + 4200));
  const elapsed = pos - line.t;
  if (!paintLitAt(line, elapsed)) paintLit(elapsed / Math.max(350, lineEnd - line.t));
}

/* Playback progress is a real stroked circular arc. Canvas round line caps belong
 * to the arc itself, so they inherit the local gradient colour and merge seamlessly
 * when the loop closes. The gradient is cyclic: mint → sky → violet → sky → mint. */
function drawRimProgress(fraction) {
  if (!rimCanvas) rimCanvas = $("rimCanvas");
  if (!rimCanvas) return;
  const d = rimMetrics.diameter, thickness = rimMetrics.thickness;
  if (!(d > 0 && thickness > 0)) return;
  const dpr = window.devicePixelRatio || 1;
  const pixels = Math.max(1, Math.round(d * dpr));
  if (rimCanvas.width !== pixels || rimCanvas.height !== pixels) {
    rimCanvas.width = pixels;
    rimCanvas.height = pixels;
  }
  if (!rimCtx) rimCtx = rimCanvas.getContext("2d");
  const ctx = rimCtx;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, d, d);
  const p = Math.max(0, Math.min(1, Number(fraction) || 0));
  if (p <= 0.00025) return;
  const c = d / 2, r = c - thickness / 2;
  const start = -Math.PI / 2, sweep = Math.PI * 2 * p;
  const accent = /^#[0-9a-f]{6}$/i.test(String(opts.accentColor || "")) ? opts.accentColor : "#7de2c4";
  const sky = mixHex(accent, "#38bdf8", 0.72);
  const violet = mixHex(accent, "#a855f7", 0.86);
  let stroke = accent;
  if (typeof ctx.createConicGradient === "function") {
    stroke = ctx.createConicGradient(start, c, c);
    stroke.addColorStop(0.00, accent);
    stroke.addColorStop(0.24, sky);
    stroke.addColorStop(0.50, violet);
    stroke.addColorStop(0.76, sky);
    stroke.addColorStop(1.00, accent);
  }
  ctx.save();
  ctx.lineWidth = thickness;
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  ctx.strokeStyle = stroke;
  ctx.shadowColor = rgba(accent, 0.56);
  ctx.shadowBlur = Math.max(2, thickness * 0.36);
  ctx.beginPath();
  ctx.arc(c, c, r, start, start + sweep, false);
  ctx.stroke();
  ctx.restore();
}

function paintTimelineProgress(actualPosition) {
  const total = timelineDuration > 0 ? timelineDuration : (state && state.duration > 0 ? state.duration : 0);
  if (!(total > 0)) return;
  const fraction = Math.max(0, Math.min(1, actualPosition / total));
  const rounded = Math.round(fraction * 1000) / 10;
  if (rounded === lastProgress) return;
  lastProgress = rounded;
  drawRimProgress(fraction);
  const angle = fraction * 360;
  els.rimProgress.style.setProperty("--rim-mid", (angle / 2).toFixed(2) + "deg");
  els.rimProgress.style.setProperty("--rim-end", angle.toFixed(2) + "deg");
  const rad = angle * Math.PI / 180;
  const capRadius = Math.max(0, rimMetrics.diameter / 2 - rimMetrics.thickness / 2);
  els.rimProgress.style.setProperty("--cap-x", (Math.sin(rad) * capRadius).toFixed(2) + "px");
  els.rimProgress.style.setProperty("--cap-y", (-Math.cos(rad) * capRadius).toFixed(2) + "px");
  els.rimProgress.style.setProperty("--rim-cap-opacity", fraction > 0.0005 ? "1" : "0");
}

function renderAt(actualPosition) {
  if (!lines.length) return;
  const pos = actualPosition + clampNumber(opts.lyricOffset, 0, -3000, 3000);
  const first = lines[0], last = lines[lines.length - 1];
  if (pos < first.t) {
    showInterlude(INTRO_TEXT);
    paintTimelineProgress(actualPosition);
    return;
  }
  if (Number.isFinite(last.end) && pos > last.end) {
    showInterlude(OUTRO_TEXT);
    paintTimelineProgress(actualPosition);
    return;
  }
  let idx = 0;
  let lo = 0, hi = lines.length - 1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    if (lines[mid].t <= pos) { idx = mid; lo = mid + 1; } else hi = mid - 1;
  }
  const line = lines[idx], next = lines[idx + 1];
  // KRC supplies each line's real start AND end. Long instrumental gaps must not
  // leave the previous sentence hanging until the next verse begins.
  if (Number.isFinite(line.end) && pos > line.end) {
    showInterlude(next ? INTERLUDE_TEXT : OUTRO_TEXT);
    paintTimelineProgress(actualPosition);
    return;
  }
  if (!line.text.trim()) {
    showInterlude(next ? INTERLUDE_TEXT : OUTRO_TEXT);
    paintTimelineProgress(actualPosition);
    return;
  }
  activateLine(idx, pos);
  paintTimelineProgress(actualPosition);
}

function showRingStatus(text) {
  lines = [];
  currentIndex = -1;
  ringText = text;
  body.classList.remove("interlude");
  els.translation.hidden = true;
  els.translation.textContent = "";
  layoutRing(false, true);
  lastProgress = -1;
  timelineDuration = 0;
  els.rimProgress.style.setProperty("--rim-mid", "0deg");
  els.rimProgress.style.setProperty("--rim-end", "0deg");
  els.rimProgress.style.setProperty("--rim-cap-opacity", "0");
  drawRimProgress(0);
}

function tick() {
  advanceClock(Date.now());
  if (state && state.available && lines.length && (state.playing || dirty)) {
    dirty = false;
    try { renderAt(currentPosition()); } catch (e) { widget.log("lyric-orbit: " + e.message); }
  }
  requestAnimationFrame(tick);
}

async function nativeLyrics(title, artist) {
  // On a Kugou track change the SMTC title arrives a fraction before its KRC cache
  // finishes writing, so retry briefly instead of falling back to a mismatched online version.
  const isKugou = !!(state && state.app && /kugou|酷狗/i.test(state.app.name || ""));
  const attempts = isKugou ? 16 : 2;
  for (let attempt = 0; attempt < attempts; attempt++) {
    try {
      const r = await widget.shell.exec(NATIVE_PYTHON, ["krc_sync.py", "lyrics", title || "", artist || ""], { timeout: 9000 });
      if (r.ok && r.stdout.trim()) {
        const data = JSON.parse(r.stdout.trim());
        if (data && data.ok && data.found && Array.isArray(data.lines) && data.lines.length) return data;
      }
    } catch (e) {
      if (attempt === 0) widget.log("lyric-orbit native lyric lookup: " + e.message);
      break;
    }
    if (attempt + 1 < attempts) await new Promise((resolve) => setTimeout(resolve, 350));
  }
  return null;
}
async function fetchLyrics(token) {
  showRingStatus("正在同步歌词");
  try {
    const title = state && state.title || "", artist = state && state.artist || "";
    let found = [], source = "", native = null;
    native = await nativeLyrics(title, artist);
    if (token !== loadToken) return;
    if (native) {
      found = native.lines.filter((l) => l && typeof l.t === "number" && l.text != null);
      timelineDuration = Number(native.durationMs) || Math.max(0, ...found.map((l) => Number(l.end) || l.t));
      source = native.source;
    } else {
      // Fallback for other players / tracks without a cached native KRC.
      const result = await widget.media.lyrics();
      if (token !== loadToken) return;
      const raw = result && result.lyrics && result.lyrics.found ? (result.lyrics.lines || []) : [];
      found = raw.filter((l) => l && typeof l.t === "number" && l.text != null);
      timelineDuration = Number(result && result.duration) || 0;
      if (!(timelineDuration > 0) && found.length) timelineDuration = Math.max(12000, found[found.length - 1].t + 8000);
      source = result && result.lyrics && result.lyrics.source || "media-api";
    }
    if (!found.length) {
      showRingStatus("这首歌暂时没有同步歌词");
      return;
    }
    lines = found;
    currentIndex = -1;
    dirty = true;
    renderAt(currentPosition());
    widget.log("lyric-orbit: " + lines.length + " lines from " + source + ", durationMs=" + Math.round(timelineDuration));
  } catch (e) {
    if (token !== loadToken) return;
    showRingStatus("歌词暂时走丢了 请稍后再试");
    widget.log("lyric-orbit fetch: " + e.message);
  }
}

async function pollKugouSnapshot() {
  if (bridgeBusy || !bridgeSupported) return;
  bridgeBusy = true;
  try {
    const r = await widget.shell.exec(NATIVE_PYTHON, ["krc_sync.py", "position"], { timeout: 4500 });
    if (r.ok && r.stdout.trim()) {
      const snap = JSON.parse(r.stdout.trim());
      const now = Date.now();
      advanceClock(now);
      if (state && state.available && clock.active) {
        const mem = snap.memory;
        const memPos = mem && mem.ok ? Number(mem.posMs) : NaN;
        if (Number.isFinite(memPos) && memPos >= 0) {
          // Authoritative: read the live millisecond counter from the Kugou player process.
          const oldPos = clock.pos;
          const audiblePos = memPos + KUGOU_OUTPUT_LEAD_MS;
          clock.pos = audiblePos;
          clock.rate = 1.0;              // between memory reads, one wall millisecond = one playback millisecond
          clock.lastWall = now;
          clock.anchored = true;
          dirty = true;
          if (!clock.memAnchored || now - (clock.lastMemLogAt || 0) > 10000) {
            widget.log("lyric-orbit sync: MEMORY pos=" + Math.round(memPos) + "ms drift=" + Math.round(audiblePos - oldPos) + "ms pid=" + mem.pid + " addr=" + mem.addr);
            clock.lastMemLogAt = now;
          }
          clock.memAnchored = true;
        } else if (!clock.memAnchored && snap.ok && snapshotMatches(snap.title, state)) {
          // Last-resort fallback only while the memory bridge is unavailable: native snapshot interpolation, no invented lead.
          const elapsed = activeElapsedSince(snap.mtime, now);
          clock.pos = Math.max(0, snap.pos + elapsed);
          clock.rate = 1.0;
          clock.lastWall = now;
          clock.anchored = true;
          dirty = true;
        }
      }
    }
  } catch (e) {
    if (bridgeSupported) widget.log("lyric-orbit bridge unavailable: " + e.message);
    bridgeSupported = false;
  }
  bridgeBusy = false;
}

async function bridgeLoop() {
  await pollKugouSnapshot();
  setTimeout(bridgeLoop, bridgeSupported ? 650 : 5000);
}

/* Hover playback controls */
function updateControlState(m) {
  if (!els.ctlPrev || !els.ctlPlay || !els.ctlNext) return;
  const available = !!(m && m.available);
  const playing = !!(m && m.playing);
  const can = (m && m.can) || {};
  els.ctlPrev.disabled = !available || can.previous === false;
  els.ctlNext.disabled = !available || can.next === false;
  els.ctlPlay.disabled = !available || (playing ? can.pause === false : can.play === false);
  els.ctlPlay.classList.toggle("is-playing", available && playing);
  const playLabel = playing ? "暂停" : "播放";
  els.ctlPlay.setAttribute("aria-label", playLabel);

}
async function runControl(btn, action, label) {
  if (!btn || btn.disabled || btn.classList.contains("busy")) return;
  btn.classList.add("busy");
  try {
    const result = await action();
    widget.log("lyric-orbit control: " + label + (result === false ? " (not accepted)" : ""));
  } catch (e) {
    widget.log("lyric-orbit control " + label + ": " + e.message);
  } finally {
    window.setTimeout(() => { btn.classList.remove("busy"); btn.blur(); }, 220);
  }
}
if (els.ctlPrev && els.ctlPlay && els.ctlNext) {
  els.ctlPrev.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); runControl(els.ctlPrev, () => widget.media.previous(), "previous"); });
  els.ctlPlay.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); runControl(els.ctlPlay, () => (state && state.playing ? widget.media.pause() : widget.media.play()), "toggle-play"); });
  els.ctlNext.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); runControl(els.ctlNext, () => widget.media.next(), "next"); });
}
function onMedia(m) {
  const now = Date.now();
  advanceClock(now);
  state = m || {};
  const available = !!state.available;
  body.classList.toggle("playing", available && !!state.playing);
  body.classList.toggle("paused", available && !state.playing);
  body.classList.toggle("idle", !available);
  updateControlState(state);

  if (!available) {
    if (clock.playing && clock.stretchStart != null) {
      clock.intervals.push([clock.stretchStart, now]);
      clock.stretchStart = null;
    }
    clock.playing = false; clock.active = false; clock.trackKey = ""; clock.intervals = []; clock.lastWall = now;
    trackKey = "";
    ++loadToken;
    rawTitle = "歌词";
    els.song.textContent = "歌词";
    fitTitle();
    els.artist.textContent = "播放音乐后开始环绕";
    setCover({});
    showRingStatus("♪  听一首歌  让歌词绕着海报流动  ♪");
    return;
  }

  rawTitle = String(state.title || "正在播放").replace(/\s+/g, " ").trim() || "正在播放";
  els.song.textContent = rawTitle;
  els.artist.textContent = state.artist || (state.app && state.app.name) || "未知歌手";
  fitTitle();
  setCover(state);
  const key = [state.title || "", state.artist || "", state.album || ""].join("|");
  if (key !== clock.trackKey || !clock.active) {
    trackKey = key;
    lines = [];
    currentIndex = -1;
    lastProgress = -1;
    timelineDuration = 0;
    els.rimProgress.style.setProperty("--rim-mid", "0deg");
    els.rimProgress.style.setProperty("--rim-end", "0deg");
  els.rimProgress.style.setProperty("--rim-cap-opacity", "0");
  drawRimProgress(0);
    let seed = 0;
    try { seed = Math.max(0, Number(widget.media.position(state)) || 0); } catch (e) {}
    clock.active = true;
    clock.playing = !!state.playing;
    clock.pos = seed;
    clock.lastWall = now;
    clock.trackKey = key;
    clock.intervals = [];
    clock.stretchStart = state.playing ? now : null;
    clock.snapMtime = 0;
    clock.anchored = false;
    clock.trackStartWall = now;
    clock.initialPlaying = !!state.playing;
    clock.rate = 1; clock.lastNativePos = null; clock.lastNativeMtime = 0; clock.pauseCount = 0; clock.ratePauseMark = 0; clock.memAnchored = false; clock.lastMemLogAt = 0;
    fetchLyrics(++loadToken);
  } else {
    if (clock.playing && !state.playing) {
      if (clock.stretchStart != null) { clock.intervals.push([clock.stretchStart, now]); clock.stretchStart = null; }
      clock.pauseCount += 1;
      // Keep the last predicted position instead of letting Kugou's 0 overwrite it.
    } else if (!clock.playing && state.playing) {
      clock.stretchStart = now;
    }
    clock.playing = !!state.playing;
    clock.lastWall = now;
  }
  dirty = true;
}

applySettings(widget.settings.get());
widget.settings.onChange((s) => applySettings(s));

if (typeof ResizeObserver !== "undefined") {
  let resizeRaf = 0;
  let snapTimer = 0;
  new ResizeObserver(() => {
    cancelAnimationFrame(resizeRaf);
    resizeRaf = requestAnimationFrame(() => {
      updateGeometry();
      fitTitle();
      if (ringText) layoutRing(false, false);
    });
    clearTimeout(snapTimer);
    snapTimer = window.setTimeout(async () => {
      const w = body.clientWidth || 0;
      const h = body.clientHeight || 0;
      if (Math.abs(w - h) > 2) {
        const side = clampNumber(Math.round((w + h) / 2), 300, 200, 680);
        try { await widget.window.setSize(side, side); } catch (e) { widget.log("lyric-orbit square snap: " + e.message); }
      }
    }, 260);
  }).observe(body);
}

setCover({});
updateGeometry();
showRingStatus("♪  听一首歌  让歌词绕着海报流动  ♪");
widget.media.get().then(onMedia).catch((e) => widget.log("lyric-orbit media: " + e.message));
widget.media.onChange(onMedia);
requestAnimationFrame(tick);
setTimeout(bridgeLoop, 700);
setTimeout(spectrumHostLoop, 120);
setTimeout(spectrumPollLoop, 480);