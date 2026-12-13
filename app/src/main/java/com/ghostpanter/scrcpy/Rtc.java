package com.ghostpanter.scrcpy;

import android.content.Context;
import android.view.Surface;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.webrtc.*;
import org.webrtc.PeerConnection.*;

// One peer per authorized TLS session. No microphone, external signaling, STUN or TURN service.
final class Rtc implements PeerConnection.Observer, AutoCloseable {
    static boolean initialized;
    static synchronized void init(Context c){
        if(initialized)return;
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c.getApplicationContext())
            .setEnableInternalTracer(false).createInitializationOptions());
        initialized=true;
    }
    EglBase egl;
    PeerConnectionFactory factory;
    PeerConnection pc;
    SurfaceTextureHelper helper;
    VideoSource source;
    VideoTrack local;
    RtpSender sender;
    int targetFps;
    boolean motion=true;
    volatile long captured,rendered;
    volatile int captureRate,encodeRate;
    volatile long prevTime;
    long prevCapture,prevEncode;
    // A null RTP encoding maximum leaves libwebrtc at its internal default on some builds.
    // Keep probe headroom ahead of the congestion controller without a fixed preset ceiling.
    int headroom;
    volatile long target;
    void sample(){
        adjust();
        if(target>headroom*0.65&&headroom<Integer.MAX_VALUE){
            int next=(int)Math.min(Integer.MAX_VALUE,2L*headroom);
            if(tune(next))headroom=next;
        }
        pc.getStats(report->{
            for(RTCStats st:report.getStatsMap().values()){
                if(!"outbound-rtp".equals(st.getType()))continue;
                Object bps=st.getMembers().get("targetBitrate");
                if(bps instanceof Number)target=((Number)bps).longValue();
                Object count=st.getMembers().get("framesEncoded");
                if(!(count instanceof Number))continue;
                long now=android.os.SystemClock.elapsedRealtime(),cap=captured,enc=((Number)count).longValue();
                if(prevTime>0&&now>prevTime){
                    captureRate=(int)Math.round((cap-prevCapture)*1000.0/(now-prevTime));
                    encodeRate=(int)Math.round((enc-prevEncode)*1000.0/(now-prevTime));
                }
                encoder=implementation(st.getMembers(),true);
                limitation=String.valueOf(st.getMembers().getOrDefault("qualityLimitationReason","none"));
                Object seconds=st.getMembers().get("totalEncodeTime");
                if(seconds instanceof Number){
                    double sum=((Number)seconds).doubleValue();
                    encodeTenths=previousSeconds>=0&&enc>prevEncode?(int)Math.round((sum-previousSeconds)*10000/(enc-prevEncode)):-1;
                    previousSeconds=sum;
                }
                prevCapture=cap;prevEncode=enc;prevTime=now;
            }
        });
    }
    boolean tune(int room){
        RtpParameters p=sender.getParameters();
        if(p.encodings.isEmpty())return false;
        if(motion)p.degradationPreference=RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE;
        for(RtpParameters.Encoding e:p.encodings){
            if(motion)e.maxFramerate=targetFps;
            e.maxBitrateBps=room;
        }
        return sender.setParameters(p);
    }
    static String mime(String codec){
        switch(codec.toUpperCase(Locale.ROOT)){
            case "H264":return "video/avc";
            case "VP8":return "video/x-vnd.on2.vp8";
            case "VP9":return "video/x-vnd.on2.vp9";
            case "AV1":return "video/av01";
            default:return "";
        }
    }
    static boolean capable(android.media.MediaCodecInfo info,String type,int w,int h,int fps){
        if(type.isEmpty())return false;
        try{
            if(android.os.Build.VERSION.SDK_INT>=29&&!info.isHardwareAccelerated())return false;
            String id=info.getName().toLowerCase(Locale.ROOT);
            if(id.startsWith("omx.google.")||id.startsWith("c2.android.")||id.contains(".sw."))return false;
            android.media.MediaCodecInfo.VideoCapabilities v=info.getCapabilitiesForType(type).getVideoCapabilities();
            return v!=null&&v.areSizeAndRateSupported(w,h,fps);
        }catch(RuntimeException ignored){return false;}
    }
    static final List<String> FORMATS=Arrays.asList("H264","VP8","VP9","AV1");
    int hardwareMask;
    void preferHardware(int w,int h,int fps,boolean sending,int offered){
        List<String> preferred=new ArrayList<>();
        try{
            VideoCodecInfo[] available=sending?
                new HardwareVideoEncoderFactory(egl.getEglBaseContext(),true,true).getSupportedCodecs():
                new HardwareVideoDecoderFactory(egl.getEglBaseContext()).getSupportedCodecs();
            android.media.MediaCodecInfo[] codecs=new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos();
            for(VideoCodecInfo info:available){
                String key=info.name.toUpperCase(Locale.ROOT);
                int bit=FORMATS.indexOf(key);
                if(bit<0||preferred.contains(key)||(offered&(1<<bit))==0)continue;
                for(android.media.MediaCodecInfo c:codecs){
                    if(c.isEncoder()==sending&&capable(c,mime(key),w,h,fps)){
                        hardwareMask|=1<<bit;
                        if(key.equals("H264"))preferred.add(0,key);else preferred.add(key);
                        break;
                    }
                }
            }
            if(preferred.isEmpty())return;
            List<RtpCapabilities.CodecCapability> list=new ArrayList<>(
                (sending?factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO):
                    factory.getRtpReceiverCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)).codecs);
            list.sort(Comparator.comparingInt(c->{
                int index=preferred.indexOf(c.name.toUpperCase(Locale.ROOT));
                return index<0?100:index;
            }));
            for(RtpTransceiver t:pc.getTransceivers()){
                if(t.getMediaType()==MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)t.setCodecPreferences(list);
            }
        }catch(RuntimeException ignored){android.util.Log.w("LanScreen","Using default codec order");}
    }
    volatile String encoder="—",limitation="none";
    volatile int encodeTenths=-1;
    double previousSeconds=-1;
    int baseW,baseH,captureW,captureH,level,slow,fast,cooldown;
    long evaluated;
    static final int[] EDGES={1600,1280,960};
    void adjust(){
        long time=prevTime;
        if(!motion||time==0||time==evaluated)return;
        evaluated=time;
        if(cooldown>0){cooldown--;return;}
        int demand=Math.min(captureRate,targetFps);
        if(demand<targetFps/3){slow=fast=0;return;}
        boolean costly=encodeTenths>11500/targetFps&&encodeRate<targetFps*0.78;
        boolean pressure=costly||encodeRate<demand*0.78||
            ("cpu".equals(limitation)&&encodeRate<demand*0.9);
        slow=pressure?slow+1:0;
        fast=(!pressure&&encodeRate>=targetFps*0.94&&"none".equals(limitation))?fast+1:0;
        int edge=Math.max(baseW,baseH);
        int next=level;
        if(slow>=2){
            int limit=level==0?edge:EDGES[level-1];
            for(int i=0;i<EDGES.length;i++)if(EDGES[i]<limit){
                next=i+1;
                if(encodeRate<demand*0.5&&next<EDGES.length)next++;
                break;
            }
        }else if(fast>=12&&level>0){
            next=level-1;
            if(next>0&&EDGES[next-1]>=edge)next=0;
        }
        if(next==level)return;
        level=next;slow=fast=0;cooldown=3;
        double scale=level==0?1:Math.min(1,EDGES[level-1]/(double)edge);
        // Resize at the producer, avoiding a full-sized texture when encoding smaller frames.
        applySize(Math.max(2,(int)(baseW*scale/2)*2),Math.max(2,(int)(baseH*scale/2)*2),targetFps);
    }
    static String implementation(Map<String,Object> fields,boolean encode){
        Object name=fields.get(encode?"encoderImplementation":"decoderImplementation");
        String label=name==null?"未知":name.toString();
        String id=label.toLowerCase(Locale.ROOT);
        boolean software=id.contains("libvpx")||id.contains("openh264")||id.contains("libaom")||
            id.contains("dav1d")||id.contains("c2.android.")||id.contains("omx.google.");
        if(software)return "软件 · "+label;
        if(android.os.Build.VERSION.SDK_INT>=29){
            Boolean hw=CodecIndex.hardware.get(id);
            if(hw!=null)return (hw?"硬件 · ":"软件 · ")+label;
        }
        return "类型未知 · "+label;
    }
    static final class CodecIndex {
        static final Map<String,Boolean> hardware=new HashMap<>();
        static {
            try{
                for(android.media.MediaCodecInfo c:new android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).getCodecInfos()){
                    if(c.isHardwareAccelerated()||c.isSoftwareOnly())
                        hardware.put(c.getName().toLowerCase(Locale.ROOT),c.isHardwareAccelerated());
                }
            }catch(RuntimeException ignored){}
        }
    }
    Surface input;
    EglRenderer renderer;
    volatile boolean failed,closed;
    volatile long disconnected;
    volatile org.webrtc.VideoSink sink;
    final CountDownLatch gathered=new CountDownLatch(1);
    void open(Context ctx){
        init(ctx);
        egl=EglBase.create();
        PeerConnectionFactory.Options options=new PeerConnectionFactory.Options();
        options.disableNetworkMonitor=true;
        factory=PeerConnectionFactory.builder().setOptions(options)
            .setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(),true,true))
            .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext()))
            .createPeerConnectionFactory();
        RTCConfiguration cfg=new RTCConfiguration(Collections.emptyList());
        cfg.tcpCandidatePolicy=TcpCandidatePolicy.DISABLED;
        cfg.sdpSemantics=SdpSemantics.UNIFIED_PLAN;
        pc=Objects.requireNonNull(factory.createPeerConnection(cfg,this));
    }
    Surface share(int w,int h,int fps){
        helper=SurfaceTextureHelper.create("rtc-source",egl.getEglBaseContext());
        motion=motion&&fps>=45;
        targetFps=fps;
        source=factory.createVideoSource(true);
        resize(w,h,fps);
        source.getCapturerObserver().onCapturerStarted(true);
        CapturerObserver observer=source.getCapturerObserver();
        helper.startListening(frame->{captured++;observer.onFrameCaptured(frame);});
        input=new Surface(helper.getSurfaceTexture());
        local=factory.createVideoTrack("screen",source);
        sender=Objects.requireNonNull(pc.addTrack(local,Collections.singletonList("display")));
        preferHardware(w,h,fps,true,15);
        int start=motion?6000000:2000000;
        headroom=2*start;
        tune(headroom);
        pc.setBitrate(null,start,null);
        return input;
    }
    void resize(int w,int h,int fps){
        baseW=w;baseH=h;level=slow=fast=0;cooldown=1;
        applySize(w,h,fps);
    }
    void applySize(int w,int h,int fps){
        captureW=w;captureH=h;
        helper.setTextureSize(w,h);source.adaptOutputFormat(w,h,fps);
    }
    void view(Surface surface,org.webrtc.VideoSink counter){
        renderer=new EglRenderer("rtc-view");
        renderer.init(egl.getEglBaseContext(),EglBase.CONFIG_PLAIN,new GlRectDrawer());
        renderer.addRenderListener(timestamp->rendered++);
        renderer.createEglSurface(surface);
        sink=frame->{if(!closed){renderer.onFrame(frame);counter.onFrame(frame);}};
    }
    static final class Result implements SdpObserver {
        final CompletableFuture<SessionDescription> value=new CompletableFuture<>();
        public void onCreateSuccess(SessionDescription s){value.complete(s);}
        public void onSetSuccess(){value.complete(null);}
        public void onCreateFailure(String s){value.completeExceptionally(new IOException(s));}
        public void onSetFailure(String s){onCreateFailure(s);}
        SessionDescription await()throws Exception{return value.get(2,TimeUnit.SECONDS);}
    }
    String describe(boolean offer)throws Exception{
        Result create=new Result(),set=new Result();
        if(offer)pc.createOffer(create,new MediaConstraints());else pc.createAnswer(create,new MediaConstraints());
        pc.setLocalDescription(set,create.await());set.await();
        gathered.await(1800,TimeUnit.MILLISECONDS);
        StringBuilder out=new StringBuilder();
        boolean candidate=false;
        for(String line:pc.getLocalDescription().description.split("\r?\n")){
            if(line.startsWith("a=candidate:")){
                String[] fields=line.split(" ");
                if(fields.length<8||!Invite.local(fields[4])||!"udp".equalsIgnoreCase(fields[2]))continue;
                candidate=true;
            }
            out.append(line).append("\r\n");
        }
        if(!candidate){
            for(String c:candidates){
                String[] fields=c.split(" ");
                if(fields.length<8||!Invite.local(fields[4])||!"udp".equalsIgnoreCase(fields[2]))continue;
                out.append("a=").append(c).append("\r\n");candidate=true;
            }
        }
        if(!candidate)throw new IOException("No LAN ICE address");
        return out.toString();
    }
    void remote(String s,boolean offer,String peer)throws Exception{
        StringBuilder filtered=new StringBuilder();
        for(String line:s.split("\r?\n")){
            if(line.startsWith("a=candidate:")){
                String[] fields=line.split(" ");
                if(fields.length<8||!peer.equals(fields[4])||!"udp".equalsIgnoreCase(fields[2]))continue;
            }
            if(line.startsWith("m=audio")||line.startsWith("m=application"))throw new IOException("Unexpected media");
            filtered.append(line).append("\r\n");
        }
        Result r=new Result();
        pc.setRemoteDescription(r,new SessionDescription(offer?SessionDescription.Type.OFFER:SessionDescription.Type.ANSWER,filtered.toString()));
        r.await();
        if(!offer&&sender!=null&&!tune(headroom))android.util.Log.w("LanScreen","WebRTC declined sender preferences");
    }
    boolean unhealthy(){return failed||(disconnected!=0&&android.os.SystemClock.elapsedRealtime()-disconnected>3000);}
    public void onTrack(RtpTransceiver t){
        MediaStreamTrack track=t.getReceiver().track();
        if(track instanceof VideoTrack&&sink!=null)((VideoTrack)track).addSink(sink);
    }
    public void onIceConnectionChange(IceConnectionState state){
        if(state==IceConnectionState.FAILED)failed=true;
        disconnected=state==IceConnectionState.DISCONNECTED?android.os.SystemClock.elapsedRealtime():0;
    }
    public void onIceGatheringChange(IceGatheringState s){if(s==IceGatheringState.COMPLETE)gathered.countDown();}
    public void onSignalingChange(SignalingState s){}
    public void onIceConnectionReceivingChange(boolean b){}
    final List<String> candidates=new CopyOnWriteArrayList<>();
    public void onIceCandidate(IceCandidate c){candidates.add(c.sdp);}
    public void onIceCandidatesRemoved(IceCandidate[] c){}
    public void onAddStream(MediaStream s){}
    public void onRemoveStream(MediaStream s){}
    public void onDataChannel(DataChannel c){}
    public void onRenegotiationNeeded(){}
    public synchronized void close(){
        if(closed)return;closed=true;
        if(helper!=null)helper.stopListening();
        if(source!=null)source.getCapturerObserver().onCapturerStopped();
        if(pc!=null)pc.dispose();
        if(local!=null)local.dispose();
        if(source!=null)source.dispose();
        if(input!=null)input.release();
        if(helper!=null)helper.dispose();
        if(renderer!=null)renderer.release();
        if(factory!=null)factory.dispose();
        if(egl!=null)egl.release();
    }
}
