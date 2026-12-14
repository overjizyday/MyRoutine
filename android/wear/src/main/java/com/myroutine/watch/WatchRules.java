package com.myroutine.watch;
import java.time.*;
/** A conservative, experimental movement/heart-rate proxy, not sleep staging. */
final class WatchRules {
    static final long WINDOW=30*60*1000L, MEASURE_WINDOW=60*60*1000L;
    static int batteryMode(int level,boolean charging,boolean early){
        if(!charging&&level>=0&&level<=19)return 0;
        if(early||charging||level>=60)return 3;
        return level>=40||level<0?2:1;
    }
    static long next(long now,int h,int m,ZoneId zone){
        ZonedDateTime t=Instant.ofEpochMilli(now).atZone(zone);
        ZonedDateTime n=t.toLocalDate().atTime(h,m).atZone(zone);
        if(n.toInstant().toEpochMilli()<=now)n=t.toLocalDate().plusDays(1).atTime(h,m).atZone(zone);
        return n.toInstant().toEpochMilli();
    }
    static long nextSleepEnd(long now,long fired,long pending,long[] ends){
        long next=0;
        for(long due:ends){if(due<=fired)continue;if(due==pending&&due<=now&&now-due<=120000)return due;if(due>now&&(next==0||due<next))next=due;}
        return next;
    }
    static final long BATTERY_DELAY=5*60*1000L, BATTERY_GRACE=10*60*1000L;
    static long batteryDue(long now,long ringAt){
        if(ringAt<=0||ringAt>now+1000)return 0;
        long due=ringAt+BATTERY_DELAY;
        return now-due<=BATTERY_GRACE?due:0;
    }
    static boolean newWakeEvent(long now,long occurrence,long ringAt,long previous){
        return occurrence>previous&&occurrence>0&&ringAt>=occurrence-WINDOW&&ringAt<=occurrence+BATTERY_GRACE&&batteryDue(now,ringAt)>0;
    }
    static boolean charge(int level,boolean charging){return level>=0&&level<=70&&!charging;}
    static boolean earlyWindow(long now,long due){return now>=due-WINDOW&&now<due;}
    static boolean measureWindow(long now,long due){return due>0&&now>=due-MEASURE_WINDOW&&now<due;}
    static double robustBaseline(java.util.Collection<Double> values){if(values.size()<15)return Double.NaN;double[] sorted=values.stream().mapToDouble(Double::doubleValue).sorted().toArray();return sorted[sorted.length/3];}
    static String estimate(int motionSamples,int moving,int hrSamples,double hr,double baseline){
        if(motionSamples<60||hrSamples<2||!Double.isFinite(hr)||!Double.isFinite(baseline)||baseline<35||baseline>150)return "unknown";
        if(candidate(motionSamples,moving,hrSamples,hr,baseline))return "light";
        double fraction=(double)moving/motionSamples;
        if(fraction<0.025&&hr<=baseline+2)return "deep";
        return "uncertain";
    }
    static String reason(int motionSamples,int moving,int hrSamples,double hr,double baseline){
        if(hrSamples<2||!Double.isFinite(hr))return "심박 표본 부족";
        if(!Double.isFinite(baseline)||baseline<35||baseline>150)return "기준 심박 부족";
        if(motionSamples<60)return "움직임 표본 부족";
        double fraction=(double)moving/motionSamples;
        if(fraction<0.025)return "움직임 비율 2.5% 미만";
        if(fraction>0.30)return "움직임 비율 30% 초과";
        if(hr<baseline+3)return "심박 증가 3 BPM 미만";
        if(hr>baseline+20)return "심박 증가 20 BPM 초과";
        return "조기 기상 후보";
    }
    static boolean candidate(int motionSamples,int moving,int hrSamples,double hr,double baseline){
        if(motionSamples<60||hrSamples<2||!Double.isFinite(hr)||!Double.isFinite(baseline)||baseline<35||baseline>150)return false;
        double fraction=(double)moving/motionSamples;
        return fraction>=0.025&&fraction<=0.30&&hr>=baseline+3&&hr<=baseline+20;
    }
}
