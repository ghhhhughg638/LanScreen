package com.ghostpanter.scrcpy;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;
import java.util.Locale;

// Each TLS identity is ephemeral. Compare the session fingerprint on both
// screens before granting capture. No shared keys or persistent trusts.
final class Lan implements Closeable {
    static final String TYPE="_lanscreen._tcp.";
    static final int VIDEO=1, FORMAT=2, PING=3, TOUCH=4, BACK=5, HOME=6, END=7;
    static final int MAGIC=0x4c533132;
    final SSLSocket socket;
    final DataInputStream in;
    final DataOutputStream out;
    String peer,code;
    Lan(SSLSocket s)throws IOException{
        socket=s;s.setTcpNoDelay(true);s.setSoTimeout(10000);
        in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
        out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
    }
    static SSLServerSocket listen()throws Exception{
        KeyPairGenerator g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);
        KeyPair pair=g.generateKeyPair();
        KeyStore ks=KeyStore.getInstance("BKS");ks.load(null,null);
        ks.setKeyEntry("link",pair.getPrivate(),new char[0],new java.security.cert.Certificate[]{Adb.selfSignedCert(pair)});
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks,new char[0]);
        SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);
        return (SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(0,2);
    }
    static SSLSocket client()throws Exception{
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,new TrustManager[]{new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] c,String s) throws java.security.cert.CertificateException{throw new java.security.cert.CertificateException();}
            public void checkServerTrusted(X509Certificate[] c,String s) throws java.security.cert.CertificateException{
                try{if(c.length!=1)throw new GeneralSecurityException();c[0].verify(c[0].getPublicKey());}
                catch(GeneralSecurityException e){throw new java.security.cert.CertificateException(e);}
            }
        }},null);
        return (SSLSocket)ctx.getSocketFactory().createSocket();
    }
    static String model(){return android.os.Build.MODEL.replaceAll("[^\\p{L}\\p{N} ._-]","").trim();}
    void hello(boolean host)throws Exception{
        socket.startHandshake();
        SSLSession ses=socket.getSession();
        byte[] cert=(host?ses.getLocalCertificates():ses.getPeerCertificates())[0].getEncoded();
        byte[] mine=new byte[32],other=new byte[32],commit=new byte[32];
        new SecureRandom().nextBytes(mine);
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        out.writeInt(MAGIC);out.writeUTF(model());out.write(hash.digest(mine));out.flush();
        if(in.readInt()!=MAGIC)throw new IOException("版本不匹配");
        peer=in.readUTF().replaceAll("[^\\p{L}\\p{N} ._-]","").trim();
        if(peer.isEmpty()||peer.length()>64)throw new IOException("设备名称无效");
        in.readFully(commit);out.write(mine);out.flush();in.readFully(other);
        if(!MessageDigest.isEqual(commit,hash.digest(other)))throw new IOException("连接校验失败");
        hash.update(cert);hash.update(host?mine:other);
        byte[] v=hash.digest(host?other:mine);
        code=String.format(Locale.ROOT,"%02X%02X  %02X%02X",v[0],v[1],v[2],v[3]);
        socket.setSoTimeout(90000);
    }
    public void close(){try{socket.close();}catch(Exception ignored){}}
}
