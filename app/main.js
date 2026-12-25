const { app, BrowserWindow, Tray, Menu, ipcMain, nativeImage, screen, shell } = require("electron");
const path = require("path");
const fs = require("fs");
const { spawn } = require("child_process");

const APP_NAME = "环映歌词";
const APP_VERSION = require("../package.json").version;
const IS_DEV = !app.isPackaged;
app.setPath("userData", path.join(app.getPath("appData"), "orbit-lyrics"));

const DEFAULT_SETTINGS = {
  size: 300,
  alwaysOnTop: true,
  clickThrough: false,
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

let win = null;
let tray = null;
let quitting = false;
let settings = {};
let settingsPath = "";
let logPath = "";
let dragTimer = null;
let saveBoundsTimer = null;
let mediaState = {
  available: false, title: "", artist: "", album: "", playing: false, position: 0,
  duration: 0, updated: Date.now(), cover: null, app: { id: "kugou", name: "酷狗音乐", icon: null },
  can: { previous: true, next: true, play: true, pause: true, toggle: true, seek: false }
};
let lastSample = null;
let optimisticPlay = null;
let optimisticUntil = 0;
let spectrumProc = null;
let spectrumRestartTimer = null;
const SPECTRUM_BANDS = 15;
let spectrumState = { available: false, bands: new Array(SPECTRUM_BANDS).fill(0), peak: 0, updated: 0, error: "" };

const SIZES = [200, 240, 280, 300, 340, 380, 420, 480, 540, 620, 680];

function log(line) {
  try {
    if (!logPath) return;
    fs.appendFileSync(logPath, `[${new Date().toISOString()}] ${line}\n`, "utf8");
  } catch (_) {}
}

function loadSettings() {
  const userData = app.getPath("userData");
  fs.mkdirSync(userData, { recursive: true });
  settingsPath = path.join(userData, "settings.json");
  logPath = path.join(userData, "orbit.log");
  let stored = {};
  try { stored = JSON.parse(fs.readFileSync(settingsPath, "utf8")); } catch (_) {}
  settings = Object.assign({}, DEFAULT_SETTINGS, stored || {});
  settings.size = clampSize(settings.size);
}

function saveSettings() {
  try {
    fs.mkdirSync(path.dirname(settingsPath), { recursive: true });
    fs.writeFileSync(settingsPath, JSON.stringify(settings, null, 2), "utf8");
  } catch (e) { log("save settings: " + e.message); }
}

function clampSize(v) {
  const n = Math.round(Number(v) || 300);
  return Math.max(180, Math.min(680, n));
}

function helperInvocation(args) {
  const python = process.env.ORBITLYRICS_PYTHON || "python";
  const script = path.join(__dirname, "..", "bridge", "krc_sync.py");
  // Development on the build machine can use the signed system Python.
  if (IS_DEV || process.env.ORBITLYRICS_USE_PYTHON === "1") {
    return { cmd: python, args: [script, ...args] };
  }
  const exe = path.join(process.resourcesPath, "bridge", "krc_bridge", "krc_bridge.exe");
  return { cmd: exe, args };
}

function runHelper(args, timeoutMs = 5000) {
  return new Promise((resolve) => {
    let invocation;
    try { invocation = helperInvocation(args); }
    catch (e) { resolve({ code: -1, ok: false, stdout: "", stderr: e.message, timedOut: false, truncated: false }); return; }
    let stdout = "", stderr = "", done = false, timedOut = false;
    const child = spawn(invocation.cmd, invocation.args, { windowsHide: true, stdio: ["ignore", "pipe", "pipe"] });
    const timer = setTimeout(() => {
      timedOut = true;
      try { child.kill(); } catch (_) {}
    }, timeoutMs);
    child.stdout.on("data", (d) => { stdout += d.toString("utf8"); });
    child.stderr.on("data", (d) => { stderr += d.toString("utf8"); });
    const finish = (code, err) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (err && !stderr) stderr = err.message || String(err);
      resolve({ code: typeof code === "number" ? code : -1, ok: code === 0 && !timedOut, stdout, stderr, timedOut, truncated: false });
    };
    child.on("error", (err) => finish(-1, err));
    child.on("close", (code) => finish(code));
  });
}

