package com.orbitlyrics.companion.ble;

import java.security.SecureRandom;

/** Four-message miwear authentication state machine independent of Android I/O. */
public final class VelaHandshake {
    public enum State { NEED_STEP1, WAIT_DEVICE_VERIFY, NEED_STEP3, WAIT_CONFIRM_RESULT, AUTHENTICATED, FAILED }
    private final String authkeyHex;
    private final byte[] phoneNonce;
    private VelaAuth.Session session;
    private State state=State.NEED_STEP1;
    public VelaHandshake(String authkeyHex) { this(authkeyHex,new SecureRandom()); }
    VelaHandshake(String authkeyHex,SecureRandom random){this.authkeyHex=authkeyHex;phoneNonce=new byte[16];random.nextBytes(phoneNonce);}
    VelaHandshake(String authkeyHex,byte[] fixedNonce){this.authkeyHex=authkeyHex;if(fixedNonce.length!=16)throw new IllegalArgumentException("nonce");this.phoneNonce=fixedNonce.clone();}
    public State state(){return state;}
    public byte[] sessionEncKey(){return session==null?null:session.encKey;}
    public byte[] sessionDecKey(){return session==null?null:session.decKey;}
    public byte[] step1() { if(state!=State.NEED_STEP1)throw new IllegalStateException("step1 already sent");state=State.WAIT_DEVICE_VERIFY;return VelaAuth.buildAppVerify(phoneNonce); }
    /** Feed the account payload of an incoming WearPacket. Returns the next action. */
    public byte[] onAccountPayload(byte[] accountPayload) throws Exception {
        if(state==State.WAIT_DEVICE_VERIFY){
            byte[] a31=VelaProto.bytes(VelaProto.parse(accountPayload),31);
            if(a31==null)return null; // unrelated account notification
            VelaProto.DeviceVerify dv=VelaProto.readDeviceVerify(accountPayload);
            if(dv.watchRandom.length!=16||dv.watchSign.length!=32)throw new SecurityException("invalid DeviceVerify lengths");
            session=VelaAuth.confirm(authkeyHex,phoneNonce,dv.watchRandom,dv.watchSign);
            state=State.NEED_STEP3;return VelaAuth.buildAppConfirm(session);
        }
        if(state==State.NEED_STEP3 || state==State.WAIT_CONFIRM_RESULT){
            // Some firmware confirms immediately after receiving AppConfirm; accept either timing.
            if(VelaProto.bytes(VelaProto.parse(accountPayload),33)==null)return null;
            boolean ok=VelaProto.readDeviceConfirm(accountPayload);state=ok?State.AUTHENTICATED:State.FAILED;return null;
        }
        return null;
    }
    public void onPacketSent(byte[] wearPacket) {
        if(state==State.NEED_STEP3 && java.util.Arrays.equals(wearPacket,VelaAuth.buildAppConfirm(session)))state=State.WAIT_CONFIRM_RESULT;
    }
    /** Caller should feed confirm_result after step3 is on the wire; state remains NEED_STEP3 until then. */
}
