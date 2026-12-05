package com.myroutine.app;
import android.content.*;
import android.appwidget.AppWidgetManager;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class DeadlineCache {
    static final String PREFS="deadline_display";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    private static String fingerprint(String base,String key){
        try{
            byte[] hash=MessageDigest.getInstance("SHA-256").digest((base+"\n"+key).getBytes(StandardCharsets.UTF_8));
            StringBuilder b=new StringBuilder();for(byte v:hash)b.append(String.format(java.util.Locale.ROOT,"%02x",v&255));return b.toString();
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    static String identity(Context c){
        SharedPreferences config=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        return fingerprint(config.getString("address",""),config.getString("token",""));
    }
    private static long latestRequest=-1;
    private static String latestIdentity="";
    static synchronized void save(Context c,JSONArray data,String base,String key,long requested){
        String id=fingerprint(base,key);if(!identity(c).equals(id))return;
        if(id.equals(latestIdentity)&&requested<latestRequest)return;
        latestIdentity=id;latestRequest=requested;
        JSONArray minimal=new JSONArray();
        for(int i=0;i<data.length();i++){
            JSONObject d=data.optJSONObject(i);if(d==null||d.optInt("done")!=0)continue;
            try{minimal.put(new JSONObject().put("id",d.getString("id")).put("title",d.getString("title")).put("due",d.getLong("due")));}catch(JSONException ignored){}
        }
        SharedPreferences p=prefs(c);SharedPreferences.Editor e=p.edit();
        if(!id.equals(p.getString("identity","")))e.remove("selected");
        e.putString("identity",id).putString("items",minimal.toString()).putLong("synced",System.currentTimeMillis()).apply();
        DeadlineWidget.renderAll(c);
    }
    static synchronized void select(Context c,String id){
        SharedPreferences p=prefs(c);if(identity(c).equals(p.getString("identity",""))){p.edit().putString("selected",id).apply();c.getSharedPreferences("config",Context.MODE_PRIVATE).edit().putString("deadlineSelection",id).apply();}
        DeadlineWidget.renderAll(c);
    }
    static boolean valid(Context c){return identity(c).equals(prefs(c).getString("identity",""));}
    static long synced(Context c){return valid(c)?prefs(c).getLong("synced",0):0;}
    static String selected(Context c){return valid(c)?c.getSharedPreferences("config",Context.MODE_PRIVATE).getString("deadlineSelection",prefs(c).getString("selected","")):"";}
    static JSONObject item(Context c,long now){
        if(!valid(c))return null;
        try{
            JSONArray a=new JSONArray(prefs(c).getString("items","[]"));String selected=selected(c);
            JSONObject future=null,past=null;
            for(int i=0;i<a.length();i++){
                JSONObject d=a.optJSONObject(i);if(d==null)continue;
                if(selected.equals(d.optString("id")))return d;
                long due=d.optLong("due");
                if(due>=now){if(future==null||due<future.optLong("due"))future=d;}
                else if(past==null||due>past.optLong("due"))past=d;
            }
            return future!=null?future:past;
        }catch(JSONException e){return null;}
    }
    static boolean widgetsPresent(Context c){return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c,DeadlineWidget.class)).length>0;}
}