function spectrumInvocation() {
  const python = process.env.ORBITLYRICS_PYTHON || "python";
  const env = Object.assign({}, process.env, { PYTHONUTF8: "1", PYTHONIOENCODING: "utf-8" });
  if (IS_DEV || process.env.ORBITLYRICS_USE_PYTHON === "1") {
    return { cmd: python, args: [path.join(__dirname, "..", "bridge", "audio_spectrum.py")], env };
  }
  return { cmd: path.join(process.resourcesPath, "bridge", "audio_spectrum", "audio_spectrum.exe"), args: [], env };
}

function broadcastSpectrum() {
  if (win && !win.isDestroyed()) win.webContents.send("spectrum:changed", spectrumState);
}

/** Persistent WASAPI loopback -> FFT analyser. Never synthesises bar motion. */
function startSpectrum() {
  if (quitting || spectrumProc) return;
  let invocation;
  try { invocation = spectrumInvocation(); }
  catch (e) { log("spectrum invocation: " + e.message); return; }
  let child;
  try {
    child = spawn(invocation.cmd, invocation.args, { windowsHide: true, stdio: ["ignore", "pipe", "pipe"], env: invocation.env });
  } catch (e) { log("spectrum spawn: " + e.message); return; }
  spectrumProc = child;
  let buffer = "", stderrBuffer = "";
  child.stdout.on("data", (chunk) => {
    buffer += chunk.toString("utf8");
    let nl;
    while ((nl = buffer.indexOf("\n")) >= 0) {
      const line = buffer.slice(0, nl).trim();
      buffer = buffer.slice(nl + 1);
      if (!line) continue;
      try {
        const msg = JSON.parse(line);
        const raw = Array.isArray(msg.bands) && msg.bands.length === SPECTRUM_BANDS ? msg.bands : new Array(SPECTRUM_BANDS).fill(0);
        const bands = raw.map((v) => Math.max(0, Math.min(1, Number(v) || 0)));
        spectrumState = { available: !!msg.available, bands, peak: Math.max(...bands), updated: Date.now(), error: msg.error || "" };
        broadcastSpectrum();
      } catch (e) { log("spectrum parse: " + e.message); }
    }
  });
  child.stderr.on("data", (chunk) => {
    stderrBuffer += chunk.toString("utf8");
    let nl;
    while ((nl = stderrBuffer.indexOf("\n")) >= 0) {
      const line = stderrBuffer.slice(0, nl).trim();
      stderrBuffer = stderrBuffer.slice(nl + 1);
      if (line) log("spectrum: " + line);
    }
  });
  child.on("error", (err) => log("spectrum process: " + err.message));
  child.on("close", (code) => {
    if (spectrumProc === child) spectrumProc = null;
    log("spectrum analyser exited: " + code);
    spectrumState = { available: false, bands: new Array(SPECTRUM_BANDS).fill(0), peak: 0, updated: Date.now(), error: "analyser exited" };
    broadcastSpectrum();
    if (!quitting) {
      clearTimeout(spectrumRestartTimer);
      spectrumRestartTimer = setTimeout(startSpectrum, 1200);
    }
  });
}

function stopSpectrum() {
  clearTimeout(spectrumRestartTimer);
  spectrumRestartTimer = null;
  const child = spectrumProc;
  spectrumProc = null;
  if (child) { try { child.kill(); } catch (_) {} }
}

function parseNowPlaying(snap) {
  const raw = String(snap && snap.windowTitle || "").replace(/\s*-\s*酷狗音乐\s*$/, "").trim();
  if (!raw) return null;
  const i = raw.indexOf(" - ");
  if (i > 0) return { artist: raw.slice(0, i).trim(), title: raw.slice(i + 3).trim() };
  return { artist: "", title: raw };
}

