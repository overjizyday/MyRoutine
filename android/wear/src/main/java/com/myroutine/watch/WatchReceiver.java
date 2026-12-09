package com.myroutine.watch;
import android.content.*;
public class WatchReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        String action=i.getAction();long due=i.getLongExtra("due",0);
        if(WatchAlarms.BATTERY.equals(action)){WatchAlarms.batteryAlert(c,due);return;}
        if(WatchAlarms.WAKE.equals(action)){WatchAlarms.ring(c,due,false);return;}
        if(WatchAlarms.DISMISS.equals(action)){c.getSystemService(android.app.NotificationManager.class).cancel(52);return;}
        if(WatchAlarms.START.equals(action)){
            if(!WatchAlarms.prefs(c).getBoolean("smart",false)||due!=WatchAlarms.prefs(c).getLong("next_wake",0)||!WatchRules.measureWindow(System.currentTimeMillis(),due))return;
            SleepLog.begin(c,due,"측정 시작 예약 실행 · 이전 로그 교체");
            if(!WatchAlarms.sensors(c)||!WatchAlarms.notifications(c)){SleepLog.event(c,due,"error","심박 또는 알림 권한 부족 · 정시 알람 유지");return;}
            try{c.startForegroundService(new Intent(c,SmartWakeService.class).putExtra("due",due));}catch(RuntimeException e){SleepLog.event(c,due,"error","센서 서비스 시작 실패 · "+e.getClass().getSimpleName());WatchAlarms.prefs(c).edit().putString("status","센서 시작 실패 · 목표 시각 알람 유지").apply();}
            return;
        }
        WatchAlarms.restore(c);
    }
}
