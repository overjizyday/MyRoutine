package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.service.notification.Condition;
import android.service.notification.ZenPolicy;

/** Own DND rule, never touches global interruption filter or other rules. */
final class FocusDnd {
    private final Context context;
    private final SharedPreferences prefs;
    private String active="";
    private long lastAlarmLease;
    private boolean suppressed;
    private static final Uri CONDITION=Uri.parse("condition://com.myroutine.app/focus");
    FocusDnd(Context c){context=c;prefs=c.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE);clear();}
    static boolean supported(){return Build.VERSION.SDK_INT>=29;}
    static boolean granted(Context c){return supported()&&c.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();}
    private static PendingIntent expiry(Context c){
        return PendingIntent.getBroadcast(c,93,new Intent(c,DndExpiryReceiver.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private static void state(Context c,String id,boolean on){
        if(Build.VERSION.SDK_INT>=29)c.getSystemService(NotificationManager.class).setAutomaticZenRuleState(id,new Condition(CONDITION,"MyRoutine 집중 일정",on?Condition.STATE_TRUE:Condition.STATE_FALSE));
    }
    static void release(Context c){
        SharedPreferences p=c.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE);
        String id=p.getString("dnd_rule","");
        if(granted(c)&&!id.isEmpty())try{state(c,id,false);}catch(RuntimeException ignored){}
        c.getSystemService(AlarmManager.class).cancel(expiry(c));
        p.edit().putLong("dnd_lease",0).putString("dnd_status","대기 / 해제").apply();
    }
    void clear(){active="";lastAlarmLease=0;suppressed=false;release(context);}
    void update(String key,long lease){
        if(key.isEmpty()||!prefs.getBoolean("dnd_enabled",true)||!granted(context)||lease<=SystemClock.elapsedRealtime()){
            if(!active.isEmpty()||prefs.getLong("dnd_lease",0)!=0)clear();return;
        }
        if(Build.VERSION.SDK_INT<29)return;
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        try{
            String id=prefs.getString("dnd_rule","");
            if(!key.equals(active)){
                if(!active.isEmpty())clear();
                AutomaticZenRule old=id.isEmpty()?null:nm.getAutomaticZenRule(id);
                if(old==null){
                    ZenPolicy policy=new ZenPolicy.Builder().allowAlarms(true).allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE).allowRepeatCallers(true).allowMessages(ZenPolicy.PEOPLE_TYPE_STARRED).hideAllVisualEffects().build();
                    id=nm.addAutomaticZenRule(new AutomaticZenRule("MyRoutine 집중 일정",null,new ComponentName(context,FocusActivity.class),CONDITION,policy,NotificationManager.INTERRUPTION_FILTER_PRIORITY,true));
                    prefs.edit().putString("dnd_rule",id).commit();
                }else if(!old.isEnabled()){prefs.edit().putString("dnd_status","시스템에서 규칙 비활성화됨").apply();active=key;suppressed=true;return;}
                // Migrate existing rules once; preserve their other policy choices.
                if(!prefs.getString("dnd_visual_policy_rule","").equals(id)){
                    AutomaticZenRule rule=nm.getAutomaticZenRule(id);
                    if(rule==null)throw new IllegalStateException("Missing DND rule");
                    ZenPolicy existing=rule.getZenPolicy();
                    ZenPolicy.Builder builder=existing==null
                        ?new ZenPolicy.Builder().allowAlarms(true).allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE).allowRepeatCallers(true).allowMessages(ZenPolicy.PEOPLE_TYPE_STARRED)
                        :new ZenPolicy.Builder(existing);
                    rule.setZenPolicy(builder.hideAllVisualEffects().build());
                    if(!nm.updateAutomaticZenRule(id,rule))throw new IllegalStateException("DND policy update failed");
                    prefs.edit().putString("dnd_visual_policy_rule",id).commit();
                }
                state(context,id,true);active=key;
            }
            if(suppressed||lastAlarmLease==lease)return;
            // Do not repeatedly force true: manual override remains respected until next occurrence.
            prefs.edit().putLong("dnd_lease",lease).putString("dnd_status","집중 일정 연동 중 · 시스템에서 해제 가능").apply();
            AlarmManager am=context.getSystemService(AlarmManager.class);
            if(Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms())am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,lease+1000,expiry(context));
            else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,lease+1000,expiry(context));
            lastAlarmLease=lease;
        }catch(RuntimeException e){clear();prefs.edit().putString("dnd_status","방해금지 연동 실패 · "+e.getClass().getSimpleName()).apply();}
    }
}
