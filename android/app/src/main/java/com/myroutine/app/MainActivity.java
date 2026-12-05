package com.myroutine.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.InputType;
import android.view.WindowInsets;
import android.widget.*;

public class MainActivity extends Activity {
    private EditText address,token; private TextView status; private SharedPreferences prefs;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){status.setText(prefs.getString("status","수신을 시작해 주세요."));handler.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state){super.onCreate(state);prefs=getSharedPreferences("config",MODE_PRIVATE);
        ReminderService.channels(this);
        ScrollView scroll=new ScrollView(this);LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);int pad=(int)(20*getResources().getDisplayMetrics().density);layout.setPadding(pad,pad,pad,pad);scroll.addView(layout);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
            scroll.requestApplyInsets();
        }
        TextView title=new TextView(this);title.setText("MyRoutine v0.10");title.setTextSize(28);layout.addView(title);
        TextView desc=new TextView(this);desc.setText("Tailscale 개인 알림 수신기\n크롬북 또는 개인 서버 주소와 인증 키를 입력하세요.");layout.addView(desc);
        address=new EditText(this);address.setSingleLine(true);address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);address.setHint("http://100.x.x.x:8765");address.setText(prefs.getString("address",""));layout.addView(address);
        token=new EditText(this);token.setSingleLine(true);token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setHint("token.txt 인증 키");token.setText(prefs.getString("token",""));layout.addView(token);
        Button start=new Button(this);start.setText("저장 및 수신 시작");layout.addView(start);start.setOnClickListener(v->startReception());
        Button stop=new Button(this);stop.setText("수신 중지");layout.addView(stop);stop.setOnClickListener(v->{stopService(new Intent(this,ReminderService.class));prefs.edit().putString("status","수신 중지됨").apply();});
        Button manage=new Button(this);manage.setText("일정 관리 / 알림 추가");layout.addView(manage);manage.setOnClickListener(v->startActivity(new Intent(this,ScheduleActivity.class)));
        Button blocks=new Button(this);blocks.setText("테마별 시간 블록");layout.addView(blocks);blocks.setOnClickListener(v->startActivity(new Intent(this,BlockActivity.class)));
        Button focus=new Button(this);focus.setText("집중 모드 / 허용 앱");layout.addView(focus);focus.setOnClickListener(v->startActivity(new Intent(this,FocusActivity.class)));
        Button wake=new Button(this);wake.setText("기상 알람 / 음악 설정");layout.addView(wake);wake.setOnClickListener(v->startActivity(new Intent(this,WakeActivity.class)));
        Button deadlines=new Button(this);deadlines.setText("학사 일정 / D-day");layout.addView(deadlines);deadlines.setOnClickListener(v->startActivity(new Intent(this,DeadlineActivity.class)));
        Button plan=new Button(this);plan.setText("하루 계획 / 취침 집중");layout.addView(plan);plan.setOnClickListener(v->startActivity(new Intent(this,PlanActivity.class)));
        Button settings=new Button(this);settings.setText("앱 설정 (배터리 / 알림)");layout.addView(settings);settings.setOnClickListener(v->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName()))));
        status=new TextView(this);status.setTextSize(16);layout.addView(status);
        TextView note=new TextView(this);note.setText("수신 중에는 상시 알림이 표시됩니다. Tailscale을 연결하고 배터리 제한을 해제하세요. 강제 종료·재부팅 후에는 앱을 다시 열어 수신을 시작하세요. 절전 시 수신이 지연될 수 있습니다.");layout.addView(note);
    }
    private void startReception(){try{String base=Api.validate(address.getText().toString()),key=token.getText().toString().trim();if(!key.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("64자리 서버 인증 키를 입력하세요");
        prefs.edit().putString("address",base).putString("token",key).putString("status","연결 중…").commit();DeadlineWidget.renderAll(this);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);return;}
        launch();
    }catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}}
    private void launch(){if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){Toast.makeText(this,"알림 권한이 필요합니다",Toast.LENGTH_LONG).show();return;}startForegroundService(new Intent(this,ReminderService.class));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==10&&grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)launch();}
    @Override protected void onResume(){super.onResume();handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
