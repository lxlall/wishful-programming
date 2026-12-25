package com.orbitlyrics.companion.ble;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** Vela L2 + L1 command primitives. RS232/BLE slices and SAR retransmission live above this. */
public final class VelaTransport {
    public static final int CHANNEL_PB = 1;
    public static final int OP_WRITE = 1;
    public static final int OP_WRITE_ENC = 2;
    public static final int OP_READ = 3;
    public static final int CMD_START_REQ = 1, CMD_START_RSP = 2, CMD_STOP_REQ = 3, CMD_STOP_RSP = 4;
    public static final int PREFERRED_MPS = 64512, PREFERRED_TX_WIN = 32, PREFERRED_TIMEOUT_MS = 10000;
    private VelaTransport() {}

    /** L2 wire: channel, opcode, payload (CTR encrypted only for opcode=2). */
    public static byte[] l2(int channel, int opcode, byte[] body, byte[] encryptionKey16) throws Exception {
        byte[] payload = body == null ? new byte[0] : body;
        if (opcode == OP_WRITE_ENC) {
            if (encryptionKey16 == null || encryptionKey16.length != 16) throw new IllegalArgumentException("WriteEnc needs 16-byte key");
            payload = VelaAuth.aesCtr(encryptionKey16, payload);
        }
        return VelaAuth.concat(new byte[]{(byte)channel,(byte)opcode},payload);
    }
    public static byte[] l1Data(int seq, byte[] l2) { return VelaLinkLayer.encode(VelaLinkLayer.TYPE_DATA, seq & 0xff, l2); }
    public static byte[] l1Ack(int seq) { return VelaLinkLayer.encode(VelaLinkLayer.TYPE_ACK, seq & 0xff, new byte[0]); }
    public static byte[] l1Nak(int seq) { return VelaLinkLayer.encode(VelaLinkLayer.TYPE_NAK, seq & 0xff, new byte[0]); }
    public static byte[] l1Cmd(byte[] commandPayload) { return VelaLinkLayer.encode(VelaLinkLayer.TYPE_CMD, 0, commandPayload); }

    public static final class L2 {
        public final int channel, opcode; public final byte[] payload;
        L2(int c,int o,byte[] p){channel=c;opcode=o;payload=p;}
    }
    /** Accepts an L1 Data payload and decrypts opcode 2 with our dec_key when supplied. */
    public static L2 decodeL1Data(byte[] l1Payload, byte[] decKey16) throws Exception {
        if(l1Payload==null||l1Payload.length<2) throw new IllegalArgumentException("short L2");
        int ch=l1Payload[0]&255, op=l1Payload[1]&255;
        if(op!=OP_WRITE&&op!=OP_WRITE_ENC&&op!=OP_READ) throw new IllegalArgumentException("opcode "+op);
        byte[] body=java.util.Arrays.copyOfRange(l1Payload,2,l1Payload.length);
        if(op==OP_WRITE_ENC){ if(decKey16==null||decKey16.length!=16) throw new IllegalStateException("encrypted L2 without session key"); body=VelaAuth.aesCtr(decKey16,body); }
        return new L2(ch,op,body);
    }
    static void tlv(ByteArrayOutputStream out,int key,byte[] value){ out.write(key); out.write(value.length&255); out.write((value.length>>>8)&255); out.write(value,0,value.length); }
    /** StartReq as emitted by phone for BLE: version 1.0.0, MPS64512, win32, timeout10000. */
    public static byte[] buildStartCommand(int code) {
        ByteArrayOutputStream out=new ByteArrayOutputStream(); out.write(code&255);
        tlv(out,1,new byte[]{1,0,0}); tlv(out,2,new byte[]{(byte)0x00,(byte)0xFC});
        tlv(out,3,new byte[]{32,0}); tlv(out,4,new byte[]{0x10,0x27}); return out.toByteArray();
    }
    public static Map<Integer,byte[]> parseCommand(byte[] p){
        Map<Integer,byte[]> m=new LinkedHashMap<>(); if(p==null||p.length<1) return m; int i=1;
        while(i+3<=p.length){int k=p[i]&255,len=(p[i+1]&255)|((p[i+2]&255)<<8);i+=3;if(len<0||i+len>p.length)break;m.put(k,java.util.Arrays.copyOfRange(p,i,i+len));i+=len;} return m;
    }
    public static void selfTest() throws Exception {
        byte[] start=l1Cmd(buildStartCommand(CMD_START_REQ));
        VelaLinkLayer.Frame f=VelaLinkLayer.decode(start);
        if(f==null||f.type!=VelaLinkLayer.TYPE_CMD||f.seq!=0||f.frx()) throw new AssertionError("start frame");
        Map<Integer,byte[]> tlv=parseCommand(f.payload); if(tlv.size()!=4||(tlv.get(2)[0]&255)!=0||(tlv.get(2)[1]&255)!=0xFC) throw new AssertionError("start TLV");
        byte[] key=new byte[16];for(int i=0;i<16;i++)key[i]=(byte)i;
        byte[] pt="{\"tag\":\"__hs__\",\"count\":0}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] wire=l1Data(7,l2(CHANNEL_PB,OP_WRITE_ENC,pt,key)); VelaLinkLayer.Frame d=VelaLinkLayer.decode(wire);
        if(d==null||d.type!=VelaLinkLayer.TYPE_DATA||d.seq!=7||d.frx())throw new AssertionError("data L1");
        VelaTransport.L2 back=decodeL1Data(d.payload,key); if(back.channel!=1||back.opcode!=2||!java.util.Arrays.equals(pt,back.payload))throw new AssertionError("encrypted L2 roundtrip");
        byte[] ack=l1Ack(7); VelaLinkLayer.Frame a=VelaLinkLayer.decode(ack); if(a==null||a.type!=1||a.seq!=7||a.payload.length!=0)throw new AssertionError("ack");
    }
}
