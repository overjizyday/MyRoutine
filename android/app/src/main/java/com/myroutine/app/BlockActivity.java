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
    private static final String[] REPEATS={"once","daily","weekly","weekdays"};
    private static final String[] LABELS={"한 번","매일","매주","평일"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private EditText theme,title,minutes,priority;
    private Spinner repeat;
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
        label(root,"테마별 시간 블록 · KST",24);
        button(root,"뒤로").setOnClickListener(v->finish());
        current=label(root,"현재 시간 블록 확인 중",18);
        label(root,"공부, 운동, 휴식 등의 시작 시간과 길이를 설정하세요. 이 시간 블록만 집중 모드와 연결됩니다. 학기 시간표는 별도로 데스크탑 웹에서 관리하세요.",15);
        theme=field(root,"테마 (예: 공부)",40,false);title=field(root,"제목 (예: 수학)",100,false);
        date=button(root,"");time=button(root,"");
        date.setOnClickListener(v->new DatePickerDialog(this,(d,y,m,day)->{
            start=LocalDateTime.of(LocalDate.of(y,m+1,day),start.toLocalTime());showTime();
        },start.getYear(),start.getMonthValue()-1,start.getDayOfMonth()).show());
        time.setOnClickListener(v->new TimePickerDialog(this,(d,h,m)->{
            start=LocalDateTime.of(start.toLocalDate(),LocalTime.of(h,m));showTime();
        },start.getHour(),start.getMinute(),true).show());
        minutes=field(root,"길이 (분, 1~1440)",4,true);
        priority=field(root,"겹칠 때 우선순위 (0~9, 높을수록 우선)",1,true);
        repeat=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);repeat.setAdapter(adapter);RoutineUi.spinner(repeat);RoutineUi.append(root,repeat,4,6);
        save=button(root,"시간 블록 추가");reset=button(root,"새 블록 작성");refresh=button(root,"새로고침");
        status=label(root,"",15);label(root,"등록된 시간 블록",20);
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
    private void showTime(){date.setText("시작 날짜: "+start.toLocalDate());time.setText("시작 시각: "+start.toLocalTime());}
    private void reset(){
        editing=null;theme.setText("");title.setText("");minutes.setText("60");priority.setText("0");repeat.setSelection(0);
        start=LocalDateTime.now(KST).withSecond(0).withNano(0);showTime();save.setText("시간 블록 추가");
    }
    private void edit(JSONObject b){
        if(busy)return;editing=b.optString("id");theme.setText(b.optString("theme"));title.setText(b.optString("title"));
        minutes.setText(String.valueOf(b.optInt("duration")/60));priority.setText(String.valueOf(b.optInt("priority")));
        start=LocalDateTime.ofInstant(Instant.ofEpochSecond(b.optLong("start_at")),KST);showTime();
        for(int i=0;i<REPEATS.length;i++)if(REPEATS[i].equals(b.optString("repeat")))repeat.setSelection(i);
        save.setText("수정 저장");status.setText("상단 입력란에서 수정하세요.");
    }
    private void save(){
        try{
            String t=theme.getText().toString().trim(),n=title.getText().toString().trim();
            if(t.isEmpty()||n.isEmpty())throw new IllegalArgumentException("테마와 제목을 입력하세요.");
            int length=Integer.parseInt(minutes.getText().toString()),p=Integer.parseInt(priority.getText().toString());
            if(length<1||length>1440||p<0||p>9)throw new IllegalArgumentException("길이 또는 우선순위 범위를 확인하세요.");
            JSONObject data=new JSONObject().put("theme",t).put("title",n).put("start_at",start.atZone(KST).toEpochSecond())
                .put("duration",length*60).put("repeat",REPEATS[repeat.getSelectedItemPosition()]).put("priority",p);
            if(editing!=null)data.put("id",editing);
            request("/api/blocks",data,"저장 완료",true);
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
            }catch(Exception e){msg=(saved?"변경 완료, 조회 실패: ":path==null?"조회 실패: ":"변경 결과 미확인. 새로고침 후 확인: ")+e.getMessage();}
            JSONObject out=result;String message=msg;boolean didSave=saved;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                busy=false;save.setEnabled(true);reset.setEnabled(true);refresh.setEnabled(true);status.setText(message);
                if(clear&&didSave)reset();
                if(out!=null)render(out);
            });
        });
    }
    private String format(long t){return Instant.ofEpochSecond(t).atZone(KST).format(FMT);}
    private void render(JSONObject data){
        JSONObject active=data.optJSONObject("active");
        current.setText(active==null?"현재 활성 블록 없음":"현재: "+active.optString("theme")+" · "+active.optString("title")+" / "+format(active.optLong("occurrence_end"))+"까지");
        list.removeAllViews();JSONArray blocks=data.optJSONArray("blocks");
        if(blocks==null||blocks.length()==0){label(list,"등록된 시간 블록이 없습니다.",15);return;}
        for(int i=0;i<blocks.length();i++){
            JSONObject b=blocks.optJSONObject(i);if(b==null)continue;
            LinearLayout card=RoutineUi.card(list);label(card,b.optString("theme")+" · "+b.optString("title"),18);
            String mode=b.optString("repeat");for(int j=0;j<REPEATS.length;j++)if(REPEATS[j].equals(mode)){mode=LABELS[j];break;}
            long begin=b.optLong("start_at");label(card,format(begin)+" ~ "+format(begin+b.optInt("duration"))+" · "+mode+" · 우선순위 "+b.optInt("priority"),14);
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
