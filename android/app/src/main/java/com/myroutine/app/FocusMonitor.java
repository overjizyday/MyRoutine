package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;

/** Focus schedule monitor and optional local overlay. */
final class FocusMonitor {
    static final String PREFS="focus", CHANNEL="routine-focus";
    private final Context context;
    private final SharedPreferences settings,config;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final FocusOverlay overlay;
    private final FocusDnd dnd;
    private boolean closed,busy;
    private FocusPolicy session;
    private long nextPoll, endAt, leaseAt, appliedRevision=-1;
    private String connectionIdentity="";
    private String activeKey="";
    private final Runnable loop=this::tick;

    FocusMonitor(Context c){
        context=c;settings=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        config=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        overlay=new FocusOverlay(c);dnd=new FocusDnd(c);
        c.getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"집중 모드 시작 및 종료",NotificationManager.IMPORTANCE_DEFAULT));
        settings.edit().remove("last_poll_elapsed").putString("poll_detail","수신 서비스 시작").apply();
        c.getSystemService(NotificationManager.class).cancel(41);
        publish("집중 모드 대기",0);
    }
    void start(){main.post(loop);}
    void showFocusHome(){long now=SystemClock.elapsedRealtime(),deadline=session!=null&&session.active(now)?endAt:Math.min(endAt,leaseAt);if(!FocusHomeNavigation.available(now,endAt,deadline,settings.getLong("monitor_heartbeat",0),FocusOverlay.usageGranted(context)&&android.provider.Settings.canDrawOverlays(context))){android.widget.Toast.makeText(context,"현재 활성화된 집중 화면이 없습니다.",android.widget.Toast.LENGTH_SHORT).show();return;}overlay.requestHome();overlay.tick(endAt,deadline,session);}
    private void publish(String status,long deadline){
        SharedPreferences.Editor e=settings.edit().putString("status",status).putLong("deadline",deadline).putLong("end_at",deadline==0?0:endAt);if(deadline==0)e.putLong("session_end",0).remove("active_description").remove("active_title").remove("active_theme").remove("active_finish");e.apply();
    }
    private void clear(String message,boolean notify){
        dnd.clear();overlay.idle(message);session=null;activeKey="";endAt=0;leaseAt=0;publish(message,0);
        context.getSystemService(NotificationManager.class).cancel(41);
    }
    void disable(){
        settings.edit().putBoolean("enabled",false).putLong("revision",settings.getLong("revision",0)+1).apply();
        clear("집중 모드 꺼짐",false);
        context.getSystemService(NotificationManager.class).cancel(41);
    }
    private void tick(){
        if(closed)return;
        long now=SystemClock.elapsedRealtime(),revision=settings.getLong("revision",0);
        settings.edit().putLong("monitor_heartbeat",now).apply();
        String identity=DeadlineCache.identity(context);
        if(session!=null&&session.active(now)){
            // Current app policy is a snapshot; settings affect the next occurrence only.
            if(revision!=appliedRevision){appliedRevision=revision;nextPoll=0;}
            if(!identity.equals(connectionIdentity)){connectionIdentity=identity;leaseAt=0;nextPoll=0;}
            if(settings.getBoolean("enabled",false)&&!busy&&now>=nextPoll){nextPoll=now+10000;poll(revision);}
            publish("집중 중: "+settings.getString("active_title","집중 일정")+" · 현재 앱 제한 유지",endAt);
            overlay.tick(endAt,endAt,session);dnd.update(activeKey,Math.min(endAt,leaseAt));main.postDelayed(loop,1000);return;
        }
        if(session!=null)clear("시간 블록 종료",true);
        if(!identity.equals(connectionIdentity)){connectionIdentity=identity;clear("서버 변경 · 확인 중",false);nextPoll=0;}
        if(revision!=appliedRevision){appliedRevision=revision;clear("설정 변경 · 확인 중",false);nextPoll=0;}
        if(!settings.getBoolean("enabled",false)){
            if(!activeKey.isEmpty()||settings.getLong("deadline",0)!=0)clear("집중 모드 꺼짐",false);
            else publish("자동 집중 모드 꺼짐",0);
        }else{
            if(!activeKey.isEmpty()&&now>=Math.min(endAt,leaseAt)){
                clear(now>=endAt?"시간 블록 종료":"연결 확인 만료 · 집중 모드 해제",true);
            }
            if(!busy&&now>=nextPoll){nextPoll=now+10000;poll(revision);}
        }
        overlay.tick(endAt,leaseAt,session);dnd.update(activeKey,Math.min(endAt,leaseAt));
        main.postDelayed(loop,1000);
    }
    private void poll(long revision){
        busy=true;
        String base=config.getString("address",""),token=config.getString("token",""),theme=settings.getString("theme","공부");
        worker.execute(()->{
            JSONObject result=null;String failure="";
            try{
                try{result=Api.request(context,base,token,"/api/focus",null);}
                catch(java.io.IOException e){if(!"HTTP 404".equals(e.getMessage()))throw e;result=Api.request(context,base,token,"/api/blocks",null);}
            }catch(Exception e){failure=e.getClass().getSimpleName()+": "+(e.getMessage()==null?"":e.getMessage());}
            JSONObject response=result;String error=failure;long received=SystemClock.elapsedRealtime();
            main.post(()->{
                busy=false;
                if(closed||!settings.getBoolean("enabled",false)||revision!=settings.getLong("revision",0)
                    ||!base.equals(config.getString("address",""))||!token.equals(config.getString("token","")))return;
                settings.edit().putLong("last_poll_elapsed",received).apply();
                if(response==null){settings.edit().putString("poll_detail",error).apply();if(session!=null&&session.active(received)){leaseAt=0;return;}clear("서버 연결 실패 · 집중 모드 해제",true);return;}
                if(session!=null&&session.active(received)){leaseAt=received+25000;settings.edit().putString("poll_detail",response.optString("version","서버")+" · 현재 집중 정책 유지").apply();return;}
                JSONObject block=null;
                JSONArray candidates=response.optJSONArray("active_blocks");
                if(candidates!=null){
                    for(int i=0;i<candidates.length();i++){
                        JSONObject b=candidates.optJSONObject(i);
                        if(eligible(b,theme)){block=b;break;}
                    }
                }else{
                    JSONObject legacy=response.optJSONObject("active");
                    if(eligible(legacy,theme))block=legacy;
                }
                JSONObject plan=response.optJSONObject("plan_status");
                JSONObject night=settings.getBoolean("night_enabled",false)&&plan!=null?plan.optJSONObject("night"):null;
                boolean isNight=night!=null;
                JSONObject planned=plan==null?null:plan.optJSONObject("planned_focus");
                boolean isPlanned=planned!=null&&!isNight;
                if(isNight)block=night;else if(isPlanned)block=planned;
                String version=response.optString("version","이전 서버 API");
                settings.edit().putString("poll_detail",version+" · "+(block==null?"현재 집중 일정 없음":block.optString("title")+" · 집중 대상")+" · 일반 일정 "+(candidates==null?(response.optJSONObject("active")==null?0:1):candidates.length())+"개").apply();
                if(block==null){if(!activeKey.isEmpty())clear("현재 집중 설정이 켜진 일정 없음",true);else publish("자동 집중 대기 · 현재 대상 일정 없음",0);return;}
                long serverTime=response.optLong("server_time",0),finish=block.optLong("occurrence_end",0);
                long remaining=finish-serverTime;
                if(serverTime<=0||remaining<=0||remaining>86400){clear("시간 정보 오류 · 집중 모드 해제",true);return;}
                String key=block.optString("id")+":"+block.optLong("occurrence_start");
                boolean changed=!key.equals(activeKey);
                if(changed&&!activeKey.isEmpty())clear("이전 시간 블록 종료",true);
                activeKey=key;endAt=received+remaining*1000;leaseAt=received+25000;
                if(FocusOverlay.usageGranted(context)&&android.provider.Settings.canDrawOverlays(context))session=new FocusPolicy(settings.getStringSet("allowed",java.util.Collections.emptySet()),settings.getStringSet("blocked",java.util.Collections.emptySet()),settings.getBoolean("block_secure_folder",true),endAt);
                if(SystemClock.elapsedRealtime()>=Math.min(endAt,leaseAt)){clear("시간 블록 종료",false);return;}
                String title=isNight?"취침 시간":block.optString("theme")+" · "+block.optString("title");
                settings.edit().putString("active_description",block.optString("description","")).putString("active_title",block.optString("title")).putString("active_theme",block.optString("theme","")).putLong("active_finish",finish).putLong("session_end",session==null?0:endAt).apply();
                publish("집중 중: "+title,Math.min(endAt,leaseAt));
                // A single current-schedule notification is maintained by ReminderService.
            });
        });
    }
    // Explicit per-event opt-in overrides the legacy selected theme; explicit OFF stays OFF.
    static boolean eligible(JSONObject block,String theme){
        if(block==null||block.optBoolean("all_day")||"timetable".equals(block.optString("source")))return false;
        if(!block.isNull("lock"))return block.optBoolean("lock");
        String t=block.optString("theme");return theme.equals(t)||t.startsWith(theme+" / ");
    }
    void close(){
        closed=true;main.removeCallbacks(loop);worker.shutdownNow();settings.edit().remove("last_poll_elapsed").remove("monitor_heartbeat").putString("poll_detail","수신 서비스 중지").apply();clear("수신 서비스 중지 · 집중 모드 해제",false);overlay.reset("수신 서비스 중지");
        context.getSystemService(NotificationManager.class).cancel(41);
    }
}
