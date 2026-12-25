const { contextBridge, ipcRenderer } = require("electron");

let currentMedia = null;
const mediaListeners = new Set();
ipcRenderer.on("media:changed", (_event, state) => {
  currentMedia = state;
  for (const listener of Array.from(mediaListeners)) {
    try { listener(state); } catch (_) {}
  }
});

function subscribe(channel, listener) {
  const wrapped = (_event, value) => { try { listener(value); } catch (_) {} };
  ipcRenderer.on(channel, wrapped);
  return () => ipcRenderer.removeListener(channel, wrapped);
}

contextBridge.exposeInMainWorld("widget", {
  settings: {
    get: () => ipcRenderer.invoke("settings:get"),
    onChange: (listener) => subscribe("settings:changed", listener)
  },
  media: {
    get: async () => {
      currentMedia = await ipcRenderer.invoke("media:get");
      return currentMedia;
    },
    onChange: (listener) => {
      mediaListeners.add(listener);
      return () => mediaListeners.delete(listener);
    },
    position: (state) => {
      if (!state) return currentMedia && currentMedia.position || 0;
      const base = Number(state.position) || 0;
      if (!state.playing) return base;
      return base + Math.max(0, Date.now() - (Number(state.updated) || Date.now()));
    },
    play: () => ipcRenderer.invoke("media:action", "play"),
    pause: () => ipcRenderer.invoke("media:action", "pause"),
    toggle: () => ipcRenderer.invoke("media:action", "toggle"),
    next: () => ipcRenderer.invoke("media:action", "next"),
    previous: () => ipcRenderer.invoke("media:action", "previous"),
    lyrics: async () => ({ title: currentMedia && currentMedia.title || "", artist: currentMedia && currentMedia.artist || "", duration: 0, lyrics: { found: false, lines: [] } })
  },
  spectrum: {
    get: () => ipcRenderer.invoke("spectrum:get"),
    onChange: (listener) => subscribe("spectrum:changed", listener)
  },
  window: {
    getSize: () => ipcRenderer.invoke("window:getSize"),
    setSize: (width, height) => ipcRenderer.invoke("window:setSize", { width, height }),
    startDrag: () => ipcRenderer.invoke("window:getSize")
  },
  shell: {
    exec: (command, args, options) => ipcRenderer.invoke("shell:exec", { command: String(command || ""), args: Array.isArray(args) ? args : [], options: options || {} })
  },
  log: (...parts) => ipcRenderer.send("renderer:log", parts.map((x) => {
    if (typeof x === "string") return x;
    try { return JSON.stringify(x); } catch (_) { return String(x); }
  }).join(" "))
});

contextBridge.exposeInMainWorld("orbitHost", {
  isStandalone: true,
  beginDrag: () => ipcRenderer.send("window:drag-start"),
  endDrag: () => ipcRenderer.send("window:drag-end")
});
