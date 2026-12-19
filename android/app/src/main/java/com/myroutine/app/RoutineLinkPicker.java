package com.myroutine.app;

import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

/** Keeps a saved link even when the referenced group is archived or unavailable. */
final class RoutineLinkPicker {
    static void bind(Spinner spinner,JSONArray groups,String selected){
        Context context=spinner.getContext();
        ArrayList<String> ids=new ArrayList<>(),labels=new ArrayList<>();
        ids.add("");labels.add("연결 없음");
        if(groups!=null)for(int i=0;i<groups.length();i++){
            JSONObject g=groups.optJSONObject(i);if(g!=null&&!g.optString("id").isEmpty()){ids.add(g.optString("id"));labels.add(g.optString("title"));}
        }
        if(!ids.contains(selected)){ids.add(selected);labels.add("보관되었거나 조회할 수 없는 그룹");}
        ArrayAdapter<String> adapter=new ArrayAdapter<>(context,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setTag(ids);spinner.setAdapter(adapter);spinner.setSelection(Math.max(0,ids.indexOf(selected)));
    }
    static String value(Spinner spinner){
        Object tag=spinner.getTag();int selected=spinner.getSelectedItemPosition();
        if(!(tag instanceof java.util.List<?>)||selected<0)return "";
        java.util.List<?> ids=(java.util.List<?>)tag;
        return selected<ids.size()?ids.get(selected).toString():"";
    }
}
