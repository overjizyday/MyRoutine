package com.myroutine.app;
import android.graphics.*;
import org.json.JSONObject;
import java.time.*;
import java.time.format.DateTimeFormatter;
final class DeadlineWallpaper {
    static Bitmap make(JSONObject item,long now){
        Bitmap b=Bitmap.createBitmap(1080,1920,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);c.drawColor(Color.rgb(23,45,42));
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setTextAlign(Paint.Align.CENTER);p.setColor(Color.rgb(196,224,214));p.setTextSize(42);
        c.drawText("MyRoutine · 학사 일정",540,420,p);
        p.setColor(Color.WHITE);p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(160);
        c.drawText(DeadlineDay.label(item.optLong("due"),now),540,710,p);
        p.setTextSize(58);p.setTypeface(Typeface.DEFAULT);
        String title=item.optString("title");int start=0,y=840;
        for(int i=0;i<3&&start<title.length();i++){
            int n=p.breakText(title,start,title.length(),true,880,null);
            if(n<=0)break;
            int end=start+n;if(end<title.length()&&Character.isHighSurrogate(title.charAt(end-1)))end--;
            if(end<=start)break;
            String line=title.substring(start,end);
            if(i==2&&end<title.length())line=line+"…";
            c.drawText(line,540,y,p);start=end;y+=78;
        }
        p.setTextSize(38);p.setColor(Color.rgb(196,224,214));
        DateTimeFormatter f=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        c.drawText("마감 "+Instant.ofEpochSecond(item.optLong("due")).atZone(DeadlineDay.KST).format(f),540,1200,p);
        c.drawText("기준 "+Instant.ofEpochSecond(now).atZone(DeadlineDay.KST).toLocalDate()+" · 자동 갱신",540,1330,p);
        return b;
    }
}
