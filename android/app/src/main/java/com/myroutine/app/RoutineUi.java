package com.myroutine.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

final class RoutineUi {
    static final int BG=0xfff3f6f5, INK=0xff172d2a, MUTED=0xff526861, ACCENT=0xff176b62, WHITE=0xffffffff, BORDER=0xffd9e4df, SOFT=0xffe1efea;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable shape(Context c,int fill,int line,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(fill);g.setCornerRadius(dp(c,radius));if(line!=0)g.setStroke(dp(c,1),line);return g;
    }
    static void screen(Activity a,ScrollView scroll,LinearLayout root){
        scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.setBackgroundColor(BG);
        int p=dp(a,20);root.setPadding(p,dp(a,18),p,dp(a,28));
        root.setFocusableInTouchMode(true);root.requestFocus();
    }
    static void text(TextView t,int size){
        t.setTextSize(size);t.setTextColor(size>=18?INK:MUTED);t.setLineSpacing(dp(t.getContext(),3),1f);
        if(size>=18)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setPadding(0,dp(t.getContext(),size>=20?10:4),0,dp(t.getContext(),5));
    }
    static void append(LinearLayout root,View v,int top,int bottom){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(root.getContext(),top);lp.bottomMargin=dp(root.getContext(),bottom);root.addView(v,lp);
    }
    static TextView label(LinearLayout root,String title,int size){TextView t=new TextView(root.getContext());t.setText(title);text(t,size);append(root,t,0,0);return t;}
    static void styleButton(Button b,String title){
        Context c=b.getContext();boolean primary=title.contains("저장")||title.contains("확정")||title.contains("예약 추가")||title.equals("학사 일정 추가")||title.equals("시간 블록 추가");
        boolean danger=title.contains("삭제")||title.contains("즉시 끄기")||title.contains("수신 중지");
        int fill=primary?ACCENT:WHITE,ink=primary?WHITE:danger?0xffa33c32:INK;
        b.setAllCaps(false);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff87958f,ink}));
        b.setTextSize(15);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setPadding(dp(c,14),dp(c,8),dp(c,14),dp(c,8));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),shape(c,fill,primary?0:BORDER,12),null));b.setStateListAnimator(null);
    }
    static Button button(LinearLayout root,String title){Button b=new Button(root.getContext());b.setText(title);styleButton(b,title);append(root,b,3,3);return b;}
    static void field(EditText e){
        Context c=e.getContext();e.setTextColor(INK);e.setHintTextColor(MUTED);e.setTextSize(16);e.setMinHeight(dp(c,52));
        e.setPadding(dp(c,14),dp(c,12),dp(c,14),dp(c,12));e.setBackground(shape(c,WHITE,BORDER,12));
    }
    static void card(LinearLayout root,LinearLayout card){Context c=root.getContext();card.setBackground(shape(c,WHITE,BORDER,16));int p=dp(c,14);card.setPadding(p,p,p,p);append(root,card,6,6);}
    static LinearLayout card(LinearLayout root){LinearLayout c=new LinearLayout(root.getContext());c.setOrientation(LinearLayout.VERTICAL);card(root,c);return c;}
    static void spinner(Spinner s){Context c=s.getContext();s.setMinimumHeight(dp(c,48));s.setPadding(dp(c,12),dp(c,8),dp(c,12),dp(c,8));}
    static void rowButton(LinearLayout row,Button b){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(dp(row.getContext(),3),dp(row.getContext(),3),dp(row.getContext(),3),dp(row.getContext(),3));row.addView(b,lp);}
}
