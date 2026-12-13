package com.falconova.spark;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.lang.Process;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Host {
 static final long GB=1L<<30, MB=1L<<20;
 static final String[] NAMES={"Engine check","Ubuntu","Ubuntu + Docker","Full stack"};
 static final String[] DETAILS={"Local test without a download","Linux console","Linux and container engine","Ubuntu, Docker and Dokploy"};
 static final int[] MIN={256,512,1536,2048};
 int swapGiB;
 private long lowMemoryThreshold;
 private boolean constrained;
 int memoryLimit(){return total>=10*GB?8192:total>=8*GB?6144:4096;}
 int cpuLimit(){return Policy.cpuLimit(cores);}
 int reserveMiB(int mode){return Policy.reserve(mode,total,lowMemoryThreshold);}
 long requiredRam(int mode,int selectedMiB){return Policy.requiredRam(mode,selectedMiB,reserveMiB(mode));}
 long minRam(int mode){return requiredRam(mode,MIN[mode]);}
 int recommended(int mode){return Policy.ram(mode,total,available,reserveMiB(mode));}
 int recommendedCpus(int mode){return Policy.cpus(mode,cores,total,available,reserveMiB(mode),constrained);}
 // Pure launch-time policy. QEMU can schedule fewer runnable threads than
 // the selected vCPU count, but changing that count requires a fresh launch.
 static final class Policy {
  private static final int[] TARGET_RAM={256,1536,2560,4096};
  private static final int[] TARGET_CPUS={1,2,3,4};

  static int cpuLimit(int cores){return Math.max(1,Math.min(4,cores));}
  static long requiredRam(int mode,int selectedMiB,int reserveMiB){
   return (Math.max(MIN[mode],selectedMiB)+(long)reserveMiB)*MB;
  }
  static int reserve(int mode,long total,long threshold){
   if(mode==0)return 128;
   // Leave at least Android's low-memory threshold plus QEMU overhead.
   int floor=mode==1&&total<=2*GB?256:384;
   return Math.max(floor,(int)((threshold+MB-1)/MB)+128);
  }
  static int budget(long total,long available,int reserve){
   // Automatic sizing leaves extra room on larger devices for other apps.
   long headroom=Math.max(reserve,Math.min(1536,total/MB/8));
   return (int)Math.max(0,Math.min(total/MB/2,available/MB-headroom));
  }
  static int ram(int mode,long total,long available,int reserve){
   int fit=budget(total,available,reserve)/256*256;
   // An infeasible profile displays its floor. problem() blocks the launch.
   return Math.max(MIN[mode],Math.min(TARGET_RAM[mode],fit));
  }
  static int cpus(int mode,int cores,long total,long available,int reserve,boolean constrained){
   if(mode==0||constrained)return 1;
   int usable=budget(total,available,reserve);
   int fit=usable>=3072?4:usable>=2560?3:usable>=1280?2:1;
   return Math.max(1,Math.min(Math.min(cores/2,fit),TARGET_CPUS[mode]));
  }
  static int storageReserve(int mode,long capacity,int swap,boolean existing){
   if(mode==0)return 1;
   int floor=existing||swap>0?2:RESERVE[mode];
   return Math.max(floor,(int)Math.min(4,capacity/(32*GB)));
  }
 }
 // The pinned Ubuntu image is 3.5 GiB before its first boot. Leave room
 // outside the sparse guest disk for firmware, staging and Android.
 private static final int[] DISK_MIN={0,4,8,16}, DISK_MAX={0,8,16,32}, RESERVE={1,1,2,2};
 final Context c;
 final File root;
 long total,available,free,capacity;
 final int cores=Runtime.getRuntime().availableProcessors();
 final String abi=Build.SUPPORTED_ABIS[0];
 final String model=(Build.MODEL.toLowerCase(Locale.US).startsWith(Build.MANUFACTURER.toLowerCase(Locale.US))?"":Build.MANUFACTURER+" ")+Build.MODEL;
 Host(Context context){c=context.getApplicationContext();root=new File(c.getNoBackupFilesDir(),"machine");refresh();}
 void refresh(){
  ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
  ActivityManager manager=c.getSystemService(ActivityManager.class);
  manager.getMemoryInfo(m);
  total=m.totalMem;available=m.availMem;
  lowMemoryThreshold=m.threshold;
  PowerManager power=c.getSystemService(PowerManager.class);
  constrained=m.lowMemory||manager.isLowRamDevice()||power.isPowerSaveMode()
    ||(Build.VERSION.SDK_INT>=29&&power.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_MODERATE);
  StatFs fs=new StatFs(c.getFilesDir().getPath());free=fs.getAvailableBytes();capacity=fs.getTotalBytes();
 }
 File file(String path){return new File(root,path);}
 static String size(long n){return String.format(Locale.US,n>=GB?"%.1f GiB":"%.0f MiB",n>=GB?(double)n/GB:(double)n/MB);}
 static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte e:b)s.append(String.format(Locale.US,"%02X",e));return s.toString();}
 boolean signed(){
  try{
   PackageManager pm=c.getPackageManager();android.content.pm.Signature[] ss;
   if(Build.VERSION.SDK_INT>=28)ss=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES).signingInfo.getApkContentsSigners();
   else ss=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNATURES).signatures;
   return ss.length==1 && (BuildConfig.DEBUG || BuildConfig.CERT.equals(hex(MessageDigest.getInstance("SHA-256").digest(ss[0].toByteArray()))));
  }catch(Exception e){return false;}
 }
 int minFreeGiB(int mode){
  if(mode==0)return RESERVE[0];
  boolean existing=file("system.qcow2").exists();
  return (existing?0:DISK_MIN[mode])+Policy.storageReserve(mode,capacity,swapGiB,existing)+swapGiB;
 }
 int diskGiB(int mode){
  if(mode==0)return 0; // The engine probe uses a separate 32 MiB scratch disk.
  File disk=file("system.qcow2");
  if(!disk.exists()){
   long usable=free/GB-Policy.storageReserve(mode,capacity,swapGiB,false)-swapGiB;
   return usable<DISK_MIN[mode]?0:(int)Math.min(usable,DISK_MAX[mode]);
  }
  // qcow2 stores virtual size as a big-endian uint64 at offset 24.
  // Never infer capacity from allocated bytes or resize an existing disk.
  try(RandomAccessFile in=new RandomAccessFile(disk,"r")){
   if(in.readInt()!=0x514649fb)return 0;
   int version=in.readInt();
   if((version!=2&&version!=3)||in.length()<(version==2?72:104))return 0;
   in.seek(24);
   long bytes=in.readLong();
   if(bytes<=0||bytes%GB!=0||bytes>Integer.MAX_VALUE*GB)return 0;
   return (int)(bytes/GB);
  }catch(IOException e){return 0;}
 }
 boolean compactBase(){
  return !LocalMedia.present(c)&&free-swapGiB*GB<24*GB&&!file("system.qcow2").exists();
 }
 boolean notices(){
  NotificationManager nm=c.getSystemService(NotificationManager.class);
  if(!nm.areNotificationsEnabled())return false;
  for(String id:new String[]{"attention","engine"}){
   NotificationChannel channel=nm.getNotificationChannel(id);
   if(channel!=null&&channel.getImportance()==NotificationManager.IMPORTANCE_NONE)return false;
  }
  return true;
 }
 String problem(int mode,int mem,int cpus){
  if(mode<0||mode>3||cpus<1||cpus>cpuLimit())return "Invalid configuration";
  if(mode>0&&swapGiB!=0&&swapGiB!=2&&swapGiB!=4&&swapGiB!=8)return "Invalid swap size";
  if(!new File(c.getApplicationInfo().nativeLibraryDir,"libsparkvm.so").canExecute()) return "No engine for this CPU";
  if(mode>0&&RestorePoint.recoveryRequired(this))return "The server disk is missing. Check Recovery on the dashboard.";
  int needed=minFreeGiB(mode);
  if(free<needed*GB)return "At least "+needed+" GiB of free storage required";
  if(mode>0&&diskGiB(mode)==0)return "Cannot read the saved virtual disk capacity";
  if(mem<MIN[mode]||mem>memoryLimit()||requiredRam(mode,mem)>available)return "Close apps to free more RAM";
  return null;
 }
 int[] config(){
  try(DataInputStream s=new DataInputStream(new FileInputStream(file("config")))){
   int m=s.readInt(),ram=s.readInt(),cpu=s.readInt();
   if(m<1||m>3||ram<MIN[m]||ram>8192||cpu<1||cpu>4||s.read()!=-1)return null;
   return new int[]{m,ram,cpu};
  }
  catch(IOException e){return null;}
 }
 void config(int mode,int mem,int cpus)throws IOException{
  try(DataOutputStream d=new DataOutputStream(new FileOutputStream(file("config.tmp")))){
   d.writeInt(mode);d.writeInt(mem);d.writeInt(cpus);
  }
  if(!file("config.tmp").renameTo(file("config")))throw new IOException("Cannot save settings");
 }
 static void erase(File f)throws IOException {
  if(!f.exists())return;
  if(f.isDirectory() && f.getCanonicalPath().equals(f.getAbsolutePath())){
   File[] list=f.listFiles();if(list!=null)for(File x:list)erase(x);
  }
  if(!f.delete())throw new IOException("Cannot remove "+f.getName());
 }
 Process start(String lib,List<String> args)throws IOException{
  File home=new File(c.getApplicationInfo().nativeLibraryDir);
  List<String> cmd=new ArrayList<>();cmd.add(new File(home,"lib"+lib+".so").getPath());cmd.addAll(args);
  ProcessBuilder b=new ProcessBuilder(cmd).redirectErrorStream(true).directory(root);
  Map<String,String> env=b.environment();env.put("LD_LIBRARY_PATH",home.getPath());
  env.put("HOME",root.getPath());env.put("TMPDIR",root.getPath());env.put("XDG_CACHE_HOME",root.getPath());
  return b.start();
 }
 String run(String lib,String... a)throws Exception{
  Process p=start(lib,Arrays.asList(a));
  try {
   if(!p.waitFor(25,TimeUnit.SECONDS))throw new IOException("Engine check timed out");
   byte[] buf=new byte[2048];int n=p.getInputStream().read(buf);
   String s=n>0?new String(buf,0,n).trim():"";
   if(p.exitValue()!=0)throw new IOException("Engine failed · "+s);
   return s;
  }finally{if(p.isAlive())p.destroyForcibly();}
 }
}
