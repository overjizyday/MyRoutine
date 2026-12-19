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
import org.json.*;

public class LedgerActivity extends Activity {
    private static final ZoneId KST=LedgerParser.KST;
    private static final DateTimeFormatter WHEN=DateTimeFormatter.ofPattern("MM/dd HH:mm");
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){refreshStatus();refreshIfChanged();main.postDelayed(this,3000);}};
    private YearMonth month=YearMonth.now(KST);
    private LedgerStore store;
    private SharedPreferences prefs;
    private LinearLayout entries;
    private TextView status,heading,summary,reviewStatus,fixedStatus;
    private Button toggle;
    private int limit=100;
    private long lastRecorded=-1;private boolean reviewMode=false,yearMode=false;
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        store=LedgerStore.get(this);prefs=getSharedPreferences(LedgerStore.PREFS,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);setContentView(scroll);RoutineUi.screen(this,scroll,root);
        RoutineUi.label(root,"가계부",26);RoutineUi.button(root,"뒤로").setOnClickListener(v->finish());
        RoutineUi.label(root,"기기에 저장 · 선택형 개인 서버 동기화 · 슈퍼SOL 입출금 및 직접 선택한 앱의 지원되는 결제 승인 알림 자동 기록. 계좌번호와 알림 원문은 저장하지 않습니다. 선택하지 않은 앱 알림은 처리하지 않습니다. 은행 잔액이나 실제 전체 거래내역과 일치하지 않을 수 있습니다.",14);
        status=RoutineUi.label(root,"",15);
        RoutineUi.button(root,"통합 권한 설정 열기").setOnClickListener(v->AppSettingsActivity.openPermissions(this));
        toggle=RoutineUi.button(root,"자동 기록 켜기");toggle.setOnClickListener(v->{
            if(prefs.getBoolean("enabled",false)){prefs.edit().putBoolean("enabled",false).apply();refreshStatus();return;}
            if(!LedgerListener.granted(this)){Toast.makeText(this,"먼저 알림 접근 권한을 허용하세요.",Toast.LENGTH_LONG).show();AppSettingsActivity.openPermissions(this);return;}
            new AlertDialog.Builder(this).setTitle("자동 가계부 기록").setMessage("Android 알림 접근 권한은 다른 앱 알림도 볼 수 있는 권한입니다. MyRoutine은 슈퍼SOL 및 직접 선택한 앱의 지원 알림만 처리하고 기존 알림 이력은 가져오지 않습니다. 자동 기록을 켤까요?").setNegativeButton("취소",null).setPositiveButton("켜기",(d,w)->{prefs.edit().putBoolean("enabled",true).apply();if(!LedgerListener.connected)LedgerListener.requestRebind(LedgerListener.component(this));refreshStatus();}).show();
        });
        Switch sync=new Switch(this);sync.setText("개인 서버 동기화");sync.setChecked(LedgerSync.enabled(this));RoutineUi.append(root,sync,4,4);
        sync.setOnCheckedChangeListener((v,on)->{if(!on){prefs.edit().putBoolean("sync_enabled",false).apply();refreshStatus();return;}new AlertDialog.Builder(this).setTitle("개인 서버 가계부 사본").setMessage("거래·분류·메모·고정비를 기존 인증된 개인 서버에 저장합니다. 계좌번호와 원문은 보내지 않습니다. 끄더라도 기존 서버 사본은 남습니다. 서버와 기기의 거래를 개별적으로 병합합니다.").setNegativeButton("취소",(d,w)->sync.setChecked(false)).setOnCancelListener(d->sync.setChecked(false)).setPositiveButton("동기화 켜기",(d,w)->{if(!LedgerSync.enable(this)){sync.setChecked(false);Toast.makeText(this,"서버 주소 또는 인증 확인 필요",Toast.LENGTH_LONG).show();}else LedgerSync.request(this);refreshStatus();}).show();});
        RoutineUi.button(root,"지금 서버 동기화").setOnClickListener(v->{
            if(!LedgerSync.enabled(this)){Toast.makeText(this,"개인 서버 동기화를 먼저 켜세요.",Toast.LENGTH_SHORT).show();return;}
            if(LedgerSync.needsAuthorization(this))new AlertDialog.Builder(this).setTitle("현재 서버에 다시 연결").setMessage("현재 설정된 인증 서버와 이 기기의 거래를 합칩니다. 기존 거래는 유지됩니다. 이 서버가 본인의 서버인지 확인해주세요.").setNegativeButton("취소",null).setPositiveButton("병합",(d,w)->{if(LedgerSync.enable(this))LedgerSync.force(this);refreshStatus();}).show();
            else{LedgerSync.force(this);refreshStatus();}
        });
        RoutineUi.button(root,"결제 감지 앱 선택").setOnClickListener(v->paymentApps());
        Switch prompt=new Switch(this);prompt.setText("새 미분류 거래 즉시 알림");prompt.setChecked(prefs.getBoolean("payment_prompt",true));RoutineUi.append(root,prompt,4,4);prompt.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("payment_prompt",on).apply());
        RoutineUi.button(root,"가맹점 자동 분류 규칙 초기화").setOnClickListener(v->new AlertDialog.Builder(this).setMessage("기억한 가맹점 분류만 지웁니다. 기존 거래 분류는 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("초기화",(d,w)->store.forgetRules()).show());
        Switch reminder=new Switch(this);reminder.setText("22시 미분류 검토 알림");reminder.setChecked(prefs.getBoolean("review_reminder",true));RoutineUi.append(root,reminder,4,4);prefs.edit().putBoolean("review_reminder",reminder.isChecked()).apply();
        reminder.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("review_reminder",on).apply();LedgerSync.reminder(this);});
        reviewStatus=RoutineUi.label(root,"",16);
        RoutineUi.button(root,"하루 마감 · 미검토 거래 분류").setOnClickListener(v->{reviewMode=true;limit=100;render();});
        RoutineUi.button(root,"전체 거래 보기").setOnClickListener(v->{reviewMode=false;limit=100;render();});
        RoutineUi.button(root,"직접 거래 추가").setOnClickListener(v->edit(null));
        RoutineUi.button(root,"공동 지출 추가").setOnClickListener(v->splitEdit(null));
        RoutineUi.button(root,"고정비 관리").setOnClickListener(v->fixedDialog());
        fixedStatus=RoutineUi.label(RoutineUi.card(root),"",16);
        RoutineUi.button(root,"월별 / 연도별 전환").setOnClickListener(v->{yearMode=!yearMode;reviewMode=false;limit=100;render();});
        heading=RoutineUi.label(root,"",22);
        LinearLayout nav=new LinearLayout(this);nav.setOrientation(LinearLayout.HORIZONTAL);root.addView(nav);
        for(String x:new String[]{"이전 달","이번 달","다음 달"}){Button b=new Button(this);b.setText(x);RoutineUi.styleButton(b,x);RoutineUi.rowButton(nav,b);b.setOnClickListener(v->{month=x.equals("이전 달")?month.minusMonths(yearMode?12:1):x.equals("다음 달")?month.plusMonths(yearMode?12:1):YearMonth.now(KST);reviewMode=false;limit=100;render();});}
        summary=RoutineUi.label(RoutineUi.card(root),"",18);
        entries=new LinearLayout(this);entries.setOrientation(LinearLayout.VERTICAL);root.addView(entries);
        RoutineUi.button(root,"전체 가계부 삭제").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("전체 가계부 삭제").setMessage("이 기기의 거래, 고정비 및 중복 확인 기록을 모두 삭제합니다. 동기화가 켜져 있으면 이 기기의 기존 거래 삭제가 서버에 반영됩니다. 아직 받지 않은 서버 전용 기록은 남을 수 있습니다. 자동 기록은 꺼집니다. 복구할 수 없습니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{prefs.edit().putBoolean("enabled",false).apply();store.clear();LedgerSync.request(this);render();refreshStatus();}).show());
        reviewMode=getIntent().getBooleanExtra("review",false);render();refreshStatus();LedgerSync.request(this);openPayment(getIntent());
    }
    private static String won(long x){return String.format(Locale.KOREA,"%,d원",x);}
    private long from(){return (yearMode?month.withMonth(1):month).atDay(1).atStartOfDay(KST).toInstant().toEpochMilli();}
    private long to(){return (yearMode?month.withMonth(1).plusYears(1):month.plusMonths(1)).atDay(1).atStartOfDay(KST).toInstant().toEpochMilli();}
    private void refreshStatus(){
        if(status==null)return;
        boolean on=prefs.getBoolean("enabled",false),allowed=LedgerListener.granted(this);
        toggle.setText(on?"자동 기록 끄기":"자동 기록 켜기");
        status.setText("알림 접근: "+(allowed?"허용":"미허용")+" · 자동 기록: "+(on?"켜짐":"꺼짐")+"\n"+(on&&allowed?(LedgerListener.connected?"알림 감시 연결됨":"알림 감시 연결 대기"):"자동 기록 대기")+"\n"+prefs.getString("last_status","아직 자동 기록 없음")+"\n서버: "+(LedgerSync.enabled(this)?prefs.getString("sync_status","대기"):"동기화 꺼짐"));
    }
    private void refreshIfChanged(){long v=store.revision();if(v!=lastRecorded){lastRecorded=v;render();}}
    private void render(){
        if(entries==null)return;
        heading.setText(reviewMode?"미검토 거래 전체":month.getYear()+"년"+(yearMode?"":" "+month.getMonthValue()+"월"));
        int pending=store.pending();reviewStatus.setText(pending==0?"미검토 거래 없음 · 마감 완료":"미검토 "+pending+"건 · 마감 필요");
        long annual=0,planned=0;for(LedgerStore.Rule r:store.rules()){annual+=r.amount*("monthly".equals(r.cycle)?12:1);if("monthly".equals(r.cycle)||r.month==month.getMonthValue())planned+=r.amount;}
        fixedStatus.setText("예정 고정비 "+won(yearMode?annual:planned)+"\n월평균 약 "+won(Math.round(annual/12.0))+" · 연 환산 "+won(annual)+"\n실제 고정비 출금 "+won(store.actualFixed(from(),to()))+"\n현재 등록된 비용 기준 · 예정과 실제는 별도");
        if(pending==0)getSystemService(NotificationManager.class).cancel(98);
        long[] totals=store.totals(from(),to());
        LedgerStore.Personal personal=store.personal(from(),to());StringBuilder people=new StringBuilder();
        for(Map.Entry<String,long[]> person:personal.people.entrySet())people.append("\n").append(person.getKey()).append(" · 받을 ").append(won(person.getValue()[0])).append(" / 보낼 ").append(won(person.getValue()[1]));
        summary.setText("입금  "+won(totals[0])+"\n실제 출금  "+won(totals[1])+"\n개인 소비  "+won(personal.expense)+"\n받을 정산금  "+won(personal.receivable)+" · 보낼 "+won(personal.payable)+people+"\n순입출금  "+won(totals[0]-totals[1])+"\n"+totals[2]+"건 · 계좌 잔액 아님");
        entries.removeAllViews();
        ArrayList<LedgerStore.Row> rows=reviewMode?store.pendingRows(limit):store.list(from(),to(),limit);
        if(rows.isEmpty())RoutineUi.label(entries,reviewMode?"모든 거래를 검토했습니다.":"선택 기간 거래 기록이 없습니다.",15);
        for(LedgerStore.Row r:rows){
            LinearLayout card=RoutineUi.card(entries);
            RoutineUi.label(card,r.direction+"  "+won(r.amount),19);
            RoutineUi.label(card,r.merchant,17);
            RoutineUi.label(card,Instant.ofEpochMilli(r.at).atZone(KST).format(WHEN)+" · "+r.category+(r.reviewed?"":" · 미검토")+(r.fixed?" · 고정비":"")+" · "+r.source,13);
            if(!r.note.isEmpty())RoutineUi.label(card,r.note,14);
            if(r.settlement!=null){JSONArray shares=r.settlement.optJSONArray("shares");RoutineUi.label(card,"전체 "+won(r.settlement.optLong("total"))+" · 내 부담 "+won(shares.optJSONObject(0).optLong("share")),16);RoutineUi.button(card,"정산 현황 / 완료").setOnClickListener(v->settlementStatus(r));}
            else if("출금".equals(r.direction))RoutineUi.button(card,"공동 정산").setOnClickListener(v->splitEdit(r));
            RoutineUi.button(card,"수정 / 삭제").setOnClickListener(v->edit(r));
        }
        if((reviewMode?pending:totals[2])>limit)RoutineUi.button(entries,"더 보기").setOnClickListener(v->{limit+=100;render();});
    }
    private EditText field(LinearLayout root,String hint,String value,int type){
        EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setHint(hint);e.setText(value);RoutineUi.field(e);RoutineUi.append(root,e,4,4);return e;
    }
    private void edit(LedgerStore.Row row){
        if(row!=null&&(store.find(row.id)==null||!row.uid.equals(store.find(row.id).uid))){render();return;}
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int pad=RoutineUi.dp(this,16);root.setPadding(pad,pad,pad,pad);scroll.addView(root);
        Spinner direction=new Spinner(this);direction.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"출금","입금"}));direction.setSelection(row!=null&&row.direction.equals("입금")?1:0);RoutineUi.append(root,direction,4,4);
        EditText amount=field(root,"금액(원)",row==null?"":Long.toString(row.amount),InputType.TYPE_CLASS_NUMBER);
        EditText merchant=field(root,"거래처 / 내용",row==null?"":row.merchant,InputType.TYPE_CLASS_TEXT);
        ArrayList<String> cats=new ArrayList<>(Arrays.asList(LedgerStore.CATEGORIES));if(row!=null&&!cats.contains(row.category))cats.add(row.category);
        Spinner category=new Spinner(this);category.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,cats));category.setSelection(cats.indexOf(row==null?"미분류":row.category));RoutineUi.append(root,category,4,4);
        CheckBox remember=new CheckBox(this);remember.setText("이 가맹점의 다음 거래도 같은 분류로 자동 처리");RoutineUi.append(root,remember,4,4);
        EditText note=field(root,"설명 (미분류 선택 시 필수)",row==null?"":row.note,InputType.TYPE_CLASS_TEXT);
        CheckBox fixed=new CheckBox(this);fixed.setText("실제 고정비 출금");fixed.setChecked(row!=null&&row.fixed);RoutineUi.append(root,fixed,4,4);
        DateTimeFormatter format=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT);
        EditText date=field(root,"YYYY-MM-DD HH:mm",format.format(row==null?LocalDateTime.now(KST):Instant.ofEpochMilli(row.at).atZone(KST).toLocalDateTime()),InputType.TYPE_CLASS_TEXT);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(row==null?"거래 추가":"거래 수정").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장",null);
        if(row!=null)builder.setNeutralButton("삭제",(d,w)->new AlertDialog.Builder(this).setMessage("이 거래를 삭제할까요?").setNegativeButton("취소",null).setPositiveButton("삭제",(a,b)->{LedgerStore.Row active=store.find(row.id);if(active==null||!active.uid.equals(row.uid)){render();return;}store.delete(row.id);LedgerSync.request(this);render();}).show());
        AlertDialog dialog=builder.create();dialog.setOnShowListener(x->{dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                if(row!=null&&(store.find(row.id)==null||!row.uid.equals(store.find(row.id).uid)||row.modified!=store.find(row.id).modified))throw new IllegalArgumentException("거래가 동기화로 변경됨");
                long at=LocalDateTime.parse(date.getText().toString().trim(),format).atZone(KST).toInstant().toEpochMilli();
                store.save(row==null?0:row.id,at,direction.getSelectedItem().toString(),Long.parseLong(amount.getText().toString()),merchant.getText().toString().trim(),category.getSelectedItem().toString(),row==null?"직접 입력":row.source,note.getText().toString().trim(),fixed.isChecked());
                if(remember.isChecked())store.rememberRule(merchant.getText().toString().trim(),category.getSelectedItem().toString());
                LedgerSync.request(this);
                month=YearMonth.from(Instant.ofEpochMilli(at).atZone(KST));dialog.dismiss();render();
            }catch(RuntimeException e){Toast.makeText(this,"금액, 날짜, 분류 및 미분류 설명을 확인하세요.",Toast.LENGTH_LONG).show();}
        });});dialog.show();
    }
    private void openPayment(Intent intent){long id=intent.getLongExtra("ledger_id",0);if(id>0){intent.removeExtra("ledger_id");LedgerStore.Row r=store.find(id);if(r!=null&&r.uid.equals(intent.getStringExtra("ledger_uid"))&&!r.reviewed)main.post(()->edit(r));}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);openPayment(intent);}
    private void paymentApps(){
        android.content.pm.PackageManager pm=getPackageManager();
        TreeMap<String,String> apps=new TreeMap<>();
        for(android.content.pm.ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)){
            String pkg=info.activityInfo.packageName;if(pkg.equals(getPackageName())||pkg.equals(LedgerParser.SOURCE))continue;
            apps.put(info.loadLabel(pm).toString()+" ("+pkg+")",pkg);
        }
        String[] labels=apps.keySet().toArray(new String[0]);String[] packages=apps.values().toArray(new String[0]);
        Set<String> selected=new HashSet<>(prefs.getStringSet("payment_packages",Collections.emptySet()));boolean[] checks=new boolean[labels.length];
        for(int i=0;i<labels.length;i++)checks[i]=selected.contains(packages[i]);
        new AlertDialog.Builder(this).setTitle("결제 감지 앱 · 직접 선택").setMultiChoiceItems(labels,checks,(d,i,on)->{if(on)selected.add(packages[i]);else selected.remove(packages[i]);})
            .setNegativeButton("취소",null).setPositiveButton("저장",(d,w)->prefs.edit().putStringSet("payment_packages",selected).apply()).show();
    }
    private void splitEdit(LedgerStore.Row row){
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,16);root.setPadding(p,p,p,p);scroll.addView(root);
        JSONObject previous=row==null?null:row.settlement;JSONArray previousShares=previous==null?null:previous.optJSONArray("shares");
        StringBuilder namesText=new StringBuilder(),amountsText=new StringBuilder();String payerName="나";
        if(previousShares!=null){for(int i=0;i<previousShares.length();i++){JSONObject item=previousShares.optJSONObject(i);if(i>0){if(i>1)namesText.append(", ");namesText.append(item.optString("name"));amountsText.append(", ");}amountsText.append(item.optLong("share"));}payerName=previousShares.optJSONObject(previous.optInt("payer")).optString("name");}
        final String oldPayer=payerName;
        EditText title=field(root,"지출 이름",row==null?"":row.merchant,InputType.TYPE_CLASS_TEXT);title.setEnabled(row==null);
        EditText total=field(root,"전체 금액(원)",row==null?"":Long.toString(previous==null?row.amount:previous.optLong("total")),InputType.TYPE_CLASS_NUMBER);total.setEnabled(row==null||row.amount==0);
        RoutineUi.label(root,"참여자 이름을 쉼표로 구분하세요. 나는 자동 포함됩니다.",14);
        EditText names=field(root,"예: 친구A, 친구B",namesText.toString(),InputType.TYPE_CLASS_TEXT);
        EditText payer=field(root,"결제자 이름 (나 또는 참여자 이름)",oldPayer,InputType.TYPE_CLASS_TEXT);payer.setEnabled(row==null);
        Spinner mode=new Spinner(this);mode.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"균등 분할","금액 직접 지정","비율 분할"}));mode.setSelection(previous==null?0:1);RoutineUi.append(root,mode,4,4);
        RoutineUi.label(root,"직접 금액 또는 비율: 나부터 입력 (예: 1,2,1). 균등 분할은 비워도 됩니다.",14);
        EditText weights=field(root,"내 몫, 참여자1, 참여자2",amountsText.toString(),InputType.TYPE_CLASS_TEXT);
        ArrayList<String> cats=new ArrayList<>(Arrays.asList(LedgerStore.CATEGORIES));Spinner category=new Spinner(this);category.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,cats));category.setSelection(cats.indexOf("기타"));if(row==null)RoutineUi.append(root,category,4,4);
        DateTimeFormatter format=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT);
        EditText date=field(root,"YYYY-MM-DD HH:mm",format.format(row==null?LocalDateTime.now(KST):Instant.ofEpochMilli(row.at).atZone(KST).toLocalDateTime()),InputType.TYPE_CLASS_TEXT);date.setEnabled(row==null);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("공동 지출 · 정산").setView(scroll).setNegativeButton("취소",null).setPositiveButton("저장",null).create();
        dialog.setOnShowListener(v->{dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            try{
                long whole=Long.parseLong(total.getText().toString().trim());
                LinkedHashSet<String> participants=new LinkedHashSet<>();participants.add("나");
                for(String item:names.getText().toString().split(",",-1)){String n=LedgerParser.safeMerchant(item);if(n.isEmpty()||n.length()>50||!participants.add(n))throw new IllegalArgumentException("참여자 이름은 중복 없이 입력하세요");}
                ArrayList<String> people=new ArrayList<>(participants);int who=people.indexOf(LedgerParser.safeMerchant(payer.getText().toString()));if(who<0)throw new IllegalArgumentException("결제자 이름 확인");
                String type=new String[]{"equal","amount","ratio"}[mode.getSelectedItemPosition()];long[] values=new long[people.size()];
                if(!"equal".equals(type)){String[] input=weights.getText().toString().split(",",-1);if(input.length!=values.length)throw new IllegalArgumentException("각 참여자의 금액 또는 비율 입력");for(int i=0;i<input.length;i++)values[i]=Long.parseLong(input[i].trim());}
                long[] shares=LedgerSplit.split(whole,type,values);JSONArray parts=new JSONArray();
                for(int i=0;i<people.size();i++){
                    boolean paid=i==who||shares[i]==0;
                    if(previousShares!=null&&previous.optLong("total")==whole&&oldPayer.equals(people.get(who)))for(int j=0;j<previousShares.length();j++){JSONObject old=previousShares.getJSONObject(j);if(old.optString("name").equals(people.get(i))&&old.optLong("share")==shares[i]&&old.optBoolean("settled"))paid=true;}
                    parts.put(new JSONObject().put("name",people.get(i)).put("share",shares[i]).put("settled",paid));
                }
                JSONObject split=new JSONObject().put("total",whole).put("payer",who).put("mode",type).put("shares",parts);
                long at=LocalDateTime.parse(date.getText().toString().trim(),format).atZone(KST).toInstant().toEpochMilli();String cat=category.getSelectedItem().toString();if("미분류".equals(cat))cat="기타";
                if(row!=null){LedgerStore.Row active=store.find(row.id);if(active==null||!active.uid.equals(row.uid)||active.modified!=row.modified)throw new IllegalArgumentException("거래가 변경되었습니다. 다시 열어주세요.");}
                store.saveSettlement(row==null?0:row.id,at,title.getText().toString().trim(),cat,split);month=YearMonth.from(Instant.ofEpochMilli(at).atZone(KST));LedgerSync.request(this);dialog.dismiss();render();
            }catch(Exception ex){Toast.makeText(this,ex instanceof IllegalArgumentException&&ex.getMessage()!=null?ex.getMessage():"금액, 참여자, 날짜 확인",Toast.LENGTH_LONG).show();}
        });});dialog.show();
    }
    private void settlementStatus(LedgerStore.Row row){
        JSONObject split=row.settlement;JSONArray shares=split.optJSONArray("shares");int payer=split.optInt("payer");
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,16);root.setPadding(p,p,p,p);scroll.addView(root);
        RoutineUi.label(root,"전체 "+won(split.optLong("total"))+" · 결제자 "+shares.optJSONObject(payer).optString("name"),16);
        for(int i=0;i<shares.length();i++){JSONObject r=shares.optJSONObject(i);final int index=i;CheckBox checked=new CheckBox(this);checked.setText(r.optString("name")+" · "+won(r.optLong("share"))+(i==payer?" · 결제자":""));checked.setChecked(r.optBoolean("settled"));checked.setEnabled(payer==0?i!=0:i==0);RoutineUi.append(root,checked,4,4);checked.setOnCheckedChangeListener((v,paid)->{try{LedgerStore.Row active=store.find(row.id);if(active==null||!active.uid.equals(row.uid)||active.settlement==null)throw new JSONException("거래 변경");store.settled(row.id,index,paid);LedgerSync.request(this);render();}catch(JSONException ex){Toast.makeText(this,"정산 저장 실패",Toast.LENGTH_SHORT).show();}});}
        RoutineUi.label(root,"정산 완료 표시는 송금 기록을 만들지 않습니다. 실제 정산 입출금은 정산 카테고리로 기록하세요.",13);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("정산 현황").setView(scroll).setNegativeButton("닫기",null).setPositiveButton("분할 수정",(d,w)->splitEdit(store.find(row.id))).setNeutralButton("정산 해제",(d,w)->new AlertDialog.Builder(this).setMessage(row.amount==0?"결제하지 않은 이 공동 지출 기록을 삭제합니다.":"정산 정보만 제거하고 실제 거래는 유지합니다.").setNegativeButton("취소",null).setPositiveButton("해제",(a,b)->{store.removeSettlement(row.id);LedgerSync.request(this);render();}).show()).create();dialog.show();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void fixedDialog(){
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);scroll.addView(root);int p=RoutineUi.dp(this,16);root.setPadding(p,p,p,p);
        RoutineUi.label(root,"예정 반복 비용 · 실제 출금을 자동 생성하지 않습니다. 월말에 없는 날짜는 그 달 말일로 해석합니다.",14);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("고정비 관리").setView(scroll).setNegativeButton("닫기",null).create();
        RoutineUi.button(root,"고정비 추가").setOnClickListener(v->{dialog.dismiss();editRule(null);});
        for(LedgerStore.Rule r:store.rules()){RoutineUi.button(root,r.name+" · "+won(r.amount)+" · "+("monthly".equals(r.cycle)?"매월 "+r.day+"일":"매년 "+r.month+"월 "+r.day+"일")).setOnClickListener(v->{dialog.dismiss();editRule(r);});}
        dialog.show();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void editRule(LedgerStore.Rule r){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);int p=RoutineUi.dp(this,16);root.setPadding(p,p,p,p);
        EditText name=field(root,"이름 (예: OTT)",r==null?"":r.name,InputType.TYPE_CLASS_TEXT),amount=field(root,"금액(원)",r==null?"":Long.toString(r.amount),InputType.TYPE_CLASS_NUMBER);
        Spinner cycle=new Spinner(this);cycle.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"매월","매년"}));cycle.setSelection(r!=null&&"yearly".equals(r.cycle)?1:0);RoutineUi.append(root,cycle,4,4);
        EditText monthField=field(root,"결제 월 (연간만)",r==null?"1":Integer.toString(r.month),InputType.TYPE_CLASS_NUMBER),day=field(root,"결제일 (1~31)",r==null?"1":Integer.toString(r.day),InputType.TYPE_CLASS_NUMBER);
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("예정 고정비").setView(root).setNegativeButton("취소",null).setPositiveButton("저장",null);
        if(r!=null)b.setNeutralButton("삭제",(d,w)->new AlertDialog.Builder(this).setMessage("이 고정비 설정을 삭제할까요? 실제 거래는 유지됩니다.").setNegativeButton("취소",null).setPositiveButton("삭제",(a,z)->{store.deleteRule(r.id);LedgerSync.request(this);render();}).show());
        AlertDialog d=b.create();d.setOnShowListener(v->{d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x->{try{store.rule(r==null?0:r.id,name.getText().toString().trim(),Long.parseLong(amount.getText().toString()),cycle.getSelectedItemPosition()==0?"monthly":"yearly",cycle.getSelectedItemPosition()==0?1:Integer.parseInt(monthField.getText().toString()),Integer.parseInt(day.getText().toString()));LedgerSync.request(this);d.dismiss();render();}catch(RuntimeException e){Toast.makeText(this,"이름, 금액, 결제일 확인",Toast.LENGTH_LONG).show();}});});d.show();
    }
    @Override protected void onResume(){super.onResume();refreshStatus();render();main.removeCallbacks(tick);main.post(tick);}
    @Override protected void onPause(){main.removeCallbacks(tick);super.onPause();}
}
