package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ReminderService extends Service {
    static final String SERVICE="routine-service", ALERTS="routine-alerts";
    private FocusMonitor focus;
    private ScheduledExecutorService widgetWorker;
    private ScheduledExecutorService worker; private SharedPreferences config,seen; private volatile boolean running;
    static void channels(Context c){NotificationManager m=c.getSystemService(NotificationManager.class);m.createNotificationChannel(new NotificationChannel(SERVICE,"서버 연결 상태",NotificationManager.IMPORTANCE_LOW));NotificationChannel a=new NotificationChannel(ALERTS,"예약 알림",NotificationManager.IMPORTANCE_HIGH);a.enableVibration(true);m.createNotificationChannel(a);}
    @Override public void onCreate(){super.onCreate();channels(this);config=getSharedPreferences("config",MODE_PRIVATE);seen=getSharedPreferences("seen",MODE_PRIVATE);}
    private PendingIntent open(){return PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private Notification ongoing(String text){PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,ReminderService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);return new Notification.Builder(this,SERVICE).setSmallIcon(com.myroutine.app.R.drawable.ic_bell).setContentTitle("MyRoutine · 수신 중").setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open()).addAction(new Notification.Action.Builder(null,"중지",stop).build()).build();}
    @Override public int onStartCommand(Intent intent,int flags,int id){if(intent!=null&&"STOP_FOCUS".equals(intent.getAction())){if(focus!=null){focus.disable();return START_STICKY;}SharedPreferences fp=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);fp.edit().putBoolean("enabled",false).putLong("revision",fp.getLong("revision",0)+1).putLong("deadline",0).putLong("end_at",0).putString("status","집중 모드 꺼짐").apply();stopSelf();return START_NOT_STICKY;}
        if(intent!=null&&"STOP".equals(intent.getAction())){running=false;stopSelf();return START_NOT_STICKY;}
        startForeground(1,ongoing("서버 연결 확인 중"));if(worker==null){running=true;worker=Executors.newSingleThreadScheduledExecutor();worker.scheduleWithFixedDelay(this::poll,0,10,TimeUnit.SECONDS);focus=new FocusMonitor(this);focus.start();widgetWorker=Executors.newSingleThreadScheduledExecutor();widgetWorker.scheduleWithFixedDelay(this::syncWidget,0,5,TimeUnit.MINUTES);}return START_STICKY;}
    private void state(String s){if(!running)return;config.edit().putString("status",s).apply();getSystemService(NotificationManager.class).notify(1,ongoing(s));}
    private void syncWidget(){
        if(!running)return;
        try{
            if(!DeadlineCache.widgetsPresent(this))return;
            String base=config.getString("address",""),key=config.getString("token","");
            long requested=SystemClock.elapsedRealtime();
            JSONArray data=Api.request(this,base,key,"/api/deadlines",null).getJSONArray("deadlines");
            if(running)DeadlineCache.save(this,data,base,key,requested);
        }catch(Exception ignored){try{DeadlineWidget.renderAll(this);}catch(RuntimeException alsoIgnored){}}
    }
    private void poll(){if(!running)return;try{
        String base=config.getString("address",""), token=config.getString("token","");NotificationManager nm=getSystemService(NotificationManager.class);

        if((Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)||!nm.areNotificationsEnabled()||nm.getNotificationChannel(ALERTS).getImportance()==NotificationManager.IMPORTANCE_NONE){state("예약 알림 권한 차단됨");return;}
        JSONArray events=Api.request(this,base,token,"/api/pending",null).getJSONArray("events");
        for(int i=0;i<events.length()&&running;i++){JSONObject event=events.getJSONObject(i);String eid=event.getString("id");String key=base+"|"+eid;
            if(!seen.contains(key)){
                Notification n=new Notification.Builder(this,ALERTS).setSmallIcon(com.myroutine.app.R.drawable.ic_bell).setContentTitle(event.getString("title")).setContentText(event.getString("body")).setStyle(new Notification.BigTextStyle().bigText(event.getString("body"))).setWhen(event.getLong("due")*1000L).setShowWhen(true).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open()).build();
                nm.notify(eid,2,n);if(!seen.edit().putLong(key,System.currentTimeMillis()).commit())throw new IllegalStateException("수신 기록 저장 실패");
            }
            Api.request(this,base,token,"/api/ack",new JSONObject().put("id",eid));
        }
        long cutoff=System.currentTimeMillis()-7*86400000L;SharedPreferences.Editor edit=seen.edit();for(java.util.Map.Entry<String,?> e:seen.getAll().entrySet())if(e.getValue() instanceof Long&&(Long)e.getValue()<cutoff)edit.remove(e.getKey());edit.apply();
        state("연결 정상 · "+new SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new Date()));
    }catch(Exception e){state("연결/수신 실패 · "+e.getClass().getSimpleName()+" · "+(e.getMessage()==null?"":e.getMessage()));}}
    @Override public void onDestroy(){running=false;if(focus!=null){focus.close();focus=null;}if(worker!=null)worker.shutdownNow();if(widgetWorker!=null)widgetWorker.shutdownNow();config.edit().putString("status","수신 중지됨").apply();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    @Override public IBinder onBind(Intent i){return null;}
}
