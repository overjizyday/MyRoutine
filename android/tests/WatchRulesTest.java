package com.myroutine.watch;
import java.time.*;
public class WatchRulesTest{
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        ZoneId z=ZoneId.of("Asia/Seoul");long now=LocalDateTime.of(2026,12,9,7,5).atZone(z).toInstant().toEpochMilli();
        check(WatchRules.next(now-1000,7,5,z)==now);
        check(WatchRules.next(now,7,5,z)==now+86400000);
        check(WatchRules.charge(70,false)&&!WatchRules.charge(71,false)&&!WatchRules.charge(70,true)&&!WatchRules.charge(-1,false));
        check(WatchRules.earlyWindow(now-1800000,now)&&!WatchRules.earlyWindow(now,now));
        check(WatchRules.candidate(300,20,4,63,58));
        check(!WatchRules.candidate(300,0,4,63,58)&&!WatchRules.candidate(300,100,4,63,58)&&!WatchRules.candidate(300,20,0,63,58)&&!WatchRules.candidate(300,20,4,63,Double.NaN));
        long end1=now-600000,end2=now+3600000,end3=now+86400000+7200000;
        check(WatchRules.nextSleepEnd(now,0,0,new long[]{end3,end1,end2})==end2);
        check(WatchRules.nextSleepEnd(now,end2,0,new long[]{end2,end3})==end3);
        check(WatchRules.nextSleepEnd(now,0,0,new long[0])==0);
        check(WatchRules.nextSleepEnd(now+30000,0,now,new long[]{now,end2})==now);
        check(WatchRules.nextSleepEnd(now+180000,0,now,new long[]{now,end2})==end2);
        check(WatchRules.nextSleepEnd(now,0,end2,new long[]{end3})==end3);
        long ring=now-15*60000L;
        check(WatchRules.batteryDue(ring,ring)==ring+300000);
        check(WatchRules.batteryDue(ring+60000,ring)==ring+300000);
        check(WatchRules.batteryDue(ring+15*60000L+1,ring)==0);
        check(WatchRules.batteryDue(now,0)==0);
        check(WatchRules.newWakeEvent(ring,now,ring,0));
        check(!WatchRules.newWakeEvent(now,now,now,now));
        check(WatchRules.newWakeEvent(now,now,now,0));
        check(!WatchRules.newWakeEvent(now,now-86400000L,now-86400000L,0));
        check(!WatchRules.newWakeEvent(now,now+86400000L,now,0));
        check(WatchRules.measureWindow(now-3600000,now)&&!WatchRules.measureWindow(now-3600001,now));
        check(WatchRules.measureWindow(now-2700000,now)&&!WatchRules.earlyWindow(now-2700000,now));
        check(!WatchRules.measureWindow(now,now));
        check("light".equals(WatchRules.estimate(300,20,4,63,58)));
        check("deep".equals(WatchRules.estimate(300,0,4,58,58)));
        check("unknown".equals(WatchRules.estimate(300,20,0,63,58)));
        check("uncertain".equals(WatchRules.estimate(300,150,4,63,58)));
        check(WatchRules.reason(300,20,0,63,58).contains("심박"));
        check(WatchRules.batteryMode(70,false,false)==3);
        check(WatchRules.batteryMode(45,false,false)==2);
        check(WatchRules.batteryMode(25,false,false)==1);
        check(WatchRules.batteryMode(19,false,true)==0);
        check(WatchRules.batteryMode(25,false,true)==3);
        check(WatchRules.batteryMode(10,true,false)==3);
        System.out.println("Watch measurement window, alarm and experimental signal rules: OK");
    }
}
