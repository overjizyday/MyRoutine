package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.graphics.Insets;
import android.os.*;
import android.view.WindowInsets;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;

public class DeadlineActivity extends Activity {
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter FMT=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config;
    private LinearLayout list;
    private TextView status;
    private Spinner filter;
    private CheckBox completed;
    private Button refresh,add;
    private JSONArray items=new JSONArray();
    private boolean busy,loaded;
    private String[] categories={"all","exam","assignment","semester","other"};
    private String[] labels={"전체","시험","과제","개강·학사","기타"};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);config=getSharedPreferences("config",MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);
        scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,insets)->{
            Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(b.left,b.top,b.right,b.bottom);return insets;});scroll.requestApplyInsets();}
        label(root,"학사 일정 · D-day",26);
        button(root,"뒤로").setOnClickListener(v->finish());
        label(root,"시험, 과제, 개강 등의 마감 일정을 확인합니다. 본폰과 PC에서 추가·수정·삭제할 수 있습니다. 위젯에는 선택한 일정 또는 가장 가까운 미완료 일정이 표시됩니다. 집중 모드와 기상 알람에는 영향을 주지 않습니다.",15);
        add=button(root,"학사 일정 추가");add.setOnClickListener(v->editor(null));
        button(root,"위젯 일정 자동 선택").setOnClickListener(v->{DeadlineCache.select(this,"");if(loaded)render();});
        button(root,"D-day 배경화면 미리보기").setOnClickListener(v->wallpaper());
        label(root,"배경화면은 적용 시점의 정적 이미지입니다. 매일 자동 변경하지 않습니다. 홈 화면 위젯은 날짜를 다시 계산합니다.",14);
        filter=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);filter.setAdapter(adapter);root.addView(filter);
        completed=new CheckBox(this);completed.setText("완료 항목 포함");root.addView(completed);
        refresh=button(root,"새로고침");status=label(root,"조회 대기",15);
        list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);root.addView(list);
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){if(loaded)render();}
            public void onNothingSelected(AdapterView<?> p){}
        });
        completed.setOnCheckedChangeListener((v,x)->{if(loaded)render();});
        refresh.setOnClickListener(v->request(null,null));request(null,null);
    }
    private TextView label(LinearLayout root,String text,int size){TextView t=new TextView(this);t.setText(text);t.setTextSize(size);root.addView(t);return t;}
    private Button button(LinearLayout root,String text){Button b=new Button(this);b.setText(text);root.addView(b);return b;}
    private String category(String c){for(int i=1;i<categories.length;i++)if(categories[i].equals(c))return labels[i];return c;}
    private void render(){
        list.removeAllViews();String category=categories[filter.getSelectedItemPosition()];int count=0;
        for(int i=0;i<items.length();i++){
            JSONObject d=items.optJSONObject(i);if(d==null)continue;boolean done=d.optInt("done")==1;
            if((done&&!completed.isChecked())||(!"all".equals(category)&&!category.equals(d.optString("category"))))continue;
            count++;
            LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
            int pad=(int)(12*getResources().getDisplayMetrics().density);card.setPadding(pad,pad,pad,pad);
            label(card,d.optString("dday")+" · "+d.optString("title"),21);
            label(card,category(d.optString("category"))+(d.optString("course").isEmpty()?"":" · "+d.optString("course")),15);
            label(card,Instant.ofEpochSecond(d.optLong("due")).atZone(KST).format(FMT)+" KST"+(done?" · 완료":d.optBoolean("overdue")?" · 기한 지남":""),15);
            if(!d.optString("notes").isEmpty())label(card,d.optString("notes"),15);
            JSONArray offsets=d.optJSONArray("offsets");StringBuilder text=new StringBuilder("알림: ");
            if(offsets==null||offsets.length()==0)text.append("없음");else for(int j=0;j<offsets.length();j++){if(j>0)text.append(", ");int n=offsets.optInt(j);text.append(n==0?"D-day":"D-"+n);}
            label(card,text.toString(),14);
            Button toggle=button(card,done?"완료 취소":"완료 처리");toggle.setEnabled(!busy);
            toggle.setOnClickListener(v->{if(busy)return;try{request("/api/deadlines/done",new JSONObject().put("id",d.optString("id")).put("done",!done));}catch(JSONException ignored){}});
            Button edit=button(card,"수정");edit.setEnabled(!busy);edit.setOnClickListener(v->editor(d));
            Button del=button(card,"삭제");del.setEnabled(!busy);del.setOnClickListener(v->{
                if(busy)return;new AlertDialog.Builder(this).setMessage("이 일정을 삭제할까요?")
                    .setNegativeButton("취소",null).setPositiveButton("삭제",(dialog,w)->{
                        try{request("/api/deadlines/delete",new JSONObject().put("id",d.optString("id")));}catch(JSONException ignored){}
                    }).show();
            });
            if(!done){
                Button pin=button(card,d.optString("id").equals(DeadlineCache.selected(this))?"위젯 지정됨":"위젯에 표시");
                pin.setEnabled(!busy);pin.setOnClickListener(v->{DeadlineCache.select(this,d.optString("id"));render();});
            }
            list.addView(card);android.view.View line=new android.view.View(this);line.setBackgroundColor(0xffdddddd);list.addView(line,new LinearLayout.LayoutParams(-1,1));
        }
        if(count==0)label(list,"표시할 일정이 없습니다.",16);
    }
    private EditText field(LinearLayout root,String hint,String value,int max){
        EditText e=new EditText(this);e.setHint(hint);e.setText(value);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});root.addView(e);return e;
    }
    private void editor(JSONObject d){
        if(busy)return;
        ScrollView scroll=new ScrollView(this);LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);form.setPadding(pad,pad,pad,pad);scroll.addView(form);
        EditText title=field(form,"제목",d==null?"":d.optString("title"),100);
        Spinner type=new Spinner(this);String[] names={"시험","과제","개강·학사","기타"};
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,names);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);type.setAdapter(adapter);form.addView(type);
        if(d!=null)for(int i=1;i<categories.length;i++)if(categories[i].equals(d.optString("category")))type.setSelection(i-1);
        EditText course=field(form,"과목명 (선택)",d==null?"":d.optString("course"),80);
        LocalDateTime[] due={d==null?LocalDate.now(KST).plusDays(1).atTime(23,59):LocalDateTime.ofInstant(Instant.ofEpochSecond(d.optLong("due")),KST)};
        Button date=button(form,""),time=button(form,"");
        Runnable show=()->{date.setText("날짜: "+due[0].toLocalDate());time.setText("시각 (KST): "+due[0].toLocalTime().withSecond(0).withNano(0));};show.run();
        date.setOnClickListener(v->new DatePickerDialog(this,(view,y,m,day)->{due[0]=LocalDateTime.of(LocalDate.of(y,m+1,day),due[0].toLocalTime());show.run();},due[0].getYear(),due[0].getMonthValue()-1,due[0].getDayOfMonth()).show());
        time.setOnClickListener(v->new TimePickerDialog(this,(view,h,m)->{due[0]=LocalDateTime.of(due[0].toLocalDate(),LocalTime.of(h,m));show.run();},due[0].getHour(),due[0].getMinute(),true).show());
        EditText notes=field(form,"메모",d==null?"":d.optString("notes"),1000);
        StringBuilder existing=new StringBuilder();JSONArray old=d==null?null:d.optJSONArray("offsets");
        if(old!=null)for(int i=0;i<old.length();i++){if(i>0)existing.append(",");existing.append(old.optInt(i));}
        label(form,"D-n 알림 일수 (선택, 쉼표 구분, 0은 당일). 비워 두면 알림 없음.",14);
        EditText offsets=field(form,"예: 14,7,1,0",existing.toString(),60);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(d==null?"학사 일정 추가":"학사 일정 수정").setView(scroll)
            .setNegativeButton("취소",null).setPositiveButton("저장",null).create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                if(title.getText().toString().trim().isEmpty())throw new IllegalArgumentException("제목을 입력하세요.");
                java.util.TreeSet<Integer> days=new java.util.TreeSet<>();String raw=offsets.getText().toString().trim();
                if(!raw.isEmpty())for(String part:raw.split(",",-1)){
                    if(!part.trim().matches("[0-9]{1,3}"))throw new IllegalArgumentException("알림 일수를 확인하세요.");
                    int n=Integer.parseInt(part.trim());if(n>365)throw new IllegalArgumentException("알림은 최대 365일 전입니다.");days.add(n);
                }
                if(days.size()>10)throw new IllegalArgumentException("알림은 최대 10개입니다.");
                JSONArray a=new JSONArray();for(int n:days)a.put(n);
                JSONObject data=new JSONObject().put("title",title.getText().toString().trim()).put("category",categories[type.getSelectedItemPosition()+1])
                    .put("course",course.getText().toString()).put("due",due[0].atZone(KST).toEpochSecond()).put("notes",notes.getText().toString()).put("offsets",a);
                if(d!=null)data.put("id",d.optString("id"));dialog.dismiss();request("/api/deadlines",data);
            }catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}
        });
    }
    private void wallpaper(){
        if(busy)return;
        long now=System.currentTimeMillis()/1000;JSONObject item=DeadlineCache.item(this,now);
        if(item==null){Toast.makeText(this,"먼저 미완료 일정을 조회하세요.",Toast.LENGTH_SHORT).show();return;}
        if(System.currentTimeMillis()-DeadlineCache.synced(this)>900000){
            Toast.makeText(this,"먼저 새로고침하여 최신 일정을 확인하세요.",Toast.LENGTH_LONG).show();return;
        }
        android.graphics.Bitmap image=DeadlineWallpaper.make(item,now);
        ImageView preview=new ImageView(this);preview.setImageBitmap(image);preview.setAdjustViewBounds(true);
        preview.setMaxHeight((int)(420*getResources().getDisplayMetrics().density));
        new AlertDialog.Builder(this).setTitle("홈 배경화면 미리보기")
            .setMessage("현재 홈 배경화면이 교체됩니다. 잠금 화면은 별도로 변경하지 않으며 이전 배경은 자동 복구하지 않습니다. D-day는 적용 시점 기준입니다.")
            .setView(preview).setNegativeButton("취소",null).setPositiveButton("홈 배경 적용",(d,w)->{
                worker.execute(()->{String msg;try{DeadlineWallpaper.apply(getApplicationContext(),image);msg="홈 배경화면 적용 완료";}catch(Exception e){msg="배경화면 적용 실패: "+e.getMessage();}
                    String result=msg;runOnUiThread(()->{if(!isDestroyed())Toast.makeText(this,result,Toast.LENGTH_LONG).show();});});
            }).show();
    }
    private void request(String path,JSONObject change){
        if(busy)return;String base=config.getString("address",""),key=config.getString("token","");
        if(base.isEmpty()||key.isEmpty()){status.setText("메인 화면에서 서버 주소와 인증 키를 저장하세요.");return;}
        busy=true;refresh.setEnabled(false);add.setEnabled(false);status.setText("서버 연결 중…");if(loaded)render();
        worker.execute(()->{
            JSONArray data=null;String message="조회 완료";boolean changed=false;
            try{
                if(change!=null){Api.request(this,base,key,path,change);changed=true;message="변경 완료";}
                long requested=SystemClock.elapsedRealtime();data=Api.request(this,base,key,"/api/deadlines",null).getJSONArray("deadlines");DeadlineCache.save(this,data,base,key,requested);
            }catch(Exception e){message=(changed?"변경 완료, 조회 실패: ":change!=null?"변경 결과 미확인 · 새로고침 후 확인: ":"조회 실패: ")+e.getMessage();}
            JSONArray output=data;String result=message;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;refresh.setEnabled(true);add.setEnabled(true);status.setText(result);
                if(output!=null){items=output;loaded=true;}if(loaded)render();});
        });
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
