package com.myroutine.app;
import android.app.Activity;
import android.widget.*;
import org.json.*;
final class ThemePicker {
    private final Activity a; private final LinearLayout groups,children; private final TextView value;
    private JSONArray themes=new JSONArray();private String selected="";private boolean preserveLegacy=false;
    ThemePicker(Activity a,LinearLayout root){this.a=a;RoutineUi.label(root,"대테마",16);groups=strip(root);RoutineUi.label(root,"소테마",16);children=strip(root);value=RoutineUi.label(root,"",14);}
    private LinearLayout strip(LinearLayout root){
        HorizontalScrollView scroll=new HorizontalScrollView(a);scroll.setHorizontalScrollBarEnabled(true);
        LinearLayout row=new LinearLayout(a);row.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(row,new android.widget.FrameLayout.LayoutParams(-2,-2));root.addView(scroll,new LinearLayout.LayoutParams(-1,-2));return row;
    }
    private boolean enabled=true;
    void setEnabled(boolean b){enabled=b;for(LinearLayout row:new LinearLayout[]{groups,children})for(int i=0;i<row.getChildCount();i++)row.getChildAt(i).setEnabled(b);}
    private Runnable change=()->{};
    void onChange(Runnable r){change=r;}
    JSONObject options(){String[] p=selected.split(" / ",2);for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t!=null&&t.optString("name").equals(p[0])){JSONObject o=t.optJSONObject("options");if(o!=null&&o.optJSONObject(p[p.length-1])!=null)return o.optJSONObject(p[p.length-1]);}}return new JSONObject();}
    String selected(){return selected;}
    void select(String s){preserveLegacy=true;selected=s;render();change.run();}
    void recent(String s){preserveLegacy=false;selected=s;validateRecent();render();change.run();}
    private void validateRecent(){if(preserveLegacy||themes.length()==0)return;for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);String n=t.optString("name");if(selected.equals(n))return;JSONArray cs=t.optJSONArray("children");for(int j=0;cs!=null&&j<cs.length();j++)if(selected.equals(n+" / "+cs.optString(j)))return;}selected=themes.optJSONObject(0).optString("name");}
    void setThemes(JSONArray data){if(data!=null)themes=data;validateRecent();render();change.run();}
    private void chip(LinearLayout parent,String name,boolean active,Runnable action,int index){
        Button b=new Button(a);b.setText(name);b.setSingleLine(true);RoutineUi.styleButton(b,active?"저장":name);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.setMargins(0,0,RoutineUi.dp(a,6),0);
        parent.addView(b,lp);b.setEnabled(enabled);b.setOnClickListener(v->action.run());
        if(active)b.post(()->{if(b.getParent()==parent&&parent.getParent() instanceof HorizontalScrollView)((HorizontalScrollView)parent.getParent()).smoothScrollTo(b.getLeft(),0);});
    }
    private void render(){groups.removeAllViews();children.removeAllViews();String cat=selected.split(" / ")[0];
        for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t==null)continue;String n=t.optString("name");chip(groups,n,n.equals(cat),()->select(n),i);if(n.equals(cat)){JSONArray list=t.optJSONArray("children");if(list!=null)for(int j=0;j<list.length();j++){String c=list.optString(j),full=n+" / "+c;chip(children,c,selected.equals(full),()->select(full),j);}}}
        if(children.getChildCount()==0)RoutineUi.label(children,"등록된 소테마 없음",14);
        value.setText(selected.isEmpty()?"테마를 선택하세요":"선택: "+selected);
    }
}