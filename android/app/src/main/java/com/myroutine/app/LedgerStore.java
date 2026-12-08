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
    private LedgerStore(Context c){super(c,"ledger-local.db",null,2);prefs=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, direction TEXT NOT NULL, amount INTEGER NOT NULL, merchant TEXT NOT NULL, category TEXT NOT NULL, source TEXT NOT NULL)");
        db.execSQL("CREATE INDEX entries_at ON entries(at)");
        db.execSQL("CREATE TABLE seen(fingerprint TEXT PRIMARY KEY, recorded_at INTEGER NOT NULL)");
        upgrade(db);
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){if(oldVersion==1&&newVersion==2)upgrade(db);else throw new IllegalStateException("Unknown ledger schema");}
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
    static final String[] CATEGORIES={"식비","카페","의류","교통","주거","통신","OTT·구독","교육","의료·건강","생활용품","문화·여가","선물·교류","저축·이체","수입","기타","미분류"};
    static boolean reviewed(String category,String note){return !"미분류".equals(category)||!note.trim().isEmpty();}
    static final class Rule {
        final long id,amount;final String name,cycle;final int month,day;
        Rule(Cursor c){id=c.getLong(0);name=c.getString(1);amount=c.getLong(2);cycle=c.getString(3);month=c.getInt(4);day=c.getInt(5);}
    }
    synchronized ArrayList<Rule> rules(){
        ArrayList<Rule> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,name,amount,cycle,month,day FROM fixed_rules ORDER BY cycle,month,day,name",null)){while(c.moveToNext())out.add(new Rule(c));}return out;
    }
    synchronized void rule(long id,String name,long amount,String cycle,int month,int day){
        if(name.trim().isEmpty()||name.length()>120||amount<=0||amount>LedgerParser.MAX_AMOUNT||!("monthly".equals(cycle)||"yearly".equals(cycle))||month<1||month>12||day<1||day>31)throw new IllegalArgumentException();
        ContentValues v=new ContentValues();v.put("name",LedgerParser.safeMerchant(name));v.put("amount",amount);v.put("cycle",cycle);v.put("month",month);v.put("day",day);
        if(id==0)getWritableDatabase().insertOrThrow("fixed_rules",null,v);else getWritableDatabase().update("fixed_rules",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void deleteRule(long id){getWritableDatabase().delete("fixed_rules","id=?",new String[]{Long.toString(id)});}
    synchronized long revision(){try(Cursor c=getReadableDatabase().rawQuery("SELECT revision FROM ledger_revision WHERE id=1",null)){c.moveToFirst();return c.getLong(0);}}
    synchronized int pending(){try(Cursor c=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM entries WHERE reviewed=0",null)){c.moveToFirst();return c.getInt(0);}}
    synchronized ArrayList<Row> pendingRows(int limit){
        ArrayList<Row> out=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT id,at,direction,amount,merchant,category,source,note,reviewed,fixed FROM entries WHERE reviewed=0 ORDER BY at,id LIMIT ?",new String[]{Integer.toString(limit)})){while(c.moveToNext())out.add(new Row(c));}return out;
    }
    synchronized long actualFixed(long from,long to){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT COALESCE(SUM(amount),0) FROM entries WHERE direction='출금' AND fixed=1 AND at>=? AND at<?",new String[]{Long.toString(from),Long.toString(to)})){c.moveToFirst();return c.getLong(0);}
    }
    synchronized JSONObject snapshot(String owner)throws JSONException{
        long rev=revision();JSONArray rows=new JSONArray(),fixed=new JSONArray();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,at,direction,amount,merchant,category,source,note,reviewed,fixed FROM entries ORDER BY id",null)){
            while(c.moveToNext()){if(rows.length()>=20000)throw new IllegalStateException("거래 20,000건 한도");Row r=new Row(c);rows.put(new JSONObject().put("id",r.id).put("at",r.at).put("direction",r.direction).put("amount",r.amount).put("merchant",r.merchant).put("category",r.category).put("source",r.source).put("note",r.note).put("reviewed",r.reviewed).put("fixed",r.fixed));}
        }
        for(Rule r:rules()){if(fixed.length()>=1000)throw new IllegalStateException("고정비 한도");fixed.put(new JSONObject().put("id",r.id).put("name",r.name).put("amount",r.amount).put("cycle",r.cycle).put("month",r.month).put("day",r.day));}
        return new JSONObject().put("owner",owner).put("revision",rev).put("rows",rows).put("fixed",fixed);
    }
    static final class Row{
        final long id,at,amount;final String direction,merchant,category,source,note;final boolean reviewed,fixed;
        Row(Cursor c){id=c.getLong(0);at=c.getLong(1);direction=c.getString(2);amount=c.getLong(3);merchant=c.getString(4);category=c.getString(5);source=c.getString(6);note=c.getString(7);reviewed=c.getInt(8)!=0;fixed=c.getInt(9)!=0;}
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
        if(!"입금".equals(direction)&&!"출금".equals(direction)||amount<=0||amount>LedgerParser.MAX_AMOUNT||merchant==null||merchant.trim().isEmpty()||merchant.length()>120||category==null||category.length()>40)throw new IllegalArgumentException("입력 확인");
        ContentValues v=new ContentValues();v.put("at",at);v.put("direction",direction);v.put("amount",amount);v.put("merchant",LedgerParser.safeMerchant(merchant));v.put("category",LedgerParser.safeMerchant(category));v.put("source",source);return v;
    }
    synchronized boolean record(String key,LedgerParser.Entry e)throws Exception{
        if(!prefs.getBoolean("enabled",false))return false;
        SQLiteDatabase db=getWritableDatabase();String hash=fingerprint(key,e);
        db.beginTransaction();
        try{
            ContentValues seen=new ContentValues();seen.put("fingerprint",hash);seen.put("recorded_at",System.currentTimeMillis());
            if(db.insertWithOnConflict("seen",null,seen,SQLiteDatabase.CONFLICT_IGNORE)==-1){db.setTransactionSuccessful();return false;}
            db.insertOrThrow("entries",null,values(e.at,e.direction,e.amount,e.merchant,"미분류","슈퍼SOL"));
            db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
    synchronized void save(long id,long at,String d,long amount,String merchant,String category,String source,String note,boolean fixed){
        if(note==null||note.length()>500||!reviewed(category,note))throw new IllegalArgumentException("미분류 설명 필요");
        SQLiteDatabase db=getWritableDatabase();ContentValues v=values(at,d,amount,merchant,category,source);v.put("note",LedgerParser.safeMerchant(note));v.put("reviewed",1);v.put("fixed",fixed&&"출금".equals(d)?1:0);
        if(id==0)db.insertOrThrow("entries",null,v);else db.update("entries",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void delete(long id){getWritableDatabase().delete("entries","id=?",new String[]{Long.toString(id)});}
    synchronized void clear(){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{db.delete("entries",null,null);db.delete("fixed_rules",null,null);db.delete("seen",null,null);db.setTransactionSuccessful();}finally{db.endTransaction();}
        prefs.edit().remove("dedup_secret").remove("last_recorded").remove("last_status").apply();
    }
    synchronized ArrayList<Row> list(long from,long to,int limit){
        ArrayList<Row> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,at,direction,amount,merchant,category,source,note,reviewed,fixed FROM entries WHERE at>=? AND at<? ORDER BY at DESC,id DESC LIMIT ?",new String[]{Long.toString(from),Long.toString(to),Integer.toString(limit)})){
            while(c.moveToNext())out.add(new Row(c));
        }return out;
    }
    synchronized long[] totals(long from,long to){
        long[] out=new long[3];
        try(Cursor c=getReadableDatabase().rawQuery("SELECT direction,SUM(amount),COUNT(*) FROM entries WHERE at>=? AND at<? GROUP BY direction",new String[]{Long.toString(from),Long.toString(to)})){
            while(c.moveToNext()){out["입금".equals(c.getString(0))?0:1]=c.getLong(1);out[2]+=c.getLong(2);}
        }return out;
    }
}
