package com.ghostpanter.scrcpy;
import android.accessibilityservice.*;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import android.app.KeyguardManager;
import android.os.PowerManager;

public final class RemoteTouch extends AccessibilityService {
    static volatile RemoteTouch active;
    protected void onServiceConnected(){active=this;}
    public void onAccessibilityEvent(AccessibilityEvent e){}
    public void onInterrupt(){}
    public void onDestroy(){if(active==this)active=null;super.onDestroy();}
    void perform(int type,float[] points,int duration){
        if(getSystemService(KeyguardManager.class).isKeyguardLocked()||
            !getSystemService(PowerManager.class).isInteractive())return;
        if(type==Lan.BACK||type==Lan.HOME){
            performGlobalAction(type==Lan.BACK?GLOBAL_ACTION_BACK:GLOBAL_ACTION_HOME);return;
        }
        android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
        getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
        Path p=new Path();
        for(int i=0;i<points.length;i+=2){
            float x=points[i]*(dm.widthPixels-1),y=points[i+1]*(dm.heightPixels-1);
            if(i==0)p.moveTo(x,y);else p.lineTo(x,y);
        }
        dispatchGesture(new GestureDescription.Builder().addStroke(
            new GestureDescription.StrokeDescription(p,0,duration)).build(),null,null);
    }
}
