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
    boolean full,low;
    TextView info;
    LinearLayout bar;
    volatile long bytes,frames;
    volatile boolean rtcVideo;
    volatile Rtc activeRtc;
    volatile int captureFps,encodeFps,receiveFps;
    volatile String codecName="",loss="—";
    long prevPackets,prevLost,prevReceived,prevStats;
    long prevDrawn;
    volatile String encoder="等待共享端",decoderName="—",reason="—",rtt="—";
    volatile int encTime=-1,decTime=-1,scaleLevel,goal;
    double prevDecodeTime=-1;
    long prevDecoded;
    boolean expanded;
    TextView details;
    static String cost(int tenths){return tenths<0?"—":(tenths/10.0)+" ms";}
    String describe(){
        if(!rtcVideo)return "TCP 兼容模式   ·   "+decoderName;
        String why="cpu".equals(reason)?"处理器负载":"bandwidth".equals(reason)?"网络带宽":
            "none".equals(reason)?"无":reason;
        String upstream=link.detail?"编码  "+encoder+"   "+cost(encTime)+"\n":"共享端需升级至 v1.7 才能查看编码详情\n";
        String target=link.detail?"目标 "+goal+" FPS   ·   "+(scaleLevel>0?"已动态降分辨率":"原始采样档")+"\n":"";
        return target+upstream+"解码  "+decoderName+"   "+cost(decTime)+"\nWebRTC 限制  "+why+"   ·   往返  "+rtt;
    }
    void updateDetails(){
        details.setVisibility(!full&&expanded?View.VISIBLE:View.GONE);
        if(expanded)details.setText(describe());
    }
    void network(org.webrtc.RTCStatsReport report,org.webrtc.RTCStats st){
        java.util.Map<String,Object> fields=st.getMembers();
        org.webrtc.RTCStats codec=report.getStatsMap().get(fields.get("codecId"));
        if(codec!=null)codecName=String.valueOf(codec.getMembers().get("mimeType")).replace("video/","");
        decoderName=Rtc.implementation(fields,false);
        Object count=fields.get("framesDecoded"),seconds=fields.get("totalDecodeTime");
        if(count instanceof Number&&seconds instanceof Number){
            long n=((Number)count).longValue();double t=((Number)seconds).doubleValue();
            decTime=prevDecodeTime>=0&&n>prevDecoded?(int)Math.round((t-prevDecodeTime)*10000/(n-prevDecoded)):-1;
            prevDecodeTime=t;prevDecoded=n;
        }
        Object packets=fields.get("packetsReceived"),lost=fields.get("packetsLost"),received=fields.get("framesReceived");
        if(!(packets instanceof Number)||!(lost instanceof Number)||!(received instanceof Number))return;
        long p=((Number)packets).longValue(),l=((Number)lost).longValue(),r=((Number)received).longValue();
        long now=android.os.SystemClock.elapsedRealtime();
        if(prevStats>0&&now>prevStats){
            long missed=Math.max(0,l-prevLost),total=p-prevPackets+missed;
            loss=total>0?String.format(java.util.Locale.ROOT,"%.1f%%",100.0*missed/total):"—";
            receiveFps=(int)Math.round((r-prevReceived)*1000.0/(now-prevStats));
        }
        prevStats=now;prevReceived=r;prevPackets=p;prevLost=l;
    }
    long lastBytes,lastFrames,lastTime;
    int originalFlags;
    void fullscreen(boolean on){
        full=on;updateDetails();
        info.setVisibility(on?View.GONE:View.VISIBLE);
        bar.setVisibility(on?View.GONE:View.VISIBLE);
        Window win=home.getWindow();
        if(android.os.Build.VERSION.SDK_INT>=30&&win.getInsetsController()!=null){
            WindowInsetsController c=win.getInsetsController();
            if(on){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            }else{
                c.show(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(1);
            }
        }else win.getDecorView().setSystemUiVisibility(on?View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION:originalFlags);
    }
    void stats(){
        if(done)return;
        long now=android.os.SystemClock.elapsedRealtime(),b=bytes,f=frames;
        if(lastTime!=0&&now>lastTime){
            double seconds=(now-lastTime)/1000.0;
            double mbps=Math.max(0,b-lastBytes)*8.0/seconds/1000000;
            Rtc rtc=activeRtc;
            String mode=control?"可操作":"仅观看";
            if(rtcVideo&&rtc!=null){
                long drawn=rtc.rendered;
                String upstream=link.perf?"采集 "+captureFps+" · 编码 "+encodeFps+" · ":"";
                info.setText(String.format(java.util.Locale.ROOT,
                    "WebRTC %s · %s · %d×%d · %.2f Mbps · 丢包 %s\n%s接收 %d · 解码 %.0f · 渲染 %.0f FPS",
                    codecName,mode,width,height,mbps,loss,upstream,receiveFps,(f-lastFrames)/seconds,(drawn-prevDrawn)/seconds));
                info.append(expanded?"  ▴":"  ▾");
                prevDrawn=drawn;
            }else info.setText(String.format(java.util.Locale.ROOT,"TCP · %s · %d×%d · %.0f FPS · %.2f Mbps",mode,width,height,(f-lastFrames)/seconds,mbps));
        }
        updateDetails();
        lastTime=now;lastBytes=b;lastFrames=f;
        home.ui.postDelayed(this::stats,1000);
    }
    void show(){
        StreamOptions opt=new StreamOptions(home);
        low=opt.enabled("low");
        originalFlags=home.getWindow().getDecorView().getSystemUiVisibility();
        LinearLayout root=new LinearLayout(home);root.setOrientation(1);root.setBackgroundColor(Home.PAPER);
        home.setContentView(root);home.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(android.os.Build.VERSION.SDK_INT>=30)Ui.padForInsets(root,WindowInsets.Type.systemBars());
        info=home.text(root,link.peer+(control?"   ·   触摸协助":"   ·   仅观看"),14,Home.INK,true);
        info.setGravity(Gravity.CENTER);info.setTextSize(12);
        details=home.text(root,"",12,Home.INK,false);details.setGravity(Gravity.CENTER);
        details.setBackgroundColor(0xffe1e7fb);details.setVisibility(View.GONE);
        View.OnClickListener toggle=v->{expanded=!expanded;updateDetails();};
        info.setOnClickListener(toggle);details.setOnClickListener(toggle);
        stage=new FrameLayout(home);stage.setBackgroundColor(0xff0a1013);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        surface=new SurfaceView(home);stage.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        bar=home.row(root,true);
        if(control){
            home.btn(bar,"返回",false,v->send(Lan.BACK,null,0));
            home.btn(bar,"主页",false,v->send(Lan.HOME,null,0));

        }
        surface.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_POINTER_DOWN){
                lift();used=-1;if(full)fullscreen(false);return true;
            }
            return !control||touch(v,e);
        });
        home.btn(bar,"全屏",false,v->fullscreen(true));
        if(opt.enabled("stats"))stats();
        if(opt.enabled("fullscreen"))fullscreen(true);
        home.btn(bar,"断开",true,v->home.page());
        tx.scheduleAtFixedRate(()->write(Lan.PING,0,null,0),0,3,TimeUnit.SECONDS);
        surface.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder sh){new Thread(()->receive(sh.getSurface()),"lan-receive").start();}
            public void surfaceChanged(SurfaceHolder sh,int f,int w,int h){}
            public void surfaceDestroyed(SurfaceHolder sh){dispose();}
        });
    }
    void fit(){
        if(width<=0||stage.getWidth()==0||stage.getHeight()==0)return;
        double scale=Math.min(stage.getWidth()/(double)width,stage.getHeight()/(double)height);
        surface.setLayoutParams(new FrameLayout.LayoutParams((int)(scale*width),(int)(scale*height),Gravity.CENTER));
    }
    float x,y;
    boolean held;
    long lastMove;
    final Runnable pulse=()->refresh();
    void refresh(){
        if(held&&!done){send(Lan.MOVE,new float[]{x,y},0);home.ui.postDelayed(pulse,350);}
    }
    void lift(){
        if(!held)return;
        held=false;home.ui.removeCallbacks(pulse);send(Lan.UP,new float[]{x,y},0);
    }
    boolean touch(View v,MotionEvent e){
        if(epoch==0)return false;
        int act=e.getActionMasked();
        if((epoch&Lan.LIVE)!=0){
            if(e.getPointerCount()!=1||act==MotionEvent.ACTION_CANCEL){lift();return true;}
            x=Math.min(1,Math.max(0,e.getX()/v.getWidth()));
            y=Math.min(1,Math.max(0,e.getY()/v.getHeight()));
            if(act==MotionEvent.ACTION_DOWN){
                held=true;lastMove=e.getEventTime();send(Lan.DOWN,new float[]{x,y},0);
                home.ui.postDelayed(pulse,350);
            }else if(act==MotionEvent.ACTION_UP)lift();
            else if(held&&act==MotionEvent.ACTION_MOVE&&e.getEventTime()-lastMove>=15){
                lastMove=e.getEventTime();send(Lan.MOVE,new float[]{x,y},0);
            }
            return true;
        }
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
            if(points!=null){if(op==Lan.TOUCH){o.writeShort(ms);o.writeByte(points.length/2);}for(float n:points)o.writeShort(Math.round(n*65535));}
            o.flush();
        }catch(Exception e){home.close(link);}
    }
    static final class Packet {
        int token,w,h,flags;
        long stamp;
        byte[] data;
    }
    final ArrayBlockingQueue<Packet> queue=new ArrayBlockingQueue<>(8);
    Thread decoder;
    volatile boolean firstFrame;
    volatile int rtcWidth,rtcHeight;
    void signal(int op,String answer){
        if(done)return;
        tx.execute(()->{
            try{
                link.out.writeByte(op);
                if(answer!=null)link.out.writeUTF(answer);
                link.out.flush();
            }catch(IOException e){home.close(link);}
        });
    }
    int hwMask,hwWidth,hwHeight,hwFps;
    void startRtc(Rtc rtc,Surface sink,int token,String offer)throws Exception{
        rtc.open(home);
        activeRtc=rtc;
        rtc.view(sink,frame->{
            if(done||rtc.closed)return;
            int w=frame.getRotatedWidth(),h=frame.getRotatedHeight();
            if(w!=rtcWidth||h!=rtcHeight){
                rtcWidth=w;rtcHeight=h;
                home.later(id,()->{if(!rtc.closed){lift();epoch=token;width=w;height=h;fit();}});
            }
            frames++;
            if(!firstFrame){
                firstFrame=true;rtcVideo=true;signal(Lan.READY,null);
            }
        });
        rtc.remote(offer,true,link.socket.getInetAddress().getHostAddress());
        if(hwMask!=0)rtc.preferHardware(hwWidth,hwHeight,hwFps,false,hwMask);
        signal(Lan.ANSWER,rtc.describe(false));
        home.later(id,()->monitor(rtc));
    }
    void monitor(Rtc rtc){
        if(done||rtc.closed)return;
        if(rtc.unhealthy()){signal(Lan.FALLBACK,null);return;}
        synchronized(rtc){
            if(rtc.closed)return;
            rtc.pc.getStats(report->{
                for(org.webrtc.RTCStats st:report.getStatsMap().values()){
                    if("candidate-pair".equals(st.getType())&&Boolean.TRUE.equals(st.getMembers().get("nominated"))){
                        Object seconds=st.getMembers().get("currentRoundTripTime");
                        if(seconds instanceof Number)rtt=Math.round(((Number)seconds).doubleValue()*1000)+" ms";
                    }
                    if(!"inbound-rtp".equals(st.getType()))continue;
                    Object n=st.getMembers().get("bytesReceived");
                    if(n instanceof Number&&!rtc.closed){bytes=((Number)n).longValue();network(report,st);}
                }
            });
        }
        home.ui.postDelayed(()->monitor(rtc),1000);
    }
    void receive(Surface sink){
        decoder=new Thread(()->decode(sink),"lan-decode");decoder.start();
        Rtc rtc=null;
        Packet format=null,config=null;
        boolean skip=false;
        try{
            DataInputStream in=link.in;
            while(!done){
                int op=in.readUnsignedByte();
                if(op==Lan.PING)continue;
                if(op==Lan.PERF&&link.perf&&rtc!=null){
                    captureFps=in.readUnsignedShort();encodeFps=in.readUnsignedShort();
                    if(link.detail){
                        encoder=in.readUTF();reason=in.readUTF();
                        if(encoder.length()>200||reason.length()>64)throw new IOException("invalid diagnostics");
                        encTime=in.readInt();scaleLevel=in.readUnsignedByte();goal=in.readUnsignedByte();
                    }
                    continue;
                }
                if(op==Lan.RTC&&link.rtc&&format==null&&rtc==null){
                    int token=in.readInt();String offer=in.readUTF();
                    if(link.detail){
                        hwWidth=in.readUnsignedShort();hwHeight=in.readUnsignedShort();
                        hwFps=in.readUnsignedByte();hwMask=in.readUnsignedByte();
                        if(hwWidth<16||hwWidth>1920||hwHeight<16||hwHeight>1920||hwFps<1||hwFps>60)throw new IOException("invalid stream size");
                    }
                    try{
                        rtc=new Rtc();startRtc(rtc,sink,token,offer);
                    }catch(Exception|LinkageError e){
                        if(rtc!=null)rtc.close();
                        signal(Lan.FALLBACK,null);
                    }
                    continue;
                }
                Packet p=new Packet();
                if(op==Lan.FORMAT){
                    if(rtc!=null){rtc.close();rtc=null;rtcVideo=false;activeRtc=null;}
                    p.token=in.readInt();p.w=in.readInt();p.h=in.readInt();
                    if(p.w<16||p.h<16||p.w>1920||p.h>1920)break;
                    queue.clear();format=p;config=null;skip=false;queue.add(p);continue;
                }
                if(op!=Lan.VIDEO||format==null)break;
                p.flags=in.readInt();p.stamp=in.readLong();int n=in.readInt();
                if(n<=0||n>2097152)break;
                p.data=new byte[n];in.readFully(p.data);bytes+=n;
                boolean key=(p.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
                if((p.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)config=p;
                // Never feed predicted frames after dropping a reference frame.
                if(!skip&&queue.remainingCapacity()==0){
                    queue.clear();skip=true;
                    if(!key&&(format.token&Lan.LIVE)!=0){
                        int token=format.token;tx.execute(()->write(Lan.SYNC,token,null,0));
                    }
                }
                if(skip){
                    if(!key)continue;
                    queue.add(format);
                    if(config!=null&&config!=p)queue.add(config);
                    skip=false;
                }
                queue.add(p);
            }
        }catch(Exception e){if(!done)Log.e(e,"receive");}
        finally{decoder.interrupt();home.close(link);if(rtc!=null)rtc.close();}
    }
    void decode(Surface sink){
        MediaCodec codec=null;
        try{
            while(!done&&!Thread.currentThread().isInterrupted()){
                Packet p=queue.take();
                if(p.data==null){
                    int token=p.token,w=p.w,h=p.h;
                    if(codec!=null)stopDecoder(codec);
                    codec=MediaCodec.createDecoderByType("video/avc");
                    decoderName=codec.getName();
                    MediaFormat format=MediaFormat.createVideoFormat("video/avc",w,h);
                    format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,2097152);
                    if(low&&android.os.Build.VERSION.SDK_INT>=30&&codec.getCodecInfo().getCapabilitiesForType("video/avc").isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))
                        format.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
                    codec.configure(format,sink,null,0);codec.start();
                    MediaCodec current=codec;
                    output=new Thread(()->render(current),"lan-render");
                    output.start();
                    home.later(id,()->{if(epoch!=token)lift();width=w;height=h;used=-1;epoch=token;fit();});continue;
                }
                byte[] packet=p.data;
                int flags=p.flags,length=packet.length;long stamp=p.stamp;
                int idx;
                while((idx=codec.dequeueInputBuffer(10000))<0){
                    if(done||Thread.currentThread().isInterrupted()||!output.isAlive())return;
                }
                codec.getInputBuffer(idx).put(packet,0,length);
                codec.queueInputBuffer(idx,0,length,stamp,flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG);

            }
        }catch(Exception e){if(!done)Log.e(e,"decoder");}
        finally{
            if(codec!=null)stopDecoder(codec);
            home.later(id,()->{Toast.makeText(home,"共享已结束",Toast.LENGTH_SHORT).show();home.page();});
        }
    }
    Thread output;
    void stopDecoder(MediaCodec codec){
        if(output!=null){
            output.interrupt();
            boolean interrupted=Thread.interrupted();
            while(output.isAlive()){
                try{output.join();}catch(InterruptedException e){interrupted=true;}
            }
            if(interrupted)Thread.currentThread().interrupt();
            output=null;
        }
        codec.release();
    }
    void render(MediaCodec codec){
        MediaCodec.BufferInfo meta=new MediaCodec.BufferInfo();
        try{
            while(!done&&!Thread.currentThread().isInterrupted()){
                int i=codec.dequeueOutputBuffer(meta,10000);
                if(i<0)continue;
                if(low){
                    int newer;
                    while((newer=codec.dequeueOutputBuffer(meta,0))>=0){
                        codec.releaseOutputBuffer(i,false);
                        i=newer;
                    }
                }
                codec.releaseOutputBuffer(i,true);
                frames++;
            }
        }catch(RuntimeException e){if(!done)home.close(link);}
    }
    void dispose(){
        if(done)return;
        if(full)fullscreen(false);
        held=false;home.ui.removeCallbacks(pulse);
        done=true;tx.shutdownNow();home.close(link);
    }
}
