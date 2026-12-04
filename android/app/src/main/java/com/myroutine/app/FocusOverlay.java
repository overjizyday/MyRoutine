package com.myroutine.app;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.*;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.*;
import android.widget.*;
import java.util.*;

/** User-controlled focus overlay. No usage history is stored or transmitted. */
final class FocusOverlay {
    private final Context context;
    private final SharedPreferences prefs;
    private final WindowManager windows;
    private final Runnable stop;
    private View panel;
    private TextView remaining;
    private String foreground="",shown="";
    private long lastEvent, lastQuery, lastPackages, homeGraceUntil;
    private final Set<String> launchable=new HashSet<>(),essential=new HashSet<>();

    FocusOverlay(Context c,Runnable stop){
        context=c;this.stop=stop;
        prefs=c.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE);
        windows=c.getSystemService(WindowManager.class);
    }
    static boolean usageGranted(Context c){
        try {
            AppOpsManager ops=c.getSystemService(AppOpsManager.class);
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),c.getPackageName())==AppOpsManager.MODE_ALLOWED;
        }catch(RuntimeException e){return false;}
    }
    private void refreshPackages(long now){
        if(lastPackages!=0&&now-lastPackages<30000)return;
        PackageManager pm=context.getPackageManager();
        launchable.clear();essential.clear();
        Intent launcher=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for(ResolveInfo info:pm.queryIntentActivities(launcher,0))if(info.activityInfo!=null)launchable.add(info.activityInfo.packageName);
        Collections.addAll(essential,context.getPackageName(),"android","com.android.systemui","com.android.settings",
            "com.android.phone","com.android.server.telecom","com.android.dialer","com.google.android.dialer",
            "com.samsung.android.dialer","com.samsung.android.incallui","com.android.incallui","com.android.emergency",
            "com.google.android.apps.safetyhub","com.android.permissioncontroller","com.google.android.permissioncontroller",
            "com.android.packageinstaller","com.google.android.packageinstaller","com.tailscale.ipn");
        for(Intent intent:new Intent[]{new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                new Intent(Intent.ACTION_DIAL),new Intent(Settings.ACTION_SETTINGS)}){
            for(ResolveInfo info:pm.queryIntentActivities(intent,0))if(info.activityInfo!=null)essential.add(info.activityInfo.packageName);
        }
        TelecomManager telecom=context.getSystemService(TelecomManager.class);
        if(telecom!=null)try{String dialer=telecom.getDefaultDialerPackage();if(dialer!=null)essential.add(dialer);}catch(SecurityException ignored){}
        lastPackages=now;
    }
    private boolean updateForeground(){
        long now=System.currentTimeMillis();
        if(lastQuery==0||now<lastQuery||now-lastQuery>15000){hide();foreground="";lastEvent=0;lastQuery=now-5000;}
        UsageStatsManager usage=context.getSystemService(UsageStatsManager.class);
        if(usage==null)return false;
        UsageEvents events=usage.queryEvents(Math.max(0,lastQuery-1000),now+1);
        lastQuery=now;
        if(events==null)return false;
        UsageEvents.Event e=new UsageEvents.Event();
        while(events.hasNextEvent()){
            events.getNextEvent(e);
            long t=e.getTimeStamp();if(t<=lastEvent)continue;
            int type=e.getEventType();String pkg=e.getPackageName();
            if(type==UsageEvents.Event.MOVE_TO_FOREGROUND){foreground=pkg==null?"":pkg;lastEvent=t;}
            else if(type==UsageEvents.Event.MOVE_TO_BACKGROUND&&Objects.equals(pkg,foreground)){foreground="";lastEvent=t;}
        }
        // A displayed overlay may remain while continuous successful event queries
        // show no app transition. A new overlay still requires recent evidence.
        // Screen lock, calls, permission changes and query gaps clear that state.
        return !foreground.isEmpty()&&(now-lastEvent<=120000||(panel!=null&&foreground.equals(shown)));
    }
    void tick(long end,long lease){
        long now=SystemClock.elapsedRealtime();
        try{
            if(now<homeGraceUntil||!prefs.getBoolean("enabled",false)||!prefs.getBoolean("blocking",false)||now>=Math.min(end,lease)
                    ||!Settings.canDrawOverlays(context)||!usageGranted(context)){
                reset();return;
            }
            PowerManager power=context.getSystemService(PowerManager.class);
            KeyguardManager lock=context.getSystemService(KeyguardManager.class);
            AudioManager audio=context.getSystemService(AudioManager.class);
            if(power==null||!power.isInteractive()||lock==null||lock.isKeyguardLocked()
                    ||audio==null||audio.getMode()!=AudioManager.MODE_NORMAL){reset();return;}
            refreshPackages(now);
            if(!updateForeground()||!launchable.contains(foreground)||essential.contains(foreground)
                    ||prefs.getStringSet("allowed",Collections.emptySet()).contains(foreground)){
                hide();return;
            }
            if(panel==null||!foreground.equals(shown)){hide();show(foreground);}
            if(remaining!=null){long seconds=Math.max(0,(end-now+999)/1000);
                remaining.setText("남은 시간: "+seconds/60+"분 "+seconds%60+"초");}
        }catch(RuntimeException e){reset();}
    }
    private void show(String pkg){
        LinearLayout layout=new LinearLayout(context);layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);int pad=(int)(28*context.getResources().getDisplayMetrics().density);
        layout.setPadding(pad,pad,pad,pad);layout.setBackgroundColor(Color.rgb(23,33,48));layout.setClickable(true);
        TextView title=new TextView(context);title.setText("MyRoutine · 집중 중");title.setTextSize(26);title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);layout.addView(title);
        TextView note=new TextView(context);note.setText("이 앱은 지금 허용 목록에 없습니다.\n집중 시간에 맞춰 공부를 이어가세요.");
        note.setTextSize(17);note.setTextColor(Color.WHITE);note.setGravity(Gravity.CENTER);layout.addView(note);
        remaining=new TextView(context);remaining.setTextSize(22);remaining.setTextColor(Color.WHITE);layout.addView(remaining);
        Button home=new Button(context);home.setText("홈으로 돌아가기");layout.addView(home);
        home.setOnClickListener(v->{reset();homeGraceUntil=SystemClock.elapsedRealtime()+3000;try{context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}catch(RuntimeException e){stop.run();}});
        Button exit=new Button(context,null,android.R.attr.borderlessButtonStyle);exit.setText("안전 해제");exit.setTextColor(Color.LTGRAY);exit.setTextSize(14);layout.addView(exit);
        exit.setOnClickListener(v->{reset();stop.run();});
        WindowManager.LayoutParams params=new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT);
        // Do not use immersive flags or cover the keyguard/system navigation.
        params.gravity=Gravity.CENTER;
        windows.addView(layout,params);panel=layout;shown=pkg;
    }
    void hide(){
        View old=panel;panel=null;remaining=null;shown="";
        if(old!=null)try{windows.removeViewImmediate(old);}catch(RuntimeException ignored){}
    }
    void reset(){hide();foreground="";lastEvent=0;lastQuery=0;}
}
