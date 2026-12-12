package com.ghostpanter.scrcpy;

import java.net.*;
import java.util.*;
import java.security.SecureRandom;

// QR data never includes a persistent device identifier or ADB credentials.
final class Invite {
    static final String PREFIX="LS13";
    final String host,token,pin;
    final int port;
    Invite(String ip,int port,String token,String pin){
        this.host=ip;this.port=port;this.token=token;this.pin=pin;
    }
    static String random(int bytes){
        byte[] b=new byte[bytes];new SecureRandom().nextBytes(b);
        StringBuilder s=new StringBuilder();
        for(byte v:b)s.append(String.format(Locale.ROOT,"%02x",v&255));
        return s.toString();
    }
    static boolean local(String ip){
        if(!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))return false;
        for(String v:ip.split("\\."))if(Integer.parseInt(v)>255||v.length()>1&&v.startsWith("0"))return false;
        try{return InetAddress.getByName(ip).isSiteLocalAddress();}catch(Exception e){return false;}
    }
    static List<String> addresses()throws Exception{
        List<String> ips=new ArrayList<>();
        for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){
            if(!n.isUp()||n.isLoopback()||n.isPointToPoint())continue;
            for(InetAddress a:Collections.list(n.getInetAddresses())){
                String ip=a.getHostAddress();
                if(local(ip)&&!ips.contains(ip))ips.add(n.getName().startsWith("wlan")?0:ips.size(),ip);
            }
        }
        return ips;
    }
    String encode(){return PREFIX+"|"+host+"|"+port+"|"+token+"|"+pin;}
    static Invite parse(String text){
        if(text==null||text.length()>128)return null;
        String[] v=text.split("\\|",-1);
        if(v.length!=5||!PREFIX.equals(v[0])||!local(v[1])||!v[2].matches("[0-9]{1,5}")||
           !v[3].matches("[0-9a-f]{32}")||!v[4].matches("[A-Za-z0-9_-]{43}"))return null;
        int p=Integer.parseInt(v[2]);
        return p<1024||p>65535?null:new Invite(v[1],p,v[3],v[4]);
    }
}