function broadcastMedia() {
  if (win && !win.isDestroyed()) win.webContents.send("media:changed", mediaState);
}

function updateMediaFromSnapshot(snap) {
  if (!snap || !snap.ok) return;
  const mem = snap.memory;
  const now = Date.now();
  const parsed = parseNowPlaying(snap);
  if (!mem || !mem.ok || !parsed || !parsed.title) {
    if (mediaState.available) {
      mediaState = Object.assign({}, mediaState, { available: false, playing: false });
      broadcastMedia();
    }
    return;
  }
  const pos = Math.max(0, Number(mem.posMs) || 0);
  const changedTrack = !lastSample || lastSample.pid !== mem.pid || lastSample.pos > pos + 500 || lastSample.raw !== parsed.artist + " - " + parsed.title;
  let playing = mediaState.playing;
  if (lastSample && lastSample.pid === mem.pid) {
    if (changedTrack) playing = true;
    else if (pos > lastSample.pos + 5) playing = true;
    else if (Math.abs(pos - lastSample.pos) <= 5) playing = false;
  } else {
    playing = pos > 0 || changedTrack;
  }
  if (optimisticPlay !== null && now < optimisticUntil) {
    playing = optimisticPlay;
    if ((optimisticPlay && pos > (lastSample && lastSample.pos || pos)) || (!optimisticPlay && lastSample && Math.abs(pos - lastSample.pos) <= 5)) {
      optimisticPlay = null;
    }
  } else {
    optimisticPlay = null;
  }
  lastSample = { pid: mem.pid, pos, raw: parsed.artist + " - " + parsed.title };
  const can = { previous: true, next: true, seek: false, toggle: true, play: !playing, pause: playing };
  mediaState = {
    available: true, title: parsed.title, artist: parsed.artist, album: "", playing,
    position: pos, duration: 0, updated: now, cover: null,
    app: { id: "kugou", name: "酷狗音乐", icon: null }, can
  };
  broadcastMedia();
}

async function refreshMedia() {
  const r = await runHelper(["position"], 4500);
  if (r.ok) {
    try { updateMediaFromSnapshot(JSON.parse(r.stdout.trim())); } catch (e) { log("media parse: " + e.message); }
  }
  return mediaState;
}

async function mediaAction(action) {
  let key = action;
  let expected = null;
  if (action === "play") { key = "playpause"; expected = true; }
  else if (action === "pause") { key = "playpause"; expected = false; }
  else if (action === "toggle" || action === "playpause") { key = "playpause"; expected = !mediaState.playing; }
  else if (action === "next" || action === "previous") { expected = true; }
  const r = await runHelper(["control", key], 3500);
  if (r.ok) {
    if (expected !== null) {
      optimisticPlay = expected;
      optimisticUntil = Date.now() + 1400;
      mediaState = Object.assign({}, mediaState, {
        playing: expected,
        can: Object.assign({}, mediaState.can, { play: !expected, pause: expected })
      });
      broadcastMedia();
    }
    return true;
  }
  log("media action failed: " + (r.stderr || r.code));
  return false;
}

function trayTemplate() {
  const sizeItems = SIZES.map((s) => ({
    label: `${s} px`, type: "radio", checked: settings.size === s,
    click: () => applySizeFromTray(s)
  }));
  return [
    { label: `${APP_NAME}  v${APP_VERSION}`, enabled: false },
    { type: "separator" },
    { label: win && win.isVisible() ? "隐藏歌词" : "显示歌词", click: toggleVisible },
    { label: "窗口大小", submenu: sizeItems },
    { label: "始终显示在最前", type: "checkbox", checked: settings.alwaysOnTop !== false, click: (item) => { settings.alwaysOnTop = item.checked; saveSettings(); applyWindowFlags(); } },
    { label: "鼠标穿透（点击直接落到桌面）", type: "checkbox", checked: !!settings.clickThrough, click: (item) => { settings.clickThrough = item.checked; saveSettings(); applyWindowFlags(); } },
    { type: "separator" },
    { label: "移回屏幕右侧", click: resetPosition },
    { label: "打开数据目录", click: () => shell.openPath(app.getPath("userData")) },
    { label: "查看运行日志", click: () => shell.openPath(logPath) },
    { type: "separator" },
    { label: "退出环映歌词", click: () => { quitting = true; app.quit(); } }
  ];
}

