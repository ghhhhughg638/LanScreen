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
    long prevTime,prevCapture,prevEncode;
    // A null RTP encoding maximum leaves libwebrtc at its internal default on some builds.
    // Keep probe headroom ahead of the congestion controller without a fixed preset ceiling.
    int headroom;
    volatile long target;
    void sample(){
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
                prevTime=now;prevCapture=cap;prevEncode=enc;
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
    void preferHardware(){
        HardwareVideoEncoderFactory hw=new HardwareVideoEncoderFactory(egl.getEglBaseContext(),true,true);
        for(VideoCodecInfo info:hw.getSupportedCodecs()){
            if(!"H264".equalsIgnoreCase(info.name))continue;
            List<RtpCapabilities.CodecCapability> list=new ArrayList<>(
                factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs);
            list.sort(Comparator.comparingInt(c->"H264".equalsIgnoreCase(c.name)?0:1));
            for(RtpTransceiver t:pc.getTransceivers()){
                if(t.getMediaType()==MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)t.setCodecPreferences(list);
            }
            break;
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
        if(motion)preferHardware();
        int start=motion?6000000:2000000;
        headroom=2*start;
        tune(headroom);
        pc.setBitrate(null,start,null);
        return input;
    }
    void resize(int w,int h,int fps){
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
