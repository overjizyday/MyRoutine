package com.myroutine.app;
/** Fresh wearable request for exactly the currently scheduled sleep occurrence. */
final class SmartWakeGate {
    static final long WINDOW=30*60000L, FRESH=90000L, BACKUP_MARGIN=5000L;
    static boolean accept(long now,long due,long ringAt,long scheduled,long played){
        return due>0&&due==scheduled&&due!=played&&ringAt>=due-WINDOW&&ringAt<due
            &&ringAt<=now+1000&&now-ringAt<=FRESH&&now<due-BACKUP_MARGIN;
    }
    static boolean played(long due,long played){return due>0&&due==played;}
}