function rebuildTray() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate(trayTemplate()));
  tray.setToolTip(`${APP_NAME} v${APP_VERSION}`);
}

function toggleVisible() {
  if (!win) return;
  if (win.isVisible()) win.hide(); else win.showInactive();
  rebuildTray();
}

function applySizeFromTray(size) {
  const s = clampSize(size);
  settings.size = s;
  saveSettings();
  if (win) {
    const [x, y] = win.getPosition();
    const bounds = win.getBounds();
    const cx = bounds.x + Math.round(bounds.width / 2), cy = bounds.y + Math.round(bounds.height / 2);
    win.setBounds({ x: cx - Math.round(s / 2), y: cy - Math.round(s / 2), width: s, height: s });
  }
  if (win && !win.isDestroyed()) win.webContents.send("settings:changed", Object.assign({}, settings));
  rebuildTray();
}

function resetPosition() {
  if (!win) return;
  const wa = screen.getPrimaryDisplay().workArea;
  const s = settings.size || 300;
  win.setBounds({ x: wa.x + wa.width - s - 40, y: wa.y + Math.round((wa.height - s) * 0.45), width: s, height: s });
}

function applyWindowFlags() {
  if (!win) return;
  win.setAlwaysOnTop(settings.alwaysOnTop !== false, "floating");
  win.setIgnoreMouseEvents(!!settings.clickThrough, { forward: true });
}

function scheduleSaveBounds() {
  clearTimeout(saveBoundsTimer);
  saveBoundsTimer = setTimeout(() => {
    if (!win || win.isDestroyed()) return;
    const b = win.getBounds();
    const display = screen.getDisplayMatching(b);
    const wa = display.workArea;
    const visible = b.x + b.width > wa.x + 30 && b.x < wa.x + wa.width - 30 && b.y + b.height > wa.y + 30 && b.y < wa.y + wa.height - 30;
    if (visible) { settings.bounds = b; saveSettings(); }
  }, 280);
}

function createWindow() {
  const wa = screen.getPrimaryDisplay().workArea;
  const s = clampSize(settings.size);
  let bounds = settings.bounds && Number.isFinite(settings.bounds.x) ? settings.bounds : null;
  if (bounds) {
    const cx = bounds.x + bounds.width / 2, cy = bounds.y + bounds.height / 2;
    bounds = { x: Math.round(cx - s / 2), y: Math.round(cy - s / 2), width: s, height: s };
  } else {
    bounds = { x: wa.x + wa.width - s - 40, y: wa.y + Math.round((wa.height - s) * 0.45), width: s, height: s };
  }
  win = new BrowserWindow({
    ...bounds,
    title: APP_NAME,
    transparent: true,
    backgroundColor: "#00000000",
    frame: false,
    hasShadow: false,
    resizable: true,
    maximizable: false,
    minimizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    show: false,
    alwaysOnTop: settings.alwaysOnTop !== false,
    icon: path.join(__dirname, "..", "assets", "icon.png"),
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
      backgroundThrottling: false,
      devTools: IS_DEV
    }
  });
  win.setMenuBarVisibility(false);
  applyWindowFlags();
  win.loadFile(path.join(__dirname, "renderer", "index.html"));
  win.once("ready-to-show", () => { if (!process.env.ORBITLYRICS_HIDDEN) win.showInactive(); });
  win.on("move", scheduleSaveBounds);
  win.on("resized", scheduleSaveBounds);
  win.on("close", (e) => { if (!quitting) { e.preventDefault(); win.hide(); rebuildTray(); } });
  win.on("closed", () => { win = null; });
}

