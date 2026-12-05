package com.myroutine.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.WindowInsets;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ScheduleActivity extends Activity {
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private EditText title,body,interval;
    private Spinner repeat;
    private Button date,time,add,instant,refresh;
    private TextView status;
    private LinearLayout schedules;
    private LocalDateTime due;
    private boolean busy;
    private int pad;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        config=getSharedPreferences("config",MODE_PRIVATE);
        pad=(int)(16*getResources().getDisplayMetrics().density);
        due=LocalDateTime.now(KST).plusMinutes(2).withSecond(0).withNano(0);
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad,pad,pad,pad);
        scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((view,insets)->{
                Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
            });
            scroll.requestApplyInsets();
        }
        TextView heading=label(root,"일정 관리 · 한국 표준시",24);
        Button back=button(root,"뒤로");back.setOnClickListener(v->finish());
        title=field(root,"알림 제목",100,true);
        body=field(root,"내용 (선택)",1000,false);
        date=button(root,"");time=button(root,"");updateDate();
        date.setOnClickListener(v->new DatePickerDialog(this,(picker,y,m,d)->{
            due=LocalDateTime.of(LocalDate.of(y,m+1,d),due.toLocalTime());updateDate();
        },due.getYear(),due.getMonthValue()-1,due.getDayOfMonth()).show());
        time.setOnClickListener(v->new TimePickerDialog(this,(picker,h,m)->{
            due=LocalDateTime.of(due.toLocalDate(),LocalTime.of(h,m));updateDate();
        },due.getHour(),due.getMinute(),true).show());
        repeat=new Spinner(this);
        ArrayAdapter<String> options=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"한 번","매일","매주","분 간격"});
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        repeat.setAdapter(options);RoutineUi.spinner(repeat);RoutineUi.append(root,repeat,4,6);
        interval=field(root,"반복 간격 (분, 1~10080)",5,true);
        interval.setInputType(InputType.TYPE_CLASS_NUMBER);interval.setText("30");
        repeat.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,android.view.View view,int position,long id){
                interval.setVisibility(position==3?android.view.View.VISIBLE:android.view.View.GONE);
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        add=button(root,"예약 추가");instant=button(root,"지금 보내기 (1회)");
        refresh=button(root,"일정 새로고침");
        status=label(root,"",16);
        label(root,"서버에 등록된 일정",20);
        schedules=new LinearLayout(this);schedules.setOrientation(LinearLayout.VERTICAL);root.addView(schedules);
        add.setOnClickListener(v->create(false));instant.setOnClickListener(v->create(true));
        refresh.setOnClickListener(v->load());load();
    }
    private TextView label(LinearLayout parent,String text,int size){
        return RoutineUi.label(parent,text,size);
    }
    private Button button(LinearLayout parent,String text){
        return RoutineUi.button(parent,text);
    }
    private EditText field(LinearLayout parent,String hint,int max,boolean single){
        EditText e=new EditText(this);e.setHint(hint);e.setSingleLine(single);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});RoutineUi.field(e);RoutineUi.append(parent,e,4,6);return e;
    }
    private void updateDate(){date.setText("날짜: "+due.toLocalDate());time.setText("시간: "+due.toLocalTime());}
    private void create(boolean now){
        try{
            String name=title.getText().toString().trim();
            if(name.isEmpty())throw new IllegalArgumentException("제목을 입력하세요.");
            long at=now?Instant.now().getEpochSecond():due.atZone(KST).toEpochSecond();
            if(!now&&at<=Instant.now().getEpochSecond())throw new IllegalArgumentException("미래 시각을 선택하세요.");
            int period=0;
            if(!now){
                switch(repeat.getSelectedItemPosition()){
                    case 1:period=86400;break;
                    case 2:period=604800;break;
                    case 3:int minutes=Integer.parseInt(interval.getText().toString().trim());
                        if(minutes<1||minutes>10080)throw new IllegalArgumentException("반복 간격은 1~10080분입니다.");
                        period=minutes*60;break;
                }
            }
            JSONObject data=new JSONObject().put("title",name).put("body",body.getText().toString()).put("due",at).put("period",period);
            submit("/api/schedules",data,"등록 완료",true);
        }catch(Exception e){status.setText("입력 확인: "+e.getMessage());}
    }
    private void setBusy(boolean value){
        busy=value;add.setEnabled(!value);instant.setEnabled(!value);refresh.setEnabled(!value);
        for(int i=0;i<schedules.getChildCount();i++)schedules.getChildAt(i).setEnabled(!value);
    }
    private void load(){submit(null,null,"조회 완료",false);}
    private void submit(String path,JSONObject data,String success,boolean clear){
        if(busy)return;
        String base=config.getString("address",""),key=config.getString("token","");
        if(base.isEmpty()||key.isEmpty()){status.setText("먼저 메인 화면에서 서버 설정을 저장하세요.");return;}
        setBusy(true);status.setText("서버 연결 중…");
        worker.execute(()->{
            JSONObject result=null;String message=success;boolean saved=false;
            try{
                if(path!=null){Api.request(this,base,key,path,data);saved=true;}
                result=Api.request(this,base,key,"/api/status",null);
            }catch(Exception e){
                message=(saved?"서버 변경 완료, 목록 조회 실패: ":path==null?"조회 실패: ":"요청 결과 미확인. 중복 방지를 위해 새로고침 후 확인: ")+e.getMessage();
            }
            JSONObject finalResult=result;String finalMessage=message;boolean didSave=saved;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                setBusy(false);status.setText(finalMessage);
                if(clear&&didSave){title.setText("");body.setText("");}
                if(finalResult!=null)render(finalResult);
            });
        });
    }
    private void render(JSONObject result){
        schedules.removeAllViews();
        JSONArray list=result.optJSONArray("schedules"),deliveries=result.optJSONArray("deliveries");
        HashSet<String> pending=new HashSet<>();
        if(deliveries!=null)for(int i=0;i<deliveries.length();i++){
            JSONObject d=deliveries.optJSONObject(i);
            if(d!=null&&d.isNull("ack")&&Instant.now().getEpochSecond()-d.optLong("due")<=3600)pending.add(d.optString("schedule_id"));
        }
        if(list==null||list.length()==0){label(schedules,"등록된 일정이 없습니다.",16);return;}
        for(int i=0;i<list.length();i++){
            JSONObject s=list.optJSONObject(i);if(s==null)continue;
            String id=s.optString("id");boolean active=s.optInt("active")==1;
            int seconds=s.optInt("period");
            String when=Instant.ofEpochSecond(s.optLong("next_at")).atZone(KST).format(FORMAT);
            LinearLayout card=RoutineUi.card(schedules);label(card,s.optString("title"),18);
            if(!s.optString("body").isEmpty())label(card,s.optString("body"),15);
            label(card,(active?"다음: ":"종료: ")+when+(seconds>0?" · "+seconds/60+"분 반복":""),14);
            if(active||pending.contains(id)){
                Button cancel=button(card,"이 일정 취소");
                cancel.setOnClickListener(v->{if(busy)return;new AlertDialog.Builder(this)
                    .setMessage(s.optString("title")+" 일정을 취소할까요?")
                    .setNegativeButton("아니오",null).setPositiveButton("취소 확인",(d,w)->{
                        try{submit("/api/cancel",new JSONObject().put("id",id),"취소 완료",false);}
                        catch(Exception e){status.setText(e.getMessage());}
                    }).show();});
            }
        }
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
