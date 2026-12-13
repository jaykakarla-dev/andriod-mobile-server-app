package com.falconova.spark;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.util.Locale;

/** Local-only dashboard. Starting a guest always requires an explicit review. */
public final class MainActivity extends Activity {
    int WHITE,MUTED,LIME,AQUA,LILAC,RED,INK;
    boolean light,unlocked;
    SparkGate gate;
    Art background;
    void palette(boolean day){
        light=day;
        WHITE=day?0xff10263b:0xfff3f7ff; MUTED=day?0xff43576c:0xffb6c4d5;
        LIME=day?0xff146140:0xffa3f477; AQUA=day?0xff00675f:0xff7ee6de;
        LILAC=day?0xff57419e:0xffc6b7ff; RED=day?0xffa4243a:0xffffafae;
        INK=day?0xffffffff:0xff10271f;
        getWindow().getDecorView().setSystemUiVisibility(day?View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR:0);
    }
    void switchTheme(){
        if(gate!=null&&gate.busy)return;
        prefs().edit().putBoolean("light",!light).apply();
        palette(!light);
        frame.removeView(background);
        background=new Art(this,0,light);
        frame.addView(background,0,new FrameLayout.LayoutParams(FULL,FULL));
        if(unlocked)show(page);else gate.render();
    }
    TextView themeButton(){
        TextView v=button(light?"☾  Dark":"☀  Light",false,this::switchTheme);
        v.setContentDescription(light?"Use dark mode":"Use light mode");
        v.setMinHeight(dp(48));pad(v,14,7);v.setTextSize(14);return v;
    }
    void enter(){
        if(!trusted||splash||isDestroyed()||isFinishing())return;
        if(!unlocked)gate.render();else show(page);
        ui.removeCallbacks(ticker);if(visible)ticker.run();
    }
    void lock(){
        if(!trusted||gate==null)return;
        unlocked=false;preparing=false;previous="";
        gate.invalidateSession();
        if(warningDialog!=null)warningDialog.dismiss();
        if(command!=null)command.setText("");
        if(output!=null)output.setText("");
        if(!splash){shell.removeAllViews();shell.setVisibility(View.INVISIBLE);}
        ui.removeCallbacks(ticker);
    }
    static final int FULL=-1, AUTO=-2, HOME=0, REVIEW=1, CONSOLE=2, ABOUT=3, PICK=4, CHECKS=5;
    static final String GITHUB="https://github.com/jaykakarla-dev";
    static final String CREDIT="Created by Jay Kakarla · Falconova";
    final Handler ui=new Handler(Looper.getMainLooper());
    Host host;
    FrameLayout frame;
    LinearLayout shell,body;
    ScrollView scroll;
    TextView headline,subhead,problem,memory,space,output,ramValue,cpuValue,go,chip;
    TextView progress,sendKey,footer,storagePlan,phaseList,currentTime,repair,stopButton;
    TextView temperature,storageCheck,memoryCheck,heatCheck;
    LinearLayout upfront;
    TextView fitTitle,fitHint,fitAction;
    final TextView[] needRam=new TextView[4],needSpace=new TextView[4];
    final TextView[] optionState=new TextView[4];
    TextView cpuMinus,cpuPlus,ramMinus,ramPlus;
    boolean examinedCrash;
    AlertDialog warningDialog;
    long sensorRefresh;
    String tempLabel="Battery temperature unavailable";
    int seenIssue;
    EditText command;
    String previous="";
    Meter memoryBar,diskBar;
    int page,mode=1,ram,cpus;
    boolean trusted,splash,lastActive,lastReady,lastStopping,visible;
    long requestTime;
    boolean preparing,offline;
    boolean balanced=true;
    void ask(String title,String detail,Runnable yes){
        if(!unlocked||isFinishing()||isDestroyed())return;
        sheet(title,detail,"Yes",yes,null,false,null);
    }
    void navigate(int dest){
        show(dest);
    }
    void back(){
        if(!unlocked||page==HOME){lock();moveTaskToBack(true);return;}
        if(page==CHECKS){show(REVIEW);return;}
        navigate(page==REVIEW&&host.config()==null?PICK:HOME);
    }
    boolean notificationGate(){
        if(host.notices())return true;
        boolean request=Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
            &&(!prefs().getBoolean("asked",false)||shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS));
        ask(request?"Allow server notifications?":"Open notification settings?",
            "Spark needs notifications for progress, errors and shutdown. Enable both Server and Server alerts, then return to Spark.",()->{
             if(request){
                prefs().edit().putBoolean("asked",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},2);
             }else{
                try{startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));}
                catch(ActivityNotFoundException ex){Toast.makeText(this,"Open Settings › Apps › Spark › Notifications.",Toast.LENGTH_LONG).show();}
             }
            });
        return false;
    }
    SharedPreferences prefs(){return getSharedPreferences("startup",MODE_PRIVATE);}
    boolean autoPrep(){return prefs().getBoolean("auto",false);}
    final Runnable ticker=new Runnable(){
        public void run(){
            if(!visible || !trusted || splash)return;
            if(!unlocked){gate.tick();ui.postDelayed(this,1000);return;}
            refresh();
            ui.postDelayed(this,1000);
        }
    };

    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    int dim(int n){return n<0?n:dp(n);}
    LinearLayout.LayoutParams params(int w,int h,int above){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dim(w),dim(h));
        p.topMargin=dp(above);return p;
    }
    <T extends View>T add(LinearLayout root,T child,int w,int h,int top){
        root.addView(child,params(w,h,top));return child;
    }
    <T extends View>T fill(LinearLayout row,T child){
        row.addView(child,new LinearLayout.LayoutParams(0,AUTO,1));return child;
    }
    LinearLayout box(boolean row){
        LinearLayout result=new LinearLayout(this);
        result.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        result.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.START);
        return result;
    }
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);
        v.setTextColor(color);v.setIncludeFontPadding(false);
        v.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    TextView line(LinearLayout into,String text,int size,int color,int top){
        return add(into,label(text,size,color,size>=17),FULL,AUTO,top);
    }
    GradientDrawable surface(int a,int b,int r,int edge){
        GradientDrawable shape=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        shape.setCornerRadius(dp(r));shape.setStroke(dp(1),edge);return shape;
    }
    void link(View v,Runnable click){
        v.setFocusable(true);v.setClickable(true);
        v.setOnClickListener(it->click.run());
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x48b7d7f7),null,surface(WHITE,WHITE,16,WHITE)));
        v.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            public void onInitializeAccessibilityNodeInfo(View view,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName(Button.class.getName());
            }
        });
    }
    TextView button(String title,boolean prime,Runnable click){
        TextView v=label(title,15,prime?INK:WHITE,true);v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(50));pad(v,8,10);
        v.setBackground(light?(prime?surface(0xff087462,0xff065851,17,0xff086856):surface(0xd9ffffff,0xe3eaf2f7,17,0x408299aa)):
            prime?surface(0xffb2fa82,0xff77deab,17,0x90d8ffbb):surface(0x80304760,0x80213550,17,0x537b9bad));
        if(prime)v.setElevation(dp(5));
        link(v,click);return v;
    }
    ColorStateList controlTint(){
        return new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{AQUA,MUTED});
    }
    void styleField(EditText v){
        v.setTextColor(WHITE);v.setHintTextColor(MUTED);v.setMinHeight(dp(52));pad(v,14,12);
        v.setHighlightColor(0x5543cbb9);
        if(Build.VERSION.SDK_INT>=29)v.setTextCursorDrawable(new ColorDrawable(AQUA));
        v.setOnFocusChangeListener((view,focus)->view.setBackground(light?
            surface(0xffffffff,0xfff7fbfc,14,focus?AQUA:0xffb2c9d2):
            surface(0xff0c1d2e,0xff122438,14,focus?AQUA:0xff40566b)));
        v.getOnFocusChangeListener().onFocusChange(v,false);
    }
    LinearLayout card(int top){
        LinearLayout c=add(body,box(false),FULL,AUTO,top);
        pad(c,16,16);c.setBackground(light?surface(0xfaffffff,0xeef3f9fe,23,0x4274aab2):surface(0xd1243548,0xbf162432,23,0x304ee4d8));
        c.setElevation(dp(5));return c;
    }
    void split(LinearLayout into,View a,View b){
        LinearLayout row=add(into,box(true),FULL,AUTO,12);
        fill(row,a);add(row,new Space(this),10,1,0);fill(row,b);
    }
    void tag(LinearLayout into,String name,int color){
        TextView t=line(into,name,11,color,0);t.setLetterSpacing(.14f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
    }
    class Meter extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color;
        float value;
        Meter(int color){super(MainActivity.this);this.color=color;}
        void set(float ratio){value=Math.max(0,Math.min(1,ratio));invalidate();}
        @Override protected void onDraw(Canvas c){
            float h=getHeight(),w=getWidth();p.setColor(light?0x2018394c:0x24ffffff);
            c.drawRoundRect(0,0,w,h,h,h,p);p.setColor(color);
            c.drawRoundRect(0,0,w*value,h,h,h,p);
        }
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        host=new Host(this);trusted=host.signed();offline=LocalMedia.present(this);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,()->{if(!splash&&trusted)back();else finish();});
        host.swapGiB=prefs().getInt("swap",0);
        Window w=getWindow();
        palette(prefs().getBoolean("light",false));
        if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false);
        if(Build.VERSION.SDK_INT>=30)w.setDecorFitsSystemWindows(false);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        frame=new FrameLayout(this);
        background=new Art(this,0,light);
        frame.addView(background,new FrameLayout.LayoutParams(FULL,FULL));
        shell=box(false);
        frame.addView(shell,new FrameLayout.LayoutParams(FULL,FULL,Gravity.CENTER_HORIZONTAL));
        frame.setOnApplyWindowInsetsListener((v,insets)->{
            int left=insets.getSystemWindowInsetLeft(),right=insets.getSystemWindowInsetRight();
            int extra=Math.max(0,(v.getWidth()-left-right-dp(590))/2);
            shell.setPadding(left+extra,insets.getSystemWindowInsetTop(),right+extra,insets.getSystemWindowInsetBottom());
            return insets;
        });
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol)v.requestApplyInsets();});
        setContentView(frame);
        if(!trusted){
            shell.setGravity(Gravity.CENTER);
            add(shell,new Art(this,2,light),148,65,0);
            TextView e=line(shell,"Signature mismatch\nFor your protection, Spark is disabled.",17,RED,20);
            e.setGravity(Gravity.CENTER);return;
        }
        gate=new SparkGate(this);
        if(state!=null){
            mode=state.getInt("mode",1);ram=state.getInt("ram");cpus=state.getInt("cpus");
            balanced=state.getBoolean("balanced",true);
            page=state.getInt("page");host.swapGiB=state.getInt("swap",host.swapGiB);
        }
        if(state==null && !Engine.active && !autoPrep() && ValueAnimator.areAnimatorsEnabled()){
            splash=true;shell.setGravity(Gravity.CENTER);
            add(shell,new Art(this,3,light),213,195,0);
            add(shell,new Art(this,2,light),164,64,4).setContentDescription("Spark");
            add(shell,label(CREDIT,14,AQUA,true),AUTO,AUTO,18);
            ui.postDelayed(()->{splash=false;if(visible)enter();},1100);
        }
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putInt("mode",mode);b.putInt("ram",ram);
        b.putInt("swap",host.swapGiB);b.putBoolean("balanced",balanced);
        b.putInt("cpus",cpus);b.putInt("page",page);
    }
    @Override protected void onResume(){
        super.onResume();visible=true;ui.removeCallbacks(ticker);
        if(trusted&&!splash&&!unlocked&&!gate.rendered)enter();else ticker.run();
    }
    @Override protected void onUserLeaveHint(){lock();super.onUserLeaveHint();}
    @Override protected void onPause(){
        visible=false;ui.removeCallbacks(ticker);
        if(!getSystemService(PowerManager.class).isInteractive())lock();
        if(Build.VERSION.SDK_INT<33)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        super.onPause();
    }
    @Override protected void onPostResume(){
        super.onPostResume();
        if(Build.VERSION.SDK_INT<33)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    @Override protected void onStop(){lock();super.onStop();}
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override public void onBackPressed(){
        if(trusted && !splash)back();else super.onBackPressed();
    }
    void external(String url){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(ActivityNotFoundException e){Toast.makeText(this,"No web browser installed",Toast.LENGTH_LONG).show();}
    }
    void show(int destination){
        if(!unlocked||!trusted)return;
        shell.setVisibility(View.VISIBLE);
        page=destination;host.refresh();lastActive=Engine.active;lastReady=Engine.ready;lastStopping=Engine.stopping;
        shell.removeAllViews();shell.setGravity(Gravity.START);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);scroll.setFillViewport(true);
        shell.addView(scroll,new LinearLayout.LayoutParams(FULL,0,1));
        body=box(false);body.setPadding(dp(18),dp(12),dp(18),dp(10));scroll.addView(body);
        LinearLayout top=box(true);
        pad(top,18,3);shell.addView(top,0,params(FULL,AUTO,0));
        if(page==HOME){
            add(top,new Art(this,2,light),114,48,0).setContentDescription("Spark");
            fill(top,new Space(this));
            add(top,themeButton(),AUTO,AUTO,0);
        }else{
            TextView back=add(top,label(page==CHECKS||page==REVIEW&&host.config()==null?"←   Back":"←   Dashboard",15,AQUA,true),AUTO,AUTO,0);
            back.setMinHeight(dp(48));link(back,this::back);
            fill(top,new Space(this));add(top,new Art(this,2,light),78,35,0).setContentDescription("Spark");
        }
        LinearLayout bar=add(shell,box(true),FULL,AUTO,0);pad(bar,18,2);
        bar.setBackgroundColor(light?0xecf8fbff:0xe40c1523);
        footer=fill(bar,label("",12,AQUA,true));footer.setMinHeight(dp(48));
        TextView by=add(bar,label(page==ABOUT?"Dashboard  →":"About Spark  ›",14,WHITE,true),AUTO,AUTO,0);
        by.setMinHeight(dp(48));pad(by,6,10);
        link(by,()->navigate(page==ABOUT?HOME:ABOUT));
        if(page==HOME)dashboard();
        else if(page==PICK)pick();
        else if(page==REVIEW)review();
        else if(page==CHECKS)checks();
        else if(page==CONSOLE)console();
        else about();
        refresh();
    }

    void dashboard(){
        LinearLayout hero=add(body,box(true),FULL,AUTO,12);
        hero.setBackground(light?surface(0xffd3f6e9,0xffe9e6ff,26,0x7394c8cb):surface(0xd5244951,0xbf1b2443,26,0x5376c8c9));hero.setElevation(dp(6));
        hero.setPadding(dp(16),dp(12),dp(5),dp(12));
        LinearLayout left=fill(hero,box(false));
        tag(left,lastActive?"LOCAL SESSION":offline?"OFFLINE INSTALL":"ON THIS DEVICE",AQUA);
        headline=line(left,"",24,WHITE,8);headline.setLetterSpacing(-.025f);
        headline.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        subhead=line(left,"",13,MUTED,7);
        add(hero,new Art(this,1,light),getResources().getConfiguration().screenWidthDp<345?99:127,126,0);
        upfront=null;
        if(!lastActive){
            upfront=add(body,box(false),FULL,AUTO,12);pad(upfront,15,13);
            upfront.setBackground(light?surface(0xfffff3f3,0xfffff7f5,19,0xffecadb3):surface(0xff3a202b,0xff2b1a24,19,0xaae6757b));
            fitTitle=line(upfront,"",17,RED,0);
            fitHint=line(upfront,"",14,WHITE,5);
            int[] saved=host.config();
            fitRow(0,"Minimum free","RAM","Storage");
            for(int i=3;i>=1;i--)if(saved==null||saved[0]==i)
                fitRow(i,Host.NAMES[i],"","");
            fitAction=line(upfront,"",13,MUTED,10);
        }
        if(lastActive&&Engine.mode>0){
            LinearLayout session=card(12);
            tag(session,"LIVE ACTIVITY",AQUA);
            progress=line(session,"",14,WHITE,8);
            progress.setLineSpacing(dp(4),1);
        }
        LinearLayout resources=card(14);
        LinearLayout head=add(resources,box(true),FULL,AUTO,0);
        fill(head,label(host.model,16,WHITE,true));
        chip=add(head,label("",12,LIME,true),AUTO,AUTO,0);
        line(resources,host.cores+" CPU cores   ·   "+host.abi+"   ·   Android "+Build.VERSION.RELEASE,13,MUTED,6);
        LinearLayout row=add(resources,box(true),FULL,AUTO,16);
        LinearLayout a=fill(row,box(false));add(row,new Space(this),17,1,0);LinearLayout b=fill(row,box(false));
        line(a,"Available RAM",12,MUTED,0);line(b,"Free storage",12,MUTED,0);
        memory=line(a,"",17,WHITE,4);space=line(b,"",17,WHITE,4);
        memoryBar=add(a,new Meter(LILAC),FULL,5,9);diskBar=add(b,new Meter(AQUA),FULL,5,9);
        line(a,"of "+Host.size(host.total),12,MUTED,6);line(b,"of "+Host.size(host.capacity),12,MUTED,6);
        temperature=line(resources,"",13,AQUA,10);
        repair=stopButton=null;
        if(!lastActive){
            int[] old=host.config();
            if(old!=null)mode=old[0];
            go=add(body,button(old==null?"Set up a server   →":"Review & start server   →",true,()->{
                int[] saved=host.config();
                if(RestorePoint.recoveryRequired(host)){
                    if(saved!=null&&RestorePoint.exists(host))recoverMissing(saved);
                    return;
                }
                if(saved==null)navigate(PICK);
                else choose(saved[0]);
            }),FULL,AUTO,18);
            split(body,button("Engine check",false,()->approve(0,256,1)),button("Console",false,()->navigate(CONSOLE)));
            problem=line(body,"",13,MUTED,12);problem.setGravity(Gravity.CENTER);
            if(old!=null||RestorePoint.recoveryRequired(host)){
                LinearLayout recovery=card(12);
                tag(recovery,"RECOVERY",LILAC);
                if(RestorePoint.recoveryRequired(host)){
                    line(recovery,"Your active server disk is missing. Spark has kept your saved files.",14,RED,8);
                    if(old!=null&&RestorePoint.exists(host)){
                        String when=android.text.format.DateUtils.formatDateTime(this,host.file("restore.point").lastModified(),
                            android.text.format.DateUtils.FORMAT_SHOW_DATE|android.text.format.DateUtils.FORMAT_SHOW_TIME);
                        line(recovery,"Restore point  ·  "+when,14,WHITE,9);
                    }else line(recovery,"No usable restore point and settings pair was found. Keep Spark installed to preserve any remaining copies.",14,MUTED,8);
                    return;
                }
                if(Engine.diskNeedsRepair&&old!=null){
                    line(recovery,"A repairable disk issue was found. Spark will check a copy and keep the original.",14,WHITE,8);
                    add(recovery,button("Repair a copy",true,()->choose(old[0])),FULL,AUTO,10);
                }
                if(RestorePoint.exists(host)){
                    String when=android.text.format.DateUtils.formatDateTime(this,host.file("restore.point").lastModified(),
                        android.text.format.DateUtils.FORMAT_SHOW_DATE|android.text.format.DateUtils.FORMAT_SHOW_TIME);
                    line(recovery,"Restore point  ·  "+when,14,WHITE,9);
                    if(host.file(RestorePoint.ROLLBACK).exists()){
                        line(recovery,"A previous disk is protected. Spark won’t replace it.",13,AQUA,6);
                    }else add(recovery,button("Restore server",false,()->ask("Restore this server?",
                        "Return to the copy from "+when+". Files changed since then stay on the previous disk. Spark keeps that disk separately. You’ll need room for another copy.",
                        ()->restore(old))),FULL,AUTO,10);
                }else line(recovery,"After a clean shutdown, Spark saves a verified copy here if storage allows.",14,MUTED,8);
                if(host.file(DiskGuard.BACKUP).isFile())line(recovery,"Original disk saved before repair.",13,LIME,8);
                line(recovery,"Uninstalling Spark removes all local copies.",13,MUTED,7);
            }
        }else{
            if(lastReady&&!lastStopping){
              String url="http://127.0.0.1:"+Engine.port+"/";
              TextView address=line(body,"On this phone  ·  "+url,14,LIME,12);
              address.setTextIsSelectable(true);
              line(body,"Create your admin account on first use. Keep the login private.",13,MUTED,5);
              add(body,button("Open Dokploy   ↗",true,()->{
                ask("Open Dokploy?","Use the local panel on this phone.",()->{if(Engine.active&&Engine.ready&&!Engine.stopping&&Engine.port>0)external("http://127.0.0.1:"+Engine.port+"/");});
              }),FULL,AUTO,14);
            }
            split(body,button(Engine.mode>0&&!lastStopping?"Terminal":"Console",true,()->navigate(CONSOLE)),
                stopButton=button("Stop",false,this::stop));
            repair=add(body,button("Repair setup",false,()->ask("Retry this step?",
                "Spark will reuse the server disk and check the installed packages.",this::retrySetup)),FULL,AUTO,10);
            problem=line(body,"",14,MUTED,14);problem.setGravity(Gravity.CENTER);
        }
        if(Engine.mode>0 && (lastActive||Engine.lastRun>0)){
            LinearLayout history=card(14);tag(history,lastActive?"SESSION TIMELINE":"LAST SESSION",LILAC);
            currentTime=line(history,"",15,LIME,10);
            phaseList=line(history,"",13,MUTED,8);phaseList.setLineSpacing(dp(6),1);
        }else currentTime=phaseList=null;
    }
    void recoverMissing(int[] saved){
        ask("Recover your server disk?","Spark will verify the saved copy and use it to rebuild the missing disk. Changes made after the save are unavailable. All saved copies stay in place.",()->{
            if(RestorePoint.recoveryRequired(host))restore(saved);
        });
    }
    void restore(int[] old){
        if(!unlocked||!visible||old==null||Engine.active||!notificationGate()||!host.signed())return;
        try{
            startForegroundService(new Intent(this,Engine.class).putExtra("mode",old[0]).putExtra("ram",old[1])
                .putExtra("cpu",old[2]).putExtra("swap",host.swapGiB).putExtra("restore",true));
            ui.postDelayed(this::refresh,250);
        }catch(RuntimeException ex){Toast.makeText(this,"Restore unavailable. Try again.",Toast.LENGTH_LONG).show();}
    }
    void stop(){
        Engine e=Engine.live;if(e==null)return;
        ask(Engine.mode==0?"End engine check?":"Shut down safely?",
            Engine.mode==0?"This closes only the test VM.":"Ubuntu will close its services and finish writing. Spark will then try to save a recovery copy. This can take time.",()->{
                if(e==Engine.live)e.stop(true);
            });
    }
    void step(int at,String title,String detail){
        tag(body,"STEP "+at+" OF 3",AQUA);
        LinearLayout bars=add(body,box(true),FULL,AUTO,9);
        for(int i=1;i<=3;i++){
            if(i>1)add(bars,new Space(this),6,1,0);
            View bar=new View(this);
            bar.setBackgroundColor(i<=at?LIME:light?0xffb6ccd5:0xff304258);
            bars.addView(bar,new LinearLayout.LayoutParams(0,dp(4),1));
        }
        line(body,title,25,WHITE,18);
        line(body,detail,14,MUTED,6);
    }
    void pick(){
        step(1,"Choose your server","Check what fits before you start. You can preview any setup.");
        for(int i=3;i>0;i--){
            final int m=i;
            LinearLayout v=card(12);
            tag(v,i==3?"WEB DASHBOARD":i==2?"CONTAINERS":"LIGHTWEIGHT",i==3?LIME:AQUA);
            line(v,i==3?"Ubuntu + Docker + Dokploy":Host.NAMES[i],17,WHITE,7);
            line(v,i==3?"Manage your apps in a browser.":i==2?"Run containers from a terminal.":"Use the Linux terminal only.",14,MUTED,6);
            line(v,minimumLabel(host.minRam(i))+" free RAM  ·  "+host.minFreeGiB(i)+" GiB free storage   →",13,LILAC,10);
            optionState[i]=line(v,"",13,RED,5);
            link(v,()->choose(m));
        }
    }
    String blockers(int m){
        long space=host.minFreeGiB(m)*Host.GB-host.free;
        long memory=host.minRam(m)-host.available;
        StringBuilder b=new StringBuilder();
        if(space>0)b.append("Free up ").append(minimumLabel(space)).append(" more storage");
        if(memory>0)b.append(b.length()>0?"  ·  ":"").append("Need ").append(minimumLabel(memory)).append(" more RAM");
        if(!ThermalGuard.reason.isEmpty())b.append(b.length()>0?"  ·  ":"").append("Heat protection active");
        return b.toString();
    }
    // Round shortages up so even a one-byte shortfall never reads as zero.
    static String minimumLabel(long bytes){
        if(bytes<Host.GB)return ((bytes+Host.MB-1)/Host.MB)+" MiB";
        return String.format(Locale.US,"%.1f GiB",Math.ceil(bytes*10.0/Host.GB)/10.0);
    }
    void fitRow(int i,String name,String ramText,String spaceText){
        LinearLayout row=add(upfront,box(true),FULL,AUTO,i==0?12:6);
        int color=i==0?MUTED:WHITE;
        TextView key=label(name,13,color,i!=0);
        row.addView(key,new LinearLayout.LayoutParams(0,AUTO,1.55f));
        needRam[i]=fill(row,label(ramText,13,color,i!=0));
        needSpace[i]=fill(row,label(spaceText,13,color,i!=0));
        needRam[i].setGravity(Gravity.END);needSpace[i].setGravity(Gravity.END);
    }
    void initialChecks(){
        if(upfront==null)return;
        int[] old=host.config();
        if(RestorePoint.recoveryRequired(host)){
            boolean canRecover=old!=null&&RestorePoint.exists(host);
            upfront.setVisibility(View.GONE);
            chip.setText("●  Recovery");chip.setTextColor(RED);
            go.setText(canRecover?"Recover server disk":"Recovery unavailable");
            available(go,canRecover);return;
        }
        available(go,true);
        int m=old==null?3:old[0];
        String issue=host.problem(m,Host.MIN[m],1);
        boolean hot=!ThermalGuard.reason.isEmpty();
        boolean limited=issue!=null||hot;
        upfront.setVisibility(limited?View.VISIBLE:View.GONE);
        if(limited){
            int best=0;
            for(int i=m;i>=1;i--){
                if(old!=null&&i!=m)continue;
                long min=host.minRam(i);
                int disk=host.minFreeGiB(i);
                needRam[i].setText(minimumLabel(min));needRam[i].setTextColor(host.available>=min?LIME:RED);
                needSpace[i].setText(disk+" GiB");needSpace[i].setTextColor(host.free>=disk*Host.GB?LIME:RED);
                if(best==0&&host.problem(i,Host.MIN[i],1)==null)best=i;
            }
            boolean lowRam=host.available<host.minRam(m),lowDisk=host.free<host.minFreeGiB(m)*Host.GB;
            fitTitle.setText(hot||best==0?(old==null?"No server can start right now":"Your server can’t start yet"):Host.NAMES[best]+" fits this phone");
            fitHint.setText(lowRam||lowDisk?Host.NAMES[m]+" needs more "+(lowRam&&lowDisk?"RAM and storage":lowRam?"RAM":"storage")+".":issue!=null?issue:ThermalGuard.reason+".");
            String action="RAM includes space for Android.";
            if(host.swapGiB>0)action+=" Storage includes "+host.swapGiB+" GiB of swap.";
            if(old==null&&host.free<host.minFreeGiB(1)*Host.GB)
                action+="\nFree up "+minimumLabel(host.minFreeGiB(1)*Host.GB-host.free)+" for Ubuntu alone.";
            if(hot&&issue!=null)action+="\n"+ThermalGuard.reason+".";
            fitAction.setText(action);
            chip.setText("●  Limited");chip.setTextColor(RED);
        }
        go.setText(old==null?(limited?"Preview server options   →":"Set up a server   →"):limited?"Review settings   →":"Review & start server   →");
    }
    void choose(int m){
        if(Engine.active){show(HOME);return;}
        host.refresh();mode=m;
        int[] old=host.config();
        balanced=old==null||prefs().getBoolean("balanced",false);
        ram=balanced?host.recommended(m):old[1];
        cpus=balanced?host.recommendedCpus(m):old[2];
        show(REVIEW);
    }
    void review(){
        boolean saved=host.config()!=null;
        step(2,saved?"Your server":"Check your settings",saved?"Your files stay on this phone.":"Spark picked settings for this phone. Change them if needed.");
        for(int i=1;i<=3;i++){
            if(mode!=i)continue;
            final int m=i;boolean selected=mode==i;
            LinearLayout row=add(body,box(true),FULL,AUTO,10);
            row.setBackground(light?surface(0xffecfff6,0xffe5f5f7,17,0x900c7663):selected?surface(0x454e9e7b,0x45224857,17,0xcb9ae779):surface(0x37374865,0x35233850,17,0x4256688c));
            pad(row,14,12);
            LinearLayout left=fill(row,box(false));
            line(left,i==3?"Ubuntu + Docker + Dokploy":Host.NAMES[i],16,selected?LIME:WHITE,0);
            line(left,Host.size(Host.MIN[i]*Host.MB)+" VM minimum  ·  "+minimumLabel(host.minRam(i))+" free RAM needed",12,MUTED,4);
            add(row,label(selected?"◉":"○",21,selected?LIME:MUTED,true),AUTO,AUTO,0);
            row.setSelected(selected);
        }
        LinearLayout config=card(14);tag(config,"VIRTUAL MACHINE",LILAC);
        cpuValue=adjust(config,"CPU",()->{balanced=false;cpus=Math.max(1,cpus-1);refresh();},()->{balanced=false;cpus=Math.min(host.cpuLimit(),cpus+1);refresh();});
        ramValue=adjust(config,"RAM",()->{balanced=false;ram=Math.max(Host.MIN[mode],ram-256);refresh();},()->{
            host.refresh();int limit=ramLimit();
            if(limit>ram){balanced=false;ram=Math.min(limit,ram+256);}refresh();
        });
        ramValue.setMinHeight(dp(48));ramValue.setTextColor(AQUA);link(ramValue,this::editMemory);
        add(config,button("Fit to this phone",false,()->{
                host.refresh();balanced=true;ram=host.recommended(mode);cpus=host.recommendedCpus(mode);refresh();
            }),FULL,AUTO,10);
        line(config,"Virtual RAM  ·  Ubuntu swap (GiB)",14,WHITE,14);
        RadioGroup choices=add(config,new RadioGroup(this),FULL,AUTO,4);
        choices.setOrientation(RadioGroup.HORIZONTAL);
        for(int amount:new int[]{0,2,4,8}){
            RadioButton v=new RadioButton(this);v.setId(View.generateViewId());
            v.setButtonTintList(controlTint());
            v.setText(amount==0?"Off":Integer.toString(amount));v.setTextSize(14);v.setTextColor(WHITE);
            v.setContentDescription(amount==0?"Swap off":amount+" GiB swap");
            v.setMinHeight(dp(48));v.setTag(amount);
            choices.addView(v,new RadioGroup.LayoutParams(0,AUTO,1));
            if(amount==host.swapGiB)choices.check(v.getId());
        }
        for(int j=0;j<choices.getChildCount();j++){
            RadioButton radio=(RadioButton)choices.getChildAt(j);
            radio.setOnClickListener(v->{
                int next=(Integer)v.getTag();
                if(next==host.swapGiB)return;
                host.swapGiB=next;choices.check(v.getId());refresh();
            });
        }
        storagePlan=line(config,"",13,MUTED,3);
        Switch prepare=add(config,new Switch(this),FULL,AUTO,8);
        prepare.setThumbTintList(controlTint());
        prepare.setTrackTintList(ColorStateList.valueOf(light?0x4959788c:0x7092bdd4));
        prepare.setText("Auto prepare");prepare.setTextSize(15);prepare.setTextColor(WHITE);
        prepare.setMinHeight(dp(48));prepare.setChecked(autoPrep());
        prepare.setOnClickListener(v->{
            boolean on=prepare.isChecked();
            prefs().edit().putBoolean("auto",on).apply();refresh();
        });
        line(config,(Build.VERSION.SDK_INT<34?"On review, ask Android to release idle Chrome, Camera, Gallery and Vivo Store processes. Apps may restart. ":"Android manages other apps. ")+
            "Skip Spark animations and fit RAM to available memory before confirmation.",13,MUTED,2);
        problem=line(config,"",13,AQUA,10);
        go=add(body,button("Next   →",true,()->show(CHECKS)),FULL,AUTO,16);
        line(body,"Heat protection  ·  Spark requests shutdown at 30% Android thermal load, 40 °C battery temperature or an Android heat warning. Available readings vary by phone.",13,AQUA,12);
        line(body,"Ubuntu 24.04 LTS runs in software emulation. First boot and package installation can take a long time. Android may stop the server to reclaim memory.",13,MUTED,12);
    }
    void checks(){
        step(3,"Ready to start?",Host.DETAILS[mode]+"  ·  "+cpus+" vCPU  ·  "+ram+" MiB");
        LinearLayout check=card(14);tag(check,"LIVE DEVICE CHECK",AQUA);
        line(check,"Free storage",16,WHITE,14);storageCheck=line(check,"",14,MUTED,6);
        line(check,"Available memory",16,WHITE,16);memoryCheck=line(check,"",14,MUTED,6);
        line(check,"Heat protection",16,WHITE,16);heatCheck=line(check,"",14,MUTED,6);
        problem=line(body,"",14,AQUA,16);
        go=add(body,button("Review & start",true,this::prepareReview),FULL,AUTO,16);
        add(body,button("Edit settings",false,()->show(REVIEW)),FULL,AUTO,10);
        if(host.config()==null)add(body,button("Choose another setup",false,()->show(PICK)),FULL,AUTO,10);
        line(body,"This check refreshes automatically. No files are installed until you confirm.",13,MUTED,14);
    }
    void checkRow(TextView v,boolean ok,String detail){
        v.setText((ok?"✓  ":"•  ")+detail);v.setTextColor(ok?LIME:RED);
    }
    void refreshChecks(){
        long required=host.minFreeGiB(mode)*Host.GB;
        long ramNeed=host.requiredRam(mode,ram);
        boolean spaceOk=host.free>=required,memOk=host.available>=ramNeed,hot=ThermalGuard.hot(this);
        checkRow(storageCheck,spaceOk,Host.size(host.free)+" free  ·  "+Host.size(required)+" needed"+
            (spaceOk?"":"\nFree up "+Host.size(required-host.free)+" more."));
        checkRow(memoryCheck,memOk,Host.size(host.available)+" available  ·  "+minimumLabel(ramNeed)+" needed including Android reserve"+
            (memOk?"":"\nClose unused apps or reduce RAM."));
        checkRow(heatCheck,!hot,hot?ThermalGuard.reason+". Let the phone cool.":"No heat warning reported");
        String blocked=host.problem(mode,ram,cpus);
        boolean canAdjust=(balanced||autoPrep())&&"Close apps to free more RAM".equals(blocked)&&ramLimit()>=Host.MIN[mode];
        boolean ok=!hot&&(blocked==null||canAdjust);
        problem.setText(preparing?"Checking this phone…":ok?"Review the final settings before starting.":!spaceOk||!memOk||hot?"Resolve the items in red to start.":blocked);
        problem.setTextColor(ok?AQUA:RED);available(go,ok&&!preparing);
    }
    void editMemory(){
        EditText field=new EditText(this);field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setText(String.valueOf(ram));field.selectAll();
        host.refresh();int min=Host.MIN[mode],max=ramLimit();
        if(max<min){Toast.makeText(this,"Not enough free RAM. Try a lighter server.",Toast.LENGTH_LONG).show();return;}
        styleField(field);
        sheet("RAM in MiB","Available range  ·  "+min+" to "+max+" MiB","Apply",()->{
            int value=0;
            try{value=Integer.parseInt(field.getText().toString());}catch(NumberFormatException ignored){}
            host.refresh();int cap=ramLimit();
            if(value<min||value>cap){field.setError(cap<min?"Not enough free RAM":"Use "+min+" to "+cap+" MiB");return;}
            balanced=false;ram=value;refresh();warningDialog.dismiss();
        },field,false,null);
    }
    void prepareReview(){
        if(Engine.active||preparing)return;
        if(!autoPrep()){checkPlan();return;}
        preparing=true;refresh();
        if(Build.VERSION.SDK_INT<34){
            ActivityManager manager=getSystemService(ActivityManager.class);
            for(String p:new String[]{"com.android.chrome","com.android.camera","com.vivo.gallery","com.vivo.appstore"}){
                try{manager.killBackgroundProcesses(p);}catch(SecurityException ignored){}
            }
        }
        ui.postDelayed(()->{
            preparing=false;
            if(!visible||!unlocked||page!=CHECKS||Engine.active)return;
            host.refresh();
            int cap=(int)((host.available/Host.MB-host.reserveMiB(mode))/256)*256;
            if(autoPrep() && ram>cap && cap>=Host.MIN[mode])ram=cap;
            checkPlan();
        },700);
    }
    void checkPlan(){
        host.refresh();
        if(balanced){
            ram=host.recommended(mode);cpus=host.recommendedCpus(mode);
        }
        refresh();approve(mode,ram,cpus);
    }
    TextView adjust(LinearLayout parent,String name,Runnable minus,Runnable plus){
        LinearLayout row=add(parent,box(true),FULL,AUTO,10);
        TextView value=fill(row,label("",15,WHITE,true));
        TextView a=add(row,button("−",false,minus),48,AUTO,0);a.setContentDescription("Decrease "+name);
        add(row,new Space(this),8,1,0);
        TextView b=add(row,button("+",false,plus),48,AUTO,0);b.setContentDescription("Increase "+name);
        if(name.equals("CPU")){cpuMinus=a;cpuPlus=b;}else{ramMinus=a;ramPlus=b;}
        return value;
    }
    int ramLimit(){return Math.max(0,Math.min(host.memoryLimit(),(int)(host.available/Host.MB)-host.reserveMiB(mode)));}
    void available(View v,boolean value){v.setEnabled(value);v.setAlpha(value?1f:.36f);}
    void approve(int m,int mb,int n){
        if(Engine.active||!notificationGate())return;
        host.refresh();String reason=host.problem(m,mb,n);
        if(reason!=null){Toast.makeText(this,reason,Toast.LENGTH_LONG).show();return;}
        boolean test=m==0,installed=host.file("system.qcow2").exists();
        String msg=test?"The local check creates a temporary disk and starts a paused VM. It uses no network and installs no guest. Tap Stop when finished."
            :(installed?"Start your saved server. Setup may resume if unfinished.":offline?"Install from the files inside Spark. The first start may take a long time.":"Download Ubuntu 24.04 LTS (about 200 MiB) and verify its SHA-256 digest. "
                +(m>1?"Additional packages and images need internet access. ":"")
                +"This saves the chosen profile until app data is cleared.")
            +"\n\nOnce ready, the server can resume after a restart and unlock. Stop disables resume. Uninstalling Spark deletes this server and all its files."
            +(m==3?"\n\nDokploy uses a local port accessible to other apps. Set an admin password as soon as the panel opens.":"");
        String summary=Host.DETAILS[m]+"\n"+n+(n==1?" CPU core":" CPU cores")+"  ·  "+mb+" MiB RAM"+
            (test?"":"  ·  "+host.diskGiB(m)+" GiB virtual disk"+(host.compactBase()?"\nCompress the base image to save space.":""));
        if(!test){
            summary+="\nUbuntu swap: "+(host.swapGiB==0?"Off":host.swapGiB+" GiB requested");
            if(n>1)summary+="\nIf startup stalls, try a single core on the next start.";
            if(m==3&&host.diskGiB(m)<30)summary+="\nBelow the recommended 30 GB disk for Dokploy.";
            if(mb<1024)summary+="\nLow-memory test. Ubuntu may need more RAM to start.";
        }
        boolean repairCopy=!test&&Engine.diskNeedsRepair;
        if(repairCopy)msg="Spark will repair leaked disk space on a copy. Only a verified copy can replace the active disk. The old disk stays saved.\n\n"+msg;
        ask(test?"Run engine check?":repairCopy?"Repair a copy and start?":installed?"Start server?":offline?"Step 3 of 3 · Install now?":"Step 3 of 3 · Download and install?",summary+"\n\n"+msg,()->start(m,mb,n,repairCopy));
    }
    void start(int m,int mb,int n,boolean repairCopy){
        if(!unlocked||!visible||!host.signed() || Engine.active || SystemClock.elapsedRealtime()-requestTime<1000)return;
        requestTime=SystemClock.elapsedRealtime();
        try{
            if(m!=0)prefs().edit().putInt("swap",host.swapGiB).putBoolean("balanced",balanced).apply();
            startForegroundService(new Intent(this,Engine.class).putExtra("mode",m).putExtra("ram",mb).putExtra("cpu",n).putExtra("swap",m==0?0:host.swapGiB).putExtra("repairCopy",repairCopy));
            show(HOME);ui.postDelayed(this::refresh,250);
        }catch(RuntimeException e){Toast.makeText(this,"Could not start the service. Try again.",Toast.LENGTH_LONG).show();}
    }
    void console(){
        boolean terminal=Engine.active&&Engine.mode>0&&!Engine.stopping&&!Engine.savingDisk&&!Engine.restoringDisk;
        line(body,terminal?"Ubuntu terminal":"Private console",24,WHITE,8);
        subhead=line(body,"",14,AQUA,6);
        command=null;sendKey=null;
        if(terminal){
            LinearLayout row=add(body,box(true),FULL,AUTO,14);
            command=fill(row,new EditText(this));
            styleField(command);
            command.setHint("Shell command");command.setMinHeight(dp(50));command.setSingleLine(true);
            command.setContentDescription("Ubuntu command");
            command.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            command.setImeOptions(EditorInfo.IME_ACTION_SEND|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            command.setSaveEnabled(false);
            Runnable submit=()->{
                String s=command.getText().toString();
                if(Engine.active&&Engine.shellReady&&!Engine.stopping && Engine.mode>0)ask("Send to Ubuntu?","Run the command in the terminal.",()->{Engine.send(s);previous=s;command.setText("");});
            };
            command.setOnEditorActionListener((v,id,key)->{
                if(id==EditorInfo.IME_ACTION_SEND){submit.run();return true;}return false;
            });
            sendKey=add(row,button("Send",true,submit),72,AUTO,0);
            LinearLayout keys=add(body,box(true),FULL,AUTO,8);
            fill(keys,button("Ctrl+C",false,()->ask("Interrupt the command?",null,()->{if(Engine.shellReady)Engine.write("\u0003");})));
            add(keys,new Space(this),8,1,0);
            fill(keys,button("Recall",false,()->{command.setText(previous);command.setSelection(previous.length());}));
            add(keys,new Space(this),8,1,0);
            fill(keys,button("Clear",false,()->ask("Clear the console?",null,()->{synchronized(Engine.class){Engine.lines.setLength(0);}previous="";refresh();})));
            line(body,"Setup runs automatically. Commands unlock after login. Avoid entering secrets.",13,MUTED,8);
        }
        Intent termux=getPackageManager().getLaunchIntentForPackage("com.termux");
        if(termux!=null)add(body,button("Open Termux  ·  Separate app ↗",false,()->ask("Open Termux?",null,()->{
            try{startActivity(termux);}catch(ActivityNotFoundException e){Toast.makeText(this,"Termux unavailable",Toast.LENGTH_SHORT).show();}
        })),FULL,AUTO,10);
        output=line(body,"",12,light?0xff134836:0xffc9f4df,14);output.setTypeface(Typeface.MONOSPACE);
        output.setBackground(light?surface(0xfffbfffe,0xfff0faf8,16,0x7039c4bd):surface(0xee080f19,0xf2121924,16,0x4339c4bd));pad(output,12,15);
    }
    void about(){
        line(body,"About Spark",25,WHITE,8);
        LinearLayout access=card(14);
        tag(access,"ON THIS DEVICE",AQUA);
        line(access,"MPIN enabled",17,WHITE,8);
        line(access,"Your server can keep running while Spark is locked. Browser sessions use their own login.",14,MUTED,7);
        split(access,themeButton(),button("Lock now",false,()->{lock();enter();}));
        LinearLayout v=card(12);
        tag(v,BuildConfig.DEBUG?"DEVELOPMENT BUILD":"SIGNATURE VERIFIED",LIME);
        line(v,"Spark "+BuildConfig.VERSION_NAME+"  ·  Pilot",18,WHITE,8);
        line(v,CREDIT,14,LILAC,8);
        add(v,button("Creator profile  ↗",false,()->ask("Open Jay’s GitHub profile?",null,()->external(GITHUB))),FULL,AUTO,12);
        line(v,"Signing certificate SHA-256",13,MUTED,18);
        TextView cert=line(v,BuildConfig.CERT,13,AQUA,6);cert.setTypeface(Typeface.MONOSPACE);cert.setTextIsSelectable(true);
        line(body,"Private storage",18,WHITE,18);
        line(body,"Spark keeps disks, keys, downloaded images and settings inside this app. Backups are disabled. Uninstalling Spark deletes the local server and its data.",14,MUTED,8);
        line(body,"Guest setup is experimental. An engine check only tests the local VM process, control socket and temporary disk.",14,MUTED,12);
        add(body,button("Open-source notices",false,()->{
            try(BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open("notices.txt")))){
                StringBuilder content=new StringBuilder();String s;
                while((s=r.readLine())!=null)content.append(s).append('\n');
                sheet("Open-source notices",content.toString(),"Close",null,null,false,null);
            }catch(IOException e){Toast.makeText(this,"Notices unavailable",Toast.LENGTH_SHORT).show();}
        }),FULL,AUTO,16);
    }
    void warning(String title,String detail,String button,Runnable next,Runnable dismissed){
        sheet(title,detail,button,next,null,true,dismissed);
    }
    void sheet(String title,String detail,String action,Runnable next,EditText field,boolean urgent,Runnable dismissed){
        if(!unlocked||!visible||isFinishing()||isDestroyed()||warningDialog!=null&&warningDialog.isShowing())return;
        LinearLayout box=box(false);pad(box,22,21);
        box.setBackground(urgent?(light?surface(0xfffff1f2,0xfffffbfa,24,0xffd85263):surface(0xff421e2a,0xff1b1521,24,0xffd85263)):
            light?surface(0xfff1fffa,0xfff9fbff,24,0xffb4dcd4):surface(0xff173b43,0xff101d30,24,0xff45777c));
        tag(box,urgent?"SPARK ALERT":next==null?"SPARK":field!=null?"SERVER SETTINGS":"CONFIRM ACTION",urgent?RED:AQUA);
        line(box,title,22,urgent?RED:WHITE,12);
        if(detail!=null)line(box,detail,15,WHITE,12).setLineSpacing(dp(3),1);
        if(field!=null)add(box,field,FULL,AUTO,14);
        ScrollView wrap=new ScrollView(this);wrap.addView(box);
        AlertDialog dialog=new AlertDialog.Builder(this).setView(wrap).create();
        warningDialog=dialog;
        if(next!=null)split(box,button(field==null?"No":"Cancel",false,dialog::dismiss),button(action,true,()->{
            if(!unlocked||!visible)return;
            if(field==null)dialog.dismiss();next.run();
        }));
        else add(box,button(action,true,dialog::dismiss),FULL,AUTO,16);
        dialog.setOnDismissListener(d->{if(unlocked&&!isChangingConfigurations()&&dismissed!=null)dismissed.run();});
        Window win=dialog.getWindow();
        win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        win.setDimAmount(.53f);win.setWindowAnimations(0);
        dialog.show();
        win.setLayout(Math.min(dp(438),getResources().getDisplayMetrics().widthPixels-dp(36)),AUTO);
        if(!autoPrep()&&ValueAnimator.areAnimatorsEnabled()){
            wrap.setAlpha(0f);wrap.setTranslationY(dp(18));wrap.setScaleX(.975f);wrap.setScaleY(.975f);
            wrap.animate().alpha(1f).translationY(0).scaleX(1).scaleY(1).setDuration(210)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }
    void checkAlert(){
        if(warningDialog!=null&&warningDialog.isShowing())return;
        if(!examinedCrash&&page==HOME&&visible){
            examinedCrash=true;
            long crash=CrashRecord.unseen(this);
            if(crash>0){
                String when=android.text.format.DateUtils.formatDateTime(this,crash,android.text.format.DateUtils.FORMAT_SHOW_DATE|android.text.format.DateUtils.FORMAT_SHOW_TIME);
                String note=Engine.active?"Check the session below before continuing.":"Check available memory and heat before starting again. Spark checks any interrupted disk on the next start.";
                warning("Spark closed unexpectedly",when+"\n\n"+note,"Back to dashboard",null,()->CrashRecord.seen(this,crash));return;
            }
        }
        String reason=Engine.issue;
        if(reason.isEmpty()||seenIssue==Engine.issueSeq||!visible||isFinishing()||Engine.stopping)return;
        seenIssue=Engine.issueSeq;
        boolean retry=Engine.active&&Engine.controls&&Engine.retryable;
        if(Engine.cooling){
            warning("Heat protection",Engine.thermalReason+". Let the phone cool. Automatic restart is off.","OK",null,null);return;
        }
        String question=retry?"Retry setup on the same server?":Engine.active?"Open the terminal for more details?":"Review the settings to try again?";
        warning(reason,"Last step: "+Engine.completed+".\n\n"+question,"Yes",()->{
              if(!reason.equals(Engine.issue))return;
              if(retry&&Engine.active&&Engine.controls&&!Engine.stopping&&Engine.live!=null){
                  retrySetup();show(HOME);return;
              }
              if(Engine.active)show(CONSOLE);
              else if(Engine.mode>0)choose(Engine.mode);
              else show(HOME);
          },null);
    }
    void retrySetup(){
        Engine e=Engine.live;
        if(e!=null&&Engine.active&&!Engine.stopping)e.repairSetup();
    }
    void component(SpannableStringBuilder b,String title,boolean done,String detail){
        if(b.length()>0)b.append('\n');
        int start=b.length();
        b.append(done?"✓  ":"○  ").append(title).append("   ·   ").append(done?"Done":detail);
        b.setSpan(new ForegroundColorSpan(done?LIME:AQUA),start,b.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    String deviceHealth(){
        long now=SystemClock.elapsedRealtime();
        if(now>=sensorRefresh){
            sensorRefresh=now+5000;
            Intent battery=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int t=battery==null?Integer.MIN_VALUE:battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
            tempLabel=t>=-500&&t<=1100?String.format(Locale.US,"Battery  %.1f °C",t/10f):"Battery temperature unavailable";
            ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
            getSystemService(ActivityManager.class).getMemoryInfo(m);
            PowerManager pm=getSystemService(PowerManager.class);
            if(m.lowMemory)tempLabel+="  ·  Low RAM";
            if(pm.isPowerSaveMode())tempLabel+="  ·  Power saver";
            boolean high=ThermalGuard.hot(this);
            if(Float.isFinite(ThermalGuard.load))tempLabel+="  ·  Thermal load "+(int)(ThermalGuard.load*100)+"%";
            if(high)tempLabel+="  ·  Cool down";
        }
        return tempLabel;
    }
    void refresh(){
        if(isDestroyed()||!trusted||!unlocked||splash)return;
        if(footer!=null)footer.setText(Engine.active&&!Engine.restoringDisk&&!Engine.savingDisk?
            Engine.cores+" vCPU  ·  "+Engine.mem+" MiB  ·  "+(Engine.stopping?"Stop ":"Session ")+
            Engine.clock(SystemClock.elapsedRealtime()-(Engine.stopping?Engine.stopAt:Engine.since)):BuildConfig.DEBUG?"●  Development":"✓  Signed build");
        checkAlert();
        if((page==HOME||page==CONSOLE)&&(lastActive!=Engine.active||lastStopping!=Engine.stopping||lastReady!=Engine.ready)){
            show(page);return;
        }
        if(page==ABOUT)return;
        host.refresh();
        if(page==PICK){
            ThermalGuard.hot(this);
            for(int i=1;i<=3;i++){
                String reason=blockers(i);
                checkRow(optionState[i],reason.isEmpty(),reason.isEmpty()?"Fits the phone now":reason);
            }
            return;
        }
        String stage=Engine.stage+(Engine.percent<0?"":"  "+Engine.percent+"%");
        if(page==CONSOLE){
            subhead.setText(stage);
            if(command!=null){command.setEnabled(Engine.shellReady);sendKey.setEnabled(Engine.shellReady);sendKey.setAlpha(Engine.shellReady?1:.5f);}
            String log=Engine.tail();
            if(log.isEmpty())log="No output yet. Start a session from the dashboard.";
            if(!output.getText().toString().equals(log)){
                boolean bottom=!scroll.canScrollVertically(1);
                output.setText(log);
                if(bottom)scroll.post(()->{if(page==CONSOLE)scroll.fullScroll(View.FOCUS_DOWN);});
            }
            return;
        }
        if(page==CHECKS){if(Engine.active)show(HOME);else refreshChecks();return;}
        if(page==REVIEW){
            if(Engine.active){show(HOME);return;}
            ramValue.setText(ram+" MiB RAM  ·  Edit");cpuValue.setText(cpus+(cpus==1?" CPU core":" CPU cores"));
            available(cpuMinus,cpus>1);available(cpuPlus,cpus<host.cpuLimit());
            available(ramMinus,ram>Host.MIN[mode]);available(ramPlus,ram<ramLimit());
            storagePlan.setText("Swap is slower than RAM. Disk grows as needed.\n"+host.minFreeGiB(mode)+" GiB free required  ·  "+(balanced?"Auto sizing":"Manual sizing"));
            String reason=host.problem(mode,ram,cpus);
            boolean fit=(autoPrep()||balanced) && "Close apps to free more RAM".equals(reason);
            problem.setText(preparing?"Checking available RAM…":fit?"RAM will be checked again before approval.":reason==null?Host.size(host.available)+" RAM available  ·  "+Host.size(host.free)+" free":reason);
            problem.setTextColor(reason==null||fit?AQUA:RED);go.setEnabled(true);go.setAlpha(1f);return;
        }
        memory.setText(Host.size(host.available));space.setText(Host.size(host.free));temperature.setText(deviceHealth());
        memoryBar.set((float)host.available/host.total);diskBar.set((float)host.free/host.capacity);
        String issue=host.problem(0,256,1);
        boolean warm=!ThermalGuard.reason.isEmpty();
        chip.setText(warm?"●  Heat guard":lastActive?"●  In use":issue==null?"●  Ready":"●  Limited");
        chip.setTextColor(!warm&&issue==null?LIME:RED);
        if(!lastActive)initialChecks();
        if(currentTime!=null){
            long now=SystemClock.elapsedRealtime();
            Engine running=Engine.live;
            String estimate=running!=null&&lastActive?running.remaining():"";
            currentTime.setText((lastActive?(Engine.savingDisk?"Shutdown  ·  "+Engine.clock(Engine.stopDuration)+"\nSaving copy  ·  "+Engine.clock(now-Engine.stageAt):lastStopping?"Shutting down  ·  "+Engine.clock(now-Engine.stopAt):
                Engine.stage+"  ·  "+Engine.clock(now-Engine.stageAt)):
                "Total  "+Engine.clock(Engine.lastRun)+(Engine.lastStop>0?"  ·  Stop  "+Engine.clock(Engine.lastStop):""))+(estimate.isEmpty()?"":"\n"+estimate));
            phaseList.setText(Engine.phases());
        }
        if(lastActive){
            boolean diskBusy=Engine.savingDisk||Engine.restoringDisk;
            stopButton.setEnabled(!lastStopping&&!diskBusy);
            stopButton.setText(diskBusy?"Please wait":lastStopping?"Stopping…":"Stop");
            stopButton.setAlpha(stopButton.isEnabled()?1f:.65f);
            repair.setVisibility(Engine.retryable&&Engine.controls&&!lastStopping&&!diskBusy?View.VISIBLE:View.GONE);
            if(Engine.mode>0&&progress!=null){
                SpannableStringBuilder state=new SpannableStringBuilder();
                if(Engine.savingDisk)state.append("Ubuntu stopped. Checking the recovery copy.");
                else if(Engine.restoringDisk)state.append("Verifying the saved disk before restore.");
                else if(lastStopping)state.append(Engine.cooling?"Heat alert. Shutting down safely.\nLet your phone cool before restarting.":"Waiting for Ubuntu to close safely.\nSpark won’t force the disk closed.");
                else{
                    component(state,"Ubuntu",Engine.ubuntu,stage);
                    if(Engine.mode>1)component(state,"Docker",Engine.docker,Engine.ubuntu?stage:"Waiting");
                    if(Engine.mode==3)component(state,"Dokploy",Engine.ready,Engine.docker?stage:"Waiting");
                    if(!Engine.guestIp.isEmpty())state.append("\nGuest IP  ").append(Engine.guestIp);
                    state.append("\nSwap   ·   ").append(Engine.swapStatus);
                    if(!Engine.docker&&Engine.unpacked>0)state.append("\nPackages opened   ·   "+Engine.unpacked);
                }
                progress.setText(state);
            }
            headline.setText(stage);
            subhead.setText(Host.NAMES[Engine.mode]+"  ·  "+Engine.mem+" MiB\n"+Engine.cores+(Engine.cores==1?" CPU core":" CPU cores"));
            long s=(SystemClock.elapsedRealtime()-Engine.since)/1000;
            String elapsed=String.format(Locale.US,"%02d:%02d:%02d",s/3600,s/60%60,s%60);
            problem.setText((Engine.mode==0?"Paused test VM":Host.size(host.file("system.qcow2").length())+" disk")+"   ·   "+elapsed+
                (Engine.paused?"\nTemporary disk and control channel verified.":""));
        }else{
            int[] existing=host.config();
            boolean failed=!"Offline".equals(stage)&&!"Stopped".equals(stage)&&!"Server stopped".equals(stage)&&!"Restore complete".equals(stage);
            headline.setText(failed?stage:existing!=null?"Server offline":"Local server");
            subhead.setText(failed?"Open the console for details":existing==null?"Ubuntu, Docker\nand Dokploy":Host.DETAILS[existing[0]]);
            if(RestorePoint.recoveryRequired(host)){
                headline.setText("Server disk missing");subhead.setText("Check the saved copies below");
                problem.setText("Spark won’t replace your missing disk with an empty server.");return;
            }
            problem.setText(Engine.cooling?Engine.thermalReason+". Automatic restart is off.":issue!=null?issue:"Restore complete".equals(stage)?"Server restored. Review settings to start.":failed?"Last session ended. Review the console.":"Engine check runs offline without installing Ubuntu.");
        }
    }
}
