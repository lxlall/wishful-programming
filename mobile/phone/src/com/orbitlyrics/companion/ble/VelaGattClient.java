package com.orbitlyrics.companion.ble;

import android.bluetooth.*;
import android.content.Context;
import android.os.Build;
import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Own Android GATT transport for Xiaomi Vela. It knows nothing about AstroBox.
 * Caller must hold BLUETOOTH_SCAN/BLUETOOTH_CONNECT (or legacy permissions pre-S).
 */
public final class VelaGattClient {
    public static final UUID SERVICE=uuid16(0xfe95), TX=uuid16(0x005f), RX=uuid16(0x005e), CTRL=uuid16(0x0050);
    private static final UUID CCCD=uuid16(0x2902);
    public interface Listener { void onReady(); void onPacket(byte[] frame); void onClosed(String reason); }
    private final Context context; private final String address; private final Listener listener;
    private final ArrayDeque<byte[]> writes=new ArrayDeque<>();
    private final BluetoothDevice scannedDevice;
    private BluetoothGatt gatt; private BluetoothGattCharacteristic tx,rx,ctrl;
    private volatile boolean writing=false, ready=false, closed=false; private volatile int mtu=23; private final Object lock=new Object();
    public VelaGattClient(Context c,String address,Listener l){if(c==null||address==null||l==null)throw new IllegalArgumentException();context=c.getApplicationContext();this.address=address;this.listener=l;this.scannedDevice=null;}
    public VelaGattClient(Context c,BluetoothDevice scanned,Listener l){if(c==null||scanned==null||l==null)throw new IllegalArgumentException();context=c.getApplicationContext();this.address=scanned.getAddress();this.listener=l;this.scannedDevice=scanned;}
    public int mtu(){return mtu;} public boolean isReady(){return ready;}

    public boolean connect(){
        BluetoothManager bm=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
        if(bm==null||bm.getAdapter()==null||!bm.getAdapter().isEnabled())return false;
        final BluetoothDevice dev=scannedDevice!=null?scannedDevice:bm.getAdapter().getRemoteDevice(address);
        // A scan-discovered device is advertising right now: use a direct connection.
        // Only the degraded address-only path waits in the background for an advertisement.
        boolean background=scannedDevice==null;
        if(Build.VERSION.SDK_INT>=23)gatt=dev.connectGatt(context,background,callback,BluetoothDevice.TRANSPORT_LE);else gatt=dev.connectGatt(context,background,callback);
        return gatt!=null;
    }
    public void disconnect(){closed=true;ready=false;writing=false;writes.clear();BluetoothGatt g=gatt;if(g!=null){try{g.disconnect();}catch(Throwable ignored){}try{g.close();}catch(Throwable ignored){}}gatt=null;}
    /** Queue an L1 frame; returns false if closing or frame too large for BLE transport. */
    public boolean send(byte[] l1Frame){
        if(l1Frame==null||closed||!ready||l1Frame.length>VelaLinkLayer.MAX_PAYLOAD+8)return false;
        synchronized(lock){writes.add(l1Frame);}drain();return true;
    }
    private void drain(){
        synchronized(lock){
            if(writing||closed||!ready){return;}
            byte[] frame=writes.peek();int max=Math.max(1,mtu-3);
            if(frame==null){return;}
            // Each GATT write is one MTU-sized slice of the L1 byte stream.
            writing=true;int off=0;
            // offset is tracked by removing prefix already sent through a side field
            current=frame;offset=0;writeNext(max);
        }
    }
    private byte[] current;private int offset;
    private void writeNext(int max){
        try{
            if(closed||gatt==null||tx==null){writing=false;return;}
            int len=Math.min(max,current.length-offset);byte[] slice=new byte[len];System.arraycopy(current,offset,slice,0,len);
            tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);tx.setValue(slice);
            boolean ok=gatt.writeCharacteristic(tx);if(!ok)throw new IllegalStateException("writeCharacteristic=false");
        }catch(Throwable e){writing=false;closed=true;listener.onClosed("GATT write failed: "+e.getMessage());}
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int newState){
            if(newState==BluetoothGatt.STATE_CONNECTED&&status==BluetoothGatt.GATT_SUCCESS){mtu=23;if(!g.requestMtu(247))g.discoverServices();}
            else if(newState==BluetoothGatt.STATE_DISCONNECTED){ready=false;closed=true;listener.onClosed("disconnected status="+status);}
        }
        @Override public void onMtuChanged(BluetoothGatt g,int newMtu,int status){if(status==BluetoothGatt.GATT_SUCCESS)mtu=Math.max(23,newMtu);g.discoverServices();}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){
            if(status!=BluetoothGatt.GATT_SUCCESS){closed=true;listener.onClosed("service discovery status="+status);return;}
            BluetoothGattService svc=g.getService(SERVICE);if(svc==null){closed=true;listener.onClosed("FE95 service missing");return;}
            tx=svc.getCharacteristic(TX);rx=svc.getCharacteristic(RX);ctrl=svc.getCharacteristic(CTRL);
            if(tx==null||rx==null){closed=true;listener.onClosed("005f/005e missing");return;}
            if(!g.setCharacteristicNotification(rx,true)){closed=true;listener.onClosed("notify enable failed");return;}
            BluetoothGattDescriptor d=rx.getDescriptor(CCCD);
            if(d==null){closed=true;listener.onClosed("005e CCCD missing");return;}
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);g.writeDescriptor(d);
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
            if(status!=BluetoothGatt.GATT_SUCCESS){closed=true;listener.onClosed("CCCD write status="+status);return;}
            if(ctrl!=null){if(!g.readCharacteristic(ctrl)){ready=true;listener.onReady();}}else{ready=true;listener.onReady();}
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){if(c.getUuid().equals(CTRL)&&!ready){ready=true;listener.onReady();}}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(c.getUuid().equals(RX)){byte[] v=c.getValue();if(v!=null)listener.onPacket(v.clone());}}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            if(!c.getUuid().equals(TX))return;
            if(status!=BluetoothGatt.GATT_SUCCESS){writing=false;closed=true;listener.onClosed("TX write status="+status);return;}
            int max=Math.max(1,mtu-3);offset+=Math.min(max,current.length-offset);
            if(offset>=current.length){synchronized(lock){writes.poll();}writing=false;drain();}else writeNext(max);
        }
    };
    private static UUID uuid16(int v){return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb",v));}
}
