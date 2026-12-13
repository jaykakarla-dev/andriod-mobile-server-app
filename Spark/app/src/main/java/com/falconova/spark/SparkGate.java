package com.falconova.spark;

import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import static com.falconova.spark.MainActivity.*;

/** The activity is gated independently of the running server service. */
final class SparkGate {
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final MainActivity a;
    private PinVault vault;
    private int epoch;
    boolean busy,rendered;
    private boolean creating;
    private TextView submit,feedback;
    private EditText email,pin,confirm;

    SparkGate(MainActivity activity){
        a=activity;
        worker.execute(()->{
            PinVault v=new PinVault(a.getApplicationContext());
            a.ui.post(()->{vault=v;if(live())render();});
        });
    }
    boolean live(){return !a.unlocked&&a.visible&&a.trusted&&!a.splash&&!a.isFinishing()&&!a.isDestroyed();}
    static void clear(EditText input){if(input!=null)input.getText().clear();}
    void invalidateSession(){
        epoch++;rendered=false;
        clear(pin);clear(confirm);clear(email);
        pin=confirm=email=null;submit=feedback=null;
    }
    EditText field(LinearLayout into,String title,String hint,boolean secret,boolean last){
        a.line(into,title,14,a.WHITE,15);
        EditText v=a.add(into,new EditText(a),FULL,AUTO,7);
        a.styleField(v);
        v.setContentDescription(title);v.setHint(hint);v.setSingleLine(true);
        v.setSaveEnabled(false);v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        v.setInputType(secret?InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD:
            InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        v.setFilters(new InputFilter[]{new InputFilter.LengthFilter(secret?6:254)});
        v.setImeOptions((last?EditorInfo.IME_ACTION_DONE:EditorInfo.IME_ACTION_NEXT)|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        v.setTextSize(16);
        if(secret){
            v.setTransformationMethod(PasswordTransformationMethod.getInstance());
            v.setTypeface(Typeface.MONOSPACE);v.setLetterSpacing(.32f);
            v.setLongClickable(false);v.setFilterTouchesWhenObscured(true);
        }
        if(last)v.setOnEditorActionListener((view,id,event)->{
            if(id!=EditorInfo.IME_ACTION_DONE)return false;
            submit();return true;
        });
        return v;
    }
    void render(){
        if(!live())return;
        invalidateSession();rendered=true;
        a.shell.removeAllViews();a.shell.setVisibility(View.VISIBLE);a.shell.setGravity(Gravity.START);
        LinearLayout top=a.add(a.shell,a.box(true),FULL,AUTO,0);a.pad(top,20,6);
        a.add(top,new Art(a,2,a.light),110,48,0).setContentDescription("Spark");
        a.fill(top,new Space(a));a.add(top,a.themeButton(),AUTO,AUTO,0);
        ScrollView scroll=a.add(a.shell,new ScrollView(a),FULL,0,0);
        ((LinearLayout.LayoutParams)scroll.getLayoutParams()).weight=1;
        scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
        a.body=a.box(false);a.pad(a.body,20,12);scroll.addView(a.body);
        a.body.setGravity(Gravity.CENTER_VERTICAL);
        if(vault==null){a.line(a.body,"Opening secure storage…",17,a.WHITE,10);return;}
        creating=!vault.enrolled();
        LinearLayout hero=a.add(a.body,a.box(true),FULL,AUTO,0);
        LinearLayout name=a.fill(hero,a.box(false));
        a.tag(name,creating?"PRIVATE SERVER":"SPARK LOCKED",a.AQUA);
        a.line(name,creating?"Create your MPIN":"Welcome back",26,a.WHITE,8).setLetterSpacing(-.035f);
        a.add(hero,new Art(a,1,a.light),80,82,0);
        LinearLayout form=a.card(12);
        if(creating){
            a.line(form,"Set this up once on this device. Use your MPIN each time you return.",15,a.MUTED,0).setLineSpacing(a.dp(3),1);
            email=field(form,"Email address","you@example.com",false,false);
        }else{
            String s=vault.email();
            if(s.isEmpty()){
                a.line(form,"Spark can’t verify the saved lock.",18,a.RED,2);
                a.line(form,"Unlock the device and reopen Spark. Keep the app installed to preserve your server files.",14,a.WHITE,10);
                return;
            }
            a.line(form,s.substring(0,1)+"•••"+s.substring(s.indexOf('@')),16,a.WHITE,0);
            if(Engine.active)a.line(form,"●  Server session in progress",13,a.AQUA,8);
        }
        pin=field(form,"6-digit MPIN","– – – – – –",true,!creating);
        if(creating)confirm=field(form,"Confirm MPIN","– – – – – –",true,true);
        feedback=a.line(form,"",14,a.RED,9);feedback.setVisibility(View.GONE);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        submit=a.add(form,a.button("",true,this::submit),FULL,AUTO,18);
        submit.setFilterTouchesWhenObscured(true);
        TextView note=a.line(a.body,creating?"Stored on this device only. Email can’t reset your MPIN.":"Your MPIN unlocks Spark on this device.",13,a.MUTED,16);
        note.setGravity(Gravity.CENTER);
        tick();
    }
    void tick(){
        if(submit==null||vault==null)return;
        long wait=vault.remainingSeconds();
        a.available(submit,!busy&&wait==0);
        submit.setText(busy?(creating?"Saving your MPIN…":"Verifying MPIN…"):wait>0?"Try again in "+wait+" s":creating?"Create MPIN   →":"Unlock Spark   →");
    }
    void error(String message){feedback.setText(message);feedback.setVisibility(View.VISIBLE);}
    char[] digits(EditText f){
        int n=f.length();char[] value=new char[n];f.getText().getChars(0,n,value,0);return value;
    }
    void submit(){
        if(!live()||busy||vault==null||vault.remainingSeconds()>0||pin==null)return;
        String account=creating?email.getText().toString().trim():"";
        if(creating&&!PinVault.validEmail(account)){error("Enter a valid email address.");email.requestFocus();return;}
        char[] secret=digits(pin),repeat=creating?digits(confirm):null;
        boolean valid=PinVault.validPin(secret),same=!creating||Arrays.equals(secret,repeat);
        if(repeat!=null)Arrays.fill(repeat,'\0');
        if(!valid||!same){
            Arrays.fill(secret,'\0');clear(confirm);
            if(!valid){error("Enter all six digits.");pin.requestFocus();}
            else{error("The two MPINs don’t match.");confirm.requestFocus();}
            return;
        }
        clear(pin);clear(confirm);feedback.setVisibility(View.GONE);
        a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(pin.getWindowToken(),0);
        pin.setEnabled(false);if(confirm!=null)confirm.setEnabled(false);if(email!=null)email.setEnabled(false);
        final int ticket=epoch;final boolean enroll=creating;busy=true;tick();
        worker.execute(()->{
            boolean ok=false;String message="Incorrect MPIN. Please try again.";
            try{
                if(enroll){vault.enroll(account,secret);ok=true;}
                else ok=vault.unlock(secret);
            }catch(Exception e){message="Secure storage is unavailable. Reopen Spark and try again.";}
            finally{Arrays.fill(secret,'\0');}
            final boolean success=ok;final String detail=message;
            a.ui.post(()->{
                busy=false;
                if(!live()||ticket!=epoch){if(live())render();return;}
                if(success){
                    a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(pin.getWindowToken(),0);
                    invalidateSession();a.unlocked=true;a.enter();
                }else{
                    pin.setEnabled(true);if(confirm!=null)confirm.setEnabled(true);if(email!=null)email.setEnabled(true);
                    error(vault.remainingSeconds()>0?"Too many attempts. Please wait.":detail);pin.requestFocus();tick();
                }
            });
        });
    }
}
