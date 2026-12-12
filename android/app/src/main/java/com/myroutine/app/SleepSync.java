package com.myroutine.app;
import android.content.*;
import com.google.android.gms.wearable.*;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.*;
public class SleepSync extends WearableListenerService {
    static final String PREFIX="/myroutine/sleep-record/";
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    static void refresh(Context context){
        Context c=context.getApplicationContext();
        Wearable.getDataClient(c).getDataItems().addOnSuccessListener(items->{try{for(DataItem item:items)accept(c,item);}finally{items.release();}});
        worker.execute(()->upload(c));
    }
    private static void accept(Context context,DataItem item){
        String path=item.getUri().getPath();if(path==null||!path.matches(PREFIX+"[0-9]{12,14}"))return;
        Asset asset=DataMapItem.fromDataItem(item).getDataMap().getAsset("csv");if(asset==null)return;
        Context c=context.getApplicationContext();
        Wearable.getDataClient(c).getFdForAsset(asset).addOnSuccessListener(fd->worker.execute(()->{
            try(InputStream in=fd.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>512000)return;out.write(b,0,n);}
                File dir=new File(c.getFilesDir(),"sleep-inbox");dir.mkdirs();
                android.util.AtomicFile f=new android.util.AtomicFile(new File(dir,path.substring(PREFIX.length())+".csv"));FileOutputStream dest=f.startWrite();
                try{dest.write(out.toByteArray());f.finishWrite(dest);}catch(IOException e){f.failWrite(dest);throw e;}
                upload(c);
            }catch(Exception ignored){}
        }));
    }
    private static void upload(Context c){
        SharedPreferences p=c.getSharedPreferences("config",Context.MODE_PRIVATE);
        String base=p.getString("address",""),token=p.getString("token","");if(base.isEmpty()||token.isEmpty())return;
        File[] files=new File(c.getFilesDir(),"sleep-inbox").listFiles();if(files==null)return;
        for(File f:files)try{
            String csv=new String(java.nio.file.Files.readAllBytes(f.toPath()),java.nio.charset.StandardCharsets.UTF_8);
            JSONObject r=Api.request(c,base,token,"/api/sleep/upload",new JSONObject().put("csv",csv));
            if(r.optBoolean("ok")&&!r.optString("digest").isEmpty()){
                PutDataMapRequest ack=PutDataMapRequest.create("/myroutine/sleep-ack/"+f.getName().replace(".csv",""));ack.getDataMap().putString("digest",r.optString("digest"));
                Wearable.getDataClient(c).putDataItem(ack.asPutDataRequest().setUrgent()).addOnSuccessListener(item->worker.execute(()->{try{String current=new String(java.nio.file.Files.readAllBytes(f.toPath()),java.nio.charset.StandardCharsets.UTF_8);if(current.equals(csv))f.delete();}catch(IOException ignored){}}));
            }
        }catch(Exception ignored){}
    }
    @Override public void onDataChanged(DataEventBuffer events){for(DataEvent e:events)if(e.getType()==DataEvent.TYPE_CHANGED)accept(this,e.getDataItem());}
}
