package com.orbitlyrics.companion.ble;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/** Our own small FetchBridge server: QAIC JSON in, local HTTP GET /state out, legacy v1 response. */
public final class VelaFetchBridge {
    public interface Fetcher { String get(String url) throws Exception; }
    public static final class HttpFetcher implements Fetcher {
    public String get(String url)throws Exception{
        // The watch may remember the phone's former LAN address. This fetcher
        // runs on the phone itself, so its own bridge is always available on
        // loopback even when Wi-Fi is off (Bluetooth SPP remains connected).
        String target=url;
        try{
            java.net.URI u=new java.net.URI(url);String p=u.getRawPath();
            if(u.getPort()==17860&&p!=null&&(p.equals("/state")||p.equals("/control"))){
                target="http://127.0.0.1:17860"+p+(u.getRawQuery()==null?"":"?"+u.getRawQuery());
            }
        }catch(Throwable ignored){}
        HttpURLConnection c=(HttpURLConnection)new URL(target).openConnection();c.setConnectTimeout(1500);c.setReadTimeout(1800);try{InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;while((n=in.read(b))>0)out.write(b,0,n);return new String(out.toByteArray(),StandardCharsets.UTF_8);}finally{c.disconnect();}
    }
    }
    // Exactly mirrors the capabilities advertised by the known-working FetchBridge server (196-byte reply).
    private static final String CAPS="{\"version\":4,\"chunk\":true,\"maxChunkSize\":65536,\"encodings\":[\"base64\",\"hex\",\"text\"],\"compressions\":[\"none\",\"deflate\",\"lz4\"],\"ack\":true,\"ackWindow\":4,\"stream\":true}";
    private final Fetcher fetcher;private boolean open=false;
    public VelaFetchBridge(Fetcher f){fetcher=f;}
    public boolean isOpen(){return open;}
    /** Server-initiated handshake bootstrap, mirroring FetchBridge ensure_open(). */
    public String bootstrap(){return "{\"tag\":\"__hs__\",\"count\":0,\"caps\":"+CAPS+"}";}
    static String str(String json,String key){
        Matcher m=Pattern.compile("\""+Pattern.quote(key)+"\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);if(!m.find())return null;String s=m.group(1),o="";
        for(int i=0;i<s.length();i++){char c=s.charAt(i);if(c=='\\'&&i+1<s.length()){char d=s.charAt(++i);if(d=='n')o+='\n';else if(d=='r')o+='\r';else if(d=='t')o+='\t';else o+=d;}else o+=c;}return o;
    }
    static long integer(String json,String key,long fallback){Matcher m=Pattern.compile("\""+key+"\"\\s*:\\s*(-?\\d+)").matcher(json);return m.find()?Long.parseLong(m.group(1)):fallback;}
    static String escape(String s){StringBuilder o=new StringBuilder();for(int i=0;i<s.length();i++){char c=s.charAt(i);switch(c){case'"':o.append("\\\"");break;case'\\':o.append("\\\\");break;case'\n':o.append("\\n");break;case'\r':o.append("\\r");break;case'\t':o.append("\\t");break;default:if(c<32)o.append(String.format("\\u%04x",(int)c));else o.append(c);}}return o.toString();}
    /** Returns JSON string to send back over QAIC, or null when no response is needed. */
    public String onMessage(String json)throws Exception {
        if(json==null)return null;String tag=str(json,"tag");
        if("__hs__".equals(tag)){
            long count=integer(json,"count",0);if(count>=2){open=true;return null;}open=true;
            // Client accepts count in [0,2] and settles immediately when incoming count>0 without
            // awaiting its own count=2 send callback. Direct count=2 is therefore the shortest safe ACK.
            return "{\"tag\":\"__hs__\",\"count\":2,\"caps\":"+CAPS+"}";
        }
        if("fetch".equals(tag)){
            String id=str(json,"id");if(id==null){Matcher m=Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(json);if(m.find())id=m.group(1);}
            String url=str(json,"url");if(id==null||url==null)return null;
            try{String body=fetcher.get(url);String encoded=java.util.Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8));String resp="{\"tag\":\"fetch\",\"id\":\""+escape(id)+"\",\"resp\":{\"ok\":true,\"status\":200,\"statusText\":\"OK\",\"headers\":{\"content-type\":\"application/json; charset=utf-8\"},\"body\":\""+encoded+"\",\"raw\":false,\"bodyEncoding\":\"base64\",\"compression\":\"none\"}}";return resp;}
            catch(Exception e){return "{\"tag\":\"fetch\",\"id\":\""+escape(id)+"\",\"resp\":{\"ok\":false,\"status\":0,\"statusText\":\"Companion unavailable\",\"headers\":{},\"body\":\"\",\"raw\":false,\"bodyEncoding\":\"base64\",\"compression\":\"none\"}}";}
        }
        return null;
    }
    public static void selfTest()throws Exception{
        final String[] requested={null};VelaFetchBridge b=new VelaFetchBridge(u->{requested[0]=u;return "{\"ok\":true,\"title\":\"测试歌\"}";});
        if(b.bootstrap().getBytes(StandardCharsets.UTF_8).length!=196||!b.bootstrap().contains("\"count\":0"))throw new AssertionError("bootstrap");
        String r=b.onMessage("{\"tag\":\"__hs__\",\"count\":0,\"caps\":{\"version\":4}}");if(!r.contains("\"count\":2,")||!b.isOpen())throw new AssertionError("hs-open");
        if(b.onMessage("{\"tag\":\"__hs__\",\"count\":2,\"caps\":{\"version\":4}}")!=null)throw new AssertionError("hs-ack-no-reply");
        r=b.onMessage("{\"id\":\"abc\",\"tag\":\"fetch\",\"url\":\"http://127.0.0.1:17860/state\",\"options\":{\"timeout\":12000}}");
        String prefix="{\"tag\":\"fetch\",\"id\":\"abc\",\"resp\":{\"ok\":true,\"status\":200,\"statusText\":\"OK\",\"headers\":{\"content-type\":\"application/json; charset=utf-8\"},\"body\":\"";
        if(requested[0]==null||!r.startsWith(prefix)||!r.contains("\"bodyEncoding\":\"base64\""))throw new AssertionError("fetch response "+r);
        int bi=r.indexOf("\"body\":\"")+8,e=r.indexOf('"',bi);String decoded=new String(java.util.Base64.getDecoder().decode(r.substring(bi,e)),StandardCharsets.UTF_8);if(!decoded.equals("{\"ok\":true,\"title\":\"测试歌\"}"))throw new AssertionError("body "+decoded);
    }
}
