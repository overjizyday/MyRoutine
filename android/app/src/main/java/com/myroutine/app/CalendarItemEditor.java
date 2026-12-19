package com.myroutine.app;

import android.app.*;
import android.content.SharedPreferences;
import android.widget.*;
import android.text.InputFilter;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;

final class CalendarItemEditor {
    private static final DateTimeFormatter DT=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    static boolean supports(JSONObject x){
        String s=x.optString("source");
        return s.equals("block")||s.equals("class")||s.equals("plan")&&x.has("plan_day");
    }
    static void open(Activity a, ExecutorService worker, SharedPreferences prefs,String branch,JSONObject row,Runnable refresh){
        String base=prefs.getString("address",""),token=prefs.getString("token","");
        JSONObject req=new JSONObject();
        try{req.put("branch",branch).put("source",row.getString("source")).put("id",row.getString("id"));
            if(row.has("plan_day"))req.put("plan_day",row.getString("plan_day"));
        }catch(Exception e){toast(a,e.getMessage());return;}
        ProgressDialog progress=ProgressDialog.show(a,"","일정 불러오는 중…",true,false);
        worker.execute(()->{
            JSONObject result=null;String error="";
            try{result=Api.request(a,base,token,"/api/calendar/item",req);}catch(Exception e){error=e.getMessage();}
            JSONObject out=result;String err=error;
            a.runOnUiThread(()->{if(a.isFinishing()||a.isDestroyed())return;progress.dismiss();
                if(out==null){toast(a,"일정 조회 실패: "+err);return;}
                show(a,worker,prefs,base,token,req,out,refresh);
            });
        });
    }
    private static EditText field(Activity a,LinearLayout form,String label,String value,int max,boolean multiline){
        RoutineUi.label(form,label,14);EditText e=new EditText(a);e.setSingleLine(!multiline);
        if(multiline){e.setMinLines(3);e.setMaxLines(6);}
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});e.setText(value);RoutineUi.field(e);form.addView(e);return e;
    }
    private static String value(EditText e){return e.getText().toString();}
    private static String dateTime(long seconds){return Instant.ofEpochSecond(seconds).atZone(KST).format(DT);}
    private static long epoch(String s){return LocalDateTime.parse(s.trim().length()==16?s.trim()+":00":s.trim(),DT).atZone(KST).toEpochSecond();}
    private static String minutes(int v){return String.format(java.util.Locale.ROOT,"%02d:%02d",v/60,v%60);}
    private static int parseMinutes(String s){String[] p=s.trim().split(":");if(p.length!=2)throw new IllegalArgumentException("시간은 HH:mm 형식입니다.");int h=Integer.parseInt(p[0]),m=Integer.parseInt(p[1]);if(h<0||h>47||m<0||m>59)throw new IllegalArgumentException("시간 확인");return h*60+m;}
    private static void show(Activity a,ExecutorService worker,SharedPreferences prefs,String base,String token,JSONObject req,JSONObject result,Runnable refresh){
        JSONObject old=result.optJSONObject("item");if(old==null){toast(a,"일정 없음");return;}
        String source=req.optString("source");boolean block=source.equals("block"),cls=source.equals("class");
        boolean all=block?old.optBoolean("all_day"):"all_day".equals(old.optString("kind"));
        LinearLayout form=new LinearLayout(a);form.setOrientation(LinearLayout.VERTICAL);int pad=RoutineUi.dp(a,16);form.setPadding(pad,pad,pad,pad);
        RoutineUi.label(form,(req.optString("branch").equals("main")?"Main 원본":"가져온 일정 세트 원본")+" · 반복 일정은 전체 회차에 적용",14);
        EditText title=field(a,form,"제목",old.optString("title"),100,false);
        EditText theme=field(a,form,"테마",old.optString("theme"),40,false);
        EditText first=null,last=null,start=null,end=null;
        if(block){
            long at=old.optLong("start_at"),duration=old.optLong("duration");
            if(all){first=field(a,form,"시작 날짜 (YYYY-MM-DD)",Instant.ofEpochSecond(at).atZone(KST).toLocalDate().toString(),10,false);
                last=field(a,form,"종료 날짜 (포함)",Instant.ofEpochSecond(at+duration-86400).atZone(KST).toLocalDate().toString(),10,false);
            }else{start=field(a,form,"시작 (YYYY-MM-DD HH:mm:ss)",dateTime(at),19,false);end=field(a,form,"종료 (YYYY-MM-DD HH:mm:ss)",dateTime(at+duration),19,false);}
        }else{
            if(cls){first=field(a,form,"첫 날짜 (YYYY-MM-DD)",old.optString("first_date"),10,false);last=field(a,form,"마지막 날짜 (YYYY-MM-DD)",old.optString("last_date"),10,false);}
            else RoutineUi.label(form,"계획 날짜: "+req.optString("plan_day")+" · 수정 후 하루 계획 재확정 필요",14);
            if(!all||cls){start=field(a,form,"시작 시각 (HH:mm)",minutes(old.optInt(cls?"start_min":"start")),5,false);end=field(a,form,cls?"종료 시각 (HH:mm)":"종료 시각 (다음 날은 24:00 이상)",minutes(old.optInt(cls?"end_min":"end")),5,false);}
        }
        final Spinner group=new Spinner(a);boolean canLink=block||(!cls&&"normal".equals(old.optString("kind")));
        if(canLink){RoutineUi.label(form,"하위 체크리스트",14);RoutineUi.spinner(group);form.addView(group);RoutineLinkPicker.bind(group,result.optJSONArray("routine_groups"),old.optString("routine_group",""));}
        EditText note=field(a,form,cls?"수업 메모":"설명",old.optString(cls?"memo":"description"),cls?1000:20000,true);
        ScrollView scroll=new ScrollView(a);scroll.addView(form);
        final EditText f=first,l=last,s=start,e=end;
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("일정 수정 / 삭제").setView(scroll).setNegativeButton("닫기",null).setNeutralButton("삭제",null).setPositiveButton("저장",null).create();
        dialog.setOnShowListener(v->{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
                try{
                    JSONObject changes=new JSONObject().put("title",value(title)).put("theme",value(theme)).put(cls?"memo":"description",value(note));
                    if(canLink)changes.put("routine_group",RoutineLinkPicker.value(group));
                    if(block){
                        long at,until;
                        if(all){at=LocalDate.parse(value(f).trim()).atStartOfDay(KST).toEpochSecond();until=LocalDate.parse(value(l).trim()).plusDays(1).atStartOfDay(KST).toEpochSecond();}
                        else{at=epoch(value(s));until=epoch(value(e));}
                        changes.put("start_at",at).put("duration",Math.toIntExact(until-at));
                    }else{
                        if(cls)changes.put("first_date",value(f).trim()).put("last_date",value(l).trim());
                        if(s!=null)changes.put(cls?"start_min":"start",parseMinutes(value(s))).put(cls?"end_min":"end",parseMinutes(value(e)));
                    }
                    send(a,worker,prefs,base,token,req,result,"save",changes,dialog,refresh);
                }catch(Exception ex){toast(a,"입력 확인: "+ex.getMessage());}
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(w->new AlertDialog.Builder(a).setTitle("이 일정 삭제").setMessage(old.optString("title")+"\n이 원본 일정만 삭제합니다. 반복 일정은 모든 회차가 삭제되며 완료 기록은 유지됩니다.").setNegativeButton("아니오",null).setPositiveButton("삭제",(d,k)->send(a,worker,prefs,base,token,req,result,"delete",null,dialog,refresh)).show());
        });
        dialog.show();
    }
    private static void send(Activity a,ExecutorService worker,SharedPreferences prefs,String base,String token,JSONObject req,JSONObject result,String action,JSONObject changes,AlertDialog dialog,Runnable refresh){
        if(!base.equals(prefs.getString("address",""))||!token.equals(prefs.getString("token",""))){toast(a,"서버 설정이 변경되었습니다. 다시 열어 주세요.");dialog.dismiss();return;}
        final JSONObject payload;
        try{payload=new JSONObject(req.toString()).put("action",action).put("revision",result.getString("revision"));if(changes!=null)payload.put("changes",changes);}
        catch(Exception ex){toast(a,ex.getMessage());return;}
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        dialog.setCancelable(false);dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        worker.execute(()->{String error=null;try{Api.request(a,base,token,"/api/calendar/item",payload);}catch(Exception ex){error=ex.getMessage()==null?"요청 결과 미확인":ex.getMessage();}
            String err=error;a.runOnUiThread(()->{if(a.isFinishing()||a.isDestroyed())return;
                if(err==null){dialog.dismiss();toast(a,action.equals("delete")?"삭제 완료":"저장 완료");refresh.run();}
                else{dialog.setCancelable(true);dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);toast(a,"처리 실패: "+err);}
            });
        });
    }
    private static void toast(Activity a,String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
}
