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
    private Button refresh;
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
        label(root,"시험, 과제, 개강 등의 마감 일정을 확인합니다. 등록·수정·삭제는 PC의 학사 일정 웹페이지에서 하세요. 집중 모드와 기상 알람에는 영향을 주지 않습니다.",15);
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
        refresh.setOnClickListener(v->request(null));request(null);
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
            toggle.setOnClickListener(v->{if(busy)return;try{request(new JSONObject().put("id",d.optString("id")).put("done",!done));}catch(JSONException ignored){}});
            list.addView(card);android.view.View line=new android.view.View(this);line.setBackgroundColor(0xffdddddd);list.addView(line,new LinearLayout.LayoutParams(-1,1));
        }
        if(count==0)label(list,"표시할 일정이 없습니다.",16);
    }
    private void request(JSONObject change){
        if(busy)return;String base=config.getString("address",""),key=config.getString("token","");
        if(base.isEmpty()||key.isEmpty()){status.setText("메인 화면에서 서버 주소와 인증 키를 저장하세요.");return;}
        busy=true;refresh.setEnabled(false);status.setText("서버 연결 중…");if(loaded)render();
        worker.execute(()->{
            JSONArray data=null;String message="조회 완료";boolean changed=false;
            try{
                if(change!=null){Api.request(this,base,key,"/api/deadlines/done",change);changed=true;message="변경 완료";}
                data=Api.request(this,base,key,"/api/deadlines",null).getJSONArray("deadlines");
            }catch(Exception e){message=(changed?"변경 완료, 조회 실패: ":"요청 실패: ")+e.getMessage();}
            JSONArray output=data;String result=message;
            runOnUiThread(()->{if(isDestroyed()||isFinishing())return;busy=false;refresh.setEnabled(true);status.setText(result);
                if(output!=null){items=output;loaded=true;}if(loaded)render();});
        });
    }
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
