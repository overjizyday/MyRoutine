package com.myroutine.watch;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

/** Latest local snapshot; pending copies survive until server acknowledgement. */
final class SleepLog {
    static final String NAME="last_sleep.csv";
    static final class Entry {
        final long at;final String kind,stage,reason;final int motion,moving,heart,streak;final double bpm,baseline;
        Entry(long a,String k,String s,int n,int v,int h,double b,double base,int st,String r){at=a;kind=k;stage=s;motion=n;moving=v;heart=h;bpm=b;baseline=base;streak=st;reason=r;}
    }
    static final class Snapshot {
        long due;final ArrayList<Entry> rows=new ArrayList<>();
    }
    private static AtomicFile file(Context c){return new AtomicFile(new File(c.getFilesDir(),NAME));}
    private static String clean(String s){return s.replace(',',' ').replace('\n',' ').replace('\r',' ');}
    static synchronized Snapshot read(Context c){
        Snapshot result=new Snapshot();
        try(BufferedReader in=new BufferedReader(new InputStreamReader(file(c).openRead(),StandardCharsets.UTF_8))){
            String header=in.readLine();if(header==null||!header.startsWith("due,"))return result;
            result.due=Long.parseLong(header.substring(4));in.readLine();
            String line;while((line=in.readLine())!=null&&result.rows.size()<1500){
                String[] a=line.split(",",-1);if(a.length!=10)continue;
                try{result.rows.add(new Entry(Long.parseLong(a[0]),a[1],a[2],Integer.parseInt(a[3]),Integer.parseInt(a[4]),Integer.parseInt(a[5]),Double.parseDouble(a[6]),Double.parseDouble(a[7]),Integer.parseInt(a[8]),a[9]));}catch(NumberFormatException ignored){}
            }
        }catch(IOException|NumberFormatException ignored){}
        return result;
    }
    private static void write(Context c,Snapshot s){
        AtomicFile f=file(c);FileOutputStream out=null;
        try{
            out=f.startWrite();StringBuilder b=new StringBuilder("due,").append(s.due).append("\ntime_ms,kind,estimate,motion_samples,moving_samples,hr_samples,mean_bpm,baseline_bpm,consecutive,reason\n");
            for(Entry e:s.rows)b.append(e.at).append(',').append(e.kind).append(',').append(e.stage).append(',').append(e.motion).append(',').append(e.moving).append(',').append(e.heart).append(',').append(e.bpm).append(',').append(e.baseline).append(',').append(e.streak).append(',').append(clean(e.reason)).append('\n');
            out.write(b.toString().getBytes(StandardCharsets.UTF_8));f.finishWrite(out);
        }catch(IOException e){if(out!=null)f.failWrite(out);WatchAlarms.prefs(c).edit().putString("sleep_log_error","수면 로그 저장 실패").apply();}
    }
    static synchronized void begin(Context c,long due,String reason){
        if(due<=0)return;Snapshot s=read(c);
        if(s.due==due)return;
        SleepTransfer.archive(c);s=new Snapshot();s.due=due;s.rows.add(new Entry(System.currentTimeMillis(),"start","unknown",0,0,0,Double.NaN,Double.NaN,0,reason));
        WatchAlarms.prefs(c).edit().remove("sleep_log_error").apply();write(c,s);
    }
    static synchronized void add(Context c,long due,Entry e){
        Snapshot s=read(c);if(s.due!=due||s.rows.size()>=1500)return;s.rows.add(e);write(c,s);
    }
    static void event(Context c,long due,String kind,String reason){add(c,due,new Entry(System.currentTimeMillis(),kind,"unknown",0,0,0,Double.NaN,Double.NaN,0,reason));}
    static String stage(String s){switch(s){case "pre_sleep":return "입면 대기";case "awake":return "각성 후보";case "light":return "얕은 잠 추정";case "deep":return "깊은 잠 추정";case "uncertain":return "판정 불확실";default:return "자료 부족";}}
}
