package com.ghostpanter.scrcpy;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

public final class ShareService extends Service {
    static final AtomicReference<Lan> pending=new AtomicReference<>();
    static volatile ShareService active;
    static volatile String message;
    static final String STOP="cn.lanscreen.STOP";
    final Handler main=new Handler(Looper.getMainLooper());
    volatile boolean running;
    volatile int epoch=Lan.LIVE;
    volatile boolean sync,rtcReady,rtcStop;
    volatile String answer;
    void lift(){RemoteTouch r=RemoteTouch.active;if(r!=null)r.finishStroke();}
    Lan lan;
    MediaProjection projection;
    VirtualDisplay display;
    boolean touch,registered;
    long lastAction;
    final BroadcastReceiver screen=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){end("锁屏已停止共享");}
    };
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||STOP.equals(intent.getAction())){
            Lan waiting=pending.getAndSet(null);if(waiting!=null)waiting.close();
            end("共享已停止");return START_NOT_STICKY;
        }
        if(running)return START_NOT_STICKY;
        lan=pending.getAndSet(null);
        if(lan==null){stopSelf();return START_NOT_STICKY;}
        touch=intent.getBooleanExtra("touch",false)&&RemoteTouch.active!=null;
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("sharing","屏幕共享",NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent stop=PendingIntent.getService(this,13,new Intent(this,ShareService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
            Notification n=new Notification.Builder(this,"sharing").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(touch?"正在共享屏幕和触摸控制":"正在共享屏幕 · 仅观看")
                .setContentText(lan.peer+"  ·  点此停止共享").setContentIntent(stop)
                .addAction(new Notification.Action.Builder(null,"停止共享",stop).build()).setOngoing(true).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(38,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(38,n);
            Intent result=intent.getParcelableExtra("grant");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,result);
            projection.registerCallback(new MediaProjection.Callback(){
                public void onStop(){end("系统已结束共享");}
            },main);
            registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF));registered=true;
            running=true;active=this;
            new Thread(this::capture,"lan-encoder").start();
            new Thread(this::commands,"lan-input").start();
        }catch(Exception e){Log.e(e,"projection");end("未能开始共享，请重新授权");}
        return START_NOT_STICKY;
    }
    void commands(){
        try{
            lan.socket.setSoTimeout(12500);
            while(running){
                int op=lan.in.readUnsignedByte();
                if(op==Lan.PING)continue;
                if(op==Lan.END)break;
                if(op==Lan.ANSWER&&lan.rtc){answer=lan.in.readUTF();continue;}
                if(op==Lan.READY&&lan.rtc){rtcReady=true;continue;}
                if(op==Lan.FALLBACK&&lan.rtc){rtcStop=true;continue;}
                if(op==Lan.SYNC){if(lan.in.readInt()==epoch)sync=true;continue;}
                if(op>=Lan.DOWN&&op<=Lan.UP&&touch){
                    int gen=lan.in.readInt();
                    float x=lan.in.readUnsignedShort()/65535f,y=lan.in.readUnsignedShort()/65535f;
                    main.post(()->{
                        RemoteTouch r=RemoteTouch.active;
                        if(running&&gen==epoch&&r!=null)r.live(op,x,y);
                    });
                    continue;
                }
                if(!touch||op<Lan.TOUCH||op>Lan.HOME)break;
                int generation=lan.in.readInt();
                int ms=0;
                float[] path=null;
                if(op==Lan.TOUCH){
                    ms=lan.in.readUnsignedShort();int count=lan.in.readUnsignedByte();
                    if(ms<1||ms>1800||count<1||count>64)break;
                    path=new float[2*count];
                    for(int i=0;i<path.length;i++)path[i]=lan.in.readUnsignedShort()/65535f;
                }
                long now=SystemClock.uptimeMillis();if(now-lastAction<45)continue;lastAction=now;
                final int duration=ms;final float[] points=path;
                main.post(()->{
                    RemoteTouch rt=RemoteTouch.active;
                    if(running&&generation==epoch&&rt!=null)rt.perform(op,points,duration);
                });
            }
        }catch(Exception ignored){}finally{main.post(()->end("对方已断开"));}
    }
    DisplayMetrics metrics(){
        DisplayMetrics dm=new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);return dm;
    }
    void rtcCapture(StreamOptions opt,Lan session)throws Exception{
        DataOutputStream out=session.out;
        try(Rtc rtc=new Rtc()){
            try{
                rtc.motion=opt.enabled("motion");
                rtc.open(this);
                DisplayMetrics dm=metrics();
                int w=0,h=0;
                long ping=0,deadline=0,measure=0;
                boolean answered=false;
                while(running&&!rtcStop&&!rtc.unhealthy()){
                    dm=metrics();
                    double scale=Math.min(1.0,(double)opt.edge/Math.max(dm.widthPixels,dm.heightPixels));
                    int nw=Math.max(16,(int)(dm.widthPixels*scale)/16*16);
                    int nh=Math.max(16,(int)(dm.heightPixels*scale)/16*16);
                    if(nw!=w||nh!=h){
                        if(w!=0){
                            rtc.resize(nw,nh,opt.fps);
                            synchronized(this){if(!running)return;display.resize(nw,nh,dm.densityDpi);}
                        }else{
                            Surface surface=rtc.share(nw,nh,opt.fps);
                            synchronized(this){
                                if(!running)return;
                                display=projection.createVirtualDisplay("LanScreen",nw,nh,dm.densityDpi,
                                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,main);
                            }
                            String offer=rtc.describe(true);
                            out.writeByte(Lan.RTC);out.writeInt(++epoch);out.writeUTF(offer);
                            if(session.detail){
                                out.writeShort(nw);out.writeShort(nh);out.writeByte(opt.fps);out.writeByte(rtc.hardwareMask);
                            }
                            out.flush();
                            deadline=SystemClock.elapsedRealtime()+8500;
                        }
                        w=nw;h=nh;
                    }
                    if(!answered&&answer!=null){
                        rtc.remote(answer,false,session.socket.getInetAddress().getHostAddress());answered=true;
                    }
                    long now=SystemClock.elapsedRealtime();
                    if(!rtcReady&&now>deadline)break;
                    if(answered&&now>=measure){
                        int previousWidth=rtc.captureW,previousHeight=rtc.captureH;
                        rtc.sample();
                        if(previousWidth!=rtc.captureW||previousHeight!=rtc.captureH){
                            synchronized(this){
                                if(!running)return;
                                display.resize(rtc.captureW,rtc.captureH,dm.densityDpi);
                            }
                        }
                        if(session.perf){
                            out.writeByte(Lan.PERF);out.writeShort(rtc.captureRate);out.writeShort(rtc.encodeRate);
                            if(session.detail){
                                out.writeUTF(rtc.encoder);out.writeUTF(rtc.limitation);
                                out.writeInt(rtc.encodeTenths);out.writeByte(rtc.level);out.writeByte(opt.fps);
                            }
                        }
                        out.flush();measure=now+1000;
                    }
                    if(now>ping){out.writeByte(Lan.PING);out.flush();ping=now+2000;}
                    Thread.sleep(80);
                }
            }finally{synchronized(this){if(display!=null)display.setSurface(null);}}
        }
    }
    void capture(){
        try{
            StreamOptions opt=new StreamOptions(this);
            boolean limit=opt.enabled("limit");
            boolean adaptive=opt.enabled("adaptive");
            lan.socket.setSendBufferSize(65536);
            DataOutputStream out=lan.out;
            out.writeBoolean(touch);out.flush();
            if(lan.rtc){
                try{rtcCapture(opt,lan);}
                catch(Exception|LinkageError e){if(running)Log.e(e,"WebRTC fallback");}
            }
            while(running){
                DisplayMetrics dm=metrics();
                double ratio=Math.min(1,(double)opt.edge/Math.max(dm.widthPixels,dm.heightPixels));
                int w=Math.max(16,((int)(dm.widthPixels*ratio)/16)*16);
                int h=Math.max(16,((int)(dm.heightPixels*ratio)/16)*16);
                MediaFormat f=MediaFormat.createVideoFormat("video/avc",w,h);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                f.setInteger(MediaFormat.KEY_BIT_RATE,opt.kbps*1000);f.setInteger(MediaFormat.KEY_FRAME_RATE,opt.fps);
                if(Build.VERSION.SDK_INT>=29){
                    f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,opt.fps);
                    f.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
                }
                int bitrate=opt.kbps;
                long adjust=SystemClock.elapsedRealtime();
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
                f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER,500000);
                MediaCodec codec=MediaCodec.createEncoderByType("video/avc");Surface surface=null;FrameGate gate=null;
                try{
                    codec.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                    surface=codec.createInputSurface();codec.start();
                    Surface source=surface;
                    if(limit){
                        gate=new FrameGate();
                        try{source=gate.start(surface,w,h,opt.fps);}
                        catch(Exception e){gate.close();gate=null;limit=false;Log.e(e,"sampler fallback");}
                    }
                    synchronized(this){
                        if(!running)break;
                        if(display==null)display=projection.createVirtualDisplay("LanScreen",w,h,dm.densityDpi,
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,source,null,main);
                        else{display.resize(w,h,dm.densityDpi);display.setSurface(source);}
                    }
                    main.post(this::lift);out.writeByte(Lan.FORMAT);out.writeInt(++epoch);out.writeInt(w);out.writeInt(h);out.flush();
                    MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                    byte[] block=new byte[32768];long nextCheck=0,nextPing=0,nextSync=0;
                    while(running){
                        if(gate!=null&&gate.failed){limit=false;break;}
                        if(SystemClock.uptimeMillis()>nextPing){
                            out.writeByte(Lan.PING);out.flush();nextPing=SystemClock.uptimeMillis()+3000;
                        }
                        if(SystemClock.uptimeMillis()>nextCheck){
                            DisplayMetrics cur=metrics();
                            if(cur.widthPixels!=dm.widthPixels||cur.heightPixels!=dm.heightPixels)break;
                            nextCheck=SystemClock.uptimeMillis()+300;
                        }
                        if(sync&&SystemClock.uptimeMillis()>=nextSync){
                            sync=false;nextSync=SystemClock.uptimeMillis()+500;
                            Bundle request=new Bundle();
                            request.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
                            try{codec.setParameters(request);}catch(RuntimeException ignored){}
                        }
                        int idx=codec.dequeueOutputBuffer(info,30000);
                        if(idx<0)continue;
                        try{
                            if(info.size==0)continue;
                            long start=SystemClock.elapsedRealtime();
                            ByteBuffer buf=codec.getOutputBuffer(idx);
                            out.writeByte(Lan.VIDEO);out.writeInt(info.flags);out.writeLong(info.presentationTimeUs);
                            out.writeInt(info.size);
                            while(buf.hasRemaining()){
                                int size=Math.min(buf.remaining(),block.length);buf.get(block,0,size);out.write(block,0,size);
                            }
                            out.flush();
                            long now=SystemClock.elapsedRealtime();
                            if(adaptive){
                                int next=bitrate;
                                if(now-start>80){
                                    if(now-adjust>600){next=Math.max(600,bitrate*3/4);adjust=now;}
                                }else if(now-adjust>4000){
                                    next=Math.min(opt.kbps,bitrate+Math.max(150,bitrate/8));
                                    adjust=now;
                                }
                                if(next!=bitrate){
                                    Bundle params=new Bundle();
                                    params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE,next*1000);
                                    try{codec.setParameters(params);bitrate=next;}
                                    catch(RuntimeException unsupported){adaptive=false;}
                                }
                            }
                        }finally{codec.releaseOutputBuffer(idx,false);}
                    }
                }finally{
                    synchronized(this){if(display!=null)display.setSurface(null);}
                    if(gate!=null)gate.close();
                    codec.release();if(surface!=null)surface.release();
                }
            }
        }catch(Exception e){if(running)Log.e(e,"capture");}
        finally{main.post(()->end("共享已断开，请重新连接"));}
    }
    void end(String why){
        if(active==this||lan!=null)message=why;
        release();stopSelf();
    }
    synchronized void release(){
        running=false;lift();if(active==this)active=null;
        if(registered){unregisterReceiver(screen);registered=false;}
        if(lan!=null){Lan old=lan;lan=null;new Thread(old::close).start();}
        if(display!=null){display.release();display=null;}
        if(projection!=null){projection.stop();projection=null;}
        stopForeground(true);
    }
    public void onDestroy(){release();super.onDestroy();}
}
