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
    static final int INK=0xff17233f, TEAL=Controls.BLUE, MUTED=0xff546480, PAPER=0xfff0f3fa;
    final Handler ui=new Handler(Looper.getMainLooper());
    LinearLayout root,devices;
    TextView state;
    volatile int cycle;
    boolean asking,allowTouch,visible;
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
        t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x356578ff),bg(primary?TEAL:Controls.FAINT,14),null));t.setOnClickListener(on);
        ((LinearLayout.LayoutParams)t.getLayoutParams()).setMargins(dp(2),dp(5),dp(2),dp(5));return t;
    }
    LinearLayout card(){
        LinearLayout l=row(root,false);l.setBackground(bg(Color.WHITE,22));l.setElevation(dp(2));int p=dp(18);l.setPadding(p,p,p,p);
        ((LinearLayout.LayoutParams)l.getLayoutParams()).topMargin=dp(16);return l;
    }
    public void onCreate(Bundle b){
        super.onCreate(b);getWindow().setStatusBarColor(PAPER);getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

    }

    protected void onResume(){super.onResume();visible=true;if(!asking&&viewer==null&&incoming==null)page();if(scanAfterPermission){scanAfterPermission=false;scanCode();}}
    protected void onPause(){visible=false;super.onPause();}
    protected void onStop(){
        if(!asking)reset();super.onStop();
    }
    protected void onDestroy(){reset();super.onDestroy();}
    public void onBackPressed(){
        if(viewer!=null&&viewer.full){viewer.fullscreen(false);return;}
        if(inSettings){inSettings=false;page();return;}
        if(busy||viewer!=null||incoming!=null){page();return;}
        super.onBackPressed();
    }
    void later(int id,Runnable r){ui.post(()->{if(id==cycle&&!isDestroyed()&&!isFinishing())r.run();});}
    void close(Closeable c){if(c!=null)new Thread(()->{try{c.close();}catch(Exception ignored){}}).start();}
    void unregister(){
        if(reg!=null){try{getSystemService(NsdManager.class).unregisterService(reg);}catch(Exception ignored){}reg=null;}
    }
    void unpublish(){
        unregister();close(listener);listener=null;
    }
    void reset(){
        cycle++;busy=false;secret="";expires=0;pin=null;preference="";unpublish();close(socket);socket=null;incoming=null;
        if(prompt!=null){prompt.dismiss();prompt=null;}
        if(viewer!=null){viewer.dispose();viewer=null;}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    boolean inSettings;
    void small(LinearLayout parent,String label,View.OnClickListener listener){
        TextView v=btn(parent,label,false,listener);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(84),dp(48)));
    }
    void settings(){inSettings=true;page();}
    void page(){
        reset();int id=cycle;
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(PAPER);sc.setFillViewport(true);
        sc.setPadding(dp(20),dp(18),dp(20),dp(22));setContentView(sc);
        if(Build.VERSION.SDK_INT>=30)Ui.padForInsets(sc,WindowInsets.Type.systemBars());
        root=new LinearLayout(this);root.setOrientation(1);sc.addView(root,-1,-2);
        if(inSettings&&ShareService.active==null&&ShareService.pending.get()==null){
            new StreamOptions(this).show(this);return;
        }
        inSettings=false;
        LinearLayout title=row(root,true);
        text(title,"局域屏",27,INK,true);
        if(ShareService.active==null&&ShareService.pending.get()==null)
            small(title,"⚙  设置",v->{if(!busy)settings();});
        deviceId=Invite.random(6);text(root,"本机   ·   "+Lan.model()+"   ·   "+deviceId.substring(0,4),14,MUTED,false);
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
        if(ShareService.message!=null){text(root,ShareService.message,14,TEAL,true);ShareService.message=null;}
        text(root,"同一 Wi-Fi 下打开局域屏，选择要连接的手机。",14,MUTED,false);
        LinearLayout l=card();
        text(l,"附近设备",21,INK,true);
        state=text(l,"正在查找…",14,TEAL,true);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        devices=row(l,false);
        LinearLayout actions=row(root,true);
        btn(actions,"出示连接码",false,v->showCode());
        btn(actions,"扫一扫",true,v->scanCode());
        text(root,RemoteTouch.active==null?"仅观看无需开启触摸协助。要让对方操作本机，请在设置中开启触摸协助。":"触摸协助已开启，每次连接仍需确认。",14,MUTED,false);
        serve(id);
        if(scanned!=null){
            Invite q=scanned;scanned=null;
            prompt=new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("选择连接方式").setMessage("扫码后仍需核对两端字符。")
                .setPositiveButton("共享给对方",(d,w)->connect(q,true))
                .setNeutralButton("控制对方",(d,w)->connect(q,false))
                .setNegativeButton("取消",null).show();
        }
    }
    Invite scanned;
    boolean scanAfterPermission,busy;
    volatile String secret="";
    String deviceId,pin;
    long expires;
    int port;
    String preference="";
    boolean requestedShare;
    ImageView codeView;
    void scanCode(){
        if(busy){Toast.makeText(this,"请先取消当前连接",Toast.LENGTH_SHORT).show();return;}
        if(checkSelfPermission(android.Manifest.permission.CAMERA)!=0){
            requestPermissions(new String[]{android.Manifest.permission.CAMERA},71);return;
        }
        startActivityForResult(new Intent(this,Scan.class),72);
    }
    public void onRequestPermissionsResult(int req,String[] p,int[] results){
        super.onRequestPermissionsResult(req,p,results);
        if(req==71){
            if(results.length>0&&results[0]==0)scanAfterPermission=true;
            else Toast.makeText(this,"相机未授权，仍可使用附近设备",Toast.LENGTH_LONG).show();
        }
    }
    void showCode(){
        if(busy||listener==null||pin==null){Toast.makeText(this,"连接服务正在准备，请稍后再试",Toast.LENGTH_SHORT).show();return;}
        try{
            List<String> ips=Invite.addresses();
            if(ips.isEmpty())throw new IOException();
            busy=true;secret=Invite.random(16);expires=SystemClock.elapsedRealtime()+120000;
            int id=cycle;
            LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(18),0,dp(18),0);
            codeView=new ImageView(this);box.addView(codeView,-1,Math.min(dp(240),getResources().getDisplayMetrics().heightPixels/2));
            TextView tip=text(box,"",14,MUTED,false);tip.setGravity(Gravity.CENTER);
            int[] index={0};
            Runnable draw=()->{
                String ip=ips.get(index[0]);
                codeView.setImageBitmap(QrCodes.encode(new Invite(ip,port,secret,pin).encode(),780));
                tip.setText("用另一台手机的「扫一扫」连接\n两分钟有效  ·  "+ip);
            };
            draw.run();
            if(ips.size()>1)btn(box,"切换网络地址",false,v->{index[0]=(index[0]+1)%ips.size();draw.run();});
            prompt=new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("局域屏连接码").setView(box).setNegativeButton("关闭",(d,w)->page()).setOnCancelListener(d->page()).show();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ui.postDelayed(()->{if(id==cycle&&expires>0){page();Toast.makeText(this,"连接码已过期",Toast.LENGTH_SHORT).show();}},120000);
        }catch(Exception e){busy=false;Toast.makeText(this,"找不到局域网地址，请连接 Wi-Fi",Toast.LENGTH_LONG).show();}
    }
    void scan(int id){
        new Thread(()->{
            try{
                String last="";
                String self=deviceId;
                while(id==cycle){
                    var found=AdbDiscovery.discoverAll(getApplicationContext(),Lan.TYPE,null,2300,false,self);
                    String key=found.toString();
                    if(!last.equals(key)){
                        last=key;later(id,()->{
                            if(busy)return;
                            devices.removeAllViews();int count=0;
                            for(var e:found){
                                String name=e.serviceName;
                                if(name==null||!Invite.local(e.host)||e.port<1024)continue;
                                if(name.startsWith("R-"+deviceId+"-")&&name.matches("R-[0-9a-f]{12}-[SC]-[0-9a-f]{32}")){
                                    String[] parts=name.split("-");
                                    boolean send=parts[2].equals("C");
                                    Invite target=new Invite(e.host,e.port,parts[3],null);
                                    text(devices,"对方请求反向连接",15,INK,true);
                                    btn(devices,send?"连接并共享本机":"连接并查看对方",true,v->connect(target,send));
                                    count++;continue;
                                }
                                if(!name.matches("[0-9a-f]{12} .+")||name.startsWith(deviceId+" "))continue;
                                String targetId=name.substring(0,12);
                                text(devices,name.substring(13)+"  ·  "+targetId.substring(0,4),16,INK,true);
                                LinearLayout buttons=row(devices,true);
                                Invite q=new Invite(e.host,e.port,"",null);
                                btn(buttons,"控制对方",false,v->{preference=targetId;connect(q,false);});
                                btn(buttons,"共享给对方",true,v->{preference=targetId;connect(q,true);});
                                count++;
                            }
                            state.setText(count==0?"正在查找，找不到时可扫码直连":"连接前请核对两端字符");
                        });
                    }
                    Thread.sleep(350);
                }
            }catch(Exception e){later(id,()->state.setText("搜索失败，可尝试扫码直连"));}
        },"lan-discovery").start();
    }
    void connect(Invite q,boolean send){
        if(busy)return;
        busy=true;requestedShare=send;int id=cycle;
        devices.removeAllViews();state.setText("正在建立加密连接…");
        btn(devices,"取消连接",false,v->page());
        new Thread(()->{
            SSLSocket s=null;
            try{
                s=Lan.client();SSLSocket active=s;
                ui.post(()->{if(id==cycle)socket=active;else close(active);});
                s.connect(new InetSocketAddress(q.host,q.port),4500);
                Lan link=new Lan(s);link.rtc=new StreamOptions(this).enabled("rtc");link.hello(false,send,q.token,q.pin);
                ui.post(()->connected(id,link,send,false));
            }catch(Exception ex){
                close(s);
                later(id,()->{
                    if(!preference.isEmpty()&&listener!=null){
                        unregister();secret=Invite.random(16);expires=SystemClock.elapsedRealtime()+45000;
                        state.setText("直连失败，已请求反向连接。请在另一台手机点「连接并"+(send?"查看对方":"共享本机")+"」。");
                        advertise(id,"R-"+preference+"-"+(send?"S":"C")+"-"+secret);
                        ui.postDelayed(()->{if(id==cycle&&expires>0)page();},45000);
                    }else state.setText("未能连接，请检查网络并重新扫码");
                });
            }
        },"lan-connect").start();
    }
    void connected(int id,Lan link,boolean send,boolean received){
        if(id!=cycle||!visible||incoming!=null||viewer!=null){close(link);return;}
        busy=true;expires=0;secret="";
        unpublish();if(prompt!=null)prompt.dismiss();
        socket=link;incoming=link;
        if(send){
            devices.removeAllViews();
            state.setText("等待对方接收，请核对字符");
            text(devices,link.code,30,INK,true).setGravity(Gravity.CENTER);
            btn(devices,"取消共享",false,v->page());
            new Thread(()->{
                try{
                    if(link.in.readUnsignedByte()!=Lan.ACCEPT)throw new IOException();
                    later(id,()->{if(visible)ask(link);else page();});
                }catch(Exception e){later(id,()->{page();state.setText("对方已拒绝或连接已断开");});}
            },"lan-consent").start();
            return;
        }
        devices.removeAllViews();state.setText("请在共享手机上核对字符并授权");
        text(devices,link.code,30,INK,true).setGravity(Gravity.CENTER);
        btn(devices,"取消请求",false,v->page());
        Runnable watch=()->new Thread(()->{
            try{
                link.out.writeByte(Lan.ACCEPT);link.out.flush();
                boolean control=link.in.readBoolean();link.socket.setSoTimeout(15000);
                later(id,()->{viewer=new Viewer(this,link,control,id);viewer.show();});
            }catch(Exception e){later(id,()->{page();state.setText("对方未同意或连接已断开");});}
        },"lan-view").start();
        if(received){
            prompt=new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle(link.peer+" 想共享屏幕").setMessage("请核对双方字符\n\n"+link.code)
                .setNegativeButton("拒绝",(d,w)->page()).setOnCancelListener(d->page())
                .setPositiveButton("接收画面",(d,w)->watch.run()).show();
            ui.postDelayed(()->{if(id==cycle&&viewer==null)page();},90000);
        }else watch.run();
    }
    void advertise(int id,String name){
        NsdServiceInfo info=new NsdServiceInfo();info.setServiceType(Lan.TYPE);
        info.setServiceName(name);info.setPort(port);
        reg=new NsdManager.RegistrationListener(){
            public void onServiceRegistered(NsdServiceInfo i){}
            public void onRegistrationFailed(NsdServiceInfo i,int e){later(id,()->state.setText("设备广播失败，可使用连接码"));}
            public void onServiceUnregistered(NsdServiceInfo i){}
            public void onUnregistrationFailed(NsdServiceInfo i,int e){}
        };
        try{getSystemService(NsdManager.class).registerService(info,1,reg);}
        catch(Exception e){state.setText("请检查局域网权限并重试");}
    }
    void serve(int id){
        new Thread(()->{
            try{
                String[] fingerprint=new String[1];
                SSLServerSocket server=Lan.listen(fingerprint);
                ui.post(()->{
                    if(id!=cycle||incoming!=null){close(server);return;}
                    listener=server;pin=fingerprint[0];port=server.getLocalPort();
                    String model=Lan.model();
                    advertise(id,deviceId+" "+model.substring(0,Math.min(16,model.length())));
                    scan(id);
                });
                server.setSoTimeout(1500);
                while(id==cycle&&!server.isClosed()){
                    SSLSocket peer;
                    try{peer=(SSLSocket)server.accept();}catch(SocketTimeoutException retry){continue;}
                    try{
                        String ticket=secret;
                        Lan link=new Lan(peer);link.rtc=new StreamOptions(this).enabled("rtc");link.hello(true,false,ticket,null);
                        ui.post(()->{
                            if(id!=cycle||scanned!=null||!ticket.equals(secret)||busy&&ticket.isEmpty()||
                                    !preference.isEmpty()&&link.offer==requestedShare||
                                    expires>0&&SystemClock.elapsedRealtime()>=expires){close(link);return;}
                            connected(id,link,!link.offer,true);
                        });
                    }catch(Exception e){peer.close();}
                }
                server.close();
            }catch(Exception e){later(id,()->{if(!busy)state.setText("无法建立服务，请检查 Wi-Fi");});}
        },"lan-listen").start();
    }
    void ask(Lan link){
        AlertDialog.Builder b=new AlertDialog.Builder(this,android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("共享本机屏幕给 "+link.peer+"？")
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
        super.onActivityResult(req,result,grant);if(req==72){if(result==RESULT_OK&&grant!=null)scanned=Invite.parse(grant.getStringExtra("invite"));return;}if(req!=70)return;asking=false;
        if(result!=RESULT_OK||grant==null||incoming==null){reset();return;}
        ShareService.pending.set(incoming);incoming=null;socket=null;
        try{startForegroundService(new Intent(this,ShareService.class).putExtra("grant",grant).putExtra("touch",allowTouch));}
        catch(Exception e){close(ShareService.pending.getAndSet(null));ShareService.message="共享启动失败";}
    }
}
