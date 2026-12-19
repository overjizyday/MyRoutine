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
        LedgerStore.get(c).owner();
        return p.edit().putBoolean("sync_enabled",true).putString("sync_identity",DeadlineCache.identity(c)).remove("sync_server_id").remove("sync_ack").remove("sync_poll").remove("sync_generation").putBoolean("sync_reconnect",false).putString("sync_status","양방향 동기화 대기").commit();
    }
    static boolean needsAuthorization(Context c){SharedPreferences p=prefs(c);return p.getBoolean("sync_reconnect",false)||!DeadlineCache.identity(c).equals(p.getString("sync_identity",""));}
    static void force(Context c){prefs(c).edit().remove("sync_poll").apply();request(c);}
    static synchronized void request(Context context){
        Context c=context.getApplicationContext();if(busy||!enabled(c))return;busy=true;
        worker.execute(()->{try{sync(c);}finally{synchronized(LedgerSync.class){busy=false;}}});
    }
    private static void sync(Context c){
        SharedPreferences p=prefs(c),cfg=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        String base=cfg.getString("address",""),token=cfg.getString("token",""),identity=DeadlineCache.fingerprint(base,token);
        if(base.isEmpty()||token.isEmpty()){p.edit().putString("sync_status","서버 주소·인증 확인 필요").apply();return;}
        try{
            LedgerStore store=LedgerStore.get(c);
            long now=System.currentTimeMillis();
            if(identity.equals(p.getString("sync_identity",""))&&store.revision()==p.getLong("sync_ack",-1)&&now>=p.getLong("sync_poll",0)&&now-p.getLong("sync_poll",0)<60000)return;
            JSONObject info=Api.request(c,base,token,"/api/ledger/sync-info",null);
            String sid=info.getString("server_id"),previous=p.getString("sync_server_id","");
            if(info.optInt("protocol")!=2||sid.isEmpty())throw new IllegalStateException("protocol");
            if(!enabled(c)||!identity.equals(DeadlineCache.identity(c)))return;
            boolean permitted=previous.isEmpty()?identity.equals(p.getString("sync_identity","")):previous.equals(sid);
            if(!permitted){p.edit().putBoolean("sync_reconnect",true).putString("sync_status","새 서버 확인 필요 · 지금 서버 동기화").apply();return;}
            if(sid.equals(previous)&&identity.equals(p.getString("sync_identity",""))&&store.revision()==p.getLong("sync_ack",-1)&&p.getLong("sync_generation",-1)==info.optLong("generation",-2)&&p.getLong("sync_poll",0)>0){p.edit().putLong("sync_poll",now).apply();return;}
            JSONObject payload=store.snapshot(store.owner()).put("server_id",sid);
            if(payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>8*1024*1024){p.edit().putString("sync_status","동기화 크기 한도 · 기록 유지").apply();return;}
            if(!enabled(c)||!identity.equals(DeadlineCache.identity(c)))return;
            JSONObject response=Api.request(c,base,token,"/api/ledger/sync",payload);
            if(!enabled(c)||!identity.equals(DeadlineCache.identity(c)))return;
            if(!sid.equals(response.optString("server_id")))throw new IllegalStateException("server");
            boolean applied=store.applyMerged(response,payload.getLong("revision"));
            int conflicts=response.optInt("conflicts");
            p.edit().putString("sync_server_id",sid).putString("sync_identity",identity).putBoolean("sync_reconnect",false)
                .putLong("sync_generation",response.optLong("generation",-1)).putLong("sync_ack",applied?store.revision():-1).putLong("sync_poll",applied?now:0)
                .putString("sync_status",applied?"자동 병합 완료 · "+response.getJSONArray("rows").length()+"건"+(conflicts>0?" · 충돌 기록 서버 보존 "+conflicts+"건":""):"동기화 중 새 기록 발생 · 다음 시도에서 병합").apply();
        }catch(Exception e){String msg=e.getMessage();p.edit().putString("sync_status","HTTP 404".equals(msg)?"서버 v0.13.30 이상 업데이트 필요":"동기화 실패 · 기록 유지, 다시 시도 예정").apply();}
    }
    static void paymentPrompt(Context c,long id){
        if(!prefs(c).getBoolean("payment_prompt",true))return;
        LedgerStore.Row row=LedgerStore.get(c).find(id);if(row==null||row.reviewed)return;
        NotificationManager nm=c.getSystemService(NotificationManager.class);if(!nm.areNotificationsEnabled())return;
        nm.createNotificationChannel(new NotificationChannel("ledger-payment","결제 분류",NotificationManager.IMPORTANCE_HIGH));
        if(nm.getNotificationChannel("ledger-payment").getImportance()==NotificationManager.IMPORTANCE_NONE)return;
        int code=10000+(int)(id%1000000000L);
        PendingIntent open=PendingIntent.getActivity(c,code,new Intent(c,LedgerActivity.class).setData(android.net.Uri.parse("myroutine://ledger/"+id)).putExtra("ledger_id",id).putExtra("ledger_uid",row.uid).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        nm.notify(code,new Notification.Builder(c,"ledger-payment").setSmallIcon(R.drawable.ic_bell).setContentTitle("새 거래 분류").setContentText("눌러 거래를 확인하고 분류하세요.").setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build());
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
