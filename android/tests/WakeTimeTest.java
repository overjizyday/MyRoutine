package com.myroutine.app;

import java.time.*;

public final class WakeTimeTest {
    static final ZoneId KST=ZoneId.of("Asia/Seoul");
    static long at(String local,ZoneId zone){return LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli();}
    static void expect(long now,int h,int m,int mask,ZoneId zone,String expected){
        long actual=WakeTime.next(now,h,m,mask,zone);
        if(actual!=at(expected,zone))throw new AssertionError("expected "+expected+", got "+Instant.ofEpochMilli(actual).atZone(zone));
    }
    public static void main(String[] args){
        expect(at("2026-12-04T06:00",KST),7,0,0,KST,"2026-12-04T07:00");
        expect(at("2026-12-04T07:00",KST),7,0,0,KST,"2026-12-05T07:00");
        expect(at("2026-12-04T08:00",KST),7,0,31,KST,"2026-12-07T07:00");
        expect(at("2026-12-01T10:31",KST),10,30,10,KST,"2026-12-03T10:30");
        expect(at("2026-12-06T23:59",KST),0,0,1,KST,"2026-12-07T00:00");
        expect(at("2026-12-06T08:00",KST),7,0,64,KST,"2026-12-13T07:00");
        ZoneId ny=ZoneId.of("America/New_York");
        expect(at("2027-03-13T08:00",ny),2,30,127,ny,"2027-03-14T03:30");
        boolean rejected=false;
        try{WakeTime.next(0,24,0,0,KST);}catch(IllegalArgumentException e){rejected=true;}
        if(!rejected)throw new AssertionError("Invalid hour accepted");
        System.out.println("WakeTime: 8 checks passed");
    }
}
