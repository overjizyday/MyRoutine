package com.myroutine.app;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import java.nio.ByteBuffer;
public class WatchWakeListener extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event){
        if(!"/myroutine/smart-wake-v1".equals(event.getPath())||event.getData().length!=16)return;
        ByteBuffer b=ByteBuffer.wrap(event.getData());long due=b.getLong(),actual=b.getLong();
        new Handler(Looper.getMainLooper()).post(()->ScheduleWake.requestEarly(this,due,actual));
    }
}
