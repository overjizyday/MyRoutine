package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Server-cached, opt-in sports tracker. Provider keys are sent only to the personal server. */
public class SportsActivity extends Activity {
    static final String CHANNEL="sports-alerts";
    private static final String[] SPORTS={"football","baseball","basketball"};
    private static final String[] LABELS={"축구","야구","농구"};
    private static final DateTimeFormatter WHEN=DateTimeFormatter.ofPattern("M/d (E) HH:mm",Locale.KOREAN);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private SharedPreferences config;
    private LinearLayout teams,games,providers;
    private TextView status;
    private boolean busy;
    private JSONObject current;
    private final Runnable refresh=new Runnable(){public void run(){if(!isFinishing()&&!isDestroyed()){load();main.postDelayed(this,30000);}}};
    static void channel(Context c){
        NotificationChannel ch=new NotificationChannel(CHANNEL,"스포츠 마이팀 알림",NotificationManager.IMPORTANCE_DEFAULT);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);channel(this);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        RoutineUi.label(root,"스포츠 · 마이팀",26);
        RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());
        status=RoutineUi.label(root,"서버 조회 중",14);
        LinearLayout actions=new LinearLayout(this);root.addView(actions);
        rowButton(actions,"팀 추가",v->search());rowButton(actions,"새로고침",v->chooseRefresh());rowButton(actions,"알림 설정",v->startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,CHANNEL)));
        Button setup=RoutineUi.button(root,"데이터 제공처 / API 키 설정 ▾");providers=new LinearLayout(this);providers.setOrientation(LinearLayout.VERTICAL);root.addView(providers);providers.setVisibility(View.GONE);
        setup.setOnClickListener(v->{boolean open=providers.getVisibility()!=View.VISIBLE;providers.setVisibility(open?View.VISIBLE:View.GONE);setup.setText(open?"데이터 제공처 / API 키 설정 ▴":"데이터 제공처 / API 키 설정 ▾");});
        RoutineUi.label(root,"마이팀",18);teams=new LinearLayout(this);teams.setOrientation(LinearLayout.VERTICAL);root.addView(teams);
        RoutineUi.label(root,"경기 일정 / 결과",18);games=new LinearLayout(this);games.setOrientation(LinearLayout.VERTICAL);root.addView(games);
        load();
    }
    private void rowButton(LinearLayout row,String text,View.OnClickListener click){Button b=new Button(this);RoutineUi.styleButton(b,text);b.setText(text);RoutineUi.rowButton(row,b);b.setOnClickListener(click);}
    private JSONObject obj(Object... items){JSONObject o=new JSONObject();try{for(int i=0;i<items.length;i+=2)o.put((String)items[i],items[i+1]);}catch(JSONException e){throw new IllegalArgumentException(e);}return o;}
    private void request(String path,JSONObject body,Consumer<JSONObject> done,boolean quiet){
        if(busy)return;
        String base=config.getString("address",""),token=config.getString("token","");
        if(base.isEmpty()||token.isEmpty()){status.setText("서버 주소와 인증키를 먼저 설정하세요.");return;}
        busy=true;if(!quiet)status.setText("서버 연결 중…");
        worker.execute(()->{JSONObject data=null;String error="";
            try{data=Api.request(this,base,token,path,body);}catch(Exception e){error=e.getMessage();}
            JSONObject out=data;String message=error;runOnUiThread(()->{
                busy=false;if(isFinishing()||isDestroyed())return;
                if(!base.equals(config.getString("address",""))||!token.equals(config.getString("token",""))){status.setText("서버가 변경되었습니다. 다시 조회하세요.");return;}
                if(out==null){status.setText("조회 실패 · "+message);return;}if(!quiet)status.setText("조회 완료");done.accept(out);
            });
        });
    }
    private void load(){request("/api/sports/status",null,this::render,true);}
    private String sportName(String sport){for(int i=0;i<SPORTS.length;i++)if(SPORTS[i].equals(sport))return LABELS[i];return sport;}
    private JSONObject provider(String sport){if(current==null)return new JSONObject();JSONArray a=current.optJSONArray("providers");for(int i=0;a!=null&&i<a.length();i++){JSONObject p=a.optJSONObject(i);if(sport.equals(p.optString("sport")))return p;}return new JSONObject();}
    private String stamp(long t){return t<=0?"아직 없음":Instant.ofEpochSecond(t).atZone(DeadlineDay.KST).format(WHEN);}
    private boolean on(JSONObject t,String flag){return t.optInt(flag,0)!=0||t.optBoolean(flag,false);}
    private void render(JSONObject data){
        current=data;providers.removeAllViews();teams.removeAllViews();games.removeAllViews();
        RoutineUi.label(providers,"api-sports.io에서 발급한 종목별 키를 등록하세요. 자동 갱신은 사용량 한도 안에서만 실행됩니다. 키는 개인 서버에 저장되고 앱에서 다시 조회할 수 없습니다.",13);
        for(String sport:SPORTS){JSONObject p=provider(sport);boolean configured=p.optBoolean("configured");LinearLayout box=RoutineUi.card(providers);RoutineUi.label(box,sportName(sport)+" · "+(configured?"연결 설정됨":"키 필요"),17);
            RoutineUi.label(box,"오늘 요청 "+p.optInt("used")+"/"+p.optInt("budget",90)+(p.optInt("remaining",-1)>=0?" · 제공처 잔여 "+p.optInt("remaining"):"")+"\n최근 요청 "+stamp(p.optLong("last_attempt"))+(p.optString("error").isEmpty()?"":"\n"+p.optString("error")),13);
            RoutineUi.button(box,"API 키 / 한도 수정").setOnClickListener(v->configure(sport,p));
        }
        JSONArray list=data.optJSONArray("teams");
        if(list==null||list.length()==0)RoutineUi.label(teams,"아직 등록된 팀이 없습니다. API 키 등록 후 팀을 검색하세요.",14);
        for(int i=0;list!=null&&i<list.length();i++){
            JSONObject t=list.optJSONObject(i);LinearLayout row=RoutineUi.card(teams);RoutineUi.label(row,t.optString("name"),18);
            RoutineUi.label(row,sportName(t.optString("sport"))+" · "+t.optString("country")+" · 알림 "+(on(t,"alert_start")?"시작 ":"")+(on(t,"alert_score")?"점수 ":"")+(on(t,"alert_end")?"종료":""),13);
            LinearLayout bar=new LinearLayout(this);row.addView(bar);rowButton(bar,"알림 변경",v->teamDialog(t,false));rowButton(bar,"삭제",v->new AlertDialog.Builder(this).setMessage(t.optString("name")+"을 마이팀에서 제외할까요?").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->request("/api/sports/team",obj("action","delete","sport",t.optString("sport"),"team_id",t.optInt("team_id")),this::render,false)).show());
        }
        JSONArray matches=data.optJSONArray("games");int shown=0;
        for(String group:new String[]{"live","scheduled","finished","inactive","unknown"}){
            ArrayList<JSONObject> items=new ArrayList<>();for(int i=0;matches!=null&&i<matches.length();i++){JSONObject m=matches.optJSONObject(i);if(group.equals(m.optString("state")))items.add(m);}
            if(items.isEmpty())continue;
            if(group.equals("finished"))Collections.reverse(items);
            RoutineUi.label(games,switch(group){case "live"->"진행 중";case "scheduled"->"예정";case "finished"->"최근 결과";default->"상태 확인 필요";},16);
            for(JSONObject m:items){if(shown++>=120)break;JSONObject h=m.optJSONObject("home"),a=m.optJSONObject("away");if(h==null||a==null)continue;
                LinearLayout box=RoutineUi.card(games);RoutineUi.label(box,h.optString("name")+"  "+score(h)+" : "+score(a)+"  "+a.optString("name"),18);
                RoutineUi.label(box,sportName(m.optString("sport"))+" · "+m.optString("league")+" · "+stamp(m.optLong("timestamp"))+"\n"+m.optString("progress")+" · 갱신 "+stamp(m.optLong("updated")),13);
            }
        }
        if(shown==0)RoutineUi.label(games,"수집된 경기가 없습니다. 팀을 등록하면 서버가 최근 경기와 앞으로 7일 일정을 순차 조회합니다.",14);
        status.setText("서버 조회 "+stamp(data.optLong("server_time"))+" · 제공처 지연/요청 한도 적용");
    }
    private String score(JSONObject x){return x.isNull("score")?"–":String.valueOf(x.optInt("score"));}
    private EditText field(LinearLayout root,String hint,String text,int type){EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setHint(hint);e.setText(text);RoutineUi.field(e);RoutineUi.append(root,e,4,4);return e;}
    private LinearLayout form(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,16);root.setPadding(p,p,p,p);return root;}
    private void configure(String sport,JSONObject p){
        LinearLayout root=form();RoutineUi.label(root,"API-Sports "+sportName(sport)+" 키 · 빈칸은 기존 키 유지. 무료 요금제의 제한에 맞춰 기본 90회/일입니다.",14);
        EditText key=field(root,"API 키", "",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText budget=field(root,"일일 요청 한도 (10~2000)",String.valueOf(p.optInt("budget",90)),InputType.TYPE_CLASS_NUMBER);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(sportName(sport)+" 제공처").setView(root).setNegativeButton("취소",null).setPositiveButton("저장",null).setNeutralButton("키 제거",(d,w)->new AlertDialog.Builder(this).setMessage("이 종목의 자동 조회를 중지하고 제공처 키를 삭제할까요? 마이팀은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("제거",(a,b)->request("/api/sports/config",obj("sport",sport,"clear",true,"budget",p.optInt("budget",90)),this::render,false)).show()).create();
        dialog.setOnShowListener(v->{dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{try{int limit=Integer.parseInt(budget.getText().toString());if(limit<10||limit>2000)throw new IllegalArgumentException();String secret=key.getText().toString().trim();dialog.dismiss();request("/api/sports/config",obj("sport",sport,"key",secret,"budget",limit),this::render,false);}catch(RuntimeException e){budget.setError("10~2000 확인");}});});dialog.show();
    }
    private void search(){
        if(busy)return;LinearLayout root=form();Spinner spin=new Spinner(this);spin.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,LABELS));RoutineUi.append(root,spin,4,4);EditText query=field(root,"팀 영문 이름 (3자 이상)","",InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this).setTitle("마이팀 검색").setView(root).setNegativeButton("취소",null).setPositiveButton("검색",(d,w)->{String selected=SPORTS[spin.getSelectedItemPosition()];String q=query.getText().toString().trim();if(q.length()<3){status.setText("팀 이름 3자 이상 입력");return;}if(!provider(selected).optBoolean("configured")){configure(selected,provider(selected));return;}
            request("/api/sports/search",obj("sport",selected,"query",q),out->{JSONArray found=out.optJSONArray("teams");if(found==null||found.length()==0){status.setText("검색 결과 없음 · 영문 이름으로 다시 검색하세요.");return;}String[] names=new String[found.length()];for(int i=0;i<names.length;i++){JSONObject t=found.optJSONObject(i);names[i]=t.optString("name")+" · "+t.optString("country");}
                new AlertDialog.Builder(this).setTitle("팀 선택").setItems(names,(a,i)->teamDialog(found.optJSONObject(i),true)).setNegativeButton("닫기",null).show();},false);
        }).show();
    }
    private void teamDialog(JSONObject t,boolean fresh){
        String[] labels={"경기 시작","점수 변경","경기 종료"};boolean[] checks={fresh||on(t,"alert_start"),!fresh&&on(t,"alert_score"),fresh||on(t,"alert_end")};
        new AlertDialog.Builder(this).setTitle(t.optString("name")+" 알림").setMultiChoiceItems(labels,checks,(d,i,on)->checks[i]=on).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->request("/api/sports/team",obj("action","save","sport",t.optString("sport"),"team_id",t.optInt("team_id"),"name",t.optString("name"),"country",t.optString("country"),"alert_start",checks[0],"alert_score",checks[1],"alert_end",checks[2]),this::render,false)).show();
    }
    private void chooseRefresh(){new AlertDialog.Builder(this).setTitle("오늘 경기 갱신 요청").setItems(LABELS,(d,i)->request("/api/sports/refresh",obj("sport",SPORTS[i]),out->{render(out);status.setText("서버 갱신 요청 · 요청 한도/대기 시간 적용");},false)).setNegativeButton("닫기",null).show();}
    @Override protected void onResume(){super.onResume();main.removeCallbacks(refresh);main.postDelayed(refresh,30000);}
    @Override protected void onPause(){main.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){main.removeCallbacks(refresh);worker.shutdownNow();super.onDestroy();}
}
