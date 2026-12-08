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

final class LedgerStore extends SQLiteOpenHelper {
    static final String PREFS="ledger_local";
    private static LedgerStore instance;
    static synchronized LedgerStore get(Context c){if(instance==null)instance=new LedgerStore(c.getApplicationContext());return instance;}
    private final SharedPreferences prefs;
    private LedgerStore(Context c){super(c,"ledger-local.db",null,1);prefs=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, direction TEXT NOT NULL, amount INTEGER NOT NULL, merchant TEXT NOT NULL, category TEXT NOT NULL, source TEXT NOT NULL)");
        db.execSQL("CREATE INDEX entries_at ON entries(at)");
        db.execSQL("CREATE TABLE seen(fingerprint TEXT PRIMARY KEY, recorded_at INTEGER NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){throw new IllegalStateException("Unknown ledger schema");}
    static final class Row{
        final long id,at,amount;final String direction,merchant,category,source;
        Row(Cursor c){id=c.getLong(0);at=c.getLong(1);direction=c.getString(2);amount=c.getLong(3);merchant=c.getString(4);category=c.getString(5);source=c.getString(6);}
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
    synchronized void save(long id,long at,String d,long amount,String merchant,String category,String source){
        SQLiteDatabase db=getWritableDatabase();ContentValues v=values(at,d,amount,merchant,category,source);
        if(id==0)db.insertOrThrow("entries",null,v);else db.update("entries",v,"id=?",new String[]{Long.toString(id)});
    }
    synchronized void delete(long id){getWritableDatabase().delete("entries","id=?",new String[]{Long.toString(id)});}
    synchronized void clear(){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{db.delete("entries",null,null);db.delete("seen",null,null);db.setTransactionSuccessful();}finally{db.endTransaction();}
        prefs.edit().remove("dedup_secret").remove("last_recorded").remove("last_status").apply();
    }
    synchronized ArrayList<Row> list(long from,long to,int limit){
        ArrayList<Row> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,at,direction,amount,merchant,category,source FROM entries WHERE at>=? AND at<? ORDER BY at DESC,id DESC LIMIT ?",new String[]{Long.toString(from),Long.toString(to),Integer.toString(limit)})){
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
