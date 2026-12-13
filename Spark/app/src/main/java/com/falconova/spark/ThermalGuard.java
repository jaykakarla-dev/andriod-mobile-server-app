package com.falconova.spark;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/** Android's thermal envelope is relative to severe throttling, not Celsius. */
final class ThermalGuard {
    static final float LIMIT=.30f;
    static volatile float load=Float.NaN;
    private static long nextRead;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Engine engine;
    private final PowerManager pm;
    private Runnable unregister;
    private boolean closed;
    ThermalGuard(Engine service){engine=service;pm=service.getSystemService(PowerManager.class);}

    // A conservative app policy, never a claim about a battery's rated limit.
    static final int BATTERY_LIMIT=400;
    static volatile String reason="";
    static String evaluate(float fraction,int status,boolean batteryHot,int tenths){
        if(batteryHot)return "Android reported battery overheating";
        if(status>=PowerManager.THERMAL_STATUS_MODERATE)return "Android reported thermal stress";
        if(Float.isFinite(fraction)&&fraction>=LIMIT)return "Thermal load reached Spark’s 30% limit";
        if(tenths>=BATTERY_LIMIT)return "Battery reached Spark’s 40 °C limit";
        if((!Float.isFinite(fraction)||fraction<=0)&&tenths==Integer.MIN_VALUE&&status<0)
            return "Temperature monitoring unavailable";
        return "";
    }
    private static synchronized float sample(PowerManager pm){
        long now=SystemClock.elapsedRealtime();
        if(now>=nextRead){
            nextRead=now+10500;
            load=Float.NaN;
            if(Build.VERSION.SDK_INT>=30)try{load=pm.getThermalHeadroom(0);}catch(RuntimeException ignored){}
        }
        return load;
    }
    static boolean hot(Context context){
        PowerManager pm=context.getSystemService(PowerManager.class);
        int status=-1;
        if(Build.VERSION.SDK_INT>=29)try{status=pm.getCurrentThermalStatus();}catch(RuntimeException ignored){}
        Intent b=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        boolean high=b!=null&&b.getIntExtra(BatteryManager.EXTRA_HEALTH,0)==BatteryManager.BATTERY_HEALTH_OVERHEAT;
        int t=b==null?Integer.MIN_VALUE:b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
        reason=evaluate(sample(pm),status,high,t);
        return !reason.isEmpty();
    }
    private void poll(){
        if(closed||engine.ended||engine.ending||Engine.live!=engine)return;
        if(hot(engine))engine.coolDown(reason);
        else ui.postDelayed(this::poll,2500);
    }
    void start(){
        if(Build.VERSION.SDK_INT>=29)try{
            PowerManager.OnThermalStatusChangedListener listener=status->{
                if(!closed&&status>=PowerManager.THERMAL_STATUS_MODERATE)engine.coolDown("Android reported thermal stress");
            };
            pm.addThermalStatusListener(listener);
            unregister=()->pm.removeThermalStatusListener(listener);
        }catch(RuntimeException ignored){}
        ui.postDelayed(this::poll,2500);
    }
    void close(){
        closed=true;ui.removeCallbacksAndMessages(null);
        if(unregister!=null)try{unregister.run();}catch(RuntimeException ignored){}
        unregister=null;
    }
}
