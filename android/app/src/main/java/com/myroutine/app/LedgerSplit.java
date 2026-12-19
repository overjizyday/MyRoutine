package com.myroutine.app;

import java.math.BigInteger;
import java.util.Arrays;

final class LedgerSplit {
    static long[] split(long total,String mode,long[] values){
        if(total<1||total>LedgerParser.MAX_AMOUNT||values.length<2||values.length>30)throw new IllegalArgumentException("정산 금액·인원 확인");
        long[] out=new long[values.length];
        if("equal".equals(mode)){
            for(int i=0;i<out.length;i++)out[i]=total/out.length+(i<total%out.length?1:0);
        }else if("amount".equals(mode)){
            long sum=0;for(int i=0;i<out.length;i++){if(values[i]<0||values[i]>total)throw new IllegalArgumentException("부담금 확인");sum+=values[i];out[i]=values[i];}
            if(sum!=total)throw new IllegalArgumentException("부담금 합계가 전체 금액과 달라요");
        }else if("ratio".equals(mode)){
            BigInteger sum=BigInteger.ZERO;for(long v:values){if(v<0)throw new IllegalArgumentException("비율 확인");sum=sum.add(BigInteger.valueOf(v));}
            if(sum.signum()==0)throw new IllegalArgumentException("비율 합계 확인");
            BigInteger[] rem=new BigInteger[out.length];Integer[] order=new Integer[out.length];long used=0;
            for(int i=0;i<out.length;i++){BigInteger[] q=BigInteger.valueOf(total).multiply(BigInteger.valueOf(values[i])).divideAndRemainder(sum);out[i]=q[0].longValue();rem[i]=q[1];order[i]=i;used+=out[i];}
            Arrays.sort(order,(a,b)->rem[b].compareTo(rem[a]));
            for(int i=0;i<total-used;i++)out[order[i]]++;
        }else throw new IllegalArgumentException("분할 방식 확인");
        return out;
    }
}
