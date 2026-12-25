package com.orbitlyrics.companion.ble;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Own implementation of the watch auth/key schedule; no AstroBox code is loaded. */
public final class VelaAuth {
    public static final class Session {
        public final byte[] encKey, decKey, encNonce, decNonce, appSign, encryptedCompanion;
        Session(byte[] ek, byte[] dk, byte[] en, byte[] dn, byte[] sign, byte[] companion) {
            encKey=ek; decKey=dk; encNonce=en; decNonce=dn; appSign=sign; encryptedCompanion=companion;
        }
    }
    private VelaAuth() {}

    public static byte[] hex(String s) {
        if ((s.length() & 1) != 0) throw new IllegalArgumentException("hex length");
        byte[] out = new byte[s.length()/2];
        for (int i=0;i<out.length;i++) out[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);
        return out;
    }
    static byte[] hmac(byte[] key, byte[]... parts) throws Exception {
        Mac m=Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key,"HmacSHA256"));
        for (byte[] p:parts) m.update(p); return m.doFinal();
    }
    /** HKDF-style expansion used by miwear-auth. Returns 64 bytes. */
    public static byte[] kdfMiwear(byte[] secret16, byte[] phoneNonce16, byte[] watchNonce16) throws Exception {
        if(secret16.length!=16||phoneNonce16.length!=16||watchNonce16.length!=16) throw new IllegalArgumentException("nonce/key size");
        byte[] init=new byte[32]; System.arraycopy(phoneNonce16,0,init,0,16); System.arraycopy(watchNonce16,0,init,16,16);
        byte[] prk=hmac(init,secret16), tag="miwear-auth".getBytes(StandardCharsets.US_ASCII);
        byte[] okm=new byte[64], prev=new byte[0];
        for(int i=1;i<=3;i++){ prev=hmac(prk,prev,tag,new byte[]{(byte)i}); System.arraycopy(prev,0,okm,(i-1)*32,Math.min(32,64-(i-1)*32)); }
        return okm;
    }
    public static byte[] aesCtr(byte[] key16, byte[] data) throws Exception {
        Cipher c=Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key16,"AES"),new IvParameterSpec(key16));
        return c.doFinal(data);
    }
    static byte[] aesBlock(byte[] key16, byte[] in) throws Exception {
        Cipher c=Cipher.getInstance("AES/ECB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key16,"AES")); return c.doFinal(in);
    }
    static byte[] xor(byte[] a, byte[] b){ byte[] r=new byte[a.length]; for(int i=0;i<r.length;i++)r[i]=(byte)(a[i]^b[i]); return r; }
    /** RFC 3610 CCM, L=3 (12-byte nonce), M=4-byte tag, no AAD. Output=ciphertext||tag. */
    public static byte[] aesCcmEncrypt(byte[] key16, byte[] nonce12, byte[] plain) throws Exception {
        if(key16.length!=16||nonce12.length!=12||plain.length>0xFFFFFF) throw new IllegalArgumentException("CCM inputs");
        int n=plain.length, blocks=(n+15)/16;
        byte[] b0=new byte[16]; b0[0]=0x0A; System.arraycopy(nonce12,0,b0,1,12);
        b0[13]=(byte)(n>>>16); b0[14]=(byte)(n>>>8); b0[15]=(byte)n;
        byte[] x=aesBlock(key16,b0);
        for(int bi=0;bi<blocks;bi++){
            byte[] p=new byte[16]; System.arraycopy(plain,bi*16,p,0,Math.min(16,n-bi*16));
            x=aesBlock(key16,xor(x,p));
        }
        byte[] a0=new byte[16]; a0[0]=0x02; System.arraycopy(nonce12,0,a0,1,12);
        byte[] s0=aesBlock(key16,a0); byte[] tag=Arrays.copyOf(xor(x,s0),4);
        byte[] out=new byte[n+4], s=new byte[16];
        for(int bi=0;bi<blocks;bi++){
            int ctr=bi+1; byte[] ai=new byte[16]; ai[0]=0x02; System.arraycopy(nonce12,0,ai,1,12);
            ai[13]=(byte)(ctr>>>16); ai[14]=(byte)(ctr>>>8); ai[15]=(byte)ctr;
            s=aesBlock(key16,ai);
            int off=bi*16,len=Math.min(16,n-off);
            for(int j=0;j<len;j++)out[off+j]=(byte)(plain[off+j]^s[j]);
        }
        System.arraycopy(tag,0,out,n,4); return out;
    }
    /** Protobuf CompanionDevice(Android default omitted, name, app_capability=0xffffffff). */
    static byte[] companionDevice(String name) {
        byte[] n=name.getBytes(StandardCharsets.UTF_8);
        byte[] f1={(byte)0x08,0x00}; // required device_type=ANDROID(0)
        byte[] f3=concat(new byte[]{0x1a,(byte)n.length},n);
        byte[] f4={(byte)0x20,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,0x0f};
        return concat(f1,f3,f4);
    }
    /** Step 3: validates watch HMAC, derives directional keys and builds AuthAppConfirm. */
    public static Session confirm(String authkeyHex, byte[] phoneNonce16, byte[] watchNonce16, byte[] watchSign32) throws Exception {
        byte[] k=kdfMiwear(hex(authkeyHex),phoneNonce16,watchNonce16);
        byte[] decKey=Arrays.copyOfRange(k,0,16), encKey=Arrays.copyOfRange(k,16,32);
        byte[] decNonce=Arrays.copyOfRange(k,32,36), encNonce=Arrays.copyOfRange(k,36,40);
        byte[] expect=hmac(decKey,watchNonce16,phoneNonce16);
        if(!MessageDigest.isEqual(expect,watchSign32)) throw new SecurityException("Auth HMAC mismatch");
        byte[] appSign=hmac(encKey,phoneNonce16,watchNonce16);
        byte[] nonce=new byte[12]; System.arraycopy(encNonce,0,nonce,0,4); // 8 zero counter bytes
        byte[] encrypted=aesCcmEncrypt(encKey,nonce,companionDevice("OrbitLyrics"));
        return new Session(encKey,decKey,encNonce,decNonce,appSign,encrypted);
    }
    static byte[] concat(byte[]... arrays){ ByteArrayOutputStream o=new ByteArrayOutputStream(); for(byte[] a:arrays)o.write(a,0,a.length); return o.toByteArray(); }
    static byte[] varint(long v){ ByteArrayOutputStream o=new ByteArrayOutputStream(); do{int b=(int)(v&127);v>>>=7;if(v!=0)b|=128;o.write(b);}while(v!=0);return o.toByteArray(); }
    static byte[] pbBytes(int field, byte[] value){ return concat(varint((field<<3)|2),varint(value.length),value); }
    static byte[] pbInt(int field, long value){ return concat(varint((field<<3)|0),varint(value)); }
    static byte[] accountEnvelope(int accountField, byte[] payload){ byte[] acct=pbBytes(accountField,payload); return concat(pbInt(1,1),pbInt(2,26),pbBytes(3,acct)); }
    /** Step 1: WearPacket{type=ACCOUNT,id=AUTH_VERIFY,account.auth_app_verify{app_random}}. */
    public static byte[] buildAppVerify(byte[] phoneNonce16){ return accountEnvelope(30,pbBytes(1,phoneNonce16)); }
    /** Step 3 packet: id=AUTH_CONFIRM; account.auth_app_confirm{app_sign,encrypt_companion_device}. */
    public static byte[] buildAppConfirm(Session s){ return buildAppConfirm(s.appSign,s.encryptedCompanion); }
    public static byte[] buildAppConfirm(byte[] appSign,byte[] encrypted){ byte[] p=concat(pbBytes(1,appSign),pbBytes(2,encrypted)); byte[] acct=pbBytes(32,p); return concat(pbInt(1,1),pbInt(2,27),pbBytes(3,acct)); }
}
