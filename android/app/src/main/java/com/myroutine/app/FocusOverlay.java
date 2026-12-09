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

/** Voluntary focus launcher. No app usage history is stored or transmitted. */
final class FocusOverlay {
    private final Context context;
    private final SharedPreferences prefs;
    private final WindowManager windows;
    private View panel;
    private TextView remaining,scheduleTitle,scheduleTheme;
    private Button descriptionButton;
    private String foreground="",shown="",diagnostic="";
    private long lastEvent,lastQuery,lastQueryElapsed,lastPackages,launchGraceUntil;
    private final Set<String> launchable=new HashSet<>(),essential=new HashSet<>(),homes=new HashSet<>();
    private Set<String> shownAllowed=Collections.emptySet();
    private final FocusHomeNavigation navigation=new FocusHomeNavigation();

    FocusOverlay(Context c){
        context=c;
        prefs=c.getSharedPreferences(FocusMonitor.PREFS,Context.MODE_PRIVATE);
        windows=c.getSystemService(WindowManager.class);
    }
    static boolean usageGranted(Context c){
        try {
            AppOpsManager ops=c.getSystemService(AppOpsManager.class);
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),c.getPackageName())==AppOpsManager.MODE_ALLOWED;
        }catch(RuntimeException e){return false;}
    }
    private void state(String reason){
        if(!reason.equals(diagnostic)){diagnostic=reason;prefs.edit().putString("overlay_status",reason).apply();}
    }
    private void refreshPackages(long now){
        if(lastPackages!=0&&now-lastPackages<30000)return;
        PackageManager pm=context.getPackageManager();
        launchable.clear();essential.clear();homes.clear();
        Intent launcher=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for(ResolveInfo info:pm.queryIntentActivities(launcher,0))if(info.activityInfo!=null)launchable.add(info.activityInfo.packageName);
        Collections.addAll(essential,context.getPackageName(),"android","com.android.systemui","com.android.settings",
            "com.android.phone","com.android.server.telecom","com.android.dialer","com.google.android.dialer",
            "com.samsung.android.dialer","com.samsung.android.incallui","com.android.incallui","com.android.emergency",
            "com.google.android.apps.safetyhub","com.android.permissioncontroller","com.google.android.permissioncontroller",
            "com.android.packageinstaller","com.google.android.packageinstaller","com.tailscale.ipn");
        for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0))
            if(info.activityInfo!=null)homes.add(info.activityInfo.packageName);
        for(Intent intent:new Intent[]{new Intent(Intent.ACTION_DIAL),new Intent(Settings.ACTION_SETTINGS)}){
            for(ResolveInfo info:pm.queryIntentActivities(intent,0))if(info.activityInfo!=null)essential.add(info.activityInfo.packageName);
        }
        TelecomManager telecom=context.getSystemService(TelecomManager.class);
        if(telecom!=null)try{String dialer=telecom.getDefaultDialerPackage();if(dialer!=null)essential.add(dialer);}catch(SecurityException ignored){}
        lastPackages=now;
    }
    private boolean updateForeground(){
        long now=System.currentTimeMillis(),elapsed=SystemClock.elapsedRealtime();
        if(lastQuery!=0&&(now<lastQuery||Math.abs((now-lastQuery)-(elapsed-lastQueryElapsed))>5000||elapsed-lastQueryElapsed>15000)){
            reset("앱 전환 조회 공백 · 재확인");
        }
        UsageStatsManager usage=context.getSystemService(UsageStatsManager.class);
        if(usage==null){reset("사용 정보 서비스 없음");return false;}
        long from=lastQuery==0?now-60*60*1000L:lastQuery-3000;
        UsageEvents events=usage.queryEvents(Math.max(0,from),now+1);
        lastQuery=now;lastQueryElapsed=elapsed;
        if(events==null){reset("앱 전환 정보 조회 실패");return false;}
        UsageEvents.Event e=new UsageEvents.Event();
        // Replaying the overlap handles delayed and equal-timestamp lifecycle events.
        long previous=lastEvent;
        while(events.hasNextEvent()){
            events.getNextEvent(e);
            long t=e.getTimeStamp();if(t<previous)continue;
            int type=e.getEventType();String pkg=e.getPackageName();
            if(type==UsageEvents.Event.MOVE_TO_FOREGROUND){foreground=pkg==null?"":pkg;lastEvent=t;}
            else if(type==UsageEvents.Event.MOVE_TO_BACKGROUND&&Objects.equals(pkg,foreground)){foreground="";lastEvent=t;}
            else if(type==UsageEvents.Event.SCREEN_NON_INTERACTIVE||type==UsageEvents.Event.KEYGUARD_SHOWN){foreground="";lastEvent=t;}
        }
        // No arbitrary age expiry during continuously successful event queries.
        // Unknown foreground, query gaps, lock, calls and permission loss remain fail-open.
        return !foreground.isEmpty();
    }
    void requestHome(){navigation.request(SystemClock.elapsedRealtime());}
    void idle(String reason){navigation.clear();hide(reason);}
    void tick(long end,long lease,FocusPolicy session){
        long now=SystemClock.elapsedRealtime();
        try{
            if(session==null&&!prefs.getBoolean("enabled",false)){reset("자동 집중 꺼짐");return;}
            if(end==0){
                navigation.clear();hide("자동 집중 대기");
                PowerManager p=context.getSystemService(PowerManager.class);KeyguardManager k=context.getSystemService(KeyguardManager.class);
                if(!usageGranted(context)||!Settings.canDrawOverlays(context)||p==null||!p.isInteractive()||k==null||k.isKeyguardLocked()){reset("대기 · 화면 잠금/권한");return;}
                // Track only current foreground in memory before the schedule starts; never save or upload usage history.
                if(lastQueryElapsed==0||now-lastQueryElapsed>=5000)updateForeground();return;
            }
            if(now>=end){reset("집중 시간 종료");return;}
            if(now>=lease){reset("서버 확인 만료");return;}
            if(!Settings.canDrawOverlays(context)||!usageGranted(context)){reset("필수 권한 미허용");return;}
            if(now<launchGraceUntil){hide("허용 앱 이동 중");return;}
            PowerManager power=context.getSystemService(PowerManager.class);
            KeyguardManager lock=context.getSystemService(KeyguardManager.class);
            AudioManager audio=context.getSystemService(AudioManager.class);
            if(power==null||!power.isInteractive()||lock==null||lock.isKeyguardLocked()){reset("화면 잠금 또는 꺼짐");return;}
            if(audio==null||audio.getMode()!=AudioManager.MODE_NORMAL){reset("통화 또는 오디오 보호");return;}
            refreshPackages(now);
            if(!updateForeground()){hide("전면 앱 확인 대기");return;}
            FocusPolicy policy=session!=null?session:new FocusPolicy(prefs.getStringSet("allowed",Collections.emptySet()),prefs.getStringSet("blocked",Collections.emptySet()),prefs.getBoolean("block_secure_folder",true),end);
            Set<String> allowed=policy.shortcuts();
            boolean manualHome=navigation.onForeground(foreground,context.getPackageName(),now);
            if(!manualHome&&!policy.shouldBlock(foreground,essential.contains(foreground),launchable.contains(foreground),homes.contains(foreground))){hide("허용 앱 또는 필수 기능 / 확인 불가");return;}
            if(panel==null||!foreground.equals(shown)||!allowed.equals(shownAllowed)){
                hide("집중 화면 갱신");show(foreground,allowed);
            }
            state(manualHome||homes.contains(foreground)?"집중 홈 표시 중":"집중 안내 표시 중");
            updateScheduleHeader();
            if(remaining!=null){long seconds=Math.max(0,(end-now+999)/1000);
                remaining.setText("남은 시간: "+seconds/60+"분 "+seconds%60+"초");}
        }catch(RuntimeException e){reset("오버레이 오류 · "+e.getClass().getSimpleName());}
    }
    private void open(Intent intent){
        if(intent==null){Toast.makeText(context,"이 앱을 열 수 없습니다.",Toast.LENGTH_SHORT).show();return;}
        try{
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            reset("허용 앱 이동 중");launchGraceUntil=SystemClock.elapsedRealtime()+1500;
        }catch(RuntimeException e){Toast.makeText(context,"앱 실행 실패. 시스템 설정에서 확인하세요.",Toast.LENGTH_SHORT).show();}
    }
    private Button button(LinearLayout root,String label,View.OnClickListener click){
        Button b=new Button(context);b.setText(label);RoutineUi.styleButton(b,label);RoutineUi.append(root,b,4,4);b.setOnClickListener(click);return b;
    }
    private void updateScheduleHeader(){
        if(scheduleTitle==null)return;
        String title=prefs.getString("active_title","집중 시간"),theme=prefs.getString("active_theme","");
        long finish=prefs.getLong("active_finish",0);
        String subtitle=theme+(finish>0?(theme.isEmpty()?"":" · ")+java.time.Instant.ofEpochSecond(finish).atZone(DeadlineDay.KST).format(java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm"))+" 종료":"");
        if(!title.contentEquals(scheduleTitle.getText()))scheduleTitle.setText(title);
        if(!subtitle.contentEquals(scheduleTheme.getText()))scheduleTheme.setText(subtitle);
        scheduleTheme.setVisibility(subtitle.isEmpty()?View.GONE:View.VISIBLE);
        descriptionButton.setVisibility(prefs.getString("active_description","").isEmpty()?View.GONE:View.VISIBLE);
    }
    private void show(String pkg,Set<String> allowed){
        LinearLayout layout=new LinearLayout(context);layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);int pad=(int)(24*context.getResources().getDisplayMetrics().density);
        layout.setPadding(pad,pad,pad,pad);layout.setBackgroundColor(Color.rgb(23,45,42));layout.setClickable(true);
        TextView note=new TextView(context);note.setText("MYROUTINE  /  현재 집중 일정");
        note.setTextSize(16);note.setTextColor(Color.WHITE);note.setGravity(Gravity.CENTER);layout.addView(note);
        scheduleTitle=new TextView(context);scheduleTitle.setTextSize(25);scheduleTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));scheduleTitle.setTextColor(Color.WHITE);scheduleTitle.setGravity(Gravity.CENTER);scheduleTitle.setMaxLines(2);scheduleTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);RoutineUi.append(layout,scheduleTitle,8,4);
        scheduleTheme=new TextView(context);scheduleTheme.setTextColor(Color.LTGRAY);scheduleTheme.setTextSize(14);scheduleTheme.setGravity(Gravity.CENTER);scheduleTheme.setMaxLines(2);layout.addView(scheduleTheme);
        remaining=new TextView(context);remaining.setTextSize(30);remaining.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));remaining.setTextColor(Color.WHITE);RoutineUi.append(layout,remaining,6,8);remaining.setGravity(Gravity.CENTER);
        button(layout,"‹ MyRoutine 메인 화면",v->open(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        ScrollView scroll=new ScrollView(context);LinearLayout apps=new LinearLayout(context);
        apps.setOrientation(LinearLayout.VERTICAL);scroll.addView(apps);layout.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        descriptionButton=button(apps,"현재 일정 설명 보기 / 전체 복사",v->{long now=SystemClock.elapsedRealtime();if(prefs.getLong("deadline",0)>now&&prefs.getLong("end_at",0)>now)open(new Intent(context,FocusActivity.class).putExtra("show_description",true));});
        updateScheduleHeader();
        PackageManager pm=context.getPackageManager();
        TreeMap<String,Intent> shortcuts=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(String id:allowed){
            if(!launchable.contains(id)||homes.contains(id)||id.equals(context.getPackageName()))continue;
            try{Intent launch=pm.getLaunchIntentForPackage(id);if(launch!=null){
                String label=pm.getApplicationLabel(pm.getApplicationInfo(id,0)).toString();
                shortcuts.put(label+" · "+id,launch);
            }}catch(PackageManager.NameNotFoundException ignored){}
        }
        for(Map.Entry<String,Intent> entry:shortcuts.entrySet()){
            String label=entry.getKey().substring(0,entry.getKey().lastIndexOf(" · "));
            Button shortcut=button(apps,label,v->open(entry.getValue()));try{android.graphics.drawable.Drawable icon=pm.getApplicationIcon(entry.getValue().getComponent().getPackageName());int dim=RoutineUi.dp(context,32);icon.setBounds(0,0,dim,dim);shortcut.setCompoundDrawables(icon,null,null,null);shortcut.setCompoundDrawablePadding(RoutineUi.dp(context,12));shortcut.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);}catch(Exception ignored){}
        }
        if(shortcuts.isEmpty()){
            TextView empty=new TextView(context);empty.setText("선택한 허용 앱이 없습니다.");empty.setTextColor(Color.LTGRAY);apps.addView(empty);
        }
        button(layout,"전화",v->open(new Intent(Intent.ACTION_DIAL)));
        button(layout,"시스템 설정",v->open(new Intent(Settings.ACTION_SETTINGS)));
        WindowManager.LayoutParams params=new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT);
        // Do not use immersive flags or cover keyguard, status bar or system navigation.
        params.gravity=Gravity.CENTER;
        windows.addView(layout,params);panel=layout;shown=pkg;shownAllowed=new HashSet<>(allowed);
    }
    private void hide(String reason){
        View old=panel;panel=null;remaining=null;scheduleTitle=null;scheduleTheme=null;descriptionButton=null;shown="";shownAllowed=Collections.emptySet();
        if(old!=null){
            prefs.edit().putString("overlay_last_release",reason).apply();
            try{windows.removeViewImmediate(old);}catch(RuntimeException ignored){}
        }
        state(reason);
    }
    void reset(String reason){navigation.clear();hide(reason);foreground="";lastEvent=0;lastQuery=0;lastQueryElapsed=0;}
}
