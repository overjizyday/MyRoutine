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
    private final MinuteBuckets buckets=new MinuteBuckets();
    private float[] last;private long motionAt;private final SleepState state=new SleepState();
    private long originElapsed,originWall,lastBatteryElapsed;
    private boolean ready;
    private int lateEvents;
    private long lastEnd;
    private long eventMillis(SensorEvent e){return e.timestamp/1000000L;}
    private long wallFor(long elapsed){return originWall+elapsed-originElapsed;}
    private boolean finished;
    private int mode=-1;
    private long previousElapsed,previousUptime,previousWall;
    private Sensor motionSensor,heartSensor;
    private int batteryLevel(){Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(b==null)return -1;int raw=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,0);return raw>=0&&scale>0?raw*100/scale:-1;}
    private boolean charging(){Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));return b!=null&&b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;}
    private void batteryRecord(int level,String reason){if(level>=0)SleepLog.event(this,due,"sensor","battery "+level+"% | "+reason);}
    private boolean configure(int next){
        if(next==mode)return true;
        sensors.unregisterListener(this);last=null;motionAt=0;
        int period=next==3?200000:next==2?400000:750000;
        if(!sensors.registerListener(this,motionSensor,period,15000000,handler)||!sensors.registerListener(this,heartSensor,SensorManager.SENSOR_DELAY_NORMAL,15000000,handler))return false;
        mode=next;return true;
    }
    // Drain completed event-time buckets, leaving 30 seconds for delayed sensor delivery.
    // Never turn an empty interval into a valid sleep minute.
    private boolean drain(long through,long now,boolean allowWake){
        if(!ready)return false;
        long limit=Math.min(through,originElapsed+due-originWall);
        boolean ring=false;
        for(MinuteBuckets.Bucket q:buckets.drain(limit)){
            long at=wallFor(q.end);
            boolean recent=allowWake&&now-at>=0&&now-at<=120000&&WatchRules.earlyWindow(now,due)&&WatchRules.earlyWindow(at,due);
            double mean=q.hearts>0?q.total/q.hearts:Double.NaN;
            long before=state.onset;
            state.update(at,q.samples,q.moving,q.hearts,mean,q.hearts>0?q.max-q.min:Double.NaN,recent);
            if(before==0&&state.onset>0)SleepLog.event(this,due,"onset","estimated onset "+state.onset);
            String reason=state.reason+" | v4 bucket_ms 60000 | min "+q.min+" max "+q.max+" | mode "+mode;
            if(q.samples==0&&q.hearts==0)reason="missing sensor events | v4 bucket_ms 60000";
            SleepLog.add(this,due,new SleepLog.Entry(at,"minute",state.stage,q.samples,q.moving,q.hearts,mean,state.baseline,state.streak(),reason));
            lastEnd=q.end;
            ring=recent&&state.ring();
        }
        return ring;
    }
    private void tick(){
        long now=System.currentTimeMillis(),elapsed=SystemClock.elapsedRealtime(),uptime=SystemClock.uptimeMillis();
        if(!WatchAlarms.measuring(this,now,due)||due!=WatchAlarms.prefs(this).getLong("next_wake",0)){stopSelf();return;}
        long elapsedGap=elapsed-previousElapsed,uptimeGap=uptime-previousUptime;
        previousElapsed=elapsed;previousUptime=uptime;previousWall=now;
        int level=batteryLevel();
        if(elapsed-lastBatteryElapsed>=600000){
            batteryRecord(level,"periodic");
            SleepLog.event(this,due,"sensor","clock elapsed_ms "+elapsedGap+" uptime_ms "+uptimeGap+" lock "+(lock!=null&&lock.isHeld())+" late_events "+lateEvents);
            lastBatteryElapsed=elapsed;
        }
        int next=WatchRules.batteryMode(level,charging(),WatchRules.earlyWindow(now,due));
        if(drain(elapsed-30000,now,next!=0)){finished=true;WatchAlarms.ring(this,due,true);stopSelf();return;}
        if(next==0){batteryRecord(level,"low battery stop");finished=true;SleepLog.event(this,due,"stop","저전력 보호 · 센서 종료 · 정시 알람 유지");stopSelf();return;}
        if(next!=mode){if(!configure(next)){SleepLog.event(this,due,"error","센서 모드 변경 실패");stopSelf();return;}batteryRecord(level,"mode "+mode);}
    }
    private final Runnable evaluate=new Runnable(){public void run(){
        tick();if(!finished)handler.postDelayed(this,15000);
    }};
    @Override public IBinder onBind(Intent i){return null;}
    @SuppressLint("MissingPermission") @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null){stopSelf();return START_NOT_STICKY;}
        long target=i.getLongExtra("due",0);
        if(due==target&&sensors!=null)return START_NOT_STICKY;
        if(due!=0){stopSelf();return START_NOT_STICKY;}
        if(!WatchAlarms.measuring(this,System.currentTimeMillis(),target)||target!=WatchAlarms.prefs(this).getLong("next_wake",0)){stopSelf();return START_NOT_STICKY;}
        due=target;SleepLog.begin(this,due,"수면 측정 시작 · v4");
        SleepLog.Snapshot saved=SleepLog.read(this);for(SleepLog.Entry e:saved.rows)if("minute".equals(e.kind)&&Double.isFinite(e.baseline)&&!"pre_sleep".equals(e.stage)){if(state.onset==0){state.onset=e.at;state.anchor=e.baseline;}state.baseline=e.baseline;state.last=e.at;if("light".equals(e.stage)||"deep".equals(e.stage))state.slept++;state.awake=true;}
        WatchAlarms.channels(this);
        try{
            Notification n=new Notification.Builder(this,WatchAlarms.MONITOR_CHANNEL).setSmallIcon(com.myroutine.watch.R.drawable.ic_watch).setContentTitle("스마트 기상 분석 중").setContentText("목표 "+WatchAlarms.format(target)).setContentIntent(WatchAlarms.open(this)).setOngoing(true).build();
            if(Build.VERSION.SDK_INT>=34)startForeground(53,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);else startForeground(53,n);
            if(!WatchAlarms.sensors(this))throw new SecurityException("심박 권한 부족");
            sensors=getSystemService(SensorManager.class);motionSensor=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER,true);if(motionSensor==null)motionSensor=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            heartSensor=sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE,true);if(heartSensor==null)heartSensor=sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            originElapsed=SystemClock.elapsedRealtime();originWall=System.currentTimeMillis();
            buckets.start(originElapsed);lastEnd=originElapsed;lastBatteryElapsed=originElapsed;
            int level=batteryLevel();batteryRecord(level,"start");
            int initial=WatchRules.batteryMode(level,charging(),WatchRules.earlyWindow(System.currentTimeMillis(),due));
            if(initial==0){finished=true;SleepLog.event(this,due,"stop","저전력 보호 · 정시 알람 유지");stopSelf();return START_NOT_STICKY;}
            if(motionSensor==null||heartSensor==null||!configure(initial))throw new IllegalStateException("센서 등록 실패");
            batteryRecord(level,"mode "+mode);
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MyRoutine:SmartWake");lock.acquire(Math.max(1000,Math.min(86400000L+10000,due-System.currentTimeMillis()+10000)));
            ready=true;SleepLog.event(this,due,"sensor","v4 sensor registration motion_wakeup "+motionSensor.isWakeUpSensor()+" heart_wakeup "+heartSensor.isWakeUpSensor()+" batch_us 15000000");
            WatchAlarms.prefs(this).edit().putString("status","수면 일정 센서 추정 중").apply();previousElapsed=SystemClock.elapsedRealtime();previousUptime=SystemClock.uptimeMillis();previousWall=System.currentTimeMillis();handler.postDelayed(evaluate,15000);
        }catch(RuntimeException e){finished=true;SleepLog.event(this,due,"error","센서 시작 실패 · "+e.getClass().getSimpleName());WatchAlarms.prefs(this).edit().putString("status","센서 사용 불가 · 목표 시각 알람 유지").apply();stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public void onSensorChanged(SensorEvent e){
        if(!ready)return;
        long at=eventMillis(e);
        if(at<originElapsed||wallFor(at)>=due)return;
        MinuteBuckets.Bucket q=buckets.get(at);
        if(q==null){lateEvents++;return;}
        if(e.sensor.getType()==Sensor.TYPE_HEART_RATE){float v=e.values[0];if(e.accuracy>0&&Float.isFinite(v)&&v>=35&&v<=150)q.heart(v);}
        else if(e.values.length>=3){
            if(motionAt>0&&e.timestamp-motionAt<150000000L)return;
            if(last!=null&&e.timestamp-motionAt<2000000000L){double dx=e.values[0]-last[0],dy=e.values[1]-last[1],dz=e.values[2]-last[2];q.motion(dx*dx+dy*dy+dz*dz>0.2025);}
            motionAt=e.timestamp;last=new float[]{e.values[0],e.values[1],e.values[2]};
        }
        // Sensor callbacks can resume before the periodic Handler when the device wakes.
        // Keep draining on the Handler so a burst of batched events is processed together.
        if(at-lastEnd>=90000&&SystemClock.elapsedRealtime()-previousElapsed>=15000){
            handler.removeCallbacks(evaluate);handler.post(evaluate);
        }
    }
    @Override public void onAccuracyChanged(Sensor s,int accuracy){}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);if(ready){drain(SystemClock.elapsedRealtime(),System.currentTimeMillis(),false);ready=false;}if(sensors!=null)sensors.unregisterListener(this);if(lock!=null&&lock.isHeld())lock.release();if(due>0)batteryRecord(batteryLevel(),"end");if(!finished&&due>0)SleepLog.event(this,due,"stop",System.currentTimeMillis()>=due?"목표 시각 도달 · 측정 종료":"측정 중단 · 일정 변경 또는 서비스 종료");SleepTransfer.publish(this);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
