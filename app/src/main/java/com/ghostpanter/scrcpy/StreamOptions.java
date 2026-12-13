package com.ghostpanter.scrcpy;


import android.content.*;
import android.os.Build;
import android.view.*;
import android.widget.*;

final class StreamOptions {
    static final String[] names={"弱网","流畅","低延迟","高清","自定义"};
    static final int[][] profiles={{960,24,1500},{1280,30,3000},{1280,60,5000},{1920,60,10000}};
    final SharedPreferences prefs;
    final int preset,edge,fps,kbps;
    StreamOptions(Context c){
        prefs=c.getSharedPreferences("stream",0);
        preset=prefs.getInt("preset",1);
        int[] p=preset==4?new int[]{prefs.getInt("edge",1280),prefs.getInt("fps",30),prefs.getInt("kbps",3000)}:profiles[preset];
        edge=p[0];fps=p[1];kbps=p[2];
    }
    boolean enabled(String key){return prefs.getBoolean(key,!key.equals("fullscreen"));}
    static String describe(int edge,int fps,int kbps){
        return edge+" px  ·  "+fps+" FPS  ·  TCP "+rate(kbps);
    }
    static String rate(int kbps){return (kbps%1000==0?Integer.toString(kbps/1000):Double.toString(kbps/1000.0))+" Mbps";}
    void toggle(Home h,LinearLayout group,String key,String label,String detail){
        Controls.toggle(h,group,label,enabled(key),on->prefs.edit().putBoolean(key,on).apply());
        if(detail!=null)h.text(group,detail,13,Home.MUTED,false);
    }
    void pick(Home h,LinearLayout group,String label,String key,int value,int[] values,String unit){
        String[] choices=new String[values.length];int selected=0;
        for(int i=0;i<values.length;i++){
            if(values[i]==value)selected=i;
            choices[i]=unit==null?rate(values[i]):values[i]+unit;
        }
        int position=selected;
        h.btn(group,label+"    "+choices[position]+"  ›",false,v->Controls.choose(h,label,choices,position,n->{
                prefs.edit().putInt(key,values[n]).apply();h.settings();
            }));
    }
    void show(Home h){
        LinearLayout title=h.row(h.root,true);
        h.text(title,"设置",25,Home.INK,true);
        h.small(title,"完成",v->{h.inSettings=false;h.page();});
        LinearLayout network=h.card();
        h.text(network,"传输方式",19,Home.INK,true);
        toggle(h,network,"rtc","优先使用 WebRTC","两端开启后优先使用局域网 UDP 视频。连接失败自动改用 TCP。触控始终通过加密连接发送。");
        toggle(h,network,"motion","高帧率优先","选择 45 或 60 FPS 时，编码跟不上会逐级降低分辨率，稳定后尝试恢复。");
        h.btn(network,"本机编解码能力    ›",false,v->Controls.inspect(h));
        LinearLayout send=h.card();
        h.text(send,"共享画质",19,Home.INK,true);
        h.text(send,"WebRTC 取消固定码率上限，按网络情况自动调整。下方码率数值和两个开关仅用于 TCP。",14,Home.MUTED,false);
        String[] choices=names.clone();choices[4]+="\n分别设置分辨率、帧率和码率";
        for(int i=0;i<profiles.length;i++){
            int[] p=profiles[i];choices[i]+="\n"+describe(p[0],p[1],p[2]);
        }
        h.btn(send,names[preset]+"    ·    "+describe(edge,fps,kbps)+"   ›",true,v->
            Controls.choose(h,"选择画质",choices,preset,i->{
                SharedPreferences.Editor e=prefs.edit().putInt("preset",i);
                if(i==4&&!prefs.contains("edge"))e.putInt("edge",edge).putInt("fps",fps).putInt("kbps",kbps);
                e.apply();h.settings();
            }));
        if(preset==4){
            pick(h,send,"最长边","edge",edge,new int[]{720,960,1280,1600,1920}," px");
            pick(h,send,"目标帧率","fps",fps,new int[]{15,24,30,45,60}," FPS");
            pick(h,send,"TCP 目标码率","kbps",kbps,new int[]{750,1000,1500,2000,3000,4000,5000,6000,8000,10000,12000},null);
        }
        toggle(h,send,"limit","编码前限帧","高刷新率屏幕按目标帧率取最新画面，异常时可关闭。");
        toggle(h,send,"adaptive","自动调节码率","发送变慢时降低码率，恢复后逐步调回。");
        LinearLayout receive=h.card();
        h.text(receive,"观看与控制",19,Home.INK,true);
        toggle(h,receive,"fullscreen","连接后自动全屏","双指轻触画面或按系统返回键退出全屏。");
        toggle(h,receive,"stats","显示帧率、码率与丢包","投屏时点顶部统计栏，查看编解码器、耗时和网络情况。");
        toggle(h,receive,"low","低延迟播放","TCP 模式优先显示最新解码画面。兼容性异常时可关闭。");
        LinearLayout tools=h.card();
        h.text(tools,"权限与工具",19,Home.INK,true);
        h.btn(tools,"触摸协助   ·   "+(RemoteTouch.active==null?"未开启":"已开启"),false,v->h.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        if(Build.VERSION.SDK_INT>=33&&h.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=0)
            h.btn(tools,"允许通知，方便随时停止",false,v->h.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},10));
        h.btn(tools,"专业模式  ·  ADB 扫码",false,v->h.startActivity(new Intent(h,QrPair.class)));
        h.btn(tools,"开源许可  ·  v1.7.0",false,v->h.startActivity(new Intent(h,Licenses.class)));
        h.text(h.root,"恢复默认设置",15,Home.TEAL,true).setOnClickListener(v->{
            prefs.edit().clear().apply();h.settings();
        });
    }
}
