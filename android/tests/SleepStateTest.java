package com.myroutine.watch;
public class SleepStateTest {
    static void check(boolean v){if(!v)throw new AssertionError();}
    public static void main(String[] args){
        SleepState s=new SleepState();long t=1800000000000L;
        for(int i=0;i<60;i++)s.update(t+=60000,300,60,5,85,3,false);
        check(s.onset==0&&!Double.isFinite(s.baseline));
        for(int i=0;i<20;i++)s.update(t+=60000,300,0,5,55,3,false);
        check(s.onset>0&&s.baseline==55&&!s.ring());
        for(int i=0;i<10;i++)s.update(t+=60000,300,150,5,100,3,true);
        check(s.baseline==55&&!s.ring());
        for(int i=0;i<370;i++)s.update(t+=60000,300,0,5,55,3,false);
        for(int i=0;i<5;i++)s.update(t+=60000,300,20,5,60,3,true);
        check(s.ring());s.update(t+=60000,0,0,0,Double.NaN,Double.NaN,true);check(!s.ring());
    }
}
