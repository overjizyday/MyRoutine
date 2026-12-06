package com.myroutine.app;
import android.content.*;
import android.os.SystemClock;
/** Best-effort cleanup after a lost service/process lease. */
public class DndExpiryReceiver extends BroadcastReceiver{
    @Override public void onReceive(Context c,Intent i){
        long lease=c.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE).getLong("dnd_lease",0);
        if(lease==0||SystemClock.elapsedRealtime()>=lease)FocusDnd.release(c);
    }
}