function setupIpc() {
  ipcMain.handle("settings:get", () => Object.assign({}, settings));
  ipcMain.handle("window:getSize", () => {
    const b = win.getBounds();
    return { width: b.width, height: b.height };
  });
  ipcMain.handle("window:setSize", (_event, size) => {
    if (!win || win.isDestroyed()) return { width: 0, height: 0 };
    const s = clampSize(size && size.width);
    const b = win.getBounds();
    if (b.width !== s || b.height !== s) {
      const cx = b.x + b.width / 2, cy = b.y + b.height / 2;
      win.setBounds({ x: Math.round(cx - s / 2), y: Math.round(cy - s / 2), width: s, height: s });
    }
    if (settings.size !== s) { settings.size = s; saveSettings(); rebuildTray(); }
    return { width: s, height: s };
  });
  ipcMain.handle("shell:exec", async (_event, req) => {
    const args = Array.isArray(req && req.args) ? req.args.map(String) : [];
    // Renderer only asks for its bundled krc_sync bridge; never run arbitrary commands from page content.
    const bridgeArgs = args.length && /krc_sync\.py$/i.test(args[0]) ? args.slice(1) : args;
    const r = await runHelper(bridgeArgs, (req && req.options && req.options.timeout) || 5000);
    if (bridgeArgs[0] === "position" && r.ok) {
      try { updateMediaFromSnapshot(JSON.parse(r.stdout.trim())); } catch (e) { log("position parse: " + e.message); }
    }
    return r;
  });
  ipcMain.handle("media:get", async () => {
    if (!mediaState.available) await refreshMedia();
    return Object.assign({}, mediaState, { updated: mediaState.available && mediaState.playing ? mediaState.updated : Date.now() });
  });
  ipcMain.handle("media:action", async (_event, action) => mediaAction(action));
  ipcMain.handle("spectrum:get", () => Object.assign({}, spectrumState, { bands: spectrumState.bands.slice() }));
  ipcMain.on("window:drag-start", () => {
    if (!win || win.isDestroyed()) return;
    clearInterval(dragTimer);
    const startCursor = screen.getCursorScreenPoint();
    const [, y] = win.getPosition();
    const [x] = win.getPosition();
    dragTimer = setInterval(() => {
      if (!win || win.isDestroyed()) { clearInterval(dragTimer); dragTimer = null; return; }
      const p = screen.getCursorScreenPoint();
      win.setPosition(Math.round(x + p.x - startCursor.x), Math.round(y + p.y - startCursor.y));
    }, 16);
  });
  ipcMain.on("window:drag-end", () => { clearInterval(dragTimer); dragTimer = null; scheduleSaveBounds(); });
  ipcMain.on("renderer:log", (_event, message) => log(String(message)));
}

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on("second-instance", () => { if (win) { win.showInactive(); rebuildTray(); } });
  app.whenReady().then(() => {
    app.setAppUserModelId("com.orbitlyrics.desktop");
    loadSettings();
    setupIpc();
    createWindow();
    startSpectrum();
    const iconPath = path.join(__dirname, "..", "assets", "icon.png");
    tray = new Tray(nativeImage.createFromPath(iconPath));
    tray.on("click", toggleVisible);
    tray.on("double-click", toggleVisible);
    rebuildTray();
    log(`${APP_NAME} ${APP_VERSION} started`);
  }).catch((e) => { try { fs.appendFileSync(path.join(app.getPath("userData"), "orbit.log"), "startup: " + e.stack + "\n"); } catch (_) {} });
  app.on("before-quit", () => { quitting = true; clearInterval(dragTimer); stopSpectrum(); saveSettings(); });
  app.on("window-all-closed", () => {});
  app.on("activate", () => { if (win) win.showInactive(); });
}
