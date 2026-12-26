package com.orbitlyrics.companion.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/** Own phone runtime over classic SPP, independent from AstroBox. */
public final class VelaSppRunner implements VelaSppClient.Listener,VelaCore.Listener{
    private static final String TAG="OrbitBle";private static VelaSppRunner active;
    private final Context ctx;private final String addr,key;private final Handler h=new Handler(Looper.getMainLooper());
    private volatile VelaSppClient spp;private volatile VelaCore core;private volatile boolean disposed=false;
    private volatile VelaFetchBridge bridge=new VelaFetchBridge(new VelaFetchBridge.HttpFetcher());
    private final Runnable tick=new Runnable(){public void run(){if(disposed)return;try{VelaCore c=core;if(c!=null)c.tick(SystemClock.elapsedRealtime());}finally{if(!disposed)h.postDelayed(this,700);}}};
    private boolean reconnectScheduled=false;
    private VelaSppRunner(Context c,String a,String k){ctx=c.getApplicationContext();addr=a;key=k;}
    public static synchronized boolean start(Context c,String address,String authKeyHex){if(active!=null){return false;}active=new VelaSppRunner(c,address,authKeyHex);active.connect();return true;}
    /** Called by the foreground service: no Activity or UI required. */
    public static boolean startFromSaved(Context c){
        android.content.SharedPreferences p=c.getSharedPreferences("orbit_ble",0);String a=p.getString("addr",""),k=p.getString("authkey","");
        if(a.isEmpty()||k.isEmpty())return false;return start(c,a,k);
    }
    public static synchronized void stop(){if(active!=null){active.disposed=true;active.h.removeCallbacksAndMessages(null);if(active.spp!=null)active.spp.disconnect();active=null;}}
    private void connect(){
        if(disposed)return;
        VelaSppClient s=new VelaSppClient(ctx,addr,this);spp=s;
        Log.i(TAG,"own SPP stack starting addr="+addr);s.connect();
    }
    public void onConnected(){
        VelaSppClient s=spp;if(s==null)return;
        reconnectScheduled=false;
        core=new VelaCore(key,new VelaCore.Sink(){public void send(byte[] f)throws Exception{VelaSppClient c=spp;if(c==null)throw new IllegalStateException("SPP gone");if(f.length>=8)Log.i(TAG,"TX L1 bytes="+f.length+" type="+(f[2]&15)+" seq="+(f[3]&255));c.send(f);}},this);
        Log.i(TAG,"SPP ready -> L1StartReq");core.onGattReady(SystemClock.elapsedRealtime());h.postDelayed(tick,700);
    }
    public void onPacket(byte[] frame){
        if(frame.length>=8&&frame[0]==(byte)0xA5&&frame[1]==(byte)0xA5){String extra=frame.length>=12?" ch="+(frame[8]&255)+" op="+(frame[9]&255):"";Log.i(TAG,"RX L1 bytes="+frame.length+" type="+(frame[2]&15)+" seq="+(frame[3]&255)+extra);}
        VelaCore c=core;if(c!=null)c.onGattFrame(frame,SystemClock.elapsedRealtime());
    }
    public void onClosed(String reason){
        Log.i(TAG,"SPP closed: "+reason);
        core=null;
        h.removeCallbacks(tick);
        VelaSppClient dead=spp;if(dead!=null)dead.disconnect();
        // An authenticated session can still end when the watch sleeps, goes
        // out of range, or restarts. Always supervise the next RFCOMM attempt.
        if(!disposed&&!reconnectScheduled){reconnectScheduled=true;h.postDelayed(()->{if(disposed)return;reconnectScheduled=false;connect();},1800);}
    }
    public void onAuthenticated(){Log.i(TAG,"AUTHENTICATED: owned SPP session is ready");}
    public void onQaic(VelaQaic.Message m){
        Log.i(TAG,"QAIC pkg="+m.pkg+" fingerprint="+(m.fingerprint==null?"none":hex(m.fingerprint))+" bytes="+m.content.length+" text="+m.text());
        if(m.content.length==0){
            try{String boot=bridge.bootstrap();boolean sent=core.sendQaic(m.pkg,m.fingerprint,boot.getBytes(java.nio.charset.StandardCharsets.UTF_8));Log.i(TAG,"QAIC bootstrap TX bytes="+boot.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+" sent="+sent);}catch(Throwable t){Log.e(TAG,"bridge bootstrap error "+t);}
            return;
        }
        try{
            String reply=bridge.onMessage(m.text());
            if(reply!=null){boolean sent=core.sendQaic(m.pkg,m.fingerprint,reply.getBytes(java.nio.charset.StandardCharsets.UTF_8));Log.i(TAG,"QAIC TX bytes="+reply.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+" sent="+sent+" prefix="+reply.substring(0,Math.min(100,reply.length())));}
        }catch(Throwable t){Log.e(TAG,"bridge error "+t);}
    }
    public void onFailure(String reason){Log.e(TAG,"FAILED: "+reason);}
    private static String hex(byte[] b){if(b==null)return"";StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format("%02x",x&255));return s.toString();}
}
