package com.myroutine.app;

import java.time.*;

/** Device-local wall clock recurrence. Monday is bit 0, Sunday bit 6. */
final class WakeTime {
    static long next(long now,int hour,int minute,int days,ZoneId zone){
        if(hour<0||hour>23||minute<0||minute>59||days<0||days>127)throw new IllegalArgumentException("Invalid alarm");
        LocalDate today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        for(int i=0;i<=7;i++){
            LocalDate day=today.plusDays(i);
            if(days!=0&&(days&(1<<(day.getDayOfWeek().getValue()-1)))==0)continue;
            long due=day.atTime(hour,minute).atZone(zone).toInstant().toEpochMilli();
            if(due>now)return due;
        }
        throw new IllegalStateException("No upcoming alarm");
    }
}
