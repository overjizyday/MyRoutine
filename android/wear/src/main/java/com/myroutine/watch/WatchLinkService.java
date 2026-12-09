package com.myroutine.watch;
import com.google.android.gms.wearable.*;
import java.nio.ByteBuffer;
public class WatchLinkService extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event){
        if(!"/myroutine/wake-once".equals(event.getPath())||event.getData().length!=8)return;
        long due=ByteBuffer.wrap(event.getData()).getLong(),now=System.currentTimeMillis();
        if(due<=now||due-now>8L*86400000)return;
        WatchAlarms.prefs(this).edit().putLong("phone_due",due).apply();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->WatchAlarms.wakeSchedule(this));
    }
}
