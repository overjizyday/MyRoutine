package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** User-enabled sleep-end alarm. One next occurrence is cached on this phone. */
final class ScheduleWake {
    static final String FIRE="com.myroutine.app.SCHEDULE_WAKE_FIRE", EARLY="com.myroutine.app.SCHEDULE_WAKE_EARLY";
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final AtomicBoolean fetching=new AtomicBoolean();
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final long GRACE=120000L;
    static boolean enabled(Context c){return WakeAlarm.prefs(c).getBoolean("schedule_linked",false);}
    private static PendingIntent intent(Context c,long due,int flags){
        return PendingIntent.getBroadcast(c,171,new Intent(c,WakeReceiver.class).setAction(FIRE).putExtra("due",due),flags|PendingIntent.FLAG_IMMUTABLE);
    }
    private static PendingIntent earlyIntent(Context c,long due,long actual,long revision,int flags){
        return PendingIntent.getBroadcast(c,173,new Intent(c,WakeReceiver.class).setAction(EARLY).putExtra("due",due).putExtra("actual",actual).putExtra("revision",revision),flags|PendingIntent.FLAG_IMMUTABLE);
    }
    private static void cancelEarly(Context c){PendingIntent pi=earlyIntent(c,0,0,0,PendingIntent.FLAG_NO_CREATE);if(pi!=null){c.getSystemService(AlarmManager.class).cancel(pi);pi.cancel();}}
    private static void cancel(Context c){
        cancelEarly(c);
        PendingIntent pi=intent(c,0,PendingIntent.FLAG_NO_CREATE);
        if(pi!=null){c.getSystemService(AlarmManager.class).cancel(pi);pi.cancel();}
        WakeAlarm.prefs(c).edit().putLong("linked_next",0).apply();
    }
    static void setEnabled(Context c,boolean on){
        SharedPreferences p=WakeAlarm.prefs(c);
        // Do not silently resume an old manual alarm on disabling this mode.
        if(on)WakeAlarm.disable(c);
        cancel(c);
        p.edit().putBoolean("schedule_linked",on).putLong("linked_revision",p.getLong("linked_revision",0)+1)
            .putLong("linked_cached",0).putLong("linked_sync",0).remove("linked_identity")
            .putString("linked_status",on?"일정 확인 대기":"일정 연동 꺼짐").apply();
        WatchLink.publish(c,new long[0]);
        if(on)refresh(c);
    }
    static void clearIdentity(Context c){
        SharedPreferences p=WakeAlarm.prefs(c);
        cancel(c);p.edit().putLong("linked_revision",p.getLong("linked_revision",0)+1).putLong("linked_cached",0).putLong("linked_sync",0)
            .remove("linked_identity").putString("linked_status","서버 연결 변경 · 다시 확인 필요").apply();
        WatchLink.publish(c,new long[0]);
    }
    private static boolean sameIdentity(Context c){
        SharedPreferences cfg=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        return !cfg.getString("address","").isEmpty()&&!cfg.getString("token","").isEmpty()&&
            DeadlineCache.identity(c).equals(WakeAlarm.prefs(c).getString("linked_identity",""));
    }
    static void requestEarly(Context c,long due,long actual){
        SharedPreferences p=WakeAlarm.prefs(c);long now=System.currentTimeMillis();
        if(!enabled(c)||!sameIdentity(c)||!WakeAlarm.exact(c)||!WakeAlarm.notifications(c)||!SmartWakeGate.accept(now,due,actual,p.getLong("linked_next",0),p.getLong("linked_played",0)))return;
        try{
            // An exact user-requested alarm may start playback even while the phone sleeps.
            PendingIntent open=PendingIntent.getActivity(c,172,new Intent(c,WakeActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            c.getSystemService(AlarmManager.class).setAlarmClock(new AlarmManager.AlarmClockInfo(now+500,open),earlyIntent(c,due,actual,p.getLong("linked_revision",0),PendingIntent.FLAG_UPDATE_CURRENT));
            p.edit().putString("play_status","워치 스마트 기상 신호 · 음악 시작 대기").apply();
        }catch(RuntimeException e){p.edit().putString("play_status","워치 조기 알람 실패 · 정시 알람 유지").apply();}
    }
    static void fireEarly(Context c,Intent i){
        SharedPreferences p=WakeAlarm.prefs(c);long due=i.getLongExtra("due",0),actual=i.getLongExtra("actual",0),now=System.currentTimeMillis();
        if(!enabled(c)||!sameIdentity(c)||i.getLongExtra("revision",-1)!=p.getLong("linked_revision",0)||!WakeAlarm.notifications(c)||!SmartWakeGate.accept(now,due,actual,p.getLong("linked_next",0),p.getLong("linked_played",0)))return;
        try{c.startForegroundService(new Intent(c,WakeSoundService.class).setAction("RING").putExtra("due",due).putExtra("smart_early",true));}
        catch(RuntimeException e){p.edit().putString("play_status","워치 조기 재생 실패 · 정시 알람 유지").apply();}
    }
    static boolean earlyStillValid(Context c,long due){SharedPreferences p=WakeAlarm.prefs(c);return enabled(c)&&sameIdentity(c)&&due>0&&due==p.getLong("linked_next",0)&&!SmartWakeGate.played(due,p.getLong("linked_played",0));}
    static void playbackStarted(Context c,long due){
        if(!earlyStillValid(c,due))return;
        SharedPreferences p=WakeAlarm.prefs(c);
        if(!p.edit().putLong("linked_played",due).putLong("linked_cached",0).putString("linked_status","워치 스마트 기상 음악 재생 · 정시 중복 생략").commit())return;
        cancel(c);refresh(c);
    }
    static void restore(Context c){
        if(!enabled(c)){cancel(c);return;}
        SharedPreferences p=WakeAlarm.prefs(c);
        if(!sameIdentity(c)){clearIdentity(c);return;}
        long due=p.getLong("linked_cached",0);
        if(due>System.currentTimeMillis()&&!SmartWakeGate.played(due,p.getLong("linked_played",0)))schedule(c,due,true);
        else{cancel(c);p.edit().putString("linked_status","다음 수면 일정 확인 대기").apply();}
    }
    private static void schedule(Context c,long due,boolean force){
        SharedPreferences p=WakeAlarm.prefs(c);long now=System.currentTimeMillis();
        if(!enabled(c)||!sameIdentity(c)||due<=now||SmartWakeGate.played(due,p.getLong("linked_played",0))){cancel(c);return;}
        if(!WakeAlarm.exact(c)||!WakeAlarm.notifications(c)){
            cancel(c);p.edit().putString("linked_status","정확한 알람 및 알림 권한 필요").apply();return;
        }
        if(!force&&p.getLong("linked_next",0)==due&&intent(c,due,PendingIntent.FLAG_NO_CREATE)!=null)return;
        cancel(c);
        try{
            if(!p.edit().putLong("linked_next",due).commit())throw new IllegalStateException("예약 저장 실패");
            PendingIntent open=PendingIntent.getActivity(c,172,new Intent(c,WakeActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            c.getSystemService(AlarmManager.class).setAlarmClock(new AlarmManager.AlarmClockInfo(due,open),intent(c,due,PendingIntent.FLAG_UPDATE_CURRENT));
            p.edit().putString("linked_status","수면 종료 알람 예약 완료").apply();
        }catch(RuntimeException e){cancel(c);p.edit().putString("linked_status","예약 실패 · "+e.getClass().getSimpleName()).apply();}
    }
    static void refresh(Context context){
        Context c=context.getApplicationContext();
        SleepSync.refresh(c);
        if(!enabled(c)||!fetching.compareAndSet(false,true))return;
        SharedPreferences p=WakeAlarm.prefs(c),cfg=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        String base=cfg.getString("address",""),token=cfg.getString("token",""),id=DeadlineCache.identity(c);
        long revision=p.getLong("linked_revision",0);
        worker.execute(()->{
            JSONObject result=null;String error="";
            try{result=Api.request(c,base,token,"/api/wake/next",null);}catch(Exception e){error=e.getClass().getSimpleName();}
            JSONObject out=result;String failure=error;
            main.post(()->{
                fetching.set(false);
                if(!enabled(c)||revision!=p.getLong("linked_revision",0)||!id.equals(DeadlineCache.identity(c)))return;
                if(out==null){p.edit().putString("linked_status","동기화 실패 · 기존 예약 유지 ("+failure+")").apply();return;}
                long now=System.currentTimeMillis(),server=out.optLong("server_time",0)*1000;
                JSONArray items=out.optJSONArray("items");
                if(items==null||server<=0||Math.abs(now-server)>120000){p.edit().putString("linked_status","서버 시간/응답 확인 필요 · 기존 예약 유지").apply();return;}
                long previous=p.getLong("linked_next",0),next=0,played=p.getLong("linked_played",0);
                boolean pending=false;java.util.TreeSet<Long> watchEnds=new java.util.TreeSet<>();java.util.TreeMap<Long,Long> watchStarts=new java.util.TreeMap<>();
                for(int i=0;i<items.length();i++){
                    JSONObject x=items.optJSONObject(i);if(x==null)continue;
                    long end=x.optLong("end",0),start=x.optLong("start",0);
                    if(start<0||end<=start||end>server/1000+8*86400)continue;
                    long due=end*1000;
                    if(due>=now-GRACE){watchEnds.add(due);watchStarts.put(due,start*1000);}
                    if(SmartWakeGate.played(due,played))continue;
                    if(due==previous&&now>=due&&now-due<=GRACE&&sameIdentity(c))pending=true;
                    if(due>now&&(next==0||due<next))next=due;
                }
                // A poll at the exact ringing boundary must not cancel the queued broadcast.
                long chosen=pending?previous:next;
                if(!p.edit().putLong("linked_cached",chosen).putLong("linked_sync",now).putString("linked_identity",id).commit())return;
                WatchLink.publish(c,watchEnds.stream().mapToLong(Long::longValue).toArray(),watchEnds.stream().mapToLong(x->watchStarts.get(x)).toArray());
                if(pending)return;
                if(next==0){cancel(c);p.edit().putString("linked_status","향후 7일에 수면 일정 없음").apply();}
                else schedule(c,next,false);
            });
        });
    }
    static void fire(Context c,Intent i){
        SharedPreferences p=WakeAlarm.prefs(c);
        long due=i.getLongExtra("due",0),now=System.currentTimeMillis();
        if(!enabled(c)||!sameIdentity(c)||due==0||due!=p.getLong("linked_next",0)||SmartWakeGate.played(due,p.getLong("linked_played",0)))return;
        if(!p.edit().putLong("linked_next",0).putLong("linked_cached",0).putString("linked_status","수면 종료 알람 처리 · 다음 일정 확인 대기").commit())return;
        if(now>=due-1000&&now-due<=GRACE&&WakeAlarm.notifications(c)){
            try{c.startForegroundService(new Intent(c,WakeSoundService.class).setAction("RING").putExtra("due",due));}
            catch(RuntimeException e){p.edit().putString("play_status","수면 종료 알람 재생 실패 · "+e.getClass().getSimpleName()).apply();}
        }else p.edit().putString("play_status","지난 알람 또는 알림 권한 미허용 · 건너뜀").apply();
        refresh(c);
    }
}
