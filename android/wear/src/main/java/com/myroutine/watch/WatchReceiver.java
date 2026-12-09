package com.myroutine.watch;
import android.content.*;
public class WatchReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        String action=i.getAction();long due=i.getLongExtra("due",0);
        if(WatchAlarms.BATTERY.equals(action)){WatchAlarms.batteryAlert(c,due);return;}
        if(WatchAlarms.WAKE.equals(action)){WatchAlarms.ring(c,due,false);return;}
        if(WatchAlarms.DISMISS.equals(action)){c.getSystemService(android.app.NotificationManager.class).cancel(52);return;}
        if(WatchAlarms.START.equals(action)){
            if(WatchAlarms.prefs(c).getBoolean("smart",false)&&due==WatchAlarms.prefs(c).getLong("next_wake",0)&&WatchRules.earlyWindow(System.currentTimeMillis(),due)&&WatchAlarms.sensors(c)&&WatchAlarms.notifications(c))try{c.startForegroundService(new Intent(c,SmartWakeService.class).putExtra("due",due));}catch(RuntimeException e){WatchAlarms.prefs(c).edit().putString("status","센서 시작 실패 · 목표 시각 알람 유지").apply();}
            return;
        }
        WatchAlarms.restore(c);
    }
}
