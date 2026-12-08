package com.myroutine.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class LedgerActivity extends Activity {
    private static final ZoneId KST=LedgerParser.KST;
    private static final DateTimeFormatter WHEN=DateTimeFormatter.ofPattern("MM/dd HH:mm");
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){refreshStatus();refreshIfChanged();main.postDelayed(this,3000);}};
    private YearMonth month=YearMonth.now(KST);
    private LedgerStore store;
    private SharedPreferences prefs;
    private LinearLayout entries;
    private TextView status,heading,summary;
    private Button toggle;
    private int limit=100;
    private long lastRecorded=-1;
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        store=LedgerStore.get(this);prefs=getSharedPreferences(LedgerStore.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        RoutineUi.label(root,"가계부",26);RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());
        RoutineUi.label(root,"이 기기에만 저장 · 신한 슈퍼SOL의 입금/출금 알림만 선택적으로 자동 기록. 계좌번호, 알림 원문 및 다른 앱 알림은 저장하지 않습니다. 은행 잔액이나 실제 전체 거래내역과 일치하지 않을 수 있습니다.",14);
        status=RoutineUi.label(root,"",15);
        RoutineUi.button(root,"알림 접근 권한 설정").setOnClickListener(v->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        toggle=RoutineUi.button(root,"자동 기록 켜기");toggle.setOnClickListener(v->{
            if(prefs.getBoolean("enabled",false)){prefs.edit().putBoolean("enabled",false).apply();refreshStatus();return;}
            if(!LedgerListener.granted(this)){Toast.makeText(this,"먼저 알림 접근 권한을 허용하세요.",Toast.LENGTH_LONG).show();return;}
            new AlertDialog.Builder(this).setTitle("자동 가계부 기록").setMessage("Android 알림 접근 권한은 다른 앱 알림도 볼 수 있는 권한입니다. MyRoutine은 슈퍼SOL 입출금 알림만 처리하고 기존 알림 이력은 가져오지 않습니다. 자동 기록을 켤까요?").setNegativeButton("취소",null).setPositiveButton("켜기",(d,w)->{prefs.edit().putBoolean("enabled",true).apply();if(!LedgerListener.connected)LedgerListener.requestRebind(LedgerListener.component(this));refreshStatus();}).show();
        });
        RoutineUi.button(root,"직접 거래 추가").setOnClickListener(v->edit(null));
        heading=RoutineUi.label(root,"",22);
        LinearLayout nav=new LinearLayout(this);nav.setOrientation(LinearLayout.HORIZONTAL);root.addView(nav);
        for(String x:new String[]{"이전 달","이번 달","다음 달"}){Button b=new Button(this);b.setText(x);RoutineUi.styleButton(b,x);RoutineUi.rowButton(nav,b);b.setOnClickListener(v->{month=x.equals("이전 달")?month.minusMonths(1):x.equals("다음 달")?month.plusMonths(1):YearMonth.now(KST);limit=100;render();});}
        summary=RoutineUi.label(RoutineUi.card(root),"",18);
        entries=new LinearLayout(this);entries.setOrientation(LinearLayout.VERTICAL);root.addView(entries);
        RoutineUi.button(root,"전체 가계부 삭제").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("전체 가계부 삭제").setMessage("이 기기의 거래와 중복 확인 기록을 모두 삭제합니다. 자동 기록도 꺼집니다. 복구할 수 없습니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{prefs.edit().putBoolean("enabled",false).apply();store.clear();render();refreshStatus();}).show());
        render();refreshStatus();
    }
    private static String won(long x){return String.format(Locale.KOREA,"%,d원",x);}
    private long from(){return month.atDay(1).atStartOfDay(KST).toInstant().toEpochMilli();}
    private long to(){return month.plusMonths(1).atDay(1).atStartOfDay(KST).toInstant().toEpochMilli();}
    private void refreshStatus(){
        if(status==null)return;
        boolean on=prefs.getBoolean("enabled",false),allowed=LedgerListener.granted(this);
        toggle.setText(on?"자동 기록 끄기":"자동 기록 켜기");
        status.setText("알림 접근: "+(allowed?"허용":"미허용")+" · 자동 기록: "+(on?"켜짐":"꺼짐")+"\n"+(on&&allowed?(LedgerListener.connected?"알림 감시 연결됨":"알림 감시 연결 대기"):"자동 기록 대기")+"\n"+prefs.getString("last_status","아직 자동 기록 없음"));
    }
    private void refreshIfChanged(){long v=prefs.getLong("last_recorded",0);if(v!=lastRecorded){lastRecorded=v;render();}}
    private void render(){
        if(entries==null)return;
        heading.setText(month.getYear()+"년 "+month.getMonthValue()+"월");
        long[] totals=store.totals(from(),to());
        summary.setText("입금  "+won(totals[0])+"\n출금  "+won(totals[1])+"\n순입출금  "+won(totals[0]-totals[1])+"\n"+totals[2]+"건 · 계좌 잔액 아님");
        entries.removeAllViews();
        ArrayList<LedgerStore.Row> rows=store.list(from(),to(),limit);
        if(rows.isEmpty())RoutineUi.label(entries,"이 달의 거래 기록이 없습니다.",15);
        for(LedgerStore.Row r:rows){
            LinearLayout card=RoutineUi.card(entries);
            RoutineUi.label(card,r.direction+"  "+won(r.amount),19);
            RoutineUi.label(card,r.merchant,17);
            RoutineUi.label(card,Instant.ofEpochMilli(r.at).atZone(KST).format(WHEN)+" · "+r.category+" · "+r.source,13);
            RoutineUi.button(card,"수정 / 삭제").setOnClickListener(v->edit(r));
        }
        if(totals[2]>limit)RoutineUi.button(entries,"더 보기").setOnClickListener(v->{limit+=100;render();});
    }
    private EditText field(LinearLayout root,String hint,String value,int type){
        EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setHint(hint);e.setText(value);RoutineUi.field(e);RoutineUi.append(root,e,4,4);return e;
    }
    private void edit(LedgerStore.Row row){
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=RoutineUi.dp(this,16);root.setPadding(pad,pad,pad,pad);scroll.addView(root);
        Spinner direction=new Spinner(this);direction.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"출금","입금"}));direction.setSelection(row!=null&&row.direction.equals("입금")?1:0);RoutineUi.append(root,direction,4,4);
        EditText amount=field(root,"금액(원)",row==null?"":Long.toString(row.amount),InputType.TYPE_CLASS_NUMBER);
        EditText merchant=field(root,"거래처 / 내용",row==null?"":row.merchant,InputType.TYPE_CLASS_TEXT);
        EditText category=field(root,"분류 (예: 식비)",row==null?"미분류":row.category,InputType.TYPE_CLASS_TEXT);
        DateTimeFormatter format=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT);
        EditText date=field(root,"YYYY-MM-DD HH:mm",format.format(row==null?LocalDateTime.now(KST):Instant.ofEpochMilli(row.at).atZone(KST).toLocalDateTime()),InputType.TYPE_CLASS_TEXT);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(row==null?"거래 추가":"거래 수정").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장",null);
        if(row!=null)builder.setNeutralButton("삭제",(d,w)->new AlertDialog.Builder(this).setMessage("이 거래를 삭제할까요?").setNegativeButton("취소",null).setPositiveButton("삭제",(a,b)->{store.delete(row.id);render();}).show());
        AlertDialog dialog=builder.create();dialog.setOnShowListener(x->{dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                long at=LocalDateTime.parse(date.getText().toString().trim(),format).atZone(KST).toInstant().toEpochMilli();
                store.save(row==null?0:row.id,at,direction.getSelectedItem().toString(),Long.parseLong(amount.getText().toString()),merchant.getText().toString().trim(),category.getText().toString().trim(),row==null?"직접 입력":row.source);
                month=YearMonth.from(Instant.ofEpochMilli(at).atZone(KST));dialog.dismiss();render();
            }catch(RuntimeException e){Toast.makeText(this,"금액, 내용, 날짜 및 분류를 확인하세요.",Toast.LENGTH_LONG).show();}
        });});dialog.show();
    }
    @Override protected void onResume(){super.onResume();refreshStatus();render();main.removeCallbacks(tick);main.post(tick);}
    @Override protected void onPause(){main.removeCallbacks(tick);super.onPause();}
}
