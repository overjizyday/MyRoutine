package com.myroutine.app;

import android.app.*;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.os.*;
import android.text.InputFilter;
import android.text.InputType;
import android.view.WindowInsets;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;

public class BlockActivity extends Activity {
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter FMT=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String[] REPEATS={"once","daily","weekly","weekdays","yearly"};
    private static final String[] LABELS={"한 번","매일","매주","평일","매년 (종일)"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private EditText title,priority;
    private ThemePicker themePicker; private Button endButton,periodEnd; private int length=60;
    private Spinner repeat; private Switch allDay,lock,photo,dday;private EditText days;
    private Button date,time,save,reset,refresh;
    private TextView status,current;
    private LinearLayout list;
    private LocalDateTime start;
    private String editing;
    private boolean busy;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);
        scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((v,insets)->{
                Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
            });scroll.requestApplyInsets();
        }
        label(root,"일정 추가 / 수정 · KST",24);
        button(root,"뒤로").setOnClickListener(v->finish());
        current=label(root,"현재 시간 블록 확인 중",18);
        label(root,"일정 시작 시 자동 안내됩니다.",15);
        title=field(root,"일정 이름",100,false);themePicker=new ThemePicker(this,root);
        date=button(root,"");time=button(root,"");
        date.setOnClickListener(v->new DatePickerDialog(this,(d,y,m,day)->{
            start=LocalDateTime.of(LocalDate.of(y,m+1,day),start.toLocalTime());showTime();
        },start.getYear(),start.getMonthValue()-1,start.getDayOfMonth()).show());
        time.setOnClickListener(v->new TimePickerDialog(this,(d,h,m)->{
            start=LocalDateTime.of(start.toLocalDate(),LocalTime.of(h,m));showTime();
        },start.getHour(),start.getMinute(),true).show());
        endButton=button(root,"종료 시각");endButton.setOnClickListener(v->{LocalTime end=start.plusMinutes(length).toLocalTime();new TimePickerDialog(this,(d,h,m)->{int diff=h*60+m-start.getHour()*60-start.getMinute();length=diff<=0?diff+1440:diff;showTime();},end.getHour(),end.getMinute(),true).show();});
        allDay=new Switch(this);allDay.setText("종일 / 기간 일정");root.addView(allDay);
        days=field(root,"기간(일)",3,true);days.setText("1");days.setVisibility(android.view.View.GONE);
        periodEnd=button(root,"종료 날짜");periodEnd.setOnClickListener(v->{LocalDate end=start.toLocalDate().plusDays(Integer.parseInt(days.getText().toString())-1);new DatePickerDialog(this,(d,y,m,day)->{long count=java.time.temporal.ChronoUnit.DAYS.between(start.toLocalDate(),LocalDate.of(y,m+1,day))+1;if(count<1||count>366){status.setText("기간은 1~366일로 선택하세요.");return;}days.setText(String.valueOf(count));showTime();},end.getYear(),end.getMonthValue()-1,end.getDayOfMonth()).show();});
        lock=new Switch(this);lock.setText("일정 중 집중 모드");root.addView(lock);
        photo=new Switch(this);photo.setText("완료 후 사진 첨부 요청");root.addView(photo);
        dday=new Switch(this);dday.setText("D-Day 항상 표시하기");root.addView(dday);
        themePicker.onChange(()->{if(editing==null){JSONObject o=themePicker.options();lock.setChecked(o.optBoolean("lock",themePicker.selected().equals(getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE).getString("theme","공부"))||themePicker.selected().startsWith(getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE).getString("theme","공부")+" / ")));photo.setChecked(o.optBoolean("photo"));}});
        allDay.setOnCheckedChangeListener((v,x)->{visibility();if(repeat!=null)repeat.setSelection(0);if(start!=null)showTime();});
        Button advanced=button(root,"고급 설정");priority=field(root,"겹칠 때 우선순위 (0~9)",1,true);priority.setVisibility(android.view.View.GONE);advanced.setOnClickListener(v->priority.setVisibility(priority.getVisibility()==android.view.View.GONE?android.view.View.VISIBLE:android.view.View.GONE));
        repeat=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);repeat.setAdapter(adapter);RoutineUi.spinner(repeat);RoutineUi.append(root,repeat,4,6);
        save=button(root,"일정 저장");reset=button(root,"새 일정");refresh=button(root,"새로고침");
        status=label(root,"",15);label(root,"등록된 일정",20);
        list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);root.addView(list);
        save.setOnClickListener(v->save());reset.setOnClickListener(v->reset());refresh.setOnClickListener(v->request(null,null,"조회 완료",false));
        reset();request(null,null,"조회 완료",false);
    }
    private TextView label(LinearLayout parent,String text,int size){return RoutineUi.label(parent,text,size);}
    private Button button(LinearLayout parent,String text){return RoutineUi.button(parent,text);}
    private EditText field(LinearLayout parent,String hint,int max,boolean number){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);
        e.setInputType(number?InputType.TYPE_CLASS_NUMBER:InputType.TYPE_CLASS_TEXT);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});RoutineUi.field(e);RoutineUi.append(parent,e,4,6);return e;
    }
    private void visibility(){boolean a=allDay.isChecked();int v=a?android.view.View.GONE:android.view.View.VISIBLE;time.setVisibility(v);endButton.setVisibility(v);lock.setVisibility(v);photo.setVisibility(v);days.setVisibility(android.view.View.GONE);periodEnd.setVisibility(a?android.view.View.VISIBLE:android.view.View.GONE);dday.setVisibility(a?android.view.View.VISIBLE:android.view.View.GONE);}
    private void showTime(){periodEnd.setText("종료 날짜 (포함): "+start.toLocalDate().plusDays(Integer.parseInt(days.getText().toString())-1));date.setText("시작 날짜: "+start.toLocalDate());time.setText("시작 시각: "+start.toLocalTime());endButton.setText("종료 시각: "+start.plusMinutes(length).toLocalTime()+(start.plusMinutes(length).toLocalDate().isAfter(start.toLocalDate())?" (다음 날)":""));}
    private void reset(){
        editing=null;allDay.setChecked(false);dday.setChecked(false);days.setText("1");visibility();themePicker.recent(config.getString("lastTheme",""));title.setText("");length=60;priority.setText("0");repeat.setSelection(0);
        start=LocalDateTime.now(KST).withSecond(0).withNano(0);String day=getIntent().getStringExtra("day");if(day!=null){try{start=LocalDateTime.of(LocalDate.parse(day),LocalTime.of(9,0));}catch(Exception ignored){}}showTime();save.setText("일정 저장");
    }
    private void edit(JSONObject b){
        if(busy)return;editing=b.optString("id");themePicker.select(b.optString("theme"));title.setText(b.optString("title"));allDay.setChecked(b.optBoolean("all_day"));days.setText(String.valueOf(Math.max(1,b.optInt("duration")/86400)));lock.setChecked(b.isNull("lock")?themePicker.options().optBoolean("lock"):b.optBoolean("lock"));photo.setChecked(b.optBoolean("photo"));dday.setChecked(b.optBoolean("dday"));visibility();
        length=allDay.isChecked()?60:b.optInt("duration")/60;priority.setText(String.valueOf(b.optInt("priority")));
        start=LocalDateTime.ofInstant(Instant.ofEpochSecond(b.optLong("start_at")),KST);showTime();
        for(int i=0;i<REPEATS.length;i++)if(REPEATS[i].equals(b.optString("repeat")))repeat.setSelection(i);
        save.setText("수정 저장");status.setText("상단 입력란에서 수정하세요.");
    }
    private void save(){
        try{
            String t=themePicker.selected(),n=title.getText().toString().trim();
            if(t.isEmpty()||n.isEmpty())throw new IllegalArgumentException("테마와 제목을 입력하세요.");
            int p=Integer.parseInt(priority.getText().toString());
            if(length<1||length>1440||p<0||p>9)throw new IllegalArgumentException("길이 또는 우선순위 범위를 확인하세요.");
            boolean whole=allDay.isChecked();int count=whole?Integer.parseInt(days.getText().toString()):1;
            String mode=REPEATS[repeat.getSelectedItemPosition()];
            if(count<1||count>366||(whole&&!mode.equals("once")&&!mode.equals("yearly"))||(!whole&&mode.equals("yearly")))throw new IllegalArgumentException("종일 기간 또는 반복 확인");
            long begin=(whole?start.toLocalDate().atStartOfDay():start).atZone(KST).toEpochSecond();
            JSONObject data=new JSONObject().put("theme",t).put("title",n).put("start_at",begin)
                .put("duration",whole?count*86400:length*60).put("repeat",mode).put("priority",p).put("all_day",whole).put("dday",whole&&dday.isChecked()).put("lock",!whole&&lock.isChecked()).put("photo",!whole&&photo.isChecked());
            if(editing!=null)data.put("id",editing);
            config.edit().putString("lastTheme",t).apply();request("/api/blocks",data,"저장 완료",true);
        }catch(Exception e){status.setText("입력 확인: "+e.getMessage());}
    }
    private void request(String path,JSONObject data,String ok,boolean clear){
        if(busy)return;
        String base=config.getString("address",""),key=config.getString("token","");
        if(base.isEmpty()||key.isEmpty()){status.setText("메인 화면에서 서버 설정을 저장하세요.");return;}
        busy=true;save.setEnabled(false);reset.setEnabled(false);refresh.setEnabled(false);status.setText("서버 연결 중…");
        worker.execute(()->{
            JSONObject result=null;String msg=ok;boolean saved=false;
            try{
                if(path!=null){Api.request(this,base,key,path,data);saved=true;}
                result=Api.request(this,base,key,"/api/blocks",null);
                result.put("themes",Api.request(this,base,key,"/api/themes",null).getJSONArray("themes"));
            }catch(Exception e){msg=(saved?"변경 완료, 조회 실패: ":path==null?"조회 실패: ":"변경 결과 미확인. 새로고침 후 확인: ")+e.getMessage();}
            JSONObject out=result;String message=msg;boolean didSave=saved;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                busy=false;save.setEnabled(true);reset.setEnabled(true);refresh.setEnabled(true);status.setText(message);
                if(clear&&didSave)reset();
                if(out!=null){themePicker.setThemes(out.optJSONArray("themes"));render(out);}
            });
        });
    }
    private String format(long t){return Instant.ofEpochSecond(t).atZone(KST).format(FMT);}
    private void render(JSONObject data){
        JSONObject active=data.optJSONObject("active");
        current.setText(active==null?"현재 활성 블록 없음":"현재: "+active.optString("theme")+" · "+active.optString("title")+" / "+format(active.optLong("occurrence_end"))+"까지");
        list.removeAllViews();JSONArray blocks=data.optJSONArray("blocks");
        if(blocks==null||blocks.length()==0){label(list,"등록된 일정이 없습니다.",15);return;}
        for(int i=0;i<blocks.length();i++){
            JSONObject b=blocks.optJSONObject(i);if(b==null)continue;
            if(b.optString("id").equals(getIntent().getStringExtra("editId"))){getIntent().removeExtra("editId");edit(b);}
            LinearLayout card=RoutineUi.card(list);label(card,b.optString("theme")+" · "+b.optString("title"),18);
            String mode=b.optString("repeat");for(int j=0;j<REPEATS.length;j++)if(REPEATS[j].equals(mode)){mode=LABELS[j];break;}
            long begin=b.optLong("start_at");label(card,(b.optBoolean("all_day")?Instant.ofEpochSecond(begin).atZone(KST).toLocalDate()+" · 종일 "+b.optInt("duration")/86400+"일":format(begin)+" ~ "+format(begin+b.optInt("duration")))+" · "+mode+(b.optBoolean("dday")?" · D-Day 표시":"")+" · 우선순위 "+b.optInt("priority"),14);
            button(card,"수정").setOnClickListener(v->edit(b));
            button(card,"삭제").setOnClickListener(v->{if(busy)return;new AlertDialog.Builder(this).setMessage("이 시간 블록을 삭제할까요?")
                .setNegativeButton("아니오",null).setPositiveButton("삭제",(d,w)->{
                    try{request("/api/blocks/delete",new JSONObject().put("id",b.optString("id")),"삭제 완료",b.optString("id").equals(editing));}
                    catch(Exception e){status.setText(e.getMessage());}
                }).show();});
        }
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
