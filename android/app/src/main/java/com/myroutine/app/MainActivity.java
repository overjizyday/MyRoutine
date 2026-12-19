package com.myroutine.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.time.*;
import java.util.concurrent.*;
import org.json.JSONArray;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private TextView status,focusStatus,date,serverDetail,agendaStatus,ddayTitle,ddayValue,ddayDetail;private LinearLayout ddayCard;private ProgressBar currentProgress;private Button currentDone,currentDescription,currentEdit,focusHome;private JSONArray banners=new JSONArray();private int bannerIndex;private long nextBanner;private String bannerIdentity="";private String requestedCompletion,requestedEdit,requestedEditIdentity;
    private LinearLayout agenda,lifeSummary; private Button retryPhotos,githubNow,githubSettings; private TextView githubStatus; private boolean githubBusy; private int githubMinutes=5; private long githubNextPoll;
    private LocalDate selected=LocalDate.now(DeadlineDay.KST);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String agendaIdentity="";
    private int requestId=0; private long lastLoad=0; private boolean loading=false;
    private JSONArray items=new JSONArray();
    private static final int BLOCK_CAMERA=74;
    private String pendingPhoto,pendingKey; private boolean completing;
    private SharedPreferences prefs,focus;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();if(System.currentTimeMillis()-lastLoad>30000&&!loading&&!completing)loadAgenda();handler.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ReminderService.channels(this);
        if(state!=null){pendingPhoto=state.getString("pendingPhoto");pendingKey=state.getString("pendingKey");}
        LinearLayout root=LifeUi.screen(this,0,()->selected);
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);root.addView(bar);
        TextView heading=new TextView(this);heading.setText("홈");RoutineUi.text(heading,28);bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button add=new Button(this);add.setText("+ 일정");RoutineUi.styleButton(add,"저장");bar.addView(add);add.setOnClickListener(v->startActivity(new Intent(this,BlockActivity.class).putExtra("day",selected.toString())));
        requestedCompletion=getIntent().getStringExtra("complete_key");requestedEdit=getIntent().getStringExtra("edit_key");requestedEditIdentity=getIntent().getStringExtra("edit_identity");getIntent().removeExtra("edit_key");getIntent().removeExtra("edit_identity");
        if(state!=null&&requestedEdit==null){requestedEdit=state.getString("requested_edit");requestedEditIdentity=state.getString("requested_edit_identity");}
        if(requestedCompletion==null)try{String d=getIntent().getStringExtra("calendar_day");if(d!=null)selected=LocalDate.parse(d);}catch(Exception ignored){}
        date=RoutineUi.label(root,"",21);
        LinearLayout days=new LinearLayout(this);root.addView(days);
        for(String name:new String[]{"‹","오늘","캘린더","›"}){Button b=new Button(this);b.setText(name);RoutineUi.styleButton(b,name);RoutineUi.rowButton(days,b);
            b.setOnClickListener(v->{if(name.equals("캘린더"))startActivity(new Intent(this,CalendarActivity.class).putExtra("day",selected.toString()));
                else choose(name.equals("오늘")?LocalDate.now(DeadlineDay.KST):selected.plusDays(name.equals("‹")?-1:1));});}
        LinearLayout hero=LifeUi.section(root);
        TextView eyebrow=RoutineUi.label(hero,"현재 / 다음 일정",13);eyebrow.setTextColor(RoutineUi.MUTED);
        focusStatus=RoutineUi.label(hero,"일정을 불러오는 중",20);focusStatus.setTextColor(RoutineUi.INK);
        currentProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);currentProgress.setMax(1000);hero.addView(currentProgress,new LinearLayout.LayoutParams(-1,RoutineUi.dp(this,12)));currentProgress.setVisibility(View.GONE);
        currentDone=RoutineUi.button(hero,"일정 완료");currentDone.setVisibility(View.GONE);currentDescription=RoutineUi.button(hero,"현재 일정 설명");currentDescription.setVisibility(View.GONE);
        currentEdit=RoutineUi.button(hero,"현재 일정 수정");currentEdit.setVisibility(View.GONE);
        focusHome=RoutineUi.button(hero,"집중 화면 열기 ›");focusHome.setVisibility(View.GONE);focusHome.setOnClickListener(v->openFocusHome());
        agendaStatus=RoutineUi.label(root,"",14);
        LifeUi.action(root,"+ 내일 계획 만들기").setOnClickListener(v->startActivity(new Intent(this,PlanActivity.class).putExtra("day",LocalDate.now(DeadlineDay.KST).plusDays(1).toString())));
        RoutineUi.label(root,"선택한 날짜의 일정",21);
        agenda=new LinearLayout(this);agenda.setOrientation(LinearLayout.VERTICAL);root.addView(agenda);
        lifeSummary=new LinearLayout(this);lifeSummary.setOrientation(LinearLayout.VERTICAL);root.addView(lifeSummary);
        ddayCard=LifeUi.section(root);RoutineUi.label(ddayCard,"다가오는 D-Day",17);
        ddayTitle=RoutineUi.label(ddayCard,"D-Day",20);
        ddayValue=RoutineUi.label(ddayCard,"",24);ddayValue.setTextColor(RoutineUi.ACCENT);
        ddayDetail=RoutineUi.label(ddayCard,"",14);
        ddayCard.setVisibility(View.GONE);
        ddayCard.setOnClickListener(v->advanceBanner(1,true));
        ddayCard.setOnTouchListener(new View.OnTouchListener(){float x;public boolean onTouch(View v,android.view.MotionEvent e){if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){x=e.getX();return true;}if(e.getAction()==android.view.MotionEvent.ACTION_UP){float delta=e.getX()-x;if(Math.abs(delta)>RoutineUi.dp(MainActivity.this,35))advanceBanner(delta<0?1:-1,true);else v.performClick();return true;}return true;}});
        RoutineUi.button(root,"새로고침").setOnClickListener(v->loadAgenda());
        retryPhotos=RoutineUi.button(root,"기기에 남은 사진 재전송");retryPhotos.setOnClickListener(v->retryEvidence());refreshEvidenceButton();

        status=new TextView(this);serverDetail=new TextView(this);githubStatus=new TextView(this);githubNow=new Button(this);githubSettings=new Button(this);
        if(prefs.getString("token","").isEmpty())RoutineUi.button(root,"설정 · 서버 연결").setOnClickListener(v->go(AppSettingsActivity.class));
        render();
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);requestedCompletion=intent.getStringExtra("complete_key");requestedEdit=intent.getStringExtra("edit_key");requestedEditIdentity=intent.getStringExtra("edit_identity");intent.removeExtra("edit_key");intent.removeExtra("edit_identity");if(requestedCompletion!=null)choose(LocalDate.now(DeadlineDay.KST));else try{String d=intent.getStringExtra("calendar_day");if(d!=null)choose(LocalDate.parse(d));}catch(Exception ignored){}}
    private void go(Class<?> cls){startActivity(new Intent(this,cls));}
    private void menu(LinearLayout root,String number,String title,String detail,Class<?> cls){
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);RoutineUi.card(root,row);
        TextView n=new TextView(this);n.setText(number);n.setTextSize(15);n.setTextColor(RoutineUi.ACCENT);n.setGravity(Gravity.CENTER);n.setBackground(RoutineUi.shape(this,RoutineUi.SOFT,0,12));row.addView(n,new LinearLayout.LayoutParams(RoutineUi.dp(this,46),RoutineUi.dp(this,46)));
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1);cp.leftMargin=RoutineUi.dp(this,13);row.addView(content,cp);
        RoutineUi.label(content,title,19);RoutineUi.label(content,detail,13);
        TextView arrow=new TextView(this);arrow.setText("›");arrow.setTextSize(27);arrow.setTextColor(RoutineUi.ACCENT);row.addView(arrow);
        row.setClickable(true);row.setFocusable(true);row.setContentDescription(title+" · "+detail);row.setOnClickListener(v->go(cls));
        row.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22176b62),null,RoutineUi.shape(this,0xffffffff,0,16)));
    }
    private void render(){
        status.setText(prefs.getString("status","수신을 시작해 주세요."));
        serverDetail.setText(prefs.getString("address","").isEmpty()?"서버 미설정":"개인 서버 · Tailscale");
        renderCurrent();
        focusHome.setVisibility(focusHomeAvailable()?View.VISIBLE:View.GONE);
        date.setText(selected.format(DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN)));
        if(!bannerIdentity.equals(DeadlineCache.identity(this))){banners=new JSONArray();ddayCard.setVisibility(View.GONE);}
        if(banners.length()>1&&SystemClock.elapsedRealtime()>=nextBanner)advanceBanner(1,true);

    }
    private boolean focusHomeAvailable(){long now=SystemClock.elapsedRealtime();return FocusHomeNavigation.available(now,focus.getLong("end_at",0),focus.getLong("deadline",0),focus.getLong("monitor_heartbeat",0),FocusOverlay.usageGranted(this)&&android.provider.Settings.canDrawOverlays(this));}
    private void openFocusHome(){if(!focusHomeAvailable()){Toast.makeText(this,"현재 활성화된 집중 화면이 없습니다.",Toast.LENGTH_SHORT).show();render();return;}try{startService(new Intent(this,ReminderService.class).setAction(ReminderService.SHOW_FOCUS_HOME));}catch(RuntimeException e){Toast.makeText(this,"집중 화면을 열지 못했습니다. 수신 서비스를 확인하세요.",Toast.LENGTH_SHORT).show();}}
    private void choose(LocalDate d){selected=d;items=new JSONArray();lifeSummary.removeAllViews();renderAgenda();render();loadAgenda();}
    private void drawer(){
        String[] labels={"오늘의 일정","대학 시간표","하루 계획","일정 관리","테마 관리","집중 모드","기상 알람","기존 예약 알림","통학 교통정보","가계부","스포츠 마이팀","수면 분석","설정"};
        Class<?>[] pages={null,TimetableActivity.class,PlanActivity.class,BlockActivity.class,ThemeActivity.class,FocusActivity.class,WakeActivity.class,ScheduleActivity.class,CommuteActivity.class,LedgerActivity.class,SportsActivity.class,SleepActivity.class,AppSettingsActivity.class};
        Dialog drawer=new Dialog(this);ScrollView scroll=new ScrollView(this);LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);scroll.addView(panel);int pad=RoutineUi.dp(this,16);panel.setPadding(pad,pad,pad,pad);panel.setBackgroundColor(RoutineUi.BG);
        RoutineUi.label(panel,"MyRoutine",27);try{RoutineUi.label(panel,"v"+getPackageManager().getPackageInfo(getPackageName(),0).versionName,14);}catch(android.content.pm.PackageManager.NameNotFoundException ignored){}RoutineUi.label(panel,prefs.getString("token","").isEmpty()?"서버 미인증":"서버 설정 저장됨 · "+prefs.getString("status",""),13);RoutineUi.label(panel,SettingsSync.status(),13);
        RoutineUi.button(panel,"닫기").setOnClickListener(v->drawer.dismiss());
        drawer.setContentView(scroll);
        for(int i=0;i<labels.length;i++){final int w=i;RoutineUi.button(panel,labels[i]).setOnClickListener(v->{drawer.dismiss();if(w==0)choose(LocalDate.now(DeadlineDay.KST));else go(pages[w]);});}
        Window window=drawer.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setGravity(Gravity.START|Gravity.TOP);}
        drawer.show();if(window!=null)window.setLayout(Math.min(RoutineUi.dp(this,330),(int)(getResources().getDisplayMetrics().widthPixels*.87)),WindowManager.LayoutParams.MATCH_PARENT);
    }
    private String timeRange(JSONObject x){long start=x.optLong("start"),end=x.optLong("end");boolean overnight=Instant.ofEpochSecond(end).atZone(DeadlineDay.KST).toLocalDate().isAfter(Instant.ofEpochSecond(start).atZone(DeadlineDay.KST).toLocalDate());return clock(start)+" ~ "+(overnight?"다음 날 ":"")+clock(end);}
    private String clock(long t){return Instant.ofEpochSecond(t).atZone(DeadlineDay.KST).format(DateTimeFormatter.ofPattern("HH:mm"));}
    private void renderCurrent(){long now=System.currentTimeMillis()/1000;JSONObject next=null,active=null;
        for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x==null||x.optBoolean("completed")||x.optBoolean("skipped")||x.optBoolean("all_day"))continue;if(x.optLong("start")<=now&&now<x.optLong("end")&&active==null)active=x;if(x.optLong("start")>now&&next==null)next=x;}
        currentProgress.setVisibility(active!=null?View.VISIBLE:View.GONE);currentDone.setVisibility(active!=null&&active.has("completion_key")?View.VISIBLE:View.GONE);
        currentEdit.setVisibility(active!=null&&CalendarItemEditor.supports(active)?View.VISIBLE:View.GONE);
        currentDescription.setVisibility(active!=null&&!active.optString("description","").isEmpty()?View.VISIBLE:View.GONE);
        if(active!=null){JSONObject target=active;currentEdit.setOnClickListener(v->editSchedule(target));currentDescription.setOnClickListener(v->DescriptionUi.show(this,target.optString("title"),target.optString("description","")));String day=selected.toString();currentProgress.setProgress((int)Math.max(0,Math.min(1000,1000*(now-active.optLong("start"))/Math.max(1,active.optLong("end")-active.optLong("start")))));currentDone.setOnClickListener(v->confirmCompletion(target,day));}
        focusStatus.setText(active!=null?active.optString("title")+" · "+((active.optLong("end")-now+59)/60)+"분 남음"+(next!=null?"\n다음 "+clock(next.optLong("start"))+" "+next.optString("title"):""):next!=null?"다음 "+clock(next.optLong("start"))+" · "+next.optString("title"):"예정된 일정 없음");}
    private void confirmCompletion(JSONObject item,String day){
        if(completing)return;
        new AlertDialog.Builder(this).setTitle(item.optString("title")+" · 수행 결과")
            .setItems(new String[]{"✓ 완료","△ 부분 완료","× 미수행","기록 취소"},(d,w)->{if(w==0)complete(item,day);else recordOutcome(item,day,new String[]{"","partial","missed","unrecorded"}[w]);})
            .setNegativeButton("닫기",null).show();
    }
    private void editSchedule(JSONObject row){if(CalendarItemEditor.supports(row))CalendarItemEditor.open(this,worker,prefs,row.optString("set_id","main"),row,()->loadAgenda());}
    private void showRequestedEdit(){
        if(requestedEdit==null)return;
        String key=requestedEdit,identity=requestedEditIdentity;requestedEdit=null;requestedEditIdentity=null;
        if(identity==null||!identity.equals(DeadlineCache.identity(this))){Toast.makeText(this,"서버 연결이 변경되었습니다. 현재 일정을 직접 선택하세요.",Toast.LENGTH_LONG).show();return;}
        for(int i=0;i<items.length();i++){JSONObject row=items.optJSONObject(i);if(row!=null&&key.equals(row.optString("completion_key"))&&CalendarItemEditor.supports(row)){editSchedule(row);return;}}
        Toast.makeText(this,"일정이 변경되었거나 삭제되었습니다. 현재 시간표에서 선택하세요.",Toast.LENGTH_LONG).show();
    }
    private void showRequestedCompletion(){
        if(requestedCompletion==null)return;
        String key=requestedCompletion;requestedCompletion=null;
        for(int i=0;i<items.length();i++){JSONObject r=items.optJSONObject(i);if(r!=null&&key.equals(r.optString("completion_key"))&&!r.optBoolean("completed")){confirmCompletion(r,selected.toString());return;}}
        Toast.makeText(this,"이미 완료되었거나 현재 일정이 아닙니다.",Toast.LENGTH_SHORT).show();
    }
    private void setBanners(JSONArray data,String identity){
        if(data==null||!identity.equals(DeadlineCache.identity(this)))return;
        String keep=banners.optJSONObject(bannerIndex)==null?"":banners.optJSONObject(bannerIndex).optString("id");
        banners=data;bannerIdentity=identity;bannerIndex=0;
        for(int i=0;i<data.length();i++)if(keep.equals(data.optJSONObject(i).optString("id")))bannerIndex=i;
        renderBanner(false);
    }
    private void advanceBanner(int direction,boolean animate){
        if(banners.length()==0)return;
        bannerIndex=(bannerIndex+direction+banners.length())%banners.length();renderBanner(animate);
    }
    private void renderBanner(boolean animate){
        JSONObject item=banners.optJSONObject(bannerIndex);
        if(item==null){ddayCard.setVisibility(View.GONE);return;}
        ddayCard.setVisibility(View.VISIBLE);ddayTitle.setText(item.optString("title"));ddayValue.setText(item.optString("dday"));
        String start=item.optString("start_day"),end=item.optString("end_day");
        ddayDetail.setText(item.optString("theme")+" · "+start+(start.equals(end)?"":" ~ "+end)+"   "+(bannerIndex+1)+"/"+banners.length());
        if(animate){ddayCard.animate().cancel();ddayCard.setTranslationX(RoutineUi.dp(this,48));ddayCard.setAlpha(.45f);ddayCard.animate().translationX(0).alpha(1).setDuration(250).start();}
        nextBanner=SystemClock.elapsedRealtime()+5000;
    }
    private void renderAgenda(){
        agenda.removeAllViews();refreshEvidenceButton();
        LinearLayout upcoming=new LinearLayout(this),pending=new LinearLayout(this);
        upcoming.setOrientation(LinearLayout.VERTICAL);pending.setOrientation(LinearLayout.VERTICAL);
        agenda.addView(upcoming);
        long now=System.currentTimeMillis()/1000;
        boolean today=selected.equals(LocalDate.now(DeadlineDay.KST));
        for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x==null)continue;
            boolean waiting=x.optBoolean("photo_pending")||(today&&!x.optBoolean("all_day")&&x.optLong("end")<=now);
            LinearLayout card=LifeUi.section(waiting?pending:upcoming);
            String theme=x.optString("theme"),group=theme.split(" / ")[0];int color=switch(group){case "공부"->0xff5884c4;case "자기관리"->0xff51a477;case "교류"->0xffcb9860;case "스포츠"->0xff9b78c2;case "행정"->0xffbf766a;default->RoutineUi.MUTED;};
            TextView tm=RoutineUi.label(card,(x.optBoolean("all_day")?"종일":timeRange(x))+"  ·  "+theme,14);tm.setTextColor(color);
            TextView title=RoutineUi.label(card,x.optString("title")+(x.optBoolean("skipped")?" (건너뜀)":""),17);
            if((!x.optBoolean("all_day")&&x.optLong("end")<System.currentTimeMillis()/1000)||x.optBoolean("skipped"))title.setTextColor(RoutineUi.MUTED);
            String details="";for(String k:new String[]{"professor","location","memo"})if(!x.optString(k).isEmpty())details+=(details.isEmpty()?"":" · ")+x.optString(k);
            if(!details.isEmpty())RoutineUi.label(card,details,14);
            if(x.has("set_id"))RoutineUi.label(card,"일정 세트 · "+x.optString("set_name"),14);
            final LocalDate occurrenceDay=selected;
            card.setFocusable(true);card.setContentDescription(x.optString("title")+" · 일정 상세");card.setOnClickListener(v->{
                java.util.ArrayList<String> options=new java.util.ArrayList<>();java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
                if(CalendarItemEditor.supports(x)){options.add("수정 / 삭제");actions.add(()->CalendarItemEditor.open(this,worker,prefs,x.optString("set_id","main"),x,()->loadAgenda()));}
                options.add("설명 보기 / 전체 복사");actions.add(()->DescriptionUi.show(this,x.optString("title"),x.optString("description","")));
                if(x.has("set_id")){options.add("일정 세트 보기");actions.add(()->startActivity(new Intent(this,CalendarActivity.class).putExtra("branch",x.optString("set_id")).putExtra("day",occurrenceDay.toString())));}
                else if(x.optString("source").equals("block")){options.add("고급 설정");actions.add(()->startActivity(new Intent(this,BlockActivity.class).putExtra("editId",x.optString("id"))));}
                else if(x.optString("source").equals("class")){if(!x.optBoolean("recurring")){options.add(x.optBoolean("skipped")?"수업 복원":"이날 휴강");actions.add(()->new AlertDialog.Builder(this).setMessage("이 날짜의 수업만 "+(x.optBoolean("skipped")?"복원":"휴강 처리")+"할까요?").setNegativeButton("취소",null).setPositiveButton("확인",(d,w)->classException(x,occurrenceDay)).show());}options.add("시간표");actions.add(()->go(TimetableActivity.class));}
                else if(x.optString("source").equals("plan")){options.add("하루 계획 열기");actions.add(()->startActivity(new Intent(this,PlanActivity.class).putExtra("day",occurrenceDay.toString())));}
                new AlertDialog.Builder(this).setTitle(x.optString("title")).setItems(options.toArray(new String[0]),(d,w)->actions.get(w).run()).setNegativeButton("닫기",null).show();
            });
            if(!x.optString("routine_group").isEmpty())LifeUi.action(card,"하위 체크리스트 ›").setOnClickListener(v->LifeUi.open(this,3,LocalDate.parse(x.optString("routine_day",x.optString("plan_day",occurrenceDay.toString()))),x.optString("routine_group")));
            if(x.has("completion_key")&&x.optLong("start")<=System.currentTimeMillis()/1000){
                String key=x.optString("completion_key"),day=selected.toString();
                if(x.optBoolean("photo_pending")){
                    RoutineUi.label(card,"수행 완료 · 사진 첨부 대기",14);
                    String name=EvidenceUpload.filename(prefs,key);
                    java.io.File file=new java.io.File(getFilesDir(),name);
                    RoutineUi.button(card,file.isFile()?"사진 전송 재시도":"사진 촬영 및 서버 첨부").setOnClickListener(v->{
                        if(file.isFile())uploadEvidence(key,name);else complete(x,day);
                    });
                    if(file.isFile())RoutineUi.button(card,"다시 촬영").setOnClickListener(v->openEvidence(key));
                }else if(!x.optBoolean("completed")){
                    if(x.optLong("end")<System.currentTimeMillis()/1000)RoutineUi.label(card,"지난 일정 · 미완료",14);
                    String outcome=x.optString("outcome");
                    if(outcome.equals("partial"))RoutineUi.label(card,"△ 부분 완료",14);
                    if(outcome.equals("missed"))RoutineUi.label(card,"× 미수행",14);
                    RoutineUi.button(card,"수행 결과 기록").setOnClickListener(v->confirmCompletion(x,day));
                }
            }
        }
        if(upcoming.getChildCount()==0)RoutineUi.label(upcoming,"앞으로 남은 일정 없음",15);
        if(pending.getChildCount()>0){RoutineUi.label(agenda,"지난 일정 / 사진 첨부 대기",18);agenda.addView(pending);}
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("pendingPhoto",pendingPhoto);state.putString("pendingKey",pendingKey);}
    private void recordOutcome(JSONObject item,String day,String outcome){
        if(completing)return;
        String base=prefs.getString("address",""),token=prefs.getString("token","");
        completing=true;
        worker.execute(()->{
            String error=null;
            try{Api.request(this,base,token,"/api/outcome",new JSONObject().put("day",day).put("key",item.optString("completion_key")).put("status",outcome));}
            catch(Exception e){error=e.getMessage();}
            String reason=error;
            runOnUiThread(()->{completing=false;if(isDestroyed()||isFinishing())return;
                if(reason!=null)agendaStatus.setText("기록 저장 실패: "+reason);else loadAgenda();});
        });
    }
    private void complete(JSONObject item,String day){
        if(completing)return;
        String key=item.optString("completion_key"),base=prefs.getString("address",""),token=prefs.getString("token","");
        completing=true;agendaStatus.setText("완료 기록 저장 중");
        worker.execute(()->{
            JSONObject out=null;String error="";
            try{out=Api.request(this,base,token,"/api/completion",new JSONObject().put("day",day).put("key",key));}catch(Exception e){error=e.getMessage();}
            JSONObject result=out;String reason=error;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;completing=false;
                if(result==null){agendaStatus.setText("완료 저장 실패: "+reason);return;}
                if(!base.equals(prefs.getString("address",""))||!token.equals(prefs.getString("token","")))return;
                loadAgenda();
                if(result.optBoolean("photo_pending")){
                    new AlertDialog.Builder(this).setTitle("사진 첨부").setMessage("수행 완료를 기록했어. 사진을 촬영하면 서버에 저장되고 하루 시간표에서 숨겨져. 지금 첨부하지 않아도 휴대폰을 사용할 수 있어.")
                        .setNegativeButton("나중에",null).setPositiveButton("촬영",(d,w)->openEvidence(key)).show();
                }
            });
        });
    }
    private void openEvidence(String key){
        if(completing||pendingKey!=null)return;
        try{pendingKey=key;pendingPhoto=EvidenceUpload.filename(prefs,key);
            getSharedPreferences("evidence_outbox",MODE_PRIVATE).edit().putString(pendingPhoto,key).commit();
            startActivityForResult(PhotoCaptureActivity.intent(this,pendingPhoto),BLOCK_CAMERA);
        }catch(Exception e){pendingKey=null;pendingPhoto=null;agendaStatus.setText("카메라 열기 실패");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request!=BLOCK_CAMERA)return;
        String name=pendingPhoto,key=pendingKey;pendingPhoto=null;pendingKey=null;
        if(result==RESULT_OK&&name!=null&&key!=null)uploadEvidence(key,name);else refreshEvidenceButton();
    }
    private void uploadEvidence(String key,String name){
        if(completing)return;
        if(!name.equals(EvidenceUpload.filename(prefs,key))){agendaStatus.setText("서버 인증이 변경됨 · 사진은 기기에 보관");return;}
        String base=prefs.getString("address",""),token=prefs.getString("token","");
        getSharedPreferences("evidence_outbox",MODE_PRIVATE).edit().putString(name,key).commit();
        completing=true;agendaStatus.setText("사진 서버 전송 중…");
        worker.execute(()->{
            String error="";boolean ok=false,deleted=false;
            try{
                java.io.File file=new java.io.File(getFilesDir(),name);
                EvidenceUpload.upload(this,base,token,key,file);
                ok=true;deleted=file.delete()||!file.exists();
                if(deleted)getSharedPreferences("evidence_outbox",MODE_PRIVATE).edit().remove(name).apply();
            }catch(Exception e){error=e.getMessage();}
            boolean saved=ok,removed=deleted;String reason=error;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;completing=false;
                if(saved){loadAgenda();Toast.makeText(this,removed?"서버에 사진 저장 · 기기 파일 삭제 완료":"서버에 사진 저장 · 기기 파일 삭제 실패",Toast.LENGTH_LONG).show();}
                else{agendaStatus.setText("전송 실패 · 사진은 기기에 보관: "+reason);renderAgenda();}
            });
        });
    }
    private java.util.Map.Entry<String,?> pendingEvidence(){
        for(java.util.Map.Entry<String,?> e:getSharedPreferences("evidence_outbox",MODE_PRIVATE).getAll().entrySet()){
            if(!(e.getValue() instanceof String))continue;
            String key=(String)e.getValue(),name=e.getKey();
            if(name.equals(EvidenceUpload.filename(prefs,key))&&new java.io.File(getFilesDir(),name).isFile())return e;
        }
        return null;
    }
    private void refreshEvidenceButton(){if(retryPhotos!=null)retryPhotos.setVisibility(pendingEvidence()==null?View.GONE:View.VISIBLE);}
    private void retryEvidence(){
        java.util.Map.Entry<String,?> e=pendingEvidence();
        if(e!=null)uploadEvidence((String)e.getValue(),e.getKey());else refreshEvidenceButton();
    }
    private void classException(JSONObject x,LocalDate day){
        String base=prefs.getString("address",""),key=prefs.getString("token","");
        worker.execute(()->{try{Api.request(this,base,key,"/api/timetable/skip",new JSONObject().put("id",x.optString("id")).put("day",day.toString()).put("skip",!x.optBoolean("skipped")));runOnUiThread(()->{if(!isDestroyed())loadAgenda();});}catch(Exception e){runOnUiThread(()->{if(!isDestroyed())agendaStatus.setText("변경 실패: "+e.getMessage());});}});
    }
    private void editGithubInterval(){
        EditText field=new EditText(this);field.setInputType(InputType.TYPE_CLASS_NUMBER);field.setText(String.valueOf(githubMinutes));
        new AlertDialog.Builder(this).setTitle("자동 동기화 간격 (1~60분)").setView(field).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{
            try{int n=Integer.parseInt(field.getText().toString());if(n<1||n>60)throw new IllegalArgumentException();githubRequest("/api/github-sync/settings",new JSONObject().put("interval_minutes",n));}
            catch(Exception e){Toast.makeText(this,"1~60분을 입력하세요",Toast.LENGTH_SHORT).show();}
        }).show();
    }
    private String githubTime(JSONObject data,String key){
        try{return java.time.OffsetDateTime.parse(data.getString(key)).atZoneSameInstant(DeadlineDay.KST).format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"));}
        catch(Exception e){return "—";}
    }
    private void githubRequest(String path,JSONObject body){
        if(githubBusy||isDestroyed())return;
        githubNextPoll=System.currentTimeMillis()+5000;
        String base=prefs.getString("address",""),token=prefs.getString("token","");
        if(base.isEmpty()||token.isEmpty()){githubStatus.setText("서버 연결 필요");githubNow.setEnabled(false);return;}
        githubBusy=true;githubNow.setEnabled(false);
        if(body!=null)githubStatus.setText("요청 중…");
        worker.execute(()->{
            JSONObject result=null;try{result=Api.request(this,base,token,path==null?"/api/github-sync":path,body);}catch(Exception ignored){}
            JSONObject data=result;
            runOnUiThread(()->{
                githubBusy=false;if(isDestroyed()||isFinishing())return;
                if(!base.equals(prefs.getString("address",""))||!token.equals(prefs.getString("token","")))return;
                if(data==null){githubStatus.setText("동기화 상태 조회 실패 (서버 버전 및 연결 확인)");return;}
                githubMinutes=data.optInt("interval_minutes",5);boolean enabled=data.optBoolean("enabled"),active=data.optBoolean("running")||data.optBoolean("queued");
                String status=!enabled?"토큰 미설정":active?"동기화 중 / 대기 중":switch(data.optString("result")){case "updated"->"업로드 완료";case "unchanged"->"변경 사항 없음";case "error"->"동기화 오류 (서버 로그 확인)";default->"아직 확인 전";};
                githubStatus.setText(status+" · 자동 "+githubMinutes+"분\n마지막 확인 "+githubTime(data,"last_checked")+"\n마지막 업로드 "+githubTime(data,"last_uploaded"));
                githubNow.setEnabled(enabled&&!active);githubNextPoll=System.currentTimeMillis()+(active?2000:15000);
            });
        });
    }
    private void loadAgenda(){
        SettingsSync.request();lastLoad=System.currentTimeMillis();String base=prefs.getString("address",""),key=prefs.getString("token","");
        if(base.isEmpty()||key.isEmpty()){agendaStatus.setText("메뉴에서 서버를 연결하세요.");return;}
        int id=++requestId;String day=selected.toString();loading=true;agendaStatus.setText("일정 동기화 중…");
        worker.execute(()->{JSONArray data=null;String error="";try{data=Api.request(this,base,key,"/api/agenda",new JSONObject().put("day",day)).getJSONArray("items");}catch(Exception e){error=e.getMessage();}
            JSONArray dd=null;String identity=DeadlineCache.identity(this);if(data!=null){try{long requested=SystemClock.elapsedRealtime();dd=Api.request(this,base,key,"/api/dday",null).getJSONArray("items");DeadlineCache.save(this,dd,base,key,requested);}catch(Exception ignored){}}
            JSONObject life=null;try{life=Api.request(this,base,key,"/api/life/day",new JSONObject().put("day",day));}catch(Exception ignored){}JSONObject living=life;JSONArray out=data,days=dd;String err=error;runOnUiThread(()->{if(isDestroyed()||id!=requestId||!base.equals(prefs.getString("address",""))||!key.equals(prefs.getString("token","")))return;loading=false;if(out!=null){items=out;agendaStatus.setText("");setBanners(days,identity);renderAgenda();renderLife(living);renderCurrent();showRequestedEdit();showRequestedCompletion();}else agendaStatus.setText("동기화 실패: "+err);});});
    }
    private void finishLifeTask(String id){
        String base=prefs.getString("address",""),key=prefs.getString("token",""),day=selected.toString();
        worker.execute(()->{try{JSONObject result=Api.request(this,base,key,"/api/life/task",new JSONObject().put("day",day).put("id",id).put("action","done").put("done",true));runOnUiThread(()->{if(!isDestroyed()&&day.equals(selected.toString())&&base.equals(prefs.getString("address",""))&&key.equals(prefs.getString("token","")))renderLife(result);});}catch(Exception e){runOnUiThread(()->{if(!isDestroyed())agendaStatus.setText("할 일 저장 실패: "+e.getMessage());});}});
    }
    private void renderLife(JSONObject data){
        lifeSummary.removeAllViews();RoutineUi.label(lifeSummary,"할 일",21);
        if(data==null){RoutineUi.label(lifeSummary,"할 일·루틴 조회 실패 (서버 업데이트 확인)",14);return;}
        JSONArray tasks=data.optJSONArray("tasks");int undone=0;
        if(tasks!=null)for(int i=0;i<tasks.length();i++){JSONObject t=tasks.optJSONObject(i);if(!t.optBoolean("done")){undone++;if(undone<=4){CheckBox box=new CheckBox(this);box.setText(t.optString("title"));lifeSummary.addView(box);box.setOnClickListener(v->{box.setChecked(false);finishLifeTask(t.optString("id"));});}}}
        LifeUi.action(lifeSummary,"미완료 "+undone+"개 · 할 일 열기 ›").setOnClickListener(v->LifeUi.open(this,2,selected,""));
        RoutineUi.label(lifeSummary,"루틴",21);JSONArray groups=data.optJSONArray("groups");
        if(groups!=null)for(int i=0;i<groups.length();i++){JSONObject g=groups.optJSONObject(i);JSONArray list=g.optJSONArray("items");int due=0;if(list!=null)for(int n=0;n<list.length();n++){JSONObject t=list.optJSONObject(n);if(t.optBoolean("due")&&"unrecorded".equals(t.optString("status")))due++;}LifeUi.action(lifeSummary,g.optString("title")+" · 남은 관리 "+due+"개 ›").setOnClickListener(v->LifeUi.open(this,3,selected,g.optString("id")));}
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    @Override protected void onResume(){super.onResume();String identity=DeadlineCache.identity(this);if(!identity.equals(agendaIdentity)){agendaIdentity=identity;requestId++;loading=false;items=new JSONArray();banners=new JSONArray();ddayCard.setVisibility(View.GONE);renderAgenda();render();}ReceptionRestore.startIfRequested(this);ScheduleWake.refresh(this);handler.removeCallbacks(refresh);handler.post(refresh);loadAgenda();}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
