package com.myroutine.app;
import java.time.*;
public class LedgerParserTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        long at=ZonedDateTime.of(2026,6,15,9,10,20,0,LedgerParser.KST).toInstant().toEpochMilli();
        String body="12,300원 예시상점 입출금(9876)\n06.15 09:10";
        LedgerParser.Entry e=LedgerParser.parse(LedgerParser.SOURCE,"출금",body,at);
        check(e!=null&&e.amount==12300&&e.direction.equals("출금")&&e.merchant.equals("예시상점")&&e.at==at-20000);
        check(LedgerParser.parse(LedgerParser.SOURCE,"입금 오전 9:10",body,at).direction.equals("입금"));
        check(LedgerParser.parse("other.app","출금",body,at)==null);
        check(LedgerParser.parse(LedgerParser.SOURCE,"인증번호",body,at)==null);
        check(LedgerParser.parse(LedgerParser.SOURCE,"출금","123원 예시상점",at)==null);
        check(LedgerParser.parse(LedgerParser.SOURCE,"출금",body.replace("06.15","06.31"),at)==null);
        check(LedgerParser.parse(LedgerParser.SOURCE,"출금",body.replace("12,300","0"),at)==null);
        check(LedgerParser.safeMerchant("예시 1234-5678").equals("예시 ****"));
        long jan=ZonedDateTime.of(2027,1,1,0,0,30,0,LedgerParser.KST).toInstant().toEpochMilli();
        e=LedgerParser.parse(LedgerParser.SOURCE,"입금","100원 예시 입출금(1234) 12.31 23:59",jan);
        check(e!=null&&Instant.ofEpochMilli(e.at).atZone(LedgerParser.KST).getYear()==2026);
        String payment="결제금액: 12,300원\n가맹점: 예시상점";
        e=LedgerParser.parsePayment("카드 승인",payment,at);
        check(e!=null&&e.amount==12300&&e.at==at&&e.merchant.equals("예시상점"));
        check(LedgerParser.parsePayment("카드 승인 취소",payment,at)==null);
        check(LedgerParser.parsePayment("광고",payment,at)==null);
        check(LedgerParser.parsePayment("카드 승인",payment+"\n금액: 1원",at)==null);
        check(LedgerParser.parsePayment("카드 승인","인증번호: 123456",at)==null);
        check(java.util.Arrays.equals(LedgerSplit.split(60001,"equal",new long[3]),new long[]{20001,20000,20000}));
        check(java.util.Arrays.equals(LedgerSplit.split(60000,"amount",new long[]{10000,20000,30000}),new long[]{10000,20000,30000}));
        check(java.util.Arrays.equals(LedgerSplit.split(100,"ratio",new long[]{1,2,3}),new long[]{17,33,50}));
        try{LedgerSplit.split(100,"amount",new long[]{1,2});throw new AssertionError();}catch(IllegalArgumentException expected){}
        System.out.println("Ledger parser and split OK");
    }
}
