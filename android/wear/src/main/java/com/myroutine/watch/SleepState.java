package com.myroutine.watch;
import java.util.*;
/** Conservative actigraphy/heart-rate heuristic. Not clinical sleep staging. */
final class SleepState {
    static final String VERSION="4";
    final ArrayDeque<Double> quiet=new ArrayDeque<>(),stable=new ArrayDeque<>();
    final ArrayDeque<Boolean> candidates=new ArrayDeque<>();
    double anchor=Double.NaN,baseline=Double.NaN,awakeReference=Double.NaN;
    long onset=0,last=0;int slept=0,active=0,recovery=0;boolean awake=false;
    String stage="unknown",reason="";int confidence=0;
    void update(long at,int samples,int moving,int hearts,double bpm,double spread,boolean allow){
        if(last>0&&(at-last>90000||at<=last)){quiet.clear();candidates.clear();recovery=0;awake=onset>0;}
        last=at;confidence=0;
        boolean valid=samples>=60&&hearts>=3&&Double.isFinite(bpm)&&Double.isFinite(spread)&&spread<=18;
        double motion=samples>0?(double)moving/samples:1;
        if(!valid){quiet.clear();candidates.clear();recovery=0;if(onset>0)awake=true;stage="unknown";reason="sensor quality insufficient | motion "+samples+" heart "+hearts+" spread "+spread;return;}
        boolean calm=motion<.025&&spread<=8;
        if(onset==0){
            if(!calm){quiet.clear();awakeReference=Double.isFinite(awakeReference)?awakeReference*.9+bpm*.1:bpm;}
            else {quiet.add(bpm);if(quiet.size()>20)quiet.removeFirst();}
            stage="pre_sleep";reason="waiting for sustained quiet and stable pulse";
            if(quiet.size()==20){
                double[] v=quiet.stream().mapToDouble(Double::doubleValue).sorted().toArray();
                boolean stablePulse=v[17]-v[2]<=8;
                boolean drop=Double.isFinite(awakeReference)&&v[10]<=awakeReference-3;
                if(stablePulse&&(drop||quiet.size()==20&&(!Double.isFinite(awakeReference)||v[17]-v[2]<=4))){
                    onset=at-19*60000L;anchor=v[6];baseline=anchor;slept=20;stable.addAll(quiet);quiet.clear();stage="deep";reason="estimated onset; quiet proxy only";confidence=drop?70:50;
                }
            }
            return;
        }
        boolean arousal=motion>.30||bpm>baseline+20;
        if(arousal){active++;recovery=0;awake=true;candidates.clear();stage="awake";reason="possible arousal; baseline frozen";return;}
        if(awake){
            if(calm&&Math.abs(bpm-baseline)<=8)recovery++;else recovery=0;
            if(recovery<5){stage="uncertain";reason="waiting for stable return after arousal";return;}
            awake=false;active=0;recovery=0;
        }
        if(calm&&Math.abs(bpm-anchor)<=6){
            stable.add(bpm);if(stable.size()>180)stable.removeFirst();
            double target=WatchRules.robustBaseline(stable);
            if(Double.isFinite(target))baseline=Math.max(anchor-4,Math.min(anchor+4,baseline+Math.max(-.1,Math.min(.1,target-baseline))));
        }
        stage=WatchRules.estimate(samples,moving,hearts,bpm,baseline);
        if("deep".equals(stage)||"light".equals(stage))slept++;
        confidence="light".equals(stage)?75:"deep".equals(stage)?60:30;
        reason=WatchRules.reason(samples,moving,hearts,bpm,baseline);
        boolean eligible=allow&&slept>=360&&at-onset>=360*60000L;
        if(eligible){candidates.add(confidence>=75&&"light".equals(stage));if(candidates.size()>5)candidates.removeFirst();}
        else candidates.clear();
    }
    int streak(){return (int)candidates.stream().filter(Boolean::booleanValue).count();}
    boolean ring(){return candidates.size()==5&&streak()>=4&&"light".equals(stage);}
}
