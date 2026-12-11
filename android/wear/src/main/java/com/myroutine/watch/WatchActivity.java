package com.myroutine.watch;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public class WatchActivity extends Activity {
    private SharedPreferences p;private TextView state;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();handler.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);p=WatchAlarms.prefs(this);WatchAlarms.channels(this);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(24*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(s.left,s.top,s.right,s.bottom);return i;});scroll.requestApplyInsets();}
        label(root,"MyRoutine Watch",19);state=label(root,"",13);
        Switch battery=new Switch(this);battery.setText("기상 후 충전 알림");battery.setChecked(p.getBoolean("battery",false));root.addView(battery);
        battery.setOnCheckedChangeListener((v,on)->{p.edit().putBoolean("battery",on).apply();WatchAlarms.batterySchedule(this);if(on)notificationPermission();render();});
        label(root,"기상 알람 5분 뒤 · 70% 이하 · 충전 중 제외",12);
        Switch smart=new Switch(this);smart.setText("스마트 기상 (실험)");smart.setChecked(p.getBoolean("smart",false));root.addView(smart);
        smart.setOnCheckedChangeListener((v,on)->{p.edit().putBoolean("smart",on).apply();if(on)notificationPermission();WatchAlarms.wakeSchedule(this);render();});
        button(root,"수면 일정 동기화",()->{WatchLinkService.refresh(this);toast("휴대폰의 최신 수면 일정 확인");});
        label(root,"휴대폰 수면 일정 종료 시각 기준 · 고정 기상 시간 없음",12);
        label(root,"수면 일정 시작부터 측정 · 마지막 30분만 조기 기상. 워치 진동과 휴대폰 음악 연동. 연결 실패 시 정시 알람 유지.",12);
        button(root,"마지막 수면 그래프 / 로그",()->startActivity(new Intent(this,SleepReportActivity.class)));
        button(root,"권한 설정",()->new AlertDialog.Builder(this).setTitle("권한").setItems(new String[]{"정확한 알람","알림","심박 센서","백그라운드 심박"},(d,w)->{
            if(w==0){if(Build.VERSION.SDK_INT>=31&&!WatchAlarms.exact(this))try{startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));}catch(RuntimeException e){toast("알람 권한 설정 확인");}}
            else if(w==1)notificationPermission();
            else if(w==2)requestPermissions(new String[]{Manifest.permission.BODY_SENSORS},81);
            else if(Build.VERSION.SDK_INT>=33){if(checkSelfPermission(Manifest.permission.BODY_SENSORS)!=PackageManager.PERMISSION_GRANTED)toast("심박 센서를 먼저 허용하세요");else requestPermissions(new String[]{Manifest.permission.BODY_SENSORS_BACKGROUND},82);}
        }).show());
        button(root,"진동 확인",()->{Vibrator vibrator=getSystemService(Vibrator.class);if(vibrator!=null&&vibrator.hasVibrator())vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0,300,200,500},-1));});
        render();
    }
    private TextView label(LinearLayout r,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,5,0,5);r.addView(t);return t;}
    private Button button(LinearLayout r,String s,Runnable f){Button b=new Button(this);b.setText(s);b.setOnClickListener(v->f.run());r.addView(b);return b;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private void notificationPermission(){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},80);}
    private void render(){
        state.setText("다음 충전 확인: "+(p.getLong("next_battery",0)>0?WatchAlarms.format(p.getLong("next_battery",0)):p.getBoolean("battery",false)?"기상 알람 대기":"꺼짐")+"\n"+p.getString("battery_status","잔량 확인 대기")+"\n다음 기상: "+WatchAlarms.format(p.getLong("next_wake",0))+"\n"+p.getString("last_result","")+"\n"+p.getString("phone_wake_status","휴대폰 기상 연동 대기")+"\n"+p.getString("status","수면 일정 동기화 대기")+"\n동기화: "+WatchAlarms.format(p.getLong("sleep_synced_at",0))+"\n알람 "+(WatchAlarms.exact(this)?"허용":"미허용")+" · 알림 "+(WatchAlarms.notifications(this)?"허용":"미허용")+"\n심박 "+(WatchAlarms.sensors(this)?"백그라운드 허용":"권한 필요 · 정시 알람만"));
    }
    @Override protected void onResume(){super.onResume();WatchLinkService.refresh(this);SleepTransfer.publish(this);WatchAlarms.batterySchedule(this);WatchAlarms.wakeSchedule(this);handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
    @Override public void onRequestPermissionsResult(int r,String[] a,int[] g){super.onRequestPermissionsResult(r,a,g);WatchAlarms.cancelWake(this);WatchAlarms.wakeSchedule(this);render();}
}
