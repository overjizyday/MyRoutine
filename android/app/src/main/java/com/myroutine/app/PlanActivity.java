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
    private static final int LIMIT=1000;
    private String revision="",bulkDraft="";
    private JSONArray themes=new JSONArray(),macros=new JSONArray(),habits=new JSONArray(),groups=new JSONArray();
    private LinearLayout quick; private EditText exception,travelBuffer;
    private final java.util.ArrayList<Row> entries=new java.util.ArrayList<>();
    private class Row {
        LinearLayout root;EditText title,start,end,description;Spinner kind,habit,routineGroup;ThemePicker theme;CheckBox lock,photo,done,selected;String id;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        label(root,"하루 계획",26);button(root,"뒤로").setOnClickListener(v->finish());
        summary=label(root,"오늘 / 내일 확인 대기",16);
        LinearLayout settings=new LinearLayout(this);settings.setOrientation(LinearLayout.VERTICAL);
        Button settingsToggle=button(root,"계획 알림 / 집중 설정 ▾");root.addView(settings);settings.setVisibility(android.view.View.GONE);
        settingsToggle.setOnClickListener(v->{boolean open=settings.getVisibility()!=android.view.View.VISIBLE;settings.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);settingsToggle.setText(open?"계획 알림 / 집중 설정 ▴":"계획 알림 / 집중 설정 ▾");});
        label(settings,"저장한 일정의 집중 옵션은 확정 여부와 관계없이 적용됩니다. 확정 자유 시간은 취침 집중의 예외입니다.",14);
        Switch reminder=new Switch(this);reminder.setText("22시 계획 확인 무음 알림");reminder.setChecked(focus.getBoolean("plan_reminder",false));settings.addView(reminder);
        reminder.setOnCheckedChangeListener((v,x)->{focus.edit().putBoolean("plan_reminder",x).apply();if(!x)getSystemService(NotificationManager.class).cancel(95);});
        Switch night=new Switch(this);night.setText("취침 집중 23:00~06:00 (KST)");night.setChecked(focus.getBoolean("night_enabled",false));settings.addView(night);
        night.setOnCheckedChangeListener((v,x)->{
            if(x&&(!focus.getBoolean("enabled",false)||!FocusOverlay.usageGranted(this)||!android.provider.Settings.canDrawOverlays(this))){
                night.setChecked(false);Toast.makeText(this,"집중 설정에서 먼저 집중 모드와 두 권한을 활성화하세요.",Toast.LENGTH_LONG).show();return;
            }
            focus.edit().putBoolean("night_enabled",x).putLong("revision",focus.getLong("revision",0)+1).apply();
        });
        label(settings,"수신 서비스와 기존 집중 모드가 켜져 있을 때만 취침 제한이 적용됩니다.",14);
        day=LocalDate.now(DeadlineDay.KST).plusDays(1);try{if(getIntent().hasExtra("day"))day=LocalDate.parse(getIntent().getStringExtra("day"));}catch(Exception ignored){}
        LinearLayout nav=new LinearLayout(this);root.addView(nav);
        today=navButton(nav,"오늘");tomorrow=navButton(nav,"내일");load=navButton(nav,"새로고침");date=button(root,"");
        showDay();
        today.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST)));
        tomorrow.setOnClickListener(v->choose(LocalDate.now(DeadlineDay.KST).plusDays(1)));
        date.setOnClickListener(v->new DatePickerDialog(this,(d,y,m,dd)->choose(LocalDate.of(y,m+1,dd)),day.getYear(),day.getMonthValue()-1,day.getDayOfMonth()).show());
        load.setOnClickListener(v->choose(day));
        status=label(root,"조회 대기",16);
        quick=new LinearLayout(this);quick.setOrientation(LinearLayout.VERTICAL);root.addView(quick);
        LinearLayout batch=new LinearLayout(this);root.addView(batch);
        navButton(batch,"전체 선택").setOnClickListener(v->{if(!ready())return;boolean all=!entries.isEmpty();for(Row r:entries)all&=r.selected.isChecked();for(Row r:entries)r.selected.setChecked(!all);});
        navButton(batch,"선택 삭제").setOnClickListener(v->deleteSelected());
        navButton(batch,"시간 이동").setOnClickListener(v->shiftSelected());
        LinearLayout moreBatch=new LinearLayout(this);root.addView(moreBatch);navButton(moreBatch,"길이 변경").setOnClickListener(v->durationSelected());navButton(moreBatch,"날짜 복사/이동").setOnClickListener(v->transferSelected());
        travelBuffer=field(root,"일정 사이 이동 여유 (분 · 0~180)",getSharedPreferences("plan_ui",MODE_PRIVATE).getString("travel_buffer","0"),3);travelBuffer.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        exception=field(root,"휴식일·질병 등 예외 사유 (선택)","",200);watch(exception);
        rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);root.addView(rows);
        add=button(root,"계획 항목 추가");add.setOnClickListener(v->{if(ready()&&entries.size()<LIMIT){addRow(null);dirty=true;}});
        draft=button(root,"초안 저장");confirm=button(root,"계획 확정");draft.setOnClickListener(v->save(false));confirm.setOnClickListener(v->save(true));
        label(root,"종료 시간이 시작보다 이르면 다음 날까지 이어집니다. 수업·고정 일정 포함 최소 20시간 (예외 사유 허용).",14);
        request(null);
    }
    private TextView label(LinearLayout root,String s,int size){return RoutineUi.label(root,s,size);}
    private Button button(LinearLayout root,String s){return RoutineUi.button(root,s);}
    private Button navButton(LinearLayout root,String s){Button b=new Button(this);b.setText(s);RoutineUi.styleButton(b,s);RoutineUi.rowButton(root,b);return b;}
    private boolean ready(){if(busy)return false;if(!day.equals(loadedDay)||revision.isEmpty()){status.setText("먼저 최신 서버에서 날짜를 불러오세요.");return false;}return true;}
    private JSONObject obj(Object... pairs){JSONObject o=new JSONObject();try{for(int i=0;i<pairs.length;i+=2)o.put((String)pairs[i],pairs[i+1]);}catch(JSONException e){throw new IllegalArgumentException(e);}return o;}
    private EditText field(LinearLayout root,String hint,String value,int max){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(value);e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});RoutineUi.field(e);RoutineUi.append(root,e,4,6);return e;}
    private void watch(EditText e){e.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){dirty=true;}public void afterTextChanged(android.text.Editable e){}});}
    private String hm(int n){return String.format(java.util.Locale.ROOT,"%02d:%02d",n/60,n%60);}
    private int min(String s){if("24:00".equals(s))return 1440;if(!s.matches("([01][0-9]|2[0-3]):[0-5][0-9]"))throw new IllegalArgumentException("시각 형식 확인 (HH:MM)");return Integer.parseInt(s.substring(0,2))*60+Integer.parseInt(s.substring(3));}
    private void showDay(){date.setText("날짜: "+day);}
    private void choose(LocalDate selected){if(busy)return;if(dirty)new AlertDialog.Builder(this).setMessage("저장하지 않은 변경을 버릴까요?").setNegativeButton("취소",null).setPositiveButton("불러오기",(d,w)->{day=selected;showDay();request(null);}).show();else{day=selected;showDay();request(null);}}
    private int planEnd(int start,int end){if(start<0||start>=1440||end<0||end>1440)throw new IllegalArgumentException("시작/종료 시간 확인");return end<=start?end+1440:end;}
    private void pickTime(EditText e){int t=540;try{t=min(e.getText().toString())%1440;}catch(Exception ignored){}new android.app.TimePickerDialog(this,(d,h,m)->e.setText(hm(h*60+m)),t/60,t%60,true).show();}
    private void addRow(JSONObject item){
        Row r=new Row();r.root=new LinearLayout(this);r.root.setOrientation(LinearLayout.VERTICAL);RoutineUi.card(rows,r.root);
        r.root.setBackground(RoutineUi.shape(this,RoutineUi.WHITE,RoutineUi.BORDER,6));
        LinearLayout header=new LinearLayout(this);header.setGravity(android.view.Gravity.CENTER_VERTICAL);r.root.addView(header);
        r.selected=new CheckBox(this);r.selected.setContentDescription("일정 선택");header.addView(r.selected);
        r.title=new EditText(this);r.title.setSingleLine(true);r.title.setHint("일정 제목");r.title.setText(item==null?"":item.optString("title"));r.title.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100)});RoutineUi.field(r.title);
        header.addView(r.title,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout times=new LinearLayout(this);times.setGravity(android.view.Gravity.CENTER_VERTICAL);r.root.addView(times);
        int start=item==null?540:item.optInt("start"),end=item==null?600:item.optInt("end");
        r.start=timeField(times,"시작",hm(start));r.end=timeField(times,"종료",hm(end==1440?1440:end%1440));
        TextView overnight=label(r.root,"",13);
        LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);
        Button expand=button(r.root,"세부 설정 ▾");r.root.addView(details);details.setVisibility(android.view.View.GONE);
        expand.setOnClickListener(v->{if(busy)return;boolean open=details.getVisibility()!=android.view.View.VISIBLE;details.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);expand.setText(open?"세부 설정 ▴":"세부 설정 ▾");});
        r.description=DescriptionUi.field(this,details,item==null?"":item.optString("description",""));button(details,"설명 보기 / 전체 복사").setOnClickListener(v->DescriptionUi.show(this,r.title.getText().toString(),r.description.getText().toString()));watch(r.description);
        r.kind=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"일반 계획","자유 시간 (취침 집중 예외)","종일 일정"});a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);r.kind.setAdapter(a);details.addView(r.kind);r.kind.setSelection(item!=null&&"all_day".equals(item.optString("kind"))?2:item!=null&&"free".equals(item.optString("kind"))?1:0);
        r.id=item==null?java.util.UUID.randomUUID().toString().replace("-",""):item.optString("id",java.util.UUID.randomUUID().toString().replace("-",""));
        r.theme=new ThemePicker(this,details);r.theme.setThemes(themes);r.theme.select(item==null?"":item.optString("theme"));
        java.util.ArrayList<String> hs=new java.util.ArrayList<>(),hl=new java.util.ArrayList<>();hs.add("");hl.add("반복 연결 없음");for(int i=0;i<habits.length();i++){hs.add(habits.optJSONObject(i).optString("id"));hl.add(habits.optJSONObject(i).optString("title"));}
        r.habit=spinner(details,hl);r.habit.setTag(hs);r.habit.setSelection(Math.max(0,hs.indexOf(item==null?"":item.optString("habit"))));
        r.habit.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean first=true;public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){if(!first)dirty=true;first=false;}});
        java.util.ArrayList<String> gs=new java.util.ArrayList<>(),gl=new java.util.ArrayList<>();gs.add("");gl.add("하위 체크리스트 없음");for(int i=0;i<groups.length();i++){JSONObject g=groups.optJSONObject(i);gs.add(g.optString("id"));gl.add(g.optString("title")+" 체크리스트");}
        String linked=item==null?"":item.optString("routine_group");if(!gs.contains(linked)){gs.add(linked);gl.add("보관된 체크리스트");}
        r.routineGroup=spinner(details,gl);r.routineGroup.setTag(gs);r.routineGroup.setSelection(Math.max(0,gs.indexOf(linked)));
        r.routineGroup.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean first=true;public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){if(!first)dirty=true;first=false;}});
        r.lock=check(details,"일정 중 집중 모드",item!=null&&item.optBoolean("lock"));
        r.photo=check(details,"완료 후 사진 첨부 요청",item!=null&&item.optBoolean("photo"));
        r.done=check(details,"수행 완료 기록 (하루 시간표에서 처리)",item!=null&&item.optBoolean("completed"));r.done.setEnabled(false);
        r.theme.onChange(()->{JSONObject o=r.theme.options();r.lock.setChecked(o.optBoolean("lock"));r.photo.setChecked(o.optBoolean("photo"));dirty=true;});
        Runnable update=()->{
            int k=r.kind.getSelectedItemPosition();times.setVisibility(k==2?android.view.View.GONE:android.view.View.VISIBLE);
            int vis=k==0?android.view.View.VISIBLE:android.view.View.GONE;r.lock.setVisibility(vis);r.photo.setVisibility(vis);r.habit.setVisibility(vis);r.routineGroup.setVisibility(vis);r.done.setVisibility(vis);
            if(k==2){overnight.setText("종일 일정");return;}
            try{int from=min(r.start.getText().toString()),to=planEnd(from,min(r.end.getText().toString()));if(k==1&&to>1440)throw new IllegalArgumentException();
                overnight.setText((k==1?"자유 시간 · ":"")+(to>1440?"다음 날 종료 · ":"")+(to-from)/60+"시간 "+(to-from)%60+"분"+(r.done.isChecked()?" · 완료":""));}
            catch(Exception e){overnight.setText("시각 확인");}
        };
        android.text.TextWatcher timing=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){update.run();dirty=true;}public void afterTextChanged(android.text.Editable e){}};
        r.start.addTextChangedListener(timing);r.end.addTextChangedListener(timing);
        r.kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){boolean first=true;public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){update.run();if(!first)dirty=true;first=false;}});
        update.run();
        button(details,"이 항목 삭제").setOnClickListener(v->{if(!ready())return;new AlertDialog.Builder(this).setMessage("이 일정을 초안에서 삭제할까요? 기존 완료 이력은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{entries.remove(r);rows.removeView(r.root);dirty=true;}).show();});
        watch(r.title);entries.add(r);
    }
    private EditText timeField(LinearLayout row,String hint,String value){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint+" HH:MM");e.setContentDescription(hint+" 시각");e.setText(value);e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(5)});RoutineUi.field(e);
        row.addView(e,new LinearLayout.LayoutParams(0,-2,1));
        Button b=new Button(this);b.setText(hint);RoutineUi.styleButton(b,hint);row.addView(b);b.setOnClickListener(v->pickTime(e));return e;
    }
    private JSONArray items() throws JSONException{
        JSONArray a=new JSONArray();for(Row r:entries){
            String title=r.title.getText().toString().trim();int k=r.kind.getSelectedItemPosition();
            int start=k==2?0:min(r.start.getText().toString()),end=k==2?0:planEnd(start,min(r.end.getText().toString()));
            if(title.isEmpty()||(k!=2&&start>=end)||(k==1&&end>1440))throw new IllegalArgumentException("제목과 시작/종료 시각을 확인하세요.");
            java.util.List<?> ids=(java.util.List<?>)r.habit.getTag();
            a.put(obj("description",DescriptionUi.value(r.description.getText().toString()),"id",r.id,"title",title,"start",start,"end",end,"kind",k==2?"all_day":k==1?"free":"normal","theme",r.theme.selected(),"habit",ids.get(r.habit.getSelectedItemPosition()).toString(),"routine_group",((java.util.List<?>)r.routineGroup.getTag()).get(r.routineGroup.getSelectedItemPosition()).toString(),"lock",r.lock.isChecked(),"photo",r.photo.isChecked(),"completed",r.done.isChecked()));
        }return a;
    }
    private int buffer(){int n;try{n=Integer.parseInt(travelBuffer.getText().toString().trim());}catch(NumberFormatException e){throw new IllegalArgumentException("이동 여유 0~180분을 입력하세요");}if(n<0||n>180)throw new IllegalArgumentException("이동 여유 0~180분");getSharedPreferences("plan_ui",MODE_PRIVATE).edit().putString("travel_buffer",Integer.toString(n)).apply();return n;}
    private void save(boolean confirmed){
        if(!ready())return;
        try{JSONArray draftItems=items();JSONObject payload=obj("day",day.toString(),"items",draftItems,"confirmed",confirmed,"exception",exception.getText().toString().trim(),"revision",revision);
            send("/api/plans/preview",obj("day",day.toString(),"mode","check","items",draftItems,"buffer_minutes",buffer()),out->{
                int count=out.optInt("conflict_count"),travel=out.optInt("travel_count");if(count==0&&travel==0){request(payload);return;}
                JSONArray overlap=out.optJSONArray("conflicts");StringBuilder detail=new StringBuilder("시간 충돌 "+count+"건 · 이동 여유 부족 "+travel+"건. 그대로 저장할까요?");
                for(int i=0;overlap!=null&&i<Math.min(8,overlap.length());i++){JSONObject x=overlap.optJSONObject(i);detail.append("\n • ").append(x.optString("first")).append(" / ").append(x.optString("second"));}
                JSONArray gaps=out.optJSONArray("travel");for(int i=0;gaps!=null&&i<Math.min(8,gaps.length());i++){JSONObject x=gaps.optJSONObject(i);detail.append("\n • ").append(x.optString("first")).append(" → ").append(x.optString("second")).append(" · ").append(x.optInt("gap")).append("분");}
                new AlertDialog.Builder(this).setTitle("시간 충돌 / 이동 여유 확인").setMessage(detail).setNegativeButton("돌아가기",null).setPositiveButton("저장",(d,w)->request(payload)).show();
            });
        }
        catch(Exception e){status.setText(e.getMessage());}
    }
    private void enabled(android.view.View v,boolean on){v.setEnabled(on);if(v instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)v;for(int i=0;i<g.getChildCount();i++)enabled(g.getChildAt(i),on);}}
    private void setBusy(boolean v){busy=v;for(Button b:new Button[]{date,load,add,draft,confirm,today,tomorrow})b.setEnabled(!v);enabled(quick,!v);exception.setEnabled(!v);travelBuffer.setEnabled(!v);for(Row r:entries){enabled(r.root,!v);r.theme.setEnabled(!v);r.done.setEnabled(false);}}
    private void deleteSelected(){
        if(!ready())return;java.util.ArrayList<Row> picked=new java.util.ArrayList<>();for(Row r:entries)if(r.selected.isChecked())picked.add(r);
        if(picked.isEmpty()){status.setText("삭제할 일정을 선택하세요.");return;}
        new AlertDialog.Builder(this).setMessage(picked.size()+"개 일정을 초안에서 삭제할까요?").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{for(Row r:picked){entries.remove(r);rows.removeView(r.root);}dirty=true;}).show();
    }
    private void shiftSelected(){
        if(!ready())return;EditText value=new EditText(this);value.setHint("예: 30 또는 -15");value.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("선택 일정 시간 이동 (분)").setView(value).setNegativeButton("취소",null).setPositiveButton("적용",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
            try{int delta=Integer.parseInt(value.getText().toString());if(delta<-1440||delta>1440)throw new IllegalArgumentException("이동 범위 확인");
                java.util.ArrayList<Row> selected=new java.util.ArrayList<>();java.util.ArrayList<int[]> shifted=new java.util.ArrayList<>();
                for(Row r:entries)if(r.selected.isChecked()&&r.kind.getSelectedItemPosition()!=2){int a=min(r.start.getText().toString()),b=planEnd(a,min(r.end.getText().toString()));int start=a+delta,end=b+delta;if(start<0||start>=1440||end<=start||end>2879||r.kind.getSelectedItemPosition()==1&&end>1440)throw new IllegalArgumentException("날짜를 벗어나는 일정이 있어 변경하지 않았습니다.");selected.add(r);shifted.add(new int[]{start,end});}
                if(selected.isEmpty())throw new IllegalArgumentException("이동할 시간 일정을 선택하세요.");
                for(int i=0;i<selected.size();i++){Row r=selected.get(i);int[] a=shifted.get(i);r.start.setText(hm(a[0]));r.end.setText(hm(a[1]==1440?1440:a[1]%1440));}
                dirty=true;dialog.dismiss();status.setText(selected.size()+"개 시간 변경 · 충돌 확인 후 저장하세요.");
            }catch(Exception e){value.setError(e.getMessage());}
        }));dialog.show();
    }
    private void request(JSONObject change){
        String base=config.getString("address",""),key=config.getString("token","");String selected=day.toString();
        if(base.isEmpty()||key.isEmpty()){status.setText("서버 설정을 먼저 저장하세요.");return;}
        setBusy(true);status.setText("서버 연결 중…");
        worker.execute(()->{
            JSONObject p=null,s=null;JSONArray th=null,ma=null,ha=null,gr=null;String msg="조회 완료";boolean saved=false;
            try{
                if(change==null){
                    th=Api.request(this,base,key,"/api/themes",null).getJSONArray("themes");
                    ma=Api.request(this,base,key,"/api/macros",null).getJSONArray("macros");
                    ha=Api.request(this,base,key,"/api/habits",obj("day",selected)).getJSONArray("habits");
                    try{gr=Api.request(this,base,key,"/api/life/day",obj("day",selected)).getJSONArray("groups");}catch(Exception ignored){}
                    p=Api.request(this,base,key,"/api/plans/get",obj("day",selected));
                }else{p=Api.request(this,base,key,"/api/plans",change);saved=true;msg="저장 완료";}
                s=Api.request(this,base,key,"/api/plans",null);
            }catch(Exception e){msg=(saved?"저장 완료, 상태 조회 실패: ":change==null?"조회 실패: ":"저장 결과 미확인 · 다시 조회: ")+e.getMessage();}
            JSONObject plan=p,info=s;JSONArray t=th,m=ma,h=ha,g=gr;String message=msg;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;setBusy(false);if(!base.equals(config.getString("address",""))||!key.equals(config.getString("token",""))){loadedDay=null;revision="";status.setText("서버가 변경되었습니다. 다시 불러오세요.");return;}status.setText(message);
                if(t!=null)themes=t;if(m!=null)macros=m;if(h!=null)habits=h;if(g!=null)groups=g;renderQuick();
                if(plan!=null){exception.setText(plan.optString("exception"));entries.clear();rows.removeAllViews();JSONArray a=plan.optJSONArray("items");if(a!=null)for(int i=0;i<a.length();i++)addRow(a.optJSONObject(i));
                    loadedDay=LocalDate.parse(plan.optString("day"));revision=plan.optString("revision","");dirty=false;status.setText(message+" · "+(plan.optBoolean("confirmed")?"확정":"미확정 / 초안")+" · 계획 "+hm(plan.optInt("coverage"))+" / 24:00 · 미배정 "+hm(1440-plan.optInt("coverage")));}
                if(info!=null){JSONObject tt=info.optJSONObject("today"),n=info.optJSONObject("tomorrow");summary.setText("오늘 "+(tt!=null&&tt.optBoolean("confirmed")?"확정":"미확정")+" · 내일 "+(n!=null&&n.optBoolean("confirmed")?"확정":"미확정")+(info.optBoolean("needs_plan")?" · 내일 계획 등록 필요":""));}
            });
        });
    }
    private void send(String path,JSONObject payload,java.util.function.Consumer<JSONObject> action){
        if(!ready())return;String base=config.getString("address",""),token=config.getString("token","");setBusy(true);
        worker.execute(()->{JSONObject data=null;String error="";try{data=Api.request(this,base,token,path,payload);}catch(Exception e){error=e.getMessage();}JSONObject out=data;String message=error;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;setBusy(false);if(out==null){status.setText(message);return;}if(!base.equals(config.getString("address",""))||!token.equals(config.getString("token",""))){status.setText("서버가 변경되었습니다.");return;}action.accept(out);});});
    }
    private void preview(String mode,JSONObject extra){
        if(!ready())return;try{extra.put("mode",mode).put("day",day.toString()).put("items",items()).put("buffer_minutes",buffer());send("/api/plans/preview",extra,this::previewDialog);}
        catch(Exception e){status.setText(e.getMessage());}
    }
    private String stamp(int n){return (n>=1440?"다음 날 ":"")+hm(n%1440);}
    private void previewDialog(JSONObject out){
        JSONArray additions=out.optJSONArray("items"),conflicts=out.optJSONArray("conflicts"),fixed=out.optJSONArray("fixed");
        StringBuilder detail=new StringBuilder("계획 "+hm(out.optInt("coverage"))+" / 24:00 · 미배정 "+hm(1440-out.optInt("coverage"))+"\n");
        if(additions!=null&&additions.length()>0){
            detail.append("\n추가할 일정 ").append(additions.length()).append("개\n");
            for(int i=0;i<Math.min(30,additions.length());i++){JSONObject x=additions.optJSONObject(i);detail.append(" • ").append("all_day".equals(x.optString("kind"))?"종일":stamp(x.optInt("start"))+"–"+stamp(x.optInt("end"))).append(" ").append(x.optString("title"));if(x.optBoolean("lock"))detail.append(" [집중]");if(x.optBoolean("photo"))detail.append(" [사진]");detail.append("\n");}
            if(additions.length()>30)detail.append(" … 추가 ").append(additions.length()-30).append("개\n");
        }
        if(fixed!=null&&fixed.length()>0){detail.append("\n이미 반영된 고정 일정\n");for(int i=0;i<Math.min(20,fixed.length());i++){JSONObject x=fixed.optJSONObject(i);detail.append(" • ").append(stamp(x.optInt("start"))).append(" ").append(x.optString("title")).append("\n");}}
        detail.append("\n시간 충돌 ").append(out.optInt("conflict_count")).append("건\n");
        if(conflicts!=null)for(int i=0;i<Math.min(30,conflicts.length());i++){JSONObject x=conflicts.optJSONObject(i);detail.append(" • ").append(x.optString("first")).append(" / ").append(x.optString("second")).append(" (").append(stamp(x.optInt("start"))).append("–").append(stamp(x.optInt("end"))).append(")\n");}
        JSONArray travel=out.optJSONArray("travel"),notes=out.optJSONArray("notes");
        detail.append("\n이동 여유 부족 ").append(out.optInt("travel_count")).append("건\n");
        for(int i=0;travel!=null&&i<Math.min(30,travel.length());i++){JSONObject x=travel.optJSONObject(i);detail.append(" • ").append(x.optString("first")).append(" → ").append(x.optString("second")).append(" · ").append(x.optInt("gap")).append("/").append(x.optInt("required")).append("분\n");}
        for(int i=0;notes!=null&&i<Math.min(30,notes.length());i++)detail.append(" • ").append(notes.optString(i)).append("\n");
        for(String key:new String[]{"duplicates","rejected"}){JSONArray a=out.optJSONArray(key);if(a!=null&&a.length()>0){detail.append(key.equals("duplicates")?"\n동일 일정 제외: ":"\n기본 시각 충돌로 제안 제외: ");for(int i=0;i<Math.min(20,a.length());i++)detail.append(i==0?"":", ").append(a.optString(i));detail.append("\n");}}
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("계획 미리보기").setMessage(detail).setNegativeButton("닫기",null);
        if(additions!=null&&additions.length()>0)b.setPositiveButton("초안에 추가",(d,w)->{if(!ready())return;for(int i=0;i<additions.length();i++)addRow(additions.optJSONObject(i));dirty=true;status.setText("추가 완료 · 아직 서버에 저장되지 않았습니다.");});
        b.show();
    }
    private void copyDay(){
        if(!ready())return;LocalDate previous=day.minusDays(1);new DatePickerDialog(this,(d,y,m,dd)->preview("copy",obj("source_day",LocalDate.of(y,m+1,dd).toString())),previous.getYear(),previous.getMonthValue()-1,previous.getDayOfMonth()).show();
    }
    private void bulkText(){
        if(!ready())return;LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=RoutineUi.dp(this,16);root.setPadding(pad,pad,pad,pad);
        EditText input=new EditText(this);input.setMinLines(5);input.setText(bulkDraft);input.setHint("9시 수업, 12시 점심, 3시 운동 (45분)\n18:00-19:00 저녁\n종일 과제");input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);RoutineUi.field(input);RoutineUi.append(root,input,4,4);
        EditText minutes=field(root,"종료 미입력 시 기본 길이 (분)","60",4);minutes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        RoutineUi.label(root,"쉼표나 줄바꿈으로 구분. 날짜는 현재 선택 날짜와 일치해야 합니다. 오전/오후 명시 또는 24시간제를 권장합니다.",13);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("여러 일정 빠른 입력").setView(root).setNegativeButton("취소",null).setPositiveButton("미리보기",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{try{int duration=Integer.parseInt(minutes.getText().toString());if(duration<1||duration>1440)throw new IllegalArgumentException();bulkDraft=input.getText().toString();d.dismiss();preview("natural",obj("text",bulkDraft,"default_duration",duration));}catch(RuntimeException e){minutes.setError("1~1440분");}}));d.show();
    }
    private void durationSelected(){
        if(!ready())return;EditText value=new EditText(this);value.setHint("소요 시간 (분)");value.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("선택 일정 길이 변경").setView(value).setNegativeButton("취소",null).setPositiveButton("적용",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{try{
            int length=Integer.parseInt(value.getText().toString());if(length<1||length>1440)throw new IllegalArgumentException("1~1440분 입력");
            java.util.ArrayList<Row> chosen=new java.util.ArrayList<>();java.util.ArrayList<Integer> ends=new java.util.ArrayList<>();
            for(Row r:entries)if(r.selected.isChecked()&&r.kind.getSelectedItemPosition()!=2){int a=min(r.start.getText().toString());int e=a+length;if(a>=1440||e>2879||r.kind.getSelectedItemPosition()==1&&e>1440)throw new IllegalArgumentException("날짜 범위 또는 자유 시간 확인");chosen.add(r);ends.add(e);}
            if(chosen.isEmpty())throw new IllegalArgumentException("시간 일정을 선택하세요");
            for(int i=0;i<chosen.size();i++){int e=ends.get(i);chosen.get(i).end.setText(hm(e==1440?1440:e%1440));}dirty=true;dialog.dismiss();status.setText(chosen.size()+"개 길이 변경 · 충돌 확인 후 저장하세요.");
        }catch(RuntimeException e){value.setError(e.getMessage());}}));dialog.show();
    }
    private void transferSelected(){
        if(!ready())return;if(dirty){status.setText("먼저 현재 변경사항을 초안 저장하세요.");return;}
        JSONArray ids=new JSONArray();for(Row r:entries)if(r.selected.isChecked())ids.put(r.id);
        if(ids.length()==0){status.setText("날짜를 변경할 일정을 선택하세요.");return;}
        LocalDate target=day.plusDays(1);
        new DatePickerDialog(this,(d,y,m,dd)->{
            LocalDate to=LocalDate.of(y,m+1,dd);
            new AlertDialog.Builder(this).setTitle(to+" · 선택 "+ids.length()+"개").setItems(new String[]{"복사 · 원본 유지","이동 · 원본에서 제거"},(a,which)->{
                try{
                    JSONObject payload=obj("day",day.toString(),"target_day",to.toString(),"ids",ids,"revision",revision,"move",which==1,"action","preview","buffer_minutes",buffer());
                    send("/api/plans/transfer",payload,out->{
                        JSONArray additions=out.optJSONArray("items"),conflicts=out.optJSONArray("conflicts"),travel=out.optJSONArray("travel");
                        int n=additions==null?0:additions.length(),c=out.optInt("conflict_count"),t=out.optInt("travel_count");
                        StringBuilder info=new StringBuilder((which==1?"이동":"복사")+" "+n+"개 · 시간 충돌 "+c+"건 · 이동 여유 부족 "+t+"건\n변경된 날짜 계획은 미확정 초안이 됩니다.\n");
                        for(int i=0;additions!=null&&i<Math.min(25,n);i++)info.append(" • ").append(additions.optJSONObject(i).optString("title")).append("\n");
                        for(int i=0;conflicts!=null&&i<Math.min(8,conflicts.length());i++){JSONObject x=conflicts.optJSONObject(i);info.append("겹침: ").append(x.optString("first")).append(" / ").append(x.optString("second")).append("\n");}
                        for(int i=0;travel!=null&&i<Math.min(8,travel.length());i++){JSONObject x=travel.optJSONObject(i);info.append("여유: ").append(x.optString("first")).append(" → ").append(x.optString("second")).append(" ").append(x.optInt("gap")).append("분\n");}
                        if(out.optJSONArray("duplicates")!=null&&out.optJSONArray("duplicates").length()>0)info.append("동일 일정 제외 ").append(out.optJSONArray("duplicates").length()).append("개");
                        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("날짜 변경 미리보기").setMessage(info).setNegativeButton("닫기",null);
                        if(n>0)dialog.setPositiveButton("적용",(a1,b1)->{try{payload.put("action","apply").put("target_revision",out.optString("target_revision")).put("accept_conflicts",c>0||t>0);send("/api/plans/transfer",payload,result->{day=to;showDay();dirty=false;request(null);});}catch(JSONException e){status.setText("날짜 변경 요청 실패");}});dialog.show();
                    });
                }catch(RuntimeException e){status.setText(e.getMessage());}
            }).setNegativeButton("취소",null).show();
        },target.getYear(),target.getMonthValue()-1,target.getDayOfMonth()).show();
    }
    private void saveTemplate(){
        if(!ready())return;EditText name=new EditText(this);name.setSingleLine(true);name.setHint("예: 평일, 주말");new AlertDialog.Builder(this).setTitle("현재 계획을 템플릿으로 저장").setView(name).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{try{send("/api/plans/templates",obj("action","save","name",name.getText().toString(),"items",items()),x->status.setText("템플릿 저장 완료"));}catch(Exception e){status.setText(e.getMessage());}}).show();
    }
    private void chooseTemplate(boolean delete){
        send("/api/plans/templates",null,out->{JSONArray a=out.optJSONArray("templates");if(a==null||a.length()==0){status.setText("저장한 템플릿이 없습니다.");return;}String[] labels=new String[a.length()];for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);labels[i]=x.optString("name")+" · "+x.optInt("count")+"개";}
            new AlertDialog.Builder(this).setTitle(delete?"삭제할 템플릿":"불러올 템플릿").setItems(labels,(d,w)->{String id=a.optJSONObject(w).optString("id");if(!delete)preview("template",obj("id",id));else new AlertDialog.Builder(this).setMessage("템플릿만 삭제할까요? 기존 일정은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(dd,ww)->send("/api/plans/templates",obj("action","delete","id",id),x->status.setText("템플릿 삭제 완료"))).show();}).setNegativeButton("닫기",null).show();});
    }
    private Spinner spinner(LinearLayout root,java.util.ArrayList<String> values){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);root.addView(s);return s;}
    private CheckBox check(LinearLayout root,String text,boolean value){CheckBox c=new CheckBox(this);c.setText(text);c.setChecked(value);root.addView(c);c.setOnCheckedChangeListener((v,x)->dirty=true);return c;}
    private JSONObject options(String name){String[] parts=name.split(" / ",2);for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t.optString("name").equals(parts[0])){JSONObject o=t.optJSONObject("options");if(o!=null){JSONObject v=o.optJSONObject(parts[parts.length-1]);if(v!=null)return v;}}}return new JSONObject();}
    private void renderQuick(){
        quick.removeAllViews();label(quick,"빠른 계획",18);
        LinearLayout first=new LinearLayout(this);quick.addView(first);navButton(first,"날짜 복사").setOnClickListener(v->copyDay());navButton(first,"문장 입력").setOnClickListener(v->bulkText());navButton(first,"자동 초안").setOnClickListener(v->preview("suggest",new JSONObject()));
        LinearLayout second=new LinearLayout(this);quick.addView(second);navButton(second,"템플릿 저장").setOnClickListener(v->saveTemplate());navButton(second,"불러오기").setOnClickListener(v->chooseTemplate(false));navButton(second,"템플릿 삭제").setOnClickListener(v->chooseTemplate(true));
        button(quick,"고정 일정 / 시간 충돌 확인").setOnClickListener(v->preview("check",new JSONObject()));
        LinearLayout more=new LinearLayout(this);more.setOrientation(LinearLayout.VERTICAL);Button toggle=button(quick,"매크로 / 반복 할 일 ▾");quick.addView(more);more.setVisibility(android.view.View.GONE);
        toggle.setOnClickListener(v->{boolean open=more.getVisibility()!=android.view.View.VISIBLE;more.setVisibility(open?android.view.View.VISIBLE:android.view.View.GONE);toggle.setText(open?"매크로 / 반복 할 일 ▴":"매크로 / 반복 할 일 ▾");});
        for(int i=0;i<macros.length();i++){JSONObject m=macros.optJSONObject(i);button(more,m.optString("title")+" · "+hm(m.optInt("start"))).setOnClickListener(v->{if(!ready()||entries.size()>=LIMIT)return;JSONObject o=options(m.optString("theme"));addRow(obj("title",m.optString("title"),"theme",m.optString("theme"),"habit",m.optString("habit"),"routine_group",m.optString("routine_group"),"start",m.optInt("start"),"end",m.optInt("start")+m.optInt("duration"),"lock",o.optBoolean("lock"),"photo",o.optBoolean("photo")));dirty=true;});}
        for(int i=0;i<habits.length();i++){JSONObject h=habits.optJSONObject(i);if(h.optBoolean("enabled"))label(more,h.optString("title")+" · "+("required".equals(h.optString("state"))?"필수 추가":"recommended".equals(h.optString("state"))?"추가 권장":"정상")+" · 경과 "+h.optInt("age")+"일",14);}
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
