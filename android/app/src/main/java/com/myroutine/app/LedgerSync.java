package com.myroutine.app;
import android.app.*;
import android.content.*;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

final class LedgerSync {
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static boolean busy;
    static SharedPreferences prefs(Context c){return c.getSharedPreferences(LedgerStore.PREFS,Context.MODE_PRIVATE);}
    static boolean enabled(Context c){return prefs(c).getBoolean("sync_enabled",false);}
    static boolean enable(Context c){
        SharedPreferences config=c.getSharedPreferences("config",Context.MODE_PRIVATE),p=prefs(c);
        if(config.getString("address","").isEmpty()||config.getString("token","").isEmpty())return false;
        String identity=DeadlineCache.identity(c),old=p.getString("sync_identity","");
        if(!old.isEmpty()&&!old.equals(identity))return false;
        String owner=p.getString("sync_owner","");if(owner.isEmpty())owner=UUID.randomUUID().toString();
        return p.edit().putBoolean("sync_enabled",true).putString("sync_identity",identity).putString("sync_owner",owner).remove("sync_ack").putString("sync_status","동기화 대기").commit();
    }
    static synchronized void request(Context context){
        Context c=context.getApplicationContext();if(busy||!enabled(c))return;busy=true;
        worker.execute(()->{try{sync(c);}finally{synchronized(LedgerSync.class){busy=false;}}});
    }
    private static void sync(Context c){
        SharedPreferences p=prefs(c),cfg=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        String identity=p.getString("sync_identity",""),base=cfg.getString("address",""),token=cfg.getString("token","");
        if(!identity.equals(DeadlineCache.identity(c))||base.isEmpty()||token.isEmpty()){p.edit().putString("sync_status","서버 변경 · 전송 중단").apply();return;}
        try{
            LedgerStore store=LedgerStore.get(c);
            if(store.revision()==p.getLong("sync_ack",-1))return;
            JSONObject payload=store.snapshot(p.getString("sync_owner",""));
            if(payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>8*1024*1024)throw new IllegalStateException();
            if(!enabled(c)||!identity.equals(DeadlineCache.identity(c)))return;
            JSONObject response=Api.request(c,base,token,"/api/ledger/upload",payload);
            if(!enabled(c)||!identity.equals(DeadlineCache.identity(c)))return;
            if(response.optBoolean("ok")&&response.optLong("revision")==payload.optLong("revision")){
                p.edit().putLong("sync_ack",payload.optLong("revision")).putString("sync_status","서버 사본 저장 완료").apply();
            }else p.edit().putString("sync_status","다른 기기 또는 이전 버전 사본 충돌 · 전송 중단").apply();
        }catch(Exception e){p.edit().putString("sync_status","동기화 실패 · 다시 시도 예정").apply();}
    }
    static void reminder(Context c){
        SharedPreferences p=prefs(c);
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        int pending=LedgerStore.get(c).pending();
        if(!p.getBoolean("review_reminder",false)||pending==0){nm.cancel(98);return;}
        ZonedDateTime now=ZonedDateTime.now(LedgerParser.KST);
        if(now.getHour()<22)return;
        String day=now.toLocalDate().toString();
        if(day.equals(p.getString("review_notified",""))||!nm.areNotificationsEnabled())return;
        NotificationChannel ch=new NotificationChannel("ledger-review","가계부 하루 마감",NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        if(nm.getNotificationChannel("ledger-review").getImportance()==NotificationManager.IMPORTANCE_NONE)return;
        PendingIntent open=PendingIntent.getActivity(c,98,new Intent(c,LedgerActivity.class).putExtra("review",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        nm.notify(98,new Notification.Builder(c,"ledger-review").setSmallIcon(R.drawable.ic_bell).setContentTitle("가계부 하루 마감").setContentText("분류가 필요한 거래를 확인하세요.").setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build());
        p.edit().putString("review_notified",day).apply();
    }
}
