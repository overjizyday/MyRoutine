package com.myroutine.app;
import java.util.*;
public class FocusPolicyTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        Set<String> allow=new HashSet<>(Arrays.asList("study","both"));
        Set<String> deny=new HashSet<>(Arrays.asList("video","both","phone"));
        FocusPolicy p=new FocusPolicy(allow,deny,true,2000);
        check(!p.shouldBlock("study",false,true,false));
        check(p.shouldBlock("video",false,false,false));
        check(p.shouldBlock("both",false,true,false));
        check(!p.shouldBlock("phone",true,true,false));
        check(p.shouldBlock(FocusPolicy.SECURE_FOLDER,false,false,false));
        check(p.shouldBlock(FocusPolicy.SECURE_FOLDER+".ui",false,false,false));
        check(!p.shouldBlock("unknown",false,false,false));
        check(p.shouldBlock("home",false,false,true));
        allow.add("video");deny.clear();
        check(p.shouldBlock("video",false,true,false));
        check(!p.shortcuts().contains("both"));
        check(p.active(1999)&&!p.active(2000));
        FocusPolicy next=new FocusPolicy(allow,deny,false,3000);
        check(!next.shouldBlock("video",false,true,false));
        check(!next.shouldBlock(FocusPolicy.SECURE_FOLDER,false,false,false));
        System.out.println("Focus policy snapshot and Secure Folder: OK");
    }
}
