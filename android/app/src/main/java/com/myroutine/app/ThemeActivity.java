package com.myroutine.app;
import android.app.*;
import android.os.*;
import android.content.SharedPreferences;
import android.widget.*;
import org.json.*;
import java.util.concurrent.*;
public class ThemeActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences config; private LinearLayout list;private TextView status;private JSONArray themes=new JSONArray();private boolean busy;
    @Override public void onCreate(Bundle b){super.onCreate(b);config=getSharedPreferences("config",MODE_PRIVATE);ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);if(Build.VERSION.SDK_INT>=35){scroll.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets x=i.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());v.setPadding(x.left,x.top,x.right,x.bottom);return i;});scroll.requestApplyInsets();}
        RoutineUi.label(root,"테마 관리",28);RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());RoutineUi.label(root,"테마는 서버에 저장됩니다. 삭제해도 기존 일정은 유지됩니다.",14);status=RoutineUi.label(root,"",14);
        list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);root.addView(list);RoutineUi.button(root,"+ 대테마 추가").setOnClickListener(v->ask("대테마 이름",name->{try{JSONArray next=copy();next.put(new JSONObject().put("name",name).put("children",new JSONArray()));request(next);}catch(Exception e){status.setText(e.getMessage());}}));request(null);}
    interface NameAction{void run(String name);}
    private JSONArray copy()throws JSONException{return new JSONArray(themes.toString());}
    private void ask(String title,NameAction action){if(busy)return;EditText e=new EditText(this);e.setSingleLine();new AlertDialog.Builder(this).setTitle(title).setView(e).setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->{String name=e.getText().toString().trim();if(!name.isEmpty())action.run(name);}).show();}
    private void confirm(Runnable action){if(!busy)new AlertDialog.Builder(this).setMessage("테마를 삭제할까요? 기존 일정은 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->action.run()).show();}
    private void render(){list.removeAllViews();for(int i=0;i<themes.length();i++){final int index=i;JSONObject t=themes.optJSONObject(i);LinearLayout card=RoutineUi.card(list);RoutineUi.label(card,t.optString("name"),20);JSONArray children=t.optJSONArray("children");
        for(int j=0;j<children.length();j++){final int child=j;option(card,index,children.optString(j));RoutineUi.button(card,children.optString(j)+" · 삭제").setOnClickListener(v->confirm(()->{try{JSONArray n=copy();JSONObject t2=n.getJSONObject(index);String removed=t2.getJSONArray("children").optString(child);t2.getJSONArray("children").remove(child);if(t2.optJSONObject("options")!=null)t2.optJSONObject("options").remove(removed);request(n);}catch(Exception e){status.setText(e.getMessage());}}));}
        if(!"기타".equals(t.optString("name")))RoutineUi.button(card,"+ 소테마 추가").setOnClickListener(v->ask("소테마 이름",name->{try{JSONArray n=copy();n.getJSONObject(index).getJSONArray("children").put(name);request(n);}catch(Exception e){status.setText(e.getMessage());}}));
        option(card,index,t.optString("name"));
        RoutineUi.button(card,"대테마 삭제").setOnClickListener(v->confirm(()->{try{JSONArray n=copy();n.remove(index);request(n);}catch(Exception e){status.setText(e.getMessage());}}));}}
    private void option(LinearLayout card,int index,String key){
        JSONObject t=themes.optJSONObject(index),opts=t.optJSONObject("options");JSONObject current=opts==null?null:opts.optJSONObject(key);
        for(String flag:new String[]{"lock","photo"}){
            Switch sw=new Switch(this);sw.setText(key+" · "+("lock".equals(flag)?"집중 모드 기본값":"사진 첨부 권장"));sw.setChecked(current!=null&&current.optBoolean(flag));card.addView(sw);
            sw.setOnCheckedChangeListener((v,checked)->{if(busy){render();return;}try{JSONArray n=copy();JSONObject target=n.getJSONObject(index);JSONObject o=target.optJSONObject("options");if(o==null){o=new JSONObject();target.put("options",o);}JSONObject value=o.optJSONObject(key);if(value==null){value=new JSONObject();o.put(key,value);}value.put(flag,checked);request(n);}catch(Exception e){status.setText(e.getMessage());}});
        }
    }
    private void request(JSONArray next){if(busy)return;busy=true;status.setText("동기화 중…");worker.execute(()->{JSONArray out=null;String msg="";try{out=Api.request(this,config.getString("address",""),config.getString("token",""),"/api/themes",next==null?null:new JSONObject().put("themes",next)).getJSONArray("themes");}catch(Exception e){msg=e.getMessage();}JSONArray result=out;String error=msg;runOnUiThread(()->{if(isDestroyed())return;busy=false;status.setText(error);if(result!=null){themes=result;render();}});});}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}