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
    public void onInterrupt(){finishStroke();}
    public void onDestroy(){handler.removeCallbacks(timeout);stroke=null;if(active==this)active=null;super.onDestroy();}
    final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    GestureDescription.StrokeDescription stroke;
    float lastX,lastY,targetX,targetY;
    boolean waiting,ending;
    final Runnable timeout=this::finishStroke;
    void finishStroke(){
        handler.removeCallbacks(timeout);
        if(stroke!=null){ending=true;advance();}
    }
    void live(int op,float x,float y){
        if(getSystemService(KeyguardManager.class).isKeyguardLocked()||
            !getSystemService(PowerManager.class).isInteractive()){finishStroke();return;}
        android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
        getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
        targetX=Math.round(x*(dm.widthPixels-1));targetY=Math.round(y*(dm.heightPixels-1));
        if(op==Lan.DOWN){
            lastX=targetX;lastY=targetY;ending=false;
            Path p=new Path();p.moveTo(lastX,lastY);
            dispatch(new GestureDescription.StrokeDescription(p,0,8,true));
        }else if(stroke!=null&&!ending){
            ending=op==Lan.UP;advance();
        }
        handler.removeCallbacks(timeout);
        if(!ending&&stroke!=null)handler.postDelayed(timeout,1200);
    }
    void advance(){
        if(waiting||stroke==null||(!ending&&lastX==targetX&&lastY==targetY))return;
        Path p=new Path();p.moveTo(lastX,lastY);p.lineTo(targetX,targetY);
        lastX=targetX;lastY=targetY;
        dispatch(stroke.continueStroke(p,0,ending?8:16,!ending));
    }
    void dispatch(GestureDescription.StrokeDescription next){
        stroke=next;waiting=true;
        boolean terminal=ending;
        boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(next).build(),
            new GestureResultCallback(){
                public void onCompleted(GestureDescription g){
                    if(stroke!=next)return;
                    waiting=false;if(terminal)stroke=null;else advance();
                }
                public void onCancelled(GestureDescription g){if(stroke==next){waiting=false;stroke=null;}}
            },handler);
        if(!ok){waiting=false;stroke=null;}
    }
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
