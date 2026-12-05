package com.myroutine.app;
import java.time.*;
public final class DeadlineDayTest {
    static long at(String value){return LocalDateTime.parse(value).atZone(DeadlineDay.KST).toEpochSecond();}
    static void expect(String due,String now,String expected){
        String actual=DeadlineDay.label(at(due),at(now));
        if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);
    }
    public static void main(String[] args){
        expect("2026-12-21T09:00","2026-12-05T23:59","D-16");
        expect("2026-12-21T09:00","2026-12-06T00:00","D-15");
        expect("2026-12-21T09:00","2026-12-21T23:59","D-day");
        expect("2026-12-21T09:00","2026-12-22T00:00","D+1");
        expect("2027-01-01T00:00","2026-12-31T23:59","D-1");
        expect("2028-03-01T00:00","2028-02-28T23:59","D-2");
        System.out.println("DeadlineDay: 6 checks passed");
    }
}
