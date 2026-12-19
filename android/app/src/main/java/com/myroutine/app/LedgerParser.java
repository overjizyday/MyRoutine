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

    // Only explicit approved-payment layouts from a user-selected app.
    static Entry parsePayment(String title,String body,long posted){
        if(title==null||body==null||title.length()>100||body.length()>1024||posted<=0||posted>4102444800000L)return null;
        String all=title+"\n"+body;
        if(Pattern.compile("취소|실패|거절|인증|환불|승인번호|잔액|예정|누적").matcher(all).find())return null;
        if(!Pattern.compile("^(?:카드 |결제 )?승인(?: 완료)?$|^결제 승인 완료$").matcher(title.trim()).matches())return null;
        Matcher amount=Pattern.compile("(?m)^\\s*(?:결제금액|승인금액|금액)\\s*[:：]\\s*(\\d{1,3}(?:,\\d{3})+|\\d+)\\s*원\\s*$").matcher(body);
        Matcher merchant=Pattern.compile("(?m)^\\s*(?:가맹점|사용처|결제처)\\s*[:：]\\s*([^\\r\\n]{1,120})\\s*$").matcher(body);
        if(!amount.find()||!merchant.find())return null;
        try{long value=Long.parseLong(amount.group(1).replace(",",""));String name=safeMerchant(merchant.group(1));if(amount.find()||merchant.find()||name.isEmpty()||value<=0||value>MAX_AMOUNT)return null;
            return new Entry("출금",name,value,posted);
        }catch(RuntimeException e){return null;}
    }
}
