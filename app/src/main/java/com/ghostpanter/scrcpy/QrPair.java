package com.ghostpanter.scrcpy;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;

// LanScreen: foreground-only QR rendezvous, with no manual network parameters.
public final class QrPair extends Activity {
    static final int INK=0xff142d37, MUTED=0xff506d75, SEA=0xff006958, MINT=0xffdaf6ea;
    LinearLayout list, box;
    TextView status, renew;
    ImageView qr;
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    volatile int epoch;
    Future<?> task;
    String pending;
    int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    GradientDrawable surface(int color,int r){
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(r)); return d;
    }
    LinearLayout panel(LinearLayout parent,int color,int gap){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL); l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setBackground(surface(color,24)); l.setPadding(dp(16),dp(12),dp(16),dp(12));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(gap);parent.addView(l,p);return l;
    }
    TextView label(LinearLayout l,String text,int size,int color,boolean bold){
        TextView t=new TextView(this); t.setText(text); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(4),dp(5),dp(4),dp(5));
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);l.addView(t,-1,-2);return t;
    }
    TextView button(LinearLayout l,String text,View.OnClickListener click){
        TextView t=label(l,text,15,SEA,true);t.setMinHeight(dp(48));t.setBackground(surface(MINT,15));
        t.setOnClickListener(click); t.setFocusable(true);return t;
    }
    public void onCreate(Bundle b){
        super.onCreate(b);
        if(Build.VERSION.SDK_INT>=30){
            var controller=getWindow().getInsetsController();
            if(controller!=null)controller.setSystemBarsAppearance(24,24);
        } else {
            getWindow().setStatusBarColor(0xfff0f6f5);
            getWindow().setNavigationBarColor(0xfff0f6f5);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        ScrollView sc=new ScrollView(this); sc.setBackgroundColor(0xfff0f6f5);
        sc.setPadding(dp(18),dp(12),dp(18),dp(16));setContentView(sc);
        if(android.os.Build.VERSION.SDK_INT>=30) Ui.padForInsets(sc,WindowInsets.Type.systemBars());
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        sc.addView(root,-1,-2);
        boolean wide=getResources().getConfiguration().screenWidthDp>=600;
        LinearLayout sidebar=root;
        if(wide){
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            sidebar=new LinearLayout(this);sidebar.setOrientation(LinearLayout.VERTICAL);
            root.addView(sidebar,new LinearLayout.LayoutParams(0,-2,1));
        }
        TextView title=label(sidebar,"局域屏   /   LanScreen",19,INK,true);title.setGravity(Gravity.START);
        list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);sidebar.addView(list,-1,-2);
        box=panel(root,Color.WHITE,12);
        if(wide){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            lp.leftMargin=dp(12);box.setLayoutParams(lp);
        }
        label(box,"用另一台手机扫码",23,INK,true);
        status=label(box,"正在准备…",14,SEA,false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        qr=new ImageView(this);qr.setContentDescription("无线调试配对二维码");
        int dim=dp(Math.max(140,Math.min(246,Math.min(getResources().getConfiguration().screenHeightDp-226,
                getResources().getConfiguration().screenWidthDp/(wide?2:1)-86))));
        box.addView(qr,dim,dim);
        renew=button(box,"刷新二维码",v->begin());
        LinearLayout help=panel(sidebar,0xffe1edeb,14);
        String[] steps={"两台手机连接同一个 Wi-Fi","另一台手机打开「开发者选项 → 无线调试」","点「使用二维码配对设备」，扫描上方二维码"};
        for(int i=0;i<3;i++)label(help,(i+1)+"    "+steps[i],14,INK,false).setGravity(Gravity.START);
        label(sidebar,"请只让自己的设备扫码，使用后可关闭无线调试。",12,MUTED,false);
        TextView licenses=label(sidebar,"开源许可",13,SEA,true);
        licenses.setOnClickListener(v->startActivity(new Intent(this,Licenses.class)));
    }
    protected void onResume(){super.onResume();showSaved();begin();}
    protected void onPause(){cancel();qr.setImageDrawable(null);super.onPause();}
    protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    void cancel(){epoch++;if(task!=null)task.cancel(true);}
    void showSaved(){
        list.removeAllViews();
        try{
            for(Devices.Device d:Devices.load(this)){
                String key="name:"+d.host;
                String name=getPreferences(0).getString(key,"手机 "+(list.getChildCount()+1));
                TextView row=button(list,name+"    ·    连接  →",v->open(d));
                ((LinearLayout.LayoutParams)row.getLayoutParams()).topMargin=dp(8);
                row.setOnLongClickListener(v->{
                    EditText input=new EditText(this);input.setText(name);input.setSingleLine();
                    new AlertDialog.Builder(this).setTitle("设备备注").setView(input)
                        .setPositiveButton("保存",(a,w)->{
                            String n=input.getText().toString().trim();
                            if(!n.isEmpty())getPreferences(0).edit().putString(key,n).apply();showSaved();
                        }).setNegativeButton("取消",null).setNeutralButton("从列表移除",(a,w)->{
                            try{Devices.remove(this,d);getPreferences(0).edit().remove(key).apply();showSaved();}
                            catch(Exception e){status.setText("移除失败");}
                        }).show();return true;
                });
            }
            if(list.getChildCount()>0)label(list,"长按设备可修改备注或移除",12,MUTED,false);
        }catch(Exception e){status.setText("暂时无法加载设备");}
    }
    void open(Devices.Device d){
        cancel();pending=null;
        startActivity(new Intent(this,Mirror.class).putExtra(Mirror.EXTRA_HOST,d.host).putExtra(Mirror.EXTRA_PORT,d.port));
    }
    void post(int id,Runnable r){runOnUiThread(()->{if(id==epoch&&!isFinishing())r.run();});}
    void begin(){
        cancel();int id=epoch;
        qr.setVisibility(View.GONE);renew.setEnabled(true);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES)!=0){
            status.setText("需要附近设备权限才能发现另一台手机");
            renew.setText("允许发现附近设备");
            renew.setOnClickListener(v->{
                if(getPreferences(0).getBoolean("asked",false)&&!shouldShowRequestPermissionRationale(android.Manifest.permission.NEARBY_WIFI_DEVICES)){
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));return;
                }
                getPreferences(0).edit().putBoolean("asked",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.NEARBY_WIFI_DEVICES},42);
            });return;
        }
        renew.setOnLongClickListener(null);renew.setOnClickListener(v->begin());
        renew.setText("刷新二维码");status.setText("正在准备连接…");
        String resume=pending;
        task=worker.submit(()->{
            try{
                Adb adb=Adb.getInstance(getApplicationContext());
                String host=resume;
                if(host==null){
                    QrCodes.Payload token=QrCodes.generate();
                    Bitmap bitmap=QrCodes.encode(token.qrText,780);
                    post(id,()->{qr.setImageBitmap(bitmap);qr.setVisibility(View.VISIBLE);status.setText("等待扫码  ·  配对后自动投屏");});
                    long until=SystemClock.elapsedRealtime()+120000;
                    while(id==epoch&&SystemClock.elapsedRealtime()<until){
                        var found=AdbDiscovery.discoverPairing(getApplicationContext(),1800);
                        for(var ep:found){
                            if(id!=epoch)return;
                            if(!token.serviceName.equals(ep.serviceName))continue;
                            post(id,()->{status.setText("已扫码，正在配对…");renew.setEnabled(false);});
                            adb.pairQr(ep.host,ep.port,token.password);
                            host=ep.host;break;
                        }
                        if(host!=null)break;
                        Thread.sleep(150);
                    }
                    if(id!=epoch)return;
                    if(host==null){post(id,()->{qr.setVisibility(View.GONE);status.setText("二维码已过期，请刷新后重新扫码");});return;}
                }
                String h=host;
                post(id,()->{pending=h;qr.setVisibility(View.GONE);status.setText("配对成功，正在寻找投屏服务…");renew.setEnabled(false);});
                var ep=AdbDiscovery.discoverConnect(getApplicationContext(),h,12000);
                if(id!=epoch)return;
                if(ep==null||!h.equals(ep.host)){
                    post(id,()->{
                        status.setText("已配对。请保持无线调试开启，确认 Wi-Fi 允许设备互访。");
                        renew.setText("重新查找连接");renew.setEnabled(true);
                        renew.setOnLongClickListener(v->{pending=null;begin();return true;});
                        status.append("\n长按下方按钮可换设备扫码");
                    });return;
                }
                Devices.Device d=new Devices.Device(h,ep.port);
                Devices.upsertHost(getApplicationContext(),d);
                post(id,()->open(d));
            }catch(InterruptedException ignored){Thread.currentThread().interrupt();}
            catch(Exception e){
                Log.e(e,"LanScreen pair");
                post(id,()->{qr.setVisibility(View.GONE);renew.setEnabled(true);renew.setText("重新尝试");status.setText("未能连接，请检查无线调试和同一 Wi-Fi\n"+e.getClass().getSimpleName());});
            }
        });
    }
    public void onRequestPermissionsResult(int code,String[] p,int[] g){
        super.onRequestPermissionsResult(code,p,g);if(code==42&&g.length>0&&g[0]==0)begin();
    }
}
