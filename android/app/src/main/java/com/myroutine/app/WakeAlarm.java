package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.Build;
import java.time.ZoneId;

final class WakeAlarm {
    static final String PREFS="wake_alarm", FIRE="com.myroutine.app.WAKE_FIRE";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    static boolean exact(Context c){
        return Build.VERSION.SDK_INT<31||c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }
    static boolean notifications(Context c){return c.getSystemService(NotificationManager.class).areNotificationsEnabled();}
    private static PendingIntent fire(Context c,long due,int flags){
        return PendingIntent.getBroadcast(c,71,new Intent(c,WakeReceiver.class).setAction(FIRE).putExtra("due",due),
            flags|PendingIntent.FLAG_IMMUTABLE);
    }
    static void cancelPending(Context c){
        PendingIntent pi=fire(c,0,PendingIntent.FLAG_NO_CREATE);
        if(pi!=null){c.getSystemService(AlarmManager.class).cancel(pi);pi.cancel();}
    }
    static void disable(Context c){
        cancelPending(c);prefs(c).edit().putBoolean("enabled",false).putLong("next",0).putString("schedule_status","예약 꺼짐").commit();
    }
    static boolean schedule(Context c){
        SharedPreferences p=prefs(c);cancelPending(c);
        if(ScheduleWake.enabled(c)||!p.getBoolean("enabled",false))return false;
        if(!exact(c)){p.edit().putLong("next",0).putString("schedule_status","정확한 알람 권한 필요").commit();return false;}
        long now=System.currentTimeMillis();
        try{
            int days=p.getInt("days",31);
            long due=days==0?p.getLong("once_at",0):WakeTime.next(now,p.getInt("hour",7),p.getInt("minute",0),days,ZoneId.systemDefault());
            if(due<=now){disable(c);p.edit().putString("schedule_status","지난 일회성 예약 종료").apply();return false;}
            if(!p.edit().putLong("next",due).putString("schedule_status","예약 설정 중").commit())throw new IllegalStateException("저장 실패");
            PendingIntent open=PendingIntent.getActivity(c,72,new Intent(c,WakeActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            c.getSystemService(AlarmManager.class).setAlarmClock(new AlarmManager.AlarmClockInfo(due,open),fire(c,due,PendingIntent.FLAG_UPDATE_CURRENT));
            p.edit().putString("schedule_status","예약 완료").commit();return true;
        }catch(RuntimeException e){
            cancelPending(c);p.edit().putLong("next",0).putString("schedule_status","예약 실패: "+e.getClass().getSimpleName()).commit();return false;
        }
    }
}
