package com.orbitlyrics.companion;

import android.app.Activity;
import android.os.Bundle;
import android.provider.Settings;
import android.content.Intent;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    try {
      java.util.ArrayList<String> missing=new java.util.ArrayList<>();
      for(String perm:new String[]{android.Manifest.permission.POST_NOTIFICATIONS,android.Manifest.permission.BLUETOOTH_SCAN,android.Manifest.permission.BLUETOOTH_CONNECT}){
        int min=android.Manifest.permission.POST_NOTIFICATIONS.equals(perm)?33:31;
        if(android.os.Build.VERSION.SDK_INT>=min&&checkSelfPermission(perm)!=android.content.pm.PackageManager.PERMISSION_GRANTED)missing.add(perm);
      }
      if(!missing.isEmpty())requestPermissions(missing.toArray(new String[0]),1786);
      startForegroundService(new Intent(this, SyncService.class));
    } catch (Exception e) {}
    // Diagnostic entry for owned BLE stack; pairing material is supplied locally, never compiled in.
    try {
      String addr=getIntent().getStringExtra("orbit_addr"), key=getIntent().getStringExtra("orbit_authkey");
      if(addr!=null&&key!=null){
        getSharedPreferences("orbit_ble",0).edit().putString("addr",addr).putString("authkey",key).apply();
        com.orbitlyrics.companion.ble.VelaSppRunner.start(getApplicationContext(),addr,key);
      }
    } catch (Throwable t) { android.util.Log.e("OrbitBle","start entry failed",t); }
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER);
    box.setPadding(48,48,48,48); box.setBackgroundColor(Color.rgb(6,15,28));
    TextView title = new TextView(this); title.setText("环映歌词 · 手机伴侣"); title.setTextColor(Color.rgb(125,226,196)); title.setTextSize(30); title.setGravity(Gravity.CENTER);
    TextView desc = new TextView(this); desc.setText("读取本机酷狗正在播放的歌曲与进度，在手表上显示。\n\n免 Root，不上传内容。\n\n使用步骤：\n1. 点下方按钮，允许「环映歌词伴侣」读取通知\n2. 打开酷狗手机版播放歌曲\n3. 让手表与手机处于同一 Wi-Fi\n\n状态服务端口：17860"); desc.setTextColor(Color.WHITE); desc.setTextSize(19); desc.setPadding(0,36,0,36);
    Button grant = new Button(this); grant.setText("① 开启通知／媒体读取权限"); grant.setTextSize(20);
    grant.setOnClickListener(v -> startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));
    Button open = new Button(this); open.setText("② 打开酷狗手机版"); open.setTextSize(20);
    open.setOnClickListener(v -> { Intent i=getPackageManager().getLaunchIntentForPackage("com.kugou.android"); if(i!=null) startActivity(i); });
    Button status = new Button(this); status.setText("③ 测试伴侣服务是否运行"); status.setTextSize(20);
    status.setOnClickListener(v -> { try { java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL("http://127.0.0.1:17860/state").openConnection(); c.setConnectTimeout(1500); java.io.BufferedReader r=new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream())); String s=r.readLine(); r.close(); Toast.makeText(this,s,Toast.LENGTH_LONG).show(); } catch(Exception e){ Toast.makeText(this,"服务未启动：请先在通知使用权中开启环映歌词伴侣，再播放酷狗。 "+e.getMessage(),Toast.LENGTH_LONG).show(); } });
    box.addView(title); box.addView(desc); box.addView(grant); box.addView(open); box.addView(status); setContentView(box);
  }
}
