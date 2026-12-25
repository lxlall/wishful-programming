package com.orbitlyrics.companion;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restore own BLE/SPP bridge and phone state service after reboot/update without opening UI. */
public final class OrbitBootReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c,Intent i){
    try{
      android.content.SharedPreferences p=c.getSharedPreferences("orbit_ble",0);
      if(!p.getString("authkey","").isEmpty())c.startForegroundService(new Intent(c,SyncService.class));
    }catch(Throwable ignored){}
  }
}
