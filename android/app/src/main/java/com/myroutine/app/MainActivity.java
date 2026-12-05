package com.myroutine.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private TextView status,focusStatus,deadline,date,serverDetail;
    private SharedPreferences prefs,focus;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();handler.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ReminderService.channels(this);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);
        RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        RoutineUi.label(root,"MYROUTINE     /     0.10.1",12);
        RoutineUi.label(root,"오늘의 루틴",32);
        date=RoutineUi.label(root,"",15);
        LinearLayout hero=RoutineUi.card(root);hero.setBackground(RoutineUi.shape(this,RoutineUi.ACCENT,0,20));
        TextView eyebrow=RoutineUi.label(hero,"FOCUS  /  현재 상태",13);eyebrow.setTextColor(0xffd1ebe2);
        focusStatus=RoutineUi.label(hero,"집중 모드 대기",24);focusStatus.setTextColor(RoutineUi.WHITE);
        Button open=RoutineUi.button(hero,"집중 모드 설정");open.setOnClickListener(v->go(FocusActivity.class));
        LinearLayout next=RoutineUi.card(root);RoutineUi.label(next,"다가오는 학사 일정",14);
        deadline=RoutineUi.label(next,"학사 일정을 조회하세요",21);
        RoutineUi.button(next,"학사 일정 열기").setOnClickListener(v->go(DeadlineActivity.class));
        RoutineUi.label(root,"계획 및 공부",20);
        menu(root,"01","하루 계획","오늘·내일 계획, 자유 시간, 취침 집중",PlanActivity.class);
        menu(root,"02","시간 블록","테마별 집중 시간 및 반복 일정",BlockActivity.class);
        menu(root,"03","학사 일정","시험·과제, D-day 위젯과 자동 배경",DeadlineActivity.class);
        RoutineUi.label(root,"알림 및 설정",20);
        menu(root,"04","예약 알림","서버 알림 추가 및 예약 관리",ScheduleActivity.class);
        menu(root,"05","기상 알람","음악 및 반복 요일 설정",WakeActivity.class);
        LinearLayout connection=RoutineUi.card(root);RoutineUi.label(connection,"서버 연결",20);
        status=RoutineUi.label(connection,"",16);serverDetail=RoutineUi.label(connection,"",13);
        RoutineUi.button(connection,"서버 설정 / 수신 시작").setOnClickListener(v->connection());
        RoutineUi.button(connection,"수신 중지").setOnClickListener(v->{stopService(new Intent(this,ReminderService.class));prefs.edit().putString("status","수신 중지됨").apply();render();});
        RoutineUi.button(connection,"시스템 앱 설정").setOnClickListener(v->startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName()))));
        RoutineUi.label(root,"Tailscale 연결 및 배터리 제한을 확인하세요. 재부팅·강제 종료 후에는 수신을 다시 시작해야 할 수 있습니다.",13);
        render();
    }
    private void go(Class<?> cls){startActivity(new Intent(this,cls));}
    private void menu(LinearLayout root,String number,String title,String detail,Class<?> cls){
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);RoutineUi.card(root,row);
        TextView n=new TextView(this);n.setText(number);n.setTextSize(15);n.setTextColor(RoutineUi.ACCENT);n.setGravity(Gravity.CENTER);n.setBackground(RoutineUi.shape(this,RoutineUi.SOFT,0,12));row.addView(n,new LinearLayout.LayoutParams(RoutineUi.dp(this,46),RoutineUi.dp(this,46)));
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1);cp.leftMargin=RoutineUi.dp(this,13);row.addView(content,cp);
        RoutineUi.label(content,title,19);RoutineUi.label(content,detail,13);
        TextView arrow=new TextView(this);arrow.setText("›");arrow.setTextSize(27);arrow.setTextColor(RoutineUi.ACCENT);row.addView(arrow);
        row.setClickable(true);row.setFocusable(true);row.setContentDescription(title+" · "+detail);row.setOnClickListener(v->go(cls));
        row.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22176b62),null,RoutineUi.shape(this,0xffffffff,0,16)));
    }
    private void render(){
        status.setText(prefs.getString("status","수신을 시작해 주세요."));
        serverDetail.setText(prefs.getString("address","").isEmpty()?"서버 미설정":"개인 서버 · Tailscale");
        focusStatus.setText(focus.getString("status","집중 모드 대기"));
        date.setText(LocalDate.now(DeadlineDay.KST).format(DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN)));
        long now=System.currentTimeMillis()/1000;JSONObject d=DeadlineCache.item(this,now);
        deadline.setText(d==null?"학사 일정을 조회하세요":DeadlineDay.label(d.optLong("due"),now)+"  ·  "+d.optString("title")+(System.currentTimeMillis()-DeadlineCache.synced(this)>900000?"\n최근 동기화 정보":""));
    }
    private void connection(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,20);form.setPadding(p,p,p,p);
        RoutineUi.label(form,"서버 주소",16);EditText address=new EditText(this);address.setSingleLine(true);address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);address.setHint("http://100.x.x.x:8765");address.setText(prefs.getString("address",""));RoutineUi.field(address);RoutineUi.append(form,address,4,8);
        RoutineUi.label(form,"인증 키",16);EditText token=new EditText(this);token.setSingleLine(true);token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setHint("token.txt 인증 키");token.setText(prefs.getString("token",""));RoutineUi.field(token);RoutineUi.append(form,token,4,8);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("서버 연결").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장 및 수신 시작",null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(startReception(address.getText().toString(),token.getText().toString()))dialog.dismiss();});
    }
    private boolean startReception(String address,String token){try{
        String base=Api.validate(address),key=token.trim();if(!key.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("64자리 서버 인증 키를 입력하세요");
        if(!prefs.edit().putString("address",base).putString("token",key).putString("status","연결 중…").commit())throw new IllegalStateException("설정 저장 실패");
        DeadlineWidget.renderAll(this);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);return true;}
        launch();return true;
    }catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();return false;}}
    private void launch(){if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){Toast.makeText(this,"알림 권한이 필요합니다",Toast.LENGTH_LONG).show();return;}startForegroundService(new Intent(this,ReminderService.class));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==10&&grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)launch();}
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
