package com.myroutine.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Visible, user-triggered in-app photo capture. No external camera app, upload or background capture. */
public final class PhotoCaptureActivity extends ComponentActivity {
    private PreviewView preview;
    private TextView status;
    private Button shoot;
    private ImageCapture capture;
    private ProcessCameraProvider provider;
    private File target;
    private boolean binding, taking, finished;
    private final ActivityResultLauncher<String> permission=registerForActivityResult(
        new ActivityResultContracts.RequestPermission(),granted->{
            if(granted)bindCamera();else status.setText("카메라 권한이 필요합니다. 권한 허용 버튼을 누르거나 시스템 앱 설정에서 허용하세요.");
        });

    static Intent intent(Context context,String name){
        return new Intent(context,PhotoCaptureActivity.class).putExtra("photo_name",name);
    }
    private static boolean valid(String name){
        return name!=null&&(name.matches("block-photo-[A-Za-z0-9]+-[0-9]+[.]jpg")||
            name.matches("plan-photo-[0-9]{4}-[0-9]{2}-[0-9]{2}-[A-Za-z0-9]+[.]jpg")||name.matches("evidence-[a-f0-9]{64}[.]jpg"));
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        String name=getIntent().getStringExtra("photo_name");
        if(!valid(name)){finish();return;}
        target=new File(getFilesDir(),name);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=RoutineUi.dp(this,12);root.setPadding(pad,pad,pad,pad);
        setContentView(root);
        if(Build.VERSION.SDK_INT>=35){
            root.setOnApplyWindowInsetsListener((v,i)->{
                android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                root.setPadding(pad+b.left,pad+b.top,pad+b.right,pad+b.bottom);return i;
            });root.requestApplyInsets();
        }
        RoutineUi.label(root,"일정 사진 촬영",24);
        status=RoutineUi.label(root,"카메라 확인 중 · 촬영 후 서버에 전송",15);
        preview=new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        root.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        shoot=RoutineUi.button(root,"촬영 및 첨부");shoot.setEnabled(false);
        shoot.setOnClickListener(v->take());
        RoutineUi.button(root,"통합 권한 설정 열기").setOnClickListener(v->AppSettingsActivity.openPermissions(this));
        RoutineUi.button(root,"카메라 다시 연결").setOnClickListener(v->ensureCamera());
        RoutineUi.button(root,"취소").setOnClickListener(v->finish());
        ensureCamera();
    }
    private void ensureCamera(){
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)bindCamera();
        else permission.launch(Manifest.permission.CAMERA);
    }
    private void bindCamera(){
        if(binding||capture!=null||isFinishing()||isDestroyed())return;
        binding=true;status.setText("카메라 연결 중");
        ListenableFuture<ProcessCameraProvider> future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{
            binding=false;
            if(isFinishing()||isDestroyed())return;
            try{
                provider=future.get();
                CameraSelector selector;
                if(provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))selector=CameraSelector.DEFAULT_BACK_CAMERA;
                else if(provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA))selector=CameraSelector.DEFAULT_FRONT_CAMERA;
                else {status.setText("사용 가능한 카메라가 없습니다.");return;}
                Preview p=new Preview.Builder().build();
                p.setSurfaceProvider(preview.getSurfaceProvider());
                ImageCapture c=new ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build();
                provider.bindToLifecycle(this,selector,p,c);
                capture=c;shoot.setEnabled(true);status.setText("촬영 버튼을 누르면 사진을 서버에 첨부합니다.");
            }catch(Exception e){status.setText("카메라 연결 실패: "+e.getClass().getSimpleName());}
        },ContextCompat.getMainExecutor(this));
    }
    private void take(){
        if(capture==null||taking||finished||!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return;
        taking=true;shoot.setEnabled(false);status.setText("사진 저장 중");
        File temporary;
        try{temporary=File.createTempFile("routine-shot-",".jpg",getCacheDir());}
        catch(Exception e){retry("임시 파일 생성 실패");return;}
        try{
            if(preview.getDisplay()!=null)capture.setTargetRotation(preview.getDisplay().getRotation());
            capture.takePicture(new ImageCapture.OutputFileOptions.Builder(temporary).build(),ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback(){
                    @Override public void onImageSaved(ImageCapture.OutputFileResults result){
                        try{
                            if(isFinishing()||isDestroyed()||!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return;
                            if(temporary.length()==0)throw new java.io.IOException("empty photo");
                            if(temporary.length()>12L*1024*1024){
                                Bitmap smaller=thumbnail(temporary);
                                if(smaller==null)throw new java.io.IOException("image too large");
                                try(java.io.FileOutputStream stream=new java.io.FileOutputStream(temporary)){
                                    if(!smaller.compress(Bitmap.CompressFormat.JPEG,90,stream))throw new java.io.IOException("compression failed");
                                }finally{smaller.recycle();}
                            }
                            Files.move(temporary.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                            finished=true;setResult(RESULT_OK);finish();
                        }catch(Exception e){retry("사진 저장 실패");}
                        finally{temporary.delete();if(!finished&&!isFinishing()&&!isDestroyed()&&taking)retry("촬영이 취소되었습니다.");}
                    }
                    @Override public void onError(ImageCaptureException e){temporary.delete();retry("촬영 실패: "+e.getImageCaptureError());}
                });
        }catch(RuntimeException e){temporary.delete();retry("촬영 실패");}
    }
    private void retry(String message){
        taking=false;
        if(!isFinishing()&&!isDestroyed()){status.setText(message);shoot.setEnabled(capture!=null);}
    }
    @Override protected void onDestroy(){
        if(provider!=null)provider.unbindAll();
        super.onDestroy();
    }
    /** Downsample previews so full-size captures do not exhaust the UI heap. */
    static Bitmap thumbnail(File file){
        if(!file.isFile())return null;
        try{
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getAbsolutePath(),o);
            o.inSampleSize=1;
            while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>1000)o.inSampleSize*=2;
            o.inJustDecodeBounds=false;
            Bitmap b=BitmapFactory.decodeFile(file.getAbsolutePath(),o);if(b==null)return null;
            int orientation=new ExifInterface(file.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);
            Matrix m=new Matrix();
            switch(orientation){
                case ExifInterface.ORIENTATION_ROTATE_90:m.postRotate(90);break;
                case ExifInterface.ORIENTATION_ROTATE_180:m.postRotate(180);break;
                case ExifInterface.ORIENTATION_ROTATE_270:m.postRotate(270);break;
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:m.postScale(-1,1);break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:m.postScale(1,-1);break;
                case ExifInterface.ORIENTATION_TRANSPOSE:m.postRotate(90);m.postScale(-1,1);break;
                case ExifInterface.ORIENTATION_TRANSVERSE:m.postRotate(270);m.postScale(-1,1);break;
                default:return b;
            }
            Bitmap rotated=Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),m,true);
            if(rotated!=b)b.recycle();
            return rotated;
        }catch(Exception e){return null;}
    }
}
