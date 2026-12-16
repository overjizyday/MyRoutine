package com.myroutine.watch;
import java.util.*;
public class MinuteBucketsTest {
    static void check(boolean v){if(!v)throw new AssertionError();}
    public static void main(String[] args){
        MinuteBuckets b=new MinuteBuckets();b.start(1000);
        b.get(1001).heart(60);b.get(60999).motion(true);
        b.get(61000).heart(70);b.get(181001).heart(55);
        List<MinuteBuckets.Bucket> rows=b.drain(181000);
        check(rows.size()==3&&rows.get(0).hearts==1&&rows.get(0).moving==1);
        check(rows.get(1).hearts==1&&rows.get(2).hearts==0);
        check(b.get(5000)==null&&b.drain(181000).isEmpty());
        check(b.drain(241000).get(0).total==55);
        System.out.println("Minute buckets OK");
    }
}
