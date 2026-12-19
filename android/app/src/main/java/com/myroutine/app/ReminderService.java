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
    private FocusMonitor focus;private volatile JSONObject currentSchedule;private volatile long currentChecked;private volatile String currentIdentity="";private final Handler main=new Handler(Looper.getMainLooper());private final Runnable progressTick=new Runnable(){public void run(){if(!running)return;getSystemService(NotificationManager.class).notify(1,ongoing(config.getString("status","서버 연결 확인 중")));main.postDelayed(this,1000);}};
    private ScheduledExecutorService widgetWorker;
    private CommuteMonitor commute; private boolean locationForeground;
    private ScheduledExecutorService worker; private SharedPreferences config,seen; private volatile boolean running;
    static void channels(Context c){SportsActivity.channel(c);NotificationManager m=c.getSystemService(NotificationManager.class);m.createNotificationChannel(new NotificationChannel(SERVICE,"서버 연결 상태",NotificationManager.IMPORTANCE_LOW));NotificationChannel a=new NotificationChannel(ALERTS,"예약 알림",NotificationManager.IMPORTANCE_HIGH);a.enableVibration(true);m.createNotificationChannel(a);}
    @Override public void onCreate(){super.onCreate();channels(this);config=getSharedPreferences("config",MODE_PRIVATE);seen=getSharedPreferences("seen",MODE_PRIVATE);clearOldScheduleAlerts();}
    // Remove only old calendar-start cards and focus lifecycle notices, not alarm or independent reminders.
    private void clearOldScheduleAlerts(){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.cancel(41);
        for(android.service.notification.StatusBarNotification n:nm.getActiveNotifications()){
            if(n.getId()!=2||!ALERTS.equals(n.getNotification().getChannelId()))continue;
            Bundle extras=n.getNotification().extras;
            if(extras!=null&&ScheduleAlertPolicy.calendarStart("",String.valueOf(extras.getCharSequence(Notification.EXTRA_TEXT))))nm.cancel(n.getTag(),n.getId());
        }
    }
    private PendingIntent open(){return PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private Notification ongoing(String text){
        PendingIntent legacyStop=PendingIntent.getService(this,1,new Intent(this,ReminderService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_NO_CREATE);if(legacyStop!=null)legacyStop.cancel();
        Notification.Builder n=new Notification.Builder(this,SERVICE).setSmallIcon(R.drawable.ic_bell).setContentTitle("MyRoutine · 수신 중").setContentText(text.startsWith("연결 정상")?"진행 중인 일정 없음":text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open()).setVisibility(Notification.VISIBILITY_PRIVATE).setShowWhen(false);
        JSONObject snapshot=currentSchedule;long age=SystemClock.elapsedRealtime()-currentChecked;
        if(snapshot!=null&&age>=0&&age<25000&&currentIdentity.equals(DeadlineCache.identity(this))){
            long now=snapshot.optLong("server_time")+age/1000;JSONObject active=snapshot.optJSONObject("active");
            if(active!=null&&ScheduleAlertPolicy.active(active.optLong("start"),active.optLong("end"),now,age)){
                long start=active.optLong("start"),end=active.optLong("end");
                int progress=(int)Math.max(0,Math.min(1000,1000*(now-start)/Math.max(1,end-start)));
                String key=active.optString("completion_key");
                Intent complete=new Intent(this,MainActivity.class).setAction("COMPLETE_"+key).putExtra("complete_key",key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent action=PendingIntent.getActivity(this,43,complete,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                if(CalendarItemEditor.supports(active)&&!key.isEmpty()){
                    Intent edit=new Intent(this,MainActivity.class).setAction("EDIT_"+key).putExtra("edit_key",key).putExtra("edit_identity",currentIdentity).putExtra("calendar_day",snapshot.optString("day")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    PendingIntent editAction=PendingIntent.getActivity(this,44,edit,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                    n.addAction(new Notification.Action.Builder(null,"일정 수정",editAction).build());
                }
                n.setContentTitle(active.optString("title")).setContentText(((end-now+59)/60)+"분 남음 · "+(progress/10)+"%").setProgress(1000,progress,false).setSubText("MyRoutine · 진행 중").addAction(new Notification.Action.Builder(null,"일정 완료",action).build());
            }
        }
        return n.build();
    }
    private void foreground(){
        Notification n=ongoing("서버 연결 확인 중");locationForeground=false;
        if(Build.VERSION.SDK_INT>=29){int type=Build.VERSION.SDK_INT>=34?android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE:0;
            if(CommuteMonitor.enabled(this)&&CommuteMonitor.permitted(this))try{startForeground(1,n,type|android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);locationForeground=true;return;}catch(SecurityException ignored){}
            if(CommuteMonitor.enabled(this))getSharedPreferences(CommuteMonitor.PREFS,MODE_PRIVATE).edit().putString("status","위치 수신 서비스 시작 불가 · 통학 메뉴에서 다시 연결").apply();
            startForeground(1,n,type);
        }else{startForeground(1,n);locationForeground=CommuteMonitor.enabled(this)&&CommuteMonitor.permitted(this);}
    }
    static final String SHOW_FOCUS_HOME="SHOW_FOCUS_HOME";
    @Override public int onStartCommand(Intent intent,int flags,int id){if(intent!=null&&SHOW_FOCUS_HOME.equals(intent.getAction())){if(running&&focus!=null){focus.showFocusHome();return START_STICKY;}android.widget.Toast.makeText(this,"수신 서비스를 먼저 연결하세요.",android.widget.Toast.LENGTH_SHORT).show();stopSelf();return START_NOT_STICKY;}if(intent!=null&&"STOP_COMMUTE".equals(intent.getAction())){CommuteMonitor.disable(this);if(commute!=null){commute.close();commute=null;}if(!running){stopSelf();return START_NOT_STICKY;}foreground();return START_STICKY;}if(intent!=null&&"STOP_FOCUS".equals(intent.getAction())){if(focus!=null){focus.disable();return START_STICKY;}SharedPreferences fp=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);fp.edit().putBoolean("enabled",false).putLong("revision",fp.getLong("revision",0)+1).putLong("deadline",0).putLong("end_at",0).putString("status","집중 모드 꺼짐").apply();FocusDnd.release(this);stopSelf();return START_NOT_STICKY;}
        if(intent!=null&&"STOP".equals(intent.getAction())){if(running)return START_STICKY;if(!config.getBoolean("reception_requested",false)){stopSelf();return START_NOT_STICKY;}}
        if(intent==null&&!config.getBoolean("reception_requested",false)){stopSelf();return START_NOT_STICKY;}
        foreground();if(locationForeground&&commute==null){commute=new CommuteMonitor(this);commute.start();}else if(!locationForeground&&commute!=null){commute.close();commute=null;}
        config.edit().putBoolean("reception_requested",true).apply();if(worker==null){running=true;main.post(progressTick);worker=Executors.newSingleThreadScheduledExecutor();worker.scheduleWithFixedDelay(this::poll,0,10,TimeUnit.SECONDS);focus=new FocusMonitor(this);focus.start();widgetWorker=Executors.newSingleThreadScheduledExecutor();widgetWorker.scheduleWithFixedDelay(this::syncWidget,0,5,TimeUnit.MINUTES);}return START_STICKY;}
    private void state(String s){if(!running)return;config.edit().putString("status",s).apply();getSystemService(NotificationManager.class).notify(1,ongoing(s));}
    private void syncWidget(){
        if(!running)return;
        SettingsSync.request();
        LedgerSync.request(this);try{LedgerSync.reminder(this);}catch(RuntimeException ignored){}
        try{
            if(focusPlanReminderEnabled())checkPlanReminder();else getSystemService(NotificationManager.class).cancel(95);
            if(!DeadlineCache.widgetsPresent(this)&&!DeadlineLiveWallpaper.active())return;
            String base=config.getString("address",""),key=config.getString("token","");
            long requested=SystemClock.elapsedRealtime();
            JSONArray data=Api.request(this,base,key,"/api/dday",null).getJSONArray("items");
            if(running)DeadlineCache.save(this,data,base,key,requested);
        }catch(Exception ignored){try{DeadlineWidget.renderAll(this);}catch(RuntimeException alsoIgnored){}}
    }
    private boolean focusPlanReminderEnabled(){return getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE).getBoolean("plan_reminder",false);}
    private void checkPlanReminder(){
        try{
            String base=config.getString("address",""),key=config.getString("token","");
            JSONObject p=Api.request(this,base,key,"/api/plans",null);
            JSONObject tomorrow=p.optJSONObject("tomorrow");
            NotificationManager nm=getSystemService(NotificationManager.class);
            SharedPreferences fp=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
            if(!running||!focusPlanReminderEnabled()||!base.equals(config.getString("address",""))||!key.equals(config.getString("token","")))return;
            if(!p.optBoolean("needs_plan")||tomorrow==null){nm.cancel(95);return;}
            String day=tomorrow.optString("day");
            if(day.isEmpty()||day.equals(fp.getString("plan_reminded",""))||!nm.areNotificationsEnabled())return;
            NotificationChannel ch=new NotificationChannel("plan-silent","내일 계획 확인 (무음)",NotificationManager.IMPORTANCE_LOW);ch.setSound(null,null);ch.enableVibration(false);nm.createNotificationChannel(ch);
            if(nm.getNotificationChannel("plan-silent").getImportance()==NotificationManager.IMPORTANCE_NONE)return;
            PendingIntent open=PendingIntent.getActivity(this,95,new Intent(this,PlanActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(95,new Notification.Builder(this,"plan-silent").setSmallIcon(R.drawable.ic_bell).setContentTitle("내일 계획 확인").setContentText("내일 계획을 확정하거나 휴식일로 등록하세요.").setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build());
            fp.edit().putString("plan_reminded",day).apply();
        }catch(Exception ignored){}
    }
    private long lastWakePoll;
    private void poll(){if(!running)return;try{
        long elapsed=SystemClock.elapsedRealtime();if(ScheduleWake.enabled(this)&&(lastWakePoll==0||elapsed-lastWakePoll>=30000)){lastWakePoll=elapsed;ScheduleWake.refresh(this);}
        String base=config.getString("address",""), token=config.getString("token","");NotificationManager nm=getSystemService(NotificationManager.class);

        try{JSONObject latest=Api.request(this,base,token,"/api/current",null);if(base.equals(config.getString("address",""))&&token.equals(config.getString("token",""))){currentChecked=SystemClock.elapsedRealtime();currentIdentity=DeadlineCache.identity(this);currentSchedule=latest;}}catch(Exception e){currentSchedule=null;}
        if((Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)||!nm.areNotificationsEnabled() ){state("예약 알림 권한 차단됨");return;}
        JSONArray events=Api.request(this,base,token,"/api/pending",null).getJSONArray("events");
        for(int i=0;i<events.length()&&running;i++){JSONObject event=events.getJSONObject(i);String eid=event.getString("id");String key=base+"|"+eid;
            if(ScheduleAlertPolicy.calendarStart(event.optString("schedule_id"),event.optString("body"))){
                // Current schedule is already represented by notification 1. Never post a second, stale start card.
                nm.cancel(eid,2);Api.request(this,base,token,"/api/ack",new JSONObject().put("id",eid));continue;
            }
            boolean sports=event.optString("schedule_id").startsWith("sports:");
            String channel=sports?SportsActivity.CHANNEL:ALERTS;
            if(nm.getNotificationChannel(channel).getImportance()==NotificationManager.IMPORTANCE_NONE){Api.request(this,base,token,"/api/ack",new JSONObject().put("id",eid));continue;}
            PendingIntent destination=sports?PendingIntent.getActivity(this,87,new Intent(this,SportsActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT):open();
            if(!seen.contains(key)){
                Notification n=new Notification.Builder(this,channel).setSmallIcon(com.myroutine.app.R.drawable.ic_bell).setContentTitle(event.getString("title")).setContentText(event.getString("body")).setStyle(new Notification.BigTextStyle().bigText(event.getString("body"))).setWhen(event.getLong("due")*1000L).setShowWhen(true).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(destination).build();
                nm.notify(eid,2,n);if(!seen.edit().putLong(key,System.currentTimeMillis()).commit())throw new IllegalStateException("수신 기록 저장 실패");
            }
            Api.request(this,base,token,"/api/ack",new JSONObject().put("id",eid));
        }
        long cutoff=System.currentTimeMillis()-7*86400000L;SharedPreferences.Editor edit=seen.edit();for(java.util.Map.Entry<String,?> e:seen.getAll().entrySet())if(e.getValue() instanceof Long&&(Long)e.getValue()<cutoff)edit.remove(e.getKey());edit.apply();
        state("연결 정상 · "+new SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new Date()));
    }catch(Exception e){state("연결/수신 실패 · "+e.getClass().getSimpleName()+" · "+(e.getMessage()==null?"":e.getMessage()));}}
    @Override public void onDestroy(){running=false;if(commute!=null){commute.close();commute=null;}clearOldScheduleAlerts();main.removeCallbacks(progressTick);if(focus!=null){focus.close();focus=null;}if(worker!=null)worker.shutdownNow();if(widgetWorker!=null)widgetWorker.shutdownNow();config.edit().putString("status","수신 중지됨").apply();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    @Override public IBinder onBind(Intent i){return null;}
}
