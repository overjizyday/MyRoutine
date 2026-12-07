package com.myroutine.app;
/** Calendar occurrence notifications are represented by the single service card. */
final class ScheduleAlertPolicy {
    static boolean calendarStart(String scheduleId,String body){
        if(scheduleId!=null&&!scheduleId.isEmpty())return scheduleId.startsWith("block:")||scheduleId.startsWith("class:")||scheduleId.startsWith("set:");
        // Legacy server and existing notifications do not carry schedule_id.
        return body!=null&&(body.endsWith(" · 일정 시작")||body.startsWith("수업 시작 · "));
    }
    static boolean active(long start,long end,long now,long ageMs){return ageMs>=0&&ageMs<25000&&start<=now&&now<end;}
}
