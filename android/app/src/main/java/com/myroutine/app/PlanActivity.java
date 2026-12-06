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
    private JSONArray themes=new JSONArray(),macros=new JSONArray(),habits=new JSONArray();
    private LinearLayout quick; private EditText exception; private Row photoRow;
    private static final int CAPTURE=73;
    private final java.util.ArrayList<Row> entries=new java.util.ArrayList<>();
    private class Row {
        LinearLayout root;EditText title,start,end;Spinner kind,theme,habit;CheckBox lock,photo,done;String id;Button camera;ImageView preview;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        label(root,"하루 계획",26);button(root,"뒤로").setOnClickListener(v->finish());
        summary=label(root,"오늘 / 내일 확인 대기",16);
        label(root,"22시 이후 내일 계획 미확정 여부를 확인합니다. 저장된 일정의 집중 옵션은 확정 여부와 관계없이 해당 시간에 적용됩니다. 기존 확정 자유 시간은 취침 집중의 예외입니다.",15);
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
        day=LocalDate.now(DeadlineDay.KST).plusDays(1);try{if(getIntent().hasExtra("day"))day=LocalDate.parse(getIntent().getStringExtra("day"));}catch(Exception ignored){}
        today=button(root,"오늘");tomorrow=button(root,"내일");date=button(root,"");load=button(root,"불러오기");
        showDay();
        today.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST)));
        tomorrow.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST).plusDays(1)));
        date.setOnClickListener(v->new DatePickerDialog(this,(d,y,m,dd)->choose(LocalDate.of(y,m+1,dd)),day.getYear(),day.getMonthValue()-1,day.getDayOfMonth()).show());
        load.setOnClickListener(v->choose(day));
        status=label(root,"조회 대기",16);
        quick=new LinearLayout(this);quick.setOrientation(LinearLayout.VERTICAL);root.addView(quick);
        exception=field(root,"휴식일·질병 등 예외 사유 (선택)","",200);watch(exception);
        rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);root.addView(rows);
        add=button(root,"계획 항목 추가");add.setOnClickListener(v->{if(entries.size()<40){addRow(null);dirty=true;}});
        draft=button(root,"초안 저장");confirm=button(root,"계획 확정");draft.setOnClickListener(v->save(false));confirm.setOnClickListener(v->save(true));
        label(root,"시각은 HH:MM 형식이며 종료만 24:00을 사용할 수 있습니다. 자정을 넘는 일정은 두 날짜에 나누세요. 수업·고정 일정 포함 최소 20시간. 남은 시간은 미배정입니다. 필요한 경우 예외 사유를 기록할 수 있습니다.",14);
        request(null);
    }
    private TextView label(LinearLayout root,String s,int size){return RoutineUi.label(root,s,size);}
    private Button button(LinearLayout root,String s){return RoutineUi.button(root,s);}
    private EditText field(LinearLayout root,String hint,String value,int max){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(value);e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});RoutineUi.field(e);RoutineUi.append(root,e,4,6);return e;}
    private void watch(EditText e){e.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){dirty=true;}public void afterTextChanged(android.text.Editable e){}});}
    private String hm(int n){return String.format(java.util.Locale.ROOT,"%02d:%02d",n/60,n%60);}
    private int min(String s){if("24:00".equals(s))return 1440;if(!s.matches("([01][0-9]|2[0-3]):[0-5][0-9]"))throw new IllegalArgumentException("시각 형식 확인 (HH:MM)");return Integer.parseInt(s.substring(0,2))*60+Integer.parseInt(s.substring(3));}
    private void showDay(){date.setText("날짜: "+day);}
    private void choose(LocalDate selected){if(busy)return;if(dirty)new AlertDialog.Builder(this).setMessage("저장하지 않은 변경을 버릴까요?").setNegativeButton("취소",null).setPositiveButton("불러오기",(d,w)->{day=selected;showDay();request(null);}).show();else{day=selected;showDay();request(null);}}
    private void addRow(JSONObject item){
        Row r=new Row();r.root=new LinearLayout(this);r.root.setOrientation(LinearLayout.VERTICAL);RoutineUi.card(rows,r.root);
        r.title=field(r.root,"할 일",item==null?"":item.optString("title"),100);r.start=field(r.root,"시작 HH:MM",hm(item==null?540:item.optInt("start")),5);r.end=field(r.root,"종료 HH:MM",hm(item==null?600:item.optInt("end")),5);
        r.kind=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"일반 계획","미배정 (기존 자유 시간)","종일 일정"});a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);r.kind.setAdapter(a);r.root.addView(r.kind);r.kind.setSelection(item!=null&&"all_day".equals(item.optString("kind"))?2:item!=null&&"free".equals(item.optString("kind"))?1:0);
        r.kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean initial=true;public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){if(!initial)dirty=true;initial=false;}public void onNothingSelected(AdapterView<?> p){}});
        r.id=item==null?java.util.UUID.randomUUID().toString().replace("-",""):item.optString("id",java.util.UUID.randomUUID().toString().replace("-",""));
        java.util.ArrayList<String> names=new java.util.ArrayList<>();names.add("");
        for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);String n=t.optString("name");names.add(n);JSONArray cs=t.optJSONArray("children");if(cs!=null)for(int z=0;z<cs.length();z++)names.add(n+" / "+cs.optString(z));}
        String selected=item==null?"":item.optString("theme");if(!names.contains(selected))names.add(selected);
        label(r.root,"테마",14);r.theme=spinner(r.root,names);r.theme.setSelection(names.indexOf(selected));
        java.util.ArrayList<String> hs=new java.util.ArrayList<>(),hl=new java.util.ArrayList<>();hs.add("");hl.add("반복 연결 없음");for(int i=0;i<habits.length();i++){hs.add(habits.optJSONObject(i).optString("id"));hl.add(habits.optJSONObject(i).optString("title"));}
        r.habit=spinner(r.root,hl);r.habit.setTag(hs);r.habit.setSelection(Math.max(0,hs.indexOf(item==null?"":item.optString("habit"))));
        r.lock=check(r.root,"일정 중 집중 모드",item!=null&&item.optBoolean("lock"));
        r.photo=check(r.root,"사진 첨부 권장",item!=null&&item.optBoolean("photo"));
        r.done=check(r.root,"실제 수행 완료",item!=null&&item.optBoolean("completed"));
        r.theme.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean first=true;public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,android.view.View v,int pos,long id){if(first){first=false;return;}JSONObject o=options(names.get(pos));r.lock.setChecked(o.optBoolean("lock"));r.photo.setChecked(o.optBoolean("photo"));dirty=true;}});
        r.preview=new ImageView(this);r.preview.setAdjustViewBounds(true);r.preview.setMaxHeight(240);r.root.addView(r.preview);showPhoto(r);
        r.camera=button(r.root,"사진 촬영 · 본폰에만 보관");r.camera.setOnClickListener(v->{if(busy)return;if(!day.equals(loadedDay)){status.setText("날짜를 먼저 불러오세요.");return;}try{photoRow=r;startActivityForResult(new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),CAPTURE);}catch(Exception e){photoRow=null;status.setText("카메라를 열 수 없습니다.");}});
        button(r.root,"첨부 사진 삭제").setOnClickListener(v->{if(!busy){photoFile(r).delete();showPhoto(r);}});
        r.photo.setOnCheckedChangeListener((v,x)->{dirty=true;r.camera.setVisibility(x?android.view.View.VISIBLE:android.view.View.GONE);});
        r.camera.setVisibility(r.photo.isChecked()?android.view.View.VISIBLE:android.view.View.GONE);
        Runnable visibility=()->{boolean timed=r.kind.getSelectedItemPosition()==0;int vis=timed?android.view.View.VISIBLE:android.view.View.GONE;r.start.setVisibility(vis);r.end.setVisibility(vis);r.lock.setVisibility(vis);r.photo.setVisibility(vis);r.habit.setVisibility(vis);r.done.setVisibility(vis);r.camera.setVisibility(timed&&r.photo.isChecked()?android.view.View.VISIBLE:android.view.View.GONE);};
        r.kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean first=true;public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,android.view.View v,int pos,long id){visibility.run();if(!first)dirty=true;first=false;}});
        visibility.run();
        button(r.root,"이 항목 삭제").setOnClickListener(v->{if(!busy){entries.remove(r);rows.removeView(r.root);dirty=true;}});
        watch(r.title);watch(r.start);watch(r.end);entries.add(r);
    }
    private void save(boolean confirmed){
        if(busy||!day.equals(loadedDay)){status.setText("먼저 날짜를 불러오세요.");return;}
        try{JSONArray a=new JSONArray();for(Row r:entries){
            String title=r.title.getText().toString().trim();int k=r.kind.getSelectedItemPosition();if(k==1)continue;int start=k==2?0:min(r.start.getText().toString()),end=k==2?0:min(r.end.getText().toString());
            if(title.isEmpty()||(k==0&&start>=end))throw new IllegalArgumentException("제목과 시작/종료 시각을 확인하세요.");
            java.util.List<?> ids=(java.util.List<?>)r.habit.getTag();
            a.put(new JSONObject().put("id",r.id).put("title",title).put("start",start).put("end",end).put("kind",k==2?"all_day":"normal").put("theme",r.theme.getSelectedItem().toString()).put("habit",ids.get(r.habit.getSelectedItemPosition()).toString()).put("lock",r.lock.isChecked()).put("photo",r.photo.isChecked()).put("completed",r.done.isChecked()));
        }request(new JSONObject().put("day",day.toString()).put("items",a).put("confirmed",confirmed).put("exception",exception.getText().toString().trim()));}
        catch(Exception e){status.setText(e.getMessage());}
    }
    private void setBusy(boolean v){busy=v;for(Button b:new Button[]{date,load,add,draft,confirm,today,tomorrow})b.setEnabled(!v);for(Row r:entries){r.title.setEnabled(!v);r.start.setEnabled(!v);r.end.setEnabled(!v);r.kind.setEnabled(!v);r.theme.setEnabled(!v);r.habit.setEnabled(!v);r.lock.setEnabled(!v);r.photo.setEnabled(!v);r.done.setEnabled(!v);r.camera.setEnabled(!v);}}
    private void request(JSONObject change){
        String base=config.getString("address",""),key=config.getString("token","");String selected=day.toString();
        if(base.isEmpty()||key.isEmpty()){status.setText("서버 설정을 먼저 저장하세요.");return;}
        setBusy(true);status.setText("서버 연결 중…");
        worker.execute(()->{
            JSONObject p=null,s=null;JSONArray th=null,ma=null,ha=null;String msg="조회 완료";boolean saved=false;
            try{
                p=change==null?Api.request(this,base,key,"/api/plans/get",new JSONObject().put("day",selected)):Api.request(this,base,key,"/api/plans",change);
                saved=change!=null;if(saved)msg="저장 완료";
                s=Api.request(this,base,key,"/api/plans",null);
                th=Api.request(this,base,key,"/api/themes",null).getJSONArray("themes");
                ma=Api.request(this,base,key,"/api/macros",null).getJSONArray("macros");
                ha=Api.request(this,base,key,"/api/habits",new JSONObject().put("day",selected)).getJSONArray("habits");
            }catch(Exception e){msg=(saved?"저장 완료, 상태 조회 실패: ":change==null?"조회 실패: ":"저장 결과 미확인 · 다시 조회: ")+e.getMessage();}
            JSONObject plan=p,info=s;JSONArray t=th,m=ma,h=ha;String message=msg;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;setBusy(false);status.setText(message);
                if(t!=null)themes=t;if(m!=null)macros=m;if(h!=null)habits=h;renderQuick();
                if(plan!=null){exception.setText(plan.optString("exception"));entries.clear();rows.removeAllViews();JSONArray a=plan.optJSONArray("items");if(a!=null)for(int i=0;i<a.length();i++)addRow(a.optJSONObject(i));
                    loadedDay=LocalDate.parse(plan.optString("day"));dirty=false;status.setText(message+" · "+(plan.optBoolean("confirmed")?"확정":"미확정 / 초안")+" · 계획 "+hm(plan.optInt("coverage"))+" / 24:00 · 미배정 "+hm(1440-plan.optInt("coverage")));}
                if(info!=null){JSONObject tt=info.optJSONObject("today"),n=info.optJSONObject("tomorrow");summary.setText("오늘 "+(tt!=null&&tt.optBoolean("confirmed")?"확정":"미확정")+" · 내일 "+(n!=null&&n.optBoolean("confirmed")?"확정":"미확정")+(info.optBoolean("needs_plan")?" · 내일 계획 등록 필요":""));}
            });
        });
    }
    private void suggest(){if(busy||!day.equals(loadedDay))return;if(dirty){status.setText("현재 초안을 먼저 저장하세요.");return;}String selected=day.toString();setBusy(true);worker.execute(()->{JSONObject data=null;String error="";try{data=Api.request(this,config.getString("address",""),config.getString("token",""),"/api/plans/suggest",new JSONObject().put("day",selected));}catch(Exception e){error=e.getMessage();}JSONObject out=data;String message=error;runOnUiThread(()->{if(isDestroyed())return;setBusy(false);if(out==null){status.setText(message);return;}JSONArray items=out.optJSONArray("items");for(int i=0;i<items.length();i++)addRow(items.optJSONObject(i));dirty=items.length()>0;status.setText("제안 "+items.length()+"개 · 기본 시각 충돌: "+out.optJSONArray("conflicts"));});});}
    private Spinner spinner(LinearLayout root,java.util.ArrayList<String> values){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);root.addView(s);return s;}
    private CheckBox check(LinearLayout root,String text,boolean value){CheckBox c=new CheckBox(this);c.setText(text);c.setChecked(value);root.addView(c);c.setOnCheckedChangeListener((v,x)->dirty=true);return c;}
    private JSONObject options(String name){String[] parts=name.split(" / ",2);for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t.optString("name").equals(parts[0])){JSONObject o=t.optJSONObject("options");if(o!=null){JSONObject v=o.optJSONObject(parts[parts.length-1]);if(v!=null)return v;}}}return new JSONObject();}
    private java.io.File photoFile(Row r){return new java.io.File(getFilesDir(),"plan-photo-"+day+"-"+r.id.replaceAll("[^a-zA-Z0-9]","")+".jpg");}
    private void showPhoto(Row r){java.io.File f=photoFile(r);r.preview.setImageBitmap(f.exists()?android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath()):null);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=CAPTURE||photoRow==null)return;Row r=photoRow;photoRow=null;if(result!=RESULT_OK||data==null||data.getExtras()==null)return;Object image=data.getExtras().get("data");if(!(image instanceof android.graphics.Bitmap))return;try(java.io.FileOutputStream out=new java.io.FileOutputStream(photoFile(r))){((android.graphics.Bitmap)image).compress(android.graphics.Bitmap.CompressFormat.JPEG,85,out);showPhoto(r);status.setText("사진 첨부 완료 · 본폰에만 저장");}catch(Exception e){status.setText("사진 저장 실패");}}
    private void renderQuick(){quick.removeAllViews();label(quick,"빠른 입력 (기본 시각)",18);button(quick,"기본 시각으로 초안 제안").setOnClickListener(v->suggest());for(int i=0;i<macros.length();i++){JSONObject m=macros.optJSONObject(i);button(quick,m.optString("title")+" · "+hm(m.optInt("start"))).setOnClickListener(v->{if(busy||!day.equals(loadedDay)||entries.size()>=40)return;try{JSONObject o=options(m.optString("theme"));addRow(new JSONObject().put("title",m.optString("title")).put("theme",m.optString("theme")).put("habit",m.optString("habit")).put("start",m.optInt("start")).put("end",m.optInt("start")+m.optInt("duration")).put("lock",o.optBoolean("lock")).put("photo",o.optBoolean("photo")));dirty=true;}catch(Exception e){status.setText(e.getMessage());}});}
        for(int i=0;i<habits.length();i++){JSONObject h=habits.optJSONObject(i);if(h.optBoolean("enabled"))label(quick,h.optString("title")+" · "+("required".equals(h.optString("state"))?"필수 추가":"recommended".equals(h.optString("state"))?"추가 권장":"정상")+" · "+h.optInt("age")+"일",14);}
        label(quick,"기본 매크로 시각·반복 주기 편집은 서버 웹 하루 계획에서 가능",14);
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
