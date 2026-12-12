package com.ghostpanter.scrcpy;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.*;
import android.net.nsd.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;

public final class Home extends Activity {
    static final int INK=0xff143237, TEAL=0xff006858, MUTED=0xff486669, PAPER=0xffeff5f3;
    final Handler ui=new Handler(Looper.getMainLooper());
    LinearLayout root,devices;
    TextView state;
    volatile int cycle;
    boolean sharing,asking,allowTouch,visible;
    volatile Closeable socket;
    volatile SSLServerSocket listener;
    NsdManager.RegistrationListener reg;
    Lan incoming;
    Viewer viewer;
    AlertDialog prompt;
    int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    GradientDrawable bg(int c,int r){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(r));return d;}
    LinearLayout row(LinearLayout parent,boolean horizontal){
        LinearLayout l=new LinearLayout(this);l.setOrientation(horizontal?0:1);
        l.setGravity(Gravity.CENTER_VERTICAL);parent.addView(l,-1,-2);return l;
    }
    TextView text(LinearLayout parent,String str,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(str);t.setTextColor(color);t.setTextSize(size);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0,dp(6),0,dp(6));
        parent.addView(t,parent.getOrientation()==0?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
        return t;
    }
    TextView btn(LinearLayout l,String label,boolean primary,View.OnClickListener on){
        TextView t=text(l,label,15,primary?Color.WHITE:TEAL,true);
        t.setGravity(Gravity.CENTER);t.setMinHeight(dp(48));t.setFocusable(true);
        t.setBackground(bg(primary?TEAL:0xffdef0e9,14));t.setOnClickListener(on);
        ((LinearLayout.LayoutParams)t.getLayoutParams()).setMargins(dp(2),dp(5),dp(2),dp(5));return t;
    }
    LinearLayout card(){
        LinearLayout l=row(root,false);l.setBackground(bg(Color.WHITE,22));int p=dp(18);l.setPadding(p,p,p,p);
        ((LinearLayout.LayoutParams)l.getLayoutParams()).topMargin=dp(16);return l;
    }
    public void onCreate(Bundle b){
        super.onCreate(b);getWindow().setStatusBarColor(PAPER);getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if(b!=null)sharing=b.getBoolean("share");
    }
    protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putBoolean("share",sharing);}
    protected void onResume(){super.onResume();visible=true;if(!asking&&viewer==null&&incoming==null)page();}
    protected void onPause(){visible=false;super.onPause();}
    protected void onStop(){
        if(!asking)reset();super.onStop();
    }
    protected void onDestroy(){reset();super.onDestroy();}
    public void onBackPressed(){
        if(viewer!=null||incoming!=null){page();return;}
        super.onBackPressed();
    }
    void later(int id,Runnable r){ui.post(()->{if(id==cycle&&!isDestroyed()&&!isFinishing())r.run();});}
    void close(Closeable c){if(c!=null)new Thread(()->{try{c.close();}catch(Exception ignored){}}).start();}
    void unpublish(){
        if(reg!=null){try{getSystemService(NsdManager.class).unregisterService(reg);}catch(Exception ignored){}reg=null;}
        close(listener);listener=null;
    }
    void reset(){
        cycle++;unpublish();close(socket);socket=null;incoming=null;
        if(prompt!=null){prompt.dismiss();prompt=null;}
        if(viewer!=null){viewer.dispose();viewer=null;}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void page(){
        reset();int id=cycle;
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(PAPER);sc.setFillViewport(true);
        sc.setPadding(dp(20),dp(18),dp(20),dp(22));setContentView(sc);
        if(Build.VERSION.SDK_INT>=30)Ui.padForInsets(sc,WindowInsets.Type.systemBars());
        root=new LinearLayout(this);root.setOrientation(1);sc.addView(root,-1,-2);
        text(root,"局域屏   /   LanScreen",23,INK,true);
        text(root,"本机   ·   "+Lan.model(),14,MUTED,false);
        if(ShareService.active!=null||ShareService.pending.get()!=null){
            LinearLayout l=card();text(l,"正在共享本机屏幕",21,INK,true);
            text(l,"请勿打开含有密码、验证码或支付信息的页面。",15,MUTED,false);
            btn(l,"停止共享",true,v->{
                ShareService service=ShareService.active;
                if(service!=null)service.end("已停止共享");
                close(ShareService.pending.getAndSet(null));stopService(new Intent(this,ShareService.class));page();
            });
            ui.postDelayed(new Runnable(){public void run(){
                if(id!=cycle)return;
                if(ShareService.active==null&&ShareService.pending.get()==null)page();
                else ui.postDelayed(this,600);
            }},600);return;
        }
        if(ShareService.message!=null){text(root,ShareService.message,14,TEAL,true);ShareService.message=null;sharing=false;}
        LinearLayout tabs=row(root,true);
        btn(tabs,"控制设备",!sharing,v->{sharing=false;page();});
        btn(tabs,"共享屏幕",sharing,v->{sharing=true;page();});
        LinearLayout l=card();
        text(l,sharing?"让另一台手机连接":"附近的手机",21,INK,true);
        text(l,sharing?"请在另一台手机上选择「控制设备」，点选本机。只有你确认后才会共享。":"两台手机连同一个 Wi-Fi，在另一台手机上打开局域屏，点「共享屏幕」。",15,MUTED,false);
        state=text(l,sharing?"正在准备…":"正在查找附近设备…",14,TEAL,true);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        devices=row(l,false);
        if(sharing){
            LinearLayout permission=card();
            text(permission,"触摸协助   ·   可选",17,INK,true);
            text(permission,RemoteTouch.active!=null?"已开启服务。每次连接仍需单独允许操作。":"仅观看无需开启。允许对方点击、滑动时，请先在无障碍设置中开启「局域屏 · 触摸协助」。",14,MUTED,false);
            btn(permission,"无障碍设置",false,v->startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=0)
                btn(permission,"允许通知，方便随时停止",false,v->requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},10));
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            serve(id);
        }else{
            btn(root,"重新查找",false,v->page());
            LinearLayout adb=card();
            text(adb,"专业模式",17,INK,true);
            text(adb,"另一台手机没装局域屏？可通过系统无线调试扫码连接。",14,MUTED,false);
            btn(adb,"打开 ADB 扫码",false,v->startActivity(new Intent(this,QrPair.class)));
            scan(id);
        }
        TextView license=text(root,"开源许可    ·    v1.2.1",13,MUTED,false);license.setGravity(Gravity.CENTER);
        license.setOnClickListener(v->startActivity(new Intent(this,Licenses.class)));
    }
    void scan(int id){
        new Thread(()->{
            try{
                String last="";
                while(id==cycle){
                    var found=AdbDiscovery.discoverAll(getApplicationContext(),Lan.TYPE,null,2600,false);
                    String key=found.toString();
                    if(!last.equals(key)){
                        last=key;later(id,()->{
                            devices.removeAllViews();
                            state.setText(found.isEmpty()?"还没有发现设备，正在继续查找…":"选择设备，核对两端显示的字符");
                            for(var e:found)btn(devices,e.serviceName+"    →",true,v->connect(e));
                        });
                    }
                    Thread.sleep(400);
                }
            }catch(Exception e){later(id,()->state.setText("未能搜索，请检查 Wi-Fi 后重试"));}
        },"lan-discovery").start();
    }
    void connect(AdbDiscovery.Endpoint e){
        reset();int id=cycle;devices.removeAllViews();state.setText("正在建立加密连接…");
        new Thread(()->{
            try{
                SSLSocket s=Lan.client();
                if(id!=cycle){s.close();return;}
                ui.post(()->{if(id==cycle)socket=s;else close(s);});
                s.connect(new InetSocketAddress(e.host,e.port),6000);
                Lan lan=new Lan(s);lan.hello(false);
                later(id,()->{
                    state.setText("请在另一台手机确认核对码一致");
                    TextView code=text(devices,lan.code,31,INK,true);code.setGravity(Gravity.CENTER);
                    btn(devices,"取消请求",false,v->page());
                });
                boolean control=lan.in.readBoolean();s.setSoTimeout(15000);
                later(id,()->{viewer=new Viewer(this,lan,control,id);viewer.show();});
            }catch(Exception x){later(id,()->{close(socket);devices.removeAllViews();state.setText("请求被拒绝或连接中断，请重新查找");});}
        },"lan-connect").start();
    }
    void serve(int id){
        new Thread(()->{
            try{
                SSLServerSocket server=Lan.listen();
                if(id!=cycle){server.close();return;}
                later(id,()->{
                    listener=server;
                    NsdServiceInfo info=new NsdServiceInfo();info.setServiceType(Lan.TYPE);
                    info.setServiceName(Lan.model()+" · "+(1000+new java.security.SecureRandom().nextInt(9000)));
                    info.setPort(server.getLocalPort());
                    reg=new NsdManager.RegistrationListener(){
                        public void onServiceRegistered(NsdServiceInfo i){later(id,()->state.setText("等待连接\n"+i.getServiceName()));}
                        public void onRegistrationFailed(NsdServiceInfo i,int e){later(id,()->state.setText("发布失败，请连接 Wi-Fi 后再点共享屏幕"));}
                        public void onServiceUnregistered(NsdServiceInfo i){}
                        public void onUnregistrationFailed(NsdServiceInfo i,int e){}
                    };
                    try{getSystemService(NsdManager.class).registerService(info,1,reg);}
                    catch(Exception e){state.setText("请检查局域网权限并重试");}
                });
                server.setSoTimeout(2000);
                while(id==cycle){
                    SSLSocket peer;
                    try{peer=(SSLSocket)server.accept();}catch(SocketTimeoutException retry){continue;}
                    try{
                        Lan link=new Lan(peer);link.hello(true);
                        ui.post(()->{
                            if(id!=cycle||!visible){close(link);return;}
                            unpublish();incoming=link;socket=link;ask(link);
                        });return;
                    }catch(Exception e){peer.close();}
                }
                server.close();
            }catch(Exception e){Log.e(e,"share");later(id,()->state.setText("无法建立共享，请点上方共享屏幕重试"));}
        },"lan-listen").start();
    }
    void ask(Lan link){
        AlertDialog.Builder b=new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("来自 "+link.peer+" 的请求")
            .setMessage("请核对两台手机上的字符\n\n"+link.code+"\n\n仅在字符相同且信任对方时允许。共享期间对方能看到整个屏幕。")
            .setNegativeButton("拒绝",(d,w)->page()).setOnCancelListener(d->page())
            .setPositiveButton("仅观看",(d,w)->grant(false));
        if(RemoteTouch.active!=null)b.setNeutralButton("允许操作",(d,w)->grant(true));
        prompt=b.show();
        ui.postDelayed(()->{if(incoming==link&&!asking)page();},55000);
    }
    void grant(boolean control){
        asking=true;allowTouch=control;
        MediaProjectionManager pm=getSystemService(MediaProjectionManager.class);
        Intent i=Build.VERSION.SDK_INT>=34?pm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):pm.createScreenCaptureIntent();
        startActivityForResult(i,70);
    }
    protected void onActivityResult(int req,int result,Intent grant){
        super.onActivityResult(req,result,grant);if(req!=70)return;asking=false;
        if(result!=RESULT_OK||grant==null||incoming==null){reset();return;}
        ShareService.pending.set(incoming);incoming=null;socket=null;
        try{startForegroundService(new Intent(this,ShareService.class).putExtra("grant",grant).putExtra("touch",allowTouch));}
        catch(Exception e){close(ShareService.pending.getAndSet(null));ShareService.message="共享启动失败";}
    }
}
