package com.myroutine.app;
import android.content.Context;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.Wearable;
final class WatchLink {
    static final String PATH="/myroutine/sleep-ends-v2";
    static void wakeRang(Context c,long due,long actual){
        if(due<=0)return;
        PutDataMapRequest request=PutDataMapRequest.create("/myroutine/wake-rang-v1");
        request.getDataMap().putLong("due",due);request.getDataMap().putLong("ring_at",actual);
        Wearable.getDataClient(c.getApplicationContext()).putDataItem(request.asPutDataRequest().setUrgent());
    }
    static void publish(Context c,long[] ends){publish(c,ends,new long[0]);}
    static void publish(Context c,long[] ends,long[] starts){
        PutDataMapRequest request=PutDataMapRequest.create(PATH);
        request.getDataMap().putLongArray("ends",ends);request.getDataMap().putLongArray("starts",starts);
        request.getDataMap().putLong("synced_at",System.currentTimeMillis());
        Wearable.getDataClient(c.getApplicationContext()).putDataItem(request.asPutDataRequest().setUrgent())
            .addOnSuccessListener(item->WakeAlarm.prefs(c).edit().putString("watch_sync_status","수면 일정 전송 대기열 저장 완료").apply())
            .addOnFailureListener(e->WakeAlarm.prefs(c).edit().putString("watch_sync_status","워치 동기화 실패 · 다음 확인 때 재시도").apply());
    }
}
