package com.myroutine.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

final class SettingsSync {
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static Context app;
    private static SharedPreferences local,focus,wake,meta;
    private static boolean applying=false, running=false, again=false;
    private static final String[] KEYS={"focus.night_enabled","focus.plan_reminder","focus.theme","focus.allowed","wake.enabled","wake.hour","wake.minute","wake.days","wake.volume","wake.once_at","ui.last_theme","ui.deadline_selection"};
    private static final Runnable task=()->begin();
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{
        if(applying||k==null)return;
        boolean watched=false;
        for(String name:KEYS)if(pref(name)==p&&field(name).equals(k)){watched=true;break;}
        if(watched||(p==local&&("address".equals(k)||"token".equals(k))))request();
    };
    static void init(Context c){
        if(app!=null)return;app=c.getApplicationContext();
        local=app.getSharedPreferences("config",Context.MODE_PRIVATE);
        focus=app.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE);
        wake=WakeAlarm.prefs(app);meta=app.getSharedPreferences("server_settings_sync",Context.MODE_PRIVATE);
        if(!local.contains("deadlineSelection")&&DeadlineCache.valid(app)){
            String old=DeadlineCache.prefs(app).getString("selected","");
            if(!old.isEmpty())local.edit().putString("deadlineSelection",old).apply();
        }
        local.registerOnSharedPreferenceChangeListener(listener);
        focus.registerOnSharedPreferenceChangeListener(listener);
        wake.registerOnSharedPreferenceChangeListener(listener);
    }
    static void request(){main.post(()->{main.removeCallbacks(task);main.postDelayed(task,300);});}
    private static SharedPreferences pref(String key){return key.startsWith("focus.")?focus:key.startsWith("wake.")?wake:local;}
    private static String field(String key){if(key.equals("ui.last_theme"))return "lastTheme";if(key.equals("ui.deadline_selection"))return "deadlineSelection";return key.substring(key.indexOf('.')+1);}
    private static JSONObject snapshot()throws JSONException{
        JSONObject out=new JSONObject();
        for(String k:KEYS){SharedPreferences p=pref(k);String f=field(k);Object value;
            switch(k){
                case "focus.theme":value=p.getString(f,"공부");break;
                case "focus.allowed":value=new JSONArray(new TreeSet<>(p.getStringSet(f,Collections.emptySet())));break;
                case "wake.hour":value=p.getInt(f,7);break;
                case "wake.minute":value=p.getInt(f,0);break;
                case "wake.days":value=p.getInt(f,31);break;
                case "wake.volume":value=p.getInt(f,40);break;
                case "wake.once_at":value=p.getLong(f,0);break;
                case "ui.last_theme":case "ui.deadline_selection":value=p.getString(f,"");break;
                default:value=p.getBoolean(f,false);
            }
            out.put(k,value);
        }
        return out;
    }
    private static boolean equal(Object a,Object b){if(a instanceof Number&&b instanceof Number)return ((Number)a).longValue()==((Number)b).longValue();if(a instanceof JSONArray&&b instanceof JSONArray)return a.toString().equals(b.toString());return Objects.equals(a,b);}
    private static String identity(){return DeadlineCache.identity(app);}
    private static void begin(){
        if(app==null)return;if(running){again=true;return;}
        String address=local.getString("address",""),token=local.getString("token","");
        if(address.isEmpty()||token.isEmpty())return;
        String id=identity();JSONObject captured,prior;
        try{captured=snapshot();prior=new JSONObject(meta.getString("baseline:"+id,"{}"));}catch(Exception e){return;}
        running=true;
        worker.execute(()->{
            JSONObject result=null;
            try{
                JSONObject remote=Api.request(app,address,token,"/api/app-settings",null).getJSONObject("settings");
                JSONObject values=new JSONObject(),seed=new JSONObject();
                for(String k:KEYS){Object value=captured.get(k);
                    if(prior.has(k)&&!equal(value,prior.opt(k)))values.put(k,value);
                    else if(!remote.has(k))seed.put(k,value);
                }
                result=values.length()==0&&seed.length()==0?remote:Api.request(app,address,token,"/api/app-settings",new JSONObject().put("values",values).put("seed",seed)).getJSONObject("settings");
            }catch(Exception e){Log.w("RoutineSettings","Settings sync failed: "+e.getClass().getSimpleName());}
            JSONObject response=result;main.post(()->finish(id,captured,response));
        });
    }
    private static void finish(String id,JSONObject captured,JSONObject response){
        try{
            if(response==null||!id.equals(identity()))return;
            JSONObject current=snapshot();boolean focusChanged=false,wakeChanged=false,deadlineChanged=false;
            SharedPreferences.Editor fe=focus.edit(),we=wake.edit(),ce=local.edit();applying=true;
            for(String k:KEYS){
                if(!response.has(k))continue;
                Object value=response.get(k),before=current.get(k);
                if(!equal(before,captured.get(k))){again=true;continue;}
                if(equal(before,value))continue;
                SharedPreferences.Editor e=k.startsWith("focus.")?fe:k.startsWith("wake.")?we:ce;String f=field(k);
                if(value instanceof Boolean)e.putBoolean(f,(Boolean)value);
                else if(value instanceof Number){if(k.equals("wake.once_at"))e.putLong(f,((Number)value).longValue());else e.putInt(f,((Number)value).intValue());}
                else if(value instanceof JSONArray){Set<String> set=new HashSet<>();JSONArray a=(JSONArray)value;for(int i=0;i<a.length();i++)set.add(a.getString(i));e.putStringSet(f,set);}
                else e.putString(f,(String)value);
                focusChanged|=k.startsWith("focus.");wakeChanged|=k.startsWith("wake.");deadlineChanged|=k.equals("ui.deadline_selection");
            }
            if(focusChanged)fe.putLong("revision",focus.getLong("revision",0)+1).putLong("deadline",0).putLong("end_at",0);
            fe.apply();we.apply();ce.apply();
            meta.edit().putString("baseline:"+id,response.toString()).putLong("last_success",System.currentTimeMillis()).apply();
            if(wakeChanged){if(ScheduleWake.enabled(app))WakeAlarm.cancelPending(app);else if(wake.getBoolean("enabled",false))WakeAlarm.schedule(app);else WakeAlarm.cancelPending(app);}
            if(deadlineChanged)DeadlineWidget.renderAll(app);
        }catch(Exception e){Log.w("RoutineSettings","Settings restore failed: "+e.getClass().getSimpleName());}
        finally{applying=false;running=false;if(again){again=false;request();}}
    }
    static String status(){
        if(meta==null||local==null||local.getString("token","").isEmpty())return "서버 연결 필요";
        return meta.contains("baseline:"+identity())?"서버 설정 동기화 · 자동 복원":"서버 설정 동기화 대기";
    }
}