package com.myroutine.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Insets;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.*;
import java.io.*;
import java.time.ZoneId;
import java.text.DateFormat;
import java.util.Date;

public class WakeActivity extends Activity {
    private SharedPreferences prefs;
    private int hour,minute;
    private Button clock,pick,save,preview,defaultTone;
    private CheckBox[] days=new CheckBox[7];
    private CheckBox once;
    private SeekBar volume;
    private TextView state,fileLabel,volumeLabel;
    private boolean importing;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable update=new Runnable(){public void run(){render();main.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle bundle){
        super.onCreate(bundle);prefs=WakeAlarm.prefs(this);WakeSoundService.channel(this);
        hour=prefs.getInt("hour",7);minute=prefs.getInt("minute",0);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);
        if(Build.VERSION.SDK_INT>=35){
            scroll.setOnApplyWindowInsetsListener((v,insets)->{
                Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
            });scroll.requestApplyInsets();
        }
        label(root,"기상 알람 · v0.7",26);
        button(root,"뒤로").setOnClickListener(v->finish());
        label(root,"본폰에서 독립적으로 작동하는 알람 1개입니다. 기기 현지 시간 기준으로 예약합니다. 서버와 Tailscale은 필요하지 않습니다.",16);
        state=label(root,"",17);
        clock=button(root,"");showClock();
        clock.setOnClickListener(v->new TimePickerDialog(this,(d,h,m)->{hour=h;minute=m;showClock();},hour,minute,true).show());
        once=new CheckBox(this);once.setText("한 번만 울리기");root.addView(once);
        String[] names={"월","화","수","목","금","토","일"};
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);root.addView(row);
        int mask=prefs.getInt("days",31);
        for(int i=0;i<7;i++){
            days[i]=new CheckBox(this);days[i].setText(names[i]);days[i].setChecked((mask&(1<<i))!=0);
            row.addView(days[i],new LinearLayout.LayoutParams(0,-2,1));
        }
        once.setChecked(mask==0);once.setOnCheckedChangeListener((v,checked)->{for(CheckBox day:days)day.setEnabled(!checked);});
        for(CheckBox day:days)day.setEnabled(!once.isChecked());
        label(root,"알람 음악",20);fileLabel=label(root,"",16);
        pick=button(root,"음악 파일 선택 (최대 50MB)");
        pick.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
            try{startActivityForResult(i,80);}catch(ActivityNotFoundException e){message("파일 선택 앱이 없습니다.");}
        });
        defaultTone=button(root,"기본 알람음 사용");
        defaultTone.setOnClickListener(v->{prefs.edit().putBoolean("custom_audio",false).remove("audio_name").apply();render();});
        volumeLabel=label(root,"",16);volume=new SeekBar(this);volume.setMax(60);volume.setProgress(prefs.getInt("volume",40)-10);root.addView(volume);
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean user){volumeLabel.setText("앱 재생 음량: "+(p+10)+"% (기기 알람 음량 기준)");}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        volumeLabel.setText("앱 재생 음량: "+(volume.getProgress()+10)+"% (기기 알람 음량 기준)");
        preview=button(root,"15초 미리듣기");preview.setOnClickListener(v->{
            if(importing)return;if(!WakeAlarm.notifications(this)){requestNotifications();return;}
            prefs.edit().putInt("volume",volume.getProgress()+10).commit();
            try{startForegroundService(new Intent(this,WakeSoundService.class).setAction("PREVIEW"));}catch(RuntimeException e){message("미리듣기 실패");}
        });
        button(root,"재생 종료").setOnClickListener(v->{
            stopService(new Intent(this,WakeSoundService.class));prefs.edit().putString("play_status","사용자 종료").apply();render();
        });
        button(root,"정확한 알람 권한 설정").setOnClickListener(v->{
            if(Build.VERSION.SDK_INT>=31&&!WakeAlarm.exact(this)){
                try{startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));}
                catch(ActivityNotFoundException e){message("시스템 설정에서 알람 및 리마인더 권한을 확인하세요.");}
            }else message("정확한 알람 권한 허용됨");
        });
        button(root,"알림 권한 설정").setOnClickListener(v->requestNotifications());
        save=button(root,"알람 저장 및 예약");save.setOnClickListener(v->schedule());
        button(root,"예약 끄기 및 재생 종료").setOnClickListener(v->{
            WakeAlarm.disable(this);stopService(new Intent(this,WakeSoundService.class));prefs.edit().putString("play_status","사용자 종료").apply();render();
        });
        label(root,"알람은 최대 5분 재생됩니다. 알람 볼륨을 적절히 설정하고 미리듣기로 확인하세요. 무음·방해금지·통화·권한·기기 정책에 따라 재생되지 않을 수 있습니다. 실제 기상용으로 사용하기 전 기본 시계 알람도 함께 설정하세요.",15);
        render();
    }
    private TextView label(LinearLayout root,String text,int size){TextView t=new TextView(this);t.setText(text);t.setTextSize(size);root.addView(t);return t;}
    private Button button(LinearLayout root,String text){Button b=new Button(this);b.setText(text);root.addView(b);return b;}
    private void showClock(){clock.setText(String.format(java.util.Locale.ROOT,"알람 시간: %02d:%02d",hour,minute));}
    private void message(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void requestNotifications(){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},81);
        }else{
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        }
    }
    private void schedule(){
        if(importing)return;
        if(!WakeAlarm.exact(this)){message("정확한 알람 권한을 먼저 허용하세요.");return;}
        if(!WakeAlarm.notifications(this)){requestNotifications();return;}
        int mask=0;for(int i=0;i<7;i++)if(days[i].isChecked())mask|=1<<i;
        if(once.isChecked())mask=0;else if(mask==0){message("반복 요일을 하나 이상 선택하세요.");return;}
        long next=WakeTime.next(System.currentTimeMillis(),hour,minute,mask,ZoneId.systemDefault());
        if(!prefs.edit().putInt("hour",hour).putInt("minute",minute).putInt("days",mask)
                .putInt("volume",volume.getProgress()+10).putLong("once_at",mask==0?next:0).putBoolean("enabled",true).commit()){
            message("설정 저장 실패");return;
        }
        message(WakeAlarm.schedule(this)?"알람 예약 완료":"예약 실패 · 상태를 확인하세요.");render();
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req!=80||result!=RESULT_OK||data==null||data.getData()==null||importing)return;
        Uri uri=data.getData();importing=true;render();
        new Thread(()->{
            String name="선택한 음악",error=null;
            File temp=new File(getFilesDir(),"wake_audio.tmp"),dest=new File(getFilesDir(),"wake_audio");
            try{
                try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);
                }
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                    if(in==null)throw new IOException("파일 열기 실패");
                    byte[] b=new byte[8192];int n;long total=0;
                    while((n=in.read(b))!=-1){
                        total+=n;if(total>50L*1024*1024)throw new IOException("50MB 초과");out.write(b,0,n);
                    }
                    if(total==0)throw new IOException("빈 파일");
                }
                // Rename in the same private directory so a failed import keeps the previous file.
                if(!temp.renameTo(dest))throw new IOException("파일 저장 실패");
                if(!prefs.edit().putBoolean("custom_audio",true).putString("audio_name",name).commit())throw new IOException("설정 저장 실패");
            }catch(Exception e){error=e.getMessage();temp.delete();}
            String failure=error;
            runOnUiThread(()->{importing=false;if(!isDestroyed()){render();message(failure==null?"음악 저장 완료":"음악 저장 실패: "+failure);}});
        },"wake-import").start();
    }
    private void render(){
        boolean enabled=prefs.getBoolean("enabled",false);long next=prefs.getLong("next",0);
        state.setText("정확한 알람: "+(WakeAlarm.exact(this)?"허용":"미허용")+"\n알림: "+(WakeAlarm.notifications(this)?"허용":"미허용")
            +"\n예약: "+(enabled?prefs.getString("schedule_status","확인 필요"):"꺼짐")
            +(enabled&&WakeAlarm.exact(this)&&next>System.currentTimeMillis()?"\n다음 알람: "+DateFormat.getDateTimeInstance().format(new Date(next)):"")
            +"\n재생 상태: "+prefs.getString("play_status","대기"));
        fileLabel.setText(importing?"음악 파일 저장 중…":prefs.getBoolean("custom_audio",false)?prefs.getString("audio_name","선택한 음악"):"기본 알람음");
        pick.setEnabled(!importing);save.setEnabled(!importing);preview.setEnabled(!importing);defaultTone.setEnabled(!importing);
    }
    @Override protected void onResume(){super.onResume();main.removeCallbacks(update);main.post(update);}
    @Override protected void onPause(){main.removeCallbacks(update);super.onPause();}
}
