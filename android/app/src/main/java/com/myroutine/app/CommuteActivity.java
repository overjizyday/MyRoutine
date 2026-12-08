package com.myroutine.app;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.os.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
public class CommuteActivity extends Activity {
    private TextView status;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();main.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);
        int pad=RoutineUi.dp(this,16);root.setPadding(pad,pad,pad,pad);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        RoutineUi.label(root,"통학 교통정보",24);
        RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());
        RoutineUi.label(root,"선택형 기능입니다. 지정 일정 시간대에만 위치를 확인하며 GPS 좌표와 이동 이력은 서버에 전송하거나 저장하지 않습니다. 범위 이탈 시 해당 일정의 조회와 알림이 종료됩니다.",16);
        status=RoutineUi.label(root,"",16);
        RoutineUi.button(root,"1. 정확한 위치 권한 허용").setOnClickListener(v->requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},70));
        RoutineUi.button(root,"2. 앱 위치 권한 설정 (항상 허용)").setOnClickListener(v->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
        RoutineUi.button(root,"3. 통학 알림 켜기 / 다시 연결").setOnClickListener(v->{
            if(!CommuteMonitor.permitted(this)){Toast.makeText(this,"정확한 위치 및 항상 허용 권한이 필요합니다.",Toast.LENGTH_LONG).show();return;}
            SharedPreferences config=getSharedPreferences("config",MODE_PRIVATE);
            if(config.getString("address","").isEmpty()||config.getString("token","").isEmpty()||!getSystemService(NotificationManager.class).areNotificationsEnabled()){Toast.makeText(this,"서버 인증 및 알림 권한을 확인하세요.",Toast.LENGTH_LONG).show();return;}
            getSharedPreferences(CommuteMonitor.PREFS,MODE_PRIVATE).edit().putBoolean("enabled",true).apply();
            config.edit().putBoolean("reception_requested",true).apply();
            try{startForegroundService(new Intent(this,ReminderService.class));}catch(RuntimeException e){CommuteMonitor.disable(this);}
            render();
        });
        RoutineUi.button(root,"통학 알림 끄기").setOnClickListener(v->{CommuteMonitor.disable(this);if(getSharedPreferences("config",MODE_PRIVATE).getBoolean("reception_requested",false))try{startService(new Intent(this,ReminderService.class).setAction("STOP_COMMUTE"));}catch(RuntimeException ignored){}render();});
        RoutineUi.label(root,"서버 데이터 폴더의 commute.json 및 transit.env 설정 필요. 기본 60초 갱신. 절전/권한 및 API 상태에 따라 지연될 수 있습니다. 위치 확인 실패 시 조회하지 않습니다.",14);
    }
    private void render(){status.setText((CommuteMonitor.enabled(this)?"통학 알림 켜짐":"통학 알림 꺼짐")+"\n위치 권한: "+(CommuteMonitor.permitted(this)?"허용":"설정 필요")+"\n"+getSharedPreferences(CommuteMonitor.PREFS,MODE_PRIVATE).getString("status","대기"));}
    @Override protected void onResume(){super.onResume();main.post(refresh);}
    @Override protected void onPause(){main.removeCallbacks(refresh);super.onPause();}
}
