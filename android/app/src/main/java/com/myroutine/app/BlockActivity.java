package com.myroutine.app;

import android.app.*;
import android.content.SharedPreferences;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import java.io.*;
import java.nio.charset.StandardCharsets;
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
    private static final String[] REPEATS={"once","daily","weekly","weekdays","yearly","lunar_yearly"};
    private static final String[] LABELS={"한 번","매일","매주","평일","매년 양력 (종일)","매년 음력 (종일)"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private EditText title,priority,description;
    private ThemePicker themePicker; private Button endButton,periodEnd; private int length=60;
    private Spinner repeat,routineGroup;private JSONArray routineGroups=new JSONArray(); private Switch allDay,lock,photo,dday,lunarLeap;private EditText days,lunarMonth,lunarDay;private LinearLayout lunarFields,ddayFields;private SeekBar ddaySeek;private TextView ddayLead;private String exportFormat="json";private static final int EXPORT=81,IMPORT=82;
    private Button date,time,save,reset,refresh;
    private TextView status,current;
    private LinearLayout list;
    private LocalDateTime start;
    private String editing;
    private boolean busy;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);if(state!=null)exportFormat=state.getString("exportFormat","json");config=getSharedPreferences("config",MODE_PRIVATE);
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
        title=field(root,"일정 이름",100,false);description=DescriptionUi.field(this,root,"");button(root,"설명 보기 / 복사").setOnClickListener(v->DescriptionUi.show(this,title.getText().toString(),description.getText().toString()));themePicker=new ThemePicker(this,root);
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
        ddayFields=new LinearLayout(this);ddayFields.setOrientation(LinearLayout.VERTICAL);root.addView(ddayFields);
        ddayLead=label(ddayFields,"표시 시작: 30일 전",15);
        ddaySeek=new SeekBar(this);ddaySeek.setMax(3660);ddaySeek.setProgress(30);ddayFields.addView(ddaySeek);
        ddaySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int v,boolean user){ddayLead.setText("표시 시작: "+v+"일 전");}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        LinearLayout presets=new LinearLayout(this);ddayFields.addView(presets);
        for(int n:new int[]{30,90,365}){Button x=new Button(this);x.setText(n+"일");RoutineUi.styleButton(x,"");RoutineUi.rowButton(presets,x);x.setOnClickListener(v->ddaySeek.setProgress(n));}
        button(ddayFields,"정확한 일수 입력").setOnClickListener(v->{EditText input=new EditText(this);input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setText(String.valueOf(ddaySeek.getProgress()));AlertDialog d=new AlertDialog.Builder(this).setTitle("표시 시작 일수 (0~3660)").setView(input).setNegativeButton("취소",null).setPositiveButton("확인",(dialog,w)->{try{int n=Integer.parseInt(input.getText().toString());if(n<0||n>3660)throw new IllegalArgumentException();ddaySeek.setProgress(n);}catch(Exception e){status.setText("0~3660일로 입력하세요.");}}).create();d.show();});
        dday.setOnCheckedChangeListener((v,x)->visibility());
        lunarFields=new LinearLayout(this);lunarFields.setOrientation(LinearLayout.VERTICAL);root.addView(lunarFields);
        label(lunarFields,"음력 생일: 월과 일 입력 (평달 기본)",15);
        lunarMonth=field(lunarFields,"음력 월 (1~12)",2,true);lunarMonth.setText("1");
        lunarDay=field(lunarFields,"음력 일 (1~30)",2,true);lunarDay.setText("1");
        lunarLeap=new Switch(this);lunarLeap.setText("윤달일 때만 반복");lunarFields.addView(lunarLeap);
        label(lunarFields,"시작 날짜는 적용 시작일(양력)입니다. 음력 날짜는 서버에서 자동 계산합니다.",13);
        themePicker.onChange(()->{if(editing==null){JSONObject o=themePicker.options();lock.setChecked(o.optBoolean("lock",themePicker.selected().equals(getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE).getString("theme","공부"))||themePicker.selected().startsWith(getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE).getString("theme","공부")+" / ")));photo.setChecked(o.optBoolean("photo"));}});
        allDay.setOnCheckedChangeListener((v,x)->{visibility();if(repeat!=null)repeat.setSelection(0);if(start!=null)showTime();});
        Button advanced=button(root,"고급 설정");priority=field(root,"겹칠 때 우선순위 (0~9)",1,true);priority.setVisibility(android.view.View.GONE);advanced.setOnClickListener(v->priority.setVisibility(priority.getVisibility()==android.view.View.GONE?android.view.View.VISIBLE:android.view.View.GONE));
        repeat=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);repeat.setAdapter(adapter);RoutineUi.spinner(repeat);RoutineUi.append(root,repeat,4,6);
        repeat.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){visibility();if(start!=null)showTime();}});
        label(root,"하위 체크리스트",15);routineGroup=new Spinner(this);RoutineUi.spinner(routineGroup);RoutineUi.append(root,routineGroup,4,6);RoutineLinkPicker.bind(routineGroup,routineGroups,"");label(root,"반복 일정은 회차 시작 날짜마다 같은 그룹의 체크 기록을 사용합니다.",13);
        save=button(root,"일정 저장");reset=button(root,"새 일정");refresh=button(root,"새로고침");
        status=label(root,"",15);button(root,"일정 내보내기 (JSON / ICS)").setOnClickListener(v->chooseExport());button(root,"일정 가져오기 (JSON / ICS)").setOnClickListener(v->chooseImport());button(root,"캘린더 / 가져온 브랜치").setOnClickListener(v->startActivity(new Intent(this,CalendarActivity.class)));label(root,"등록된 일정",20);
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
    private void visibility(){boolean a=allDay.isChecked();int v=a?android.view.View.GONE:android.view.View.VISIBLE;time.setVisibility(v);endButton.setVisibility(v);lock.setVisibility(v);photo.setVisibility(v);days.setVisibility(android.view.View.GONE);periodEnd.setVisibility(a?android.view.View.VISIBLE:android.view.View.GONE);dday.setVisibility(a?View.VISIBLE:View.GONE);if(ddayFields!=null)ddayFields.setVisibility(a&&dday.isChecked()?View.VISIBLE:View.GONE);if(lunarFields!=null)lunarFields.setVisibility(a&&repeat!=null&&repeat.getSelectedItemPosition()==5?View.VISIBLE:View.GONE);}
    private void showTime(){periodEnd.setText("종료 날짜 (포함): "+start.toLocalDate().plusDays(Integer.parseInt(days.getText().toString())-1));date.setText((repeat!=null&&repeat.getSelectedItemPosition()==5?"적용 시작일 (양력): ":"시작 날짜: ")+start.toLocalDate());time.setText("시작 시각: "+start.toLocalTime());endButton.setText("종료 시각: "+start.plusMinutes(length).toLocalTime()+(start.plusMinutes(length).toLocalDate().isAfter(start.toLocalDate())?" (다음 날)":"")+" · "+length/60+"시간 "+length%60+"분");}
    private void reset(){
        editing=null;RoutineLinkPicker.bind(routineGroup,routineGroups,"");allDay.setChecked(false);dday.setChecked(false);ddaySeek.setProgress(30);lunarMonth.setText("1");lunarDay.setText("1");lunarLeap.setChecked(false);days.setText("1");visibility();themePicker.recent(config.getString("lastTheme",""));title.setText("");description.setText("");length=60;priority.setText("0");repeat.setSelection(0);
        start=LocalDateTime.now(KST).withSecond(0).withNano(0);String day=getIntent().getStringExtra("day");if(day!=null){try{start=LocalDateTime.of(LocalDate.parse(day),LocalTime.of(9,0));}catch(Exception ignored){}}showTime();save.setText("일정 저장");
    }
    private void edit(JSONObject b){
        if(busy)return;editing=b.optString("id");RoutineLinkPicker.bind(routineGroup,routineGroups,b.optString("routine_group",""));themePicker.select(b.optString("theme"));title.setText(b.optString("title"));description.setText(b.optString("description",""));allDay.setChecked(b.optBoolean("all_day"));days.setText(String.valueOf(Math.max(1,b.optInt("duration")/86400)));lock.setChecked(b.isNull("lock")?themePicker.options().optBoolean("lock"):b.optBoolean("lock"));photo.setChecked(b.optBoolean("photo"));dday.setChecked(b.optBoolean("dday"));ddaySeek.setProgress(b.optInt("dday_days",30));lunarMonth.setText(String.valueOf(Math.max(1,b.optInt("lunar_month",1))));lunarDay.setText(String.valueOf(Math.max(1,b.optInt("lunar_day",1))));lunarLeap.setChecked(b.optBoolean("lunar_leap"));visibility();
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
            if(count<1||count>366||(whole&&!mode.equals("once")&&!mode.equals("yearly")&&!mode.equals("lunar_yearly"))||(!whole&&(mode.equals("yearly")||mode.equals("lunar_yearly"))))throw new IllegalArgumentException("종일 기간 또는 반복 확인");
            long begin=(whole?start.toLocalDate().atStartOfDay():start).atZone(KST).toEpochSecond();
            JSONObject data=new JSONObject().put("description",DescriptionUi.value(description.getText().toString())).put("theme",t).put("title",n).put("start_at",begin)
                .put("routine_group",RoutineLinkPicker.value(routineGroup)).put("duration",whole?count*86400:length*60).put("repeat",mode).put("priority",p).put("all_day",whole).put("dday",whole&&dday.isChecked()).put("dday_days",ddaySeek.getProgress()).put("lock",!whole&&lock.isChecked()).put("photo",!whole&&photo.isChecked());
            if(mode.equals("lunar_yearly"))data.put("lunar_month",Integer.parseInt(lunarMonth.getText().toString())).put("lunar_day",Integer.parseInt(lunarDay.getText().toString())).put("lunar_leap",lunarLeap.isChecked());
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
                try{result.put("routine_groups",Api.request(this,base,key,"/api/life/groups",null).getJSONArray("groups"));}catch(Exception ignored){}
            }catch(Exception e){msg=(saved?"변경 완료, 조회 실패: ":path==null?"조회 실패: ":"변경 결과 미확인. 새로고침 후 확인: ")+e.getMessage();}
            JSONObject out=result;String message=msg;boolean didSave=saved;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                busy=false;save.setEnabled(true);reset.setEnabled(true);refresh.setEnabled(true);status.setText(message);
                if(clear&&didSave)reset();
                if(out!=null){themePicker.setThemes(out.optJSONArray("themes"));if(out.has("routine_groups")){String chosen=RoutineLinkPicker.value(routineGroup);routineGroups=out.optJSONArray("routine_groups");RoutineLinkPicker.bind(routineGroup,routineGroups,chosen);}render(out);}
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
            long begin=b.optLong("start_at");label(card,(b.optBoolean("all_day")?Instant.ofEpochSecond(begin).atZone(KST).toLocalDate()+" · 종일 "+b.optInt("duration")/86400+"일":format(begin)+" ~ "+format(begin+b.optInt("duration")))+" · "+mode+(b.optString("repeat").equals("lunar_yearly")?" · 음력 "+b.optInt("lunar_month")+"월 "+b.optInt("lunar_day")+"일"+(b.optBoolean("lunar_leap")?" 윤달":""):"")+(b.optBoolean("dday")?" · D-"+b.optInt("dday_days",30)+"부터":"")+" · 우선순위 "+b.optInt("priority"),14);
            if(!b.optString("routine_group").isEmpty())label(card,"하위 체크리스트 연결됨",13);
            DescriptionUi.button(this,card,b);
            button(card,"수정").setOnClickListener(v->edit(b));
            button(card,"삭제").setOnClickListener(v->{if(busy)return;new AlertDialog.Builder(this).setMessage("이 시간 블록을 삭제할까요?")
                .setNegativeButton("아니오",null).setPositiveButton("삭제",(d,w)->{
                    try{request("/api/blocks/delete",new JSONObject().put("id",b.optString("id")),"삭제 완료",b.optString("id").equals(editing));}
                    catch(Exception e){status.setText(e.getMessage());}
                }).show();});
        }
    }
    private String fileName(Uri uri){
        try(android.database.Cursor c=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst())return c.getString(0);
        }catch(Exception ignored){}
        return "가져온 일정";
    }
    private void chooseExport(){
        if(busy)return;new AlertDialog.Builder(this).setTitle("내보내기 형식").setItems(new String[]{"MyRoutine JSON (권장)","iCalendar (.ics)"},(d,w)->{
            exportFormat=w==0?"json":"ics";Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(w==0?"application/json":"text/calendar").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"MyRoutine-calendar."+exportFormat);
            startActivityForResult(i,EXPORT);
        }).show();
    }
    private void chooseImport(){
        if(busy)return;new AlertDialog.Builder(this).setTitle("일정 가져오기").setMessage("가져온 파일을 별도 캘린더 브랜치에 저장합니다. 검토 후 직접 병합할 때만 메인 일정에 추가됩니다.").setNegativeButton("취소",null).setPositiveButton("파일 선택",(d,w)->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,IMPORT);
        }).show();
    }
    @Override protected void onSaveInstanceState(Bundle s){super.onSaveInstanceState(s);s.putString("exportFormat",exportFormat);}
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);if(result!=RESULT_OK||data==null||data.getData()==null||(req!=IMPORT&&req!=EXPORT)||busy)return;
        Uri uri=data.getData();String format=exportFormat,base=config.getString("address",""),token=config.getString("token","");
        if(base.isEmpty()||token.isEmpty()){status.setText("서버 연결 필요");return;}
        busy=true;save.setEnabled(false);refresh.setEnabled(false);reset.setEnabled(false);status.setText(req==EXPORT?"일정 파일 저장 중":"일정 가져오는 중");
        worker.execute(()->{
            String message;boolean imported=false;String importedBranch="",importedDay="";
            try{
                if(req==EXPORT){
                    JSONObject response=Api.request(this,base,token,"/api/calendar/export",new JSONObject().put("format",format));
                    byte[] content=response.getString("content").getBytes(StandardCharsets.UTF_8);
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("파일 열기 실패");out.write(content);}
                    message="내보내기 완료 · "+format.toUpperCase(java.util.Locale.ROOT);
                }else{
                    ByteArrayOutputStream out=new ByteArrayOutputStream();try(InputStream in=getContentResolver().openInputStream(uri)){
                        if(in==null)throw new IOException("파일 열기 실패");byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){if(out.size()+n>5*1024*1024)throw new IOException("5MB 이하 파일만 지원");out.write(buf,0,n);}
                    }
                    String content=new String(out.toByteArray(),StandardCharsets.UTF_8);if(content.startsWith("\ufeff"))content=content.substring(1);
                    String type=content.trim().startsWith("{")?"json":"ics";
                    JSONObject response=Api.request(this,base,token,"/api/calendar/import",new JSONObject().put("format",type).put("content",content).put("name",fileName(uri)));
                    importedBranch=response.getString("id");importedDay=response.getString("first_day");message="검토 브랜치 생성: 일정 "+response.optInt("blocks")+"개, 하루 계획 "+response.optInt("plans")+"일, 수업 "+response.optInt("classes")+"개 · 미지원 "+response.optInt("skipped");
                    JSONArray warnings=response.optJSONArray("warnings");if(warnings!=null&&warnings.length()>0)message+="\n"+warnings.toString();
                    imported=true;
                }
            }catch(Exception e){message="파일 처리 실패: "+e.getMessage();}
            String msg=message,branch=importedBranch,day=importedDay;boolean reload=imported;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;save.setEnabled(true);refresh.setEnabled(true);reset.setEnabled(true);status.setText(msg);if(reload)startActivity(new Intent(this,CalendarActivity.class).putExtra("branch",branch).putExtra("day",day));});
        });
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
