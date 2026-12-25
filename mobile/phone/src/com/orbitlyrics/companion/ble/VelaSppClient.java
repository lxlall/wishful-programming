package com.orbitlyrics.companion.ble;

import android.bluetooth.*;
import android.content.Context;
import android.util.Log;
import java.io.*;
import java.util.UUID;

/** Own Bluetooth Classic RFCOMM/SPP transport carrying unfragmented L1 byte streams. */
public final class VelaSppClient {
    public static final UUID SPP=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    public interface Listener{void onConnected();void onPacket(byte[] l1);void onClosed(String reason);}
    private final Context context;private final String address;private final Listener listener;
    private volatile BluetoothSocket socket;private volatile OutputStream out;private volatile boolean closed=false,connected=false;private Thread io;
    public VelaSppClient(Context c,String a,Listener l){context=c.getApplicationContext();address=a;listener=l;}
    public boolean isConnected(){return connected;}
    public boolean connect(){
        closed=false;
        io=new Thread(()->{
            try{
                BluetoothManager bm=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);BluetoothAdapter ad=bm==null?null:bm.getAdapter();if(ad==null||!ad.isEnabled())throw new IOException("Bluetooth adapter off");
                BluetoothDevice dev=ad.getRemoteDevice(address);try{ad.cancelDiscovery();}catch(Throwable ignored){}
                BluetoothSocket s=dev.createInsecureRfcommSocketToServiceRecord(SPP);socket=s;Log.i("OrbitBle","SPP RFCOMM connecting "+address);
                s.connect();out=s.getOutputStream();connected=true;Log.i("OrbitBle","SPP RFCOMM connected");listener.onConnected();readLoop(s);
            }catch(Throwable t){if(!closed){Log.e("OrbitBle","SPP closed: "+t);connected=false;listener.onClosed(String.valueOf(t));}}
        },"orbit-spp-io");io.start();return true;
    }
    private void readLoop(BluetoothSocket s){
        byte[] chunk=new byte[8192],buf=new byte[262144];int len=0;
        try{
            InputStream in=s.getInputStream();
            while(!closed){
                int n=in.read(chunk);if(n<0)break;if(len+n>buf.length)throw new IOException("L1 reassembly overflow");System.arraycopy(chunk,0,buf,len,n);len+=n;
                while(true){
                    int start=0;while(start+1<len&&!((buf[start]&255)==0xA5&&(buf[start+1]&255)==0xA5))start++;
                    if(start>0){System.arraycopy(buf,start,buf,0,len-start);len-=start;}
                    if(len<8)break;int plen=(buf[4]&255)|((buf[5]&255)<<8);int total=8+plen;if(total>65543)throw new IOException("invalid L1 length");if(len<total)break;
                    byte[] frame=java.util.Arrays.copyOf(buf,total);listener.onPacket(frame);System.arraycopy(buf,total,buf,0,len-total);len-=total;
                }
            }
        }catch(Throwable t){if(!closed)Log.i("OrbitBle","SPP read ended: "+t);}finally{if(!closed){connected=false;listener.onClosed("EOF/IO");}}
    }
    public void send(byte[] l1Frame)throws IOException{
        if(!connected||out==null||closed)throw new IOException("SPP not connected");synchronized(this){out.write(l1Frame);out.flush();}
    }
    public void disconnect(){closed=true;connected=false;try{if(socket!=null)socket.close();}catch(Throwable ignored){}}
}
