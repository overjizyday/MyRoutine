package com.myroutine.app;
public class FocusHomeNavigationTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        FocusHomeNavigation nav=new FocusHomeNavigation();
        check(!nav.onForeground("own","own",1000));
        nav.request(1000);
        check(!nav.onForeground("other","own",1100));
        check(nav.onForeground("own","own",1200));
        check(nav.onForeground("own","own",5000));
        check(!nav.onForeground("other","own",5100));
        check(!nav.onForeground("own","own",5200));
        nav.request(6000);nav.clear();check(!nav.onForeground("own","own",6100));
        nav.request(7000);check(!nav.onForeground("own","own",10000));
        check(FocusHomeNavigation.available(1000,2000,1800,900,true));
        check(!FocusHomeNavigation.available(2000,2000,2000,1900,true));
        check(!FocusHomeNavigation.available(1000,2000,1800,900,false));
        check(!FocusHomeNavigation.available(6000,7000,6800,900,true));
        System.out.println("Focus home navigation: OK");
    }
}
