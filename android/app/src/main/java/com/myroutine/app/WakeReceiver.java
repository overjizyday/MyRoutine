package com.myroutine.app;

import android.content.*;

public class WakeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent intent){
        String action=intent.getAction();
        if(ScheduleWake.EARLY.equals(action)){ScheduleWake.fireEarly(c,intent);return;}
        if(ScheduleWake.FIRE.equals(action)){ScheduleWake.fire(c,intent);return;}
        if(!WakeAlarm.FIRE.equals(action)){
            if(Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                    ||Intent.ACTION_TIME_CHANGED.equals(action)||Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                    ||"android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED".equals(action)){
                if(ScheduleWake.enabled(c))ScheduleWake.restore(c);
                else if(WakeAlarm.prefs(c).getBoolean("enabled",false))WakeAlarm.schedule(c);
            }
            return;
        }
        SharedPreferences p=WakeAlarm.prefs(c);
        long due=intent.getLongExtra("due",0),now=System.currentTimeMillis();
        if(ScheduleWake.enabled(c)||!p.getBoolean("enabled",false)||due==0||due!=p.getLong("next",0))return;
        // Consume once before starting audio, avoiding duplicated deliveries.
        if(!p.edit().putLong("next",0).commit())return;
        if(p.getInt("days",31)==0)WakeAlarm.disable(c);else WakeAlarm.schedule(c);
        if(now<due-1000||now-due>600000){p.edit().putString("play_status","지난 알람 건너뜀").apply();return;}
        if(!WakeAlarm.notifications(c)){p.edit().putString("play_status","알림 권한 없음 · 재생 안 함").apply();return;}
        try{c.startForegroundService(new Intent(c,WakeSoundService.class).setAction("RING").putExtra("due",due));}
        catch(RuntimeException e){p.edit().putString("play_status","재생 시작 실패: "+e.getClass().getSimpleName()).apply();}
    }
}
