package com.myroutine.app;
public class ScheduleAlertPolicyTest{
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        for(String s:new String[]{"block:x","class:x","set:x:plan:y"})check(ScheduleAlertPolicy.calendarStart(s,""));
        check(!ScheduleAlertPolicy.calendarStart("deadline:x","시험"));
        check(!ScheduleAlertPolicy.calendarStart("legacy","공부 · 일정 시작"));
        check(ScheduleAlertPolicy.calendarStart("","공부 · 일정 시작"));
        check(ScheduleAlertPolicy.calendarStart("","수업 시작 · 강의실"));
        check(!ScheduleAlertPolicy.calendarStart("","약 복용"));
        check(ScheduleAlertPolicy.active(100,200,100,0));
        check(ScheduleAlertPolicy.active(100,200,199,24999));
        check(!ScheduleAlertPolicy.active(100,200,200,100));
        check(!ScheduleAlertPolicy.active(100,200,99,100));
        check(!ScheduleAlertPolicy.active(100,200,150,25000));
        check(!ScheduleAlertPolicy.active(100,200,150,-1));
        System.out.println("Schedule alert policy OK");
    }
}
