package com.myroutine.app;
public class SmartWakeGateTest{
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        long due=36000000L,now=due-600000;
        check(SmartWakeGate.accept(now,due,now,due,0));
        check(!SmartWakeGate.accept(now,due,now,due,due));
        check(!SmartWakeGate.accept(now,due,now,due+60000,0));
        check(!SmartWakeGate.accept(now,due,now-90001,due,0));
        check(!SmartWakeGate.accept(now,due,now+1001,due,0));
        check(!SmartWakeGate.accept(due-4000,due,due-4000,due,0));
        check(!SmartWakeGate.accept(due-1800001,due,due-1800001,due,0));
        check(SmartWakeGate.played(due,due)&&!SmartWakeGate.played(due,0)&&!SmartWakeGate.played(due,due+1));
        System.out.println("Smart wake request and backup deduplication: OK");
    }
}
