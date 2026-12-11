package com.myroutine.watch;
import android.content.Context;
import com.google.android.gms.wearable.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
final class SleepTransfer {
    static final String PREFIX="/myroutine/sleep-record/";
    static File dir(Context c){File d=new File(c.getFilesDir(),"sleep-pending");d.mkdirs();return d;}
    static void archive(Context c){
        SleepLog.Snapshot s=SleepLog.read(c);if(s.due<=0)return;
        File source=new File(c.getFilesDir(),SleepLog.NAME),target=new File(dir(c),s.due+".csv");
        try{java.nio.file.Files.copy(source.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);}catch(IOException e){WatchAlarms.prefs(c).edit().putString("sleep_log_error","수면 보관 실패").apply();}
    }
    static void publish(Context context){
        Context c=context.getApplicationContext();archive(c);
        File[] files=dir(c).listFiles();if(files==null)return;
        for(File file:files)try{
            byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());
            PutDataMapRequest r=PutDataMapRequest.create(PREFIX+file.getName().replace(".csv",""));
            r.getDataMap().putAsset("csv",Asset.createFromBytes(bytes));
            Wearable.getDataClient(c).putDataItem(r.asPutDataRequest().setUrgent());
        }catch(IOException ignored){}
    }
}
