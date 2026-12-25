package com.orbitlyrics.companion.ble;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal protobuf wire reader for the Vela auth messages we actually consume. */
public final class VelaProto {
    private VelaProto() {}
    public static final class Field {
        public final int wire; public final long number; public final byte[] bytes;
        Field(int w,long n,byte[] b){wire=w;number=n;bytes=b;}
    }
    public static Map<Integer,List<Field>> parse(byte[] data) {
        Map<Integer,List<Field>> out=new HashMap<>(); int p=0;
        while(p<data.length){
            long tag=varint(data,p); p=varintPos; int num=(int)(tag>>>3), wire=(int)(tag&7);
            Field f;
            if(wire==0){long v=varint(data,p);p=varintPos;f=new Field(wire,v,null);}
            else if(wire==2){int len=(int)varint(data,p);p=varintPos;if(len<0||p+len>data.length)throw new IllegalArgumentException("truncated field");f=new Field(wire,0,java.util.Arrays.copyOfRange(data,p,p+len));p+=len;}
            else if(wire==1){if(p+8>data.length)throw new IllegalArgumentException("truncated fixed64");p+=8;f=new Field(wire,0,null);}
            else if(wire==5){if(p+4>data.length)throw new IllegalArgumentException("truncated fixed32");p+=4;f=new Field(wire,0,null);}
            else throw new IllegalArgumentException("unsupported wire "+wire);
            List<Field> list=out.get(num); if(list==null){list=new ArrayList<>();out.put(num,list);} list.add(f);
        }
        return out;
    }
    private static int varintPos;
    private static long varint(byte[] d,int p){long v=0;int shift=0;while(p<d.length&&shift<64){int b=d[p++]&255;v|=(long)(b&127)<<shift;if((b&128)==0){varintPos=p;return v;}shift+=7;}throw new IllegalArgumentException("bad varint");}
    static byte[] bytes(Map<Integer,List<Field>> m,int n){List<Field> l=m.get(n);return l==null?null:l.get(l.size()-1).bytes;}
    static Long integer(Map<Integer,List<Field>> m,int n){List<Field> l=m.get(n);return l==null?null:l.get(l.size()-1).number;}
    public static final class Wear {
        public final int type,id; public final byte[] account;
        Wear(int t,int i,byte[] a){type=t;id=i;account=a;}
    }
    /** Reads only the Account payload common to all authentication frames. */
    public static Wear readWear(byte[] data){
        Map<Integer,List<Field>> w=parse(data);Long t=integer(w,1),i=integer(w,2);byte[] a=bytes(w,3);
        if(t==null||i==null||a==null)throw new IllegalArgumentException("not a WearPacket.Account"); return new Wear((int)(long)t,(int)(long)i,a);
    }
    public static final class DeviceVerify { public final byte[] watchRandom,watchSign; DeviceVerify(byte[] r,byte[] s){watchRandom=r;watchSign=s;} }
    public static DeviceVerify readDeviceVerify(byte[] account){
        Map<Integer,List<Field>> m=parse(account);byte[] p=bytes(m,31);if(p==null)throw new IllegalArgumentException("not AuthDeviceVerify");
        Map<Integer,List<Field>> a=parse(p);byte[] r=bytes(a,1),s=bytes(a,2);if(r==null||s==null)throw new IllegalArgumentException("incomplete DeviceVerify");return new DeviceVerify(r,s);
    }
    public static boolean readDeviceConfirm(byte[] account){
        Map<Integer,List<Field>> m=parse(account);byte[] p=bytes(m,33);if(p==null)throw new IllegalArgumentException("not AuthDeviceConfirm");
        Long v=integer(parse(p),1);if(v==null)throw new IllegalArgumentException("missing confirm_result");return v!=0;
    }
}
