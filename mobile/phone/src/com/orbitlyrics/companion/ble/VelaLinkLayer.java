package com.orbitlyrics.companion.ble;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Orbit Lyrics clean-room Vela/Xiaomi BLE L1 framing.
 * Wire format is little-endian: A5 A5 | type|flags | seq | len16 | crc16 | payload.
 * CRC is CRC-16/ARC (poly 0x8005 reflected -> 0xA001, init 0, no final xor).
 * This class is deliberately pure Java so it can be unit-tested off-device.
 */
public final class VelaLinkLayer {
    public static final int MAGIC = 0xA5A5;
    public static final int TYPE_NAK = 0;
    public static final int TYPE_ACK = 1;
    public static final int TYPE_CMD = 2;
    public static final int TYPE_DATA = 3;
    public static final int FLAG_FRX = 0x10;
    public static final int HEADER_BYTES = 8;
    public static final int MAX_PAYLOAD = 0xFFFF;

    private VelaLinkLayer() {}

    public static final class Frame {
        public final int type;
        public final int seq;
        public final byte[] payload;
        public final int typeAndFlags;
        public Frame(int type, int seq, byte[] payload, int typeAndFlags) {
            this.type = type;
            this.seq = seq;
            this.payload = payload;
            this.typeAndFlags = typeAndFlags;
        }
        public boolean frx() { return (typeAndFlags & FLAG_FRX) != 0; }
    }

    public static int crc16Arc(byte[] data, int off, int len) {
        int crc = 0;
        for (int i = off; i < off + len; i++) {
            crc ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) {
                crc = ((crc & 1) != 0) ? ((crc >>> 1) ^ 0xA001) : (crc >>> 1);
            }
        }
        return crc & 0xFFFF;
    }

    public static byte[] encode(int typeAndFlags, int seq, byte[] payload) {
        if (payload == null) payload = new byte[0];
        if (payload.length > MAX_PAYLOAD) throw new IllegalArgumentException("L1 payload too large");
        ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) MAGIC);
        out.put((byte) typeAndFlags);
        out.put((byte) seq);
        out.putShort((short) payload.length);
        out.putShort((short) crc16Arc(payload, 0, payload.length));
        out.put(payload);
        return out.array();
    }

    /** Validates magic, length and CRC; returns null for incomplete/corrupt frames. */
    public static Frame decode(byte[] packet) {
        if (packet == null || packet.length < HEADER_BYTES) return null;
        ByteBuffer in = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        int magic = in.getShort() & 0xFFFF;
        int tf = in.get() & 0xFF;
        int seq = in.get() & 0xFF;
        int len = in.getShort() & 0xFFFF;
        int crc = in.getShort() & 0xFFFF;
        if (magic != MAGIC || packet.length != HEADER_BYTES + len) return null;
        if (crc != crc16Arc(packet, HEADER_BYTES, len)) return null;
        byte[] payload = Arrays.copyOfRange(packet, HEADER_BYTES, HEADER_BYTES + len);
        return new Frame(tf & 0x0F, seq, payload, tf);
    }

    /** Reference check-vector: CRC-16/ARC("123456789") == 0xBB3D. */
    public static void selfTest() {
        byte[] v = {'1','2','3','4','5','6','7','8','9'};
        if (crc16Arc(v, 0, v.length) != 0xBB3D) throw new AssertionError("CRC vector mismatch");
        byte[] payload = {0x01, 0x02, 0x7F};
        byte[] wire = encode(TYPE_DATA | FLAG_FRX, 0x2A, payload);
        if ((wire[0] & 0xFF) != 0xA5 || (wire[1] & 0xFF) != 0xA5 || (wire[3] & 0xFF) != 0x2A) {
            throw new AssertionError("L1 header mismatch");
        }
        Frame f = decode(wire);
        if (f == null || f.type != TYPE_DATA || f.seq != 0x2A || !Arrays.equals(f.payload, payload)) {
            throw new AssertionError("L1 roundtrip mismatch");
        }
        wire[wire.length - 1] ^= 1;
        if (decode(wire) != null) throw new AssertionError("corrupt CRC accepted");
    }
}
