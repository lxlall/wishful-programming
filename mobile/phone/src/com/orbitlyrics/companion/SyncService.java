package com.orbitlyrics.companion;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** Persistent local bridge: foreground notification keeps the LAN state endpoint alive. */
public class SyncService extends Service {
  private volatile boolean running = true;
  private volatile ServerSocket serverSocket;
  private final java.util.concurrent.ExecutorService workers = java.util.concurrent.Executors.newFixedThreadPool(8);
  private volatile String latestState = "{\"ok\":true,\"available\":false,\"playing\":false,\"position\":0,\"title\":\"\",\"artist\":\"\",\"lyric\":\"正在等待酷狗媒体会话\",\"source\":\"android-media-session\"}";
  private static final int NOTIFY_ID = 1786;
  private static final String CHANNEL = "orbit_sync";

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
    startForeground(NOTIFY_ID, b.build());
    Thread t = new Thread(this::serve, "orbit-lan-bridge");
    t.start();
    Thread u = new Thread(this::updateLoop, "orbit-state-updater");
    u.start();
  }

  /** Keep the latest snapshot warm. Network lyric lookups can never block the HTTP listener again. */
  private void updateLoop() {
    while (running) {
      try {
        KugouListener listener = KugouListener.instance;
        if (listener != null) latestState = listener.readStateForService();
      } catch (Throwable t) {
        android.util.Log.i("OrbitLyrics", "update error " + t);
      }
      try { Thread.sleep(450); } catch (InterruptedException e) { break; }
    }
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
      String line; while ((line = r.readLine()) != null && !line.isEmpty()) {}
      byte[] body = latestState.getBytes(StandardCharsets.UTF_8);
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
    try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) {}
    workers.shutdownNow();
    super.onDestroy();
  }
  public void onTaskRemoved(Intent rootIntent) { super.onTaskRemoved(rootIntent); }
}
