package com.orbitlyrics.companion;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** No-root companion: reads Kugou's public Android media session and provides a LAN JSON endpoint. */
public class KugouListener extends NotificationListenerService {
  static volatile KugouListener instance;
  private volatile boolean running = true;
  private MediaSessionManager manager;
  private ComponentName self;
  private String lyricKey = "";
  private long stableDuration = -1;
  private String stableTitle = "", stableArtist = "";
  private final List<long[]> times = new ArrayList<>();
  private final List<String> texts = new ArrayList<>();

  public void onListenerConnected() {
    instance = this;
    manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
    self = new ComponentName(this, KugouListener.class);
    startForegroundService(new android.content.Intent(this, SyncService.class));
  }
  public void onListenerDisconnected() { super.onListenerDisconnected(); try { requestRebind(new ComponentName(this, KugouListener.class)); } catch (Exception e) {} }
  public void onDestroy() { if (instance == this) instance = null; super.onDestroy(); }
  public String readStateForService() { return readState(); }

  private void startServer() {
    if (manager != null) return;
    manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
    self = new ComponentName(this, KugouListener.class);
    Thread t = new Thread(() -> {
      try {
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress("0.0.0.0", 17860));
        while (running) {
          Socket s = ss.accept();
          s.setSoTimeout(1800);
          try {
            String peer = s.getInetAddress() != null ? s.getInetAddress().getHostAddress() : "unknown";
            if (!"127.0.0.1".equals(peer)) android.util.Log.i("OrbitLyrics", "http peer=" + peer);
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line, first = "";
            while ((line = r.readLine()) != null && !line.isEmpty()) { if (first.isEmpty()) first = line; }
            // Read-only service: transport commands are intentionally not exposed over LAN.
            byte[] body = readState().getBytes(StandardCharsets.UTF_8);
            String h = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: " + body.length + "\r\n\r\n";
            s.getOutputStream().write(h.getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().write(body);
            s.getOutputStream().flush();
          } catch (Exception e) {
          } finally {
            try { s.close(); } catch (Exception e) {}
          }
        }
      } catch (Exception e) { android.util.Log.i("OrbitLyrics", "server " + e); }
    }, "orbit-http");
    t.start();
  }

