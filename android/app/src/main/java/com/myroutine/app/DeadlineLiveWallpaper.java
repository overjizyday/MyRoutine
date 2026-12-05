package com.myroutine.app;

import android.service.wallpaper.WallpaperService;
import android.graphics.*;
import android.os.*;
import android.view.SurfaceHolder;
import org.json.JSONObject;

public class DeadlineLiveWallpaper extends WallpaperService {
    private static volatile int visibleEngines;
    static boolean visible(){return visibleEngines>0;}
    @Override public Engine onCreateEngine(){return new DisplayEngine();}
    private final class DisplayEngine extends Engine {
        private final Handler main=new Handler(Looper.getMainLooper());
        private boolean visible,ready;
        private String signature="";
        private final Runnable refresh=this::draw;
        @Override public void onVisibilityChanged(boolean value){
            if(visible!=value){visible=value;visibleEngines+=value?1:-1;}
            main.removeCallbacks(refresh);
            if(visible){signature="";draw();}
        }
        @Override public void onSurfaceChanged(SurfaceHolder holder,int format,int width,int height){
            super.onSurfaceChanged(holder,format,width,height);ready=true;signature="";main.removeCallbacks(refresh);draw();
        }
        @Override public void onSurfaceDestroyed(SurfaceHolder holder){ready=false;main.removeCallbacks(refresh);super.onSurfaceDestroyed(holder);}
        @Override public void onDestroy(){if(visible){visible=false;visibleEngines--;}ready=false;main.removeCallbacks(refresh);super.onDestroy();}
        private void draw(){
            main.removeCallbacks(refresh);
            if(!ready)return;
            long now=System.currentTimeMillis()/1000;JSONObject item=DeadlineCache.item(DeadlineLiveWallpaper.this,now);
            long synced=DeadlineCache.synced(DeadlineLiveWallpaper.this);
            String key=(item==null?"none":item.toString())+":"+java.time.Instant.ofEpochSecond(now).atZone(DeadlineDay.KST).toLocalDate()+":"+ (synced==0||now*1000-synced>900000);
            if(!key.equals(signature)){
                Canvas c=null;Bitmap image=null;
                try{
                    c=getSurfaceHolder().lockCanvas();
                    if(c!=null){
                        c.drawColor(Color.rgb(22,35,54));
                        if(item!=null){
                            image=DeadlineWallpaper.make(item,now);
                            float scale=Math.min((float)c.getWidth()/image.getWidth(),(float)c.getHeight()/image.getHeight());
                            float w=image.getWidth()*scale,h=image.getHeight()*scale;
                            c.drawBitmap(image,null,new RectF((c.getWidth()-w)/2,(c.getHeight()-h)/2,(c.getWidth()+w)/2,(c.getHeight()+h)/2),new Paint(Paint.FILTER_BITMAP_FLAG));
                        }else{
                            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.WHITE);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(40);
                            c.drawText("MyRoutine · 미완료 일정 없음",c.getWidth()/2f,c.getHeight()/2f,p);
                        }
                        if(synced==0||now*1000-synced>900000){
                            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.LTGRAY);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(28);
                            c.drawText(synced==0?"학사 일정 조회 필요":"동기화 지연 · 저장된 정보",c.getWidth()/2f,c.getHeight()*.83f,p);
                        }
                        signature=key;
                    }
                }catch(RuntimeException ignored){signature="";}
                finally{if(c!=null)try{getSurfaceHolder().unlockCanvasAndPost(c);}catch(RuntimeException ignored){signature="";}if(image!=null)image.recycle();}
            }
            if(visible)main.postDelayed(refresh,30000);
        }
    }
}
