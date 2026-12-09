package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Insets;
import android.os.*;
import android.net.Uri;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.*;
import java.util.*;

public class FocusActivity extends Activity {
    private SharedPreferences prefs;
    private TextView state,apps,permissions;private Switch secureFolder;
    private Button description;
    private Switch autoFocus;private boolean rendering;
    private EditText theme;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){
        public void run(){render();handler.postDelayed(this,1000);}
    };
    @Override public void onCreate(Bundle bundle){
        super.onCreate(bundle);prefs=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((v,insets)->{
                Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
            });scroll.requestApplyInsets();
        }
        label(root,"집중 모드",24);
        button(root,"뒤로").setOnClickListener(v->finish());
        label(root,"자동 집중 스위치를 한 번 켜고 권한을 허용하면 매 일정마다 시작할 필요가 없습니다. 설정은 이 기기에 유지되며 서버 동기화로 변경되지 않습니다. 집중 옵션이 켜진 일정만 적용합니다. 기존 옵션이 비어 있으면 아래 테마를 사용합니다. 집중 시작 시 앱 제한을 확정합니다. 앱 제한 설정 변경은 다음 집중부터 적용됩니다. 일정 완료·삭제·집중 옵션 해제·시간 수정은 현재 집중에도 반영되며 필요하면 안전 종료할 수 있습니다.",16);
        state=label(root,"",18);description=button(root,"현재 집중 일정 설명 / 전체 복사");description.setOnClickListener(v->openCurrentDescription());
        theme=new EditText(this);theme.setSingleLine(true);theme.setHint("기존 일정용 테마 (예: 공부)");
        theme.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        theme.setText(prefs.getString("theme","공부"));RoutineUi.field(theme);RoutineUi.append(root,theme,4,6);
        autoFocus=new Switch(this);autoFocus.setText("일정에 맞춰 자동 집중 시작");autoFocus.setChecked(prefs.getBoolean("enabled",false));RoutineUi.append(root,autoFocus,4,6);
        autoFocus.setOnCheckedChangeListener((v,on)->{
            if(rendering)return;
            prefs.edit().putBoolean("enabled",on).putLong("revision",prefs.getLong("revision",0)+1).apply();
            if(on){startReception();if(!FocusOverlay.usageGranted(this)||!Settings.canDrawOverlays(this))Toast.makeText(this,"아래 두 권한을 허용하면 자동 적용됩니다.",Toast.LENGTH_LONG).show();}
            else{FocusDnd.release(this);getSystemService(NotificationManager.class).cancel(41);}
            render();
        });
        button(root,"테마 설정 저장").setOnClickListener(v->{
            String value=theme.getText().toString().trim();if(value.isEmpty()){theme.setError("테마를 입력하세요");return;}
            prefs.edit().putString("theme",value).putLong("revision",prefs.getLong("revision",0)+1).apply();render();
        });
        button(root,"현재 집중 안전 종료").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("현재 집중 종료").setMessage("필요한 경우 현재 앱 제한을 즉시 해제하고 자동 집중을 끕니다.").setNegativeButton("취소",null).setPositiveButton("종료",(d,w)->{prefs.edit().putBoolean("enabled",false).putLong("revision",prefs.getLong("revision",0)+1).apply();FocusDnd.release(this);try{startService(new Intent(this,ReminderService.class).setAction("STOP_FOCUS"));}catch(RuntimeException ignored){}render();}).show());
        button(root,"수신 서비스 다시 연결").setOnClickListener(v->startReception());
        Switch dnd=new Switch(this);dnd.setText("집중 일정 중 자동 방해금지");dnd.setChecked(prefs.getBoolean("dnd_enabled",true));RoutineUi.append(root,dnd,4,4);dnd.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("dnd_enabled",on).apply();if(!on)FocusDnd.release(this);else if(!FocusDnd.granted(this))openSettings(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));});
        button(root,"방해금지 권한 허용").setOnClickListener(v->openSettings(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
        label(root,"Android 10 이상 · MyRoutine 규칙만 제어합니다. 전화, 알람, 반복 발신과 즐겨찾기 연락처 메시지는 허용합니다. 시스템에서 직접 해제할 수 있습니다.",14);
        label(root,"허용 앱 (이 기기에만 저장)",20);
        apps=label(root,"",16);
        button(root,"앱 선택 · 허용 / 비허용").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("앱 제한 설정").setItems(new String[]{"허용 앱","비허용 앱"},(d,w)->chooseApps(w==1)).setNegativeButton("닫기",null).show());
        secureFolder=new Switch(this);secureFolder.setText("삼성 보안폴더 진입 제한");secureFolder.setChecked(prefs.getBoolean("block_secure_folder",true));RoutineUi.append(root,secureFolder,4,6);secureFolder.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("block_secure_folder",on).apply());
        label(root,"집중 홈에서 허용 앱을 바로 열 수 있습니다. MyRoutine 설정, 전화·긴급전화, 시스템 설정, Tailscale은 유지합니다. 필요한 다른 앱도 허용하세요. 명시적으로 비허용한 앱은 허용 목록보다 우선합니다. 보안폴더는 시스템이 진입 앱을 알려주는 경우에만 감지됩니다.",15);
        permissions=label(root,"",15);
        button(root,"사용 정보 접근 설정").setOnClickListener(v->openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        button(root,"다른 앱 위에 표시 설정").setOnClickListener(v->openSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName()))));
        label(root,"사용 정보는 전면 앱 확인에만 사용하고 저장하거나 서버에 전송하지 않습니다. 운영체제에서 오버레이를 제한할 수 있으며 앱 전환 감지 지연이 있을 수 있습니다.",15);
    }
    private void openCurrentDescription(){
        long now=SystemClock.elapsedRealtime();
        if(prefs.getLong("deadline",0)>now&&prefs.getLong("end_at",0)>now)DescriptionUi.show(this,prefs.getString("active_title","집중 일정"),prefs.getString("active_description",""));
        else Toast.makeText(this,"현재 집중 일정이 종료되었습니다.",Toast.LENGTH_SHORT).show();
    }
    private void startReception(){
        SharedPreferences config=getSharedPreferences("config",MODE_PRIVATE);
        if(config.getString("address","").isEmpty()||config.getString("token","").isEmpty()){
            Toast.makeText(this,"먼저 메인 메뉴에서 서버 연결 및 인증을 저장하세요.",Toast.LENGTH_LONG).show();return;
        }
        config.edit().putBoolean("reception_requested",true).apply();
        try{startForegroundService(new Intent(this,ReminderService.class));}
        catch(RuntimeException e){Toast.makeText(this,"수신 서비스 시작 실패: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
    }
    private void openSettings(Intent i){
        try{startActivity(i);}catch(ActivityNotFoundException e){Toast.makeText(this,"시스템 설정에서 MyRoutine 권한을 직접 변경하세요.",Toast.LENGTH_LONG).show();}
    }
    private TextView label(LinearLayout root,String text,int size){return RoutineUi.label(root,text,size);}
    private Button button(LinearLayout root,String text){return RoutineUi.button(root,text);}
    private SortedMap<String,String> visibleApps(){
        PackageManager pm=getPackageManager();
        Intent i=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        SortedMap<String,String> result=new TreeMap<>();
        for(ResolveInfo ri:pm.queryIntentActivities(i,0)){
            if(ri.activityInfo!=null){String pkg=ri.activityInfo.packageName;
                if(!pkg.equals(getPackageName()))result.put(pkg,ri.loadLabel(pm).toString());}
        }
        return result;
    }
    private void chooseApps(boolean denied){
        SortedMap<String,String> visible=visibleApps();
        ArrayList<String> ids=new ArrayList<>(visible.keySet());
        ids.sort(Comparator.comparing(id->visible.get(id),String.CASE_INSENSITIVE_ORDER));
        String field=denied?"blocked":"allowed";Set<String> selected=new HashSet<>(prefs.getStringSet(field,Collections.emptySet()));
        String[] labels=new String[ids.size()];boolean[] flags=new boolean[ids.size()];
        for(int i=0;i<ids.size();i++){String id=ids.get(i);labels[i]=visible.get(id)+" ("+id+")";flags[i]=selected.contains(id);}
        new AlertDialog.Builder(this).setTitle(denied?"비허용 앱 선택":"허용 앱 선택")
            .setMultiChoiceItems(labels,flags,(dialog,which,checked)->{if(checked)selected.add(ids.get(which));else selected.remove(ids.get(which));})
            .setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{String opposite=denied?"allowed":"blocked";Set<String> other=new HashSet<>(prefs.getStringSet(opposite,Collections.emptySet()));other.removeAll(selected);prefs.edit().putStringSet(field,new HashSet<>(selected)).putStringSet(opposite,other).apply();render();}).show();
    }
    private void render(){
        long now=SystemClock.elapsedRealtime(),lease=prefs.getLong("deadline",0),end=prefs.getLong("end_at",0);
        boolean enabled=prefs.getBoolean("enabled",false);boolean locked=prefs.getLong("session_end",0)>now;
        rendering=true;autoFocus.setChecked(enabled);rendering=false;
        long heartbeat=prefs.getLong("monitor_heartbeat",0);boolean alive=heartbeat>0&&now>=heartbeat&&now-heartbeat<5000;
        String text=enabled?prefs.getString("status","수신 서비스 확인 대기"):"집중 모드 꺼짐";
        if((enabled||locked)&&lease>now&&end>now){long seconds=(end-now+999)/1000;
            if(locked&&!enabled)text="현재 집중 유지 · 다음 자동 집중 꺼짐";text+="\n남은 시간 "+(seconds/60)+"분 "+(seconds%60)+"초";}
        else if(enabled&&lease!=0&&lease<=now)text="연결 확인 만료 · 집중 모드 해제";
        long checked=prefs.getLong("last_poll_elapsed",0);
        boolean fresh=checked>0&&now>=checked&&now-checked<30000;
        if(enabled&&!fresh)text+="\n최근 서버 확인 없음 · 수신 서비스 다시 연결";
        text+="\n자동 감시 서비스: "+(alive?"실행 중":"중지 / 재연결 필요");
        text+="\n서버 집중 판정: "+prefs.getString("poll_detail","아직 확인하지 않음");
        if(fresh)text+="\n마지막 확인: "+((now-checked)/1000)+"초 전";
        state.setText(text);description.setVisibility((enabled||locked)&&lease>now&&end>now&&!prefs.getString("active_description","").isEmpty()?android.view.View.VISIBLE:android.view.View.GONE);
        apps.setText("허용 "+prefs.getStringSet("allowed",Collections.emptySet()).size()+"개 · 비허용 "+prefs.getStringSet("blocked",Collections.emptySet()).size()+"개"+(locked?"\n변경은 다음 집중부터 적용":""));
        boolean usage=FocusOverlay.usageGranted(this),overlay=Settings.canDrawOverlays(this);
        permissions.setText("방해금지 접근: "+(FocusDnd.granted(this)?"허용":"미허용 / Android 10 이상 필요")+"\n방해금지: "+prefs.getString("dnd_status","대기")+"\n사용 정보 접근: "+(usage?"허용":"미허용")+"\n다른 앱 위에 표시: "+(overlay?"허용":"미허용")+"\n앱 제한: "+((enabled||locked)&&usage&&overlay?"집중 시간 자동 적용":"꺼짐 / 권한 필요")+"\n현재 상태: "+prefs.getString("overlay_status","확인 대기")+"\n마지막 화면 해제 사유: "+prefs.getString("overlay_last_release","없음"));
    }
    @Override protected void onResume(){super.onResume();if(getIntent().getBooleanExtra("show_description",false)){getIntent().removeExtra("show_description");handler.post(()->{if(!isFinishing()&&!isDestroyed())openCurrentDescription();});}SharedPreferences config=getSharedPreferences("config",MODE_PRIVATE);if(config.getBoolean("reception_requested",false))ReceptionRestore.startIfRequested(this);handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
