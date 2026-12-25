package com.orbitlyrics.companion.ble;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Bounded-window SAR used by Vela auth and QAIC traffic. Time is injected for deterministic tests. */
public final class VelaSar {
    public interface Sink { void send(byte[] l1Frame) throws Exception; }
    public interface Listener { void onReady(); void onL2(byte[] l2Payload); void onFailure(String reason); }
    private static final class Out { final int seq, attempts; final byte[] l2, frame; long sentAt; Out(int s,int a,byte[] l,byte[] f,long t){seq=s;attempts=a;l2=l;frame=f;sentAt=t;} }
    private final Sink sink; private final Listener listener;
    private final ArrayDeque<byte[]> pending=new ArrayDeque<>();
    private final ArrayDeque<Out> inflight=new ArrayDeque<>();
    private boolean started=false, ready=false, failed=false;
    private int txNext=0, rxExpect=0, txWin=VelaTransport.PREFERRED_TX_WIN;
    private boolean rxSeen=false;
    private long startSentAt; private int startAttempts;
    public static final long SEND_TIMEOUT_MS=VelaTransport.PREFERRED_TIMEOUT_MS; public static final int MAX_RETRIES=3;
    public VelaSar(Sink s,Listener l){if(s==null||l==null)throw new IllegalArgumentException();sink=s;listener=l;}
    public boolean isReady(){return ready;} public boolean isFailed(){return failed;} public int rxExpected(){return rxExpect;} public int inFlight(){return inflight.size();}
    /** Reset session and put L1StartReq on the wire. */
    public void start(long now)throws Exception {
        if(started)throw new IllegalStateException("already started");started=true;txNext=0;rxExpect=0;inflight.clear();pending.clear();startAttempts=0;startSentAt=now;sendStart();
    }
    private void sendStart()throws Exception{sink.send(VelaTransport.l1Cmd(VelaTransport.buildStartCommand(VelaTransport.CMD_START_REQ)));}
    /** Optional graceful link stop. */
    public void stop()throws Exception{if(started&&!failed)sink.send(VelaTransport.l1Cmd(VelaTransport.buildStartCommand(VelaTransport.CMD_STOP_REQ)));ready=false;}
    private void fail(String why){if(!failed){failed=true;ready=false;listener.onFailure(why);}}
    public boolean enqueueL2(byte[] l2,long now)throws Exception {
        if(failed||!ready||l2==null||l2.length+2>VelaTransport.PREFERRED_MPS)return false;
        pending.add(l2);pump(now);return true;
    }
    private void pump(long now)throws Exception {
        while(inflight.size()<Math.max(1,txWin)&&!pending.isEmpty()){
            byte[] l2=pending.poll();int seq=txNext&255;byte[] frame=VelaTransport.l1Data(seq,l2);
            inflight.add(new Out(seq,0,l2,frame,now));txNext=(txNext+1)&255;sink.send(frame);
        }
    }
    /** Deliver one complete L1 frame from GATT notification or a test harness. */
    public void onFrame(VelaLinkLayer.Frame f,long now)throws Exception {
        if(f==null||failed)return;
        switch(f.type){
            case VelaLinkLayer.TYPE_CMD:
                Map<Integer,byte[]> tlv=VelaTransport.parseCommand(f.payload);if(f.payload.length==0)return;int code=f.payload[0]&255;
                if(code==VelaTransport.CMD_START_RSP){
                    byte[] w=tlv.get(3);if(w!=null&&w.length>=2)txWin=Math.max(1,Math.min(255,(w[0]&255)|((w[1]&255)<<8)));
                    boolean first=!ready;ready=true;if(first)listener.onReady();pump(now);
                }else if(code==VelaTransport.CMD_START_REQ){
                    // Peer restarted: reset outgoing session, answer with our own negotiated values.
                    txNext=0;rxExpect=0;rxSeen=false;inflight.clear();ready=true;txWin=VelaTransport.PREFERRED_TX_WIN;
                    sink.send(VelaTransport.l1Cmd(VelaTransport.buildStartCommand(VelaTransport.CMD_START_RSP)));listener.onReady();
                }
                return;
            case VelaLinkLayer.TYPE_ACK: ackThrough(f.seq);tick(now);return;
            case VelaLinkLayer.TYPE_NAK:
                ackThrough((f.seq-1)&255);
                for(Out o:inflight)if(o.attempts<MAX_RETRIES){o.sentAt=now;sink.send(o.frame);}
                return;
            case VelaLinkLayer.TYPE_DATA:
                if(!ready)return;int ch=f.payload.length>0?f.payload[0]&255:-1;boolean ackable=ch!=7&&ch!=10;
                if(f.frx())return;
                if(ackable){
                    if((f.seq&255)!=rxExpect){int diff=(f.seq-rxExpect)&255;if(diff<128)sink.send(VelaTransport.l1Nak(rxExpect));else if(rxSeen)sink.send(VelaTransport.l1Ack((rxExpect-1)&255));return;}
                    if(ch==VelaTransport.CHANNEL_PB||ch==8||ch==0x43)sink.send(VelaTransport.l1Ack(f.seq));rxExpect=(rxExpect+1)&255;rxSeen=true;
                }
                listener.onL2(f.payload);return;
            default:return;
        }
    }
    private void ackThrough(int seq){while(!inflight.isEmpty()){int d=(seq-inflight.peek().seq)&255;if(d<128)inflight.poll();else break;}}
    /** Drive timeout/replay logic from a periodic task. */
    public void tick(long now)throws Exception {
        if(failed||!started)return;
        try{
            if(!ready){if(now-startSentAt>=SEND_TIMEOUT_MS){if(startAttempts>=MAX_RETRIES){fail("L1StartRsp timeout");return;}startAttempts++;startSentAt=now;sendStart();}return;}
            Out base=inflight.peek();if(base==null||now-base.sentAt<SEND_TIMEOUT_MS)return;
            if(base.attempts>=MAX_RETRIES){fail("SAR retransmission limit exceeded");return;}
            List<Out> resend=new ArrayList<>();long t=now;
            for(Out o:inflight){Out newer=new Out(o.seq,o.attempts+1,o.l2,o.frame,t);resend.add(newer);}inflight.clear();inflight.addAll(resend);for(Out o:inflight)sink.send(o.frame);
        }catch(Throwable t){fail("SAR send failed: "+t);}
    }
}
