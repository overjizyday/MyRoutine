package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;

public class CalendarActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private LocalDate selected=LocalDate.now(DeadlineDay.KST);
    private boolean weekly,daily,busy,updatingSpinner; private final boolean[] visibleTypes={true,true,true,true};
    private String branch="main";
    private int generation;
    private static final int RESET_EXPORT=91,REPLACE_SET=92,SET_EXPORT=93;
    private String exportId="",exportIdentity="";
    private String replaceId="",replaceIdentity="";
    private String resetIdentity="";
    private JSONArray branches=new JSONArray(),days=new JSONArray();
    private Spinner selector;
    private TextView heading,status,detailsTitle,branchInfo;
    private Button mode,merge,discard,openDay,resetMain,setConfig,makeSet,replaceSet,setDescription,setExport;
    private LinearLayout grid,details;
    private final DateTimeFormatter clock=DateTimeFormatter.ofPattern("HH:mm");
    private final String[] weekdays={"월","화","수","목","금","토","일"};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);
        try{String d=state==null?getIntent().getStringExtra("day"):state.getString("day");if(d!=null)selected=LocalDate.parse(d);}catch(Exception ignored){}
        String b=state==null?getIntent().getStringExtra("branch"):state.getString("branch");if(b!=null)branch=b;
        weekly=state!=null&&state.getBoolean("weekly");daily=state!=null&&state.getBoolean("daily");if(state!=null){boolean[] saved=state.getBooleanArray("visibleTypes");if(saved!=null&&saved.length==visibleTypes.length)System.arraycopy(saved,0,visibleTypes,0,saved.length);resetIdentity=state.getString("resetIdentity","");replaceId=state.getString("replaceId","");replaceIdentity=state.getString("replaceIdentity","");exportId=state.getString("exportId","");exportIdentity=state.getString("exportIdentity","");}
        LinearLayout root=LifeUi.screen(this,1,()->selected);
        RoutineUi.label(root,"캘린더",27);
        RoutineUi.label(root,"캘린더 브랜치",15);
        selector=new Spinner(this);RoutineUi.spinner(selector);root.addView(selector);
        branchInfo=RoutineUi.label(root,"Main · 실제 적용되는 일정",14);
        LinearLayout management=new LinearLayout(this);management.setOrientation(LinearLayout.VERTICAL);Button manage=RoutineUi.button(root,"캘린더 관리 ▾");root.addView(management);management.setVisibility(View.GONE);manage.setOnClickListener(v->{boolean open=management.getVisibility()!=View.VISIBLE;management.setVisibility(open?View.VISIBLE:View.GONE);manage.setText(open?"캘린더 관리 ▴":"캘린더 관리 ▾");});
        LinearLayout actions=new LinearLayout(this);management.addView(actions);
        merge=new Button(this);merge.setText("Main에 병합");RoutineUi.styleButton(merge,"저장");RoutineUi.rowButton(actions,merge);merge.setOnClickListener(v->merge());
        discard=new Button(this);discard.setText("브랜치 삭제");RoutineUi.styleButton(discard,"삭제");RoutineUi.rowButton(actions,discard);discard.setOnClickListener(v->discard());
        setDescription=RoutineUi.button(management,"세트 설명 보기 / 복사");setDescription.setOnClickListener(v->{JSONObject x=meta();if(x!=null)DescriptionUi.show(this,x.optString("name"),x.optString("description",""));});
        setExport=RoutineUi.button(management,"세트 JSON 내보내기");setExport.setOnClickListener(v->exportSet());
        setConfig=RoutineUi.button(management,"일정 세트 설정 (활성 / 기간)");setConfig.setOnClickListener(v->configureSet());
        replaceSet=RoutineUi.button(management,"JSON 통째로 교체");replaceSet.setOnClickListener(v->chooseReplacement());
        makeSet=RoutineUi.button(management,"Main 일정 묶기");makeSet.setOnClickListener(v->makeSet());
        resetMain=RoutineUi.button(management,"Main 일정 초기화");RoutineUi.styleButton(resetMain,"삭제");resetMain.setOnClickListener(v->resetMain());
        LinearLayout nav=new LinearLayout(this);root.addView(nav);
        Button prev=new Button(this);prev.setText("‹");RoutineUi.styleButton(prev,"");RoutineUi.rowButton(nav,prev);prev.setOnClickListener(v->move(-1));
        mode=new Button(this);mode.setText(daily?"일간":weekly?"주간":"월간");RoutineUi.styleButton(mode,"");RoutineUi.rowButton(nav,mode);mode.setOnClickListener(v->{if(busy)return;new AlertDialog.Builder(this).setTitle("캘린더 보기").setItems(new String[]{"월간","주간","일간"},(d,w)->{weekly=w==1;daily=w==2;mode.setText(daily?"일간":weekly?"주간":"월간");loadRange();}).show();});
        Button today=new Button(this);today.setText("오늘");RoutineUi.styleButton(today,"");RoutineUi.rowButton(nav,today);today.setOnClickListener(v->{if(busy)return;selected=LocalDate.now(DeadlineDay.KST);loadRange();});
        Button next=new Button(this);next.setText("›");RoutineUi.styleButton(next,"");RoutineUi.rowButton(nav,next);next.setOnClickListener(v->move(1));
        LinearLayout filters=new LinearLayout(this);root.addView(filters);
        String[] labels={"일정","할 일","루틴","D-Day"};
        for(int i=0;i<labels.length;i++){final int index=i;CheckBox toggle=new CheckBox(this);toggle.setText(labels[i]);toggle.setTextSize(12);toggle.setPadding(0,0,0,0);toggle.setChecked(visibleTypes[i]);filters.addView(toggle,new LinearLayout.LayoutParams(0,-2,1));toggle.setOnCheckedChangeListener((v,on)->{visibleTypes[index]=on;renderGrid();renderDetails();});}
        LinearLayout create=new LinearLayout(this);root.addView(create);
        Button addSchedule=new Button(this);addSchedule.setText("+ 일정");RoutineUi.styleButton(addSchedule,"");RoutineUi.rowButton(create,addSchedule);addSchedule.setOnClickListener(v->{if(branch.equals("main"))startActivity(new Intent(this,BlockActivity.class).putExtra("day",selected.toString()));else Toast.makeText(this,"Main에서 추가하세요.",Toast.LENGTH_SHORT).show();});
        Button addTask=new Button(this);addTask.setText("+ 할 일");RoutineUi.styleButton(addTask,"");RoutineUi.rowButton(create,addTask);addTask.setOnClickListener(v->{if(branch.equals("main"))quickTask();else Toast.makeText(this,"Main에서 추가하세요.",Toast.LENGTH_SHORT).show();});
        heading=RoutineUi.label(root,"",21);
        status=RoutineUi.label(root,"",14);
        grid=new LinearLayout(this);grid.setOrientation(LinearLayout.VERTICAL);root.addView(grid);
        detailsTitle=RoutineUi.label(root,"",19);
        details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);root.addView(details);
        openDay=RoutineUi.button(root,"이 날짜의 메인 시간표 열기");openDay.setOnClickListener(v->{if(!branch.equals("main"))return;startActivity(new Intent(this,MainActivity.class).putExtra("calendar_day",selected.toString()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();});
        RoutineUi.button(root,"선택 날짜 하루 계획").setOnClickListener(v->{if(branch.equals("main"))startActivity(new Intent(this,PlanActivity.class).putExtra("day",selected.toString()));else Toast.makeText(this,"Main 캘린더에서 사용할 수 있습니다.",Toast.LENGTH_SHORT).show();});
        RoutineUi.button(root,"일정 파일 가져오기 / 관리").setOnClickListener(v->startActivity(new Intent(this,BlockActivity.class)));
        RoutineUi.button(root,"새로고침").setOnClickListener(v->{if(!busy)loadBranches();});
        selector.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> p){}
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){
                if(updatingSpinner)return;JSONObject item=branches.optJSONObject(pos-1);String next=item==null?"main":item.optString("id");
                if(next.equals(branch))return;branch=next;
                if(item!=null)try{selected=LocalDate.parse(item.optString("first_day"));}catch(Exception ignored){}
                loadRange();
            }});
        loadBranches();
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("day",selected.toString());state.putString("branch",branch);state.putBoolean("weekly",weekly);state.putBoolean("daily",daily);state.putBooleanArray("visibleTypes",visibleTypes);state.putString("resetIdentity",resetIdentity);state.putString("replaceId",replaceId);state.putString("replaceIdentity",replaceIdentity);state.putString("exportId",exportId);state.putString("exportIdentity",exportIdentity);}
    private JSONObject call(String path,JSONObject payload)throws Exception{return Api.request(this,config.getString("address",""),config.getString("token",""),"/api/calendar/"+path,payload);}
    private JSONObject meta(){for(int i=0;i<branches.length();i++){JSONObject x=branches.optJSONObject(i);if(x!=null&&branch.equals(x.optString("id")))return x;}return null;}
    private void loadBranches(){
        int request=++generation;busy=true;status.setText("캘린더 불러오는 중");updateControls();
        worker.execute(()->{JSONArray result=null;String err="";try{result=call("branches",null).getJSONArray("branches");}catch(Exception e){err=e.getMessage();}
            JSONArray out=result;String error=err;runOnUiThread(()->{if(isDestroyed()||request!=generation)return;busy=false;
                if(out==null){status.setText("조회 실패: "+error);updateControls();return;}branches=out;updateSelector();loadRange();
            });});
    }
    private void updateSelector(){
        java.util.ArrayList<String> names=new java.util.ArrayList<>();names.add("Main 캘린더");int chosen=0;
        for(int i=0;i<branches.length();i++){JSONObject x=branches.optJSONObject(i);names.add(x.optString("name")+("merged".equals(x.optString("state"))?" · 병합됨":x.optBoolean("enabled")?" · 적용 중/예약":" · 비활성"));if(branch.equals(x.optString("id")))chosen=i+1;}
        if(chosen==0)branch="main";updatingSpinner=true;
        ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,names);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);selector.setAdapter(a);selector.setSelection(chosen,false);updatingSpinner=false;
    }
    private void updateControls(){
        JSONObject x=meta();boolean pending=x!=null&&"pending".equals(x.optString("state"));
        merge.setVisibility(pending&&!x.optBoolean("enabled")?View.VISIBLE:View.GONE);setConfig.setVisibility(pending?View.VISIBLE:View.GONE);setConfig.setEnabled(!busy);setDescription.setVisibility(x!=null&&!x.optString("description","").isEmpty()?View.VISIBLE:View.GONE);setExport.setVisibility(x!=null?View.VISIBLE:View.GONE);setExport.setEnabled(!busy);replaceSet.setVisibility(pending?View.VISIBLE:View.GONE);replaceSet.setEnabled(!busy);makeSet.setVisibility(branch.equals("main")?View.VISIBLE:View.GONE);makeSet.setEnabled(!busy);merge.setEnabled(!busy);
        discard.setVisibility(x!=null?View.VISIBLE:View.GONE);discard.setEnabled(!busy);
        openDay.setVisibility(branch.equals("main")?View.VISIBLE:View.GONE);selector.setEnabled(!busy);
        resetMain.setVisibility(branch.equals("main")?View.VISIBLE:View.GONE);resetMain.setEnabled(!busy);
        branchInfo.setText(x==null?"Main · 실제 적용되는 일정":(pending?(x.optBoolean("enabled")?"일정 세트 적용 · "+x.optString("set_first","")+" ~ "+x.optString("set_last",""):"비활성 · 검토용"):"병합된 원본 스냅샷")+"\n일정 "+x.optInt("blocks")+"개 · 계획 "+x.optInt("plans")+"일 · 수업 "+x.optInt("classes")+"개 · 미지원 "+x.optInt("skipped"));
    }
    private LocalDate start(){if(daily)return selected;LocalDate d=weekly?selected:selected.withDayOfMonth(1);return d.minusDays(d.getDayOfWeek().getValue()-1);}
    private void move(int n){if(busy)return;selected=daily?selected.plusDays(n):weekly?selected.plusWeeks(n):selected.plusMonths(n);loadRange();}
    private void loadRange(){
        LocalDate first=start();int count=daily?1:weekly?7:42;String id=branch;int request=++generation;
        busy=true;days=new JSONArray();grid.removeAllViews();details.removeAllViews();updateControls();status.setText("조회 중…");
        heading.setText(daily?selected.toString():weekly?first+" ~ "+first.plusDays(6):selected.getYear()+"년 "+selected.getMonthValue()+"월");
        worker.execute(()->{JSONObject out=null;String err="";try{out=call("range",new JSONObject().put("branch",id).put("start",first.toString()).put("days",count));}catch(Exception e){err=e.getMessage();}
            JSONObject data=out;String error=err;runOnUiThread(()->{if(isDestroyed()||generation!=request)return;busy=false;updateControls();
                if(data==null){status.setText("조회 실패: "+error);return;}days=data.optJSONArray("days");if(days==null)days=new JSONArray();
                status.setText(id.equals("main")?"날짜를 선택하면 일정을 볼 수 있어요.":"Main과 동일 ID/계획 날짜 "+data.optInt("conflicts")+"건 · 병합 시 기존 Main 유지");
                renderGrid();renderDetails();
            });});
    }
    private int type(JSONObject x){String source=x.optString("source");if(source.equals("task"))return 1;if(source.equals("routine"))return 2;if(source.equals("deadline")||x.optBoolean("dday"))return 3;return 0;}
    private JSONArray visibleRows(JSONObject d){JSONArray out=new JSONArray();for(String key:new String[]{"items","life_items"}){JSONArray a=d.optJSONArray(key);if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);if(x!=null&&visibleTypes[type(x)])out.put(x);}}return out;}
    private String label(JSONObject x){if(x.optBoolean("skipped"))return "건너뜀 · "+x.optString("title");int t=type(x);if(t==1)return (x.optBoolean("completed")?"✓ ":"□ ")+x.optString("title");if(t==2)return x.optString("title")+" · "+routineStatus(x);if(t==3)return "D-Day · "+x.optString("title");return x.optString("title")+(x.optString("routine_group").isEmpty()?"":" · 체크");}
    private String routineStatus(JSONObject x){int due=x.optInt("due_count"),done=x.optInt("done_count"),skipped=x.optInt("skipped_count");return (due>0?(x.optBoolean("projected")?"예정 ":"미완료 ")+due+"개":"")+(done>0?(due>0?" · ":"")+"완료 "+done+"개":"")+(skipped>0?(due+done>0?" · ":"")+"건너뜀 "+skipped+"개":"");}
    private LocalDate routineDay(JSONObject x,LocalDate fallback){return LocalDate.parse(x.optString("routine_day",x.optString("plan_day",fallback.toString())));}
    private int color(JSONObject x){if(type(x)==1)return 0xff7b54a0;if(type(x)==2)return 0xff267d65;if(type(x)==3)return 0xffb15434;if(x.optBoolean("conflict"))return 0xffa15b24;return switch(x.optString("theme").split(" / ")[0]){case "공부"->0xff426da5;case "자기관리"->0xff438064;case "교류"->0xffa26d3d;case "스포츠"->0xff825ca3;case "행정"->0xffa35850;default->RoutineUi.MUTED;};}
    private String time(JSONObject x){if(x.optBoolean("all_day"))return "종일";java.time.ZonedDateTime start=Instant.ofEpochSecond(x.optLong("start")).atZone(DeadlineDay.KST),end=Instant.ofEpochSecond(x.optLong("end")).atZone(DeadlineDay.KST);return start.format(clock)+" ~ "+(end.toLocalDate().isAfter(start.toLocalDate())?"다음 날 ":"")+end.format(clock);}
    private void select(LocalDate day){selected=day;renderGrid();renderDetails();}
    private void renderGrid(){
        grid.removeAllViews();
        if(weekly||daily){renderTimeline();return;}
        LinearLayout header=new LinearLayout(this);grid.addView(header);
        for(String s:weekdays){TextView t=new TextView(this);t.setText(s);t.setGravity(Gravity.CENTER);header.addView(t,new LinearLayout.LayoutParams(0,-2,1));}
        for(int week=0;week<6;week++){
            LinearLayout row=new LinearLayout(this);grid.addView(row);
            for(int col=0;col<7;col++){
                JSONObject d=days.optJSONObject(week*7+col);if(d==null)continue;LocalDate date=LocalDate.parse(d.optString("day"));
                LinearLayout cell=new LinearLayout(this);cell.setOrientation(LinearLayout.VERTICAL);int pad=RoutineUi.dp(this,3);cell.setPadding(pad,pad,pad,pad);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,RoutineUi.dp(this,104),1);lp.setMargins(1,1,1,1);row.addView(cell,lp);
                cell.setBackground(RoutineUi.shape(this,date.equals(selected)?RoutineUi.SOFT:RoutineUi.WHITE,date.equals(selected)?RoutineUi.ACCENT:RoutineUi.BORDER,0));
                TextView number=new TextView(this);number.setText(String.valueOf(date.getDayOfMonth()));number.setTextSize(13);number.setTextColor(date.getMonthValue()==selected.getMonthValue()?RoutineUi.INK:RoutineUi.MUTED);cell.addView(number);
                JSONArray a=visibleRows(d);int tasks=0,routines=0,shown=0;
                for(int n=0;n<a.length();n++){JSONObject x=a.optJSONObject(n);if(type(x)==1){tasks++;continue;}if(type(x)==2){routines++;continue;}if(shown>=2)continue;TextView t=new TextView(this);t.setText(label(x));t.setTextSize(11);t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);t.setTextColor(color(x));cell.addView(t);shown++;}
                if(tasks+routines>0){TextView summary=new TextView(this);summary.setText((tasks>0?"할 일 "+tasks:"")+(tasks>0&&routines>0?" · ":"")+(routines>0?"루틴 "+routines:""));summary.setTextSize(10);summary.setTextColor(RoutineUi.ACCENT);cell.addView(summary);}
                if(a.length()-tasks-routines>shown){TextView more=new TextView(this);more.setText("+"+(a.length()-tasks-routines-shown));more.setTextSize(10);cell.addView(more);}
                cell.setContentDescription(date+" 표시 "+a.length()+"개");cell.setOnClickListener(v->{if(!weekly&&date.getMonthValue()!=selected.getMonthValue()){selected=date;loadRange();}else select(date);});
            }
        }
    }
    private void renderTimeline(){
        final int hour=RoutineUi.dp(this,48),height=hour*24,axis=RoutineUi.dp(this,46);
        int width=daily?Math.max(RoutineUi.dp(this,220),getResources().getDisplayMetrics().widthPixels-RoutineUi.dp(this,80)):RoutineUi.dp(this,116);
        HorizontalScrollView horizontal=new HorizontalScrollView(this);horizontal.setFillViewport(false);grid.addView(horizontal);
        LinearLayout columns=new LinearLayout(this);horizontal.addView(columns);
        LinearLayout times=new LinearLayout(this);times.setOrientation(LinearLayout.VERTICAL);columns.addView(times,new LinearLayout.LayoutParams(axis,-2));
        TextView corner=new TextView(this);corner.setText("시간");corner.setGravity(Gravity.CENTER);times.addView(corner,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,42)));
        TextView allLabel=new TextView(this);allLabel.setText("종일");allLabel.setGravity(Gravity.CENTER);times.addView(allLabel,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,112)));
        FrameLayout axisBox=new FrameLayout(this);times.addView(axisBox,new LinearLayout.LayoutParams(-1,height));
        for(int h=0;h<24;h++){TextView t=new TextView(this);t.setText(String.format(java.util.Locale.US,"%02d:00",h));t.setTextSize(11);t.setTextColor(RoutineUi.MUTED);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,hour);lp.topMargin=h*hour;axisBox.addView(t,lp);}
        for(int i=0;i<days.length();i++){
            JSONObject d=days.optJSONObject(i);if(d==null)continue;LocalDate local=LocalDate.parse(d.optString("day"));long anchor=local.atStartOfDay(DeadlineDay.KST).toEpochSecond();
            LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);columns.addView(col,new LinearLayout.LayoutParams(width,-2));
            TextView name=new TextView(this);name.setText(local.getMonthValue()+"/"+local.getDayOfMonth()+" "+weekdays[local.getDayOfWeek().getValue()-1]);name.setGravity(Gravity.CENTER);name.setTextColor(RoutineUi.INK);name.setBackgroundColor(local.equals(selected)?RoutineUi.SOFT:0xfff5f6f6);col.addView(name,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,42)));name.setOnClickListener(v->{selected=local;renderDetails();});
            LinearLayout all=new LinearLayout(this);all.setOrientation(LinearLayout.VERTICAL);ScrollView allScroll=new ScrollView(this);allScroll.addView(all);col.addView(allScroll,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,112)));
            FrameLayout frame=new FrameLayout(this);frame.setBackgroundColor(0xfffdfdfd);col.addView(frame,new LinearLayout.LayoutParams(-1,height));
            for(int h=0;h<24;h++){View line=new View(this);line.setBackgroundColor(0xffdce3e2);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,1);lp.topMargin=h*hour;frame.addView(line,lp);}
            JSONArray rows=visibleRows(d);
            java.util.ArrayList<Long> laneEnds=new java.util.ArrayList<>();java.util.ArrayList<Integer> lanes=new java.util.ArrayList<>();java.util.ArrayList<JSONObject> timed=new java.util.ArrayList<>();
            for(int j=0;j<rows.length();j++){JSONObject x=rows.optJSONObject(j);if(x.optBoolean("all_day")){TextView t=RoutineUi.label(all,label(x),12);t.setTextColor(color(x));t.setOnClickListener(v->timelineEvent(local,x));continue;}
                long begin=Math.max(anchor,x.optLong("start")),end=Math.min(anchor+86400,Math.max(x.optLong("end"),begin+900));if(begin>=end)continue;int lane=0;while(lane<laneEnds.size()&&laneEnds.get(lane)>begin)lane++;if(lane==laneEnds.size())laneEnds.add(end);else laneEnds.set(lane,end);timed.add(x);lanes.add(lane);}
            int laneWidth=Math.max(1,width/Math.max(1,laneEnds.size()));
            for(int j=0;j<timed.size();j++){JSONObject x=timed.get(j);long begin=Math.max(anchor,x.optLong("start")),end=Math.min(anchor+86400,Math.max(x.optLong("end"),begin+900));int top=(int)((begin-anchor)*hour/3600);int bottom=(int)((end-anchor)*hour/3600);
                TextView event=new TextView(this);event.setText(label(x)+"\n"+time(x));event.setTextSize(11);event.setTextColor(color(x));event.setPadding(RoutineUi.dp(this,3),1,1,0);event.setBackground(RoutineUi.shape(this,0xffedf3f4,color(x),3));event.setMaxLines(3);event.setEllipsize(android.text.TextUtils.TruncateAt.END);event.setContentDescription(x.optString("title")+" "+time(x));
                FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(Math.max(1,laneWidth-2),Math.max(1,Math.min(height-top,Math.max(RoutineUi.dp(this,18),bottom-top))));lp.leftMargin=lanes.get(j)*laneWidth;lp.topMargin=top;frame.addView(event,lp);event.setOnClickListener(v->timelineEvent(local,x));}
        }
    }
    private void timelineEvent(LocalDate local,JSONObject x){
        selected=local;renderDetails();String id=branch,day=local.toString();
        if(type(x)==1){new AlertDialog.Builder(this).setTitle(x.optString("title")).setMessage("할 일 · "+day).setItems(new String[]{x.optBoolean("completed")?"완료 취소":"완료","할 일 열기"},(d,w)->{if(w==0)toggleTask(x);else LifeUi.open(this,2,local,"");}).setNegativeButton("닫기",null).show();return;}
        if(type(x)==2){if(x.optBoolean("archived"))new AlertDialog.Builder(this).setTitle(x.optString("title")).setMessage("보관된 루틴 · "+routineStatus(x)).setPositiveButton("닫기",null).show();else LifeUi.open(this,3,routineDay(x,local),x.optString("routine_group"));return;}
        java.util.ArrayList<String> options=new java.util.ArrayList<>();java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
        if(id.equals("main")&&!x.optString("routine_group").isEmpty()){options.add("하위 체크리스트");actions.add(()->LifeUi.open(this,3,routineDay(x,local),x.optString("routine_group")));}
        if(CalendarItemEditor.supports(x)&&(id.equals("main")||meta()!=null&&"pending".equals(meta().optString("state")))){options.add("수정 / 삭제");actions.add(()->CalendarItemEditor.open(this,worker,config,x.optString("set_id",id),x,()->loadBranches()));}
        options.add("설명 보기");actions.add(()->openDescription(id,day,x));
        new AlertDialog.Builder(this).setTitle(time(x)+" · "+x.optString("title")).setItems(options.toArray(new String[0]),(d,w)->actions.get(w).run()).setNegativeButton("닫기",null).show();
    }
    private void quickTask(){
        if(busy)return;
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("할 일 제목");RoutineUi.field(input);
        LocalDate date=selected;
        new AlertDialog.Builder(this).setTitle(date+" 할 일 추가").setView(input).setNegativeButton("취소",null).setPositiveButton("추가",(d,w)->{
            String title=input.getText().toString().trim();if(title.isEmpty()){status.setText("할 일 제목을 입력하세요.");return;}try{taskWrite(new JSONObject().put("day",date.toString()).put("title",title));}catch(Exception e){status.setText(e.getMessage());}
        }).show();
    }
    private void toggleTask(JSONObject x){
        try{taskWrite(new JSONObject().put("day",x.optString("day",selected.toString())).put("id",x.optString("id")).put("action","done").put("done",!x.optBoolean("completed")));}catch(Exception e){status.setText(e.getMessage());}
    }
    private void taskWrite(JSONObject payload){
        if(busy||!branch.equals("main"))return;busy=true;status.setText("할 일 저장 중…");updateControls();
        String base=config.getString("address",""),token=config.getString("token","");
        worker.execute(()->{String error=null;try{Api.request(this,base,token,"/api/life/task",payload);}catch(Exception e){error=e.getMessage();}
            String err=error;runOnUiThread(()->{if(isDestroyed())return;busy=false;updateControls();if(!base.equals(config.getString("address",""))||!token.equals(config.getString("token",""))){status.setText("서버가 변경되었습니다.");return;}if(err==null)loadRange();else status.setText("저장 실패: "+err);});});
    }
    private void renderDetails(){
        details.removeAllViews();detailsTitle.setText(selected+" · 일정 / 할 일 / 루틴");
        for(int i=0;i<days.length();i++){JSONObject d=days.optJSONObject(i);if(d==null||!selected.toString().equals(d.optString("day")))continue;JSONArray a=visibleRows(d);
            if(a.length()==0){RoutineUi.label(details,"표시할 항목 없음",14);return;}
            LocalDate date=selected;
            for(int z=0;z<a.length();z++){JSONObject x=a.optJSONObject(z);LinearLayout card=LifeUi.section(details);
                if(type(x)==1){CheckBox task=new CheckBox(this);task.setText(x.optString("title"));task.setChecked(x.optBoolean("completed"));card.addView(task);task.setOnClickListener(v->{task.setChecked(x.optBoolean("completed"));toggleTask(x);});RoutineUi.label(card,"할 일",13);continue;}
                TextView t=RoutineUi.label(card,label(x),18);t.setTextColor(color(x));
                if(type(x)==2){LifeUi.action(card,x.optBoolean("archived")?"보관된 기록 보기":"하위 체크리스트 ›").setOnClickListener(v->timelineEvent(date,x));continue;}
                RoutineUi.label(card,time(x)+" · "+x.optString("theme")+(x.has("set_name")?" · "+x.optString("set_name"):"")+(x.optBoolean("completed")?" · 완료":"")+(x.optBoolean("skipped")?" · 건너뜀":"")+(x.optBoolean("conflict")?" · Main과 중복":"") ,14);
                if(branch.equals("main")&&!x.optString("routine_group").isEmpty())LifeUi.action(card,"하위 체크리스트 ›").setOnClickListener(v->LifeUi.open(this,3,routineDay(x,date),x.optString("routine_group")));
                card.setFocusable(true);card.setContentDescription(x.optString("title")+" · 일정 상세");card.setOnClickListener(v->timelineEvent(date,x));
            }
            if(d.optInt("count")>(d.optJSONArray("items")==null?0:d.optJSONArray("items").length()))RoutineUi.label(details,"일정 표시 한도 초과 · 추가 조회 필요",14);return;
        }
    }
    private void configureSet(){
        JSONObject x=meta();if(busy||x==null)return;
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(24,8,24,8);
        CheckBox enabled=new CheckBox(this);enabled.setText("Main에 적용");enabled.setChecked(x.optBoolean("enabled"));form.addView(enabled);
        EditText first=new EditText(this),last=new EditText(this);first.setSingleLine();last.setSingleLine();first.setHint("YYYY-MM-DD (비우면 제한 없음)");last.setHint("YYYY-MM-DD (비우면 제한 없음)");first.setText(x.optString("set_first",""));last.setText(x.optString("set_last",""));
        RoutineUi.label(form,"적용 시작일",14);form.addView(first);RoutineUi.label(form,"적용 종료일 (포함)",14);form.addView(last);
        EditText desc=DescriptionUi.field(this,form,x.optString("description",""));ScrollView scroll=new ScrollView(this);scroll.addView(form);
        new AlertDialog.Builder(this).setTitle(x.optString("name")).setMessage("활성화하면 선택 기간 동안 Main, 알림, 집중 모드에 반영됩니다. 가져온 일정은 최초/최종 날짜가 기본이며 종료 후 Main에 자동 병합됩니다. 직접 만든 상시 세트는 유지됩니다.").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장",(d,k)->{
            try{String from=first.getText().toString().trim(),to=last.getText().toString().trim();if(!from.isEmpty())LocalDate.parse(from);if(!to.isEmpty())LocalDate.parse(to);if(!from.isEmpty()&&!to.isEmpty()&&from.compareTo(to)>0)throw new IllegalArgumentException("기간 확인");
                setRequest("set",new JSONObject().put("id",x.optString("id")).put("enabled",enabled.isChecked()).put("first_day",from).put("last_day",to).put("description",DescriptionUi.value(desc.getText().toString())),false);
            }catch(Exception e){Toast.makeText(this,e.getMessage()==null?"날짜 및 설명을 확인하세요.":e.getMessage(),Toast.LENGTH_LONG).show();}
        }).show();
    }
    private void openDescription(String id,String day,JSONObject item){
        worker.execute(()->{JSONObject out=null;String error="";try{out=call("detail",new JSONObject().put("branch",id).put("day",day).put("source",item.optString("source")).put("id",item.optString("id")).put("start",item.optLong("start")));}catch(Exception e){error=e.getMessage();}
            JSONObject result=out;String err=error;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;if(result==null)status.setText(err);else DescriptionUi.show(this,result.optString("title"),result.optString("description",""));});});
    }
    private void exportSet(){
        if(busy||meta()==null)return;exportId=branch;exportIdentity=identity();startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"MyRoutine-set.json"),SET_EXPORT);
    }
    private void saveSetFile(Intent data){
        String id=exportId,who=exportIdentity;exportId="";exportIdentity="";
        if(data==null||data.getData()==null||!who.equals(identity())||!id.equals(branch))return;
        android.net.Uri uri=data.getData();busy=true;updateControls();
        worker.execute(()->{String msg;try{JSONObject r=call("export",new JSONObject().put("branch",id).put("format","json"));try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new java.io.IOException("파일 열기 실패");out.write(r.getString("content").getBytes(StandardCharsets.UTF_8));}msg="세트 JSON 저장 완료";}catch(Exception e){msg="저장 실패: "+e.getMessage();}
            String result=msg;runOnUiThread(()->{if(isDestroyed())return;busy=false;updateControls();status.setText(result);});});
    }
    private void chooseReplacement(){
        JSONObject x=meta();if(busy||x==null||!"pending".equals(x.optString("state")))return;
        new AlertDialog.Builder(this).setTitle("세트 전체 교체").setMessage("이 세트의 모든 일정을 새 JSON 파일로 바꿉니다. 기존 Main과 완료/사진 기록은 유지됩니다. 활성 세트의 적용 기간은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("파일 선택",(d,k)->{
            replaceId=x.optString("id");replaceIdentity=identity();startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),REPLACE_SET);
        }).show();
    }
    private void replaceFromFile(Intent data){
        String id=replaceId,who=replaceIdentity;replaceId="";replaceIdentity="";
        if(data==null||data.getData()==null||!id.equals(branch)||!who.equals(identity())){status.setText("교체 취소 · 세트 또는 서버 확인");return;}
        String base=config.getString("address",""),token=config.getString("token","");
        android.net.Uri uri=data.getData();busy=true;updateControls();status.setText("새 JSON 검증 및 교체 중");
        worker.execute(()->{JSONObject result=null;String error="";
            try(java.io.InputStream in=getContentResolver().openInputStream(uri);java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
                if(in==null)throw new java.io.IOException("파일 열기 실패");
                byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){if(out.size()+n>5*1024*1024)throw new java.io.IOException("5MB 이하 파일만 지원");out.write(buf,0,n);}
                if(isDestroyed()||isFinishing()||!who.equals(identity()))throw new java.io.IOException("교체 취소");
                result=Api.request(this,base,token,"/api/calendar/set/replace",new JSONObject().put("id",id).put("format","json").put("content",out.toString("UTF-8")));
            }catch(Exception e){error=e.getMessage();}
            JSONObject response=result;String err=error;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;updateControls();if(response==null){status.setText("교체 결과 확인 필요: "+err);return;}Toast.makeText(this,"세트 교체 완료",Toast.LENGTH_LONG).show();loadBranches();});
        });
    }
    private void makeSet(){
        if(busy||!branch.equals("main"))return;busy=true;updateControls();
        worker.execute(()->{JSONArray result=null;String err="";try{result=Api.request(this,config.getString("address",""),config.getString("token",""),"/api/blocks",null).getJSONArray("blocks");}catch(Exception e){err=e.getMessage();}
            JSONArray blocks=result;String error=err;runOnUiThread(()->{if(isDestroyed())return;busy=false;updateControls();if(blocks==null){status.setText(error);return;}if(blocks.length()==0){status.setText("이동할 Main 일반 일정 없음");return;}
                String[] labels=new String[blocks.length()];boolean[] chosen=new boolean[blocks.length()];for(int i=0;i<labels.length;i++){JSONObject b=blocks.optJSONObject(i);labels[i]=b.optString("title")+" · "+b.optString("theme");}
                new AlertDialog.Builder(this).setTitle("세트로 이동할 Main 일정 선택").setMultiChoiceItems(labels,chosen,(d,k,v)->chosen[k]=v).setNegativeButton("취소",null).setPositiveButton("다음",(d,k)->{
                    JSONArray ids=new JSONArray();for(int i=0;i<chosen.length;i++)if(chosen[i])ids.put(blocks.optJSONObject(i).optString("id"));if(ids.length()==0)return;
                    EditText name=new EditText(this);name.setSingleLine();name.setHint("예: 평상시 루틴");new AlertDialog.Builder(this).setTitle("새 일정 세트 이름").setMessage("선택 일정을 새 세트로 이동합니다. 처음에는 활성 상태로 유지합니다.").setView(name).setNegativeButton("취소",null).setPositiveButton("이동",(dd,kk)->{try{setRequest("set/move",new JSONObject().put("ids",ids).put("name",name.getText().toString().trim()),true);}catch(Exception ignored){}}).show();
                }).show();
            });
        });
    }
    private void setRequest(String path,JSONObject payload,boolean open){
        if(busy)return;busy=true;updateControls();worker.execute(()->{JSONObject result=null;String err="";try{result=call(path,payload);}catch(Exception e){err=e.getMessage();}
            JSONObject out=result;String error=err;runOnUiThread(()->{if(isDestroyed())return;busy=false;updateControls();if(out==null){status.setText("설정 실패: "+error);return;}if(open)branch=out.optString("id");loadBranches();});});
    }
    private void merge(){if(busy||meta()==null)return;String id=branch;new AlertDialog.Builder(this).setTitle("Main 캘린더에 병합").setMessage("가져온 브랜치의 모든 새 일정을 추가합니다. 같은 ID 및 날짜의 기존 Main 계획은 유지됩니다. 병합 후에는 알림 및 일정 옵션이 적용될 수 있습니다.").setNegativeButton("취소",null).setPositiveButton("병합",(d,w)->mutate("merge",id)).show();}
    private void discard(){if(busy||meta()==null)return;String id=branch;new AlertDialog.Builder(this).setTitle("브랜치 삭제").setMessage("세트 스냅샷을 삭제합니다. 적용 중인 세트 일정도 Main에서 사라집니다. 기존 Main 원본은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->mutate("discard",id)).show();}
    private void resetMain(){
        if(busy||!branch.equals("main"))return;
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("Main 초기화");
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Main 일정 전체 초기화")
            .setMessage("일반·반복·종일 일정, D-Day, 하루 계획 및 대학 시간표(휴강 포함)를 모두 비웁니다. 활성 일정 세트와 기존 예약 알림은 중지됩니다. JSON 백업 파일을 먼저 저장한 뒤 초기화하며 서버에도 백업 브랜치를 보관합니다. 가져온 브랜치, 테마, 앱 설정, 완료 기록 및 사진은 유지됩니다.\n\n계속하려면 Main 초기화 를 입력하세요.")
            .setView(input).setNegativeButton("취소",null).setPositiveButton("초기화",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!"Main 초기화".equals(input.getText().toString().trim())){input.setError("확인 문구를 정확하게 입력하세요");return;}
            dialog.dismiss();resetIdentity=identity();Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"MyRoutine-before-reset-"+LocalDateTime.now(DeadlineDay.KST).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+".json");startActivityForResult(i,RESET_EXPORT);
        }));dialog.show();
    }
    private String identity(){return EvidenceUpload.sha((config.getString("address","")+"\n"+config.getString("token","")).getBytes(StandardCharsets.UTF_8));}
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==SET_EXPORT){if(result==RESULT_OK)saveSetFile(data);else{exportId="";exportIdentity="";}return;}
        if(req==REPLACE_SET){if(result==RESULT_OK)replaceFromFile(data);else{replaceId="";replaceIdentity="";}return;}
        if(req!=RESET_EXPORT)return;
        if(result!=RESULT_OK||data==null||data.getData()==null){resetIdentity="";status.setText("백업 취소 · Main 유지");return;}
        if(!resetIdentity.equals(identity())||!branch.equals("main")){resetIdentity="";status.setText("서버 또는 브랜치가 변경되어 초기화를 취소했습니다.");return;}
        String base=config.getString("address",""),token=config.getString("token","");
        android.net.Uri uri=data.getData();resetIdentity="";busy=true;updateControls();status.setText("JSON 백업 저장 중");
        worker.execute(()->{
            JSONObject resultData=null;String error="";
            try{
                JSONObject backup=Api.request(this,base,token,"/api/calendar/reset/prepare",new JSONObject().put("branch","main"));
                byte[] bytes=backup.getString("content").getBytes(StandardCharsets.UTF_8);
                try(OutputStream stream=getContentResolver().openOutputStream(uri,"wt")){
                    if(stream==null)throw new java.io.IOException("파일을 열 수 없습니다");
                    stream.write(bytes);stream.flush();
                }
                if(isDestroyed()||isFinishing()||!base.equals(config.getString("address",""))||!token.equals(config.getString("token","")))throw new java.io.IOException("백업 저장됨 · 초기화 취소");
                resultData=Api.request(this,base,token,"/api/calendar/reset",new JSONObject().put("branch","main").put("confirm","Main 초기화").put("digest",backup.getString("digest")));
            }catch(Exception e){error=e.getMessage();}
            JSONObject out=resultData;String err=error;runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;updateControls();
                if(out==null){status.setText("초기화 미확인: "+err+" · 새로고침하여 확인하세요.");return;}
                new AlertDialog.Builder(this).setTitle("Main 초기화 완료").setMessage("JSON 백업 저장 완료 · 일정 "+out.optInt("blocks")+"개 / 계획 "+out.optInt("plans")+"일 / 수업 "+out.optInt("classes")+"개 초기화. 서버 백업 브랜치에서도 복원할 수 있습니다.").setPositiveButton("확인",null).show();loadBranches();
            });
        });
    }
    private void mutate(String path,String id){
        if(busy||!id.equals(branch))return;busy=true;updateControls();status.setText("처리 중");
        worker.execute(()->{JSONObject result=null;String error="";try{result=call(path,new JSONObject().put("id",id));}catch(Exception e){error=e.getMessage();}
            JSONObject out=result;String err=error;runOnUiThread(()->{if(isDestroyed())return;busy=false;updateControls();if(out==null){status.setText("처리 결과 확인 필요: "+err);return;}
                branch="main";if(path.equals("reset"))new AlertDialog.Builder(this).setTitle("Main 초기화 완료").setMessage("삭제: 일반 일정 "+out.optInt("blocks")+"개 · 하루 계획 "+out.optInt("plans")+"일 · 수업 "+out.optInt("classes")+"개\n"+(out.isNull("backup_id")?"백업할 일정 없음":"초기화 백업 브랜치 생성 완료. 필요하면 다시 병합할 수 있습니다.")+"\n기존 예약 알림은 중지되고, 완료 기록 및 설정은 유지됩니다.").setPositiveButton("확인",null).show();if(path.equals("merge"))new AlertDialog.Builder(this).setTitle("병합 완료").setMessage("추가 일정 "+out.optInt("blocks")+"개 · 하루 계획 "+out.optInt("plans")+"일 · 수업 "+out.optInt("classes")+"개 · 중복 건너뜀 "+out.optInt("duplicates")+"건").setPositiveButton("확인",null).show();loadBranches();
            });});
    }
    private boolean resumedOnce;
    @Override protected void onResume(){super.onResume();if(resumedOnce&&!busy)loadRange();resumedOnce=true;}
    @Override protected void onDestroy(){generation++;worker.shutdownNow();super.onDestroy();}
}
