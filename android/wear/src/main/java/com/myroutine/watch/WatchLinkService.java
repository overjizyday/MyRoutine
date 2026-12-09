package com.myroutine.watch;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.wearable.*;
import java.util.Arrays;
public class WatchLinkService extends WearableListenerService {
    static final String PATH="/myroutine/sleep-ends-v2";
    static void apply(Context context,DataItem item){
        if(!PATH.equals(item.getUri().getPath()))return;
        DataMap map=DataMapItem.fromDataItem(item).getDataMap();
        long stamp=map.getLong("synced_at",0);long[] ends=map.getLongArray("ends");
        if(stamp<=0||ends==null)return;
        Context c=context.getApplicationContext();
        long[] copy=Arrays.stream(ends).filter(x->x>0&&x<=stamp+8L*86400000).distinct().sorted().limit(512).toArray();
        new Handler(Looper.getMainLooper()).post(()->{
            SharedPreferences p=WatchAlarms.prefs(c);
            if(stamp<p.getLong("sleep_synced_at",0))return;
            StringBuilder text=new StringBuilder();for(long x:copy){if(text.length()>0)text.append(',');text.append(x);}
            p.edit().putString("sleep_ends",text.toString()).putLong("sleep_synced_at",stamp).remove("phone_due").apply();
            WatchAlarms.wakeSchedule(c);
        });
    }
    static void refresh(Context context){
        Context c=context.getApplicationContext();
        Wearable.getDataClient(c).getDataItems().addOnSuccessListener(items->{try{for(DataItem item:items)apply(c,item);}finally{items.release();}});
    }
    @Override public void onDataChanged(DataEventBuffer events){
        for(DataEvent e:events)if(e.getType()==DataEvent.TYPE_CHANGED)apply(this,e.getDataItem());
    }
}
