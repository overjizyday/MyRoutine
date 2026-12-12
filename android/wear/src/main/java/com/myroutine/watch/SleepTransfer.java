package com.myroutine.watch;
import android.content.Context;
import com.google.android.gms.wearable.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
final class SleepTransfer {
    static final String PREFIX="/myroutine/sleep-record/";
    static File dir(Context c){File d=new File(c.getFilesDir(),"sleep-pending");d.mkdirs();return d;}
    static String digest(byte[] data){try{byte[] d=java.security.MessageDigest.getInstance("SHA-256").digest(data);StringBuilder s=new StringBuilder();for(byte x:d)s.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return s.toString();}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    static void acknowledge(Context c,DataItem item){String path=item.getUri().getPath();if(path==null||!path.matches("/myroutine/sleep-ack/[0-9]{12,14}"))return;String id=path.substring(path.lastIndexOf('/')+1);String hash=DataMapItem.fromDataItem(item).getDataMap().getString("digest","");File file=new File(dir(c),id+".csv");try{if(file.isFile()&&digest(java.nio.file.Files.readAllBytes(file.toPath())).equals(hash)){WatchAlarms.prefs(c).edit().putString("sleep_ack_"+id,hash).apply();file.delete();Wearable.getDataClient(c).deleteDataItems(new android.net.Uri.Builder().scheme("wear").authority("*").path(PREFIX+id).build(),DataClient.FILTER_LITERAL);}}catch(IOException ignored){}}
    static void archive(Context c){
        SleepLog.Snapshot s=SleepLog.read(c);if(s.due<=0)return;
        File source=new File(c.getFilesDir(),SleepLog.NAME),target=new File(dir(c),s.due+".csv");
        try{byte[] bytes=java.nio.file.Files.readAllBytes(source.toPath());if(digest(bytes).equals(WatchAlarms.prefs(c).getString("sleep_ack_"+s.due,"")))return;android.util.AtomicFile atomic=new android.util.AtomicFile(target);FileOutputStream out=atomic.startWrite();try{out.write(bytes);atomic.finishWrite(out);}catch(IOException e){atomic.failWrite(out);throw e;}}catch(IOException e){WatchAlarms.prefs(c).edit().putString("sleep_log_error","수면 보관 실패").apply();}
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
