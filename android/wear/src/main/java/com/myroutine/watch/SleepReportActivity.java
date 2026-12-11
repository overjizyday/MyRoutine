package com.myroutine.watch;
import android.app.Activity;
import android.os.Bundle;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Color;
import android.view.View;
import android.widget.*;
import java.util.Locale;

public class SleepReportActivity extends Activity {
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(18*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);
        label(root,"마지막 수면 분석",19);
        SleepLog.Snapshot log=SleepLog.read(this);
        if(log.due<=0){label(root,"아직 측정 기록 없음",14);return;}
        label(root,"기상 목표 "+WatchAlarms.format(log.due)+"\n수면 일정 측정 · 마지막 30분만 기상",13);
        label(root,"움직임·심박 기반 실험적 추정 (실제 수면 단계 아님)",12);
        root.addView(new Graph(this,log),new LinearLayout.LayoutParams(-1,(int)(110*getResources().getDisplayMetrics().density)));
        label(root,"파랑: 깊은 잠 추정\n초록: 얕은 잠 후보\n회색: 판정 불확실 / 자료 부족\n빈칸: 미측정",12);
        int n=0,light=0,deep=0,unknown=0,uncertain=0,eligible=0;
        StringBuilder events=new StringBuilder(),rows=new StringBuilder();
        for(SleepLog.Entry e:log.rows){
            if("minute".equals(e.kind)){
                n++;if("light".equals(e.stage)){light++;if(WatchRules.earlyWindow(e.at,log.due))eligible++;}else if("deep".equals(e.stage))deep++;else if("uncertain".equals(e.stage))uncertain++;else unknown++;
                rows.append(time(e.at)).append(" · ").append(SleepLog.stage(e.stage)).append("\n").append(e.reason).append("\n심박 ").append(num(e.bpm)).append(" / 기준 ").append(num(e.baseline)).append(" · 표본 ").append(e.heart).append("\n움직임 ").append(e.moving).append('/').append(e.motion).append("\n\n");
            }else events.append(time(e.at)).append(" · ").append(e.reason).append('\n');
        }
        label(root,"측정 "+n+"분 · 얕은 후보 "+light+"분 · 깊은 추정 "+deep+"분\n불확실 "+uncertain+"분 · 자료 부족 "+unknown+"분\n기상 가능 구간 후보 "+eligible+"분",13);
        label(root,"진행 / 결과\n"+events,13);
        label(root,"분 단위 판정\n"+(rows.length()==0?"센서 자료 없음":rows.toString()),12);
        String error=WatchAlarms.prefs(this).getString("sleep_log_error","");if(!error.isEmpty())label(root,error,13);
        label(root,"기기 내부 last_sleep.csv · 다음 측정 시작 시 교체",12);
    }
    private void label(LinearLayout r,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,6,0,6);r.addView(t);}
    private static String num(double n){return Double.isFinite(n)?String.format(Locale.ROOT,"%.1f",n):"—";}
    private static String time(long t){return new java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(new java.util.Date(t));}
    private static final class Graph extends View{
        private final SleepLog.Snapshot log;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Graph(Activity c,SleepLog.Snapshot s){super(c);log=s;setContentDescription("기상 전 60분 수면 추정 그래프. 상세 판정은 아래 텍스트 참조.");}
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);
            float w=getWidth(),h=getHeight(),x=8,right=w-8,top=h*.12f,bottom=h*.73f,step=(right-x)/60f;
            if(step<=0)return;
            paint.setColor(Color.rgb(42,48,57));canvas.drawRect(x,top,right,bottom,paint);
            long start=log.rows.isEmpty()?log.due-WatchRules.MEASURE_WINDOW:Math.min(log.rows.get(0).at,log.due-60000);long duration=log.due-start;
            for(SleepLog.Entry e:log.rows){if(!"minute".equals(e.kind))continue;int i=(int)((e.at-start-1)*60/duration);if(i<0||i>=60)continue;
                int color="light".equals(e.stage)?Color.rgb(75,205,138):"deep".equals(e.stage)?Color.rgb(77,140,233):"uncertain".equals(e.stage)?Color.rgb(150,150,150):Color.rgb(94,100,110);
                float bar="light".equals(e.stage)?(bottom-top):"deep".equals(e.stage)?(bottom-top)*.45f:(bottom-top)*.23f;
                paint.setColor(color);canvas.drawRect(x+i*step,bottom-bar,x+(i+1)*step,bottom,paint);
            }
            paint.setColor(Color.WHITE);paint.setStrokeWidth(2);canvas.drawLine(x+Math.max(0,60-60.0f*WatchRules.WINDOW/duration)*step,top,x+30*step,bottom,paint);
            paint.setTextSize(Math.max(9,getResources().getDisplayMetrics().scaledDensity*9));paint.setTextAlign(Paint.Align.LEFT);canvas.drawText(time(start),x,h*.92f,paint);paint.setTextAlign(Paint.Align.CENTER);canvas.drawText(time(log.due-WatchRules.WINDOW),x+30*step,h*.92f,paint);paint.setTextAlign(Paint.Align.RIGHT);canvas.drawText(time(log.due),right,h*.92f,paint);
        }
    }
}
