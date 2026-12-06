package com.myroutine.app;
import android.app.Activity;
import android.widget.*;
import org.json.*;
final class ThemePicker {
    private final Activity a; private final LinearLayout groups,children; private final TextView value;
    private JSONArray themes=new JSONArray();private String selected="";private boolean preserveLegacy=false;
    ThemePicker(Activity a,LinearLayout root){this.a=a;RoutineUi.label(root,"테마",16);groups=new LinearLayout(a);groups.setOrientation(LinearLayout.VERTICAL);root.addView(groups);children=new LinearLayout(a);children.setOrientation(LinearLayout.VERTICAL);root.addView(children);value=RoutineUi.label(root,"",14);}
    private Runnable change=()->{};
    void onChange(Runnable r){change=r;}
    JSONObject options(){String[] p=selected.split(" / ",2);for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t!=null&&t.optString("name").equals(p[0])){JSONObject o=t.optJSONObject("options");if(o!=null&&o.optJSONObject(p[p.length-1])!=null)return o.optJSONObject(p[p.length-1]);}}return new JSONObject();}
    String selected(){return selected;}
    void select(String s){preserveLegacy=true;selected=s;render();change.run();}
    void recent(String s){preserveLegacy=false;selected=s;validateRecent();render();change.run();}
    private void validateRecent(){if(preserveLegacy||themes.length()==0)return;for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);String n=t.optString("name");if(selected.equals(n))return;JSONArray cs=t.optJSONArray("children");for(int j=0;cs!=null&&j<cs.length();j++)if(selected.equals(n+" / "+cs.optString(j)))return;}selected=themes.optJSONObject(0).optString("name");}
    void setThemes(JSONArray data){if(data!=null)themes=data;validateRecent();render();change.run();}
    private void chip(LinearLayout parent,String name,boolean active,Runnable action,int index){LinearLayout row;if(index%3==0||parent.getChildCount()==0){row=new LinearLayout(a);parent.addView(row);}else row=(LinearLayout)parent.getChildAt(parent.getChildCount()-1);
        Button b=new Button(a);b.setText(name);RoutineUi.styleButton(b,active?"저장":name);RoutineUi.rowButton(row,b);b.setOnClickListener(v->action.run());}
    private void render(){groups.removeAllViews();children.removeAllViews();String cat=selected.split(" / ")[0];
        for(int i=0;i<themes.length();i++){JSONObject t=themes.optJSONObject(i);if(t==null)continue;String n=t.optString("name");chip(groups,n,n.equals(cat),()->select(n),i);if(n.equals(cat)){JSONArray list=t.optJSONArray("children");if(list!=null)for(int j=0;j<list.length();j++){String c=list.optString(j),full=n+" / "+c;chip(children,c,selected.equals(full),()->select(full),j);}}}
        value.setText(selected.isEmpty()?"테마를 선택하세요":"선택: "+selected);
    }
}