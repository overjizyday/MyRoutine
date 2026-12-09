package com.myroutine.app;

/** A voluntary visit to the focus launcher, independent of app blocking. */
final class FocusHomeNavigation {
    private long pendingUntil;
    private boolean showing;
    static boolean available(long now,long end,long deadline,long heartbeat,boolean permissions){
        return permissions&&end>now&&deadline>now&&heartbeat>0&&heartbeat<=now&&now-heartbeat<5000;
    }
    void request(long now){pendingUntil=now+3000;showing=false;}
    boolean onForeground(String pkg,String own,long now){
        if(own.equals(pkg)){
            if(showing)return true;
            if(pendingUntil>now){showing=true;pendingUntil=0;return true;}
        }else if(showing){clear();}
        if(pendingUntil<=now)pendingUntil=0;
        return false;
    }
    void clear(){showing=false;pendingUntil=0;}
}
