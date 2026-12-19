package com.myroutine.app;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import android.util.Base64;
import java.util.*;
import org.json.*;

final class LedgerStore extends SQLiteOpenHelper {
    static final String PREFS="ledger_local";
    private static LedgerStore instance;
    static synchronized LedgerStore get(Context c){if(instance==null)instance=new LedgerStore(c.getApplicationContext());return instance;}
    private final SharedPreferences prefs;
    private LedgerStore(Context c){super(c,"ledger-local.db",null,3);prefs=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, direction TEXT NOT NULL, amount INTEGER NOT NULL, merchant TEXT NOT NULL, category TEXT NOT NULL, source TEXT NOT NULL)");
        db.execSQL("CREATE INDEX entries_at ON entries(at)");
        db.execSQL("CREATE TABLE seen(fingerprint TEXT PRIMARY KEY, recorded_at INTEGER NOT NULL)");
        upgrade(db);upgradeSync(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){if(oldVersion==1)upgrade(db);if(oldVersion<3)upgradeSync(db);}
    private void upgrade(SQLiteDatabase db){
        db.execSQL("ALTER TABLE entries ADD COLUMN note TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE entries ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE entries ADD COLUMN fixed INTEGER NOT NULL DEFAULT 0");
        db.execSQL("UPDATE entries SET reviewed=1 WHERE category<>'미분류' AND trim(category)<>''");
        db.execSQL("CREATE TABLE fixed_rules(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,amount INTEGER NOT NULL,cycle TEXT NOT NULL,month INTEGER NOT NULL,day INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE ledger_revision(id INTEGER PRIMARY KEY CHECK(id=1),revision INTEGER NOT NULL)");
        db.execSQL("INSERT INTO ledger_revision VALUES(1,1)");
        for(String table:new String[]{"entries","fixed_rules"})for(String event:new String[]{"INSERT","UPDATE","DELETE"})db.execSQL("CREATE TRIGGER "+table+"_"+event+" AFTER "+event+" ON "+table+" BEGIN UPDATE ledger_revision SET revision=revision+1 WHERE id=1; END");
    }
    synchronized String owner(){
        String id=prefs.getString("sync_owner","");
        if(id.isEmpty()){id=UUID.randomUUID().toString();if(!prefs.edit().putString("sync_owner",id).commit())throw new IllegalStateException("owner");}
        return id;
    }
    private void upgradeSync(SQLiteDatabase db){
        long rev=0;try(Cursor c=db.rawQuery("SELECT revision FROM ledger_revision WHERE id=1",null)){if(c.moveToFirst())rev=c.getLong(0);}
        for(String table:new String[]{"entries","fixed_rules"}){
            db.execSQL("ALTER TABLE "+table+" ADD COLUMN uid TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE "+table+" ADD COLUMN modified INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE "+table+" ADD COLUMN legacy_rev INTEGER NOT NULL DEFAULT 0");
            db.execSQL("UPDATE "+table+" SET uid=?||id,legacy_rev=?",new Object[]{owner()+("entries".equals(table)?":r:":":f:"),rev});
            db.execSQL("CREATE UNIQUE INDEX "+table+"_uid ON "+table+"(uid)");
        }
        db.execSQL("ALTER TABLE entries ADD COLUMN settlement TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE TABLE ledger_deleted(kind TEXT NOT NULL,uid TEXT NOT NULL,modified INTEGER NOT NULL,PRIMARY KEY(kind,uid))");
        db.execSQL("CREATE TABLE merchant_rules(merchant TEXT PRIMARY KEY,category TEXT NOT NULL)");
        for(String event:new String[]{"INSERT","UPDATE","DELETE"})db.execSQL("CREATE TRIGGER ledger_deleted_"+event+" AFTER "+event+" ON ledger_deleted BEGIN UPDATE ledger_revision SET revision=revision+1 WHERE id=1; END");
    }
    private static final String ROWS="id,at,direction,amount,merchant,category,source,note,reviewed,fixed,uid,modified,legacy_rev,settlement";
    private static final String RULES="id,name,amount,cycle,month,day,uid,modified,legacy_rev";
    private long stamp(SQLiteDatabase db){
        try(Cursor c=db.rawQuery("SELECT MAX(m) FROM (SELECT MAX(modified) m FROM entries UNION ALL SELECT MAX(modified) FROM fixed_rules UNION ALL SELECT MAX(modified) FROM ledger_deleted)",null)){
            c.moveToFirst();return Math.min(4102444800000L,Math.max(System.currentTimeMillis(),c.getLong(0)+1));
        }
    }
    private void touch(SQLiteDatabase db,ContentValues v,long id){if(id==0)v.put("uid",UUID.randomUUID().toString());v.put("modified",stamp(db));}
    private void remove(SQLiteDatabase db,String table,String kind,long id){
        try(Cursor c=db.rawQuery("SELECT uid FROM "+table+" WHERE id=?",new String[]{Long.toString(id)})){
            if(!c.moveToFirst())return;ContentValues d=new ContentValues();d.put("kind",kind);d.put("uid",c.getString(0));d.put("modified",stamp(db));db.insertWithOnConflict("ledger_deleted",null,d,SQLiteDatabase.CONFLICT_REPLACE);
        }
        db.delete(table,"id=?",new String[]{Long.toString(id)});
    }
    private void remove(String table,String kind,long id){SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{remove(db,table,kind,id);db.setTransactionSuccessful();}finally{db.endTransaction();}}
    static final String[] CATEGORIES={"식비","카페","의류","교통","주거","통신","OTT·구독","교육","의료·건강","생활용품","문화·여가","선물·교류","저축·이체","수입","기타","정산","미분류"};
    static boolean reviewed(String category,String note){return !"미분류".equals(category)||!note.trim().isEmpty();}
    static final class Rule {
        final long id,amount,modified,legacyRev;final String name,cycle,uid;final int month,day;
        Rule(Cursor c){id=c.getLong(0);name=c.getString(1);amount=c.getLong(2);cycle=c.getString(3);month=c.getInt(4);day=c.getInt(5);uid=c.getString(6);modified=c.getLong(7);legacyRev=c.getLong(8);}
    }
    synchronized ArrayList<Rule> rules(){
        ArrayList<Rule> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT "+RULES+" FROM fixed_rules ORDER BY cycle,month,day,name",null)){while(c.moveToNext())out.add(new Rule(c));}return out;
    }
    synchronized void rule(long id,String name,long amount,String cycle,int month,int day){
        if(name.trim().isEmpty()||name.length()>120||amount<=0||amount>LedgerParser.MAX_AMOUNT||!("monthly".equals(cycle)||"yearly".equals(cycle))||month<1||month>12||day<1||day>31)throw new IllegalArgumentException();
        ContentValues v=new ContentValues();v.put("name",LedgerParser.safeMerchant(name));v.put("amount",amount);v.put("cycle",cycle);v.put("month",month);v.put("day",day);
        touch(getWritableDatabase(),v,id);if(id==0)getWritableDatabase().insertOrThrow("fixed_rules",null,v);else getWritableDatabase().update("fixed_rules",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void deleteRule(long id){remove("fixed_rules","fixed",id);}
    synchronized long revision(){try(Cursor c=getReadableDatabase().rawQuery("SELECT revision FROM ledger_revision WHERE id=1",null)){c.moveToFirst();return c.getLong(0);}}
    synchronized int pending(){try(Cursor c=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM entries WHERE reviewed=0",null)){c.moveToFirst();return c.getInt(0);}}
    synchronized ArrayList<Row> pendingRows(int limit){
        ArrayList<Row> out=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT "+ROWS+" FROM entries WHERE reviewed=0 ORDER BY at,id LIMIT ?",new String[]{Integer.toString(limit)})){while(c.moveToNext())out.add(new Row(c));}return out;
    }
    synchronized long actualFixed(long from,long to){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT COALESCE(SUM(amount),0) FROM entries WHERE direction='출금' AND fixed=1 AND at>=? AND at<?",new String[]{Long.toString(from),Long.toString(to)})){c.moveToFirst();return c.getLong(0);}
    }
    synchronized JSONObject snapshot(String owner)throws JSONException{
        long rev=revision();JSONArray rows=new JSONArray(),fixed=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT "+ROWS+" FROM entries ORDER BY id",null)){
            while(c.moveToNext()){if(rows.length()>=20000)throw new IllegalStateException("거래 20,000건 한도");Row r=new Row(c);rows.put(new JSONObject().put("id",r.id).put("at",r.at).put("direction",r.direction).put("amount",r.amount).put("merchant",r.merchant).put("category",r.category).put("source",r.source).put("note",r.note).put("reviewed",r.reviewed).put("fixed",r.fixed).put("uid",r.uid).put("modified",r.modified).put("legacy_rev",r.legacyRev).put("settlement",r.settlement==null?JSONObject.NULL:r.settlement));}
        }
        for(Rule r:rules()){if(fixed.length()>=1000)throw new IllegalStateException("고정비 한도");fixed.put(new JSONObject().put("id",r.id).put("name",r.name).put("amount",r.amount).put("cycle",r.cycle).put("month",r.month).put("day",r.day).put("uid",r.uid).put("modified",r.modified).put("legacy_rev",r.legacyRev));}
        JSONArray deleted=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT kind,uid,modified FROM ledger_deleted",null)){while(c.moveToNext())deleted.put(new JSONObject().put("kind",c.getString(0)).put("uid",c.getString(1)).put("modified",c.getLong(2)));}
        return new JSONObject().put("protocol",2).put("owner",owner).put("revision",rev).put("rows",rows).put("fixed",fixed).put("deleted",deleted);
    }
    static final class Row{
        final long id,at,amount,modified,legacyRev;final String direction,merchant,category,source,note,uid;final JSONObject settlement;final boolean reviewed,fixed;
        Row(Cursor c){id=c.getLong(0);at=c.getLong(1);direction=c.getString(2);amount=c.getLong(3);merchant=c.getString(4);category=c.getString(5);source=c.getString(6);note=c.getString(7);reviewed=c.getInt(8)!=0;fixed=c.getInt(9)!=0;uid=c.getString(10);modified=c.getLong(11);legacyRev=c.getLong(12);JSONObject temp=null;try{String raw=c.getString(13);if(!raw.isEmpty())temp=new JSONObject(raw);}catch(JSONException e){throw new IllegalStateException(e);}settlement=temp;}
    }
    private String fingerprint(String notificationKey,LedgerParser.Entry e)throws Exception{
        String secret=prefs.getString("dedup_secret","");
        if(secret.isEmpty()){
            byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);secret=Base64.encodeToString(bytes,Base64.NO_WRAP);
            if(!prefs.edit().putString("dedup_secret",secret).commit())throw new IllegalStateException("dedup");
        }
        Mac h=Mac.getInstance("HmacSHA256");h.init(new SecretKeySpec(Base64.decode(secret,Base64.NO_WRAP),"HmacSHA256"));
        String data=notificationKey+"\n"+e.direction+"\n"+e.amount+"\n"+e.at+"\n"+e.merchant;
        return Base64.encodeToString(h.doFinal(data.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
    }
    private static ContentValues values(long at,String direction,long amount,String merchant,String category,String source){
        if(!"입금".equals(direction)&&!"출금".equals(direction)||amount<0||amount>LedgerParser.MAX_AMOUNT||merchant==null||merchant.trim().isEmpty()||merchant.length()>120||category==null||category.length()>40)throw new IllegalArgumentException("입력 확인");
        ContentValues v=new ContentValues();v.put("at",at);v.put("direction",direction);v.put("amount",amount);v.put("merchant",LedgerParser.safeMerchant(merchant));v.put("category",LedgerParser.safeMerchant(category));v.put("source",source);return v;
    }
    synchronized long record(String key,LedgerParser.Entry e,String source)throws Exception{
        if(!prefs.getBoolean("enabled",false))return 0;
        SQLiteDatabase db=getWritableDatabase();String hash=fingerprint(key,e);
        db.beginTransaction();
        try{
            ContentValues seen=new ContentValues();seen.put("fingerprint",hash);seen.put("recorded_at",System.currentTimeMillis());
            if(db.insertWithOnConflict("seen",null,seen,SQLiteDatabase.CONFLICT_IGNORE)==-1){db.setTransactionSuccessful();return 0;}
            String category="미분류";
            try(Cursor c=db.rawQuery("SELECT category FROM merchant_rules WHERE merchant=?",new String[]{e.merchant})){if(c.moveToFirst())category=c.getString(0);}
            ContentValues v=values(e.at,e.direction,e.amount,e.merchant,category,source);v.put("reviewed",!"미분류".equals(category)?1:0);touch(db,v,0);
            long id=db.insertOrThrow("entries",null,v);db.setTransactionSuccessful();return id;
        }finally{db.endTransaction();}
    }
    synchronized void save(long id,long at,String d,long amount,String merchant,String category,String source,String note,boolean fixed){
        if(amount<=0&&(id==0||find(id)==null||find(id).settlement==null)||note==null||note.length()>500||!reviewed(category,note))throw new IllegalArgumentException("미분류 설명 필요");
        SQLiteDatabase db=getWritableDatabase();ContentValues v=values(at,d,amount,merchant,category,source);v.put("note",LedgerParser.safeMerchant(note));v.put("reviewed",1);v.put("fixed",fixed&&"출금".equals(d)?1:0);
        Row current=id==0?null:find(id);if(current!=null&&current.settlement!=null&&(!current.direction.equals(d)||current.amount!=amount))throw new IllegalArgumentException("공동 정산 금액은 정산에서 수정");touch(db,v,id);if(id==0)db.insertOrThrow("entries",null,v);else db.update("entries",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void delete(long id){remove("entries","rows",id);}
    synchronized void clear(){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{for(Row r:list(0,Long.MAX_VALUE,20000))remove(db,"entries","rows",r.id);for(Rule r:rules())remove(db,"fixed_rules","fixed",r.id);db.delete("seen",null,null);db.delete("merchant_rules",null,null);db.setTransactionSuccessful();}finally{db.endTransaction();}
        prefs.edit().remove("dedup_secret").remove("last_recorded").remove("last_status").apply();
    }
    synchronized ArrayList<Row> list(long from,long to,int limit){
        ArrayList<Row> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT "+ROWS+" FROM entries WHERE at>=? AND at<? ORDER BY at DESC,id DESC LIMIT ?",new String[]{Long.toString(from),Long.toString(to),Integer.toString(limit)})){
            while(c.moveToNext())out.add(new Row(c));
        }return out;
    }
    synchronized long[] totals(long from,long to){
        long[] out=new long[3];
        try(Cursor c=getReadableDatabase().rawQuery("SELECT direction,SUM(amount),COUNT(*) FROM entries WHERE at>=? AND at<? GROUP BY direction",new String[]{Long.toString(from),Long.toString(to)})){
            while(c.moveToNext()){out["입금".equals(c.getString(0))?0:1]=c.getLong(1);out[2]+=c.getLong(2);}
        }return out;
    }

    synchronized Row find(long id){try(Cursor c=getReadableDatabase().rawQuery("SELECT "+ROWS+" FROM entries WHERE id=?",new String[]{Long.toString(id)})){return c.moveToFirst()?new Row(c):null;}}
    synchronized void rememberRule(String merchant,String category){
        if("미분류".equals(category))return;ContentValues v=new ContentValues();v.put("merchant",LedgerParser.safeMerchant(merchant));v.put("category",category);getWritableDatabase().insertWithOnConflict("merchant_rules",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }
    synchronized void forgetRules(){getWritableDatabase().delete("merchant_rules",null,null);}
    synchronized void saveSettlement(long id,long at,String merchant,String category,JSONObject split)throws JSONException{
        long total=split.getLong("total");int payer=split.getInt("payer");
        SQLiteDatabase db=getWritableDatabase();Row old=id==0?null:find(id);
        if(id!=0&&(old==null||!"출금".equals(old.direction)||old.amount!=(payer==0?total:0)))throw new IllegalArgumentException("결제액과 정산금 불일치");
        ContentValues v=id==0?values(at,"출금",payer==0?total:0,merchant,category,"공동 정산"):new ContentValues();
        if(id==0)v.put("reviewed",1);
        v.put("settlement",split.toString());touch(db,v,id);
        if(id==0)db.insertOrThrow("entries",null,v);else db.update("entries",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void settled(long id,int index,boolean paid)throws JSONException{
        Row r=find(id);if(r==null||r.settlement==null)return;
        r.settlement.getJSONArray("shares").getJSONObject(index).put("settled",paid);saveSettlement(id,r.at,r.merchant,r.category,r.settlement);
    }
    synchronized void removeSettlement(long id){
        Row r=find(id);if(r==null)return;if(r.amount==0){delete(id);return;}
        SQLiteDatabase db=getWritableDatabase();ContentValues v=new ContentValues();v.put("settlement","");touch(db,v,id);db.update("entries",v,"id=?",new String[]{Long.toString(id)});
    }
    static class Personal {long expense,receivable,payable;final Map<String,long[]> people=new TreeMap<>();}
    synchronized Personal personal(long from,long to){
        Personal t=new Personal();for(Row r:list(from,to,20000)){
            if(!"출금".equals(r.direction))continue;if(r.settlement==null){if(!"정산".equals(r.category))t.expense+=r.amount;continue;}
            JSONArray shares=r.settlement.optJSONArray("shares");int payer=r.settlement.optInt("payer");JSONObject me=shares.optJSONObject(0);t.expense+=me.optLong("share");
            if(payer==0){for(int i=1;i<shares.length();i++){JSONObject other=shares.optJSONObject(i);if(!other.optBoolean("settled")){long amt=other.optLong("share");t.receivable+=amt;t.people.computeIfAbsent(other.optString("name"),k->new long[2])[0]+=amt;}}}
            else if(!me.optBoolean("settled")){long amt=me.optLong("share");t.payable+=amt;t.people.computeIfAbsent(shares.optJSONObject(payer).optString("name"),k->new long[2])[1]+=amt;}
        }return t;
    }
    private static boolean same(JSONObject a,JSONObject b,String[] keys){if(a==null)return false;for(String key:keys)if(!String.valueOf(a.opt(key)).equals(String.valueOf(b.opt(key))))return false;return true;}
    synchronized boolean applyMerged(JSONObject result,long sentRev)throws JSONException{
        if(result.optInt("protocol")!=2||!result.optBoolean("ok")||result.optLong("revision",-1)!=sentRev)throw new JSONException("protocol");
        long rev=revision();if(rev!=sentRev)return false;
        JSONObject current=snapshot(owner());SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            for(String kind:new String[]{"rows","fixed","deleted"}){
                JSONArray remote=result.getJSONArray(kind),local=current.getJSONArray(kind);Map<String,JSONObject> old=new HashMap<>();
                String table=kind.equals("rows")?"entries":kind.equals("fixed")?"fixed_rules":"ledger_deleted";
                String[] keys=kind.equals("rows")?new String[]{"uid","modified","legacy_rev","at","direction","amount","merchant","category","source","note","reviewed","fixed","settlement"}:kind.equals("fixed")?new String[]{"uid","modified","legacy_rev","name","amount","cycle","month","day"}:new String[]{"kind","uid","modified"};
                boolean tomb=kind.equals("deleted");
                for(int i=0;i<local.length();i++){JSONObject r=local.getJSONObject(i);old.put((tomb?r.getString("kind")+":":"")+r.getString("uid"),r);}
                Set<String> received=new HashSet<>();
                for(int i=0;i<remote.length();i++){
                    JSONObject r=remote.getJSONObject(i);String uid=r.getString("uid"),key=(tomb?r.getString("kind")+":":"")+uid;
                    if(!received.add(key))throw new JSONException("duplicate uid");
                    JSONObject prev=old.remove(key);if(same(prev,r,keys))continue;
                    ContentValues v=new ContentValues();for(String k:keys){Object x=r.get(k);if(k.equals("settlement"))v.put(k,x==JSONObject.NULL?"":x.toString());else if(x instanceof Boolean)v.put(k,(Boolean)x?1:0);else if(x instanceof Number)v.put(k,((Number)x).longValue());else v.put(k,r.getString(k));}
                    if(prev==null)db.insertOrThrow(table,null,v);else db.update(table,v,tomb?"kind=? AND uid=?":"uid=?",tomb?new String[]{r.getString("kind"),uid}:new String[]{uid});
                }
                for(JSONObject r:old.values())db.delete(table,tomb?"kind=? AND uid=?":"uid=?",tomb?new String[]{r.getString("kind"),r.getString("uid")}:new String[]{r.getString("uid")});
            }
            db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
}
