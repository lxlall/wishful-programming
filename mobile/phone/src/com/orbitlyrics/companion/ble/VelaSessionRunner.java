package com.orbitlyrics.companion.ble;

import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.List;

/** Android glue: discover the watch's LE advertising instance, connect, then run our own VelaCore. */
public final class VelaSessionRunner implements VelaGattClient.Listener, VelaCore.Listener {
    private static final String TAG="OrbitBle";
    private static VelaSessionRunner active;
    private final Context context; private final String wantedAddress,key; private final Handler handler=new Handler(Looper.getMainLooper());
    private volatile VelaGattClient gatt; private volatile VelaCore core; private volatile boolean disposed=false, connecting=false;
    private final Runnable ticker=new Runnable(){public void run(){if(disposed)return;try{VelaCore c=core;if(c!=null)c.tick(SystemClock.elapsedRealtime());}finally{if(!disposed)handler.postDelayed(this,700);}}};
    private VelaSessionRunner(Context c,String a,String k){context=c.getApplicationContext();wantedAddress=a;key=k;}
    public static synchronized boolean start(Context c,String address,String authKeyHex){if(active!=null)return false;active=new VelaSessionRunner(c,address,authKeyHex);active.scan();return true;}
    public static synchronized void stop(){if(active!=null){active.disposed=true;active.handler.removeCallbacksAndMessages(null);try{if(active.scanner!=null)active.scanner.stopScan(active.scanCallback);}catch(Throwable ignored){}if(active.gatt!=null)active.gatt.disconnect();active=null;}}
    private BluetoothLeScanner scanner; private final ScanCallback scanCallback=new ScanCallback(){
        @Override public void onScanResult(int type,ScanResult r){found(r.getDevice(),r.getRssi(),r.getScanRecord());}
        @Override public void onBatchScanResults(List<ScanResult> results){for(ScanResult r:results)found(r.getDevice(),r.getRssi(),r.getScanRecord());}
        @Override public void onScanFailed(int code){Log.e(TAG,"LE scan failed code="+code);connecting=false;scheduleScan(2500);}
    };
    private void scan(){
        try{
            BluetoothManager bm=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);BluetoothAdapter a=bm==null?null:bm.getAdapter();if(a==null||!a.isEnabled()){Log.e(TAG,"adapter missing/off");return;}
            scanner=a.getBluetoothLeScanner();if(scanner==null){Log.e(TAG,"scanner unavailable");return;}
            ScanSettings settings=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            Log.i(TAG,"LE scan start target="+wantedAddress);scanner.startScan(null,settings,scanCallback);
            // Keep the scan active until a target is matched. The watch may only advertise for
            // a few seconds after its app starts, so periodic stop/start gaps can miss it entirely.
            handler.postDelayed(()->{if(!disposed&&!connecting)Log.i(TAG,"LE continuous scan waiting for target");},15000);
        }catch(Throwable t){Log.e(TAG,"scan exception",t);}
    }
    private void scheduleScan(long delayMs){if(!disposed)handler.postDelayed(()->{if(!disposed&&!connecting)scan();},delayMs);}
    private void found(BluetoothDevice dev,int rssi,ScanRecord rec){
        if(disposed||connecting)return;String addr=dev.getAddress(),name=null;try{name=dev.getName();}catch(Throwable ignored){}
        StringBuilder extra=new StringBuilder();
        boolean hasFe95=false;
        try{if(rec!=null&&rec.getServiceUuids()!=null){extra.append(" uuids=").append(rec.getServiceUuids());for(android.os.ParcelUuid u:rec.getServiceUuids())if(u.getUuid().equals(VelaGattClient.SERVICE))hasFe95=true;}}catch(Throwable ignored){}
        boolean target=wantedAddress.equalsIgnoreCase(addr)||(name!=null&&(name.toUpperCase().contains("REDMI WATCH")||name.contains("小米")))||hasFe95;
        try{if(rec!=null){android.util.SparseArray<byte[]> ms=rec.getManufacturerSpecificData();if(ms!=null)for(int i=0;i<ms.size();i++)extra.append(" mfr=").append(Integer.toHexString(ms.keyAt(i))).append(":").append(hex(ms.valueAt(i)));}}catch(Throwable ignored){}
        Log.i(TAG,"LE result addr="+addr+" name="+name+" rssi="+rssi+" target="+target+extra);
        if(!target)return;connecting=true;try{scanner.stopScan(scanCallback);}catch(Throwable ignored){}
        VelaGattClient g=new VelaGattClient(context,dev,this);VelaCore c=new VelaCore(key,new VelaCore.Sink(){public void send(byte[] f)throws Exception{if(gatt==null||!gatt.send(f))throw new IllegalStateException("GATT not ready");}},this);
        gatt=g;core=c;Log.i(TAG,"matched scanned watch -> stopScan then direct connect in 350ms");
        // Let the controller fully leave discovery before LE Create Connection; avoid the
        // stopScan/create-connection race that produced HCI_ERR_HOST_TIMEOUT on first live test.
        handler.postDelayed(()->{if(disposed)return;if(!g.connect()){Log.e(TAG,"connectGatt returned false");connecting=false;scheduleScan(2500);return;}handler.postDelayed(ticker,700);},350);
    }
    public void onReady(){long now=SystemClock.elapsedRealtime();Log.i(TAG,"GATT ready mtu="+gatt.mtu()+" -> L1StartReq");core.onGattReady(now);}
    public void onPacket(byte[] frame){Log.i(TAG,"RX L1 bytes="+frame.length);core.onGattFrame(frame,SystemClock.elapsedRealtime());}
    public void onClosed(String reason){Log.i(TAG,"GATT closed: "+reason);if(!disposed&&!core.isAuthenticated()){connecting=false;scheduleScan(3000);}}
    public void onAuthenticated(){Log.i(TAG,"AUTHENTICATED: owned BLE session is ready");}
    public void onQaic(VelaQaic.Message m){Log.i(TAG,"QAIC pkg="+m.pkg+" fingerprint="+(m.fingerprint==null?"none":hex(m.fingerprint))+" bytes="+m.content.length+" text="+m.text());}
    public void onFailure(String reason){Log.e(TAG,"FAILED: "+reason);}
    private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format("%02x",x&255));return s.toString();}
}
