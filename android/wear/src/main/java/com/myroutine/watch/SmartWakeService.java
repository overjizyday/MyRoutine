package com.myroutine.watch;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.*;
import android.os.*;

public class SmartWakeService extends Service implements SensorEventListener {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SensorManager sensors;private PowerManager.WakeLock lock;
    private long due;
    private int samples,moving,hrCount,baselineCount,consecutive;
    private double hrTotal,baselineTotal;
    private float[] last;
    private final Runnable evaluate=new Runnable(){public void run(){
        long now=System.currentTimeMillis();
        if(!WatchRules.earlyWindow(now,due)||due!=WatchAlarms.prefs(SmartWakeService.this).getLong("next_wake",0)){stopSelf();return;}
        double mean=hrCount>0?hrTotal/hrCount:Double.NaN;
        if(baselineCount<3){if(hrCount>=2){baselineTotal+=mean;baselineCount++;}consecutive=0;}
        else{boolean possible=WatchRules.candidate(samples,moving,hrCount,mean,baselineTotal/baselineCount);consecutive=possible?consecutive+1:0;}
        samples=moving=hrCount=0;hrTotal=0;
        if(consecutive>=2){WatchAlarms.ring(SmartWakeService.this,due,true);stopSelf();return;}
        handler.postDelayed(this,60000);
    }};
    @Override public IBinder onBind(Intent i){return null;}
    @SuppressLint("MissingPermission") @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null){stopSelf();return START_NOT_STICKY;}
        long target=i.getLongExtra("due",0);
        if(due==target&&sensors!=null)return START_NOT_STICKY;
        WatchAlarms.channels(this);
        try{
            Notification n=new Notification.Builder(this,WatchAlarms.MONITOR_CHANNEL).setSmallIcon(com.myroutine.watch.R.drawable.ic_watch).setContentTitle("스마트 기상 분석 중").setContentText("목표 "+WatchAlarms.format(target)).setContentIntent(WatchAlarms.open(this)).setOngoing(true).build();
            if(Build.VERSION.SDK_INT>=34)startForeground(53,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);else startForeground(53,n);
            if(!WatchRules.earlyWindow(System.currentTimeMillis(),target)||!WatchAlarms.sensors(this)||target!=WatchAlarms.prefs(this).getLong("next_wake",0))throw new IllegalStateException();
            due=target;sensors=getSystemService(SensorManager.class);Sensor motion=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),hr=sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            if(motion==null||hr==null||!sensors.registerListener(this,motion,SensorManager.SENSOR_DELAY_NORMAL)||!sensors.registerListener(this,hr,SensorManager.SENSOR_DELAY_NORMAL))throw new IllegalStateException();
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MyRoutine:SmartWake");lock.acquire(Math.max(1000,Math.min(WatchRules.WINDOW+10000,due-System.currentTimeMillis()+10000)));
            WatchAlarms.prefs(this).edit().putString("status","기상 직전 움직임·심박 추정 중").apply();handler.postDelayed(evaluate,60000);
        }catch(RuntimeException e){WatchAlarms.prefs(this).edit().putString("status","센서 사용 불가 · 목표 시각 알람 유지").apply();stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public void onSensorChanged(SensorEvent e){
        if(e.sensor.getType()==Sensor.TYPE_HEART_RATE){float v=e.values[0];if(e.accuracy>0&&Float.isFinite(v)&&v>=35&&v<=150){hrTotal+=v;hrCount++;}return;}
        if(e.values.length<3)return;
        if(last!=null){double dx=e.values[0]-last[0],dy=e.values[1]-last[1],dz=e.values[2]-last[2];samples++;if(dx*dx+dy*dy+dz*dz>0.2025)moving++;}
        last=new float[]{e.values[0],e.values[1],e.values[2]};
    }
    @Override public void onAccuracyChanged(Sensor s,int accuracy){}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);if(sensors!=null)sensors.unregisterListener(this);if(lock!=null&&lock.isHeld())lock.release();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
