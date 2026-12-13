package com.falconova.spark;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.system.Os;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.JSONObject;

/** The read-only ISO lives inside the signed APK. Only expose the aligned asset range to QEMU. */
final class LocalMedia {
    static boolean present(Context c){
        try(InputStream in=c.getAssets().open("offline/version.txt")){return in.read()=='1';}
        catch(IOException ignored){return false;}
    }
    static void attach(Context c,List<String> args)throws Exception{
        try(AssetFileDescriptor fd=c.getAssets().openFd("offline/server.iso")){
            long offset=fd.getStartOffset(),length=fd.getLength();
            String apk=Os.readlink("/proc/self/fd/"+fd.getParcelFileDescriptor().getFd());
            if(offset<=0||offset%512!=0||length<=0||length%2048!=0||
                !new File(apk).getCanonicalFile().equals(new File(c.getApplicationInfo().sourceDir).getCanonicalFile())||
                length>new File(apk).length()-offset)throw new IOException("Invalid offline media");
            JSONObject file=new JSONObject().put("driver","file").put("filename",apk).put("read-only",true);
            JSONObject dev=new JSONObject().put("driver","raw").put("node-name","bundle").put("file",file)
                .put("read-only",true).put("offset",offset).put("size",length);
            Collections.addAll(args,"-blockdev",dev.toString(),"-device","virtio-blk-device,drive=bundle,serial=SPARKDATA");
        }
    }
    static boolean resolver(Host h)throws IOException{
        ConnectivityManager cm=h.c.getSystemService(ConnectivityManager.class);
        LinkProperties props=cm.getLinkProperties(cm.getActiveNetwork());
        StringBuilder text=new StringBuilder();
        if(props!=null)for(InetAddress addr:props.getDnsServers()){
            if(addr.isAnyLocalAddress()||addr.isLoopbackAddress()||addr.isLinkLocalAddress())continue;
            text.append("nameserver ").append(addr.getHostAddress()).append('\n');
        }
        File temp=h.file("resolv.tmp");
        try(FileOutputStream out=new FileOutputStream(temp)){out.write(text.toString().getBytes("US-ASCII"));}
        if(!temp.renameTo(h.file("resolv.conf")))throw new IOException("Could not save network configuration");
        return text.length()!=0;
    }
}
