package com.myroutine.app;
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;
import java.util.*;
final class CommuteMonitor {
    static final String PREFS="commute",CHANNEL="routine-commute";
    static final int ID=96;
    private final Context context;
    private final SharedPreferences prefs,config;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final NotificationManager notifications;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private String occurrence="",zone="";
    private volatile String identity="";
    private boolean entered;
    private volatile long lastPost;
    private final Runnable expiry=new Runnable(){public void run(){if(closed)return;if(!enabled(context)||!permitted(context)||!identity.equals(DeadlineCache.identity(context))||(lastPost!=0&&SystemClock.elapsedRealtime()-lastPost>90000))notifications.cancel(ID);main.postDelayed(this,1000);}};
    CommuteMonitor(Context c){
        context=c;prefs=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);config=c.getSharedPreferences("config",Context.MODE_PRIVATE);notifications=c.getSystemService(NotificationManager.class);
        NotificationChannel ch=new NotificationChannel(CHANNEL,"실시간 통학 교통정보",NotificationManager.IMPORTANCE_LOW);ch.enableVibration(false);ch.setSound(null,null);notifications.createNotificationChannel(ch);notifications.cancel(ID);
    }
    static boolean enabled(Context c){return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("enabled",false);}
    static boolean permitted(Context c){return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED&&(Build.VERSION.SDK_INT<29||c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED);}
    static void disable(Context c){c.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean("enabled",false).putString("status","사용자 중지").apply();c.getSystemService(NotificationManager.class).cancel(ID);}
    void start(){state("통학 감시 시작 · 서버 확인 중");main.post(expiry);worker.scheduleAtFixedRate(this::poll,0,60,TimeUnit.SECONDS);}
    private void state(String s){if(!closed)prefs.edit().putString("status",s).apply();}
    private void cancel(String s){notifications.cancel(ID);lastPost=0;state(s);}
    private boolean live(){return !closed&&enabled(context)&&permitted(context)&&identity.equals(DeadlineCache.identity(context));}
    @SuppressLint("MissingPermission")
    private Location fix() throws InterruptedException {
        LocationManager manager=context.getSystemService(LocationManager.class);
        if(manager==null||!permitted(context))return null;
        ArrayBlockingQueue<Location> queue=new ArrayBlockingQueue<>(8);
        LocationListener listener=new LocationListener(){
            @Override public void onLocationChanged(Location l){if(valid(l))queue.offer(l);}
            @Override public void onProviderEnabled(String p){}
            @Override public void onProviderDisabled(String p){}
            @Override public void onStatusChanged(String p,int s,Bundle b){}
        };
        try{for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER}){
            try{if(!manager.isProviderEnabled(provider))continue;Location last=manager.getLastKnownLocation(provider);if(valid(last))queue.offer(last);manager.requestLocationUpdates(provider,0,0,listener,Looper.getMainLooper());}catch(RuntimeException ignored){}
        }return queue.poll(12,TimeUnit.SECONDS);}finally{try{manager.removeUpdates(listener);}catch(RuntimeException ignored){}}
    }
    private static boolean valid(Location l){if(l==null||!l.hasAccuracy()||l.getAccuracy()>100)return false;long age=SystemClock.elapsedRealtimeNanos()-l.getElapsedRealtimeNanos();return age>=0&&age<45000000000L;}
    private void poll(){
        try{
            if(closed||!enabled(context)||!permitted(context)){cancel("위치 권한 또는 통학 설정 꺼짐");return;}
            String id=DeadlineCache.identity(context);if(!id.equals(identity)){identity=id;occurrence="";zone="";entered=false;cancel("서버 확인 중");}
            String base=config.getString("address",""),token=config.getString("token","");
            JSONObject status=Api.request(context,base,token,"/api/commute/status",null);if(!live())return;
            JSONObject w=status.optJSONObject("active");
            if(w==null){occurrence="";zone="";entered=false;JSONObject next=status.optJSONObject("next_window");String message=!status.optBoolean("configured")?"서버 개인 설정 없음":next==null?"일치하는 통학 일정 없음 · 제목/시간 확인":"다음 조회 시작: "+java.time.Instant.ofEpochSecond(next.optLong("begin")).atZone(DeadlineDay.KST).format(java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm"));cancel(message);return;}
            String key=w.optString("occurrence");if(key.isEmpty()){cancel("일정 정보 오류");return;}
            String marker=identity+":"+key;
            if(!key.equals(occurrence)){occurrence=key;zone="";entered=marker.equals(prefs.getString("entered",""));cancel("통학 일정 확인 중");}
            if(marker.equals(prefs.getString("finished",""))){cancel("이 일정 조회 종료");return;}
            state("통학 일정 감지 · 위치 확인 중");Location loc=fix();if(!live())return;if(!valid(loc)){cancel("위치 확인 실패 · GPS 켜짐/정확도 확인");return;}
            float[] d=new float[1];Location.distanceBetween(loc.getLatitude(),loc.getLongitude(),w.getDouble("lat"),w.getDouble("lon"),d);
            JSONArray zones=w.getJSONArray("zones");String selected="";
            for(int i=0;i<zones.length();i++){JSONObject z=zones.getJSONObject(i);if(d[0]<z.getDouble("radius")){selected=z.getString("id");break;}}
            if(selected.isEmpty()){double outer=zones.getJSONObject(zones.length()-1).getDouble("radius");boolean definitelyOutside=d[0]-loc.getAccuracy()>=outer;if(entered&&definitelyOutside)prefs.edit().putString("finished",marker).apply();cancel(entered&&definitelyOutside?"범위 이탈 · 이 일정 조회 종료":definitelyOutside?"지정 범위 진입 대기":"경계 위치 확인 대기");return;}
            entered=true;prefs.edit().putString("entered",marker).apply();
            if(!selected.equals(zone)){zone=selected;cancel("교통정보 영역 변경");}
            state("지정 범위 확인 · 교통 API 조회 중");JSONObject data=Api.request(context,base,token,"/api/commute/query",new JSONObject().put("profile",w.getString("profile")).put("occurrence",key).put("zone",selected));
            if(!live())return;if(!data.optBoolean("active")){cancel("일정 종료 또는 변경");return;}
            show(w.optString("label","통학 교통정보"),data);
        }catch(InterruptedException e){Thread.currentThread().interrupt();cancel("위치 조회 중지");}catch(Exception e){String msg=e.getMessage();cancel("HTTP 404".equals(msg)?"서버 버전 확인 · 통학 API 없음":"교통정보 연결/설정 확인 필요 · "+e.getClass().getSimpleName());}
    }
    private void show(String title,JSONObject data){
        JSONArray rows=data.optJSONArray("rows"),errors=data.optJSONArray("errors");ArrayList<String> lines=new ArrayList<>();
        if(rows!=null)for(int i=0;i<rows.length()&&i<10;i++){JSONObject r=rows.optJSONObject(i);if(r==null)continue;String dest=r.optString("destination","");StringBuilder line=new StringBuilder(r.optString("route"));
            if(!dest.isEmpty())line.append(" ").append(dest).append("행");
            line.append(" · ").append(r.optString("stop")).append(" · ");
            if(!r.isNull("seconds"))line.append((r.optLong("seconds")+59)/60).append("분 ");
            if(!r.isNull("stops"))line.append(r.optInt("stops")).append("정거장 전");
            String current=r.optString("current_station","");if(!current.isEmpty())line.append(" · 현재 ").append(current);
            if("position".equals(r.optString("source")))line.append(" (위치 기준)");
            lines.add(line.toString());
        }
        if(lines.isEmpty())lines.add("현재 도착정보 없음");
        if(errors!=null&&errors.length()>0)lines.add("일부 API 조회 실패 · 설정/승인 확인");
        lines.add("출처: 서울시 TOPIS · 60초 갱신");
        PendingIntent open=PendingIntent.getActivity(context,96,new Intent(context,CommuteActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(context,97,new Intent(context,ReminderService.class).setAction("STOP_COMMUTE"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        if(!live())return;
        Notification n=new Notification.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_bell).setContentTitle(title).setContentText(lines.get(0)).setStyle(new Notification.BigTextStyle().bigText(String.join("\n",lines))).setOnlyAlertOnce(true).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setTimeoutAfter(90000).addAction(new Notification.Action.Builder(null,"통학 알림 끄기",stop).build()).build();
        if(!notifications.areNotificationsEnabled()||notifications.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE){cancel("통학 교통정보 알림 채널 차단 · 앱 알림 설정 확인");return;}
        notifications.notify(ID,n);lastPost=SystemClock.elapsedRealtime();state("교통정보 조회 중 · "+(rows==null?0:rows.length())+"건");if(!live())notifications.cancel(ID);
    }
    void close(){closed=true;main.removeCallbacks(expiry);worker.shutdownNow();notifications.cancel(ID);}
}
