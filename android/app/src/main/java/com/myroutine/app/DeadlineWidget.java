package com.myroutine.app;
import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.widget.RemoteViews;
import org.json.JSONObject;
import java.time.*;
import java.time.format.DateTimeFormatter;
public class DeadlineWidget extends AppWidgetProvider {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("MM-dd HH:mm");
    static void renderAll(Context c){
        AppWidgetManager m=AppWidgetManager.getInstance(c);
        for(int id:m.getAppWidgetIds(new ComponentName(c,DeadlineWidget.class)))render(c,m,id);
    }
    private static void render(Context c,AppWidgetManager m,int id){
        RemoteViews v=new RemoteViews(c.getPackageName(),R.layout.deadline_widget);
        long now=System.currentTimeMillis(),synced=DeadlineCache.synced(c);
        JSONObject item=DeadlineCache.item(c,now/1000);
        v.setTextViewText(R.id.widget_day,item==null?"D-day":DeadlineDay.label(item.optLong("due"),now/1000));
        v.setTextViewText(R.id.widget_title,item==null?(synced==0?"앱에서 학사 일정 조회":"미완료 일정 없음"):item.optString("title"));
        String footer=synced==0?"아직 동기화되지 않음":"동기화 "+Instant.ofEpochMilli(synced).atZone(DeadlineDay.KST).format(DATE);
        if(synced>0&&(now<synced||now-synced>900000))footer+=" · 오래된 정보";
        v.setTextViewText(R.id.widget_status,footer);
        Intent open=new Intent(c,DeadlineActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.widget_root,PendingIntent.getActivity(c,91,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
        m.updateAppWidget(id,v);
    }
    @Override public void onUpdate(Context c,AppWidgetManager m,int[] ids){for(int id:ids)render(c,m,id);}
}
