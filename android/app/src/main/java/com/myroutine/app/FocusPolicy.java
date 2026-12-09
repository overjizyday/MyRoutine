package com.myroutine.app;

import java.util.*;

/** Immutable policy for a voluntarily started focus session. */
final class FocusPolicy {
    static final String SECURE_FOLDER="com.samsung.knox.securefolder";
    private final Set<String> allowed,blocked;
    private final boolean secureFolder;
    final long end;
    FocusPolicy(Set<String> allow,Set<String> deny,boolean secure,long end){
        allowed=Collections.unmodifiableSet(new HashSet<>(allow));
        blocked=Collections.unmodifiableSet(new HashSet<>(deny));
        secureFolder=secure;this.end=end;
    }
    boolean active(long now){return end>now;}
    /** Keep app choices frozen, but let the server change the occurrence end. */
    FocusPolicy reconcile(long now,long confirmedEnd){
        if(!active(now)||confirmedEnd<=now)return null;
        return confirmedEnd==end?this:new FocusPolicy(allowed,blocked,secureFolder,confirmedEnd);
    }
    static boolean secureFolder(String pkg){return SECURE_FOLDER.equals(pkg)||pkg.startsWith(SECURE_FOLDER+".");}
    boolean explicitlyBlocked(String pkg){return blocked.contains(pkg)||secureFolder&&secureFolder(pkg);}
    boolean shouldBlock(String pkg,boolean essential,boolean launchable,boolean home){
        if(pkg.isEmpty()||essential)return false;
        if(explicitlyBlocked(pkg))return true;
        return !allowed.contains(pkg)&&(launchable||home);
    }
    Set<String> shortcuts(){
        Set<String> result=new HashSet<>(allowed);result.removeIf(this::explicitlyBlocked);return result;
    }
}
