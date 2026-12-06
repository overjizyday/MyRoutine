package com.myroutine.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/** Only removes local evidence after authenticated server acknowledgement of the exact bytes. */
final class EvidenceUpload {
    static String sha(byte[] value){
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(value);
            StringBuilder out=new StringBuilder(64);
            for(byte b:digest)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            return out.toString();
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static String filename(SharedPreferences prefs,String key){
        String identity=prefs.getString("address","")+"\n"+prefs.getString("token","")+"\n"+key;
        return "evidence-"+sha(identity.getBytes(StandardCharsets.UTF_8))+".jpg";
    }
    static void upload(Context context,String base,String token,String key,File file)throws Exception{
        if(!file.isFile()||file.length()<4||file.length()>12L*1024*1024)throw new IOException("사진 파일 또는 12MB 제한 확인");
        byte[] bytes=Files.readAllBytes(file.toPath());
        String digest=sha(bytes);
        JSONObject response=Api.request(context,base,token,"/api/completion/photo",new JSONObject()
            .put("key",key).put("jpeg",Base64.encodeToString(bytes,Base64.NO_WRAP)).put("sha256",digest));
        if(!response.optBoolean("stored")||!key.equals(response.optString("key"))||!digest.equals(response.optString("sha256")))
            throw new IOException("서버 저장 확인 실패");
    }
}
