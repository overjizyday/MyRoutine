package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.service.notification.*;
import java.util.concurrent.*;

/** User-opted-in listener. Other packages are discarded before accessing their contents. */
public class LedgerListener extends NotificationListenerService {
    static volatile boolean connected;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    static ComponentName component(Context c){return new ComponentName(c,LedgerListener.class);}
    static boolean granted(Context c){
        if(Build.VERSION.SDK_INT>=27)return c.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(component(c));
        String enabled=Settings.Secure.getString(c.getContentResolver(),"enabled_notification_listeners");
        if(enabled!=null)for(String item:enabled.split(":"))if(component(c).equals(ComponentName.unflattenFromString(item)))return true;
        return false;
    }
    @Override public void onListenerConnected(){super.onListenerConnected();connected=true;}
    @Override public void onListenerDisconnected(){connected=false;super.onListenerDisconnected();}
    private static String text(Bundle e,String key){CharSequence x=e.getCharSequence(key);return x==null?"":x.toString();}
    @Override public void onNotificationPosted(StatusBarNotification sbn){
        if(sbn==null)return;
        SharedPreferences p=getSharedPreferences(LedgerStore.PREFS,MODE_PRIVATE);
        if(!p.getBoolean("enabled",false)||!granted(this))return;
        String pkg=sbn.getPackageName();boolean sol=LedgerParser.SOURCE.equals(pkg);
        if(!sol&&!p.getStringSet("payment_packages",java.util.Collections.emptySet()).contains(pkg))return;
        Notification n=sbn.getNotification();
        if(n==null||n.extras==null||(n.flags&Notification.FLAG_GROUP_SUMMARY)!=0)return;
        Bundle extras=n.extras;
        String title=text(extras,Notification.EXTRA_TITLE);
        String body=text(extras,Notification.EXTRA_BIG_TEXT);
        if(body.isEmpty())body=text(extras,Notification.EXTRA_TEXT);
        LedgerParser.Entry entry=sol?LedgerParser.parse(pkg,title,body,sbn.getPostTime()):LedgerParser.parsePayment(title,body,sbn.getPostTime());
        if(entry==null&&sol){
            String basic=text(extras,Notification.EXTRA_TEXT);
            String sub=text(extras,Notification.EXTRA_SUB_TEXT);
            if(!sub.isEmpty())entry=LedgerParser.parse(sbn.getPackageName(),title,basic+"\n"+sub,sbn.getPostTime());
        }
        if(entry==null){
            if(title.startsWith("입금")||title.startsWith("출금"))p.edit().putString("last_status","입출금 알림 형식 불일치 · 기록하지 않음").apply();
            return;
        }
        LedgerParser.Entry accepted=entry;
        String key=sbn.getKey();
        if(key==null)return;
        try{worker.execute(()->{
            if(!p.getBoolean("enabled",false)||!granted(this)||(!sol&&!p.getStringSet("payment_packages",java.util.Collections.emptySet()).contains(pkg)))return;
            try{
                long id=LedgerStore.get(this).record(key,accepted,sol?"슈퍼SOL":"결제 알림");if(id>0){p.edit().putLong("last_recorded",System.currentTimeMillis()).putString("last_status","자동 기록 성공").apply();LedgerSync.request(this);LedgerSync.paymentPrompt(this,id);}
            }catch(Exception ignored){p.edit().putString("last_status","가계부 저장 실패").apply();}
        });}catch(RejectedExecutionException ignored){}
    }
    @Override public void onDestroy(){connected=false;worker.shutdownNow();super.onDestroy();}
}
