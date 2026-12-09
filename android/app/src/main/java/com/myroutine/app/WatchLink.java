package com.myroutine.app;
import android.app.Activity;
import android.widget.Toast;
import com.google.android.gms.wearable.Wearable;
import java.nio.ByteBuffer;
final class WatchLink {
    static void send(Activity a,long due){
        Wearable.getNodeClient(a).getConnectedNodes().addOnSuccessListener(a,nodes->{
            if(nodes.isEmpty()){Toast.makeText(a,"연결된 워치 없음",Toast.LENGTH_LONG).show();return;}
            byte[] payload=ByteBuffer.allocate(8).putLong(due).array();
            for(com.google.android.gms.wearable.Node node:nodes)Wearable.getMessageClient(a).sendMessage(node.getId(),"/myroutine/wake-once",payload)
                .addOnSuccessListener(a,id->Toast.makeText(a,"워치로 전송 · 워치에서 예약 상태 확인",Toast.LENGTH_LONG).show())
                .addOnFailureListener(a,e->Toast.makeText(a,"워치 전송 실패",Toast.LENGTH_LONG).show());
        }).addOnFailureListener(a,e->Toast.makeText(a,"워치 연결 확인 실패",Toast.LENGTH_LONG).show());
    }
}
