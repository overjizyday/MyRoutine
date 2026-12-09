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
        System.out.println("Watch alarm and experimental signal rules: OK");
    }
}
