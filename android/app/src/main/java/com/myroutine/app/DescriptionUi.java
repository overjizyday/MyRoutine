package com.myroutine.app;
import android.app.*;
import android.content.*;
import android.text.InputType;
import android.widget.*;
import android.view.Gravity;
import org.json.JSONObject;

final class DescriptionUi {
    static final int MAX=20000;
    static String value(String text){if(text.codePointCount(0,text.length())>MAX)throw new IllegalArgumentException("설명은 최대 20,000자");return text;}
    static EditText field(Context c,LinearLayout root,String text){
        EditText e=new EditText(c);e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setGravity(Gravity.TOP|Gravity.START);e.setMinLines(3);e.setMaxLines(9);e.setHint("설명 · Markdown / LaTeX 원문 (최대 20,000자)");e.setText(text);RoutineUi.field(e);RoutineUi.append(root,e,4,6);return e;
    }
    static void show(Activity a,String title,String text){
        ScrollView scroll=new ScrollView(a);TextView content=new TextView(a);content.setText(text.isEmpty()?"설명 없음":text);content.setTextIsSelectable(true);content.setTextSize(15);content.setTypeface(android.graphics.Typeface.MONOSPACE);int p=RoutineUi.dp(a,18);content.setPadding(p,p,p,p);scroll.addView(content);
        AlertDialog d=new AlertDialog.Builder(a).setTitle(title).setView(scroll).setNegativeButton("닫기",null).setPositiveButton("설명 전체 복사",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x->{a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("MyRoutine 설명",text));Toast.makeText(a,"설명 전체 복사 완료",Toast.LENGTH_SHORT).show();}));d.show();
    }
    static void button(Activity a,LinearLayout root,JSONObject x){
        String text=x.optString("description","");if(!text.isEmpty())RoutineUi.button(root,"설명 보기 / 전체 복사").setOnClickListener(v->show(a,x.optString("title"),text));
    }
}
