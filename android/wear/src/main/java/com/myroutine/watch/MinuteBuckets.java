package com.myroutine.watch;
import java.util.*;
/** Event-time minute aggregation on the service looper. */
final class MinuteBuckets {
    static final long MINUTE=60000;
    static final class Bucket {
        final long end;
        int samples,moving,hearts;
        double total,min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        Bucket(long end){this.end=end;}
        void motion(boolean moves){samples++;if(moves)moving++;}
        void heart(double bpm){hearts++;total+=bpm;min=Math.min(min,bpm);max=Math.max(max,bpm);}
    }
    private long origin,next;
    private final TreeMap<Long,Bucket> pending=new TreeMap<>();
    void start(long at){origin=at;next=at+MINUTE;pending.clear();}
    Bucket get(long at){
        if(at<origin||at>=origin+86400000L)return null;
        long end=origin+((at-origin)/MINUTE+1)*MINUTE;
        if(end<next)return null;
        return pending.computeIfAbsent(end,Bucket::new);
    }
    List<Bucket> drain(long through){
        ArrayList<Bucket> out=new ArrayList<>();
        while(next<=through&&next<=origin+86400000L){
            Bucket b=pending.remove(next);out.add(b==null?new Bucket(next):b);next+=MINUTE;
        }
        return out;
    }
}
