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
    private int samples,moving,hrCount;
    private double hrTotal;
    private float[] last;private long motionAt;private double hrMin=Double.POSITIVE_INFINITY,hrMax=Double.NEGATIVE_INFINITY;private final SleepState state=new SleepState();
    private boolean finished;
    private int mode=-1,minutes;
    private long previousElapsed,previousUptime,previousWall;
    private Sensor motionSensor,heartSensor;
    private int batteryLevel(){Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(b==null)return -1;int raw=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,0);return raw>=0&&scale>0?raw*100/scale:-1;}
    private boolean charging(){Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));return b!=null&&b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;}
    private void batteryRecord(int level,String reason){if(level>=0)SleepLog.event(this,due,"sensor","battery "+level+"% | "+reason);}
    private boolean configure(int next){
        if(next==mode)return true;
        sensors.unregisterListener(this);last=null;motionAt=0;
        int period=next==3?200000:next==2?400000:750000;
        if(!sensors.registerListener(this,motionSensor,period)||!sensors.registerListener(this,heartSensor,SensorManager.SENSOR_DELAY_NORMAL))return false;
        mode=next;return true;
    }
    private final Runnable evaluate=new Runnable(){public void run(){
        long now=System.currentTimeMillis();
        if(!WatchAlarms.measuring(SmartWakeService.this,now,due)||due!=WatchAlarms.prefs(SmartWakeService.this).getLong("next_wake",0)){stopSelf();return;}
        long elapsed=SystemClock.elapsedRealtime(),uptime=SystemClock.uptimeMillis();
        long elapsedGap=elapsed-previousElapsed,uptimeGap=uptime-previousUptime,wallGap=now-previousWall;
        previousElapsed=elapsed;previousUptime=uptime;previousWall=now;
        int level=batteryLevel();minutes++;
        if(minutes%10==0)batteryRecord(level,"periodic");
        int next=WatchRules.batteryMode(level,charging(),WatchRules.earlyWindow(now,due));
        if(next==0){batteryRecord(level,"low battery stop");finished=true;SleepLog.event(SmartWakeService.this,due,"stop","저전력 보호 · 센서 종료 · 정시 알람 유지");stopSelf();return;}
        double mean=hrCount>0?hrTotal/hrCount:Double.NaN;
        long previousOnset=state.onset;
        state.update(now,samples,moving,hrCount,mean,hrCount>0?hrMax-hrMin:Double.NaN,WatchRules.earlyWindow(now,due));
        if(previousOnset==0&&state.onset>0)SleepLog.event(SmartWakeService.this,due,"onset","estimated onset "+state.onset);
        SleepLog.add(SmartWakeService.this,due,new SleepLog.Entry(now,"minute",state.stage,samples,moving,hrCount,mean,state.baseline,state.streak(),state.reason+" | v3 quality "+state.confidence+" | min "+hrMin+" max "+hrMax+" | elapsed_ms "+elapsedGap+" uptime_ms "+uptimeGap+" wall_ms "+wallGap+" lock "+(lock!=null&&lock.isHeld())+" mode "+mode));
        samples=moving=hrCount=0;hrTotal=0;hrMin=Double.POSITIVE_INFINITY;hrMax=Double.NEGATIVE_INFINITY;
        if(state.ring()){finished=true;WatchAlarms.ring(SmartWakeService.this,due,true);stopSelf();return;}
        if(next!=mode){if(!configure(next)){SleepLog.event(SmartWakeService.this,due,"error","센서 모드 변경 실패");stopSelf();return;}batteryRecord(level,"mode "+mode);}
        handler.postDelayed(this,60000);
    }};
    @Override public IBinder onBind(Intent i){return null;}
    @SuppressLint("MissingPermission") @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null){stopSelf();return START_NOT_STICKY;}
        long target=i.getLongExtra("due",0);
        if(due==target&&sensors!=null)return START_NOT_STICKY;
        if(due!=0){stopSelf();return START_NOT_STICKY;}
        if(!WatchAlarms.measuring(this,System.currentTimeMillis(),target)||target!=WatchAlarms.prefs(this).getLong("next_wake",0)){stopSelf();return START_NOT_STICKY;}
        due=target;SleepLog.begin(this,due,"수면 측정 시작 · v3");
        SleepLog.Snapshot saved=SleepLog.read(this);for(SleepLog.Entry e:saved.rows)if("minute".equals(e.kind)&&Double.isFinite(e.baseline)&&!"pre_sleep".equals(e.stage)){if(state.onset==0){state.onset=e.at;state.anchor=e.baseline;}state.baseline=e.baseline;state.last=e.at;if("light".equals(e.stage)||"deep".equals(e.stage))state.slept++;state.awake=true;}
        WatchAlarms.channels(this);
        try{
            Notification n=new Notification.Builder(this,WatchAlarms.MONITOR_CHANNEL).setSmallIcon(com.myroutine.watch.R.drawable.ic_watch).setContentTitle("스마트 기상 분석 중").setContentText("목표 "+WatchAlarms.format(target)).setContentIntent(WatchAlarms.open(this)).setOngoing(true).build();
            if(Build.VERSION.SDK_INT>=34)startForeground(53,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);else startForeground(53,n);
            if(!WatchAlarms.sensors(this))throw new SecurityException("심박 권한 부족");
            sensors=getSystemService(SensorManager.class);motionSensor=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);heartSensor=sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            int level=batteryLevel();batteryRecord(level,"start");
            int initial=WatchRules.batteryMode(level,charging(),WatchRules.earlyWindow(System.currentTimeMillis(),due));
            if(initial==0){finished=true;SleepLog.event(this,due,"stop","저전력 보호 · 정시 알람 유지");stopSelf();return START_NOT_STICKY;}
            if(motionSensor==null||heartSensor==null||!configure(initial))throw new IllegalStateException("센서 등록 실패");
            batteryRecord(level,"mode "+mode);
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MyRoutine:SmartWake");lock.acquire(Math.max(1000,Math.min(86400000L+10000,due-System.currentTimeMillis()+10000)));
            SleepLog.event(this,due,"sensor","움직임·심박 센서 등록 성공");
            WatchAlarms.prefs(this).edit().putString("status","수면 일정 센서 추정 중").apply();previousElapsed=SystemClock.elapsedRealtime();previousUptime=SystemClock.uptimeMillis();previousWall=System.currentTimeMillis();handler.postDelayed(evaluate,60000);
        }catch(RuntimeException e){finished=true;SleepLog.event(this,due,"error","센서 시작 실패 · "+e.getClass().getSimpleName());WatchAlarms.prefs(this).edit().putString("status","센서 사용 불가 · 목표 시각 알람 유지").apply();stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public void onSensorChanged(SensorEvent e){
        if(e.sensor.getType()==Sensor.TYPE_HEART_RATE){float v=e.values[0];if(e.accuracy>0&&Float.isFinite(v)&&v>=35&&v<=150){hrTotal+=v;hrCount++;hrMin=Math.min(hrMin,v);hrMax=Math.max(hrMax,v);}return;}
        if(e.values.length<3)return;
        if(motionAt>0&&e.timestamp-motionAt<150000000L)return;
        if(last!=null&&e.timestamp-motionAt<2000000000L){double dx=e.values[0]-last[0],dy=e.values[1]-last[1],dz=e.values[2]-last[2];samples++;if(dx*dx+dy*dy+dz*dz>0.2025)moving++;}
        motionAt=e.timestamp;last=new float[]{e.values[0],e.values[1],e.values[2]};
    }
    @Override public void onAccuracyChanged(Sensor s,int accuracy){}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);if(sensors!=null)sensors.unregisterListener(this);if(lock!=null&&lock.isHeld())lock.release();if(due>0)batteryRecord(batteryLevel(),"end");if(!finished&&due>0)SleepLog.event(this,due,"stop",System.currentTimeMillis()>=due?"목표 시각 도달 · 측정 종료":"측정 중단 · 일정 변경 또는 서비스 종료");SleepTransfer.publish(this);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
}
