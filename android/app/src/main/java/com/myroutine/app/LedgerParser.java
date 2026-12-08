package com.myroutine.app;

import java.time.*;
import java.util.regex.*;
import java.util.Locale;

/** Strict parser for transaction notices. Never retain raw notification or account suffix. */
final class LedgerParser {
    static final String SOURCE="com.shinhan.sbanking";
    static final ZoneId KST=ZoneId.of("Asia/Seoul");
    static final long MAX_AMOUNT=999999999999L;
    private static final Pattern TITLE=Pattern.compile("^(입금|출금)(?:\\s+(?:오전|오후)\\s*\\d{1,2}:\\d{2})?$");
    private static final Pattern BODY=Pattern.compile("^(\\d{1,3}(?:,\\d{3})+|\\d+)\\s*원\\s+(.{1,120}?)\\s+입출금\\s*\\([0-9*＊]{1,12}\\)\\s+(\\d{1,2})[./-](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})$");
    static final class Entry {
        final String direction,merchant;final long amount,at;
        Entry(String d,String m,long a,long t){direction=d;merchant=m;amount=a;at=t;}
    }
    static String safeMerchant(String value){
        if(value==null)return "";
        return value.replaceAll("[\\p{Cntrl}]+"," ").replaceAll("\\d(?:[\\s-]*\\d){3,}","****").trim();
    }
    static Entry parse(String pkg,String title,String body,long posted){
        if(!SOURCE.equals(pkg)||title==null||body==null||title.length()>80||body.length()>512)return null;
        Matcher t=TITLE.matcher(title.trim().replaceAll("\\s+"," "));
        Matcher b=BODY.matcher(body.trim().replaceAll("\\s+"," "));
        if(!t.matches()||!b.matches())return null;
        try{
            long amount=Long.parseLong(b.group(1).replace(",",""));
            if(amount<=0||amount>MAX_AMOUNT)return null;
            String merchant=safeMerchant(b.group(2));
            if(merchant.isEmpty()||merchant.contains("입출금")||merchant.contains("인증")||merchant.contains("잔액"))return null;
            ZonedDateTime reference=Instant.ofEpochMilli(posted).atZone(KST);
            long best=0,difference=Long.MAX_VALUE;
            for(int year=reference.getYear()-1;year<=reference.getYear()+1;year++){
                try{
                    long at=LocalDateTime.of(year,Integer.parseInt(b.group(3)),Integer.parseInt(b.group(4)),Integer.parseInt(b.group(5)),Integer.parseInt(b.group(6))).atZone(KST).toInstant().toEpochMilli();
                    long diff=Math.abs(at-posted);
                    if(diff<difference){difference=diff;best=at;}
                }catch(DateTimeException ignored){}
            }
            if(difference>7*86400000L||best>posted+300000L)return null;
            return new Entry(t.group(1),merchant,amount,best);
        }catch(RuntimeException e){return null;}
    }
}
