package com.myroutine.app;
import android.app.*;
import android.os.Bundle;
import android.graphics.*;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.*;
public class SleepActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout root;private TextView status;
    private String pendingExportId;
    private static final int EXPORT_CSV=82;
    @Override public void onCreate(Bundle b){super.onCreate(b);if(b!=null)pendingExportId=b.getString("pending_export_id");ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,24,24,24);scroll.addView(root);setContentView(scroll);history();}
    private void label(String s){TextView t=new TextView(this);t.setText(s);t.setPadding(0,8,0,8);root.addView(t);}
    private void button(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setOnClickListener(v->r.run());root.addView(b);}
    private String time(long ms){return ms<=0?"—":DateFormat.getDateTimeInstance().format(new Date(ms));}
    private interface Result{void show(JSONObject r);}
    private void request(String path,JSONObject data,Result result){worker.execute(()->{try{android.content.SharedPreferences p=getSharedPreferences("config",0);JSONObject r=Api.request(this,p.getString("address",""),p.getString("token",""),path,data);runOnUiThread(()->{if(!isDestroyed())result.show(r);});}catch(Exception e){runOnUiThread(()->{if(!isDestroyed())label("서버 연결 실패 · 다시 확인하세요");});}});}
    private JSONObject id(String id){JSONObject j=new JSONObject();try{j.put("id",id);}catch(JSONException ignored){}return j;}
    private void history(){root.removeAllViews();label("수면 분석 · 실험적 센서 추정");button("동기화 / 새로고침",()->{SleepSync.refresh(this);history();});button("닫기",this::finish);request("/api/sleep/history",null,r->{JSONObject week=r.optJSONObject("week"),month=r.optJSONObject("month");if(week!=null&&month!=null)label("최근 7일 · "+week.optInt("sessions")+"회 · 평균 측정 "+week.optString("average_measured_minutes","—")+"분\n최근 30일 · "+month.optInt("sessions")+"회 · 평균 측정 "+month.optString("average_measured_minutes","—")+"분");JSONArray items=r.optJSONArray("items");if(items==null||items.length()==0){label("저장된 수면 기록 없음");return;}for(int i=0;i<items.length();i++){JSONObject x=items.optJSONObject(i);if(x!=null)button(time(x.optLong("due"))+" · 측정 "+x.optInt("measured_minutes")+"분",()->detail(x.optString("id")));}});}
    private void detail(String id){root.removeAllViews();button("기록 목록",this::history);request("/api/sleep/detail",id(id),r->{label("목표 "+time(r.optLong("due"))+"\n알람 "+time(r.optLong("wake_at"))+"\n측정 "+r.optInt("measured_minutes")+"분 (실제 수면 시간 아님)\n센서 누락 "+r.optInt("missing_minutes")+"분\n평균 심박 "+r.optString("mean_bpm","—")+" BPM");label("입면 추정 "+time(r.optLong("onset_at"))+"\n확인된 수면 후보 "+r.optInt("estimated_sleep_minutes")+"분 · 알고리즘 "+r.optString("algorithm_version")+"\n수면 추정 분포 "+r.optString("counts")+"\n파랑: 낮은 활동 / 초록: 기상 후보 / 회색: 불확실");JSONArray rows=r.optJSONArray("rows");if(rows!=null){batterySummary(rows);root.addView(new Graph(rows),new LinearLayout.LayoutParams(-1,240));label("심박 그래프 · 붉은 선 / 움직임 · 회색 막대");root.addView(new Graph(rows,true),new LinearLayout.LayoutParams(-1,240));}button("원본 CSV 다운로드",()->exportCsv(id));label("기상 만족도 1~5");for(int i=1;i<=5;i++){final int mood=i;button(""+i,()->{JSONObject d=id(id);try{d.put("mood",mood);}catch(JSONException ignored){}request("/api/sleep/mood",d,x->detail(id));});}label("저장된 만족도: "+r.optString("mood","—"));button("서버 기록 삭제",()->new AlertDialog.Builder(this).setMessage("서버 기록을 삭제할까요? 동일 기록의 재업로드는 차단됩니다. 워치 마지막 보고서는 별도입니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->request("/api/sleep/delete",id(id),x->history())).show());});}
    private void exportCsv(String sessionId){
        pendingExportId=sessionId;
        android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(android.content.Intent.EXTRA_TITLE,"MyRoutine-sleep-"+sessionId+".csv");
        try{startActivityForResult(intent,EXPORT_CSV);}catch(android.content.ActivityNotFoundException e){Toast.makeText(this,"파일 저장 앱이 없습니다",Toast.LENGTH_LONG).show();}
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("pending_export_id",pendingExportId);}
    @Override protected void onActivityResult(int requestCode,int resultCode,android.content.Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=EXPORT_CSV||resultCode!=RESULT_OK||data==null||data.getData()==null||pendingExportId==null)return;
        String sessionId=pendingExportId;pendingExportId=null;android.net.Uri uri=data.getData();
        worker.execute(()->{try{
            android.content.SharedPreferences p=getSharedPreferences("config",0);
            JSONObject r=Api.request(this,p.getString("address",""),p.getString("token",""),"/api/sleep/export",id(sessionId));
            byte[] bytes=r.getString("csv").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex=new StringBuilder();for(byte v:digest)hex.append(String.format(java.util.Locale.ROOT,"%02x",v&255));
            if(!hex.toString().equals(r.getString("digest")))throw new java.io.IOException("CSV digest mismatch");
            try(java.io.OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new java.io.IOException("Cannot open file");out.write(bytes);}
            runOnUiThread(()->Toast.makeText(this,"원본 CSV 저장 완료",Toast.LENGTH_LONG).show());
        }catch(Exception e){runOnUiThread(()->Toast.makeText(this,"CSV 저장 실패 · "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show());}});
    }
    private void batterySummary(JSONArray rows){
        int first=-1,last=-1;long from=0,to=0;StringBuilder events=new StringBuilder();
        for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r==null)continue;String reason=r.optString("reason");if(reason.startsWith("battery ")){int pct=reason.indexOf('%');try{int level=Integer.parseInt(reason.substring(8,pct));if(first<0){first=level;from=r.optLong("at");}last=level;to=r.optLong("at");if(!reason.contains("periodic"))events.append("\n").append(time(to)).append(" · ").append(reason);}catch(RuntimeException ignored){}}else if("stop".equals(r.optString("kind"))||"error".equals(r.optString("kind")))events.append("\n").append(time(r.optLong("at"))).append(" · ").append(reason);}
        if(first>=0){double hours=(to-from)/3600000.0;label("배터리 "+first+"% → "+last+"%"+(hours>0?" · 시간당 "+String.format(java.util.Locale.ROOT,"%.1f",(first-last)/hours)+"%p":"")+events);}else if(events.length()>0)label(events.toString());
    }
    private class Graph extends View{
        final JSONArray rows;final boolean heart;final Paint p=new Paint(3);
        Graph(JSONArray rows){this(rows,false);}Graph(JSONArray rows,boolean heart){super(SleepActivity.this);this.rows=rows;this.heart=heart;}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            long first=Long.MAX_VALUE,last=0;
            for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i);if(r!=null&&"minute".equals(r.optString("kind"))){long at=r.optLong("at");first=Math.min(first,at-60000);last=Math.max(last,at);}}
            if(last<=first)return;
            float scale=(float)getWidth()/(last-first),step=60000*scale,prevY=-1,prevX=0;long prevAt=0;
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);if(r==null||!"minute".equals(r.optString("kind")))continue;
                long at=r.optLong("at");float x=(at-first)*scale-step;
                boolean missing=r.optInt("motion")==0&&r.optInt("heart")==0;
                if(missing){prevY=-1;continue;}
                String s=r.optString("stage");
                if(!heart){p.setColor("light".equals(s)?0xff22aa66:"deep".equals(s)?0xff4488dd:0xff999999);c.drawRect(x,0,x+step,getHeight(),p);}
                else{
                    double bpm=r.optDouble("bpm");float motion=(float)r.optInt("moving")/Math.max(1,r.optInt("motion"));
                    p.setColor(0xff999999);c.drawRect(x,getHeight()*(1-motion),x+step,getHeight(),p);
                    float y=(float)(getHeight()*(150-bpm)/115);p.setColor(0xffdd4444);p.setStrokeWidth(3);
                    if(Double.isFinite(bpm)&&prevY>=0&&at-prevAt<=90000)c.drawLine(prevX,prevY,x,y,p);
                    prevY=Double.isFinite(bpm)?y:-1;prevX=x;prevAt=at;
                }
            }
        }
    }
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
}
