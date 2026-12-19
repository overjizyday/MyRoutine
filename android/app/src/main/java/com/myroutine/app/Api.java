package com.myroutine.app;

import org.json.JSONObject;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

final class Api {
    static String validate(String address) throws Exception {
        URI u = new URI(address.trim());
        String host = u.getHost();
        if (host == null || u.getUserInfo()!=null || u.getQuery()!=null || u.getFragment()!=null || !(u.getPath().isEmpty() || u.getPath().equals("/"))) throw new IllegalArgumentException("서버 기본 주소만 입력하세요");
        // HTTP only for Tailscale CGNAT IPv4 addresses. DNS/other hosts require HTTPS.
        if ("http".equalsIgnoreCase(u.getScheme())) {
            String[] p = host.split("\\.");
            if (p.length!=4) throw new IllegalArgumentException("HTTP는 Tailscale 100.x.x.x IP만 허용");
            int[] n=new int[4];
            for(int i=0;i<4;i++){ if(!p[i].matches("[0-9]{1,3}")) throw new IllegalArgumentException("잘못된 IP"); n[i]=Integer.parseInt(p[i]); if(n[i]>255) throw new IllegalArgumentException("잘못된 IP"); }
            if(n[0]!=100 || n[1]<64 || n[1]>127) throw new IllegalArgumentException("Tailscale IP를 입력하세요");
        } else if (!"https".equalsIgnoreCase(u.getScheme())) throw new IllegalArgumentException("http 또는 https 주소 필요");
        return u.toString().replaceAll("/+$", "");
    }
    private static boolean focusMutation(String path){
        return path.equals("/api/completion")||path.equals("/api/blocks")||path.startsWith("/api/blocks/")||(path.equals("/api/plans")||path.equals("/api/plans/transfer"))||path.equals("/api/themes")||path.equals("/api/calendar/item")||path.equals("/api/calendar/set")||path.startsWith("/api/calendar/set/")||path.equals("/api/calendar/merge")||path.equals("/api/calendar/reset");
    }
    static JSONObject request(Context context,String base,String token,String path,JSONObject data) throws Exception {
        URL url=new URL(validate(base)+path);
        HttpURLConnection c;
        if ("http".equalsIgnoreCase(url.getProtocol())) {
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            Network net=cm.getActiveNetwork();
            NetworkCapabilities caps=net==null?null:cm.getNetworkCapabilities(net);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) throw new IOException("Tailscale VPN 연결 필요");
            c=(HttpURLConnection)net.openConnection(url);
        } else c=(HttpURLConnection)url.openConnection();
        try {
            c.setConnectTimeout(5000); c.setReadTimeout((path.equals("/api/completion/photo")||path.startsWith("/api/calendar/")||path.equals("/api/commute/query")||path.equals("/api/ledger/sync")||path.startsWith("/api/sports/")||path.equals("/api/plans/transfer"))?45000:5000); c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Authorization","Bearer "+token); c.setRequestProperty("Accept","application/json");
            if(data!=null){ c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type","application/json"); byte[] b=data.toString().getBytes(StandardCharsets.UTF_8); c.setFixedLengthStreamingMode(b.length); try(OutputStream out=c.getOutputStream()){out.write(b);} }
            int code=c.getResponseCode(); if(code<200||code>=300){
                if((path.startsWith("/api/plans")||path.startsWith("/api/sports/"))&&(code==400||code==409||code==503)){
                    String message="";
                    try(InputStream in=c.getErrorStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                        if(in!=null){byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1&&out.size()+n<=8192)out.write(b,0,n);message=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8)).optString("error");}
                    }catch(Exception ignored){}
                    if(!message.isEmpty())throw new IOException(message);
                }
                throw new IOException("HTTP "+code);
            }
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] b=new byte[4096]; int n; while((n=in.read(b))!=-1){if(out.size()+n>(path.startsWith("/api/calendar/")?12*1024*1024:32*1024*1024))throw new IOException("응답 크기 초과");out.write(b,0,n);} JSONObject response=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
                if(data!=null&&focusMutation(path)&&(!path.equals("/api/plans/transfer")||"apply".equals(data.optString("action"))))FocusMonitor.scheduleChanged();
                return response;
            }
        } finally {c.disconnect();}
    }
}
