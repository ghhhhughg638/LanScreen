package com.ghostpanter.scrcpy;

import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

final class Controls {
    static final int BLUE=0xff4255dc, FAINT=0xffedf0ff;
    static class Mark extends View {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final boolean toggle;
        boolean on;
        Mark(Home h,boolean enabled,boolean switcher){
            super(h);on=enabled;toggle=switcher;
        }
        protected void onDraw(Canvas c){
            float k=getResources().getDisplayMetrics().density;
            c.scale(k,k);
            pen.setStyle(Paint.Style.FILL);
            if(toggle){
                pen.setColor(on?BLUE:0xffc9d2df);
                c.drawRoundRect(0,0,44,26,13,13,pen);
                pen.setColor(Color.WHITE);c.drawCircle(on?31:13,13,10,pen);
            }else{
                pen.setColor(on?BLUE:0xffc3cbe0);
                if(!on){pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(1.6f);}
                c.drawCircle(12,12,10,pen);
                if(on){
                    pen.setColor(Color.WHITE);pen.setStrokeWidth(2);pen.setStrokeCap(Paint.Cap.ROUND);
                    c.drawLine(7,12,11,16,pen);c.drawLine(11,16,17,9,pen);
                }
            }
        }
    }
    static void toggle(Home h,LinearLayout group,String label,boolean initial,java.util.function.Consumer<Boolean> change){
        LinearLayout line=h.row(group,true);line.setMinimumHeight(h.dp(50));line.setFocusable(true);
        h.text(line,label,16,Home.INK,false);
        Mark mark=new Mark(h,initial,true);line.addView(mark,h.dp(44),h.dp(26));
        line.setContentDescription(label+(initial?"，已开启":"，已关闭"));
        line.setOnClickListener(v->{
            mark.on=!mark.on;mark.invalidate();change.accept(mark.on);
            line.setContentDescription(label+(mark.on?"，已开启":"，已关闭"));
        });
    }
    static void choose(Home h,String title,String[] labels,int selected,IntConsumer apply){
        Dialog d=new Dialog(h,android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        Window w=d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setDimAmount(.48f);
        LinearLayout box=new LinearLayout(h);box.setOrientation(1);box.setBackground(h.bg(Color.WHITE,26));
        int pad=h.dp(16);box.setPadding(pad,pad,pad,pad);
        LinearLayout top=h.row(box,true);h.text(top,title,22,Home.INK,true);
        TextView close=h.btn(top,"×",false,v->d.dismiss());close.setTextSize(24);
        close.setContentDescription("关闭");close.setLayoutParams(new LinearLayout.LayoutParams(h.dp(44),h.dp(44)));
        ScrollView scroll=new ScrollView(h);box.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        LinearLayout rows=new LinearLayout(h);rows.setOrientation(1);scroll.addView(rows);
        for(int i=0;i<labels.length;i++){
            int index=i;boolean current=selected==i;
            String[] parts=labels[i].split("\n");
            LinearLayout row=h.row(rows,true);
            row.setPadding(pad,h.dp(8),pad,h.dp(8));row.setMinimumHeight(h.dp(54));
            ((LinearLayout.LayoutParams)row.getLayoutParams()).topMargin=h.dp(8);
            GradientDrawable tile=h.bg(current?FAINT:0xfff6f8fc,16);
            if(current)tile.setStroke(h.dp(2),BLUE);
            row.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x244255dc),tile,null));
            LinearLayout words=new LinearLayout(h);words.setOrientation(1);
            row.addView(words,new LinearLayout.LayoutParams(0,-2,1));
            h.text(words,parts[0],17,current?BLUE:Home.INK,true).setPadding(0,0,0,0);
            if(parts.length>1)h.text(words,parts[1],13,Home.MUTED,false).setPadding(0,h.dp(3),0,0);
            row.addView(new Mark(h,current,false),h.dp(24),h.dp(24));
            row.setFocusable(true);row.setSelected(current);
            row.setOnClickListener(v->{d.dismiss();apply.accept(index);});
            if(current)scroll.post(()->scroll.scrollTo(0,Math.max(0,row.getBottom()-scroll.getHeight())));
        }
        d.setContentView(box);d.setCanceledOnTouchOutside(true);d.show();
        android.util.DisplayMetrics dm=h.getResources().getDisplayMetrics();
        w.setLayout(Math.min(h.dp(440),dm.widthPixels-h.dp(28)),-2);
        box.setAlpha(0);box.setTranslationY(h.dp(16));box.animate().alpha(1).translationY(0).setDuration(170);
    }
}
