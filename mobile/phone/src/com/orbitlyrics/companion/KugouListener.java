package com.orbitlyrics.companion;

import android.content.ComponentName;
import android.service.notification.NotificationListenerService;
import android.media.session.*;
import android.media.MediaMetadata;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class KugouListener extends NotificationListenerService {
  private volatile boolean running=true;
  private MediaSessionManager manager;
  private ComponentName self;
  public void onListenerConnected() { startServer(); }
  public void onDestroy() { running=false; super.onDestroy(); }
  private void startServer() {
    if (manager!=null) return;
    manager=(MediaSessionManager)getSystemService(MEDIA_SESSION_SERVICE); self=new ComponentName(this,KugouListener.class);
    Thread t=new Thread(() -> { try { ServerSocket ss=new ServerSocket(); ss.setReuseAddress(true); ss.bind(new InetSocketAddress("0.0.0.0",17860)); while(running){ Socket s=ss.accept(); s.setSoTimeout(1500); try { BufferedReader r=new BufferedReader(new InputStreamReader(s.getInputStream(),StandardCharsets.UTF_8)); String line; while((line=r.readLine())!=null && !line.isEmpty()){} byte[] body=readState().getBytes(StandardCharsets.UTF_8); String h="HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: "+body.length+"\r\n\r\n"; s.getOutputStream().write(h.getBytes(StandardCharsets.UTF_8)); s.getOutputStream().write(body); s.getOutputStream().flush(); } catch(Exception e){} finally { try{s.close();}catch(Exception e){} } } } catch(Exception e){ log("server "+e); } }, "orbit-http"); t.start();
  }
  private void log(String s){ android.util.Log.i("OrbitLyrics",s); }
  private String readState() {
    JSONObject o=new JSONObject(); try { o.put("ok",true); o.put("available",false); o.put("playing",false); o.put("position",0); o.put("title",""); o.put("artist",""); o.put("lyric","等待手机酷狗播放"); o.put("source","android-media-session"); List<MediaController> list=manager.getActiveSessions(self); for(MediaController c:list){ if(!"com.kugou.android".equals(c.getPackageName())) continue; MediaMetadata m=c.getMetadata(); PlaybackState p=c.getPlaybackState(); if(m==null||p==null) continue; String title=m.getString(MediaMetadata.METADATA_KEY_TITLE); if(title==null) title=""; String artist=m.getString(MediaMetadata.METADATA_KEY_ARTIST); if(artist==null) artist=""; boolean playing=p.getState()==PlaybackState.STATE_PLAYING; long pos=p.getPosition(); float speed=p.getPlaybackSpeed(); if(playing&&speed>0&&p.getLastPositionUpdateTime()>0){ pos+=Math.round((SystemClock.elapsedRealtime()-p.getLastPositionUpdateTime())*speed); } o.put("available",true); o.put("playing",playing); o.put("position",Math.max(0,pos)); o.put("duration",Math.max(0,m.getLong(MediaMetadata.METADATA_KEY_DURATION))); o.put("title",title); o.put("artist",artist); o.put("lyric","♪ "+title+(artist.isEmpty()?"":" — "+artist)+" ♪"); o.put("updated",System.currentTimeMillis()); break; } } catch(Exception e){ try{o.put("error",e.toString());}catch(Exception x){} } return o.toString();
  }
}
