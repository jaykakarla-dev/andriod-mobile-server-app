package com.falconova.spark;
import android.app.*;
import android.content.*;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.*;
import java.lang.Process;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

public final class Engine extends Service {
 static final String SHA="7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200";
 static final String URL_IMAGE="https://cloud-images.ubuntu.com/minimal/releases/noble/release-20261211/ubuntu-24.04-minimal-cloudimg-arm64.img";
 static final int LENGTH=209584128;
 static volatile boolean active,stopping,ready,paused,ubuntu,docker,shellReady;
 static volatile String guestIp="";
 static volatile String swapStatus="Off";
 static volatile long stopAt,stageAt,lastRun,lastStop;
 static final LinkedHashMap<String,Long> timeline=new LinkedHashMap<>();
 static String clock(long ms){
  long s=Math.max(0,ms/1000);return String.format(Locale.US,"%02d:%02d:%02d",s/3600,(s/60)%60,s%60);
 }
 static synchronized String phases(){
  StringBuilder b=new StringBuilder();
  for(Map.Entry<String,Long> entry:timeline.entrySet()){
   if(b.length()>0)b.append("\n");
   b.append(clock(entry.getValue()-since)).append("   ").append(entry.getKey());
  }
  return b.toString();
 }
 static volatile String issue="",completed="Device check",reasonForPause="";
 static volatile boolean retryable,stackChecked,controls,diskNeedsRepair,cleanStop;
 private boolean allowRepair;
 static volatile boolean restoringDisk,savingDisk;
 static volatile long stopDuration;
 private String timeKey(String op){return op+"."+mode+"."+cores+"."+mem;}
 void measured(String op,long duration){
  if(duration<=0)return;
  SharedPreferences db=getSharedPreferences("timing",MODE_PRIVATE);
  String key=timeKey(op);
  long previous=db.getLong(key,0);
  db.edit().putLong(key,duration).putLong(key+".previous",previous).apply();
 }
 String remaining(){
  if(mode==0||savingDisk||restoringDisk||(!stopping&&(ubuntu||retryable)))return "";
  SharedPreferences db=getSharedPreferences("timing",MODE_PRIVATE);
  String key=timeKey(stopping?"shutdown":"ubuntu");
  long a=db.getLong(key,0),b=db.getLong(key+".previous",0);
  if(a<=0)return stopping?"Waiting for Ubuntu to close safely":"Learning this phone’s startup time";
  long elapsed=SystemClock.elapsedRealtime()-(stopping?stopAt:since);
  if(b<=0)return "Last "+(stopping?"shutdown":"Ubuntu start")+"  ·  "+clock(a);
  long high=Math.max(a,b)-elapsed,low=Math.min(a,b)-elapsed;
  return high<=0?"Taking longer than the last two runs":"Estimated time left  ·  "+clock(low)+" – "+clock(high);
 }
 private volatile boolean guestStarted,shutdownAccepted;
 static volatile boolean cooling;
 ThermalGuard heat;
 static volatile String thermalReason="";
 synchronized void dropLock(){if(lock!=null&&lock.isHeld())lock.release();}
 synchronized void coolDown(String reason){
  if(ended||cooling||live!=this)return;
  cooling=true;thermalReason=reason;Resume.clear(this);
  if(!ending&&!savingDisk&&!restoringDisk)stop(true);
  dropLock();
  alert(restoringDisk||savingDisk?"Heat alert · finishing disk operation":"Heat alert · safe shutdown requested");
 }
 static volatile int unpacked;
 org.json.JSONObject imageLayers;
 void imageLayer(String line){
  if(imageLayers==null||line.length()<15||line.charAt(12)!=':'||!line.contains("Loading layer"))return;
  String label=imageLayers.optString(line.substring(0,12),"");
  if(!label.isEmpty()&&!stage.equals(label))announce(label);
 }
 static final Set<String> packages=new HashSet<>();
 static volatile int issueSeq;
 void alert(String reason){
  if((ending&&!savingDisk&&!cooling)||reason.equals(issue))return;
  issue=reason;issueSeq++;
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel("attention","Server alerts",NotificationManager.IMPORTANCE_DEFAULT));
  PendingIntent open=PendingIntent.getActivity(this,4,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  String info=cooling?thermalReason+". Auto-restart is off. Let your phone cool before starting again.":"Last step: "+completed+". Open Spark for options.";
  nm.notify(18,new Notification.Builder(this,"attention").setSmallIcon(R.drawable.notify)
   .setCategory(Notification.CATEGORY_STATUS).setColor(cooling?0xffcf532f:0xffac7113)
   .setSubText(cooling?"Heat protection":"Needs attention")
   .setLargeIcon(android.graphics.drawable.Icon.createWithResource(this,R.drawable.spark_icon))
   .setContentTitle(reason).setContentText(info).setStyle(new Notification.BigTextStyle().bigText(info))
   .setAutoCancel(true).setContentIntent(open)
   .addAction(new Notification.Action.Builder(null,"View details",open).build()).build());
 }
 void clearAlert(){issue="";retryable=false;reasonForPause="";getSystemService(NotificationManager.class).cancel(18);}
 static volatile int mode,mem,cores,port;
 static volatile String stage="Offline";
 static volatile int percent=-1;
 static volatile long since;
 static volatile Engine live;
 static final StringBuilder lines=new StringBuilder();
 static synchronized void log(String s){
  lines.append(s).append('\n');
  if(lines.length()>9000)lines.delete(0,lines.length()-7200);
 }
 static synchronized String tail(){return lines.toString();}
 Host h;volatile Process proc;volatile HttpsURLConnection connection;
 PowerManager.WakeLock lock;
 volatile boolean ending;
 public IBinder onBind(Intent i){return null;}
 @Override public void onCreate(){
  super.onCreate();
  // Promote immediately, including paths that exit during preflight (heat,
  // memory, revoked notifications, interrupted restore or a stale boot event).
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel("engine","Server",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  startForeground(17,new Notification.Builder(this,"engine")
    .setSmallIcon(R.drawable.notify).setColor(0xff087f79).setOngoing(true)
    .setContentTitle("Checking this phone").setContentText("Checking memory, storage and heat")
    .setContentIntent(open).setProgress(0,0,true).build());
 }
 synchronized void announce(String s){
  if(ended||(ending&&!savingDisk&&!s.equals("Stopping")&&!s.equals("Waiting for shutdown")))return;
  if(stage.equals(s)&&!timeline.isEmpty())return;
  synchronized(Engine.class){stageAt=SystemClock.elapsedRealtime();if(mode>0)timeline.putIfAbsent(s,stageAt);}
  stage=s;log(s);
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel("engine","Server",NotificationManager.IMPORTANCE_LOW));
  PendingIntent home=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
  boolean busy=stopping||savingDisk||restoringDisk;
  boolean complete=!busy&&(ready||paused||s.equals("Server ready"));
  boolean attention=retryable||s.equals("Panel unavailable")||s.equals("Check existing cluster");
  String details=restoringDisk||savingDisk?"Private storage":cores+" vCPU  ·  "+mem+" MiB";
  String steps=mode==0||busy?details:
    (ubuntu?"✓ ":"○ ")+"Ubuntu"+(mode>1?(docker?"   ✓ ":"   ○ ")+"Docker":"")+(mode==3?(ready?"   ✓ ":"   ○ ")+"Dokploy":"");
  Notification.Builder note=new Notification.Builder(this,"engine").setSmallIcon(R.drawable.notify)
    .setColor(complete?0xff319953:attention?0xffac7113:0xff087f79)
    .setSubText(Host.NAMES[mode]).setCategory(Notification.CATEGORY_PROGRESS)
    .setContentTitle(s).setOngoing(true).setContentText(steps)
    .setWhen(System.currentTimeMillis()-Math.max(0,SystemClock.elapsedRealtime()-(stopping?stopAt:since)))
    .setUsesChronometer(true).setOnlyAlertOnce(true)
    .setStyle(new Notification.BigTextStyle().bigText(steps+"\nLast step: "+completed))
    .setContentIntent(home).addAction(new Notification.Action.Builder(null,"Open dashboard",home).build());
  // Let System UI animate progress without waking the device for frame updates.
  if(!complete&&!attention)note.setProgress(0,0,true);
  startForeground(17,note.build());
 }
 public synchronized int onStartCommand(Intent i,int f,int id){
  if(i!=null && "stop".equals(i.getAction())){Resume.clear(this);if(active)stop(true);else stopSelf();return START_NOT_STICKY;}
  if(active)return mode>0?START_STICKY:START_NOT_STICKY;
  boolean restoring=i==null||Resume.ACTION.equals(i.getAction());
  if(restoring)i=Resume.restore(this);
  if(i==null){stopSelf();return START_NOT_STICKY;}
  h=new Host(this);
  if(!h.signed()){stopSelf();return START_NOT_STICKY;}
  if(!h.notices()){stage="Enable notifications";stopSelf();return START_NOT_STICKY;}
  mode=i.getIntExtra("mode",0);mem=i.getIntExtra("ram",256);cores=i.getIntExtra("cpu",1);
  h.swapGiB=i.getIntExtra("swap",0);
  cooling=ThermalGuard.hot(this);
  thermalReason=cooling?ThermalGuard.reason:"";
  if(cooling){
   Resume.clear(this);ending=false;clearAlert();stage="Let the phone cool";
   alert("Heat alert · start paused");stopSelf();return START_NOT_STICKY;
  }
  restoringDisk=!restoring&&mode>0&&i.getBooleanExtra("restore",false);
  if(restoringDisk)Resume.clear(this);
  String why=restoringDisk?null:h.problem(mode,mem,cores);
  if(why!=null){stage=why;alert(why);stopSelf();return START_NOT_STICKY;}
  if(!restoring&&!restoringDisk&&mode>0)Resume.request(this,mode,mem,cores,h.swapGiB);
  cleanPoweroff=guestStarted=controls=shutdownAccepted=cleanStop=false;
  allowRepair=!restoring&&mode>0&&i.getBooleanExtra("repairCopy",false);
  if(mode>0)diskNeedsRepair=false;
  live=this;stopping=false;ended=false;active=true;ready=false;paused=false;ending=false;percent=-1;port=0;since=SystemClock.elapsedRealtime();
  ubuntu=docker=shellReady=stackChecked=false;guestIp="";unpacked=0;packages.clear();
  swapStatus=h.swapGiB==0?"Off":h.swapGiB+" GiB requested";
  stopAt=lastRun=lastStop=stopDuration=0;savingDisk=false;
  synchronized(Engine.class){timeline.clear();}
  clearAlert();completed="Device check";
  synchronized(Engine.class){lines.setLength(0);}
  announce(restoringDisk?"Verifying restore point":"Checking engine");
  lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Spark:Machine");
  lock.acquire();
  heat=new ThermalGuard(this);heat.start();
  new Thread(this::work,"SparkVM").start();return mode>0?START_STICKY:START_NOT_STICKY;
 }
 volatile boolean ended;
 void check()throws IOException{if(ending)throw new InterruptedIOException("Stopped");}
 void asset(String name,String dst,boolean gz)throws IOException{
  File t=h.file(dst+".tmp");
  try(InputStream f=getAssets().open(name);
      InputStream in=gz?new GZIPInputStream(f):f;
      OutputStream o=new FileOutputStream(t)){
    byte[] buf=new byte[65536];int n;
    while((n=in.read(buf))>0){check();o.write(buf,0,n);}
  }
  if(!t.renameTo(h.file(dst)))throw new IOException("Preparing "+name+" failed");
 }
 void download()throws Exception{
  int capacity=h.diskGiB(mode);
  boolean compact=h.compactBase();
  if(capacity<=0)throw new IOException("Insufficient storage");
  File t=h.file("ubuntu.part");
  boolean builtIn=LocalMedia.present(this);
  MessageDigest d=MessageDigest.getInstance("SHA-256");
  if(builtIn){
   announce("Preparing Ubuntu");
   try(InputStream in=getAssets().open("offline/ubuntu.img");FileOutputStream out=new FileOutputStream(t)){
    byte[] buf=new byte[262144];int read;long count=0;
    while((read=in.read(buf))!=-1){
     check();count+=read;d.update(buf,0,read);out.write(buf,0,read);percent=(int)(count*100/LENGTH);
    }
    out.getFD().sync();
   }finally{percent=-1;}
   if(t.length()!=LENGTH)throw new IOException("Incomplete built-in image");
  }
  if(t.length()>LENGTH)Host.erase(t);
  if(t.length()<LENGTH){
   announce("Downloading Ubuntu");
   HttpsURLConnection c=(HttpsURLConnection)new URL(URL_IMAGE).openConnection();connection=c;
   c.setConnectTimeout(20000);c.setReadTimeout(30000);c.setInstanceFollowRedirects(false);
   c.setRequestProperty("Accept-Encoding","identity");
   long from=t.length();
   if(from>0)c.setRequestProperty("Range","bytes="+from+"-");
   try{
    int status=c.getResponseCode();
    if(status==200)from=0;
    else if(status!=206||!String.valueOf(c.getHeaderField("Content-Range")).startsWith("bytes "+from+"-"))
     throw new IOException("Ubuntu download returned "+status);
    try(InputStream in=c.getInputStream();FileOutputStream o=new FileOutputStream(t,from>0)){
     int n;byte[] b=new byte[65536];
     while((n=in.read(b))>0){
      check();from+=n;if(from>LENGTH)throw new IOException("Image too large");o.write(b,0,n);
      percent=(int)(from*100/LENGTH);
     }
     o.getFD().sync();
    }
   }finally{c.disconnect();connection=null;percent=-1;}
  }
  if(t.length()!=LENGTH)throw new IOException("Download interrupted. Start again to resume.");
  announce("Verifying Ubuntu");
  // The APK stream is hashed as it is written. A resumed download also
  // needs the prefix from the previous run, so hash that file in full.
  if(!builtIn)try(InputStream s=new FileInputStream(t)){
   int n;byte[] b=new byte[65536];while((n=s.read(b))>0){check();d.update(b,0,n);}
  }
  if(!SHA.equalsIgnoreCase(Host.hex(d.digest()))){Host.erase(t);throw new IOException("Image checksum mismatch");}
  check();completed="Ubuntu verified";File stage=h.file("disk.tmp");
  Host.erase(stage);
  if(compact){
   announce("Compressing Ubuntu");
   Process converter=h.start("img",Arrays.asList("convert","-c","-f","qcow2","-O","qcow2","ubuntu.part","disk.tmp"));
   proc=converter;
   try{
    while(!converter.waitFor(300,TimeUnit.MILLISECONDS))check();
    if(converter.exitValue()!=0)throw new IOException("Compression failed");
    check();h.run("img","check","-q","-f","qcow2","disk.tmp");
   }finally{if(converter.isAlive())converter.destroyForcibly();proc=null;}
  }else if(!t.renameTo(stage))throw new IOException("Disk preparation failed");
  check();h.run("img","resize","-f","qcow2","disk.tmp",capacity+"G");
  if(!stage.renameTo(h.file("system.qcow2")))throw new IOException("Disk not saved");
  if(compact)Host.erase(t);
 }
 String monitor(String cmd)throws IOException{
  try(LocalSocket sock=new LocalSocket()){
   sock.connect(new LocalSocketAddress(h.file("control.sock").getPath(),LocalSocketAddress.Namespace.FILESYSTEM));
   sock.setSoTimeout(2000);InputStream in=sock.getInputStream();
   sock.getOutputStream().write((cmd+"\n").getBytes());
   if(cmd.equals("quit"))return "";
   byte[] buf=new byte[2000];StringBuilder b=new StringBuilder();
   for(int j=0;j<32;j++){int n=in.read(buf);if(n<0)break;b.append(new String(buf,0,n));if(b.indexOf("VM status:")>=0||b.indexOf("(qemu)")!=b.lastIndexOf("(qemu)"))break;}
   return b.toString();
  }
 }
 boolean control(String action){
  if(!controls||(!action.equals("shutdown")&&!action.equals("repair")))return false;
  try(LocalSocket sock=new LocalSocket()){
   sock.connect(new LocalSocketAddress(h.file("guest.sock").getPath(),LocalSocketAddress.Namespace.FILESYSTEM));
   sock.setSoTimeout(3000);
   sock.getOutputStream().write((action+"\n").getBytes("US-ASCII"));
   sock.getOutputStream().flush();
   return "accepted".equals(new BufferedReader(new InputStreamReader(sock.getInputStream())).readLine());
  }catch(IOException ignored){return false;}
 }
 synchronized void repairSetup(){
  if(!retryable||ending||ended||!controls)return;
  panelCheck=null;
  stackChecked=false;
  clearAlert();announce("Retrying setup");
  new Thread(()->{
   if(!control("repair")&&!ending&&stage.equals("Retrying setup")){
    retryable=true;announce("Setup paused");alert("Repair not acknowledged");
   }
  },"SparkRepair").start();
 }
 synchronized void stop(boolean manual){
  if(ended||ending||savingDisk||restoringDisk)return;
  if(mode>0&&manual)Resume.clear(this);
  if(stopAt==0)stopAt=SystemClock.elapsedRealtime();
  ending=stopping=true;ready=false;clearAlert();Process p=proc;
  if(manual)announce("Stopping");
  new Thread(()->{
   HttpsURLConnection c=connection;if(c!=null)c.disconnect();
   if(p!=null && p.isAlive()){
    try{
     if(mode==0||!guestStarted){
      if(mode==0)try{monitor("quit");}catch(IOException ignored){}
      if(!p.waitFor(2,TimeUnit.SECONDS))p.destroy();
     }else requestPoweroff(p,manual);
    }catch(InterruptedException ignored){Thread.currentThread().interrupt();}
   }
  }).start();
 }
 void requestPoweroff(Process p,boolean manual)throws InterruptedException{
  // Early boots may have no logind or control service yet. Never turn a
  // missed event or a slow service stop into an unconditional VM kill.
  while(p.isAlive()){
   if(!shutdownAccepted){
    shutdownAccepted=control("shutdown");
    if(!shutdownAccepted)try{monitor("system_powerdown");}catch(IOException ignored){}
   }
   if(p.waitFor(8,TimeUnit.SECONDS))return;
   if(manual)announce("Waiting for shutdown");
  }
 }
 static void send(String s){write(s.replaceAll("[\\p{Cntrl}]","")+"\r");}
 static void write(String s){
  Engine e=live;if(e==null)return;
  new Thread(()->{try{Process p=e.proc;if(p!=null&&p.isAlive()&&!e.ending){
    OutputStream o=p.getOutputStream();synchronized(o){o.write(s.getBytes("UTF-8"));o.flush();}
  }}catch(Exception ex){log("Console unavailable");}}).start();
 }
 private volatile PanelHealth panelCheck;
 synchronized void applyProbe(Process p,PanelHealth check,String status){
  if(check!=panelCheck||!stackChecked||ending||ended||!p.isAlive()||live!=this)return;
  switch(check.observe(SystemClock.elapsedRealtime(),status)){
   case ONLINE:
    ready=true;completed="Panel online";Resume.initialized(this);clearAlert();announce("Panel online");break;
   case UNAVAILABLE:
   case DELAYED:
    ready=false;retryable=true;completed="Docker verified";
    announce("Panel unavailable");alert("Dokploy hasn’t responded");break;
   default: break;
  }
 }
 void pollPanel(Process p){
  new Thread(()->{
   while(p.isAlive()&&!ending){
    try{Thread.sleep(10000);}catch(InterruptedException interrupted){return;}
    PanelHealth check=panelCheck;
    if(check==null||!stackChecked||ending||!p.isAlive())continue;
    String status=null;
    try(Socket s=new Socket()){
      s.connect(new InetSocketAddress("127.0.0.1",port),1500);
      s.setSoTimeout(ready?15000:45000);
      String request="GET / HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nConnection: close\r\n\r\n";
      s.getOutputStream().write(request.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
      status=new BufferedReader(new InputStreamReader(s.getInputStream())).readLine();
    }catch(IOException ignored){/* No HTTP response yet. */}
    applyProbe(p,check,status);
   }
  },"PanelHealth").start();
 }
 void work(){
  String result="Stopped";
  try{
   if(!h.root.isDirectory()&&!h.root.mkdirs())throw new IOException("Storage unavailable");
   if(restoringDisk){
    boolean missing=RestorePoint.missing(h);
    Host.erase(h.file("clean-exit"));
    RestorePoint.restore(h);
    diskNeedsRepair=false;
    result="Restore complete";completed=missing?"Recovered saved disk":"Previous disk saved";return;
   }
   String version=h.run("sparkvm","--version").split("\n")[0];log(version);log(h.run("img","--version").split("\n")[0]);
   check();
   if(mode>0){
    int[] existing=h.config();
    if(RestorePoint.recoveryRequired(h))throw new IOException("Restore the saved disk before starting.");
    if(existing!=null&&existing[0]!=mode)throw new IOException("Use your existing server profile");
    h.config(mode,mem,cores);
    if(!h.file("system.qcow2").exists())download();
    if(!h.file("clean-exit").isFile()){
     announce(allowRepair?"Checking a disk copy":"Checking virtual disk");
     if(DiskGuard.check(h,allowRepair))announce("Disk repaired · original saved");
    }
    if(h.file("uefi.fd").length()!=67108864){
     // Android packaging can transparently unpack .gz and strip the suffix.
     if(Arrays.asList(getAssets().list("")).contains("uefi"))asset("uefi","uefi.fd",false);
     else asset("uefi.gz","uefi.fd",true);
     if(h.file("uefi.fd").length()!=67108864)throw new IOException("Unexpected boot firmware size");
    }
    asset("seed"+mode+".iso","seed.iso",false);
    completed="Server disk ready";
   }
   check();
   Host.erase(h.file("control.sock"));Host.erase(h.file("guest.sock"));
   ArrayList<String> a=new ArrayList<>(Arrays.asList("-machine","virt","-cpu","max","-accel",cores==1?"tcg,thread=single":"tcg,thread=multi","-smp",""+cores,"-m",""+mem,"-nodefaults","-display","none","-monitor","unix:control.sock,server=on,wait=off"));
   if(mode==0){
    announce("Starting test VM");h.run("img","create","-f","qcow2","probe.qcow2","32M");
    a.addAll(Arrays.asList("-S","-drive","if=none,id=probe,file=probe.qcow2,format=qcow2","-device","virtio-blk-device,drive=probe","-nic","none"));
   }else{
    if(!LocalMedia.resolver(h))log("No device DNS available. Check your connection for online services.");
    announce("Booting Ubuntu");
    String network="user,id=n0";
    if(mode==3){
      int saved=Resume.port(this);
      try(ServerSocket s=new ServerSocket(saved,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}
      catch(BindException occupied){
       try(ServerSocket s=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=s.getLocalPort();}
      }
      Resume.port(this,port);
      network+=",hostfwd=tcp:127.0.0.1:"+port+"-:3000";
    }
    a.addAll(Arrays.asList("-bios","uefi.fd","-device","virtio-rng-device","-drive","if=none,id=d0,file=system.qcow2,format=qcow2,cache=writethrough","-device","virtio-blk-device,drive=d0","-drive","if=none,id=s0,file=seed.iso,format=raw,readonly=on","-device","virtio-blk-device,drive=s0","-netdev",network,"-device","virtio-net-device,netdev=n0,mac=52:54:00:12:34:56","-serial","stdio"));
    if(mode>1&&LocalMedia.present(this))LocalMedia.attach(this,a);
    Collections.addAll(a,"-chardev","socket,id=ctrl,path=guest.sock,server=on,wait=off",
     "-device","virtio-serial-device,id=serial0","-device","virtserialport,bus=serial0.0,chardev=ctrl,name=spark.control");
    SwapDisk.prepare(h,h.swapGiB,a);
    Host.erase(h.file("clean-exit"));
   }
   // The guest inherits a slightly lower scheduling priority. Leave the UI,
   // notifications and other apps alone. Idle CPU time stays available to the VM.
   if(mode>0)try{android.os.Process.setThreadPriority(3);}catch(RuntimeException ignored){}
   synchronized(this){check();proc=h.start("sparkvm",a);guestStarted=mode>0;}
   if(mode==0){
    for(int j=0;j<80 && proc.isAlive();j++){
     check();Thread.sleep(100);
     if(h.file("control.sock").exists()&&monitor("info status").contains("VM status:")){
      paused=true;announce("Engine verified");log("Private virtual disk and VM control channel verified. Test CPU is paused.");break;
     }
    }
    if(!paused&&proc.isAlive())throw new IOException("VM monitor did not respond");
   }
   if(mode==3)pollPanel(proc);
   try(BufferedReader r=new BufferedReader(new InputStreamReader(proc.getInputStream()))){
    String line;while((line=r.readLine())!=null){
     String s=line.replaceAll("\u001b\\[[0-9;?]*[ -/]*[@-~]","").replaceAll("[\\p{Cntrl}]","").trim();
     if(s.isEmpty())continue;
     if(!s.toLowerCase(Locale.US).matches(".*(password|token|secret|private key|authorization).*"))log(s);
     if(s.contains("ubuntu@spark:")||s.equals("SPARK_TERMINAL_READY"))shellReady=true;
     if(s.startsWith("Login timed out")||s.startsWith("spark login:"))shellReady=false;
     if(s.matches("SPARK_ADDRESS [0-9.]+"))guestIp=s.substring(14);
     if(s.equals("SPARK_UBUNTU_OK")||shellReady)ubuntu=true;
     if(s.equals("SPARK_DOCKER_OK")){docker=true;completed="Docker verified";}
     if(s.equals("SPARK_SWAP_OK "+h.swapGiB))swapStatus=h.swapGiB+" GiB active";
     if(s.equals("SPARK_SWAP_OFF"))swapStatus="Off";
     if(s.equals("SPARK_SWAP_FAILED")){swapStatus="Unavailable";alert("Swap unavailable");}
     if(s.equals("SPARK_CONTROL_READY"))controls=true;
     if(s.contains("reboot: Power down")&&mode>0)cleanPoweroff=true;
     if(s.equals("SPARK_UBUNTU_OK")&&!ending&&!timeline.containsKey("Ubuntu started"))measured("ubuntu",SystemClock.elapsedRealtime()-since);
     if(ending||ready)continue;
     if(s.contains("Ubuntu")&&stage.equals("Booting Ubuntu"))announce("Ubuntu initializing");
     if(!ubuntu&&s.contains("cloud-init[")&&s.contains("running 'init-local'"))announce("Reading phone setup");
     if(!ubuntu&&s.contains("cloud-init[")&&s.contains("running 'init'"))announce("Setting up networking");
     if(!ubuntu&&s.contains("cloud-init[")&&s.contains("running 'modules:config'"))announce("Configuring Ubuntu");
     if(!ubuntu&&s.contains("cloud-init[")&&s.contains("running 'modules:final'"))announce("Starting services");
     if(s.contains("Timed out waiting for device")&&!ubuntu){announce("Boot delayed");alert("Ubuntu device timeout");}
     if(s.equals("SPARK_UBUNTU_OK")){completed="Ubuntu started";clearAlert();packages.clear();unpacked=0;announce("Ubuntu started");}
     if(s.startsWith("Unpacking ")&&!docker&&LocalMedia.present(this)){
      String[] tokens=s.split(" ");
      if(tokens.length>=2&&packages.add(tokens[1])){
       unpacked=packages.size();announce("Unpacking "+tokens[1]);
      }
     }
     if(s.startsWith("Setting up docker-ce ")&&!docker)announce("Configuring Docker");
     if(s.equals("SPARK_REPAIR_PACKAGES"))announce("Repairing Docker packages");
     if(s.equals("SPARK_PROXY_WAIT"))announce("Waiting for routing settings");
     if(s.equals("SPARK_PROXY_REPAIR"))announce("Recovering routing settings");
     if(s.equals("SPARK_PANEL_WARMUP"))announce("Checking Dokploy health");
     if(s.equals("SPARK_CHECK_SERVICES"))announce("Checking containers");
     if(s.contains("SPARK_DOCKER_INSTALL"))announce("Installing Docker");
     if(s.equals("SPARK_NETWORK"))announce("Updating packages");
     if(s.equals("SPARK_OFFLINE"))announce("Reading built-in files");
     if(s.equals("SPARK_VERIFY_DEBS"))announce("Checking Docker files");
     if(s.equals("SPARK_LOAD_IMAGES")){
      announce("Loading app images");
      try(BufferedReader in=new BufferedReader(new InputStreamReader(getAssets().open("offline/layers.json")))){
       imageLayers=new org.json.JSONObject(in.readLine());
      }catch(Exception ignored){imageLayers=null;}
     }
     if(imageLayers!=null)imageLayer(s);
     if(s.equals("SPARK_START_PANEL"))announce("Starting Dokploy");
     if(s.startsWith("SPARK_RETRY "))announce("Retrying setup");
     if(s.equals("SPARK_DATA_FAILED"))reasonForPause="Check offline files";
     if(s.equals("SPARK_DNS_FAILED"))reasonForPause="Check internet connection";
     if(s.equals("SPARK_APT_FAILED"))reasonForPause="Docker packages need attention";
     if(s.equals("SPARK_DOCKER_FAILED"))reasonForPause="Docker did not start";
     if(s.equals("SPARK_IMAGE_FAILED"))reasonForPause="Container images need attention";
     if(s.equals("SPARK_PANEL_FAILED"))reasonForPause="Dokploy did not start";
     if(s.equals("SPARK_PROXY_BLOCKED"))reasonForPause="Check saved routing settings";
     if(s.equals("SPARK_SWARM_REVIEW")){announce("Check existing cluster");alert("Existing Docker cluster");}
     if(s.contains("SPARK_DOCKER_OK"))announce("Docker verified");
     if(s.contains("SPARK_PANEL_INSTALL"))announce("Installing Dokploy");
     if(s.equals("SPARK_STAGE_FAILED")){
      retryable=!stage.equals("Check existing cluster");
      if(retryable){announce("Setup paused");alert(reasonForPause.isEmpty()?(docker?"Dokploy setup paused":"Docker setup paused"):reasonForPause);}
     }
     if(s.equals("SPARK_FINISHED")){
      if(mode<3)Resume.initialized(this);
      announce(mode==3?"Waiting for panel":"Server ready");
      if(mode==3&&docker){panelCheck=new PanelHealth(SystemClock.elapsedRealtime());stackChecked=true;}
     }
     if(s.contains("ubuntu@spark")&&stage.equals("Ubuntu initializing"))announce("Console online");
    }
   }
   int exit=proc.waitFor();
   if(exit==0&&cleanPoweroff&&mode>0){
    cleanStop=true;Resume.clear(this);ready=false;
    stopDuration=stopAt==0?0:SystemClock.elapsedRealtime()-stopAt;
    measured("shutdown",stopDuration);
    h.file("clean-exit").createNewFile();
    if(!cooling){
     savingDisk=true;completed="Ubuntu shut down";announce("Saving restore point");
     try{RestorePoint.save(h);result="Server stopped";completed="Restore point saved";}
     catch(Exception copy){log("Restore point: "+copy.getMessage());result="Stopped · backup unavailable";alert("Could not save a new restore point");}
    }
   }else if(mode>0&&ending)result="Stopped · disk check required";
   if(!ending){if(mode!=0)Resume.clear(this);result=exit==0?"Server stopped":"Engine exited ("+exit+")";if(exit!=0)alert(result);}
  }catch(DiskGuard.RepairNeeded needs){Resume.clear(this);diskNeedsRepair=true;result="Disk repair available";log(needs.getMessage());}
  catch(Exception e){if(!ending){if(mode!=0)Resume.clear(this);result=restoringDisk?"Restore paused":"Check console";log(e.getClass().getSimpleName()+" · "+e.getMessage());alert("Stopped during "+stage);}}
  finally{
   if(proc!=null&&proc.isAlive()){
    if(guestStarted){
     if(!ending)stop(true);
     while(proc.isAlive())try{proc.waitFor();}catch(InterruptedException ignored){}
    }else proc.destroyForcibly();
   }
   ended=true;
   lastRun=SystemClock.elapsedRealtime()-since;
   lastStop=stopDuration;
   if(mode>0&&(proc==null||!proc.isAlive()))try{Host.erase(h.file("swap.raw"));}catch(IOException ignored){}
   try{Host.erase(h.file("control.sock"));Host.erase(h.file("guest.sock"));Host.erase(h.file("probe.qcow2"));}catch(Exception ignored){}
   dropLock();
   if(cooling&&!restoringDisk){
    result=guestStarted&&!cleanStop?"Stopped · disk check required":"Stopped to cool down";
    alert(guestStarted&&!cleanStop?"Heat alert · stopped, disk check required":"Spark stopped for heat protection");
   }
   log(result);stage=result;percent=-1;ready=false;paused=false;
   new Handler(Looper.getMainLooper()).post(()->{active=false;stopping=savingDisk=restoringDisk=false;live=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
  }
 }
 boolean cleanPoweroff;
 public void onDestroy(){if(heat!=null)heat.close();if(!ended&&live==this)stop(false);super.onDestroy();}
}
