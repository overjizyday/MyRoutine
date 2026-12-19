package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public class LifeActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LocalDate day=LocalDate.now(DeadlineDay.KST);
    private int tab;private String group="";private LinearLayout body;private TextView status,dateLabel;
    private boolean busy;private JSONObject last;
    private android.content.SharedPreferences config;
    @Override public void onCreate(android.os.Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);
        tab=getIntent().getIntExtra("tab",3);group=getIntent().getStringExtra("group");if(group==null)group="";
        try{day=LocalDate.parse(getIntent().getStringExtra("day"));}catch(Exception ignored){}
        if(state!=null){day=LocalDate.parse(state.getString("day",day.toString()));group=state.getString("group",group);}
        LinearLayout root=LifeUi.screen(this,tab,()->day);
        RoutineUi.label(root,tab==2?"할 일":tab==3?"루틴":"관리",28);
        status=RoutineUi.label(root,"",14);
        if(tab!=4){
            dateLabel=RoutineUi.label(root,day.toString(),20);
            LinearLayout nav=new LinearLayout(this);root.addView(nav);
            for(String label:new String[]{"‹","오늘","›"}){Button b=new Button(this);b.setText(label);RoutineUi.styleButton(b,label);RoutineUi.rowButton(nav,b);b.setOnClickListener(v->{if(busy)return;day=label.equals("오늘")?LocalDate.now(DeadlineDay.KST):day.plusDays(label.equals("‹")?-1:1);dateLabel.setText(day.toString());load();});}
        }
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);root.addView(body);
        if(tab==4)management();else load();
    }
    @Override protected void onSaveInstanceState(android.os.Bundle state){super.onSaveInstanceState(state);state.putString("day",day.toString());state.putString("group",group);}
    private JSONObject obj(Object... values){JSONObject o=new JSONObject();try{for(int i=0;i<values.length;i+=2)o.put((String)values[i],values[i+1]);}catch(JSONException e){throw new IllegalArgumentException(e);}return o;}
    private void call(String path,JSONObject payload,Consumer<JSONObject> callback){
        if(busy)return;String base=config.getString("address",""),token=config.getString("token","");
        if(base.isEmpty()||token.isEmpty()){status.setText("서버 연결을 먼저 설정하세요.");return;}
        busy=true;status.setText("동기화 중…");
        worker.execute(()->{JSONObject result=null;String err="";try{result=Api.request(this,base,token,path,payload);}catch(Exception e){err=e.getMessage();}
            JSONObject out=result;String error=err;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;if(!base.equals(config.getString("address",""))||!token.equals(config.getString("token",""))){status.setText("서버가 변경되었습니다.");return;}if(out==null){status.setText("실패: "+error);if(last!=null&&tab!=4)render(last);return;}status.setText("");callback.accept(out);});
        });
    }
    private void load(){call("/api/life/day",obj("day",day.toString()),this::render);}
    private void write(String path,Object... values){JSONObject data=obj(values);try{data.put("day",day.toString());}catch(JSONException ignored){}call("/api/life/"+path,data,this::render);}
    private void render(JSONObject result){last=result;body.removeAllViews();if(tab==2)tasks(result.optJSONArray("tasks"));else routines(result.optJSONArray("groups"));}
    private void rollover(java.util.List<JSONObject> selected,LocalDate target){
        if(selected.isEmpty()){status.setText("이월할 할 일을 선택하세요.");return;}
        JSONArray items=new JSONArray();for(JSONObject x:selected)items.put(obj("id",x.optString("id"),"revision",x.optInt("revision")));
        write("task","action","rollover","target_day",target.toString(),"items",items);
    }
    private void chooseRollover(java.util.List<JSONObject> pending){
        String[] labels=new String[pending.size()];boolean[] chosen=new boolean[pending.size()];
        for(int i=0;i<labels.length;i++)labels[i]=pending.get(i).optString("title")+" · "+pending.get(i).optString("day");
        new AlertDialog.Builder(this).setTitle("미완료 할 일 일괄 이월").setMultiChoiceItems(labels,chosen,(d,i,checked)->chosen[i]=checked)
            .setNegativeButton("원래 날짜 유지",null).setPositiveButton("다음 날로",(d,w)->rollover(selectedTasks(pending,chosen),day.plusDays(1)))
            .setNeutralButton("날짜 선택",(d,w)->{java.util.List<JSONObject> selected=selectedTasks(pending,chosen);LocalDate next=day.plusDays(1);new DatePickerDialog(this,(v,y,m,n)->rollover(selected,LocalDate.of(y,m+1,n)),next.getYear(),next.getMonthValue()-1,next.getDayOfMonth()).show();}).show();
    }
    private java.util.List<JSONObject> selectedTasks(java.util.List<JSONObject> rows,boolean[] chosen){
        java.util.List<JSONObject> out=new java.util.ArrayList<>();for(int i=0;i<chosen.length;i++)if(chosen[i])out.add(rows.get(i));return out;
    }
    private void tasks(JSONArray rows){
        LifeUi.action(body,"+ 할 일 추가").setOnClickListener(v->taskEdit(null));
        if(rows==null||rows.length()==0)RoutineUi.label(body,"할 일이 없습니다.",15);
        if(rows==null)return;
        java.util.List<JSONObject> pending=new java.util.ArrayList<>();
        for(int i=0;i<rows.length();i++){JSONObject x=rows.optJSONObject(i);if(x!=null&&!x.optBoolean("done"))pending.add(x);}
        if(!pending.isEmpty()){
            LifeUi.action(body,"미완료 "+pending.size()+"개 · 일괄 이월").setOnClickListener(v->chooseRollover(pending));
            LifeUi.action(body,"미완료 전체 → 다음 날").setOnClickListener(v->new AlertDialog.Builder(this).setMessage(pending.size()+"개 할 일을 "+day.plusDays(1)+"로 이월할까요?").setNegativeButton("원래 날짜 유지",null).setPositiveButton("이월",(d,w)->rollover(pending,day.plusDays(1))).show());
        }
        for(int i=0;i<rows.length();i++){JSONObject x=rows.optJSONObject(i);LinearLayout row=LifeUi.section(body);LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);row.addView(line);
            CheckBox box=new CheckBox(this);box.setText(x.optString("title"));box.setChecked(x.optBoolean("done"));line.addView(box,new LinearLayout.LayoutParams(0,-2,1));box.setOnClickListener(v->{boolean wanted=box.isChecked();box.setChecked(x.optBoolean("done"));write("task","action","done","id",x.optString("id"),"revision",x.optInt("revision"),"done",wanted);});
            Button edit=new Button(this);edit.setText("수정");edit.setAllCaps(false);line.addView(edit);edit.setOnClickListener(v->taskEdit(x));
            RoutineUi.label(row,(!day.toString().equals(x.optString("day"))?"미완료 · ":"")+x.optString("day")+(x.optInt("move_count")>0?" · 최초 "+x.optString("original_day")+" · "+x.optInt("move_count")+"회 이월":""),13);
            if(!x.optBoolean("done")){
                LifeUi.action(row,"다음 날로 이월").setOnClickListener(v->rollover(java.util.Collections.singletonList(x),day.plusDays(1)));
                if(!day.toString().equals(x.optString("day")))LifeUi.action(row,"선택 날짜로 이월").setOnClickListener(v->rollover(java.util.Collections.singletonList(x),day));
            }
        }
    }
    private void routines(JSONArray rows){
        if(!group.isEmpty())LifeUi.action(body,"‹ 전체 루틴").setOnClickListener(v->{group="";render(last);});
        else LifeUi.action(body,"+ 루틴 그룹 추가").setOnClickListener(v->editGroup(null));
        boolean found=false;
        if(rows!=null)for(int i=0;i<rows.length();i++){JSONObject g=rows.optJSONObject(i);if(!group.isEmpty()&&!group.equals(g.optString("id")))continue;found=true;
            LinearLayout section=LifeUi.section(body);JSONArray items=g.optJSONArray("items");int pending=0;if(items!=null)for(int j=0;j<items.length();j++){JSONObject x=items.optJSONObject(j);if(x.optBoolean("due")&&"unrecorded".equals(x.optString("status")))pending++;}
            TextView heading=RoutineUi.label(section,g.optString("title")+" · 남은 관리 "+pending,21);
            if(group.isEmpty()){heading.setOnClickListener(v->{group=g.optString("id");render(last);});LifeUi.action(section,"체크리스트 열기 ›").setOnClickListener(v->{group=g.optString("id");render(last);});continue;}
            if(items!=null)for(int j=0;j<items.length();j++){JSONObject x=items.optJSONObject(j);LinearLayout row=LifeUi.section(section);LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);row.addView(line);
                String recorded=x.optString("status");CheckBox box=new CheckBox(this);box.setText(x.optString("title"));box.setChecked(recorded.equals("done"));line.addView(box,new LinearLayout.LayoutParams(0,-2,1));box.setOnClickListener(v->{boolean checked=box.isChecked();box.setChecked(recorded.equals("done"));if(!day.isAfter(LocalDate.now(DeadlineDay.KST)))write("log","id",x.optString("id"),"status",checked?"done":"unrecorded");});
                Button skip=new Button(this);skip.setText(recorded.equals("skipped")?"건너뜀 취소":"건너뛰기");skip.setAllCaps(false);line.addView(skip);skip.setEnabled(!day.isAfter(LocalDate.now(DeadlineDay.KST)));box.setEnabled(skip.isEnabled());skip.setOnClickListener(v->write("log","id",x.optString("id"),"status",recorded.equals("skipped")?"unrecorded":"skipped"));
                String lastDone=x.isNull("last_done")?"기록 없음":x.optString("last_done")+" · D+"+x.optInt("age");String due=x.isNull("next_due")?"첫 관리 필요":"다음 "+x.optString("next_due")+" · "+(x.optInt("days_until")>0?"D-"+x.optInt("days_until"):x.optInt("days_until")==0?"오늘":"D+"+(-x.optInt("days_until"))+" 지남");
                TextView info=RoutineUi.label(row,x.optInt("interval_days")+"일 주기 · 마지막 "+lastDone+"\n"+due,13);if(x.optBoolean("due")&&!recorded.equals("done"))info.setTextColor(0xffa34b24);
                info.setOnClickListener(v->itemEdit(g,x));info.setContentDescription("주기 또는 제목 수정 "+x.optString("title"));
                LifeUi.action(row,"항목 설정").setOnClickListener(v->itemEdit(g,x));
            }
            LifeUi.action(section,"+ 하위 체크 항목").setOnClickListener(v->itemEdit(g,null));
            LifeUi.action(section,"그룹 이름 / 보관").setOnClickListener(v->editGroup(g));
        }
        if(!found)RoutineUi.label(body,"등록된 루틴이 없습니다.",14);
    }
    private EditText field(LinearLayout form,String hint,String value){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(value);RoutineUi.field(e);form.addView(e);return e;}
    private LinearLayout form(){LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.VERTICAL);r.setPadding(24,12,24,12);return r;}
    private void archive(String path,String id){new AlertDialog.Builder(this).setMessage("목록에서 보관할까요? 루틴 완료 이력은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("보관",(d,w)->{if(path.equals("group"))group="";write(path,"action","archive","id",id);}).show();}
    private void editGroup(JSONObject x){LinearLayout form=form();EditText title=field(form,"루틴 그룹 이름",x==null?"":x.optString("title"));AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("루틴 그룹").setView(form).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->write("group","id",x==null?"":x.optString("id"),"title",title.getText().toString()));if(x!=null)b.setNeutralButton("보관",(d,w)->archive("group",x.optString("id")));b.show();}
    private void itemEdit(JSONObject g,JSONObject x){LinearLayout form=form();EditText title=field(form,"하위 항목 이름",x==null?"":x.optString("title"));EditText interval=field(form,"반복 일수",x==null?"1":String.valueOf(x.optInt("interval_days")));interval.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("하위 항목 · 반복 주기").setView(form).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{try{write("item","id",x==null?"":x.optString("id"),"group_id",g.optString("id"),"title",title.getText().toString(),"interval_days",Integer.parseInt(interval.getText().toString()));}catch(NumberFormatException e){status.setText("1~365일을 입력하세요.");}});if(x!=null)b.setNeutralButton("보관",(d,w)->archive("item",x.optString("id")));b.show();}
    private void taskEdit(JSONObject x){LinearLayout form=form();EditText title=field(form,"할 일",x==null?"":x.optString("title"));EditText target=field(form,"YYYY-MM-DD",x==null?day.toString():x.optString("day"));AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("할 일").setView(form).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->write("task","id",x==null?"":x.optString("id"),"title",title.getText().toString(),"revision",x==null?0:x.optInt("revision"),"target_day",target.getText().toString()));if(x!=null)b.setNeutralButton("보관",(d,w)->write("task","action","archive","id",x.optString("id"),"revision",x.optInt("revision")));b.show();}
    private void management(){
        String[] names={"가계부","스포츠 마이팀","대학 시간표","하루 계획","일정 관리 / 가져오기","D-Day / 학사 일정","테마 관리","집중 모드","기상 알람","기존 예약 알림","통학 교통정보","수면 분석","앱·서버 설정"};
        Class<?>[] pages={LedgerActivity.class,SportsActivity.class,TimetableActivity.class,PlanActivity.class,BlockActivity.class,DeadlineActivity.class,ThemeActivity.class,FocusActivity.class,WakeActivity.class,ScheduleActivity.class,CommuteActivity.class,SleepActivity.class,AppSettingsActivity.class};
        for(int i=0;i<names.length;i++){Class<?> page=pages[i];LifeUi.action(body,names[i]+" ›").setOnClickListener(v->startActivity(new Intent(this,page)));LifeUi.divider(body);}
        RoutineUi.label(body,"GitHub 동기화",19);TextView info=RoutineUi.label(body,"",14);
        Consumer<JSONObject> show=x->info.setText(x.optBoolean("enabled")?(x.optString("result")+" · "+x.optInt("interval_minutes",5)+"분 간격"):"동기화 미설정");
        LifeUi.action(body,"상태 확인").setOnClickListener(v->call("/api/github-sync",null,show));
        LifeUi.action(body,"지금 동기화").setOnClickListener(v->call("/api/github-sync/run",new JSONObject(),show));
        LifeUi.action(body,"자동 동기화 간격").setOnClickListener(v->{LinearLayout form=form();EditText minutes=field(form,"분","5");minutes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);new AlertDialog.Builder(this).setTitle("동기화 간격").setView(form).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{try{call("/api/github-sync/settings",obj("interval_minutes",Integer.parseInt(minutes.getText().toString())),show);}catch(NumberFormatException e){status.setText("분 단위 숫자를 입력하세요.");}}).show();});
        call("/api/github-sync",null,show);
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
