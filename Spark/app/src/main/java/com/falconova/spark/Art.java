package com.falconova.spark;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.util.Random;

/** 0 backdrop, 1 stack, 2 wordmark, 3 animated stack, 4 light wordmark. */
class Art extends View implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final int kind;
    private final boolean light;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final Rect crop = new Rect();
    private final SharedPreferences settings;
    private Bitmap logo, background, stack;
    private Bitmap[] bands;
    private boolean lowEffects, scheduled;
    private long lastFrame, elapsed;
    private final Runnable tick = () -> {
        scheduled = false;
        if (isShown() && hasWindowFocus()) invalidate();
    };

    Art(Context c, int kind) { this(c, kind, false); }

    Art(Context c, int kind, boolean light) {
        super(c);
        this.kind = kind;
        this.light = light;
        density = getResources().getDisplayMetrics().density;
        settings = c.getSharedPreferences("startup", Context.MODE_PRIVATE);
        if (kind == 2 || kind == 4) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 2;
            logo = BitmapFactory.decodeResource(getResources(),
                    kind == 4 || light ? R.drawable.word_light : R.drawable.word, opts);
            crop.set(80, 251, 695, 482);
        } else setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (kind == 0 || kind == 3) {
            lowEffects = settings.getBoolean("auto", false);
            settings.registerOnSharedPreferenceChangeListener(this);
        }
    }

    private void pause() {
        removeCallbacks(tick);
        scheduled = false;
        lastFrame = 0;
    }

    @Override protected void onDetachedFromWindow() {
        pause();
        if (kind == 0 || kind == 3) settings.unregisterOnSharedPreferenceChangeListener(this);
        super.onDetachedFromWindow();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible) pause(); else invalidate();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) pause(); else invalidate();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key != null && !"auto".equals(key)) return;
        lowEffects = prefs.getBoolean("auto", false);
        pause();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        background = stack = null;
    }

    private void schedule(long delay) {
        if (!scheduled) {
            scheduled = true;
            postOnAnimationDelayed(tick, delay);
        }
    }

    private void glow(Canvas c, float x, float y, float radius, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setShader(new RadialGradient(x, y, radius, color, color & 0xffffff, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, radius, paint);
        paint.setShader(null);
    }

    // Rasterize the soft color washes once at low resolution. Only the faint
    // text strips translate between frames, even on a software Canvas.
    private void makeBackdrop(float w, float h) {
        float scale = Math.min(1f, 360f / Math.max(w, h));
        int x = Math.max(1, Math.round(w * scale)), y = Math.max(1, Math.round(h * scale));
        background = Bitmap.createBitmap(x, y, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(background);
        c.drawColor(light ? 0xfff4f9fb : 0xff08121e);
        float radius = Math.max(x, .52f * y);
        glow(c, .91f*x, .08f*y, .92f*radius, light ? 0x6691f1da : 0x59157c71);
        glow(c, .04f*x, .65f*y, .88f*radius, light ? 0x4eb7caff : 0x443f5196);
        glow(c, .98f*x, .98f*y, .62f*radius, light ? 0x4096ebce : 0x2b11756c);
    }

    private void makeBands() {
        final String glyphs = "01011010ABCDEF0123456789/+=:<>*";
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setTypeface(Typeface.MONOSPACE);
        ink.setTextSize(10f * density);
        Random rng = new Random(314159);
        int step = Math.max(1, Math.round(8f * density));
        bands = new Bitmap[6];
        for (int n = 0; n < bands.length; n++) {
            Bitmap b = Bitmap.createBitmap(48 * step, Math.round(15f * density), Bitmap.Config.ARGB_8888);
            b.setDensity(getResources().getDisplayMetrics().densityDpi);
            Canvas c = new Canvas(b);
            ink.setColor(light ? 0xff076d66 : 0xff80f8cd);
            for (int j = 0; j < 48; j++) {
                if (rng.nextInt(8) < 3) continue;
                int k = rng.nextInt(glyphs.length());
                ink.setAlpha(7 + rng.nextInt(13));
                c.drawText(glyphs, k, k+1, j*step, 11f*density, ink);
            }
            bands[n] = b;
        }
    }

    private void backdrop(Canvas c, float w, float h) {
        if (background == null) makeBackdrop(w, h);
        paint.setColor(Color.WHITE);
        bounds.set(0, 0, w, h);
        c.drawBitmap(background, null, bounds, paint);
        if (bands == null) makeBands();
        int gap = Math.max(1, Math.round(31 * density));
        for (int row = 0, y = gap/3; y < h; row++, y += gap) {
            Bitmap b = bands[row % bands.length];
            int period = 37000 + (row % 5) * 6700;
            int width = b.getWidth();
            int phase = (int) ((elapsed % period) * width / period);
            if ((row & 1) != 0) phase = width - phase;
            int offset = (phase + row * 137) % width;
            for (int x = -offset; x < w; x += width) c.drawBitmap(b, x, y, paint);
        }
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (logo != null) {
            float scale = Math.min((float)w/crop.width(), (float)h/crop.height());
            float x = (w - crop.width()*scale)/2, y = (h - crop.height()*scale)/2;
            bounds.set(x, y, w-x, h-y);
            c.drawBitmap(logo, crop, bounds, paint);
            return;
        }
        boolean animate = (kind == 0 || kind == 3) && !lowEffects && ValueAnimator.areAnimatorsEnabled();
        boolean running = animate && hasWindowFocus() && isShown() && getWindowVisibility() == VISIBLE;
        long now = SystemClock.uptimeMillis();
        if (running && lastFrame != 0) elapsed += now - lastFrame;
        lastFrame = running ? now : 0;
        if (kind == 0) {
            backdrop(c, w, h);
            if (running) schedule(100);
            return;
        }
        float t = animate ? Math.min(1, elapsed/1450f) : 1;
        if (t < 1) {
            drawStack(c, w, h, t);
            if (running) schedule(0);
        } else {
            if (stack == null) {
                stack = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                stack.setDensity(getResources().getDisplayMetrics().densityDpi);
                drawStack(new Canvas(stack), w, h, 1);
            }
            paint.setColor(Color.WHITE);
            c.drawBitmap(stack, 0, 0, paint);
        }
    }

    private void drawStack(Canvas c, float w, float h, float t) {
        c.save();
        c.translate(w*.5f, h*.5f);
        float scale = Math.min(w/198f, h/182f);
        c.scale(scale, scale);
        float left = (float)Math.pow(1-t, 3);
        float a = (float)(Math.PI*.23 + left*1.5*Math.PI);
        glow(c, 0, 0, 98, light ? 0x3b177f78 : 0x494be79e);
        float[] in = {-57,-57,57,-57,57,57,-57,57};
        int[] colors = {0xff9486ff,0xff33cbc6,0xff9ced6f};
        int[] sides = {0xff34346b,0xff10565e,0xff145845};
        for (int j=0; j<3; j++) {
            float y=(1-j)*(30+82*left)-9, theta=a+j*left*.56f;
            double cos=Math.cos(theta), sin=Math.sin(theta);
            float[] to=new float[8];
            for (int i=0; i<8; i+=2) {
                double x=in[i]*cos-in[i+1]*sin, z=in[i]*sin+in[i+1]*cos;
                double f=630/(630-z*.84);
                to[i]=(float)(x*f); to[i+1]=(float)((y+z*.48)*f);
            }
            Matrix matrix=new Matrix();matrix.setPolyToPoly(in,0,to,0,4);
            Path path=new Path();path.addRoundRect(-57,-57,57,57,13,13,Path.Direction.CW);path.transform(matrix);
            paint.setStyle(Paint.Style.FILL);paint.setAlpha(255);
            paint.setShader(new LinearGradient(-80,0,80,0,
                    new int[]{colors[j],sides[j],colors[j],sides[j],colors[j]},
                    new float[]{0,.27f,.54f,.81f,1},Shader.TileMode.CLAMP));
            for(int k=14;k>=1;k--){c.save();c.translate(0,k);c.drawPath(path,paint);c.restore();}
            paint.setShader(new LinearGradient(-36,y-40,37,y+32,
                    new int[]{0xffebfff5,colors[j],j==2?0xff20866c:0xff374377},null,Shader.TileMode.CLAMP));
            c.drawPath(path,paint);
            paint.setShader(null);paint.setColor(0xaaffffff);paint.setStrokeWidth(.95f);
            paint.setStyle(Paint.Style.STROKE);c.drawPath(path,paint);
            if(j==2){
                c.save();c.concat(matrix);c.rotate(-41);
                paint.setStyle(Paint.Style.FILL);paint.setColor(0xff133a39);
                for(int k=0;k<4;k++){c.drawRoundRect(-4,-30,4,-16,3,3,paint);c.rotate(90);}
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(6);
                c.drawCircle(0,0,16,paint);c.restore();
            }
        }
        c.restore();
    }
}
