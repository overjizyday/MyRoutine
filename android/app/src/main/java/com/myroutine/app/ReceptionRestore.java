package com.myroutine.app;

import android.content.*;

/** Restore the user-requested visible reception service, never override a manual stop. */
public class ReceptionRestore extends BroadcastReceiver {
    static void startIfRequested(Context c){
        SharedPreferences p=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        if(!p.getBoolean("reception_requested",false)||p.getString("address","").isEmpty()||p.getString("token","").isEmpty())return;
        try{c.startForegroundService(new Intent(c,ReminderService.class));}
        catch(RuntimeException e){p.edit().putString("status","자동 수신 복구 제한 · 앱을 열어 주세요 ("+e.getClass().getSimpleName()+")").apply();}
    }
    @Override public void onReceive(Context c,Intent i){
        String action=i.getAction();
        if(Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))startIfRequested(c);
    }
}