  private String httpGet(String address) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
    c.setConnectTimeout(1500); c.setReadTimeout(2200);
    c.setRequestProperty("User-Agent", "Mozilla/5.0");
    c.setRequestProperty("Referer", "https://music.163.com/");
    try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] b = new byte[8192]; int n;
      while ((n = in.read(b)) > 0) out.write(b, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } finally { c.disconnect(); }
  }

  /** Optional remote-control endpoint; still uses only the official MediaController API. */
  private synchronized void control(String action) {
    try {
      for (MediaController c : manager.getActiveSessions(self)) {
        if (!"com.kugou.android".equals(c.getPackageName())) continue;
        if ("play".equals(action)) c.getTransportControls().play();
        else if ("pause".equals(action)) c.getTransportControls().pause();
        else if ("next".equals(action)) c.getTransportControls().skipToNext();
        else if ("previous".equals(action)) c.getTransportControls().skipToPrevious();
        android.util.Log.i("OrbitLyrics", "control " + action);
        break;
      }
    } catch (Exception e) { android.util.Log.i("OrbitLyrics", "control failed " + e); }
  }

  /** Fetch line-timed LRC from a public catalogue. No account/cookie is used. */
  private synchronized void ensureLyrics(String title, String artist) {
    String key = title + "|" + artist;
    if (key.equals(lyricKey)) return;
    lyricKey = key; times.clear(); texts.clear();
    if (title.isEmpty()) return;
    try {
      String q = URLEncoder.encode((title + " " + artist).trim(), "UTF-8").replace("+", "%20");
      JSONObject search = new JSONObject(httpGet("https://music.163.com/api/search/get?s=" + q + "&type=1&limit=10"));
      JSONArray songs = search.getJSONObject("result").optJSONArray("songs");
      if (songs == null || songs.length() == 0) return;
      long id = 0; String lrc = "";
      // Covers sometimes have only unsynced plain lyrics. Try the next catalogue match.
      for (int i = 0; i < Math.min(4, songs.length()); i++) {
        long candidate = songs.getJSONObject(i).getLong("id");
        JSONObject res = new JSONObject(httpGet("https://music.163.com/api/song/lyric?id=" + candidate + "&lv=-1&kv=-1&tv=-1"));
        String text = res.getJSONObject("lrc").optString("lyric", "");
        android.util.Log.i("OrbitLyrics", "lyric candidate id=" + candidate + " timed=" + text.contains("[00:") + " chars=" + text.length());
        if (text.contains("[00:") || text.contains("[01:")) { id = candidate; lrc = text; break; }
      }
      if (lrc.isEmpty()) return;
      Pattern tag = Pattern.compile("\\[(\\d{2}):(\\d{2})(?:[.:](\\d{2,3}))?\\](.*)");
      for (String raw : lrc.split("\\r?\\n")) {
        Matcher m = tag.matcher(raw.trim());
        if (!m.matches()) continue;
        long ms = Long.parseLong(m.group(1)) * 60000L + Long.parseLong(m.group(2)) * 1000L;
        String frac = m.group(3);
        if (frac != null) ms += frac.length() == 3 ? Long.parseLong(frac) : Long.parseLong(frac) * 10L;
        String text = m.group(4).trim();
        // Discard production credits that NetEase places at 0-2 seconds.
        String credit = text.toUpperCase();
        if (text.isEmpty() || credit.contains("SP/OP") || credit.contains("OP/SP") || credit.contains("未经许可") || credit.contains("翻录")
          || (ms < 8000 && (text.contains("作词") || text.contains("作曲") || text.contains("编曲") || text.contains("制作") || text.contains("演唱") || text.contains("混音") || text.contains("母带") || text.contains("监制") || text.contains("出品") || text.contains("发行")))) continue;
        times.add(new long[]{ms}); texts.add(text);
      }
      android.util.Log.i("OrbitLyrics", "lyrics " + title + " lines=" + texts.size());
    } catch (Exception e) { android.util.Log.i("OrbitLyrics", "lyrics fetch failed " + e); }
  }

  private synchronized String currentLyric(long pos) {
    if (times.isEmpty()) return "";
    int lo = 0, hi = times.size() - 1, found = -1;
    while (lo <= hi) {
      int mid = (lo + hi) >>> 1;
      if (times.get(mid)[0] <= pos + 150) { found = mid; lo = mid + 1; } else hi = mid - 1;
    }
    if (found < 0) return "♪ 前奏 ♪";
    long end = found + 1 < times.size() ? times.get(found + 1)[0] : times.get(found)[0] + 8000;
    if (pos > end + 1200) return "♪ 间奏 ♪";
    return texts.get(found);
  }

  private String readState() {
    JSONObject o = new JSONObject();
    try {
      o.put("ok", true); o.put("available", false); o.put("playing", false); o.put("position", 0);
      o.put("title", ""); o.put("artist", ""); o.put("lyric", "等待手机酷狗播放"); o.put("source", "android-media-session");
      List<MediaController> list = manager.getActiveSessions(self);
      for (MediaController c : list) {
        if (!"com.kugou.android".equals(c.getPackageName())) continue;
        MediaMetadata m = c.getMetadata(); PlaybackState p = c.getPlaybackState();
        if (m == null || p == null) continue;
        CharSequence displayTitle = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String title = displayTitle != null ? displayTitle.toString() : "";
        if (title.isEmpty()) title = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION);
        if (title == null) title = "";
        if (title.isEmpty()) title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null) title = "";
        CharSequence displaySub = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        String artist = displaySub != null ? displaySub.toString() : "";
        if (artist.isEmpty()) artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null) artist = "";
        long songDuration = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
        // Kugou may rewrite METADATA_KEY_TITLE with the current lyric line. Lock the
        // display title for the lifetime of one track (identified by its duration).
        if (stableDuration <= 0 || Math.abs(songDuration - stableDuration) > 1500) {
          stableDuration = songDuration; stableTitle = title; stableArtist = artist;
        } else { title = stableTitle; artist = stableArtist; }
        boolean playing = p.getState() == PlaybackState.STATE_PLAYING;
        long pos = p.getPosition(); float speed = p.getPlaybackSpeed();
        if (playing && speed > 0 && p.getLastPositionUpdateTime() > 0) pos += Math.round((SystemClock.elapsedRealtime() - p.getLastPositionUpdateTime()) * speed);
        if (pos < 0) pos = 0;
        ensureLyrics(title, artist);
        String lyric = currentLyric(pos);
        if (lyric.isEmpty()) lyric = "♪ " + title + (artist.isEmpty() ? "" : " — " + artist) + " ♪";
        o.put("available", true); o.put("playing", playing); o.put("position", pos);
        o.put("duration", songDuration);
        o.put("title", title); o.put("artist", artist); o.put("lyric", lyric); o.put("updated", System.currentTimeMillis());
        break;
      }
    } catch (Exception e) { try { o.put("error", e.toString()); } catch (Exception x) {} }
    return o.toString();
  }
}
