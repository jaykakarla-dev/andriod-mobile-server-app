package com.falconova.spark;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** Keep timestamps only. No trace, account information or terminal content. */
public final class CrashRecord extends Application {
    private static SharedPreferences data(Context c){return c.getSharedPreferences("interruptions",MODE_PRIVATE);}
    @Override public void onCreate(){
        super.onCreate();
        Thread.UncaughtExceptionHandler androidHandler=Thread.getDefaultUncaughtExceptionHandler();
        if(androidHandler!=null)Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{data(this).edit().putLong("crash",System.currentTimeMillis()).commit();}
            catch(Throwable ignored){}
            finally{androidHandler.uncaughtException(thread,error);}
        });
    }
    static long unseen(Context c){
        SharedPreferences state=data(c);
        long latest=state.getLong("crash",0);
        if(Build.VERSION.SDK_INT>=30)try{
            for(ApplicationExitInfo x:c.getSystemService(ActivityManager.class)
                    .getHistoricalProcessExitReasons(c.getPackageName(),0,12)){
                if(!c.getPackageName().equals(x.getProcessName()))continue;
                if(x.getReason()==ApplicationExitInfo.REASON_CRASH||x.getReason()==ApplicationExitInfo.REASON_CRASH_NATIVE)
                    latest=Math.max(latest,x.getTimestamp());
            }
        }catch(RuntimeException ignored){}
        return latest>state.getLong("seen",0)?latest:0;
    }
    static void seen(Context c,long timestamp){data(c).edit().putLong("seen",timestamp).apply();}
}
