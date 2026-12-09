package com.myroutine.watch;
import android.content.Context;
import com.google.android.gms.wearable.Wearable;
import java.nio.ByteBuffer;
final class PhoneWakeLink {
    static void send(Context context,long due,long actual){
        Context c=context.getApplicationContext();
        byte[] payload=ByteBuffer.allocate(16).putLong(due).putLong(actual).array();
        Wearable.getNodeClient(c).getConnectedNodes().addOnSuccessListener(nodes->{
            if(nodes.isEmpty()){status(c,due,"휴대폰 연결 없음 · 정시 백업 유지");return;}
            for(com.google.android.gms.wearable.Node node:nodes)Wearable.getMessageClient(c).sendMessage(node.getId(),"/myroutine/smart-wake-v1",payload)
                .addOnSuccessListener(id->status(c,due,"휴대폰에 기상 신호 전송 · 재생 확인 대기"))
                .addOnFailureListener(e->status(c,due,"기상 신호 전송 실패 · 정시 백업 유지"));
        }).addOnFailureListener(e->status(c,due,"휴대폰 연결 확인 실패 · 정시 백업 유지"));
    }
    private static void status(Context c,long due,String text){WatchAlarms.prefs(c).edit().putString("phone_wake_status",text).apply();SleepLog.event(c,due,"link",text);}
}
