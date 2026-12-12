package com.ghostpanter.scrcpy;
import android.media.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

final class Viewer {
    final Home home; final Lan link; final boolean control; final int id;
    final ScheduledExecutorService tx=Executors.newSingleThreadScheduledExecutor();
    volatile boolean done;
    FrameLayout stage; SurfaceView surface;
    int width,height,epoch,used;
    long downEvent,downClock;
    final float[] coords=new float[128];
    Viewer(Home h,Lan l,boolean c,int token){home=h;link=l;control=c;id=token;}
    void show(){
        LinearLayout root=new LinearLayout(home);root.setOrientation(1);root.setBackgroundColor(Home.PAPER);
        home.setContentView(root);home.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(android.os.Build.VERSION.SDK_INT>=30)Ui.padForInsets(root,WindowInsets.Type.systemBars());
        TextView info=home.text(root,link.peer+(control?"   ·   触摸协助":"   ·   仅观看"),14,Home.INK,true);
        info.setGravity(Gravity.CENTER);
        stage=new FrameLayout(home);stage.setBackgroundColor(0xff0a1013);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        surface=new SurfaceView(home);stage.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        LinearLayout bar=home.row(root,true);
        if(control){
            home.btn(bar,"返回",false,v->send(Lan.BACK,null,0));
            home.btn(bar,"主页",false,v->send(Lan.HOME,null,0));
            surface.setOnTouchListener(this::touch);
        }
        home.btn(bar,"断开",true,v->home.page());
        tx.scheduleAtFixedRate(()->write(Lan.PING,0,null,0),0,3,TimeUnit.SECONDS);
        surface.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder sh){new Thread(()->decode(sh.getSurface()),"lan-decoder").start();}
            public void surfaceChanged(SurfaceHolder sh,int f,int w,int h){}
            public void surfaceDestroyed(SurfaceHolder sh){dispose();}
        });
    }
    void fit(){
        if(width<=0||stage.getWidth()==0||stage.getHeight()==0)return;
        double scale=Math.min(stage.getWidth()/(double)width,stage.getHeight()/(double)height);
        surface.setLayoutParams(new FrameLayout.LayoutParams((int)(scale*width),(int)(scale*height),Gravity.CENTER));
    }
    boolean touch(View v,MotionEvent e){
        if(epoch==0)return false;
        int act=e.getActionMasked();
        if(act==MotionEvent.ACTION_DOWN){used=0;downEvent=e.getEventTime();downClock=android.os.SystemClock.uptimeMillis();}
        if(act==MotionEvent.ACTION_CANCEL||e.getPointerCount()!=1)used=-1;
        if(used<0)return true;
        if(used<126||act==MotionEvent.ACTION_UP){
            coords[used++]=Math.min(1,Math.max(0,e.getX()/v.getWidth()));
            coords[used++]=Math.min(1,Math.max(0,e.getY()/v.getHeight()));
        }
        if(act==MotionEvent.ACTION_UP){
            send(Lan.TOUCH,java.util.Arrays.copyOf(coords,used),(int)Math.min(1800,Math.max(45,Math.max(e.getEventTime()-downEvent,android.os.SystemClock.uptimeMillis()-downClock))));
            used=-1;
        }
        return true;
    }
    void send(int op,float[] points,int ms){
        int token=epoch;
        if(!done&&token>0)tx.execute(()->write(op,token,points,ms));
    }
    void write(int op,int token,float[] points,int ms){
        try{
            DataOutputStream o=link.out;o.writeByte(op);
            if(op!=Lan.PING)o.writeInt(token);
            if(points!=null){o.writeShort(ms);o.writeByte(points.length/2);for(float n:points)o.writeShort(Math.round(n*65535));}
            o.flush();
        }catch(Exception e){home.close(link);}
    }
    void decode(Surface sink){
        MediaCodec codec=null;
        try{
            DataInputStream in=link.in;
            MediaCodec.BufferInfo meta=new MediaCodec.BufferInfo();
            byte[] packet=new byte[65536];
            while(!done){
                int op=in.readUnsignedByte();
                if(op==Lan.PING){if(codec!=null)drain(codec,meta);continue;}
                if(op==Lan.FORMAT){
                    int token=in.readInt(),w=in.readInt(),h=in.readInt();
                    if(w<16||h<16||w>1920||h>1920)break;
                    if(codec!=null)codec.release();
                    codec=MediaCodec.createDecoderByType("video/avc");
                    MediaFormat format=MediaFormat.createVideoFormat("video/avc",w,h);
                    format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,2097152);
                    codec.configure(format,sink,null,0);codec.start();
                    home.later(id,()->{width=w;height=h;used=-1;epoch=token;fit();});continue;
                }
                if(op!=Lan.VIDEO||codec==null)break;
                int flags=in.readInt();long stamp=in.readLong();int length=in.readInt();
                if(length<=0||length>2097152)break;
                if(length>packet.length)packet=new byte[length];in.readFully(packet,0,length);
                int idx;
                while((idx=codec.dequeueInputBuffer(10000))<0){
                    if(done)return;drain(codec,meta);
                }
                codec.getInputBuffer(idx).put(packet,0,length);
                codec.queueInputBuffer(idx,0,length,stamp,flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                drain(codec,meta);
            }
        }catch(Exception e){if(!done)Log.e(e,"decoder");}
        finally{
            if(codec!=null)codec.release();
            home.later(id,()->{Toast.makeText(home,"共享已结束",Toast.LENGTH_SHORT).show();home.page();});
        }
    }
    void drain(MediaCodec codec,MediaCodec.BufferInfo meta){
        while(true){
            int i=codec.dequeueOutputBuffer(meta,4000);
            if(i==MediaCodec.INFO_TRY_AGAIN_LATER)return;
            if(i>=0)codec.releaseOutputBuffer(i,true);
        }
    }
    void dispose(){done=true;tx.shutdownNow();home.close(link);}
}

