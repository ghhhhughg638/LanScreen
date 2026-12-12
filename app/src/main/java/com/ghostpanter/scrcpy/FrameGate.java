package com.ghostpanter.scrcpy;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.*;
import android.view.Surface;
import java.nio.*;
import java.util.concurrent.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

// Sample only the newest texture on each deadline. Never drop encoded references.
final class FrameGate {
    final HandlerThread thread=new HandlerThread("lan-sampler");
    final Handler handler;
    EGLDisplay display;
    EGLContext context;
    EGLSurface window;
    SurfaceTexture texture;
    Surface input;
    final float[] matrix=new float[16];
    int transform;
    long next,interval;
    boolean scheduled;
    volatile boolean failed,closed;
    FloatBuffer vertices;
    FrameGate(){
        thread.start();handler=new Handler(thread.getLooper());
    }
    Surface start(Surface target,int w,int h,int fps)throws Exception{
        interval=1000000000L/fps;
        FutureTask<Surface> task=new FutureTask<>(()->init(target,w,h));
        handler.post(task);
        return task.get(3,TimeUnit.SECONDS);
    }
    static void check(boolean ok){if(!ok)throw new IllegalStateException("Frame sampler unavailable");}
    static int shader(int type,String src){
        int shader=glCreateShader(type);glShaderSource(shader,src);glCompileShader(shader);
        int[] result=new int[1];glGetShaderiv(shader,GL_COMPILE_STATUS,result,0);check(result[0]!=0);
        return shader;
    }
    Surface init(Surface target,int w,int h){
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] result=new int[2];check(eglInitialize(display,result,0,result,1));
        EGLConfig[] configs=new EGLConfig[1];
        int[] attrs={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE,EGL_WINDOW_BIT,0x3142,1,EGL_NONE};
        check(eglChooseConfig(display,attrs,0,configs,0,1,result,0)&&result[0]>0);
        context=eglCreateContext(display,configs[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        window=eglCreateWindowSurface(display,configs[0],target,new int[]{EGL_NONE},0);
        check(eglMakeCurrent(display,window,window,context));
        int program=glCreateProgram();
        glAttachShader(program,shader(GL_VERTEX_SHADER,"attribute vec2 p; uniform mat4 m; varying vec2 uv; void main(){gl_Position=vec4(p,0.,1.);uv=(m*vec4(p*.5+.5,0.,1.)).xy;}"));
        glAttachShader(program,shader(GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 uv; uniform samplerExternalOES tex; void main(){gl_FragColor=texture2D(tex,uv);}"));
        glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,result,0);check(result[0]!=0);glUseProgram(program);
        int attr=glGetAttribLocation(program,"p");transform=glGetUniformLocation(program,"m");
        vertices=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1});vertices.rewind();
        glVertexAttribPointer(attr,2,GL_FLOAT,false,0,vertices);glEnableVertexAttribArray(attr);
        glViewport(0,0,w,h);
        glGenTextures(1,result,0);int ext=GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        glBindTexture(ext,result[0]);glTexParameteri(ext,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(ext,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        check(glGetError()==GL_NO_ERROR);
        texture=new SurfaceTexture(result[0]);texture.setDefaultBufferSize(w,h);
        input=new Surface(texture);
        texture.setOnFrameAvailableListener(t->{
            if(closed||scheduled||failed)return;
            scheduled=true;
            handler.postDelayed(this::sample,Math.max(0,(next-System.nanoTime()+999999)/1000000));
        },handler);
        return input;
    }
    void sample(){
        scheduled=false;if(closed||failed)return;
        try{
            texture.updateTexImage();texture.getTransformMatrix(matrix);
            glUniformMatrix4fv(transform,1,false,matrix,0);glDrawArrays(GL_TRIANGLE_STRIP,0,4);
            long now=System.nanoTime();
            next=Math.max(now,next)+interval;
            check(EGLExt.eglPresentationTimeANDROID(display,window,now));
            check(eglSwapBuffers(display,window));
        }catch(RuntimeException e){failed=true;}
    }
    void close(){
        closed=true;
        handler.post(()->{
            if(input!=null)input.release();
            if(texture!=null)texture.release();
            if(display!=null&&display!=EGL_NO_DISPLAY){
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                if(window!=null&&window!=EGL_NO_SURFACE)eglDestroySurface(display,window);
                if(context!=null&&context!=EGL_NO_CONTEXT)eglDestroyContext(display,context);
                eglTerminate(display);eglReleaseThread();
            }
            thread.quit();
        });
    }
}
