package com.myroutine.app;
import java.time.*;
import java.time.temporal.ChronoUnit;
final class DeadlineDay {
    static final ZoneId KST=ZoneId.of("Asia/Seoul");
    static long days(long due,long now){
        return ChronoUnit.DAYS.between(Instant.ofEpochSecond(now).atZone(KST).toLocalDate(),Instant.ofEpochSecond(due).atZone(KST).toLocalDate());
    }
    static String label(long due,long now){long d=days(due,now);return d==0?"D-day":d>0?"D-"+d:"D+"+(-d);}
}
