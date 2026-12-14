package com.myroutine.watch;
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.*;
import java.text.DateFormat;
import java.util.Date;

final class WatchAlarms {
    static final String BATTERY="watch.BATTERY", START="watch.START", WAKE="watch.WAKE", DISMISS="watch.DISMISS";
    static final String CHARGE_CHANNEL="watch-charge", WAKE_CHANNEL="watch-wake-vibration-v2", MONITOR_CHANNEL="watch-monitor";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("watch",Context.MODE_PRIVATE);}
    static boolean exact(Context c){return Build.VERSION.SDK_INT<31||c.getSystemService(AlarmManager.class).canScheduleExactAlarms();}
    static boolean notifications(Context c){return c.getSystemService(NotificationManager.class).areNotificationsEnabled()&&(Build.VERSION.SDK_INT<33||c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED);}
    static boolean sensors(Context c){return c.checkSelfPermission(Manifest.permission.BODY_SENSORS)==PackageManager.PERMISSION_GRANTED&&(Build.VERSION.SDK_INT<33||c.checkSelfPermission(Manifest.permission.BODY_SENSORS_BACKGROUND)==PackageManager.PERMISSION_GRANTED);}
    static void channels(Context c){
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        NotificationChannel ch=new NotificationChannel(CHARGE_CHANNEL,"워치 충전 알림",NotificationManager.IMPORTANCE_HIGH);ch.enableVibration(true);ch.setVibrationPattern(new long[]{0,300,200,300,200,500});ch.setSound(null,null);nm.createNotificationChannel(ch);
        NotificationChannel w=new NotificationChannel(WAKE_CHANNEL,"스마트 기상 진동",NotificationManager.IMPORTANCE_HIGH);w.enableVibration(true);w.setVibrationPattern(new long[]{0,700,300,700,300,700,300,700,300,700,300,700,300,700,300,700,300,700,300,700});w.setSound(null,new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());nm.createNotificationChannel(w);
        nm.createNotificationChannel(new NotificationChannel(MONITOR_CHANNEL,"스마트 기상 센서 확인",NotificationManager.IMPORTANCE_LOW));
    }
    static PendingIntent open(Context c){return PendingIntent.getActivity(c,40,new Intent(c,WatchActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private static PendingIntent alarm(Context c,String action,long due,int flags){return PendingIntent.getBroadcast(c,action.equals(BATTERY)?41:action.equals(START)?42:43,new Intent(c,WatchReceiver.class).setAction(action).putExtra("due",due),flags|PendingIntent.FLAG_IMMUTABLE);}
    private static void cancel(Context c,String action){PendingIntent pi=alarm(c,action,0,PendingIntent.FLAG_NO_CREATE);if(pi!=null){c.getSystemService(AlarmManager.class).cancel(pi);pi.cancel();}}
    static void cancelWake(Context c){cancel(c,START);cancel(c,WAKE);c.stopService(new Intent(c,SmartWakeService.class));prefs(c).edit().putLong("next_wake",0).apply();}
    static String format(long t){return t>0?DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(t)):"예약 없음";}
    // A wake occurrence is handled once, even if the phone backup rings later.
    static void afterWake(Context c,long occurrence,long ringAt){
        SharedPreferences p=prefs(c);long now=System.currentTimeMillis();
        if(!WatchRules.newWakeEvent(now,occurrence,ringAt,p.getLong("battery_wake_occurrence",0)))return;
        boolean enabled=p.getBoolean("battery",false);
        p.edit().putLong("battery_wake_occurrence",occurrence).putLong("battery_ring_at",enabled?ringAt:0).commit();
        batterySchedule(c);
    }
    @SuppressLint("ScheduleExactAlarm") static void batterySchedule(Context c){
        cancel(c,BATTERY);SharedPreferences p=prefs(c);long now=System.currentTimeMillis();
        long due=p.getBoolean("battery",false)?WatchRules.batteryDue(now,p.getLong("battery_ring_at",0)):0;
        // Do not reuse old versions' fixed 07:05 reservation or replay a stale check.
        if(due==0){p.edit().putLong("next_battery",0).remove("battery_ring_at").apply();return;}
        AlarmManager am=c.getSystemService(AlarmManager.class);
        long trigger=Math.max(now+250,due);
        try{
            p.edit().putLong("next_battery",due).commit();
            if(exact(c))am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,alarm(c,BATTERY,due,PendingIntent.FLAG_UPDATE_CURRENT));
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,alarm(c,BATTERY,due,PendingIntent.FLAG_UPDATE_CURRENT));
        }catch(RuntimeException e){p.edit().putLong("next_battery",0).putString("battery_status","충전 확인 예약 실패 · 권한 확인").apply();}
    }
    static long sleepStart(Context c,long due){for(String pair:prefs(c).getString("sleep_starts","").split(",")){String[] a=pair.split(":");try{if(a.length==2&&Long.parseLong(a[0])==due)return Long.parseLong(a[1]);}catch(NumberFormatException ignored){}}return due-WatchRules.MEASURE_WINDOW;}
    static boolean measuring(Context c,long now,long due){return due>0&&now>=sleepStart(c,due)&&now<due;}
    static long[] sleepEnds(SharedPreferences p){String raw=p.getString("sleep_ends","");if(raw.isEmpty())return new long[0];try{return java.util.Arrays.stream(raw.split(",")).mapToLong(Long::parseLong).toArray();}catch(NumberFormatException e){return new long[0];}}
    @SuppressLint("ScheduleExactAlarm") static void wakeSchedule(Context c){
        SharedPreferences p=prefs(c);long now=System.currentTimeMillis();
        if(!p.getBoolean("smart",false)||!exact(c)||!notifications(c)){cancelWake(c);p.edit().putString("status","스마트 기상 꺼짐 또는 알람/알림 권한 필요").apply();return;}
        long due=WatchRules.nextSleepEnd(now,p.getLong("last_fired",0),p.getLong("next_wake",0),sleepEnds(p));
        if(due==0){cancelWake(c);p.edit().putString("status",p.getLong("sleep_synced_at",0)==0?"휴대폰 수면 일정 동기화 대기":"예약된 다음 수면 일정 없음").apply();return;}
        long start=sleepStart(c,due);
        if(due==p.getLong("next_wake",0)&&start==p.getLong("scheduled_sleep_start",0))return;
        cancelWake(c);
        AlarmManager am=c.getSystemService(AlarmManager.class);
        try{
            p.edit().putLong("next_wake",due).putLong("scheduled_sleep_start",start).putString("status","기상 예약 · "+format(due)+" · 측정 "+format(start)).commit();
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(due,open(c)),alarm(c,WAKE,due,PendingIntent.FLAG_UPDATE_CURRENT));
            // Schedule the analysis start even without sensor permission so failures are recorded.
            try{am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,Math.max(now+500,start),alarm(c,START,due,PendingIntent.FLAG_UPDATE_CURRENT));}
            catch(RuntimeException e){p.edit().remove("scheduled_sleep_start").putString("status","측정 시작 예약 실패 · 정시 알람 유지").apply();}
        }catch(RuntimeException e){cancelWake(c);p.edit().putString("status","센서/알람 예약 확인 필요").apply();}
    }
    static void restore(Context c){prefs(c).edit().putLong("next_wake",0).apply();batterySchedule(c);wakeSchedule(c);}
    @SuppressLint("MissingPermission") static void batteryAlert(Context c,long due){
        SharedPreferences p=prefs(c);long now=System.currentTimeMillis();
        if(!p.getBoolean("battery",false)||due==0||due!=p.getLong("next_battery",0)||due!=p.getLong("battery_ring_at",0)+WatchRules.BATTERY_DELAY)return;
        if(now<due){batterySchedule(c);return;}
        if(!p.edit().putLong("next_battery",0).remove("battery_ring_at").commit())return;
        if(now-due>WatchRules.BATTERY_GRACE)return;
        Intent b=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level=-1;boolean charging=false;
        if(b!=null){int raw=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,0),s=b.getIntExtra(BatteryManager.EXTRA_STATUS,-1);if(raw>=0&&scale>0)level=raw*100/scale;charging=s==BatteryManager.BATTERY_STATUS_CHARGING||s==BatteryManager.BATTERY_STATUS_FULL||b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;}
        if(WatchRules.charge(level,charging)&&notifications(c)){channels(c);c.getSystemService(NotificationManager.class).notify(51,new Notification.Builder(c,CHARGE_CHANNEL).setSmallIcon(com.myroutine.watch.R.drawable.ic_watch).setContentTitle("워치를 충전하세요").setContentText("배터리 "+level+"% · 기상 알람 후 확인").setContentIntent(open(c)).setAutoCancel(true).build());}
        p.edit().putString("battery_status",level>=0?"최근 확인 "+level+"%"+(charging?" · 충전 중":""):"잔량 확인 실패").apply();
    }
    @SuppressLint("MissingPermission") static void ring(Context c,long due,boolean early){
        SharedPreferences p=prefs(c);long now=System.currentTimeMillis();
        if(!p.getBoolean("smart",false)||due!=p.getLong("next_wake",0)||due==p.getLong("last_fired",0)||!notifications(c))return;
        if(early&&!WatchRules.earlyWindow(now,due)||!early&&now<due-1000)return;
        if(!early&&now-due>120000){p.edit().putLong("last_fired",due).putLong("next_wake",0).apply();wakeSchedule(c);return;}
        SleepLog.begin(c,due,"측정 시작 기록 없음 · 정시 백업");
        SleepLog.event(c,due,"wake",early?"조기 기상 조건 충족 · 워치 진동 요청":"목표 시각 도달 · 조기 기상 미실행");
        SleepTransfer.publish(c);
        channels(c);PendingIntent dismiss=PendingIntent.getBroadcast(c,44,new Intent(c,WatchReceiver.class).setAction(DISMISS),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(NotificationManager.class).notify(52,new Notification.Builder(c,WAKE_CHANNEL).setSmallIcon(com.myroutine.watch.R.drawable.ic_watch).setContentTitle(early?"스마트 기상":"기상 시간").setContentText(early?"움직임·심박 변화 감지 · 수면 단계 추정":"목표 시각 도달").setCategory(Notification.CATEGORY_ALARM).setContentIntent(open(c)).addAction(new Notification.Action.Builder(null,"끄기",dismiss).build()).setAutoCancel(true).build());
        p.edit().putLong("last_fired",due).putLong("next_wake",0).putString("last_result",(early?"조기 기상 추정":"목표 시각 기상")+" · "+format(now)).commit();
        afterWake(c,due,now);
        if(early)PhoneWakeLink.send(c,due,now);
        cancel(c,START);cancel(c,WAKE);c.stopService(new Intent(c,SmartWakeService.class));wakeSchedule(c);
    }
}
