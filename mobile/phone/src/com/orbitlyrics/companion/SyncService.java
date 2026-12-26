package com.orbitlyrics.companion;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** Persistent local bridge: foreground notification keeps the LAN state endpoint alive. */
public class SyncService extends Service {
  public static volatile boolean isRunning = false;
  private volatile boolean running = true;
  private volatile ServerSocket serverSocket;
  private final java.util.concurrent.ExecutorService workers = java.util.concurrent.Executors.newFixedThreadPool(8);
  private volatile String latestState = "{\"ok\":true,\"available\":false,\"playing\":false,\"position\":0,\"title\":\"\",\"artist\":\"\",\"lyric\":\"正在等待酷狗媒体会话\",\"source\":\"android-media-session\"}";
  private static final int NOTIFY_ID = 1786;
  private static final String CHANNEL = "orbit_sync";
  private android.os.PowerManager.WakeLock bleWakeLock;
  private long lastListenerRepair = 0;

  public void onCreate() {
    super.onCreate();
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (android.os.Build.VERSION.SDK_INT >= 26) {
      NotificationChannel ch = new NotificationChannel(CHANNEL, "酷狗歌词同步", NotificationManager.IMPORTANCE_LOW);
      ch.setDescription("保持环映歌词与红米手表的本地连接");
      nm.createNotificationChannel(ch);
    }
    Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
    b.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("环映歌词正在同步").setContentText("读取酷狗播放状态 · 本地端口 17860").setOngoing(true);
    // This is a long-lived Bluetooth SPP/connected-device bridge. Never include
    // Android 15's time-limited "dataSync" FGS type here: it is stopped after
    // ~6 hours per 24h even with a valid WakeLock and HyperOS whitelist.
    try {
      if (android.os.Build.VERSION.SDK_INT >= 29) {
        startForeground(NOTIFY_ID, b.build(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
      } else {
        startForeground(NOTIFY_ID, b.build());
      }
      isRunning = true;
    } catch (Throwable denied) {
      // Never crash-loop if an OEM revoked a runtime prerequisite; the
      // notification kicker may ask again after permissions are restored.
      isRunning = false;
      android.util.Log.e("OrbitBle", "foreground promotion denied", denied);
      stopSelf();
      return;
    }
    ensureHyperOsExemption();
    try{
      android.os.PowerManager pm=(android.os.PowerManager)getSystemService(POWER_SERVICE);
      bleWakeLock=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"OrbitLyrics:ble-sync");
      bleWakeLock.setReferenceCounted(false);bleWakeLock.acquire();
      com.orbitlyrics.companion.ble.VelaSppRunner.startFromSaved(this);
    }catch(Throwable t){android.util.Log.e("OrbitBle","service start failed",t);}
    Thread t = new Thread(this::serve, "orbit-lan-bridge");
    t.start();
    Thread u = new Thread(this::updateLoop, "orbit-state-updater");
    u.start();
  }

  /** Keep the latest snapshot warm. Network lyric lookups can never block the HTTP listener again. */
  private void updateLoop() {
    int ticks = 0;
    while (running) {
      if (ticks++ % 40 == 0) ensureHyperOsExemption();
      if (ticks % 18 == 0) ensureListenerBound();
      try {
        KugouListener listener = KugouListener.instance;
        if (listener != null) latestState = listener.readStateForService();
      } catch (Throwable t) {
        android.util.Log.i("OrbitLyrics", "update error " + t);
      }
      try { Thread.sleep(450); } catch (InterruptedException e) { break; }
    }
  }

  /** If a crash/low-memory kill left the notification binder detached, re-toggle only our listener component. */
  private void ensureListenerBound() {
    if (KugouListener.instance != null) return;
    long now = android.os.SystemClock.elapsedRealtime();
    if (now - lastListenerRepair < 10000) return;
    lastListenerRepair = now;
    try {
      final String key = "enabled_notification_listeners";
      final String mine = new android.content.ComponentName(this, KugouListener.class).flattenToString();
      String enabled = android.provider.Settings.Secure.getString(getContentResolver(), key);
      if (enabled == null) enabled = "";
      StringBuilder kept = new StringBuilder();
      for (String part : enabled.split(":")) {
        if (part.isEmpty() || part.equals(mine)) continue;
        if (kept.length() > 0) kept.append(':');
        kept.append(part);
      }
      boolean wrote = android.provider.Settings.Secure.putString(getContentResolver(), key, kept.toString());
      android.util.Log.i("OrbitLyrics", "notification listener self-heal wrote=" + wrote);
      final String restore = (kept.length() > 0 ? kept.toString() + ":" : "") + mine;
      new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
        try { android.provider.Settings.Secure.putString(getContentResolver(), key, restore); } catch (Throwable t) { android.util.Log.i("OrbitLyrics", "listener restore failed " + t); }
      }, 700);
    } catch (Throwable t) { android.util.Log.i("OrbitLyrics", "notification listener self-heal unavailable: " + t); }
  }

  /** HyperOS Greezer ignores ordinary Doze/AppOps exemptions. Keep our package in Xiaomi's real No-restrictions set, preserving other apps. */
  private void ensureHyperOsExemption() {
    final String key = "MILLET_NO_RESTRICT_APP";
    try {
      if (!android.provider.Settings.System.canWrite(this)) {
        android.util.Log.i("OrbitLyrics", "HyperOS whitelist needs WRITE_SETTINGS grant");
        return;
      }
      String current = android.provider.Settings.System.getString(getContentResolver(), key);
      if (current == null) current = "";
      boolean present = false;
      for (String part : current.split(",")) if ("com.orbitlyrics.companion".equals(part.trim())) present = true;
      if (present) return;
      String next = current.trim().isEmpty() ? "com.orbitlyrics.companion" : current.trim() + ", com.orbitlyrics.companion";
      boolean ok = android.provider.Settings.System.putString(getContentResolver(), key, next);
      android.util.Log.i("OrbitLyrics", "HyperOS no-restrictions self-heal ok=" + ok);
    } catch (Throwable t) { android.util.Log.i("OrbitLyrics", "HyperOS whitelist update unavailable: " + t); }
  }

  private void serve() {
    while (running) {
      ServerSocket ss = null;
      try {
        ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress("0.0.0.0", 17860));
        serverSocket = ss;
        android.util.Log.i("OrbitLyrics", "bridge listening on 17860");
        while (running) {
          Socket s = ss.accept();
          try {
            workers.execute(() -> handleClient(s));
          } catch (Throwable rejected) {
            android.util.Log.i("OrbitLyrics", "bridge busy " + rejected);
            try { s.close(); } catch (Throwable ignored) {}
          }
        }
      } catch (Throwable e) {
        android.util.Log.i("OrbitLyrics", "bridge supervisor restarting: " + e);
      } finally {
        if (ss != null) { try { ss.close(); } catch (Throwable ignored) {} }
        if (serverSocket == ss) serverSocket = null;
      }
      if (running) { try { Thread.sleep(400); } catch (Throwable ignored) {} }
    }
  }

  /** One blocked/slow client can never stall the accept loop or other devices. */
  private void handleClient(Socket s) {
    try {
      s.setSoTimeout(1800);
      String peer = s.getInetAddress() != null ? s.getInetAddress().getHostAddress() : "unknown";
      android.util.Log.i("OrbitLyrics", "http peer=" + peer);
      BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
      String line, requestLine = ""; while ((line = r.readLine()) != null && !line.isEmpty()) { if (requestLine.isEmpty()) requestLine = line; }
      String target = ""; try { String[] parts = requestLine.split(" "); if (parts.length > 1) target = parts[1]; } catch (Throwable ignored) {}
      byte[] body;
      if (target.startsWith("/control") && (peer.equals("127.0.0.1") || peer.startsWith("192.168.") || peer.startsWith("10."))) {
        String action = "";
        int qi = target.indexOf('?');
        if (qi >= 0) for (String kv : target.substring(qi + 1).split("&")) {
          int eq = kv.indexOf('=');
          if (eq > 0 && "action".equals(kv.substring(0, eq))) action = java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
        }
        boolean valid = action.equals("play") || action.equals("pause") || action.equals("toggle") || action.equals("next") || action.equals("previous");
        KugouListener listener = KugouListener.instance;
        if (valid && listener != null) listener.control(action);
        boolean accepted = valid && listener != null;
        body = ("{\"ok\":" + accepted + ",\"control\":\"" + action + "\"}").getBytes(StandardCharsets.UTF_8);
        android.util.Log.i("OrbitLyrics", "control request action=" + action + " accepted=" + accepted);
      } else {
        body = latestState.getBytes(StandardCharsets.UTF_8);
      }
      String h = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: " + body.length + "\r\n\r\n";
      java.io.OutputStream out = s.getOutputStream();
      out.write(h.getBytes(StandardCharsets.UTF_8));
      out.write(body);
      out.flush();
    } catch (Throwable e) { android.util.Log.i("OrbitLyrics", "request " + e); }
    finally { try { s.close(); } catch (Exception e) {} }
  }

  public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
  public IBinder onBind(Intent intent) { return null; }
  public void onDestroy() {
    running = false;
    isRunning = false;
    try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) {}
    workers.shutdownNow();
    try{if(bleWakeLock!=null&&bleWakeLock.isHeld())bleWakeLock.release();}catch(Throwable ignored){}
    super.onDestroy();
  }
  public void onTaskRemoved(Intent rootIntent) { super.onTaskRemoved(rootIntent); }
}
