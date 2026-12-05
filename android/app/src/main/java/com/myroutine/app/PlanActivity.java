package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.graphics.Insets;
import android.os.*;
import android.view.WindowInsets;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.util.concurrent.*;

public class PlanActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config,focus;
    private LocalDate day,loadedDay;
    private LinearLayout rows;
    private TextView status,summary;
    private Button date,load,add,draft,confirm,today,tomorrow;
    private boolean busy,dirty;
    private final java.util.ArrayList<Row> entries=new java.util.ArrayList<>();
    private class Row {
        LinearLayout root;EditText title,start,end;Spinner kind;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        label(root,"하루 계획 · v0.10",26);button(root,"뒤로").setOnClickListener(v->finish());
        summary=label(root,"오늘 / 내일 확인 대기",16);
        label(root,"22시 이후 내일 계획 미확정 여부를 확인합니다. 일반 계획은 기록만 하며, 확정한 자유 시간은 선택형 취침 집중의 예외입니다.",15);
        Switch reminder=new Switch(this);reminder.setText("22시 계획 확인 무음 알림");reminder.setChecked(focus.getBoolean("plan_reminder",false));root.addView(reminder);
        reminder.setOnCheckedChangeListener((v,x)->{focus.edit().putBoolean("plan_reminder",x).apply();if(!x)getSystemService(NotificationManager.class).cancel(95);});
        Switch night=new Switch(this);night.setText("취침 집중 23:00~06:00 (KST)");night.setChecked(focus.getBoolean("night_enabled",false));root.addView(night);
        night.setOnCheckedChangeListener((v,x)->{
            if(x&&(!focus.getBoolean("enabled",false)||!FocusOverlay.usageGranted(this)||!android.provider.Settings.canDrawOverlays(this))){
                night.setChecked(false);Toast.makeText(this,"집중 설정에서 먼저 집중 모드와 두 권한을 활성화하세요.",Toast.LENGTH_LONG).show();return;
            }
            focus.edit().putBoolean("night_enabled",x).putLong("revision",focus.getLong("revision",0)+1).apply();
        });
        label(root,"수신 서비스 및 기존 집중 모드가 켜져 있을 때만 취침 제한이 적용됩니다. 집중 설정에서 언제든 종료할 수 있습니다.",14);
        day=LocalDate.now(DeadlineDay.KST).plusDays(1);
        today=button(root,"오늘");tomorrow=button(root,"내일");date=button(root,"");load=button(root,"불러오기");
        showDay();
        today.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST)));
        tomorrow.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST).plusDays(1)));
        date.setOnClickListener(v->new DatePickerDialog(this,(d,y,m,dd)->choose(LocalDate.of(y,m+1,dd)),day.getYear(),day.getMonthValue()-1,day.getDayOfMonth()).show());
        load.setOnClickListener(v->choose(day));
        status=label(root,"조회 대기",16);
        rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);root.addView(rows);
        add=button(root,"계획 항목 추가");add.setOnClickListener(v->{if(entries.size()<40){addRow(null);dirty=true;}});
        draft=button(root,"초안 저장");confirm=button(root,"계획 확정");draft.setOnClickListener(v->save(false));confirm.setOnClickListener(v->save(true));
        label(root,"시각은 HH:MM 형식이며 종료만 24:00을 사용할 수 있습니다. 자정을 넘는 일정은 두 날짜에 나누세요. 빈 계획도 휴식일로 확정 가능합니다.",14);
        request(null);
    }
    private TextView label(LinearLayout root,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);root.addView(t);return t;}
    private Button button(LinearLayout root,String s){Button b=new Button(this);b.setText(s);root.addView(b);return b;}
    private EditText field(LinearLayout root,String hint,String value,int max){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(value);e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});root.addView(e);return e;}
    private void watch(EditText e){e.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){dirty=true;}public void afterTextChanged(android.text.Editable e){}});}
    private String hm(int n){return String.format(java.util.Locale.ROOT,"%02d:%02d",n/60,n%60);}
    private int min(String s){if("24:00".equals(s))return 1440;if(!s.matches("([01][0-9]|2[0-3]):[0-5][0-9]"))throw new IllegalArgumentException("시각 형식 확인 (HH:MM)");return Integer.parseInt(s.substring(0,2))*60+Integer.parseInt(s.substring(3));}
    private void showDay(){date.setText("날짜: "+day);}
    private void choose(LocalDate selected){if(busy)return;if(dirty)new AlertDialog.Builder(this).setMessage("저장하지 않은 변경을 버릴까요?").setNegativeButton("취소",null).setPositiveButton("불러오기",(d,w)->{day=selected;showDay();request(null);}).show();else{day=selected;showDay();request(null);}}
    private void addRow(JSONObject item){
        Row r=new Row();r.root=new LinearLayout(this);r.root.setOrientation(LinearLayout.VERTICAL);rows.addView(r.root);
        r.title=field(r.root,"할 일",item==null?"":item.optString("title"),100);r.start=field(r.root,"시작 HH:MM",hm(item==null?540:item.optInt("start")),5);r.end=field(r.root,"종료 HH:MM",hm(item==null?600:item.optInt("end")),5);
        r.kind=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"일반 계획","자유 시간"});a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);r.kind.setAdapter(a);r.root.addView(r.kind);r.kind.setSelection(item!=null&&"free".equals(item.optString("kind"))?1:0);
        r.kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean initial=true;public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){if(!initial)dirty=true;initial=false;}public void onNothingSelected(AdapterView<?> p){}});
        button(r.root,"이 항목 삭제").setOnClickListener(v->{if(!busy){entries.remove(r);rows.removeView(r.root);dirty=true;}});
        watch(r.title);watch(r.start);watch(r.end);entries.add(r);
    }
    private void save(boolean confirmed){
        if(busy||!day.equals(loadedDay)){status.setText("먼저 날짜를 불러오세요.");return;}
        try{JSONArray a=new JSONArray();for(Row r:entries){
            String title=r.title.getText().toString().trim();int start=min(r.start.getText().toString()),end=min(r.end.getText().toString());
            if(title.isEmpty()||start>=end)throw new IllegalArgumentException("제목과 시작/종료 시각을 확인하세요.");
            a.put(new JSONObject().put("title",title).put("start",start).put("end",end).put("kind",r.kind.getSelectedItemPosition()==1?"free":"normal"));
        }request(new JSONObject().put("day",day.toString()).put("items",a).put("confirmed",confirmed));}
        catch(Exception e){status.setText(e.getMessage());}
    }
    private void setBusy(boolean v){busy=v;for(Button b:new Button[]{date,load,add,draft,confirm,today,tomorrow})b.setEnabled(!v);for(Row r:entries){r.title.setEnabled(!v);r.start.setEnabled(!v);r.end.setEnabled(!v);r.kind.setEnabled(!v);}}
    private void request(JSONObject change){
        String base=config.getString("address",""),key=config.getString("token","");String selected=day.toString();
        if(base.isEmpty()||key.isEmpty()){status.setText("서버 설정을 먼저 저장하세요.");return;}
        setBusy(true);status.setText("서버 연결 중…");
        worker.execute(()->{
            JSONObject p=null,s=null;String msg="조회 완료";boolean saved=false;
            try{
                p=change==null?Api.request(this,base,key,"/api/plans/get",new JSONObject().put("day",selected)):Api.request(this,base,key,"/api/plans",change);
                saved=change!=null;if(saved)msg="저장 완료";
                s=Api.request(this,base,key,"/api/plans",null);
            }catch(Exception e){msg=(saved?"저장 완료, 상태 조회 실패: ":change==null?"조회 실패: ":"저장 결과 미확인 · 다시 조회: ")+e.getMessage();}
            JSONObject plan=p,info=s;String message=msg;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;setBusy(false);status.setText(message);
                if(plan!=null){entries.clear();rows.removeAllViews();JSONArray a=plan.optJSONArray("items");if(a!=null)for(int i=0;i<a.length();i++)addRow(a.optJSONObject(i));
                    loadedDay=LocalDate.parse(plan.optString("day"));dirty=false;status.setText(message+" · "+(plan.optBoolean("confirmed")?"확정":"미확정 / 초안"));}
                if(info!=null){JSONObject t=info.optJSONObject("today"),n=info.optJSONObject("tomorrow");summary.setText("오늘 "+(t!=null&&t.optBoolean("confirmed")?"확정":"미확정")+" · 내일 "+(n!=null&&n.optBoolean("confirmed")?"확정":"미확정")+(info.optBoolean("needs_plan")?" · 내일 계획 등록 필요":""));}
            });
        });
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
