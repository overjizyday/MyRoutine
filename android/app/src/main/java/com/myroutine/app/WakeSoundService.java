package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import java.io.File;

/** Finite alarm playback with explicit stop. Never changes the system volume. */
public class WakeSoundService extends Service {
    static final String CHANNEL="wake-alarm-playback";
    static final int NOTIFICATION=73;
    private final Handler main=new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private boolean playing,preview,fallback,ringing,watchReported,smartEarly;
    private long occurrenceDue;
    private final Runnable timeout=()->finish("재생 시간 종료");
    private final AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    static void channel(Context c){
        NotificationChannel channel=new NotificationChannel(CHANNEL,"기상 알람 재생",NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null,null);channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        c.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    private void status(String text){WakeAlarm.prefs(this).edit().putString("play_status",text).apply();}
    private Notification notice(){
        PendingIntent open=PendingIntent.getActivity(this,73,new Intent(this,WakeActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,74,new Intent(this,WakeSoundService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_bell).setContentTitle(preview?"MyRoutine · 알람 미리듣기":"MyRoutine · 기상 알람")
            .setContentText("알람을 종료하려면 아래 버튼을 누르세요.").setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setContentIntent(open)
            .addAction(new Notification.Action.Builder(null,"알람 종료",stop).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        String action=intent==null?"":intent.getAction();
        if("STOP".equals(action)){finish("사용자 종료");return START_NOT_STICKY;}
        if(!"RING".equals(action)&&!"PREVIEW".equals(action)){stopSelf();return START_NOT_STICKY;}
        if(ringing&&"PREVIEW".equals(action))return START_NOT_STICKY;
        boolean early=intent.getBooleanExtra("smart_early",false);long requested=intent.getLongExtra("due",0);
        if(early&&!ScheduleWake.earlyStillValid(this,requested)){if(!playing)stopSelf();return START_NOT_STICKY;}
        if(ringing&&"RING".equals(action)&&(early||!smartEarly||watchReported))return START_NOT_STICKY;
        release();preview="PREVIEW".equals(action);ringing=!preview;fallback=false;playing=true;watchReported=false;occurrenceDue=requested;smartEarly=early;
        channel(this);
        try{startForeground(NOTIFICATION,notice());}catch(RuntimeException e){finish("알림 시작 실패");return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(!WakeAlarm.notifications(this)||nm.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE){
            finish("알람 알림 권한 필요");return START_NOT_STICKY;
        }
        audio=getSystemService(AudioManager.class);
        if(audio==null||audio.getMode()!=AudioManager.MODE_NORMAL){finish("통화 중 · 알람 중단");return START_NOT_STICKY;}
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(change->{if(change<0)finish("오디오 우선권 변경 · 종료");},main).build();
        if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){finish("오디오 재생 권한 확인 필요");return START_NOT_STICKY;}
        main.postDelayed(timeout,preview?15000:300000);
        status(preview?"미리듣기 준비 중":"알람 준비 중");
        prepare(false);return START_NOT_STICKY;
    }
    private void prepare(boolean useDefault){
        if(!playing)return;
        dropPlayer();fallback=useDefault;
        MediaPlayer p=new MediaPlayer();player=p;
        try{
            p.setAudioAttributes(attrs);p.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
            File file=new File(getFilesDir(),"wake_audio");
            if(!useDefault&&WakeAlarm.prefs(this).getBoolean("custom_audio",false)&&file.isFile())p.setDataSource(file.getAbsolutePath());
            else {
                fallback=true;
                Uri uri=RingtoneManager.getActualDefaultRingtoneUri(this,RingtoneManager.TYPE_ALARM);
                if(uri==null)uri=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                p.setDataSource(this,uri);
            }
            p.setLooping(true);
            p.setOnPreparedListener(mp->{
                if(!playing||mp!=player)return;
                try{
                    if(smartEarly&&!watchReported&&!ScheduleWake.earlyStillValid(this,occurrenceDue)){finish("수면 일정 변경 · 조기 알람 취소");return;}
                    float volume=Math.max(10,Math.min(70,WakeAlarm.prefs(this).getInt("volume",40)))/100f;
                    mp.setVolume(volume,volume);mp.start();status(preview?"미리듣기 중":"기상 알람 재생 중");
                    if(!preview&&!watchReported&&occurrenceDue>0){watchReported=true;if(smartEarly)ScheduleWake.playbackStarted(this,occurrenceDue);WatchLink.wakeRang(this,occurrenceDue,System.currentTimeMillis());}
                }catch(RuntimeException e){failed(mp);}
            });
            p.setOnErrorListener((mp,w,x)->{failed(mp);return true;});
            p.prepareAsync();
        }catch(Exception e){failed(p);}
    }
    private void failed(MediaPlayer p){
        if(!playing||p!=player)return;
        if(!fallback)prepare(true);else finish("오디오 재생 실패 · 기본 알람도 확인 필요");
    }
    private void dropPlayer(){MediaPlayer old=player;player=null;if(old!=null)try{old.release();}catch(RuntimeException ignored){}}
    private void release(){
        playing=false;main.removeCallbacks(timeout);dropPlayer();
        if(audio!=null&&focus!=null)try{audio.abandonAudioFocusRequest(focus);}catch(RuntimeException ignored){}
        focus=null;
    }
    private void finish(String message){release();ringing=false;status(message);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onDestroy(){release();ringing=false;super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
