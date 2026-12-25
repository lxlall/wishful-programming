package com.orbitlyrics.companion.ble;

/** Own Vela session: GATT bytes -> SAR -> auth -> encrypted QAIC. No AstroBox dependency. */
public final class VelaCore {
    public interface Sink { void send(byte[] l1Frame) throws Exception; }
    public interface Listener { void onAuthenticated(); void onQaic(VelaQaic.Message message); void onFailure(String reason); }
    private final String authKey; private final Sink sink; private final Listener listener;
    private VelaSar sar; private VelaHandshake auth; private boolean authenticated=false,failed=false; private long now; private byte[] peerFingerprint;
    public VelaCore(String authKeyHex,Sink sink,Listener listener){this.authKey=authKeyHex;this.sink=sink;this.listener=listener;}
    public boolean isAuthenticated(){return authenticated;} public VelaHandshake handshake(){return auth;}
    private void fail(String r){if(!failed){failed=true;listener.onFailure(r);}}
    /** Call when CCCD notification/control read is ready. */
    public void onGattReady(long nowMs){
        if(sar!=null)return;this.now=nowMs;
        sar=new VelaSar(frames -> sink.send(frames),new VelaSar.Listener(){
            public void onReady(){startAuth();}
            public void onL2(byte[] l2){acceptL2(l2);}
            public void onFailure(String reason){VelaCore.this.fail(reason);}
        });
        try{sar.start(now);}catch(Throwable t){fail("start failed: "+t);}
    }
    private void startAuth(){
        auth=new VelaHandshake(authKey);byte[] step1=auth.step1();
        try{sar.enqueueL2(VelaTransport.l2(VelaTransport.CHANNEL_PB,VelaTransport.OP_WRITE,step1,null),now);}
        catch(Throwable t){fail("AuthAppVerify enqueue: "+t);}
    }
    private void acceptL2(byte[] l2) {
        try{
            if(l2==null||l2.length<3||(l2[0]&255)!=VelaTransport.CHANNEL_PB)return;
            boolean encrypted=(l2[1]&255)==VelaTransport.OP_WRITE_ENC;
            byte[] inner=VelaTransport.decodeL1Data(l2,encrypted?auth.sessionDecKey():null).payload;
            if(!authenticated){
                VelaProto.Wear w=VelaProto.readWear(inner);if(w.type!=1)return;
                byte[] step3=auth.onAccountPayload(w.account);
                if(auth.state()==VelaHandshake.State.FAILED)throw new SecurityException("watch rejected auth confirmation");
                if(step3!=null){
                    sar.enqueueL2(VelaTransport.l2(VelaTransport.CHANNEL_PB,VelaTransport.OP_WRITE,step3,null),now);auth.onPacketSent(step3);
                }else if(auth.state()==VelaHandshake.State.AUTHENTICATED){
                    authenticated=true;listener.onAuthenticated();
                }else if(auth.state()==VelaHandshake.State.NEED_STEP3){fail("auth state missing confirmation");}
                return;
            }
            if(!encrypted)throw new SecurityException("unencrypted business frame after authentication");
            try{
                VelaQaic.Message ask=VelaQaic.readStatusRequest(inner);
                if(ask!=null){
                    peerFingerprint=ask.fingerprint;listener.onQaic(ask);sendPhoneStatus(ask.pkg,ask.fingerprint,VelaQaic.STATUS_CONNECTED);return;
                }
                listener.onQaic(VelaQaic.readMessageContent(inner));
            }catch(IllegalArgumentException unrelated){
                // The watch carries many normal account/system/media messages on the same Pb channel.
                // Only third-party app notifications are QAIC; ignore everything else.
                String why=String.valueOf(unrelated.getMessage());
                if(!why.startsWith("not a third-party message WearPacket"))throw unrelated;
            }
        }catch(Throwable t){fail("L2/auth: "+t.getMessage());}
    }
    /** Complete L1 frame from GATT RX notification. */
    public void onGattFrame(byte[] bytes,long nowMs){now=nowMs;if(failed)return;try{VelaLinkLayer.Frame f=VelaLinkLayer.decode(bytes);if(f==null){fail("L1 magic/length/CRC invalid");return;}sar.onFrame(f,now);}catch(Throwable t){fail("SAR frame: "+t);}}
    public void tick(long nowMs){now=nowMs;if(sar==null||failed)return;try{sar.tick(now);}catch(Throwable t){fail("SAR tick: "+t);}}
    /** After authentication, send already-encrypted QAIC JSON. */
    public boolean sendQaic(String pkg,byte[] fingerprint,byte[] content)throws Exception{
        if(!authenticated)return false;byte[] wear=VelaQaic.messageContent(pkg,fingerprint,content);
        return sar.enqueueL2(VelaTransport.l2(VelaTransport.CHANNEL_PB,VelaTransport.OP_WRITE_ENC,wear,auth.sessionEncKey()),now);
    }
    public boolean sendPhoneStatus(String pkg,byte[] fingerprint,int status)throws Exception{
        if(!authenticated)return false;byte[] wear=VelaQaic.phoneStatus(pkg,fingerprint,status);
        return sar.enqueueL2(VelaTransport.l2(VelaTransport.CHANNEL_PB,VelaTransport.OP_WRITE_ENC,wear,auth.sessionEncKey()),now);
    }
    public byte[] peerFingerprint(){return peerFingerprint==null?null:peerFingerprint.clone();}
}
