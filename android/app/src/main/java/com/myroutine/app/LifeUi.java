package com.myroutine.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.time.LocalDate;
import java.util.function.Supplier;

final class LifeUi {
    static LinearLayout screen(Activity a,int active,Supplier<LocalDate> day){
        LinearLayout outer=new LinearLayout(a);outer.setOrientation(LinearLayout.VERTICAL);outer.setBackgroundColor(0xffffffff);
        ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);outer.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(RoutineUi.dp(a,14),RoutineUi.dp(a,8),RoutineUi.dp(a,14),RoutineUi.dp(a,20));scroll.addView(root);
        divider(outer);LinearLayout nav=new LinearLayout(a);nav.setBackgroundColor(0xffffffff);outer.addView(nav,new LinearLayout.LayoutParams(-1,RoutineUi.dp(a,56)));
        String[] names={"홈","캘린더","할 일","루틴","관리"};
        for(int i=0;i<names.length;i++){
            final int tab=i;Button b=new Button(a);b.setText(names[i]);b.setAllCaps(false);b.setTextSize(13);b.setTextColor(i==active?RoutineUi.ACCENT:RoutineUi.MUTED);b.setTypeface(android.graphics.Typeface.create("sans-serif",i==active?android.graphics.Typeface.BOLD:android.graphics.Typeface.NORMAL));b.setPadding(0,0,0,0);b.setMinWidth(0);b.setMinimumWidth(0);b.setBackgroundColor(i==active?0xffeaf4f1:0xffffffff);b.setContentDescription(names[i]+(i==active?" 선택됨":""));nav.addView(b,new LinearLayout.LayoutParams(0,-1,1));b.setOnClickListener(v->{if(tab!=active)open(a,tab,day.get(),"");});
        }
        a.setContentView(outer);
        if(Build.VERSION.SDK_INT>=35){outer.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets in=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(in.left,in.top,in.right,in.bottom);return i;});outer.requestApplyInsets();}
        return root;
    }
    static void open(Activity a,int tab,LocalDate day,String group){
        Intent i=new Intent(a,tab==0?MainActivity.class:tab==1?CalendarActivity.class:LifeActivity.class);
        i.putExtra("day",day.toString()).putExtra("calendar_day",day.toString()).putExtra("tab",tab).putExtra("group",group);
        if(tab==0)i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(i);
        if(!(a instanceof MainActivity))a.finish();
    }
    static void divider(LinearLayout root){View line=new View(root.getContext());line.setBackgroundColor(0xffe0e5e4);root.addView(line,new LinearLayout.LayoutParams(-1,RoutineUi.dp(root.getContext(),1)));}
    static LinearLayout section(LinearLayout root){LinearLayout r=new LinearLayout(root.getContext());r.setOrientation(LinearLayout.VERTICAL);r.setPadding(0,RoutineUi.dp(root.getContext(),8),0,RoutineUi.dp(root.getContext(),8));root.addView(r);divider(root);return r;}
    static Button action(LinearLayout root,String label){Button b=new Button(root.getContext());b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setTextColor(RoutineUi.ACCENT);b.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);b.setPadding(RoutineUi.dp(root.getContext(),8),0,RoutineUi.dp(root.getContext(),8),0);b.setBackgroundColor(0xfff2f7f5);root.addView(b,new LinearLayout.LayoutParams(-1,RoutineUi.dp(root.getContext(),48)));return b;}
}
