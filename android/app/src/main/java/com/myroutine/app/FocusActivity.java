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
    private TextView state,apps,permissions;
    private EditText theme;
    private Switch blocking;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){
        public void run(){render();handler.postDelayed(this,1000);}
    };
    @Override public void onCreate(Bundle bundle){
        super.onCreate(bundle);prefs=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((v,insets)->{
                Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
            });scroll.requestApplyInsets();
        }
        label(root,"집중 모드 · v0.6",24);
        button(root,"뒤로").setOnClickListener(v->finish());
        label(root,"시간 블록의 테마와 연결됩니다. 앱 제한을 직접 켜고 두 권한을 허용하면, 집중 중 허용하지 않은 일반 앱 위에 안내 화면을 표시합니다. 언제든 해제할 수 있습니다.",16);
        state=label(root,"",18);
        theme=new EditText(this);theme.setSingleLine(true);theme.setHint("시간 블록의 테마 (예: 공부)");
        theme.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        theme.setText(prefs.getString("theme","공부"));root.addView(theme);
        button(root,"설정 저장 및 집중 모드 활성화").setOnClickListener(v->{
            String value=theme.getText().toString().trim();
            if(value.isEmpty()){theme.setError("테마를 입력하세요");return;}
            prefs.edit().putString("theme",value).putBoolean("enabled",true)
                .putLong("revision",prefs.getLong("revision",0)+1).putLong("deadline",0)
                .putLong("end_at",0).putString("status","수신 서비스의 확인 대기").apply();
            render();
        });
        button(root,"집중 모드 즉시 끄기").setOnClickListener(v->{
            prefs.edit().putBoolean("enabled",false).putLong("revision",prefs.getLong("revision",0)+1)
                .putLong("deadline",0).putLong("end_at",0).putString("status","집중 모드 꺼짐").apply();
            getSystemService(NotificationManager.class).cancel(41);render();
        });
        label(root,"허용 앱 (이 기기에만 저장)",20);
        apps=label(root,"",16);
        button(root,"허용 앱 선택").setOnClickListener(v->chooseApps());
        label(root,"MyRoutine, 전화·긴급전화, 시스템 설정, 홈 화면, Tailscale은 제한 대상에서 제외합니다. 다른 필수 앱은 허용 목록에 추가하세요.",15);
        permissions=label(root,"",15);
        button(root,"사용 정보 접근 설정").setOnClickListener(v->openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        button(root,"다른 앱 위에 표시 설정").setOnClickListener(v->openSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName()))));
        blocking=new Switch(this);blocking.setText("집중 시간에 앱 제한 적용 (시험 기능)");
        blocking.setChecked(prefs.getBoolean("blocking",false));root.addView(blocking);
        blocking.setOnCheckedChangeListener((view,checked)->{
            if(checked&&(!FocusOverlay.usageGranted(this)||!Settings.canDrawOverlays(this))){
                blocking.setChecked(false);Toast.makeText(this,"먼저 두 권한을 직접 허용하세요.",Toast.LENGTH_LONG).show();return;
            }
            prefs.edit().putBoolean("blocking",checked).apply();render();
        });
        label(root,"사용 정보는 전면 앱 확인에만 사용하고 저장하거나 서버에 전송하지 않습니다. 운영체제에서 오버레이를 제한할 수 있으며 앱 전환 감지 지연이 있을 수 있습니다.",15);
    }
    private void openSettings(Intent i){
        try{startActivity(i);}catch(ActivityNotFoundException e){Toast.makeText(this,"시스템 설정에서 MyRoutine 권한을 직접 변경하세요.",Toast.LENGTH_LONG).show();}
    }
    private TextView label(LinearLayout root,String text,int size){TextView t=new TextView(this);t.setText(text);t.setTextSize(size);root.addView(t);return t;}
    private Button button(LinearLayout root,String text){Button b=new Button(this);b.setText(text);root.addView(b);return b;}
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
    private void chooseApps(){
        SortedMap<String,String> visible=visibleApps();
        ArrayList<String> ids=new ArrayList<>(visible.keySet());
        ids.sort(Comparator.comparing(id->visible.get(id),String.CASE_INSENSITIVE_ORDER));
        Set<String> selected=new HashSet<>(prefs.getStringSet("allowed",Collections.emptySet()));
        String[] labels=new String[ids.size()];boolean[] flags=new boolean[ids.size()];
        for(int i=0;i<ids.size();i++){String id=ids.get(i);labels[i]=visible.get(id)+" ("+id+")";flags[i]=selected.contains(id);}
        new AlertDialog.Builder(this).setTitle("허용 앱 선택")
            .setMultiChoiceItems(labels,flags,(dialog,which,checked)->{if(checked)selected.add(ids.get(which));else selected.remove(ids.get(which));})
            .setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{prefs.edit().putStringSet("allowed",new HashSet<>(selected)).apply();render();}).show();
    }
    private void render(){
        long now=SystemClock.elapsedRealtime(),lease=prefs.getLong("deadline",0),end=prefs.getLong("end_at",0);
        boolean enabled=prefs.getBoolean("enabled",false);
        String text=enabled?prefs.getString("status","수신 서비스 확인 대기"):"집중 모드 꺼짐";
        if(enabled&&lease>now&&end>now){long seconds=(end-now+999)/1000;
            text+="\n남은 시간 "+(seconds/60)+"분 "+(seconds%60)+"초";}
        else if(enabled&&lease!=0&&lease<=now)text="연결 확인 만료 · 집중 모드 해제";
        state.setText(text);
        apps.setText("선택된 허용 앱: "+prefs.getStringSet("allowed",Collections.emptySet()).size()+"개");
        boolean usage=FocusOverlay.usageGranted(this),overlay=Settings.canDrawOverlays(this);
        permissions.setText("사용 정보 접근: "+(usage?"허용":"미허용")+"\n다른 앱 위에 표시: "+(overlay?"허용":"미허용")+"\n앱 제한: "+(prefs.getBoolean("blocking",false)&&usage&&overlay?"설정됨":"꺼짐 / 권한 필요"));
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
