package com.myroutine.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;

public class AppSettingsActivity extends Activity {
    private SharedPreferences prefs;
    private EditText address,token;
    private TextView connection,summary;
    private ScrollView scroll;
    private LinearLayout permissions;
    private final ArrayList<Row> rows=new ArrayList<>();
    private boolean startAfterNotifications;
    private TextView syncState; private CheckBox syncDescriptions,syncCommands; private Spinner syncSet; private EditText syncInterval; private Button syncSave,syncNow; private boolean syncBusy,syncLoaded,syncActive,syncEnabled; private long syncNextPoll; private String syncIdentity=""; private final ArrayList<String> syncIds=new ArrayList<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();if(!syncBusy&&SystemClock.elapsedRealtime()>=syncNextPoll)syncRequest("/api/github-sync",null,false);main.postDelayed(this,1500);}};
    private static final int NOTIFY=101, LOCATION=102, CAMERA=103;
    private static final class Row{
        final TextView state;final BooleanSupplier allowed,supported;final Runnable action;
        Row(TextView s,BooleanSupplier a,BooleanSupplier supported,Runnable action){state=s;allowed=a;this.supported=supported;this.action=action;}
    }
    static void openPermissions(Activity a){a.startActivity(new Intent(a,AppSettingsActivity.class).putExtra("permissions",true));}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prefs=getSharedPreferences("config",MODE_PRIVATE);
        if(state!=null)startAfterNotifications=state.getBoolean("start_after_notifications",false);
        scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        RoutineUi.label(root,"설정",28);RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());
        LinearLayout server=RoutineUi.card(root);RoutineUi.label(server,"서버 연결 및 인증",21);
        connection=RoutineUi.label(server,"",14);
        address=field(server,"서버 주소","http://100.x.x.x:8765",prefs.getString("address",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        token=field(server,"인증 토큰","token.txt · 64자리",prefs.getString("token",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSaveEnabled(false);
        RoutineUi.button(server,"저장 및 수신 시작").setOnClickListener(v->save());
        RoutineUi.button(server,"수신 서비스 관리").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("수신 서비스 관리").setMessage("수신을 중지하면 일정 알림과 집중 모드 및 서버 상태 확인이 중단됩니다. 휴대폰 사용이 필요하면 현재 일정을 수정하는 것을 권장합니다.").setNegativeButton("취소",null).setNeutralButton("일정 수정", (d,w)->startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP))).setPositiveButton("수신 중지…",(d,w)->new AlertDialog.Builder(this).setTitle("수신 중지 확인").setMessage("정말 수신 서비스를 중지하시겠습니까? 설정에서 다시 시작할 수 있습니다.").setNegativeButton("계속 수신",null).setPositiveButton("수신 중지",(dd,ww)->{stopReception("수신 중지됨");render();}).show()).show());
        RoutineUi.button(server,"인증 해제").setOnClickListener(v->new AlertDialog.Builder(this).setMessage("이 기기의 서버 인증만 해제할까요? 서버 일정은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("해제",(d,w)->{
            stopReception("인증 해제");prefs.edit().remove("address").remove("token").apply();ScheduleWake.clearIdentity(this);DeadlineWidget.renderAll(this);address.setText("");token.setText("");render();
        }).show());
        LinearLayout sync=RoutineUi.card(root);RoutineUi.label(sync,"GitHub 동기화 / GPT 연동",21);
        syncState=RoutineUi.label(sync,"상태 확인 전",14);
        syncDescriptions=new CheckBox(this);syncDescriptions.setText("일정 상세 설명 공유");sync.addView(syncDescriptions);
        syncCommands=new CheckBox(this);syncCommands.setText("미래 일정 원격 변경 허용");sync.addView(syncCommands);
        RoutineUi.label(sync,"선택한 일정 세트만 원본 JSON 공유 및 교체 가능 · Git 기록에 남을 수 있습니다.",13);
        syncSet=new Spinner(this);sync.addView(syncSet);syncInterval=field(sync,"자동 동기화 간격 (분)","1~60","5",InputType.TYPE_CLASS_NUMBER);
        syncSave=RoutineUi.button(sync,"AI 연동 권한 및 간격 저장");syncSave.setEnabled(false);syncSave.setOnClickListener(v->saveSync());
        syncNow=RoutineUi.button(sync,"지금 동기화");syncNow.setEnabled(false);syncNow.setOnClickListener(v->syncRequest("/api/github-sync/run",new org.json.JSONObject()));
        RoutineUi.button(sync,"동기화 설정 다시 불러오기").setOnClickListener(v->syncRequest("/api/github-sync",null));
        permissions=RoutineUi.card(root);RoutineUi.label(permissions,"권한 설정",21);summary=RoutineUi.label(permissions,"",16);
        RoutineUi.label(permissions,"현재 휴대폰 권한 상태 · 각 항목을 눌러 시스템에서 직접 허용하거나 해제하세요. 사용하는 기능에 필요한 권한만 허용하면 됩니다.",14);
        RoutineUi.button(permissions,"다음 미허용 권한 설정").setOnClickListener(v->{
            for(Row r:rows)if(r.supported.getAsBoolean()&&!r.allowed.getAsBoolean()){r.action.run();return;}toast("설정 가능한 권한이 모두 허용되어 있습니다.");
        });
        row("알림","일정 수신 · 기상 알람 · 통학",()->WakeAlarm.notifications(this),()->true,()->notifications());
        row("정확한 알람","기상 음악 및 예약 알람",()->WakeAlarm.exact(this),()->true,()->{if(Build.VERSION.SDK_INT>=31)open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,packageUri()));else toast("이 Android 버전에서는 별도 허용이 필요 없습니다.");});
        row("방해금지 접근","집중 모드의 MyRoutine 규칙",()->FocusDnd.granted(this),()->Build.VERSION.SDK_INT>=29,()->open(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
        row("사용 정보 접근","집중 모드의 전면 앱 확인",()->FocusOverlay.usageGranted(this),()->true,()->open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        row("다른 앱 위에 표시","집중 화면 표시",()->Settings.canDrawOverlays(this),()->true,()->open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,packageUri())));
        row("정확한 위치","통학 교통정보 (선택)",()->granted(Manifest.permission.ACCESS_FINE_LOCATION),()->true,()->{if(granted(Manifest.permission.ACCESS_FINE_LOCATION))appDetails();else requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},LOCATION);});
        row("백그라운드 위치 (항상 허용)","통학 일정 중 위치 확인 (선택)",()->Build.VERSION.SDK_INT<29||granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),()->true,()->{
            if(Build.VERSION.SDK_INT<29){toast("이 Android 버전에서는 별도 허용이 필요 없습니다.");return;}
            if(!granted(Manifest.permission.ACCESS_FINE_LOCATION)){toast("정확한 위치를 먼저 허용하세요.");requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},LOCATION);return;}
            toast("권한 → 위치 → 항상 허용을 선택하세요.");appDetails();
        });
        row("알림 접근","가계부 자동 기록 (선택) · 다른 앱 알림 접근 권한",()->LedgerListener.granted(this),()->true,()->new AlertDialog.Builder(this).setTitle("알림 접근 설정").setMessage("Android 알림 접근은 다른 앱의 알림도 읽을 수 있는 권한입니다. MyRoutine은 자동 기록 기능에서 슈퍼SOL 및 직접 선택한 결제 앱의 지원 알림만 처리합니다. 선택하지 않은 앱의 알림은 처리하지 않습니다. 시스템 설정을 열까요?").setNegativeButton("취소",null).setPositiveButton("설정 열기",(d,w)->open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))).show());
        row("카메라","일정 완료 사진 첨부 (선택)",()->granted(Manifest.permission.CAMERA),()->true,()->{if(granted(Manifest.permission.CAMERA))appDetails();else requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);});
        RoutineUi.button(permissions,"시스템 앱 설정 / 권한 관리").setOnClickListener(v->appDetails());
        RoutineUi.label(permissions,"워치 권한(심박 센서 등)은 별도 기기 권한이므로 MyRoutine Watch에서 설정하세요.",13);
        render();
        if(getIntent().getBooleanExtra("permissions",false))scroll.post(()->scroll.smoothScrollTo(0,permissions.getTop()));
    }
    private void saveSync(){
        try{
            int n=Integer.parseInt(syncInterval.getText().toString());
            int pos=syncSet.getSelectedItemPosition();
            if(n<1||n>60||pos<0||pos>=syncIds.size())throw new IllegalArgumentException();
            org.json.JSONObject data=new org.json.JSONObject().put("interval_minutes",n).put("descriptions_enabled",syncDescriptions.isChecked()).put("commands_enabled",syncCommands.isChecked()).put("selected_set",syncIds.get(pos));
            new AlertDialog.Builder(this).setMessage("선택한 권한과 일정 세트를 서버에 저장할까요? 공유 내용은 비공개 GitHub 기록에 남을 수 있습니다.").setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->syncRequest("/api/github-sync/settings",data)).show();
        }catch(Exception e){toast("간격 및 일정 세트를 확인하세요.");}
    }
    private void syncRequest(String path,org.json.JSONObject data){syncRequest(path,data,true);}
    private void syncRequest(String path,org.json.JSONObject data,boolean reloadFields){
        if(syncBusy)return;
        String base=prefs.getString("address",""),key=prefs.getString("token","");
        String identity=base+"\n"+key;
        if(!identity.equals(syncIdentity)){syncIdentity=identity;syncLoaded=false;syncEnabled=false;syncActive=false;syncIds.clear();}
        syncNextPoll=SystemClock.elapsedRealtime()+5000;
        if(base.isEmpty()||key.isEmpty()){syncState.setText("서버 연결 필요");syncSave.setEnabled(false);syncNow.setEnabled(false);return;}
        syncBusy=true;syncSave.setEnabled(false);syncNow.setEnabled(false);
        if(data!=null||!syncLoaded)syncState.setText("요청 중…");
        new Thread(()->{
            org.json.JSONObject result=null;try{result=Api.request(this,base,key,path,data);}catch(Exception ignored){}
            org.json.JSONObject s=result;
            runOnUiThread(()->{
                syncBusy=false;if(isDestroyed()||isFinishing())return;
                if(!base.equals(prefs.getString("address",""))||!key.equals(prefs.getString("token","")))return;
                if(s==null){syncState.setText("조회 또는 저장 실패 · 다시 확인 중");syncSave.setEnabled(syncLoaded);return;}
                if(!syncLoaded||reloadFields&&(!path.endsWith("/run"))){
                syncDescriptions.setChecked(s.optBoolean("descriptions_enabled"));syncCommands.setChecked(s.optBoolean("commands_enabled"));syncInterval.setText(String.valueOf(s.optInt("interval_minutes",5)));
                ArrayList<String> labels=new ArrayList<>();syncIds.clear();syncIds.add("");labels.add("선택 안 함");org.json.JSONArray sets=s.optJSONArray("available_sets");
                if(sets!=null)for(int i=0;i<sets.length();i++){org.json.JSONObject item=sets.optJSONObject(i);if(item!=null){syncIds.add(item.optString("id"));labels.add(item.optString("name")+(item.optBoolean("enabled")?" (활성)":""));}}
                ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);syncSet.setAdapter(adapter);syncSet.setSelection(Math.max(0,syncIds.indexOf(s.optString("selected_set"))));
                }
                syncLoaded=true;syncEnabled=s.optBoolean("enabled");syncActive=s.optBoolean("running")||s.optBoolean("queued");
                String syncResult=s.optString("result");String label="updated".equals(syncResult)?"업로드 완료":"unchanged".equals(syncResult)?"변경 사항 없음":"error".equals(syncResult)?"동기화 오류":"확인 전";
                syncState.setText((!syncEnabled?"GitHub 토큰 미설정":s.optBoolean("running")?"동기화 중":s.optBoolean("queued")?"동기화 대기 중":label)+"\n마지막 확인 "+syncTime(s,"last_checked")+"\n마지막 업로드 "+syncTime(s,"last_uploaded"));
                syncSave.setEnabled(true);syncNow.setEnabled(syncEnabled&&!syncActive);syncNextPoll=SystemClock.elapsedRealtime()+(syncActive?2000:15000);
            });
        },"github-settings").start();
    }
    private String syncTime(org.json.JSONObject data,String name){String value=data.optString(name,"");if(value.isEmpty()||"null".equals(value))return "—";try{return java.time.OffsetDateTime.parse(value).atZoneSameInstant(java.time.ZoneId.of("Asia/Seoul")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}catch(Exception e){return value;}}
    private EditText field(LinearLayout root,String title,String hint,String value,int type){
        RoutineUi.label(root,title,15);EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setHint(hint);e.setText(value);RoutineUi.field(e);RoutineUi.append(root,e,3,8);return e;
    }
    private void row(String name,String description,BooleanSupplier allowed,BooleanSupplier supported,Runnable action){
        LinearLayout line=new LinearLayout(this);line.setOrientation(LinearLayout.VERTICAL);line.setPadding(0,RoutineUi.dp(this,7),0,RoutineUi.dp(this,4));permissions.addView(line);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setOrientation(LinearLayout.HORIZONTAL);line.addView(header);
        TextView title=new TextView(this);title.setText(name);RoutineUi.text(title,16);title.setTextColor(RoutineUi.INK);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView state=new TextView(this);RoutineUi.text(state,14);header.addView(state);
        TextView arrow=new TextView(this);arrow.setText("  ›");arrow.setTextColor(RoutineUi.MUTED);arrow.setTextSize(20);header.addView(arrow);
        RoutineUi.label(line,description,12);
        line.setMinimumHeight(RoutineUi.dp(this,48));line.setClickable(supported.getAsBoolean());line.setFocusable(supported.getAsBoolean());line.setOnClickListener(v->{if(supported.getAsBoolean())action.run();});
        line.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22176b62),null,RoutineUi.shape(this,0xffffffff,0,8)));
        View divider=new View(this);divider.setBackgroundColor(RoutineUi.BORDER);permissions.addView(divider,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,1)));
        rows.add(new Row(state,allowed,supported,action));
    }
    private Uri packageUri(){return Uri.parse("package:"+getPackageName());}
    private boolean granted(String permission){return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void appDetails(){open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,packageUri()));}
    private void open(Intent i){try{startActivity(i);}catch(RuntimeException e){toast("해당 설정을 열 수 없습니다. 시스템 앱 설정에서 직접 확인하세요.");}}
    private void notifications(){
        if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
        else open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
    }
    private void stopReception(String text){startAfterNotifications=false;prefs.edit().putBoolean("reception_requested",false).putString("status",text).apply();stopService(new Intent(this,ReminderService.class));}
    private void save(){
        try{
            String base=Api.validate(address.getText().toString()),key=token.getText().toString().trim();
            if(!key.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("64자리 서버 인증 토큰을 입력하세요");
            boolean changed=!base.equals(prefs.getString("address",""))||!key.equals(prefs.getString("token",""));
            if(changed)ScheduleWake.clearIdentity(this);
            if(!prefs.edit().putString("address",base).putString("token",key).putString("status","연결 중…").commit())throw new IllegalStateException("설정 저장 실패");
            DeadlineWidget.renderAll(this);
            if(!WakeAlarm.notifications(this)){startAfterNotifications=true;notifications();toast("수신 시작에는 알림 권한이 필요합니다.");}else launch();
        }catch(Exception e){toast(e.getMessage()==null?"서버 설정을 확인하세요.":e.getMessage());}
        render();
    }
    private void launch(){
        startAfterNotifications=false;if(!WakeAlarm.notifications(this))return;
        prefs.edit().putBoolean("reception_requested",true).apply();
        try{startForegroundService(new Intent(this,ReminderService.class));ScheduleWake.refresh(this);}catch(RuntimeException e){prefs.edit().putString("status","수신 시작 실패 · "+e.getClass().getSimpleName()).apply();toast("수신 시작 실패");}
    }
    private void render(){
        connection.setText((prefs.getString("token","").isEmpty()?"서버 미인증":"인증 토큰 저장됨")+" · "+prefs.getString("status","연결 대기")+"\n"+SettingsSync.status());
        int ok=0,total=0;
        for(Row r:rows){boolean supported=r.supported.getAsBoolean(),allowed=supported&&r.allowed.getAsBoolean();if(supported){total++;if(allowed)ok++;}r.state.setText(!supported?"지원 안 함":allowed?"허용":"미허용");r.state.setTextColor(!supported?RoutineUi.MUTED:allowed?RoutineUi.ACCENT:0xffa34a28);}
        summary.setText(ok+" / "+total+" 권한 허용");
    }
    @Override protected void onResume(){super.onResume();if(startAfterNotifications&&WakeAlarm.notifications(this))launch();main.removeCallbacks(refresh);syncNextPoll=0;main.post(refresh);}
    @Override protected void onPause(){main.removeCallbacks(refresh);super.onPause();}
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){super.onRequestPermissionsResult(request,names,results);if(request==NOTIFY&&startAfterNotifications){if(WakeAlarm.notifications(this))launch();else startAfterNotifications=false;}render();}
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putBoolean("start_after_notifications",startAfterNotifications);}
}
