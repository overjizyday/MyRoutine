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
    private TextView status,focusStatus,deadline,date,serverDetail,agendaStatus;
    private LinearLayout agenda;
    private LocalDate selected=LocalDate.now(DeadlineDay.KST);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private int requestId=0; private long lastLoad=0; private boolean loading=false;
    private JSONArray items=new JSONArray();
    private static final int BLOCK_CAMERA=74;
    private String pendingPhoto;
    private SharedPreferences prefs,focus;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){render();if(System.currentTimeMillis()-lastLoad>30000&&!loading)loadAgenda();handler.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("config",MODE_PRIVATE);focus=getSharedPreferences(FocusMonitor.PREFS,MODE_PRIVATE);
        ReminderService.channels(this);
        if(state!=null)pendingPhoto=state.getString("pendingPhoto");
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);
        RoutineUi.screen(this,scroll,root);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);return i;});scroll.requestApplyInsets();}
        LinearLayout bar=new LinearLayout(this);bar.setOrientation(LinearLayout.HORIZONTAL);root.addView(bar);
        Button menu=new Button(this);menu.setText("☰ 메뉴");RoutineUi.styleButton(menu,"메뉴");RoutineUi.rowButton(bar,menu);menu.setOnClickListener(v->drawer());
        Button add=new Button(this);add.setText("+ 일정");RoutineUi.styleButton(add,"저장");RoutineUi.rowButton(bar,add);add.setOnClickListener(v->startActivity(new Intent(this,BlockActivity.class).putExtra("day",selected.toString())));
        RoutineUi.label(root,"MyRoutine",32);
        date=RoutineUi.label(root,"",21);
        LinearLayout days=new LinearLayout(this);root.addView(days);
        for(String name:new String[]{"‹","오늘","캘린더","›"}){Button b=new Button(this);b.setText(name);RoutineUi.styleButton(b,name);RoutineUi.rowButton(days,b);
            b.setOnClickListener(v->{if(name.equals("캘린더"))new DatePickerDialog(this,(d,y,mo,day)->choose(LocalDate.of(y,mo+1,day)),selected.getYear(),selected.getMonthValue()-1,selected.getDayOfMonth()).show();
                else choose(name.equals("오늘")?LocalDate.now(DeadlineDay.KST):selected.plusDays(name.equals("‹")?-1:1));});}
        LinearLayout hero=RoutineUi.card(root);hero.setBackground(RoutineUi.shape(this,RoutineUi.ACCENT,0,20));
        TextView eyebrow=RoutineUi.label(hero,"현재 / 다음 일정",13);eyebrow.setTextColor(0xffd1ebe2);
        focusStatus=RoutineUi.label(hero,"일정을 불러오는 중",24);focusStatus.setTextColor(RoutineUi.WHITE);
        agendaStatus=RoutineUi.label(root,"",14);
        RoutineUi.label(root,"하루 시간표",22);
        agenda=new LinearLayout(this);agenda.setOrientation(LinearLayout.VERTICAL);root.addView(agenda);
        RoutineUi.button(root,"새로고침").setOnClickListener(v->loadAgenda());
        LinearLayout next=RoutineUi.card(root);RoutineUi.label(next,"다가오는 D-day",14);
        deadline=RoutineUi.label(next,"학사 일정을 조회하세요",21);next.setOnClickListener(v->go(DeadlineActivity.class));
        status=new TextView(this);serverDetail=new TextView(this);
        if(prefs.getString("token","").isEmpty())RoutineUi.button(root,"서버 연결 시작").setOnClickListener(v->connection());
        render();
    }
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
        date.setText(selected.format(DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN)));
        long now=System.currentTimeMillis()/1000;JSONObject d=DeadlineCache.item(this,now);
        deadline.setText(d==null?"학사 일정을 조회하세요":DeadlineDay.label(d.optLong("due"),now)+"  ·  "+d.optString("title")+(System.currentTimeMillis()-DeadlineCache.synced(this)>900000?"\n최근 동기화 정보":""));
    }
    private void choose(LocalDate d){selected=d;items=new JSONArray();renderAgenda();render();loadAgenda();}
    private void drawer(){
        String[] labels={"오늘의 일정","대학 시간표","학사 일정 / D-day","하루 계획","반복 일정 관리","테마 관리","집중 모드","기상 알람","기존 예약 알림","서버 연결 및 인증","수신 중지","인증 해제","시스템 앱 설정"};
        Dialog drawer=new Dialog(this);ScrollView scroll=new ScrollView(this);LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);scroll.addView(panel);int pad=RoutineUi.dp(this,16);panel.setPadding(pad,pad,pad,pad);panel.setBackgroundColor(RoutineUi.BG);
        RoutineUi.label(panel,"MyRoutine",27);RoutineUi.label(panel,prefs.getString("token","").isEmpty()?"서버 미인증":"서버 설정 저장됨 · "+prefs.getString("status",""),13);RoutineUi.label(panel,SettingsSync.status(),13);
        RoutineUi.button(panel,"닫기").setOnClickListener(v->drawer.dismiss());
        drawer.setContentView(scroll);
        for(int i=0;i<labels.length;i++){final int w=i;RoutineUi.button(panel,labels[i]).setOnClickListener(v->{drawer.dismiss();
            switch(w){case 0:choose(LocalDate.now(DeadlineDay.KST));break;case 1:go(TimetableActivity.class);break;case 2:go(DeadlineActivity.class);break;
            case 3:go(PlanActivity.class);break;case 4:go(BlockActivity.class);break;case 5:go(ThemeActivity.class);break;case 6:go(FocusActivity.class);break;case 7:go(WakeActivity.class);break;case 8:go(ScheduleActivity.class);break;case 9:connection();break;
            case 10:prefs.edit().putBoolean("reception_requested",false).apply();stopService(new Intent(this,ReminderService.class));prefs.edit().putString("status","수신 중지됨").apply();break;
            case 11:new AlertDialog.Builder(this).setMessage("이 기기의 서버 인증만 해제할까요? 서버 일정은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("해제",(a,b)->{prefs.edit().putBoolean("reception_requested",false).apply();stopService(new Intent(this,ReminderService.class));prefs.edit().remove("address").remove("token").putString("status","인증 해제").apply();requestId++;loading=false;items=new JSONArray();renderAgenda();render();agendaStatus.setText("메뉴에서 서버를 연결하세요.");}).show();break;
            case 12:startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));break;
            }});}
        Window window=drawer.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setGravity(Gravity.START|Gravity.TOP);}
        drawer.show();if(window!=null)window.setLayout(Math.min(RoutineUi.dp(this,330),(int)(getResources().getDisplayMetrics().widthPixels*.87)),WindowManager.LayoutParams.MATCH_PARENT);
    }
    private String clock(long t){return Instant.ofEpochSecond(t).atZone(DeadlineDay.KST).format(DateTimeFormatter.ofPattern("HH:mm"));}
    private void renderCurrent(){long now=System.currentTimeMillis()/1000;JSONObject next=null,active=null;
        for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x==null||x.optBoolean("skipped")||x.optBoolean("all_day"))continue;if(x.optLong("start")<=now&&now<x.optLong("end")&&active==null)active=x;if(x.optLong("start")>now&&next==null)next=x;}
        focusStatus.setText(active!=null?active.optString("title")+" · "+((active.optLong("end")-now+59)/60)+"분 남음"+(next!=null?"\n다음 "+clock(next.optLong("start"))+" "+next.optString("title"):""):next!=null?"다음 "+clock(next.optLong("start"))+" · "+next.optString("title"):"예정된 일정 없음");}
    private void renderAgenda(){
        agenda.removeAllViews();if(items.length()==0){RoutineUi.label(agenda,"등록된 일정 없음",15);return;}
        for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x==null)continue;LinearLayout card=RoutineUi.card(agenda);
            String theme=x.optString("theme"),group=theme.split(" / ")[0];int color=switch(group){case "공부"->0xff5884c4;case "자기관리"->0xff51a477;case "교류"->0xffcb9860;case "스포츠"->0xff9b78c2;case "행정"->0xffbf766a;default->RoutineUi.MUTED;};
            TextView tm=RoutineUi.label(card,(x.optBoolean("all_day")?"종일":clock(x.optLong("start"))+" ~ "+clock(x.optLong("end")))+"  ·  "+theme,14);tm.setTextColor(color);
            TextView title=RoutineUi.label(card,x.optString("title")+(x.optBoolean("skipped")?" (휴강)":""),20);
            if((!x.optBoolean("all_day")&&x.optLong("end")<System.currentTimeMillis()/1000)||x.optBoolean("skipped"))title.setTextColor(RoutineUi.MUTED);
            String details="";for(String k:new String[]{"professor","location","memo"})if(!x.optString(k).isEmpty())details+=(details.isEmpty()?"":" · ")+x.optString(k);
            if(!details.isEmpty())RoutineUi.label(card,details,14);
            if(x.optString("source").equals("block")){
                card.setOnClickListener(v->startActivity(new Intent(this,BlockActivity.class).putExtra("editId",x.optString("id"))));
                if(x.optBoolean("photo")&&!x.optBoolean("all_day")){
                    String name="block-photo-"+x.optString("id").replaceAll("[^a-zA-Z0-9]","")+"-"+x.optLong("start")+".jpg";
                    java.io.File file=new java.io.File(getFilesDir(),name);
                    if(file.exists()){ImageView view=new ImageView(this);view.setAdjustViewBounds(true);view.setMaxHeight(RoutineUi.dp(this,160));view.setImageBitmap(android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath()));card.addView(view);
                        RoutineUi.button(card,"첨부 사진 삭제").setOnClickListener(v->{if(file.delete())renderAgenda();});}
                    RoutineUi.button(card,file.exists()?"사진 다시 촬영":"사진 촬영 · 본폰에만 저장").setOnClickListener(v->{try{pendingPhoto=name;startActivityForResult(new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),BLOCK_CAMERA);}catch(Exception e){pendingPhoto=null;agendaStatus.setText("카메라를 열 수 없습니다.");}});
                }
            }
            if(x.optString("source").equals("class")){
                card.setOnClickListener(v->go(TimetableActivity.class));
                final LocalDate occurrenceDay=selected;
                RoutineUi.button(card,x.optBoolean("skipped")?"수업 복원":"이날 휴강").setOnClickListener(v->new AlertDialog.Builder(this).setMessage("이 날짜의 수업만 "+(x.optBoolean("skipped")?"복원":"휴강 처리")+"할까요?").setNegativeButton("취소",null).setPositiveButton("확인",(d,w)->classException(x,occurrenceDay)).show());
            }
            if(x.optString("source").equals("deadline"))card.setOnClickListener(v->go(DeadlineActivity.class));
            if(x.optString("source").equals("plan"))card.setOnClickListener(v->startActivity(new Intent(this,PlanActivity.class).putExtra("day",selected.toString())));
        }
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("pendingPhoto",pendingPhoto);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request!=BLOCK_CAMERA)return;String name=pendingPhoto;pendingPhoto=null;
        if(result!=RESULT_OK||name==null||!name.matches("block-photo-[a-zA-Z0-9]+-[0-9]+[.]jpg")||data==null||data.getExtras()==null)return;
        Object image=data.getExtras().get("data");if(!(image instanceof android.graphics.Bitmap))return;
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(getFilesDir(),name))){
            ((android.graphics.Bitmap)image).compress(android.graphics.Bitmap.CompressFormat.JPEG,85,out);renderAgenda();agendaStatus.setText("사진 첨부 완료 · 본폰에만 저장");
        }catch(Exception e){agendaStatus.setText("사진 저장 실패");}
    }
    private void classException(JSONObject x,LocalDate day){
        String base=prefs.getString("address",""),key=prefs.getString("token","");
        worker.execute(()->{try{Api.request(this,base,key,"/api/timetable/skip",new JSONObject().put("id",x.optString("id")).put("day",day.toString()).put("skip",!x.optBoolean("skipped")));runOnUiThread(()->{if(!isDestroyed())loadAgenda();});}catch(Exception e){runOnUiThread(()->{if(!isDestroyed())agendaStatus.setText("변경 실패: "+e.getMessage());});}});
    }
    private void loadAgenda(){
        SettingsSync.request();lastLoad=System.currentTimeMillis();String base=prefs.getString("address",""),key=prefs.getString("token","");
        if(base.isEmpty()||key.isEmpty()){agendaStatus.setText("메뉴에서 서버를 연결하세요.");return;}
        int id=++requestId;String day=selected.toString();loading=true;agendaStatus.setText("일정 동기화 중…");
        worker.execute(()->{JSONArray data=null;String error="";try{data=Api.request(this,base,key,"/api/agenda",new JSONObject().put("day",day)).getJSONArray("items");}catch(Exception e){error=e.getMessage();}
            if(data!=null){try{long requested=SystemClock.elapsedRealtime();JSONArray deadlines=Api.request(this,base,key,"/api/deadlines",null).getJSONArray("deadlines");DeadlineCache.save(this,deadlines,base,key,requested);}catch(Exception ignored){}}
            JSONArray out=data;String err=error;runOnUiThread(()->{if(isDestroyed()||id!=requestId)return;loading=false;if(out!=null){items=out;agendaStatus.setText("");renderAgenda();renderCurrent();}else agendaStatus.setText("동기화 실패: "+err);});});
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    private void connection(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,20);form.setPadding(p,p,p,p);
        RoutineUi.label(form,"서버 주소",16);EditText address=new EditText(this);address.setSingleLine(true);address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);address.setHint("http://100.x.x.x:8765");address.setText(prefs.getString("address",""));RoutineUi.field(address);RoutineUi.append(form,address,4,8);
        RoutineUi.label(form,"인증 키",16);EditText token=new EditText(this);token.setSingleLine(true);token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setHint("token.txt 인증 키");token.setText(prefs.getString("token",""));RoutineUi.field(token);RoutineUi.append(form,token,4,8);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("서버 연결").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장 및 수신 시작",null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(startReception(address.getText().toString(),token.getText().toString())){dialog.dismiss();loadAgenda();}});
    }
    private boolean startReception(String address,String token){try{
        String base=Api.validate(address),key=token.trim();if(!key.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("64자리 서버 인증 키를 입력하세요");
        if(!prefs.edit().putString("address",base).putString("token",key).putString("status","연결 중…").commit())throw new IllegalStateException("설정 저장 실패");
        DeadlineWidget.renderAll(this);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);return true;}
        launch();return true;
    }catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();return false;}}
    private void launch(){if(!getSystemService(NotificationManager.class).areNotificationsEnabled()){Toast.makeText(this,"알림 권한이 필요합니다",Toast.LENGTH_LONG).show();return;}startForegroundService(new Intent(this,ReminderService.class));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==10&&grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)launch();}
    @Override protected void onResume(){super.onResume();if(prefs.getBoolean("reception_requested",false)&&!prefs.getString("token","").isEmpty()&&!prefs.getString("address","").isEmpty()){try{startForegroundService(new Intent(this,ReminderService.class));}catch(RuntimeException ignored){}}handler.removeCallbacks(refresh);handler.post(refresh);loadAgenda();}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
