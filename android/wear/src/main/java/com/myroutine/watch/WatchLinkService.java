package com.myroutine.watch;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.wearable.*;
import java.util.Arrays;
public class WatchLinkService extends WearableListenerService {
    static final String PATH="/myroutine/sleep-ends-v2", RING="/myroutine/wake-rang-v1";
    static void apply(Context context,DataItem item){
        if(item.getUri().getPath()!=null&&item.getUri().getPath().startsWith("/myroutine/sleep-ack/")){SleepTransfer.acknowledge(context,item);return;}
        if(RING.equals(item.getUri().getPath())){
            DataMap ring=DataMapItem.fromDataItem(item).getDataMap();long due=ring.getLong("due",0),actual=ring.getLong("ring_at",0);
            Context c=context.getApplicationContext();new Handler(Looper.getMainLooper()).post(()->{WatchAlarms.afterWake(c,due,actual);SleepLog.Snapshot log=SleepLog.read(c);if(log.due==due&&actual>0&&System.currentTimeMillis()-actual<120000){boolean seen=false;for(SleepLog.Entry e:log.rows)if("phone".equals(e.kind))seen=true;if(!seen)SleepLog.event(c,due,"phone","휴대폰 음악 재생 시작 · "+WatchAlarms.format(actual));}});return;
        }
        if(!PATH.equals(item.getUri().getPath()))return;
        DataMap map=DataMapItem.fromDataItem(item).getDataMap();
        long stamp=map.getLong("synced_at",0);long[] ends=map.getLongArray("ends"),starts=map.getLongArray("starts");
        if(stamp<=0||ends==null)return;
        Context c=context.getApplicationContext();
        long[] copy=Arrays.stream(ends).filter(x->x>0&&x<=stamp+8L*86400000).distinct().sorted().limit(512).toArray();
        new Handler(Looper.getMainLooper()).post(()->{
            SharedPreferences p=WatchAlarms.prefs(c);
            if(stamp<p.getLong("sleep_synced_at",0))return;
            StringBuilder text=new StringBuilder();for(long x:copy){if(text.length()>0)text.append(',');text.append(x);}
            StringBuilder spans=new StringBuilder();if(starts!=null&&starts.length==ends.length)for(int i=0;i<ends.length;i++)if(starts[i]>0&&starts[i]<ends[i]&&ends[i]-starts[i]<=86400000L)spans.append(ends[i]).append(":").append(starts[i]).append(",");
            p.edit().putString("sleep_starts",spans.toString()).putString("sleep_ends",text.toString()).putLong("sleep_synced_at",stamp).remove("phone_due").apply();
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
