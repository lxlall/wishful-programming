package com.orbitlyrics.companion.ble;

import java.nio.charset.StandardCharsets;

/** QAIC third-party-app messages carried inside encrypted WearPacket protobufs. */
public final class VelaQaic {
    public static final int TYPE_THIRDPARTY_APP=20;
    public static final int ID_REQUEST_PHONE_STATUS=6, ID_SYNC_PHONE_STATUS=7, ID_SEND_PHONE_MESSAGE=8, ID_SEND_WEAR_MESSAGE=9;
    public static final int STATUS_CONNECTED=1, STATUS_DISCONNECTED=2, STATUS_UNINSTALLED=3;
    private VelaQaic(){}
    static byte[] basicInfo(String pkg,byte[] fingerprint){
        return VelaAuth.concat(VelaAuth.pbBytes(1,pkg.getBytes(StandardCharsets.UTF_8)),VelaAuth.pbBytes(2,fingerprint));
    }
    static byte[] wear(int type,int id,int payloadField,byte[] payload){
        return VelaAuth.concat(VelaAuth.pbInt(1,type),VelaAuth.pbInt(2,id),VelaAuth.pbBytes(payloadField,payload));
    }
    /** ThirdpartyApp.message_content field 9: BasicInfo + opaque bytes (usually UTF-8 JSON). */
    public static byte[] messageContent(String pkg,byte[] fingerprint,byte[] content){
        byte[] mc=VelaAuth.concat(VelaAuth.pbBytes(1,basicInfo(pkg,fingerprint)),VelaAuth.pbBytes(2,content));
        return wear(TYPE_THIRDPARTY_APP,ID_SEND_PHONE_MESSAGE,22,VelaAuth.pbBytes(9,mc));
    }
    /** Tell the watch our phone-side handler for this quick app is connected. */
    public static byte[] phoneStatus(String pkg,byte[] fingerprint,int status){
        byte[] basic=basicInfo(pkg,fingerprint);
        byte[] ps=VelaAuth.concat(VelaAuth.pbBytes(1,basic),VelaAuth.pbInt(2,status));
        return wear(TYPE_THIRDPARTY_APP,ID_SYNC_PHONE_STATUS,22,VelaAuth.pbBytes(8,ps));
    }
    public static final class Message { public final String pkg; public final byte[] fingerprint,content; Message(String p,byte[] f,byte[] c){pkg=p;fingerprint=f;content=c;} public String text(){return new String(content,StandardCharsets.UTF_8);} }
    /** Decode SEND_WEAR_MESSAGE (id9) or SEND_PHONE_MESSAGE(id8) MessageContent payload. */
    public static Message readMessageContent(byte[] packet){
        java.util.Map<Integer,java.util.List<VelaProto.Field>> w=VelaProto.parse(packet);
        Long t=VelaProto.integer(w,1),i=VelaProto.integer(w,2);if(t==null||i==null||t!=TYPE_THIRDPARTY_APP||!(i==ID_SEND_WEAR_MESSAGE||i==ID_SEND_PHONE_MESSAGE))throw new IllegalArgumentException("not a third-party message WearPacket");
        byte[] app=VelaProto.bytes(w,22);if(app==null)throw new IllegalArgumentException("missing ThirdpartyApp field22");
        byte[] mc=VelaProto.bytes(VelaProto.parse(app),9);if(mc==null)throw new IllegalArgumentException("missing MessageContent field9");
        java.util.Map<Integer,java.util.List<VelaProto.Field>> content=VelaProto.parse(mc);byte[] basic=content.get(1)==null?null:content.get(1).get(content.get(1).size()-1).bytes;byte[] raw=content.get(2)==null?null:content.get(2).get(content.get(2).size()-1).bytes;
        if(basic==null||raw==null)throw new IllegalArgumentException("incomplete MessageContent");
        java.util.Map<Integer,java.util.List<VelaProto.Field>> bi=VelaProto.parse(basic);byte[] pkg=VelaProto.bytes(bi,1);if(pkg==null)throw new IllegalArgumentException("missing package_name");
        return new Message(new String(pkg,StandardCharsets.UTF_8),VelaProto.bytes(bi,2),raw);
    }
    /** Returns pkg + the watch-registered fingerprint when it asks whether our phone-side provider is connected. */
    public static Message readStatusRequest(byte[] packet){
        java.util.Map<Integer,java.util.List<VelaProto.Field>> w=VelaProto.parse(packet);Long t=VelaProto.integer(w,1),i=VelaProto.integer(w,2);
        if(t==null||i==null||t!=TYPE_THIRDPARTY_APP||i!=ID_REQUEST_PHONE_STATUS)return null;
        byte[] app=VelaProto.bytes(w,22);if(app==null)return null;byte[] basic=VelaProto.bytes(VelaProto.parse(app),5);if(basic==null)return null;java.util.Map<Integer,java.util.List<VelaProto.Field>> bi=VelaProto.parse(basic);byte[] pkg=VelaProto.bytes(bi,1);return pkg==null?null:new Message(new String(pkg,StandardCharsets.UTF_8),VelaProto.bytes(bi,2),new byte[0]);
    }
    public static void selfTest(){
        byte[] fp={1,2,3,4};String pkg="com.orbitlyrics.wear";String json="{\"tag\":\"__hs__\",\"count\":0}";
        byte[] send=messageContent(pkg,fp,json.getBytes(StandardCharsets.UTF_8));Message m=readMessageContent(send);
        if(!m.pkg.equals(pkg)||!java.util.Arrays.equals(fp,m.fingerprint)||!m.text().equals(json))throw new AssertionError("QAIC MessageContent roundtrip");
        byte[] status=phoneStatus(pkg,fp,STATUS_CONNECTED);java.util.Map<Integer,java.util.List<VelaProto.Field>> w=VelaProto.parse(status);
        if(VelaProto.integer(w,1)!=20||VelaProto.integer(w,2)!=7)throw new AssertionError("status header");
        byte[] request=wear(TYPE_THIRDPARTY_APP,ID_REQUEST_PHONE_STATUS,22,VelaAuth.pbBytes(5,basicInfo(pkg,fp)));
        Message ask=readStatusRequest(request);if(ask==null||!pkg.equals(ask.pkg)||!java.util.Arrays.equals(fp,ask.fingerprint))throw new AssertionError("status request parse");
    }
}
