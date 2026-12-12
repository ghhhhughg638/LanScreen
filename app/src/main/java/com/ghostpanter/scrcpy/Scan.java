package com.ghostpanter.scrcpy;

import android.app.Activity;
import android.content.Intent;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

@SuppressWarnings("deprecation")
public final class Scan extends Activity implements SurfaceHolder.Callback,Camera.PreviewCallback {
    Camera camera;
    SurfaceView preview;
    TextView hint;
    boolean resumed,ready;
    public void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout l=new LinearLayout(this);l.setOrientation(1);setContentView(l);
        if(android.os.Build.VERSION.SDK_INT>=30)Ui.padForInsets(l,WindowInsets.Type.systemBars());
        hint=new TextView(this);hint.setText("扫描另一台手机的局域屏连接码");hint.setGravity(Gravity.CENTER);hint.setPadding(15,45,15,45);hint.setTextSize(18);
        l.addView(hint,-1,-2);preview=new SurfaceView(this);l.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        Button cancel=new Button(this);cancel.setText("取消");cancel.setOnClickListener(v->finish());l.addView(cancel,-1,-2);
        preview.getHolder().addCallback(this);
    }
    public void surfaceCreated(SurfaceHolder h){ready=true;start();}
    public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
    public void surfaceDestroyed(SurfaceHolder h){ready=false;stop();}
    protected void onResume(){super.onResume();resumed=true;start();}
    protected void onPause(){resumed=false;stop();super.onPause();}
    void stop(){if(camera!=null){camera.setPreviewCallback(null);camera.release();camera=null;}}
    void start(){
        if(!ready||!resumed||camera!=null)return;
        try{
            camera=Camera.open();Camera.Parameters p=camera.getParameters();
            for(Camera.Size s:p.getSupportedPreviewSizes())if(s.width==640&&s.height==480)p.setPreviewSize(640,480);
            if(p.getSupportedFocusModes().contains("continuous-picture"))p.setFocusMode("continuous-picture");
            camera.setParameters(p);camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(preview.getHolder());camera.startPreview();camera.setOneShotPreviewCallback(this);
        }catch(Exception e){stop();hint.setText("相机不可用，请返回使用附近设备连接");}
    }
    public void onPreviewFrame(byte[] data,Camera c){
        if(c!=camera)return;
        try{
            Camera.Size s=c.getParameters().getPreviewSize();
            var src=new PlanarYUVLuminanceSource(data,s.width,s.height,0,0,s.width,s.height,false);
            String value=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(src))).getText();
            if(Invite.parse(value)!=null){setResult(RESULT_OK,new Intent().putExtra("invite",value));finish();return;}
            hint.setText("请使用局域屏的连接码，不能使用 ADB 码");
        }catch(Exception ignored){}
        preview.postDelayed(()->{if(camera==c)c.setOneShotPreviewCallback(this);},150);
    }
}
